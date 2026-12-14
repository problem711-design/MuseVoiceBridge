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
import com.muse.voicebridge.model.VoicePreset
import com.muse.voicebridge.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
    private val recentSpeakSeqs = ArrayDeque<Long>()
    private var heartbeatJob: Job? = null
    private var currentEventSource: EventSource? = null
    @Volatile
    private var currentProfile: ConnectionProfile? = null
    @Volatile
    private var isShuttingDown = false
    private val playbackQueue = ConcurrentLinkedDeque<SpeakPayload>()
    private val playbackSignal = Channel<Unit>(Channel.CONFLATED)

    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.JAPAN)

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (!isShuttingDown && !authFailed && BridgeEventBus.uiState.value.status != ConnectionStatus.CONNECTED) {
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
            acquire(60 * 60 * 1000L)
        }

        player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                true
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
                if (muted) clearPlaybackAndStop()
                updateNotification()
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
        runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
        connectionJob?.cancel()
        heartbeatJob?.cancel()
        currentEventSource?.cancel()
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
        connectionJob?.cancel()
        heartbeatJob?.cancel()
        currentEventSource?.cancel()
        currentEventSource = null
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
        runCatching {
            cacheDir.listFiles { file ->
                file.isFile && file.name.startsWith("utter_") && file.name.endsWith(".wav")
            }?.forEach { it.delete() }
        }
    }

    @Synchronized
    private fun reconnectNow() {
        if (isShuttingDown) return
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
                                    selectedChannel = chRes.first,
                                    availableChannels = chRes.second
                                )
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
                    heartbeatJob?.cancel()
                    if (cont.isActive) cont.resume(Unit)
                }

                override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                    if (generation != connectionGeneration) {
                        if (cont.isActive) cont.resume(Unit)
                        return
                    }
                    heartbeatJob?.cancel()
                    val code = response?.code
                    if (code == 401 || code == 403) authFailed = true
                    val msg = when (code) {
                        401, 403 -> "認証エラー (HTTP $code): トークンを確認してください"
                        else -> t?.message ?: "接続切断 (HTTP ${code ?: "-"})"
                    }
                    BridgeEventBus.updateState { it.copy(statusDetail = msg, thinking = false) }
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
            while (isActive && !isShuttingDown) {
                runCatching {
                    val req = Request.Builder()
                        .url(hbUrl)
                        .header("Authorization", "Bearer ${profile.token}")
                        .post("{}".toRequestBody("application/json".toMediaType()))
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
                                    pcOnline = json?.optBoolean("pc_online", st.pcOnline) ?: st.pcOnline
                                )
                            }
                        }
                    }
                }
                if (wakeLock?.isHeld == false) wakeLock?.acquire(60 * 60 * 1000L)
                delay(15_000)
            }
        }
    }

    private fun handleSseEvent(type: String, raw: String) {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
        when (type) {
            "status" -> {
                val state = obj.optString("state", "idle")
                BridgeEventBus.updateState { it.copy(thinking = (state == "thinking")) }
                BridgeEventBus.emitEvent(BridgeEvent.Status(state))
            }
            "subtitle" -> {
                val text = obj.optString("text", "")
                val role = obj.optString("role", "muse")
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
                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                        val id = o.optString("id", "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        VoicePreset(id, o.optString("label", id))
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
            "stop" -> clearPlaybackAndStop()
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
                    if (payload.seq != 0L && recentSpeakSeqs.contains(payload.seq)) return
                    if (payload.seq != 0L) {
                        recentSpeakSeqs.addLast(payload.seq)
                        while (recentSpeakSeqs.size > 64) recentSpeakSeqs.removeFirst()
                    }
                }
                BridgeEventBus.updateState { it.copy(lastSubtitle = payload.text) }
                // ログ表示はsubtitleイベント側で行う。speakでも追加すると二重表示になる。
                BridgeEventBus.emitEvent(BridgeEvent.Speak(payload))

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
        }
    }

    private fun enqueueSpeak(payload: SpeakPayload) {
        val nowSec = System.currentTimeMillis() / 1000.0
        if (nowSec > payload.expiresAtEpochSec) return
        while (playbackQueue.size >= MAX_PLAYBACK_QUEUE) {
            playbackQueue.pollFirst()
        }
        playbackQueue.addLast(payload)
        BridgeEventBus.updateState { it.copy(queuedCount = playbackQueue.size) }
        playbackSignal.trySend(Unit)
    }

    private fun startPlaybackLoop() {
        lifecycleScope.launch(Dispatchers.IO) {
            while (playbackSignal.receiveCatching().isSuccess) {
                while (!isShuttingDown) {
                    val item = playbackQueue.pollFirst() ?: break
                    BridgeEventBus.updateState { it.copy(queuedCount = playbackQueue.size) }
                    val nowSec = System.currentTimeMillis() / 1000.0
                    if (nowSec > item.expiresAtEpochSec) continue
                    val relUrl = item.wavUrl ?: continue
                    val profile = currentProfile ?: continue
                    val fullUrl = "${profile.baseUrl.trim().trimEnd('/')}$relUrl".toHttpUrlOrNull() ?: continue

                    val tempFile = File(cacheDir, "utter_${item.seq}_${System.currentTimeMillis()}.wav")
                    try {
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
                        if (!tempFile.exists() || tempFile.length() == 0L || isShuttingDown) continue
                        playFileAndWait(tempFile, item.playbackSpeed)
                    } catch (_: CancellationException) {
                        return@launch
                    } catch (_: Exception) {
                        // 1文失敗しても次の文へ進む
                    } finally {
                        currentDownloadCall = null
                        tempFile.delete()
                    }
                }
            }
        }
    }

    private suspend fun playFileAndWait(file: File, playbackSpeed: Float = 1f) {
        suspendCancellableCoroutine { cont ->
            lifecycleScope.launch(Dispatchers.Main) {
                if (isShuttingDown) {
                    if (cont.isActive) cont.resume(Unit)
                    return@launch
                }
                BridgeEventBus.updateState { it.copy(isPlaying = true) }
                updateNotification()

                val listener = object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) {
                            player.removeListener(this)
                            BridgeEventBus.updateState { it.copy(isPlaying = false) }
                            if (!isShuttingDown) updateNotification()
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        player.removeListener(this)
                        BridgeEventBus.updateState { it.copy(isPlaying = false) }
                        if (!isShuttingDown) updateNotification()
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
                        if (!isShuttingDown) updateNotification()
                    }
                }
            }
        }
    }

    private fun clearPlaybackAndStop(updateNotif: Boolean = true) {
        playbackQueue.clear()
        currentDownloadCall?.cancel()
        currentDownloadCall = null
        val stopAction = {
            runCatching {
                player.stop()
                player.clearMediaItems()
            }
            BridgeEventBus.updateState { it.copy(isPlaying = false, queuedCount = 0) }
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

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Muse Voice Bridge")
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(0, if (state.localMuted) "ミュート解除" else "ミュート", muteIntent)
            .addAction(0, "停止", stopIntent)
            .addAction(0, "終了", shutdownIntent)
            .build()
    }

    private fun updateNotification() {
        if (isShuttingDown) return
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
    }
}
