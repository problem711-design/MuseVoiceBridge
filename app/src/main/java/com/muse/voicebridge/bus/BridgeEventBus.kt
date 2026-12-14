package com.muse.voicebridge.bus

import com.muse.voicebridge.model.BridgeEvent
import com.muse.voicebridge.model.LogMessage
import com.muse.voicebridge.model.ServiceUiState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

object BridgeEventBus {
    private val _uiState = MutableStateFlow(ServiceUiState())
    val uiState = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 64)
    val events = _events.asSharedFlow()

    /**
     * 発話ゲート: Museが思考中・発話中（字幕到着〜TTS〜再生〜残響ガードまで、
     * PC宛て再生の推定時間も含む）は true。ハンズフリーはこれが true の間
     * マイク聞き取りを完全停止する（割り込み＝バージインはしない）。
     * 更新は MuseBridgeService が行う。
     */
    private val _speechGate = MutableStateFlow(false)
    val speechGate = _speechGate.asStateFlow()

    fun setSpeechGate(active: Boolean) {
        _speechGate.value = active
    }

    private val nextLogId = AtomicLong(0L)
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.JAPAN)

    fun updateState(transform: (ServiceUiState) -> ServiceUiState) {
        _uiState.update(transform)
    }

    fun emitEvent(event: BridgeEvent) {
        _events.tryEmit(event)
    }

    private data class RecentLog(val role: String, val text: String, val atMs: Long)
    private val recentLogs = ArrayDeque<RecentLog>()

    // --- 自己拾い対策: 直近に再生した自分の発話テキストと再生終了時刻 ---
    // ハンズフリー側が「認識結果が自分の発話の反響か」「再生直後か」を判定する。
    private data class SpokenText(val text: String, val atMs: Long)
    private val recentSpoken = ArrayDeque<SpokenText>()

    @Volatile
    private var lastPlaybackEndedAtMs: Long = 0L

    /**
     * 再生した（する）発話テキストを記録する。字幕・speak・再生開始/終了で
     * 同じ文が複数回届くため、同一本文は時刻を更新するだけにする。
     */
    @Synchronized
    fun recordSpokenText(text: String, nowMs: Long = System.currentTimeMillis()) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        recentSpoken.removeAll { it.text == trimmed }
        recentSpoken.addLast(SpokenText(trimmed, nowMs))
        while (recentSpoken.size > MAX_RECENT_SPOKEN) recentSpoken.removeFirst()
    }

    /** [windowMs] 以内に記録された発話テキスト（新しい順ではなく記録順）。 */
    @Synchronized
    fun recentSpokenTexts(
        nowMs: Long = System.currentTimeMillis(),
        windowMs: Long = SPOKEN_TEXT_WINDOW_MS,
    ): List<String> {
        while (recentSpoken.isNotEmpty() && nowMs - recentSpoken.first().atMs > windowMs) {
            recentSpoken.removeFirst()
        }
        return recentSpoken.filter { nowMs - it.atMs <= windowMs }.map { it.text }
    }

    fun recordPlaybackEnded(nowMs: Long = System.currentTimeMillis()) {
        lastPlaybackEndedAtMs = nowMs
    }

    fun lastPlaybackEndedAtMs(): Long = lastPlaybackEndedAtMs

    const val SPOKEN_TEXT_WINDOW_MS = 30_000L
    private const val MAX_RECENT_SPOKEN = 8

    @Synchronized
    fun addLog(role: String, text: String) {
        if (text.isBlank()) return
        // 同じ発言がローカル追加とブリッジのsubtitle等で二重に届くため、
        // 直近数件の同一role・同一本文は短時間内なら重複として捨てる。
        val nowMs = System.currentTimeMillis()
        if (recentLogs.any { it.role == role && it.text == text && nowMs - it.atMs < 5_000L }) return
        recentLogs.addLast(RecentLog(role, text, nowMs))
        while (recentLogs.size > 8) recentLogs.removeFirst()
        val timeStr = LocalTime.now().format(timeFmt)
        _uiState.update { state ->
            val item = LogMessage(
                id = nextLogId.incrementAndGet(),
                role = role,
                text = text,
                timestampText = timeStr
            )
            val newLogs = (state.logs + item).takeLast(30)
            state.copy(logs = newLogs)
        }
    }
}
