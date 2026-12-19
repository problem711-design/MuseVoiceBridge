package com.muse.voicebridge.speech

import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

enum class HandsFreeState {
    OFF,
    LISTENING,
    WAITING_REPLY,
    ECHO_GUARD,
}

class HandsFreeController(
    private val helper: SpeechRecognizerHelper,
    private val scope: CoroutineScope,
    private var onUtterance: (String) -> Unit = {},
    private var isBusy: () -> Boolean = { false },
    private var onError: (String) -> Unit = {},
    /** 直近に再生した自分の発話テキスト（自己拾い類似判定用）。 */
    private var recentSpokenTexts: () -> List<String> = { emptyList() },
    /** 最後に再生が終わった時刻（再生直後の聞き取り抑制用）。未再生なら0。 */
    private var lastPlaybackEndedAtMs: () -> Long = { 0L },
    /** 自己拾いとして認識結果を破棄したときの通知（ログ表示用）。 */
    private var onEchoDiscarded: (String) -> Unit = {},
    /**
     * 発話ゲート（Muse思考中・発話中・残響ガード中は true）。
     * true になった瞬間に認識セッション自体を即停止する（バージインなし）。
     * isBusy ポーリング（150ms）だけでは、発話開始〜検知の間に
     * 認識セッションが自分の声を掴んでしまう経路が残るための対策。
     */
    private val speechGate: StateFlow<Boolean>? = null,
    private val echoGuardMs: () -> Long = { ECHO_GUARD_DELAY_MS },
) {
    private val _state = MutableStateFlow(HandsFreeState.OFF)
    val state: StateFlow<HandsFreeState> = _state.asStateFlow()

    private val _volumeLevel = MutableStateFlow(0f)
    val volumeLevel: StateFlow<Float> = _volumeLevel.asStateFlow()

    private var loopJob: Job? = null
    private var watchdogJob: Job? = null
    private var gateJob: Job? = null

    /** 現在の聞き取り試行を即中断するコールバック（awaitSpeechResult が登録）。 */
    @Volatile
    private var interruptAttempt: (() -> Unit)? = null

    @Volatile
    private var isSessionActive = false

    @Volatile
    private var currentAttemptId = 0L

    @Volatile
    private var sessionStartMs = 0L

    @Volatile
    private var lastSpeechMs = 0L

    // 自己拾いとして直近に破棄した認識結果（正規化済み）とその時刻。
    // 破棄直後に同じ文がもう一度来たら、先輩が言い直したとみなして通す逃げ道。
    @Volatile
    private var lastDiscardedEchoNormalized = ""

    @Volatile
    private var lastDiscardedEchoAtMs = 0L

    private sealed interface ListenOutcome {
        data class Final(
            val text: String,
            val candidates: List<String> = emptyList(),
            val elapsedMs: Long = Long.MAX_VALUE,
            val beganSpeech: Boolean = true,
        ) : ListenOutcome

        data class NoSpeech(
            val elapsedMs: Long = Long.MAX_VALUE,
            val beganSpeech: Boolean = false,
        ) : ListenOutcome
        data class Error(val message: String) : ListenOutcome

        /** 聞き取り中に再生（busy）が始まったため中断した。[partialText] は途中までの認識結果。 */
        data class InterruptedByPlayback(val partialText: String) : ListenOutcome
    }

    fun start(
        onUtterance: ((String) -> Unit)? = null,
        isBusy: (() -> Boolean)? = null,
        onError: ((String) -> Unit)? = null,
    ) {
        onUtterance?.let { this.onUtterance = it }
        isBusy?.let { this.isBusy = it }
        onError?.let { this.onError = it }

        if (isSessionActive) return

        val now = System.currentTimeMillis()
        sessionStartMs = now
        lastSpeechMs = now
        isSessionActive = true
        _volumeLevel.value = 0f

        watchdogJob = scope.launch {
            while (isSessionActive) {
                delay(1000L)
                if (!isSessionActive) break
                val current = System.currentTimeMillis()
                val noSpeechElapsed = current - lastSpeechMs
                val totalElapsed = current - sessionStartMs
                if (noSpeechElapsed >= NO_SPEECH_TIMEOUT_MS || totalElapsed >= MAX_SESSION_TIMEOUT_MS) {
                    stop()
                    break
                }
            }
        }

        // 発話ゲートが閉じた瞬間に認識セッションを止める（イベント駆動）。
        // 再開は runLoop 側が「ゲート開放＋残響ガード後」に行う。
        gateJob = speechGate?.let { gate ->
            scope.launch {
                gate.collect { active ->
                    if (active && isSessionActive) {
                        interruptAttempt?.invoke()
                    }
                }
            }
        }

        loopJob = scope.launch {
            runLoop()
        }
    }

    fun stop() {
        isSessionActive = false
        currentAttemptId++
        interruptAttempt = null
        loopJob?.cancel()
        loopJob = null
        watchdogJob?.cancel()
        watchdogJob = null
        gateJob?.cancel()
        gateJob = null
        _state.value = HandsFreeState.OFF
        _volumeLevel.value = 0f
        stopHelperSafely(lastAttemptGeneration)
        lastAttemptGeneration = null
    }

    private suspend fun runLoop() {
        var consecutiveErrors = 0
        // 開始音誤反応・超短時間終了の連続回数（バックオフ用）
        var shortEmptyStreak = 0
        var lastSessionEndedAtMs = 0L

        fun shortEmptyBackoffMs(streak: Int): Long = when {
            streak <= 1 -> 800L
            streak == 2 -> 1200L
            streak == 3 -> 2000L
            streak == 4 -> 3000L
            else -> 4000L
        }

        while (isSessionActive) {
            if (hasTimedOut()) {
                stop()
                break
            }

            // 発話ゲートは isBusy に含まれる前提にしない。ゲートだけが
            // 閉じている状態で聞き取りに入ると即時 Final("") のスピンになる。
            if (isBusy() || isSpeechGateActive() || isWithinEchoGuardWindow()) {
                waitWhileBusyAndEchoGuard()
                continue
            }

            // 前セッション終了から最低限のクールダウンを空ける
            // （RecognitionService のクリーンアップ完了前に次を起動しない）
            val cooldownRemaining =
                RESTART_COOLDOWN_MS - (System.currentTimeMillis() - lastSessionEndedAtMs)
            if (lastSessionEndedAtMs > 0L && cooldownRemaining > 0L) {
                delay(cooldownRemaining)
                if (!isSessionActive) break
                continue
            }

            _state.value = HandsFreeState.LISTENING
            _volumeLevel.value = 0f

            val outcome = awaitSpeechResult()
            lastSessionEndedAtMs = System.currentTimeMillis()
            when (outcome) {
                is ListenOutcome.Final -> {
                    consecutiveErrors = 0
                    val trimmed = outcome.text.trim()
                    val withoutTrailingPunctuation = trimmed.trimEnd('。', '！', '？', '!', '?', '、', ',', '.', '‥', '…')
                    if (trimmed.length <= MIN_VALID_LENGTH &&
                        withoutTrailingPunctuation !in SHORT_REPLY_WHITELIST
                    ) {
                        // 空結果・短文破棄で 0ms 再起動しない（スピンループ防止）。
                        // 超短時間終了が続くほど待ちを伸ばす。
                        if (outcome.elapsedMs < SHORT_SESSION_MS) {
                            shortEmptyStreak++
                        } else {
                            shortEmptyStreak = 0
                        }
                        delay(shortEmptyBackoffMs(shortEmptyStreak))
                        continue
                    }
                    shortEmptyStreak = 0

                    // 聞き取りの途中で再生が始まっていた／再生直後の残響なら捨てる。
                    // 中断監視との競合で最終結果が先に届いた場合の最後の砦。
                    if (isBusy() || isSpeechGateActive() || isWithinEchoGuardWindow()) {
                        discardAsEcho(trimmed)
                        waitWhileBusyAndEchoGuard()
                        continue
                    }

                    // 直近の自分の発話と高い類似なら自己拾いとして捨てる。
                    // ただし破棄直後の同一文の言い直しは通す。
                    val candidates = (outcome.candidates.ifEmpty { listOf(trimmed) }).take(3)
                    if (!isRepeatOfJustDiscardedEcho(trimmed) &&
                        candidates.any { candidate ->
                            EchoGuard.isSelfEcho(candidate.trim(), recentSpokenTexts())
                        }
                    ) {
                        discardAsEcho(trimmed)
                        // 残響の尾を拾い直さないよう短く待ってから聞き取り再開
                        _state.value = HandsFreeState.ECHO_GUARD
                        delay(minOf(ECHO_DISCARD_GUARD_MS, echoGuardMs()))
                        continue
                    }

                    lastSpeechMs = System.currentTimeMillis()

                    if (!isSessionActive || _state.value == HandsFreeState.OFF) {
                        break
                    }

                    _state.value = HandsFreeState.WAITING_REPLY
                    onUtterance(trimmed)

                    waitWhileBusyAndEchoGuard()
                }

                is ListenOutcome.InterruptedByPlayback -> {
                    consecutiveErrors = 0
                    shortEmptyStreak = 0
                    val partial = outcome.partialText.trim()
                    if (partial.length > MIN_VALID_LENGTH) {
                        discardAsEcho(partial)
                    }
                    waitWhileBusyAndEchoGuard()
                }

                is ListenOutcome.NoSpeech -> {
                    if (!isSessionActive) break
                    if (outcome.elapsedMs < SHORT_SESSION_MS) {
                        shortEmptyStreak++
                        delay(shortEmptyBackoffMs(shortEmptyStreak))
                    } else {
                        shortEmptyStreak = 0
                        delay(ERROR_RETRY_DELAY_MS)
                    }
                }

                is ListenOutcome.Error -> {
                    consecutiveErrors++
                    if (consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
                        val callback = onError
                        stop()
                        callback(outcome.message)
                        break
                    }
                    // 連続エラー時はリカバリ猶予を少しずつ伸ばす
                    delay(
                        when (consecutiveErrors) {
                            1 -> ERROR_RETRY_DELAY_MS
                            2 -> 1500L
                            else -> 2000L
                        }
                    )
                }
            }
        }
    }

    /**
     * busy（思考中・再生中・再生キューあり・承認待ち）または発話ゲートが
     * 終わるまで待ち、その後さらに残響ガード時間だけ聞き取り開始を遅らせる。
     * ガード中に次の文の再生が始まったら（文の合間の隙間対策）待ち直す。
     * busyでもゲート中でも再生直後でもない場合は待たない
     * （自動送信オフ時の入力待ち等）。
     * ゲートをここでも見ることで、呼び出し側の isBusy がゲートを含んで
     * いなくてもスピンループにならないことを保証する。
     */
    private suspend fun waitWhileBusyAndEchoGuard() {
        var guardUntilMs = 0L
        while (isSessionActive) {
            if (isBusy() || isSpeechGateActive()) {
                _state.value = HandsFreeState.WAITING_REPLY
                delay(BUSY_POLL_INTERVAL_MS)
                // busyが終わった時点から数え直す
                guardUntilMs = System.currentTimeMillis() + echoGuardMs()
                continue
            }
            val deadlineMs = maxOf(guardUntilMs, lastPlaybackEndedAtMs() + echoGuardMs())
            val remainingMs = deadlineMs - System.currentTimeMillis()
            if (remainingMs <= 0L) return
            _state.value = HandsFreeState.ECHO_GUARD
            // ガード中にbusyへ戻ったら上の待ちに戻るため、刻んで待つ
            delay(minOf(remainingMs, BUSY_POLL_INTERVAL_MS))
        }
    }

    /** 発話ゲートが閉じているか（未接続なら常に開いている扱い）。 */
    private fun isSpeechGateActive(): Boolean = speechGate?.value == true

    /** 再生終了から残響ガード時間以内か。 */
    private fun isWithinEchoGuardWindow(nowMs: Long = System.currentTimeMillis()): Boolean {
        val endedAt = lastPlaybackEndedAtMs()
        return endedAt > 0L && nowMs - endedAt < echoGuardMs()
    }

    private fun discardAsEcho(text: String) {
        lastDiscardedEchoNormalized = EchoGuard.normalize(text)
        lastDiscardedEchoAtMs = System.currentTimeMillis()
        onEchoDiscarded(text)
    }

    /** 破棄直後に同じ文が来た＝先輩の言い直しとみなすか。 */
    private fun isRepeatOfJustDiscardedEcho(text: String): Boolean {
        if (lastDiscardedEchoNormalized.isEmpty()) return false
        if (System.currentTimeMillis() - lastDiscardedEchoAtMs > ECHO_REPEAT_ALLOW_MS) return false
        return EchoGuard.normalize(text) == lastDiscardedEchoNormalized
    }

    private suspend fun awaitSpeechResult(): ListenOutcome {
        val attemptId = ++currentAttemptId
        return withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { cont ->
                val completed = AtomicBoolean(false)
                val latestPartial = java.util.concurrent.atomic.AtomicReference("")
                val expectedGeneration =
                    java.util.concurrent.atomic.AtomicReference<Long?>(null)
                val sessionElapsedMs = java.util.concurrent.atomic.AtomicLong(Long.MAX_VALUE)
                val sessionBeganSpeech = AtomicBoolean(true)

                fun finish(outcome: ListenOutcome): Boolean {
                    if (!completed.compareAndSet(false, true)) return false
                    interruptAttempt = null
                    _volumeLevel.value = 0f
                    cont.resume(outcome)
                    return true
                }

                cont.invokeOnCancellation {
                    completed.set(true)
                    interruptAttempt = null
                    if (currentAttemptId == attemptId) {
                        currentAttemptId++
                    }
                    _volumeLevel.value = 0f
                    stopHelperSafely(expectedGeneration.get())
                }

                if (!isSessionActive || isBusy() || isSpeechGateActive()) {
                    finish(ListenOutcome.Final(""))
                    return@suspendCancellableCoroutine
                }

                // 発話ゲートが閉じた瞬間に認識セッション自体を止める。
                // 部分結果は破棄扱い（InterruptedByPlayback）にして自動送信しない。
                interruptAttempt = {
                    if (currentAttemptId == attemptId) {
                        stopHelperSafely(expectedGeneration.get())
                        finish(
                            ListenOutcome.InterruptedByPlayback(latestPartial.get())
                        )
                    }
                }
                // 登録直前にゲートが閉じていた場合の競合を塞ぐ
                if (isSpeechGateActive() || isBusy()) {
                    stopHelperSafely(expectedGeneration.get())
                    finish(ListenOutcome.InterruptedByPlayback(""))
                    return@suspendCancellableCoroutine
                }

                // 二重防御: ポーリングでも busy 化を監視して中断する。
                scope.launch {
                    while (!completed.get() && isSessionActive && currentAttemptId == attemptId) {
                        delay(BUSY_INTERRUPT_POLL_MS)
                        if (completed.get() || !isSessionActive || currentAttemptId != attemptId) break
                        if (isBusy() || isSpeechGateActive()) {
                            stopHelperSafely(expectedGeneration.get())
                            if (finish(
                                    ListenOutcome.InterruptedByPlayback(latestPartial.get())
                                )
                            ) break
                        }
                    }
                }

                val generationBeforeStart = helper.currentSessionGeneration()
                helper.startListening(
                    onPartialResult = { partial ->
                        if (isSessionActive && currentAttemptId == attemptId) {
                            if (partial.isNotBlank()) latestPartial.set(partial)
                            _volumeLevel.value = if (partial.isBlank()) {
                                0f
                            } else {
                                (0.35f + (partial.length % 6) * 0.1f).coerceIn(0f, 1f)
                            }
                        }
                    },
                    onFinalResult = {},
                    onFinalResults = { candidates ->
                        if (isSessionActive && currentAttemptId == attemptId) {
                            finish(
                                ListenOutcome.Final(
                                    candidates.firstOrNull() ?: "",
                                    candidates.take(3),
                                    sessionElapsedMs.get(),
                                    sessionBeganSpeech.get()
                                )
                            )
                        }
                    },
                    onSessionTiming = { elapsedMs, beganSpeech ->
                        sessionElapsedMs.set(elapsedMs)
                        sessionBeganSpeech.set(beganSpeech)
                    },
                    onErrorMsg = { errorMsg ->
                        if (isSessionActive && currentAttemptId == attemptId) {
                            finish(ListenOutcome.Error(errorMsg))
                        }
                    },
                    onNoSpeech = {
                        if (isSessionActive && currentAttemptId == attemptId) {
                            finish(
                                ListenOutcome.NoSpeech(
                                    sessionElapsedMs.get(),
                                    sessionBeganSpeech.get()
                                )
                            )
                        }
                    },
                )
                val generationAfterStart = helper.currentSessionGeneration()
                if (generationAfterStart != generationBeforeStart) {
                    expectedGeneration.set(generationAfterStart)
                    lastAttemptGeneration = generationAfterStart
                }
            }
        }
    }

    private fun hasTimedOut(): Boolean {
        val now = System.currentTimeMillis()
        return (now - lastSpeechMs >= NO_SPEECH_TIMEOUT_MS) ||
            (now - sessionStartMs >= MAX_SESSION_TIMEOUT_MS)
    }

    @Volatile
    private var lastAttemptGeneration: Long? = null

    private fun stopHelperSafely(expectedGeneration: Long?) {
        val generation = expectedGeneration ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            helper.stopListeningIfGeneration(generation)
        } else {
            scope.launch(Dispatchers.Main.immediate) {
                helper.stopListeningIfGeneration(generation)
            }
        }
    }

    private companion object {
        const val MIN_VALID_LENGTH = 2
        val SHORT_REPLY_WHITELIST: Set<String> = setOf(
            "はい", "うん", "ええ", "いい", "だめ", "むり", "まって", "そう", "やだ",
            "良い", "駄目", "無理", "待って", "嫌だ"
        )
        const val BUSY_POLL_INTERVAL_MS = 300L

        /** 聞き取り中にbusy化を検知する間隔。短いほど自己拾いしにくい。 */
        const val BUSY_INTERRUPT_POLL_MS = 150L

        /**
         * busy終了／再生終了から聞き取り再開までの残響ガード。
         * 旧800msでは再生直後の残響や次文の頭を拾うことがあったため延長。
         */
        const val ECHO_GUARD_DELAY_MS = 1500L

        /** 類似判定で破棄した後の再開待ち（残響の尾対策）。 */
        const val ECHO_DISCARD_GUARD_MS = 1000L

        /** 破棄直後に同一文が来たら言い直しとして通す猶予。 */
        const val ECHO_REPEAT_ALLOW_MS = 15_000L

        const val ERROR_RETRY_DELAY_MS = 1000L

        /** 前セッション終了から次セッション開始までの最低クールダウン。 */
        const val RESTART_COOLDOWN_MS = 400L

        /** これ未満で終わる空結果・無発話は開始音誤反応の疑いとしてバックオフ対象。 */
        const val SHORT_SESSION_MS = 1200L
        const val MAX_CONSECUTIVE_ERRORS = 5
        const val NO_SPEECH_TIMEOUT_MS = 3L * 60L * 1000L
        const val MAX_SESSION_TIMEOUT_MS = 30L * 60L * 1000L
    }
}
