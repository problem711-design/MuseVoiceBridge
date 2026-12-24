package com.muse.voicebridge.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.muse.voicebridge.api.BridgeApiClient
import com.muse.voicebridge.bus.BridgeEventBus
import com.muse.voicebridge.data.ProfileStore
import com.muse.voicebridge.model.ApprovalRequest
import com.muse.voicebridge.model.BridgeEvent
import com.muse.voicebridge.model.ConnectionProfile
import com.muse.voicebridge.model.ConnectionStatus
import com.muse.voicebridge.model.SpeakPayload
import com.muse.voicebridge.speech.AudioRoute
import com.muse.voicebridge.ui.MainActivity
import io.github.d4viddf.hyperisland_kit.HyperIslandNotification
import io.github.d4viddf.hyperisland_kit.HyperPicture
import io.github.d4viddf.hyperisland_kit.models.ImageTextInfoLeft
import io.github.d4viddf.hyperisland_kit.models.PicInfo
import io.github.d4viddf.hyperisland_kit.models.TextInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Call
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import org.json.JSONObject
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

class MuseBridgeService : LifecycleService() {

    companion object {
        const val CHANNEL_ID = "muse_voice_channel"
        const val NOTIF_ID = 1001
        const val MAX_PLAYBACK_QUEUE = 12
        const val FALLBACK_SPEAK_TTL_SEC = 60.0

        /** 再生終了・停止から聞き取り再開までの残響ガード。 */
        const val ECHO_GUARD_MS = 1500L

        /** 字幕到着からspeak到着まで聞き取りを止めておく上限（TTS合成待ち）。 */
        const val SUBTITLE_HOLD_MS = 60_000L

        /**
         * 期限が切れていても thinking・再生中だけでゲートが閉じている場合の
         * 再評価間隔。状態が refreshSpeechGate を伴わずに変わったとき
         * （送信失敗で thinking だけ落ちる等）にゲートが張り付かないための保険。
         */
        const val GATE_RECHECK_MS = 5_000L

        const val ACTION_START = "com.muse.voicebridge.START"
        const val ACTION_RECONNECT = "com.muse.voicebridge.RECONNECT"
        const val ACTION_STOP_PLAYBACK = "com.muse.voicebridge.STOP_PLAYBACK"
        const val ACTION_TOGGLE_MUTE = "com.muse.voicebridge.TOGGLE_MUTE"
        const val ACTION_SHUTDOWN = "com.muse.voicebridge.SHUTDOWN"
    }

    private lateinit var store: ProfileStore
    private lateinit var player: ExoPlayer
    private lateinit var connectivityManager: ConnectivityManager
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var residentsSseGeneration: Long = 0
    private val residentsLock = Any()

    private val sseClient = BridgeApiClient.newClientBuilder()
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val apiClient = BridgeApiClient.newClientBuilder()
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private var connectionJob: Job? = null
    @Volatile private var connectionGeneration = 0
    @Volatile private var authFailed = false
    @Volatile private var currentDownloadCall: Call? = null
    private val recentSpeakSeqs = ArrayDeque<Pair<Long, String>>()
    private var heartbeatJob: Job? = null
    private var currentEventSource: EventSource? = null
    @Volatile
    private var currentProfile: ConnectionProfile? = null
    @Volatile
    private var isShuttingDown = false
    private val playbackQueue = ConcurrentLinkedDeque<SpeakPayload>()
    private val playbackSignal = Channel<Unit>(Channel.CONFLATED)
    private var playbackJob: Job? = null
    @Volatile private var playbackGeneration = 0
    private val prefetchLock = Any()
    private val prefetchJobs = mutableMapOf<Long, Job>()
    private val prefetchCalls = mutableMapOf<Long, Call>()
    private val prefetchFiles = mutableMapOf<Long, File>()

    // ---- 発話ゲート（Muse発話中はマイク聞き取りを完全停止する） ----
    // thinking/isPlaying/queuedCount だけでは拾ってしまう経路を塞ぐための期限群:
    // - subtitleHold: 字幕到着〜TTS合成〜speak到着までの間（音声ミラー等の
    //   自発発話は thinking が立たないため、ここが最初の防御になる）
    // - remoteSpeech: PC宛て再生中（スマホは再生しないので isPlaying が立たず、
    //   PCスピーカーの音をスマホマイクが拾いうる）。文字数から再生時間を推定
    // - echoGuard: スマホ再生終了・停止直後の残響
    @Volatile private var subtitleHoldUntilMs = 0L
    @Volatile private var remoteSpeechUntilMs = 0L
    @Volatile private var echoGuardUntilMs = 0L
    private var speechGateJob: Job? = null

    /**
     * 発話ゲート期限群と speechGateJob の排他用ロック。
     * refreshSpeechGate は SSE 受信スレッド（OkHttp）・再生ループ（IO）・
     * メインスレッド・タイマーから並行に呼ばれるため、期限の読み書きと
     * タイマーの cancel/差し替えをこのロック下で直列化する。
     * ロック内で呼ぶのは StateFlow 更新と launch のみで、ブロッキングしない。
     */
    private val speechGateLock = Any()

    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.JAPAN)

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val status = BridgeEventBus.uiState.value.status
            if (!isShuttingDown && !authFailed &&
                status != ConnectionStatus.CONNECTED &&
                status != ConnectionStatus.CONNECTING &&
                status != ConnectionStatus.RECONNECTING
            ) {
                reconnectNow()
            }
        }

        override fun onLost(network: Network) {
            if (isShuttingDown) return
            val active = connectivityManager.activeNetwork
            val caps = connectivityManager.getNetworkCapabilities(active)
            val hasNet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            if (!hasNet) {
                BridgeEventBus.updateState {
                    it.copy(status = ConnectionStatus.RECONNECTING, statusDetail = "回線切り替え待ち…")
                }
                updateNotification()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        store = ProfileStore(applicationContext)
        cleanupStaleAudioCache()
        createNotificationChannel()
        val initialNotif = buildNotification("起動中…")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, initialNotif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, initialNotif)
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MuseVoiceBridge::SseLock").apply {
            setReferenceCounted(false)
        }

        player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                // handleAudioFocus=false: 通知音で声が中断・ダッキング
                // されないようにする（MuseCity会話中の通知対策）。
                // 通知音は被るが、声は止まらない。
                false
            )
            .build()

        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        connectivityManager.registerDefaultNetworkCallback(networkCallback)

        startPlaybackLoop()
        reconnectNow()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_RECONNECT -> reconnectNow()
            ACTION_STOP_PLAYBACK -> clearPlaybackAndStop()
            ACTION_TOGGLE_MUTE -> {
                val muted = !BridgeEventBus.uiState.value.localMuted
                BridgeEventBus.updateState { it.copy(localMuted = muted) }
                if (muted) {
                    clearPlaybackAndStop()
                    // スマホ宛て／出力なしなら音は出ないので字幕ホールドを残さない
                    // （PC宛て再生はミュートしても鳴るため保持する）
                    val route = BridgeEventBus.uiState.value.routeTarget
                    if (route == "phone" || route == "none") {
                        capSubtitleHoldToEchoGuard()
                    } else {
                        refreshSpeechGate()
                    }
                }
                updateNotification()
                // ミュート状態の申告を即時通知する（heartbeat は先頭で即送信される）
                if (BridgeEventBus.uiState.value.status == ConnectionStatus.CONNECTED) {
                    currentProfile?.let { startHeartbeatLoop(it) }
                }
            }
            ACTION_SHUTDOWN -> shutdownService()
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        shutdownService()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isShuttingDown = true
        clearSpeechGate()
        runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
        connectionJob?.cancel()
        heartbeatJob?.cancel()
        currentEventSource?.cancel()
        clearAllPrefetch()
        currentDownloadCall?.cancel()
        currentDownloadCall = null
        playbackQueue.clear()
        playbackSignal.close()
        runCatching {
            player.stop()
            player.release()
        }
        if (wakeLock?.isHeld == true) wakeLock?.release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
        BridgeEventBus.updateState {
            it.copy(
                status = ConnectionStatus.DISCONNECTED,
                statusDetail = "停止中",
                isPlaying = false,
                thinking = false,
                queuedCount = 0,
                routeTarget = "-",
                lastHeartbeatTimeText = "-",
                phoneOnline = false,
                pcOnline = false
            )
        }
        super.onDestroy()
    }

    private fun shutdownService() {
        if (isShuttingDown) return
        isShuttingDown = true
        playbackGeneration++
        clearSpeechGate()
        connectionJob?.cancel()
        heartbeatJob?.cancel()
        playbackJob?.cancel()
        playbackJob = null
        clearAllPrefetch()
        currentEventSource?.cancel()
        currentEventSource = null
        if (wakeLock?.isHeld == true) wakeLock?.release()
        clearPlaybackAndStop(updateNotif = false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
        BridgeEventBus.updateState {
            it.copy(
                status = ConnectionStatus.DISCONNECTED,
                statusDetail = "停止中",
                isPlaying = false,
                thinking = false,
                queuedCount = 0,
                routeTarget = "-",
                lastHeartbeatTimeText = "-",
                phoneOnline = false,
                pcOnline = false
            )
        }
        stopSelf()
    }

    private fun cleanupStaleAudioCache() {
        clearAllPrefetch()
        runCatching {
            cacheDir.listFiles { file ->
                file.isFile && file.name.startsWith("utter_") && file.name.endsWith(".wav")
            }?.forEach { it.delete() }
        }
    }

    @Synchronized
    private fun reconnectNow() {
        if (isShuttingDown) return
        wakeLock?.let { if (it.isHeld) it.release() }
        authFailed = false
        val generation = ++connectionGeneration
        connectionJob?.cancel()
        heartbeatJob?.cancel()
        currentEventSource?.cancel()
        currentEventSource = null

        connectionJob = lifecycleScope.launch(Dispatchers.IO) {
            var attempt = 0
            while (isActive && !isShuttingDown) {
                val profile = store.getActiveProfile()
                currentProfile = profile
                BridgeEventBus.updateState {
                    it.copy(
                        activeProfileId = profile.id,
                        status = if (attempt == 0) ConnectionStatus.CONNECTING else ConnectionStatus.RECONNECTING,
                        statusDetail = "${profile.name} へ接続中…"
                    )
                }
                updateNotification()

                if (profile.baseUrl.isBlank() || profile.token.isBlank()) {
                    BridgeEventBus.updateState {
                        it.copy(
                            status = ConnectionStatus.DISCONNECTED,
                            statusDetail = "URLまたはphone_tokenが未設定です"
                        )
                    }
                    updateNotification()
                    delay(5000)
                    continue
                }

                if (!BridgeApiClient.isValidBaseUrl(profile.baseUrl)) {
                    BridgeEventBus.updateState {
                        it.copy(
                            status = ConnectionStatus.DISCONNECTED,
                            statusDetail = "URLの形式が正しくありません"
                        )
                    }
                    updateNotification()
                    delay(5000)
                    continue
                }

                val connectedOnce = try {
                    runSingleSseSession(profile, generation)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    BridgeEventBus.updateState {
                        it.copy(statusDetail = e.message ?: "接続エラー")
                    }
                    BridgeEventBus.addLog("system", "接続エラー: ${e.message ?: "不明なエラー"}")
                    false
                }

                if (!isActive || isShuttingDown) break
                if (generation != connectionGeneration) break
                if (authFailed) {
                    BridgeEventBus.updateState {
                        it.copy(status = ConnectionStatus.DISCONNECTED, statusDetail = "認証エラー: トークンを確認して再接続してください", thinking = false)
                    }
                    updateNotification()
                    break
                }

                attempt = if (connectedOnce) 0 else attempt + 1
                val waitMs = when (attempt) {
                    0 -> 1000L
                    1 -> 2000L
                    2 -> 5000L
                    else -> 15000L
                }
                BridgeEventBus.updateState {
                    it.copy(
                        status = ConnectionStatus.RECONNECTING,
                        statusDetail = "${waitMs / 1000}秒後に再接続します…"
                    )
                }
                updateNotification()
                delay(waitMs)
            }
        }
    }

    private suspend fun runSingleSseSession(profile: ConnectionProfile, generation: Int): Boolean {
        var everConnected = false
        val baseUrl = profile.baseUrl.trim().trimEnd('/')
        val sseUrl = "$baseUrl/api/events?client=phone"
        val httpUrl = sseUrl.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("URLの形式が正しくありません: $baseUrl")

        val request = Request.Builder()
            .url(httpUrl)
            .header("Authorization", "Bearer ${profile.token}")
            .header("Accept", "text/event-stream")
            .build()

        suspendCancellableCoroutine { cont ->
            val factory = EventSources.createFactory(sseClient)
            val listener = object : EventSourceListener() {
                override fun onOpen(eventSource: EventSource, response: Response) {
                    if (generation != connectionGeneration) return
                    everConnected = true
                    if (wakeLock?.isHeld == false) wakeLock?.acquire()
                    synchronized(recentSpeakSeqs) { recentSpeakSeqs.clear() }
                    BridgeEventBus.updateState {
                        it.copy(
                            status = ConnectionStatus.CONNECTED,
                            statusDetail = "接続中 (${profile.name})",
                            lastEventTimeText = LocalTime.now().format(timeFmt)
                        )
                    }
                    BridgeEventBus.addLog("system", "接続完了 (${profile.name})")
                    updateNotification()
                    startHeartbeatLoop(profile)

                    lifecycleScope.launch(Dispatchers.IO) {
                        val voiceRes = BridgeApiClient.fetchVoice(profile.baseUrl, profile.token).getOrNull()
                        if (voiceRes != null) {
                            BridgeEventBus.updateState { st ->
                                st.copy(
                                    currentVoice = voiceRes.first,
                                    availableVoicePresets = if (voiceRes.second.isNotEmpty()) voiceRes.second else st.availableVoicePresets
                                )
                            }
                        }
                        val chRes = BridgeApiClient.fetchChannels(profile.baseUrl, profile.token).getOrNull()
                        if (chRes != null) {
                            BridgeEventBus.updateState { st ->
                                st.copy(
                                    selectedChannel = st.selectedChannel
                                        .takeIf { sel -> chRes.second.any { it.id == sel } }
                                        ?: chRes.first,
                                    availableChannels = chRes.second
                                )
                            }
                        }
                        val residentsGenAtFetch = residentsSseGeneration
                        val residentsRes = BridgeApiClient.fetchChatResidents(profile.baseUrl, profile.token).getOrNull()
                        // fetch中にSSE更新が来ていたら古いfetch結果で上書きしない
                        // （判定と更新をSSE側と同一ロック内で行う）
                        if (residentsRes != null) {
                            synchronized(residentsLock) {
                                if (residentsSseGeneration == residentsGenAtFetch) {
                                    BridgeEventBus.updateState { st ->
                                        st.copy(
                                            chatResidents = residentsRes.chats,
                                            unassignedChatCount = residentsRes.unassignedCount
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                override fun onEvent(
                    eventSource: EventSource,
                    id: String?,
                    type: String?,
                    data: String
                ) {
                    if (generation != connectionGeneration) return
                    BridgeEventBus.updateState {
                        it.copy(lastEventTimeText = LocalTime.now().format(timeFmt))
                    }
                    handleSseEvent(type ?: "message", data)
                }

                override fun onClosed(eventSource: EventSource) {
                    if (generation == connectionGeneration) {
                        heartbeatJob?.cancel()
                        if (wakeLock?.isHeld == true) wakeLock?.release()
                        // 切断したら thinking と字幕ホールドを残さない
                        // （idle が来ないまま最長60秒聞き取り再開できないのを防ぐ）。
                        // スマホ再生中なら isPlaying、PC再生中なら推定再生期限で
                        // ゲートは閉じ続ける。
                        BridgeEventBus.updateState { it.copy(thinking = false) }
                        capSubtitleHoldToEchoGuard()
                    }
                    if (cont.isActive) cont.resume(Unit)
                }

                override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                    if (generation != connectionGeneration) {
                        if (cont.isActive) cont.resume(Unit)
                        return
                    }
                    heartbeatJob?.cancel()
                    if (wakeLock?.isHeld == true) wakeLock?.release()
                    val code = response?.code
                    if (code == 401 || code == 403) authFailed = true
                    val msg = when (code) {
                        401, 403 -> "認証エラー (HTTP $code): トークンを確認してください"
                        else -> t?.message ?: "接続切断 (HTTP ${code ?: "-"})"
                    }
                    BridgeEventBus.updateState { it.copy(statusDetail = msg, thinking = false) }
                    // 切断時は字幕ホールド（最長60秒）を残響ガードまで切り下げる。
                    // PC宛て推定再生期限は、PC側で鳴り続けている可能性があるため保持する。
                    capSubtitleHoldToEchoGuard()
                    BridgeEventBus.addLog("system", "接続障害: $msg")
                    updateNotification()
                    if (cont.isActive) cont.resume(Unit)
                }
            }

            val es = factory.newEventSource(request, listener)
            currentEventSource = es
            cont.invokeOnCancellation {
                heartbeatJob?.cancel()
                es.cancel()
            }
        }
        return everConnected
    }

    private fun startHeartbeatLoop(profile: ConnectionProfile) {
        heartbeatJob?.cancel()
        val hbUrl = "${profile.baseUrl.trim().trimEnd('/')}/api/heartbeat".toHttpUrlOrNull() ?: return
        heartbeatJob = lifecycleScope.launch(Dispatchers.IO) {
            var consecutiveFailures = 0
            while (isActive && !isShuttingDown) {
                if (currentProfile != profile) break
                var failed = false
                try {
                    // 自立モードの「ミュート中・再生中は発火しない」判定用に申告する
                    val stNow = BridgeEventBus.uiState.value
                    val hbBody = JSONObject().apply {
                        put("muted", stNow.localMuted)
                        put("playing", stNow.isPlaying || stNow.queuedCount > 0)
                    }
                    val req = Request.Builder()
                        .url(hbUrl)
                        .header("Authorization", "Bearer ${profile.token}")
                        .post(hbBody.toString().toRequestBody("application/json".toMediaType()))
                        .build()
                    apiClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val hbTime = LocalTime.now().format(timeFmt)
                            val bodyStr = resp.body?.string()
                            val json = bodyStr?.let { runCatching { JSONObject(it) }.getOrNull() }
                            BridgeEventBus.updateState { st ->
                                st.copy(
                                    lastHeartbeatTimeText = hbTime,
                                    routeTarget = json?.optString("target", st.routeTarget) ?: st.routeTarget,
                                    phoneOnline = json?.optBoolean("phone_online", st.phoneOnline) ?: st.phoneOnline,
                                    pcOnline = json?.optBoolean("pc_online", st.pcOnline) ?: st.pcOnline,
                                    jiritsu = json?.optJSONObject("jiritsu")
                                        ?.let { BridgeApiClient.parseJiritsu(it, st.jiritsu) }
                                        ?: st.jiritsu
                                )
                            }
                        } else {
                            failed = true
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed = true
                }
                if (failed) {
                    consecutiveFailures++
                    if (consecutiveFailures >= 2) {
                        if (!authFailed && !isShuttingDown && currentProfile == profile) {
                            reconnectNow()
                        }
                        break
                    }
                } else {
                    consecutiveFailures = 0
                }
                delay(15_000)
            }
        }
    }

    /**
     * 発話ゲートの再評価。thinking・再生中・再生キュー・各期限のいずれかが
     * 生きていればゲートを閉じ（聞き取り停止）、期限が残っていれば
     * その時刻に再評価するタイマーを仕掛ける。
     */
    private fun refreshSpeechGate() {
        synchronized(speechGateLock) { refreshSpeechGateLocked() }
    }

    /** [speechGateLock] 保持下でのみ呼ぶこと。 */
    private fun refreshSpeechGateLocked() {
        val now = System.currentTimeMillis()
        val st = BridgeEventBus.uiState.value
        val deadline = maxOf(subtitleHoldUntilMs, remoteSpeechUntilMs, echoGuardUntilMs)
        val active = st.thinking || st.isPlaying || st.queuedCount > 0 ||
            playbackQueue.isNotEmpty() || now < deadline
        BridgeEventBus.setSpeechGate(active)
        speechGateJob?.cancel()
        speechGateJob = null
        if (active && !isShuttingDown) {
            // 期限が残っていれば期限時刻に、thinking・再生中だけで閉じている
            // 場合は定期再評価する（状態変化が refresh を伴わない経路でも
            // ゲートが張り付かないように）。
            val delayMs = if (deadline > now) deadline - now + 50L else GATE_RECHECK_MS
            speechGateJob = lifecycleScope.launch {
                delay(delayMs)
                refreshSpeechGate()
            }
        }
    }

    private fun holdSubtitleGate(durationMs: Long) {
        synchronized(speechGateLock) {
            val until = System.currentTimeMillis() + durationMs
            if (until > subtitleHoldUntilMs) subtitleHoldUntilMs = until
            refreshSpeechGateLocked()
        }
    }

    /**
     * PC宛て推定再生の期限を延長する。speak 到着で字幕ホールドの
     * 役目（speak 到着待ち）は終わるため、字幕ホールドが推定再生期限
     * より長ければそちらまで切り下げる（idle が来ない場合に PC 経路で
     * 60秒張り付かないように）。
     */
    private fun holdRemoteSpeechGate(untilMs: Long) {
        synchronized(speechGateLock) {
            if (untilMs > remoteSpeechUntilMs) remoteSpeechUntilMs = untilMs
            if (subtitleHoldUntilMs > untilMs) subtitleHoldUntilMs = untilMs
            refreshSpeechGateLocked()
        }
    }

    /**
     * 字幕ホールドを「今＋残響ガード」まで切り下げる。
     * idle が来ない／切断／ミュート／再生終了で、60秒ホールドが
     * そのまま残って聞き取り再開を塞がないようにする。
     */
    private fun capSubtitleHoldToEchoGuard() {
        synchronized(speechGateLock) {
            val cap = System.currentTimeMillis() + AudioRoute.echoGuardMs(this)
            if (subtitleHoldUntilMs > cap) subtitleHoldUntilMs = cap
            refreshSpeechGateLocked()
        }
    }

    /** 字幕ホールドはechoGuardMsで、PC宛て推定再生はPCスピーカー再生のため1500ms固定で切り下げる（ブリッジ側停止時）。 */
    private fun capSpeechHoldsToEchoGuard() {
        synchronized(speechGateLock) {
            val now = System.currentTimeMillis()
            val cap = now + AudioRoute.echoGuardMs(this)
            // PC側ホールドはスマホのイヤホン有無に依存しないため安全側の1500ms固定とする
            val remoteCap = now + ECHO_GUARD_MS
            if (subtitleHoldUntilMs > cap) subtitleHoldUntilMs = cap
            if (remoteSpeechUntilMs > remoteCap) remoteSpeechUntilMs = remoteCap
            refreshSpeechGateLocked()
        }
    }

    /**
     * 再生終了・停止を記録し、残響ガードの間ゲートを閉じ続ける。
     * キューが空なら字幕ホールドも切り下げる（idle 頼みにしない）。
     * 次の文が待っている間は、その文のために張られたホールドを残す。
     * thinking 中でも切り下げてよい: ゲートは thinking 自体で閉じ続け、
     * speaking／字幕／speak 到着でホールドは張り直される。
     */
    private fun onPlaybackEnded() {
        synchronized(speechGateLock) {
            BridgeEventBus.recordPlaybackEnded()
            val cap = System.currentTimeMillis() + AudioRoute.echoGuardMs(this)
            echoGuardUntilMs = cap
            if (playbackQueue.isEmpty() && subtitleHoldUntilMs > cap) {
                subtitleHoldUntilMs = cap
            }
            refreshSpeechGateLocked()
        }
    }

    private fun clearSpeechGate() {
        synchronized(speechGateLock) {
            subtitleHoldUntilMs = 0L
            remoteSpeechUntilMs = 0L
            echoGuardUntilMs = 0L
            speechGateJob?.cancel()
            speechGateJob = null
            BridgeEventBus.setSpeechGate(false)
        }
    }

    /**
     * 現在の出力先で実際に音が出るか。出力なし、またはスマホ宛てで
     * ローカルミュート中は鳴らないのでゲートを張らない。
     * 出力先不明（"-"）は鳴るものとして扱う（安全側）。
     */
    private fun isAudibleRoute(): Boolean {
        val st = BridgeEventBus.uiState.value
        return st.routeTarget != "none" &&
            !(st.routeTarget == "phone" && st.localMuted)
    }

    /** 文字数からの再生時間推定（PC宛て再生のゲート保持用）。 */
    private fun estimateSpeechMs(text: String, playbackSpeed: Float): Long {
        // NaN のまま計算すると推定0msになりゲートが即開放されてしまうため、
        // 異常値は等倍として扱う（呼び出し側でも正規化済みだが二重防御）。
        val speed = if (playbackSpeed.isFinite()) {
            playbackSpeed.coerceIn(0.5f, 2.0f)
        } else {
            1f
        }
        val sec = (text.length / 5.5 / speed + 1.5).coerceIn(1.5, 90.0)
        return (sec * 1000).toLong()
    }

    private fun handleSseEvent(type: String, raw: String) {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
        when (type) {
            "status" -> {
                val state = obj.optString("state", "idle")
                BridgeEventBus.updateState { it.copy(thinking = (state == "thinking")) }
                when (state) {
                    // 思考中・合成中はゲートを閉じる（自立発話の thinking もここ）。
                    // 音が出ない出力先（ミュート中のスマホ宛て等）では張らない。
                    "thinking", "speaking" ->
                        if (isAudibleRoute()) {
                            holdSubtitleGate(SUBTITLE_HOLD_MS)
                        } else {
                            refreshSpeechGate()
                        }
                    // 音声が来ないまま終わった場合に字幕ホールドを残さない。
                    // 再生中・PC宛て推定再生中はそちらの期限で閉じ続ける。
                    "idle" -> capSubtitleHoldToEchoGuard()
                    else -> refreshSpeechGate()
                }
                BridgeEventBus.emitEvent(BridgeEvent.Status(state))
            }
            "subtitle" -> {
                val text = obj.optString("text", "")
                val role = obj.optString("role", "muse")
                // 自己拾い判定用に自分の発話テキストを保持（speak 受信時と条件を統一）
                val stNow = BridgeEventBus.uiState.value
                if (role != "user" && role != "system" &&
                    !(stNow.routeTarget == "phone" && stNow.localMuted)
                ) {
                    BridgeEventBus.recordSpokenText(text)
                }
                // 発話開始の合図として即ゲートを閉じる。音声ミラー等の自発発話は
                // thinking が立たず、字幕→TTS合成→speak到着の間が無防備だった。
                // 音が出ない場合（出力先ミュート／スマホ宛てでローカルミュート）は閉じない。
                if (role == "muse" && isAudibleRoute()) {
                    holdSubtitleGate(SUBTITLE_HOLD_MS)
                }
                BridgeEventBus.updateState { it.copy(lastSubtitle = text) }
                BridgeEventBus.addLog(role, text)
                BridgeEventBus.emitEvent(BridgeEvent.Subtitle(role, text))
            }
            "route_changed" -> {
                val target = obj.optString("target", "-")
                val override = obj.optString("override", "auto")
                val phoneOn = obj.optBoolean("phone_online", false)
                val pcOn = obj.optBoolean("pc_online", false)
                BridgeEventBus.updateState {
                    it.copy(
                        routeTarget = target,
                        phoneOnline = phoneOn,
                        pcOnline = pcOn
                    )
                }
                BridgeEventBus.emitEvent(BridgeEvent.RouteChanged(target, override, phoneOn, pcOn))
            }
            "voice_changed" -> {
                val cur = obj.optString("current", "muse")
                val arr = obj.optJSONArray("presets")
                val presets = if (arr != null) {
                    (0 until arr.length()).mapNotNull { i ->
                        arr.optJSONObject(i)?.let { BridgeApiClient.parseVoicePreset(it) }
                    }
                } else emptyList()

                BridgeEventBus.updateState { state ->
                    state.copy(
                        currentVoice = cur,
                        availableVoicePresets = if (presets.isNotEmpty()) presets else state.availableVoicePresets
                    )
                }
                BridgeEventBus.emitEvent(BridgeEvent.VoiceChanged(cur, presets))
            }
            "jiritsu_changed" -> {
                // 部分JSONでも欠けた項目は現状態を維持する
                BridgeEventBus.updateState {
                    it.copy(jiritsu = BridgeApiClient.parseJiritsu(obj, it.jiritsu))
                }
                BridgeEventBus.emitEvent(
                    BridgeEvent.JiritsuChanged(BridgeEventBus.uiState.value.jiritsu)
                )
            }
            "stop" -> {
                // ブリッジ側停止はPC再生も止まるため、推定再生の期限も切り下げる
                capSpeechHoldsToEchoGuard()
                clearPlaybackAndStop()
                refreshSpeechGate()
            }
            "speak" -> {
                val nowSec = System.currentTimeMillis() / 1000.0
                val rawExpires = if (obj.has("expires_at") && !obj.isNull("expires_at")) {
                    obj.optDouble("expires_at", Double.NaN)
                } else {
                    Double.NaN
                }
                val expiresAt = if (rawExpires.isFinite()) rawExpires else nowSec + FALLBACK_SPEAK_TTL_SEC

                val payload = SpeakPayload(
                    seq = obj.optLong("seq", 0),
                    wavUrl = if (obj.isNull("wav_url")) null else obj.optString("wav_url"),
                    text = obj.optString("text", ""),
                    target = obj.optString("target", "phone"),
                    expiresAtEpochSec = expiresAt,
                    expression = if (obj.isNull("expression")) null else obj.optString("expression"),
                    motion = if (obj.isNull("motion")) null else obj.optString("motion"),
                    pose = if (obj.isNull("pose")) null else obj.optString("pose"),
                    playbackSpeed = obj.optDouble("playback_speed", 1.0)
                        .takeIf { it.isFinite() && it in 0.5..2.0 }?.toFloat() ?: 1f
                )
                synchronized(recentSpeakSeqs) {
                    val key = payload.seq to payload.target
                    if (payload.seq != 0L && recentSpeakSeqs.contains(key)) return
                    if (payload.seq != 0L && payload.target != "none") {
                        recentSpeakSeqs.addLast(key)
                        while (recentSpeakSeqs.size > 64) recentSpeakSeqs.removeFirst()
                    }
                }
                BridgeEventBus.updateState { it.copy(lastSubtitle = payload.text) }
                // 自己拾い判定用。PC再生でも近くのスマホが拾いうるため target は問わない。
                // スマホ宛てでミュート中だけは音が出ないので記録しない。
                if (!(payload.target == "phone" && BridgeEventBus.uiState.value.localMuted)) {
                    BridgeEventBus.recordSpokenText(payload.text)
                }
                // ログ表示はsubtitleイベント側で行う。speakでも追加すると二重表示になる。
                BridgeEventBus.emitEvent(BridgeEvent.Speak(payload))

                // 発話ゲート: 再生開始を待たず speak 到着時点で閉じる。
                // PC宛てはスマホ側 isPlaying が立たないため推定再生時間で保持する。
                when {
                    payload.target == "pc" -> {
                        // PCスピーカーから再生されるためスマホ側イヤホン有無にかかわらず1500ms固定とし自己拾いを防ぐ
                        val until = System.currentTimeMillis() +
                            estimateSpeechMs(payload.text, payload.playbackSpeed) +
                            ECHO_GUARD_MS
                        holdRemoteSpeechGate(until)
                    }
                    payload.target == "phone" &&
                        !BridgeEventBus.uiState.value.localMuted ->
                        holdSubtitleGate(SUBTITLE_HOLD_MS)
                }

                if (payload.target == "phone" && !BridgeEventBus.uiState.value.localMuted && !isShuttingDown) {
                    enqueueSpeak(payload)
                }
            }
            "approval_request" -> {
                val req = ApprovalRequest(
                    id = obj.optString("id", ""),
                    title = obj.optString("title", "承認"),
                    detail = obj.optString("detail", ""),
                    level = obj.optString("level", "L1"),
                    code = obj.optString("code", ""),
                    expiresAtEpochSec = obj.optDouble("expires_at", 0.0)
                )
                if (req.id.isNotBlank()) {
                    BridgeEventBus.updateState { it.copy(pendingApproval = req) }
                    BridgeEventBus.addLog("system", "承認待ち: ${req.title} (${req.level})")
                    BridgeEventBus.emitEvent(BridgeEvent.ApprovalRequested(req))
                    updateNotification()
                }
            }
            "approval_resolved" -> {
                val id = obj.optString("id", "")
                val status = obj.optString("status", "")
                BridgeEventBus.updateState {
                    if (it.pendingApproval?.id == id) it.copy(pendingApproval = null) else it
                }
                BridgeEventBus.emitEvent(BridgeEvent.ApprovalResolved(id, status))
            }
            "error" -> {
                val msg = obj.optString("message", "Unknown error")
                BridgeEventBus.addLog("system", "エラー: $msg")
                BridgeEventBus.emitEvent(BridgeEvent.Error(msg))
            }
            "chat_residents_changed" -> {
                val snap = BridgeApiClient.parseChatResidents(obj)
                synchronized(residentsLock) {
                    residentsSseGeneration++
                    BridgeEventBus.updateState {
                        it.copy(
                            chatResidents = snap.chats,
                            roleCatalog = snap.roles,
                            unassignedChatCount = snap.unassignedCount
                        )
                    }
                }
                BridgeEventBus.emitEvent(BridgeEvent.ChatResidentsChanged(snap))
            }
        }
    }

    private fun enqueueSpeak(payload: SpeakPayload) {
        val nowSec = System.currentTimeMillis() / 1000.0
        if (nowSec > payload.expiresAtEpochSec) return
        while (playbackQueue.size >= MAX_PLAYBACK_QUEUE) {
            val dropped = playbackQueue.pollFirst() ?: break
            discardPrefetch(dropped.seq)
        }
        playbackQueue.addLast(payload)
        BridgeEventBus.updateState { it.copy(queuedCount = playbackQueue.size) }
        refreshSpeechGate()
        playbackSignal.trySend(Unit)
        startPrefetchFromQueue()
    }

    private fun validatedFullUrl(payload: SpeakPayload): okhttp3.HttpUrl? {
        val relUrl = payload.wavUrl ?: return null
        val profile = currentProfile ?: return null
        if (!relUrl.startsWith("/") || relUrl.startsWith("//")) return null
        val baseHttpUrl = profile.baseUrl.trim().toHttpUrlOrNull() ?: return null
        val resolved = baseHttpUrl.resolve(relUrl) ?: return null
        return if (resolved.scheme == baseHttpUrl.scheme &&
            resolved.host == baseHttpUrl.host &&
            resolved.port == baseHttpUrl.port
        ) {
            resolved
        } else {
            null
        }
    }

    private fun startPrefetchFromQueue(excludingSeq: Long? = null) {
        if (isShuttingDown) return
        val nowSec = System.currentTimeMillis() / 1000.0
        val candidates = playbackQueue.toList().take(2).filter {
            it.seq != 0L && it.seq != excludingSeq && nowSec <= it.expiresAtEpochSec
        }
        for (item in candidates) {
            val seq = item.seq
            val fullUrl = validatedFullUrl(item) ?: continue
            val profile = currentProfile ?: continue
            val generation = playbackGeneration
            val file = File(cacheDir, "utter_prefetch_${seq}_${System.currentTimeMillis()}.wav")
            val selfRef = java.util.concurrent.atomic.AtomicReference<Job?>()
            val job = lifecycleScope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                var stored = false
                var call: Call? = null
                try {
                    val wavReq = Request.Builder()
                        .url(fullUrl)
                        .header("Authorization", "Bearer ${profile.token}")
                        .build()
                    val newCall = apiClient.newCall(wavReq)
                    call = newCall
                    synchronized(prefetchLock) { prefetchCalls[seq] = newCall }
                    var ok = false
                    newCall.execute().use { resp ->
                        if (resp.isSuccessful) {
                            resp.body?.byteStream()?.use { input ->
                                file.outputStream().use { output -> input.copyTo(output) }
                            }
                            ok = file.exists() && file.length() > 0L
                        }
                    }
                    if (ok && !isShuttingDown && generation == playbackGeneration) {
                        synchronized(prefetchLock) {
                            if (!isShuttingDown && generation == playbackGeneration &&
                                !prefetchFiles.containsKey(seq)
                            ) {
                                prefetchFiles[seq] = file
                                stored = true
                            }
                        }
                    }
                } catch (_: CancellationException) {
                } catch (_: Exception) {
                } finally {
                    synchronized(prefetchLock) {
                        if (prefetchJobs[seq] === selfRef.get()) {
                            prefetchJobs.remove(seq)
                        }
                        if (prefetchCalls[seq] === call) {
                            prefetchCalls.remove(seq)
                        }
                    }
                    if (!stored) file.delete()
                }
            }
            selfRef.set(job)
            var shouldStart = false
            synchronized(prefetchLock) {
                if (!isShuttingDown && !prefetchJobs.containsKey(seq) &&
                    !prefetchFiles.containsKey(seq)
                ) {
                    prefetchJobs[seq] = job
                    shouldStart = true
                }
            }
            if (shouldStart) {
                job.start()
            } else {
                job.cancel()
            }
        }
    }

    private fun discardPrefetch(seq: Long) {
        val job: Job?
        val call: Call?
        val file: File?
        synchronized(prefetchLock) {
            job = prefetchJobs.remove(seq)
            call = prefetchCalls.remove(seq)
            file = prefetchFiles.remove(seq)
        }
        job?.cancel()
        call?.cancel()
        file?.delete()
    }

    private fun clearAllPrefetch() {
        val jobs: List<Job>
        val calls: List<Call>
        val files: List<File>
        synchronized(prefetchLock) {
            jobs = prefetchJobs.values.toList()
            calls = prefetchCalls.values.toList()
            files = prefetchFiles.values.toList()
            prefetchJobs.clear()
            prefetchCalls.clear()
            prefetchFiles.clear()
        }
        jobs.forEach { it.cancel() }
        calls.forEach { it.cancel() }
        files.forEach { it.delete() }
    }

    private fun startPlaybackLoop() {
        playbackJob = lifecycleScope.launch(Dispatchers.IO) {
            while (playbackSignal.receiveCatching().isSuccess) {
                while (!isShuttingDown) {
                    val item = playbackQueue.pollFirst() ?: break
                    startPrefetchFromQueue(excludingSeq = item.seq)
                    // ダウンロード中も「再生中」扱いにする。文の合間で isPlaying と
                    // queuedCount が同時に0になる隙間があると、ハンズフリーが
                    // 聞き取りを再開して次の文を拾ってしまうため。
                    BridgeEventBus.updateState {
                        it.copy(queuedCount = playbackQueue.size, isPlaying = true)
                    }
                    refreshSpeechGate()
                    val nowSec = System.currentTimeMillis() / 1000.0
                    if (nowSec > item.expiresAtEpochSec) {
                        discardPrefetch(item.seq)
                        if (playbackQueue.isEmpty()) {
                            BridgeEventBus.updateState { it.copy(isPlaying = false) }
                            onPlaybackEnded()
                        }
                        continue
                    }
                    val relUrl = item.wavUrl
                    val profile = currentProfile
                    val fullUrl = if (relUrl != null && profile != null &&
                        relUrl.startsWith("/") && !relUrl.startsWith("//")
                    ) {
                        val baseHttpUrl = profile.baseUrl.trim().toHttpUrlOrNull()
                        val resolved = baseHttpUrl?.resolve(relUrl)
                        if (baseHttpUrl != null && resolved != null &&
                            resolved.scheme == baseHttpUrl.scheme &&
                            resolved.host == baseHttpUrl.host &&
                            resolved.port == baseHttpUrl.port
                        ) {
                            resolved
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                    if (relUrl == null || profile == null || fullUrl == null) {
                        if (playbackQueue.isEmpty()) {
                            BridgeEventBus.updateState { it.copy(isPlaying = false) }
                            onPlaybackEnded()
                        }
                        continue
                    }

                    val playbackGen = playbackGeneration
                    val tempFile = File(cacheDir, "utter_${item.seq}_${System.currentTimeMillis()}.wav")
                    var playbackFile: File? = null
                    try {
                        val prefetchJob: Job? = if (item.seq != 0L) {
                            synchronized(prefetchLock) { prefetchJobs[item.seq] }
                        } else {
                            null
                        }
                        if (prefetchJob != null) {
                            try {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                                    prefetchJob.join()
                                }
                            } catch (_: CancellationException) {
                            }
                        }
                        val prefetchedFile: File? = if (item.seq != 0L) {
                            synchronized(prefetchLock) { prefetchFiles.remove(item.seq) }
                        } else {
                            null
                        }
                        if (prefetchedFile != null) {
                            if (prefetchedFile.exists() && prefetchedFile.length() > 0L) {
                                playbackFile = prefetchedFile
                            } else {
                                prefetchedFile.delete()
                            }
                        }
                        if (playbackFile == null && !isShuttingDown &&
                            playbackGen == playbackGeneration
                        ) {
                            val wavReq = Request.Builder()
                                .url(fullUrl)
                                .header("Authorization", "Bearer ${profile.token}")
                                .build()
                            val call = apiClient.newCall(wavReq)
                            currentDownloadCall = call
                            call.execute().use { resp ->
                                if (!resp.isSuccessful) return@use
                                resp.body?.byteStream()?.use { input ->
                                    tempFile.outputStream().use { output -> input.copyTo(output) }
                                }
                            }
                            if (tempFile.exists() && tempFile.length() > 0L) {
                                playbackFile = tempFile
                            }
                        }
                        val fileToPlay = playbackFile
                        if (fileToPlay != null && !isShuttingDown &&
                            playbackGen == playbackGeneration &&
                            !BridgeEventBus.uiState.value.localMuted
                        ) {
                            playFileAndWait(fileToPlay, item.playbackSpeed, item.text, item.seq)
                        }
                    } catch (_: CancellationException) {
                        return@launch
                    } catch (_: Exception) {
                        // 1文失敗しても次の文へ進む
                    } finally {
                        currentDownloadCall = null
                        tempFile.delete()
                        val playedFile = playbackFile
                        if (playedFile != null && playedFile != tempFile) {
                            playedFile.delete()
                        }
                    }
                    // キューが空なら再生終了として記録（残響ガードの起点）。
                    // 次の文がある場合は isPlaying=true のまま隙間を作らない。
                    if (playbackQueue.isEmpty()) {
                        BridgeEventBus.updateState { it.copy(isPlaying = false) }
                        onPlaybackEnded()
                    }
                }
            }
        }
    }

    private suspend fun playFileAndWait(
        file: File,
        playbackSpeed: Float = 1f,
        text: String = "",
        seq: Long = 0L
    ) {
        val playbackGen = playbackGeneration
        suspendCancellableCoroutine { cont ->
            lifecycleScope.launch(Dispatchers.Main) {
                if (!cont.isActive || isShuttingDown || playbackGen != playbackGeneration ||
                    BridgeEventBus.uiState.value.localMuted
                ) {
                    if (cont.isActive) cont.resume(Unit)
                    return@launch
                }
                BridgeEventBus.updateState { it.copy(isPlaying = true) }
                // 実際に鳴り始めた文として記録（自己拾い類似判定の窓をここから数える）
                BridgeEventBus.recordSpokenText(text)
                updateNotification()

                var playbackFinishedHandled = false
                fun onPlaybackFinished() {
                    if (playbackFinishedHandled) return
                    playbackFinishedHandled = true
                    // 次の文が残っていない通常終了では AudioFocus を明示解放する。
                    // 解放しないと次往復のマイク開始と音声経路が競合しやすい。
                    // 次文が待っている間は隙間を作らないため解放しない。
                    if (playbackQueue.isEmpty()) {
                        runCatching {
                            player.stop()
                            player.clearMediaItems()
                        }
                        Log.d(
                            "MuseSpeech",
                            "playback finished, focus released echoGuardMs=${AudioRoute.echoGuardMs(this@MuseBridgeService)}"
                        )
                    }
                    if (seq > 0L && !isShuttingDown) {
                        val profile = currentProfile
                        if (profile != null) {
                            lifecycleScope.launch(Dispatchers.IO) {
                                BridgeApiClient.notifyPlaybackFinished(
                                    profile.baseUrl, profile.token, seq
                                )
                            }
                        }
                    }
                    // 次の文が待っている間は再生中扱いのままにして隙間を作らない
                    BridgeEventBus.updateState {
                        it.copy(isPlaying = playbackQueue.isNotEmpty())
                    }
                    onPlaybackEnded()
                    // 終了時点から類似判定の窓を数え直す
                    BridgeEventBus.recordSpokenText(text)
                    if (!isShuttingDown) updateNotification()
                }

                var startedNotified = false
                val listener = object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        // 実際に鳴り始めた時点でブリッジへ通知し、WebView側の
                        // 口パク・表情・モーション開始を音声に合わせる。
                        if (isPlaying && !startedNotified && seq > 0L) {
                            startedNotified = true
                            val profile = currentProfile ?: return
                            lifecycleScope.launch(Dispatchers.IO) {
                                BridgeApiClient.notifyPlaybackStarted(
                                    profile.baseUrl, profile.token, seq
                                )
                            }
                        }
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) {
                            player.removeListener(this)
                            onPlaybackFinished()
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        player.removeListener(this)
                        onPlaybackFinished()
                        if (cont.isActive) cont.resume(Unit)
                    }
                }
                player.addListener(listener)
                player.setPlaybackSpeed(playbackSpeed)
                player.setMediaItem(MediaItem.fromUri(file.toURI().toString()))
                player.prepare()
                player.play()

                cont.invokeOnCancellation {
                    lifecycleScope.launch(Dispatchers.Main) {
                        player.removeListener(listener)
                        player.stop()
                        BridgeEventBus.updateState { it.copy(isPlaying = false) }
                        onPlaybackEnded()
                        if (!isShuttingDown) updateNotification()
                    }
                }
            }
        }
    }

    private fun clearPlaybackAndStop(updateNotif: Boolean = true) {
        playbackGeneration++
        playbackQueue.clear()
        clearAllPrefetch()
        currentDownloadCall?.cancel()
        currentDownloadCall = null
        val stopAction = {
            runCatching {
                player.stop()
                player.clearMediaItems()
            }
            BridgeEventBus.updateState { it.copy(isPlaying = false, queuedCount = 0) }
            // 停止直後の残響を拾わないよう再生終了として記録
            onPlaybackEnded()
            if (updateNotif && !isShuttingDown) {
                updateNotification()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            stopAction()
        } else {
            lifecycleScope.launch(Dispatchers.Main) { stopAction() }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Muse 音声ストリーミング",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(overrideText: String? = null): Notification {
        val state = BridgeEventBus.uiState.value
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, MuseBridgeService::class.java).setAction(ACTION_STOP_PLAYBACK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val muteIntent = PendingIntent.getService(
            this, 2,
            Intent(this, MuseBridgeService::class.java).setAction(ACTION_TOGGLE_MUTE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val shutdownIntent = PendingIntent.getService(
            this, 3,
            Intent(this, MuseBridgeService::class.java).setAction(ACTION_SHUTDOWN),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val text = overrideText ?: buildString {
            append(state.statusDetail)
            if (state.localMuted) append(" [ミュート中]")
            else if (state.isPlaying) append(" [再生中]")
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Muse Voice Bridge")
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setRequestPromotedOngoing(true)
            .setShortCriticalText(if (state.isPlaying) "再生中" else if (state.thinking) "考え中" else "待機中")
            .addAction(0, if (state.localMuted) "ミュート解除" else "ミュート", muteIntent)
            .addAction(0, "停止", stopIntent)
            .addAction(0, "終了", shutdownIntent)
        if (HyperIslandNotification.isSupported(this)) {
            try {
                val hyper = HyperIslandNotification.Builder(this, "muse_voice", "Muse Voice")
                    .setBaseInfo(title = "Muse Voice", content = text, pictureKey = "icon_muse")
                    .addPicture(HyperPicture("icon_muse", this, android.R.drawable.ic_btn_speak_now))
                    .setSmallIsland("icon_muse")
                    .setEnableFloat(false)
                    .setBigIslandInfo(left = ImageTextInfoLeft(type = 1, picInfo = PicInfo(type = 1, pic = "miui.focus.pic_icon_muse"), textInfo = TextInfo(title = "Muse Voice", content = text)))
                    .setIslandConfig(priority = 2, dismissible = false)
                builder.addExtras(hyper.buildResourceBundle())
                val notification = builder.build()
                notification.extras.putString("miui.focus.param", hyper.buildJsonParam())
                return notification
            } catch (_: Exception) {
                // HyperOS以外・非対応では通常通知に落とす
            }
        }
        return builder.build()
    }

    private fun updateNotification() {
        if (isShuttingDown) return
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
    }
}
