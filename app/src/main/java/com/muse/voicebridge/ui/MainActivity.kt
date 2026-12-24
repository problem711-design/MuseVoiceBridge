package com.muse.voicebridge.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.muse.voicebridge.api.BridgeApiClient
import com.muse.voicebridge.bus.BridgeEventBus
import com.muse.voicebridge.speech.AudioRoute
import com.muse.voicebridge.data.AvatarStore
import com.muse.voicebridge.data.ProfileStore
import com.muse.voicebridge.model.AvatarInfo
import com.muse.voicebridge.model.ChatResidentPatch
import com.muse.voicebridge.model.ChatResidentsSnapshot
import com.muse.voicebridge.model.ConnectionProfile
import com.muse.voicebridge.model.ConnectionStatus
import com.muse.voicebridge.model.LogMessage
import com.muse.voicebridge.model.ServiceUiState
import com.muse.voicebridge.service.MuseBridgeService
import com.muse.voicebridge.speech.HandsFreeController
import com.muse.voicebridge.speech.HandsFreeState
import com.muse.voicebridge.speech.SpeechRecognizerHelper
import com.muse.voicebridge.ui.theme.MuseVoiceBridgeTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var speechHelper: SpeechRecognizerHelper

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (!isGranted) {
            Toast.makeText(
                this,
                "通知許可がないため常駐ステータス通知が表示されません",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        speechHelper = SpeechRecognizerHelper(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        val store = ProfileStore(applicationContext)
        if (savedInstanceState == null) {
            startBridgeService(MuseBridgeService.ACTION_START)
        }

        setContent {
            MuseVoiceBridgeTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    MainScreen(
                        store = store,
                        speechHelper = speechHelper,
                        onServiceAction = { action -> startBridgeService(action) },
                        onExitApp = { exitApplicationCompletely() }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        speechHelper.destroy()
        if (isFinishing && !isChangingConfigurations) {
            stopService(Intent(this, MuseBridgeService::class.java))
        }
        super.onDestroy()
    }

    private fun startBridgeService(action: String) {
        val intent = Intent(this, MuseBridgeService::class.java).setAction(action)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun exitApplicationCompletely() {
        stopService(Intent(this, MuseBridgeService::class.java))
        finishAndRemoveTask()
    }
}

@Composable
private fun MainScreen(
    store: ProfileStore,
    speechHelper: SpeechRecognizerHelper,
    onServiceAction: (String) -> Unit,
    onExitApp: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uiState by BridgeEventBus.uiState.collectAsState()

    var showSettingsDialog by rememberSaveable { mutableStateOf(false) }
    var showExitDialog by rememberSaveable { mutableStateOf(false) }
    var autoSendSpeech by rememberSaveable { mutableStateOf(true) }
    var inputText by rememberSaveable { mutableStateOf("") }
    var isSending by remember { mutableStateOf(false) }
    // アバター表示・自動送信は基本オン前提（切替は設定画面側）
    var showAvatar by rememberSaveable { mutableStateOf(true) }
    // 会話ログ: 通常は限界まで透過、タップ/入力フォーカスでハッキリ表示
    var logClear by remember { mutableStateOf(false) }
    var inputFocused by remember { mutableStateOf(false) }
    var approvalRecognized by remember { mutableStateOf("") }
    var activeProfile by remember { mutableStateOf<ConnectionProfile?>(null) }
    val avatarStore = remember { AvatarStore(context) }
    var availableAvatars by remember { mutableStateOf<List<AvatarInfo>>(emptyList()) }
    var downloadedAvatars by remember { mutableStateOf(avatarStore.downloadedIds()) }
    var selectedAvatarId by remember { mutableStateOf(avatarStore.selectedAvatarId) }
    var approvalRespondingId by remember { mutableStateOf<String?>(null) }
    var avatarCookieToken by remember { mutableStateOf<String?>(null) }
    var avatarWebView by remember { mutableStateOf<WebView?>(null) }
    var avatarBusy by remember { mutableStateOf(false) }
    var lastAvatarProfileId by remember { mutableStateOf<String?>(null) }
    // 保存済みIDがある場合は即時解決済みとし、無い初回は fetchAvatars の
    // 成否が分かるまで WebView の生成を遅らせて二重ロードを防ぐ。
    var avatarSelectionResolved by remember { mutableStateOf(avatarStore.selectedAvatarId != null) }
    LaunchedEffect(activeProfile, uiState.status) {
        val profile = activeProfile ?: return@LaunchedEffect
        if (profile.token.isBlank() || !BridgeApiClient.isValidBaseUrl(profile.baseUrl)) {
            avatarSelectionResolved = true
            return@LaunchedEffect
        }
        // 接続先が変わった場合に前の接続先の一覧を残さない（切断だけでは消さない）
        if (lastAvatarProfileId != profile.id) {
            val isFirstProfile = lastAvatarProfileId == null
            lastAvatarProfileId = profile.id
            if (!isFirstProfile) {
                availableAvatars = emptyList()
                selectedAvatarId = null
                avatarSelectionResolved = false
            }
        }
        if (uiState.status != ConnectionStatus.CONNECTED) return@LaunchedEffect
        if (avatarCookieToken != null && avatarCookieToken != profile.token) {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        }
        avatarCookieToken = profile.token
        BridgeApiClient.fetchAvatars(profile.baseUrl, profile.token).onSuccess { (current, list) ->
            availableAvatars = list
            if (selectedAvatarId == null) {
                selectedAvatarId = current ?: list.firstOrNull()?.id
            }
            avatarSelectionResolved = true
        }.onFailure { err ->
            avatarSelectionResolved = true
            BridgeEventBus.addLog("system", "アバター一覧の取得失敗: ${err.message}")
        }
    }
    LaunchedEffect(showSettingsDialog) { if (!showSettingsDialog) activeProfile = store.getActiveProfile() }
    // SSE の status:idle を取りこぼしても thinking が張り付かないよう時間で解除する
    LaunchedEffect(uiState.thinking) {
        if (uiState.thinking) {
            kotlinx.coroutines.delay(120_000)
            BridgeEventBus.updateState { if (it.thinking) it.copy(thinking = false) else it }
        }
    }
    DisposableEffect(context) {
        val activity = context as? ComponentActivity
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> avatarWebView?.onPause()
                Lifecycle.Event.ON_RESUME -> avatarWebView?.onResume()
                else -> Unit
            }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }

    fun sendTalkMessage(textToSend: String) {
        if (textToSend.isBlank() || isSending) return
        val currentText = textToSend.trim()
        inputText = ""
        isSending = true
        BridgeEventBus.addLog("user", currentText)
        BridgeEventBus.updateState { it.copy(thinking = true) }

        scope.launch {
            val profile = store.getActiveProfile()
            val res = BridgeApiClient.sendTalk(
                baseUrl = profile.baseUrl,
                token = profile.token,
                text = currentText,
                channel = uiState.selectedChannel
            )
            isSending = false
            res.onFailure { err ->
                BridgeEventBus.addLog("system", "送信失敗: ${err.message}")
                BridgeEventBus.updateState { it.copy(thinking = false) }
            }
        }
    }

    val handsFree = remember {
        HandsFreeController(
            helper = speechHelper,
            scope = scope,
            onUtterance = { text ->
                if (autoSendSpeech) sendTalkMessage(text) else inputText = text
            },
            isBusy = {
                // Composeの再描画を待たず最新状態を直読みする（遅れると再生開始を
                // 見逃して自分の声を拾うため）。発話ゲート（字幕到着〜再生終了＋
                // 残響ガード、PC宛て再生含む）も busy 扱いにする。
                val st = BridgeEventBus.uiState.value
                st.thinking || st.isPlaying || st.queuedCount > 0 ||
                    st.pendingApproval != null || BridgeEventBus.speechGate.value
            },
            speechGate = BridgeEventBus.speechGate,
            echoGuardMs = { AudioRoute.echoGuardMs(context) },
            onError = { err -> BridgeEventBus.addLog("system", "ハンズフリー停止: $err") },
            recentSpokenTexts = { BridgeEventBus.recentSpokenTexts() },
            lastPlaybackEndedAtMs = { BridgeEventBus.lastPlaybackEndedAtMs() },
            onEchoDiscarded = { text ->
                BridgeEventBus.addLog(
                    "system",
                    "自己拾い防止のため破棄: 「${text.take(40)}」"
                )
            }
        )
    }
    val handsFreeState by handsFree.state.collectAsState()
    DisposableEffect(Unit) { onDispose { handsFree.stop() } }

    val handsFreePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            handsFree.start()
        } else {
            Toast.makeText(context, "マイクの使用許可が必要です", Toast.LENGTH_SHORT).show()
        }
    }

    fun selectAvatar(avatar: AvatarInfo) {
        val previousAvatarId = selectedAvatarId
        selectedAvatarId = avatar.id
        avatarStore.selectedAvatarId = avatar.id
        scope.launch {
            val profile = store.getActiveProfile()
            val res = BridgeApiClient.setAvatar(profile.baseUrl, profile.token, avatar.id)
            if (!res.getOrDefault(false)) {
                // ブリッジ側と食い違ったままにしない
                if (selectedAvatarId == avatar.id) {
                    selectedAvatarId = previousAvatarId
                    avatarStore.selectedAvatarId = previousAvatarId
                }
                BridgeEventBus.addLog("system", "アバター切替をブリッジへ通知できませんでした")
            }
        }
    }

    fun downloadSelectedAvatar() {
        val selected = availableAvatars.firstOrNull { it.id == selectedAvatarId } ?: return
        // 取得済みでも再ダウンロード（素材更新）できる。ローカル再生が
        // 古い素材のままにならないための導線。
        if (avatarBusy) return
        avatarBusy = true
        scope.launch {
            val profile = store.getActiveProfile()
            val res = avatarStore.downloadAvatar(profile.baseUrl, profile.token, selected)
            avatarBusy = false
            res.onSuccess { count ->
                downloadedAvatars = avatarStore.downloadedIds()
                selectedAvatarId = avatarStore.selectedAvatarId ?: selectedAvatarId
                BridgeEventBus.addLog("system", "アバター「${selected.label}」を追加しました（${count}ファイル）")
            }.onFailure { err ->
                BridgeEventBus.addLog("system", "アバター取得失敗: ${err.message}")
            }
        }
    }

    val backState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(
        state = backState,
        isBackEnabled = !showSettingsDialog && !showExitDialog,
        onBackCompleted = { showExitDialog = true }
    )

    LaunchedEffect(logClear, inputFocused) {
        if (logClear && !inputFocused) {
            kotlinx.coroutines.delay(6000)
            logClear = false
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Top Header: 接続ステータス / ミュート / ハンズフリー / Voiceタイプ
        // (+ 設定画面への入口だけ残す。他は全て設定画面へ格納)
        TopHeaderBar(
            uiState = uiState,
            handsFreeState = handsFreeState,
            onToggleHandsFree = { on ->
                if (on) {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                        == PackageManager.PERMISSION_GRANTED
                    ) handsFree.start() else handsFreePermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    handsFree.stop()
                }
            },
            onToggleMute = { onServiceAction(MuseBridgeService.ACTION_TOGGLE_MUTE) },
            onSelectVoice = { presetId ->
                scope.launch {
                    val profile = store.getActiveProfile()
                    val res = BridgeApiClient.setVoice(profile.baseUrl, profile.token, presetId)
                    if (res.getOrDefault(false)) {
                        BridgeEventBus.updateState { it.copy(currentVoice = presetId) }
                        BridgeEventBus.addLog("system", "ボイスを変更しました ($presetId)")
                    } else {
                        BridgeEventBus.addLog("system", "ボイス切替失敗")
                    }
                }
            },
            onOpenSettings = { showSettingsDialog = true },
            onOpenMuseApp = {
                val launch = context.packageManager.getLaunchIntentForPackage("com.facebook.aura")
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launch)
                } else {
                    Toast.makeText(context, "Museアプリが見つかりません", Toast.LENGTH_SHORT).show()
                }
            }
        )

        // Stage: avatar + conversation log share one area (no hard boundary).
        // Avatar occupies the left, the log overlays the right as a
        // translucent panel so speech text never covers the avatar's torso.
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            HangarBackground(modifier = Modifier.fillMaxSize())

            if (showAvatar) {
                val profile = activeProfile
                if (profile != null && profile.token.isNotBlank() && BridgeApiClient.isValidBaseUrl(profile.baseUrl) && avatarSelectionResolved) {
                    androidx.compose.runtime.key(
                        profile.baseUrl,
                        profile.token
                    ) {
                        val lastLoadedAvatarState = androidx.compose.runtime.remember {
                            androidx.compose.runtime.mutableStateOf(
                                selectedAvatarId to (selectedAvatarId in downloadedAvatars)
                            )
                        }
                        AndroidView(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .fillMaxWidth(0.72f)
                                .fillMaxHeight(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    avatarWebView = this
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.mediaPlaybackRequiresUserGesture = false
                                    // アバター素材はダウンロード済みローカルから
                                    // 返す（未取得分はブリッジ配信へフォールバック）
                                    webViewClient = AvatarLocalWebViewClient(
                                        localFiles = avatarStore.localFiles,
                                        bridgeBaseUrl = profile.baseUrl,
                                        selectedAvatarId = { selectedAvatarId }
                                    )
                                    // Let the hangar background show through;
                                    // embed=phone CSS is transparent too.
                                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                                    loadUrl(
                                        profile.baseUrl.trim().trimEnd('/') + "/avatar/?embed=phone" +
                                            (selectedAvatarId?.let { "&avatar=${Uri.encode(it)}" } ?: ""),
                                        mapOf("Authorization" to "Bearer ${profile.token}")
                                    )
                                }
                            },
                            update = { webView ->
                                val currentAvatarState =
                                    selectedAvatarId to (selectedAvatarId in downloadedAvatars)
                                if (lastLoadedAvatarState.value != currentAvatarState) {
                                    lastLoadedAvatarState.value = currentAvatarState
                                    webView.loadUrl(
                                        profile.baseUrl.trim().trimEnd('/') + "/avatar/?embed=phone" +
                                            (selectedAvatarId?.let { "&avatar=${Uri.encode(it)}" } ?: ""),
                                        mapOf("Authorization" to "Bearer ${profile.token}")
                                    )
                                }
                            },
                            onRelease = {
                                if (avatarWebView === it) avatarWebView = null
                                it.destroy()
                            }
                        )
                    }
                } else {
                    if (avatarSelectionResolved) {
                        Text(
                            "接続先が未設定です",
                            modifier = Modifier.align(Alignment.CenterStart)
                                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                                .padding(12.dp),
                            fontSize = 12.sp
                        )
                    }
                }
            }

            // Conversation log: right-side panel, as transparent as it can
            // be while still readable, so it does not fight the avatar.
            // Tap toggles a clear (near-opaque) view; focusing the input
            // also clears it. Reverts after 6s or on re-tap.
            // ime/navigation insets pad ONLY this panel: the avatar behind
            // it never resizes for the keyboard.
            val logEffectiveClear = logClear || inputFocused
            val panelAlpha by animateFloatAsState(
                targetValue = if (logEffectiveClear) 0.55f else 0.20f,
                animationSpec = tween(250), label = "logPanelAlpha"
            )
            val logContentAlpha by animateFloatAsState(
                targetValue = if (logEffectiveClear) 1f else 0.55f,
                animationSpec = tween(250), label = "logContentAlpha"
            )
            val bubbleAlpha by animateFloatAsState(
                targetValue = if (logEffectiveClear) 0.92f else 0.55f,
                animationSpec = tween(250), label = "logBubbleAlpha"
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxWidth(if (showAvatar) 0.54f else 1f)
                    .fillMaxHeight()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            if (showAvatar) WindowInsetsSides.End else WindowInsetsSides.Horizontal
                        )
                    )
                    .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                    .padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
                    .clip(LogPanelShape)
                    .background(Color.Black.copy(alpha = panelAlpha))
                    .border(1.dp, Color.White.copy(alpha = 0.15f), LogPanelShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { logClear = !logClear }
                    .padding(horizontal = 8.dp)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        ChatLogView(
                            logs = uiState.logs,
                            compact = showAvatar,
                            bubbleAlpha = bubbleAlpha,
                            modifier = Modifier.fillMaxSize().alpha(logContentAlpha)
                        )
                    }
                    // 入力欄はログ末尾の小さなブランク吹き出し＋送信ボタン。
                    // マイクボタンは廃止（ハンズフリートグルで代替）。
                    LogInputBubble(
                        inputText = inputText,
                        onInputTextChange = { inputText = it },
                        thinking = uiState.thinking,
                        isSending = isSending,
                        onFocusChanged = { inputFocused = it },
                        onSendClick = { sendTalkMessage(inputText) }
                    )
                }
            }

            // クレジット表記（例: VOICEVOX:ずんだもん）はレイアウト行を
            // 増やさず、背景上部へ重ねる。目立たせすぎないが、隠す意図に
            // 見えないよう読める濃さを保つ。
            val creditText = uiState.availableVoicePresets
                .firstOrNull { it.id == uiState.currentVoice }?.credit
            if (!creditText.isNullOrBlank()) {
                Text(
                    text = creditText,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                        .padding(start = 8.dp, top = 6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.25f))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                    fontSize = 10.sp,
                    color = Color.White.copy(alpha = 0.60f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    uiState.pendingApproval?.let { approval ->
        fun respondApproval(decision: String, code: String?, via: String) {
            if (approvalRespondingId == approval.id) return
            approvalRespondingId = approval.id
            speechHelper.stopListening()
            scope.launch {
                try {
                    val profile = store.getActiveProfile()
                    val res = BridgeApiClient.respondApproval(
                        profile.baseUrl, profile.token, approval.id, decision, code, via
                    )
                    val http = res.getOrNull()
                    if (http == 200 || http == 409 || http == 410) {
                        BridgeEventBus.updateState {
                            if (it.pendingApproval?.id == approval.id) it.copy(pendingApproval = null) else it
                        }
                        approvalRecognized = ""
                    } else if (approval.expiresAtEpochSec > 0.0 && System.currentTimeMillis() / 1000.0 > approval.expiresAtEpochSec) {
                        BridgeEventBus.updateState {
                            if (it.pendingApproval?.id == approval.id) it.copy(pendingApproval = null) else it
                        }
                        approvalRecognized = ""
                    } else {
                        BridgeEventBus.addLog("system", "承認応答に失敗 (HTTP ${http ?: "-"})")
                    }
                } finally {
                    if (approvalRespondingId == approval.id) approvalRespondingId = null
                }
            }
        }
        // 承認待ちの間だけ声を聞く。相槌だけでは進めない。
        LaunchedEffect(approval.id) {
            val approvalEffectScope = this
            approvalRecognized = ""
            // 認識器の奪い合いを避けるため、承認中はハンズフリーを止める（再開は手動）
            if (handsFreeState != HandsFreeState.OFF) {
                handsFree.stop()
                BridgeEventBus.addLog("system", "承認のためハンズフリーを停止しました")
            }
            if (approval.level == "L3") return@LaunchedEffect
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED
            ) return@LaunchedEffect
            var listenRetries = 0
            fun listenOnce() {
                if (BridgeEventBus.uiState.value.pendingApproval?.id != approval.id) return
                speechHelper.startListening(
                    onPartialResult = { approvalRecognized = it },
                    onFinalResult = { text ->
                        approvalRecognized = text
                        val normalized = text.replace(" ", "").replace("　", "")
                        val digitMap = mapOf('０' to '0','１' to '1','２' to '2','３' to '3','４' to '4','５' to '5','６' to '6','７' to '7','８' to '8','９' to '9','零' to '0','一' to '1','二' to '2','三' to '3','四' to '4','五' to '5','六' to '6','七' to '7','八' to '8','九' to '9')
                        val digits = normalized.mapNotNull { digitMap[it] ?: it.takeIf { c -> c.isDigit() } }.joinToString("")
                        val isNegative = listOf(
                            "承認しない", "承認しません", "承認はしない", "承認はしません",
                            "しない", "しません", "無理", "ダメ", "だめ",
                            "キャンセル", "中止", "やめて", "却下"
                        ).any { normalized.contains(it) }
                        val hasApproveWord = normalized.contains("承認")
                        when {
                            isNegative ->
                                respondApproval("reject", null, "voice")
                            approval.level == "L2" && hasApproveWord && digits == approval.code ->
                                respondApproval("approve", approval.code, "voice")
                            approval.level == "L1" && hasApproveWord ->
                                respondApproval("approve", null, "voice")
                            else -> {
                                BridgeEventBus.addLog("system", "相槌として聞きました。承認は未実行です")
                                listenOnce()
                            }
                        }
                    },
                    onErrorMsg = {
                        if (++listenRetries <= 10) {
                            approvalEffectScope.launch {
                                kotlinx.coroutines.delay(1000)
                                listenOnce()
                            }
                        }
                    },
                    onNoSpeech = {
                        // 無音タイムアウトはエラー上限とは分離し、承認が有効な間だけ再開する
                        approvalEffectScope.launch {
                            kotlinx.coroutines.delay(1000)
                            listenOnce()
                        }
                    }
                )
            }
            listenOnce()
        }
        DisposableEffect(approval.id) {
            onDispose { speechHelper.stopListening() }
        }
        ApprovalDialog(
            request = approval,
            recognizedText = approvalRecognized,
            onApproveTap = { respondApproval("approve", null, "tap") },
            onReject = { respondApproval("reject", null, "tap") }
        )
    }

    if (showSettingsDialog) {
        SettingsDialog(
            store = store,
            uiState = uiState,
            autoSendSpeech = autoSendSpeech,
            onToggleAutoSend = { autoSendSpeech = it },
            showAvatar = showAvatar,
            onToggleShowAvatar = { showAvatar = it },
            availableAvatars = availableAvatars,
            selectedAvatarId = selectedAvatarId,
            downloadedAvatars = downloadedAvatars,
            avatarBusy = avatarBusy,
            onSelectAvatar = { selectAvatar(it) },
            onDownloadAvatar = { downloadSelectedAvatar() },
            onSelectChannel = { chId ->
                BridgeEventBus.updateState { it.copy(selectedChannel = chId) }
            },
            onSetJiritsu = { enabled, intervalMin ->
                scope.launch {
                    val profile = store.getActiveProfile()
                    val res = BridgeApiClient.setJiritsu(
                        profile.baseUrl, profile.token,
                        enabled = enabled, intervalMin = intervalMin,
                        // 応答が部分JSONでも欠けた項目は現状態を維持する
                        current = BridgeEventBus.uiState.value.jiritsu
                    )
                    res.onSuccess { info ->
                        BridgeEventBus.updateState { it.copy(jiritsu = info) }
                    }.onFailure { err ->
                        BridgeEventBus.addLog("system", "自立モード設定失敗: ${err.message}")
                    }
                }
            },
            onRequestExit = {
                showSettingsDialog = false
                showExitDialog = true
            },
            onDismiss = { showSettingsDialog = false },
            onServiceAction = onServiceAction
        )
    }

    if (showExitDialog) {
        ExitConfirmDialog(
            onConfirmExit = {
                showExitDialog = false
                onExitApp()
            },
            onDismiss = { showExitDialog = false }
        )
    }
}

@Composable
private fun TopHeaderBar(
    uiState: ServiceUiState,
    handsFreeState: HandsFreeState,
    onToggleHandsFree: (Boolean) -> Unit,
    onToggleMute: () -> Unit,
    onSelectVoice: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMuseApp: () -> Unit
) {
    val statusColor = when (uiState.status) {
        ConnectionStatus.CONNECTED -> Color(0xFF2E7D32)
        ConnectionStatus.CONNECTING, ConnectionStatus.RECONNECTING -> Color(0xFFEF6C00)
        ConnectionStatus.DISCONNECTED -> Color(0xFFC62828)
    }

    var voiceMenuExpanded by remember { mutableStateOf(false) }

    Surface(
        tonalElevation = 3.dp,
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                )
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (uiState.thinking) "考え中…" else uiState.statusDetail,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // ミュート（停止ボタンは役割が被るため設定画面へ）
                IconButton(
                    onClick = onToggleMute,
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = if (uiState.localMuted) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            Color.Transparent
                        },
                        contentColor = if (uiState.localMuted) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                ) {
                    Icon(
                        imageVector = if (uiState.localMuted) {
                            Icons.AutoMirrored.Filled.VolumeOff
                        } else {
                            Icons.AutoMirrored.Filled.VolumeUp
                        },
                        contentDescription = if (uiState.localMuted) "ミュート解除" else "ミュート"
                    )
                }

                // 本家Museアプリを開く（細かい指示用）
                IconButton(onClick = onOpenMuseApp) {
                    Icon(Icons.Default.OpenInNew, contentDescription = "Museアプリを開く")
                }

                // 設定画面への入口（自動送信・アバター・診断・終了等は全て中）
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Default.Settings, contentDescription = "設定")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Voiceタイプ（ロールがあれば「女性ボイス（後輩）」表示）
                // クレジットは背景上部へオーバーレイし、チップは短く保つ（右の切替がはみ出さないよう幅を制限）
                val currentPreset = uiState.availableVoicePresets
                    .firstOrNull { it.id == uiState.currentVoice }
                val currentCredit = currentPreset?.credit
                val currentLabel = currentPreset?.displayLabel ?: uiState.currentVoice
                val chipLabel = if (currentCredit.isNullOrBlank()) currentLabel
                    else currentLabel.replace(Regex("\\s*\\([^)]*\\)"), "")
                Box(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    FilterChip(
                        selected = true,
                        onClick = { voiceMenuExpanded = true },
                        label = {
                            Text(
                                "アプリ声: $chipLabel",
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                    DropdownMenu(
                        expanded = voiceMenuExpanded,
                        onDismissRequest = { voiceMenuExpanded = false }
                    ) {
                        uiState.availableVoicePresets.forEach { preset ->
                            DropdownMenuItem(
                                text = { Text(if (preset.credit.isNullOrBlank()) preset.displayLabel else "${preset.displayLabel} / ${preset.credit}") },
                                onClick = {
                                    voiceMenuExpanded = false
                                    onSelectVoice(preset.id)
                                }
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    val hfLabel = when (handsFreeState) {
                        HandsFreeState.OFF -> "ハンズフリー"
                        HandsFreeState.LISTENING -> "聞き取り中"
                        HandsFreeState.WAITING_REPLY -> "返答待ち"
                        HandsFreeState.ECHO_GUARD -> "残響待ち"
                    }
                    Text(hfLabel, fontSize = 12.sp)
                    Spacer(modifier = Modifier.width(4.dp))
                    Switch(
                        checked = handsFreeState != HandsFreeState.OFF,
                        onCheckedChange = onToggleHandsFree
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaybackStatusBadge(
    uiState: ServiceUiState,
    onReconnect: () -> Unit
) {
    val (label, containerColor, contentColor, clickableReconnect) = when {
        uiState.status == ConnectionStatus.DISCONNECTED -> Quad(
            "停止・再接続",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            true
        )
        uiState.localMuted -> Quad(
            "ミュート中",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            false
        )
        uiState.isPlaying -> Quad(
            "再生中",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            false
        )
        uiState.thinking -> Quad(
            "思考中",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
            false
        )
        else -> Quad(
            "待機中",
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            false
        )
    }

    if (clickableReconnect) {
        Surface(
            onClick = onReconnect,
            color = containerColor,
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = contentColor,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    } else {
        Surface(
            color = containerColor,
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = contentColor,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

@Composable
private fun ChatLogView(
    logs: List<LogMessage>,
    compact: Boolean = false,
    bubbleAlpha: Float = 0.92f,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    // Auto-follow only while the user is at the bottom. Scrolling up to
    // read history turns it off until they return to the bottom, so new
    // messages (or the keyboard shrinking the viewport) never yank the
    // view away from what they are reading.
    var autoFollow by remember { mutableStateOf(true) }
    LaunchedEffect(listState) {
        snapshotFlow {
            Triple(
                listState.isScrollInProgress,
                listState.canScrollForward,
                listState.layoutInfo.totalItemsCount
            )
        }.collect { (scrolling, canScrollForward, total) ->
            if (scrolling) {
                autoFollow = !canScrollForward
            } else if (total == 0) {
                autoFollow = true
            }
        }
    }
    val viewportHeight = listState.layoutInfo.viewportSize.height
    LaunchedEffect(logs.lastOrNull()?.id, viewportHeight) {
        if (logs.isNotEmpty() && autoFollow) {
            // 最新項目の末尾まで追従（件数上限でsizeが変わらない場合も発火）
            listState.scrollToItem(logs.size - 1, Int.MAX_VALUE)
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
        contentPadding = PaddingValues(vertical = 10.dp)
    ) {
        items(logs, key = { it.id }) { log ->
            ChatLogItem(log = log, compact = compact, bubbleAlpha = bubbleAlpha)
        }
    }
}

@Composable
private fun ChatLogItem(log: LogMessage, compact: Boolean = false, bubbleAlpha: Float = 0.92f) {
    val bodyStyle = if (compact) {
        MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 17.sp)
    } else {
        MaterialTheme.typography.bodyMedium
    }
    val cardPadding = if (compact) 7.dp else 10.dp
    val cardMaxWidth = if (compact) 240.dp else 280.dp
    when (log.role) {
        "user" -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = bubbleAlpha)
                    ),
                    shape = RoundedCornerShape(14.dp, 14.dp, 4.dp, 14.dp),
                    modifier = Modifier.widthIn(max = cardMaxWidth)
                ) {
                    Column(modifier = Modifier.padding(cardPadding)) {
                        Text(log.text, style = bodyStyle)
                        Text(
                            log.timestampText,
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.End)
                        )
                    }
                }
            }
        }

        "muse" -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start
            ) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = bubbleAlpha)
                    ),
                    shape = RoundedCornerShape(14.dp, 14.dp, 14.dp, 4.dp),
                    modifier = Modifier.widthIn(max = cardMaxWidth)
                ) {
                    Column(modifier = Modifier.padding(cardPadding)) {
                        Text("Muse", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium, fontSize = 11.sp)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(log.text, style = bodyStyle)
                        Text(
                            log.timestampText,
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.End)
                        )
                    }
                }
            }
        }

        else -> {
            // System or status
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = bubbleAlpha),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = log.text,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * Hangar-style stage background, modelled on the Hangar Space: blue-black
 * base (#0d1117-#10151d), steel scaffolding with X-braces and orange
 * handrails on both sides, a crane hook silhouette, ceiling duct lines,
 * orange point lamps, a cold blue opening at the back, hazard-striped
 * floor markings with wet reflections, and thin steam. Low saturation;
 * warm colour concentrates in the lamps and floor. Orange #ff7a1a is the
 * main accent; teal #2dd4bf appears only as small status glow points.
 * The left (avatar) side is brighter and denser; the right (log) side
 * gets a scrim so translucent log text stays readable.
 */
@Composable
private fun HangarBackground(modifier: Modifier = Modifier) {
    Spacer(modifier = modifier.drawWithCache {
        // size=0時にradialGradient(radius=0)で例外になるため何も描かずに抜ける
        if (size.width <= 0f || size.height <= 0f) {
            return@drawWithCache onDrawBehind { }
        }
        val w = size.width
        val h = size.height
        val horizon = h * 0.82f
        val orange = Color(0xFFFF7A1A)
        val amber = Color(0xFFFFB020)
        val teal = Color(0xFF2DD4BF)
        val steel = Color(0xFF3A4654)
        val steelDark = Color(0xFF232C37)
        val silhouette = Color(0xFF161D26)
        val baseGradient = Brush.verticalGradient(
            colors = listOf(Color(0xFF10151D), Color(0xFF0D1117), Color(0xFF0A0E13))
        )
        val backOpeningBrush = Brush.radialGradient(
            colors = listOf(Color(0x594A7FB5), Color.Transparent),
            center = Offset(w * 0.30f, h * 0.40f),
            radius = w * 0.55f
        )
        val hookX = w * 0.40f
        val hookPath = Path().apply {
            moveTo(hookX, h * 0.345f)
            lineTo(hookX, h * 0.375f)
            cubicTo(
                hookX, h * 0.405f,
                hookX - w * 0.045f, h * 0.405f,
                hookX - w * 0.045f, h * 0.378f
            )
            cubicTo(
                hookX - w * 0.045f, h * 0.362f,
                hookX - w * 0.032f, h * 0.356f,
                hookX - w * 0.024f, h * 0.360f
            )
        }
        val lamps = listOf(
            Offset(w * 0.07f, h * 0.20f),
            Offset(w * 0.30f, h * 0.13f),
            Offset(w * 0.58f, h * 0.24f),
            Offset(w * 0.93f, h * 0.18f),
            Offset(w * 0.78f, h * 0.42f)
        )
        val lampGlowBrushes = lamps.map { c ->
            Brush.radialGradient(
                colors = listOf(orange.copy(alpha = 0.34f), Color.Transparent),
                center = c, radius = w * 0.16f
            )
        }
        val tealGlowPoints = listOf(
            Offset(w * 0.135f, h * 0.47f),
            Offset(w * 0.615f, h * 0.55f),
            Offset(w * 0.885f, h * 0.63f)
        )
        val tealGlowBrushes = tealGlowPoints.map { c ->
            Brush.radialGradient(
                colors = listOf(teal.copy(alpha = 0.30f), Color.Transparent),
                center = c, radius = w * 0.045f
            )
        }
        val warmGlowBrush = Brush.radialGradient(
            colors = listOf(Color(0x2EFF7A1A), Color.Transparent),
            center = Offset(w * 0.32f, h * 0.46f),
            radius = w * 0.58f
        )
        val floorGradient = Brush.verticalGradient(
            colors = listOf(Color(0xFF141B24), Color(0xFF0B0F14)),
            startY = horizon, endY = h
        )
        val reflectionBrush = Brush.verticalGradient(
            colors = listOf(orange.copy(alpha = 0.16f), Color.Transparent),
            startY = horizon, endY = h
        )
        val floorPoolBrush = Brush.radialGradient(
            colors = listOf(Color(0x30FF7A1A), Color.Transparent),
            center = Offset(w * 0.32f, h * 0.90f),
            radius = w * 0.34f
        )
        val hazardStripes = buildList {
            val bandH = 8.dp.toPx()
            val stripe = 14f
            var bx = -bandH
            var orangeStripe = true
            while (bx < w + bandH) {
                val p = Path().apply {
                    moveTo(bx, horizon)
                    lineTo(bx + stripe, horizon)
                    lineTo(bx + stripe - bandH, horizon + bandH)
                    lineTo(bx - bandH, horizon + bandH)
                    close()
                }
                add(p to if (orangeStripe) orange.copy(alpha = 0.75f) else Color(0xFF14171C))
                bx += stripe
                orangeStripe = !orangeStripe
            }
        }
        val parkingStripes = buildList {
            val markTop = h * 0.955f
            val markH = h * 0.028f
            var mx = -markH
            var yellowStripe = true
            while (mx < w + markH) {
                val p = Path().apply {
                    moveTo(mx, markTop)
                    lineTo(mx + w * 0.045f, markTop)
                    lineTo(mx + w * 0.045f - markH, markTop + markH)
                    lineTo(mx - markH, markTop + markH)
                    close()
                }
                add(
                    p to if (yellowStripe) Color(0xFFD9A514).copy(alpha = 0.55f)
                    else Color(0xFF10141A).copy(alpha = 0.8f)
                )
                mx += w * 0.045f
                yellowStripe = !yellowStripe
            }
        }
        val steamOvals = listOf(
            Offset(w * 0.20f, h * 0.78f) to w * 0.30f,
            Offset(w * 0.52f, h * 0.84f) to w * 0.36f,
            Offset(w * 0.10f, h * 0.62f) to w * 0.22f
        ).map { (c, r) ->
            Triple(
                c, r,
                Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.055f), Color.Transparent),
                    center = c, radius = r
                )
            )
        }
        val scrimBrush = Brush.horizontalGradient(
            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.45f)),
            startX = w * 0.42f, endX = w
        )
        onDrawBehind {
        if (size.width <= 0f || size.height <= 0f) return@onDrawBehind

        // Base: blue-black metal
        drawRect(
            brush = baseGradient
        )

        // Cold blue opening at the back (behind-left of the avatar)
        drawRect(
            brush = backOpeningBrush,
            topLeft = Offset(0f, 0f),
            size = androidx.compose.ui.geometry.Size(w * 0.72f, horizon)
        )
        // Door slit of cold light
        drawRect(
            color = Color(0x336FA8D8),
            topLeft = Offset(w * 0.055f, h * 0.16f),
            size = androidx.compose.ui.geometry.Size(w * 0.018f, horizon - h * 0.16f)
        )
        drawRect(
            color = Color(0x1F6FA8D8),
            topLeft = Offset(w * 0.50f, h * 0.20f),
            size = androidx.compose.ui.geometry.Size(w * 0.012f, horizon - h * 0.20f)
        )

        // Wall panel seams
        val panelLine = Color(0x149FB3C8)
        for (i in 1 until 6) {
            val x = w * i / 6f
            drawLine(panelLine, Offset(x, 0f), Offset(x, horizon), strokeWidth = 1.5f)
        }
        drawLine(panelLine, Offset(0f, h * 0.34f), Offset(w, h * 0.34f), strokeWidth = 1.5f)
        drawLine(panelLine, Offset(0f, h * 0.58f), Offset(w, h * 0.58f), strokeWidth = 1.5f)

        // Ceiling duct / piping horizontal lines
        drawRect(
            color = Color(0xFF1A222D),
            topLeft = Offset(0f, h * 0.045f),
            size = androidx.compose.ui.geometry.Size(w, h * 0.055f)
        )
        drawLine(Color(0xFF46566A), Offset(0f, h * 0.045f), Offset(w, h * 0.045f), strokeWidth = 2f)
        drawLine(Color(0xFF2A3542), Offset(0f, h * 0.10f), Offset(w, h * 0.10f), strokeWidth = 2f)
        for (i in 0..10) {
            val x = w * i / 10f
            drawLine(panelLine, Offset(x, h * 0.045f), Offset(x, h * 0.10f), strokeWidth = 1.5f)
        }
        // Thin pipes under the duct
        drawLine(Color(0xFF39485A), Offset(0f, h * 0.125f), Offset(w, h * 0.125f), strokeWidth = 3f)
        drawLine(Color(0xFF2A3542), Offset(0f, h * 0.145f), Offset(w, h * 0.145f), strokeWidth = 2f)

        // Scaffolding towers: posts, rails, X-braces, orange handrail.
        // Left tower is denser/brighter (avatar side), right one dimmer.
        val scaffold = { left: Float, towerW: Float, alphaScale: Float ->
            val post = steel.copy(alpha = 0.85f * alphaScale)
            val brace = steelDark.copy(alpha = 0.9f * alphaScale)
            val rail = orange.copy(alpha = 0.55f * alphaScale)
            val top = h * 0.12f
            val levels = 4
            drawLine(post, Offset(left, top), Offset(left, horizon), strokeWidth = 5f)
            drawLine(post, Offset(left + towerW, top), Offset(left + towerW, horizon), strokeWidth = 5f)
            for (lv in 0..levels) {
                val y = top + (horizon - top) * lv / levels
                drawLine(post, Offset(left, y), Offset(left + towerW, y), strokeWidth = 4f)
                if (lv < levels) {
                    val y2 = top + (horizon - top) * (lv + 1) / levels
                    // X-brace
                    drawLine(brace, Offset(left, y), Offset(left + towerW, y2), strokeWidth = 3f)
                    drawLine(brace, Offset(left + towerW, y), Offset(left, y2), strokeWidth = 3f)
                    // Orange handrail just above each platform line
                    drawLine(rail, Offset(left, y2 - h * 0.035f), Offset(left + towerW, y2 - h * 0.035f), strokeWidth = 3f)
                    drawLine(rail, Offset(left, y2 - h * 0.07f), Offset(left + towerW, y2 - h * 0.07f), strokeWidth = 2f)
                }
            }
        }
        scaffold(w * 0.015f, w * 0.11f, 1f)
        scaffold(w * 0.875f, w * 0.11f, 0.55f)

        // Crane: beam, cable, block and hook silhouette (upper centre-left)
        drawRect(
            color = silhouette,
            topLeft = Offset(0f, h * 0.155f),
            size = androidx.compose.ui.geometry.Size(w * 0.62f, h * 0.022f)
        )
        drawLine(orange.copy(alpha = 0.35f), Offset(0f, h * 0.177f), Offset(w * 0.62f, h * 0.177f), strokeWidth = 2f)
        drawLine(Color(0xFF55677C), Offset(hookX, h * 0.177f), Offset(hookX, h * 0.30f), strokeWidth = 2.5f)
        // Pulley block
        drawRect(
            color = silhouette,
            topLeft = Offset(hookX - w * 0.022f, h * 0.30f),
            size = androidx.compose.ui.geometry.Size(w * 0.044f, h * 0.045f)
        )
        drawRect(
            color = orange.copy(alpha = 0.5f),
            topLeft = Offset(hookX - w * 0.022f, h * 0.30f),
            size = androidx.compose.ui.geometry.Size(w * 0.044f, h * 0.045f),
            style = Stroke(width = 2f)
        )
        // Hook curve
        drawPath(hookPath, color = Color(0xFF6B7E94), style = Stroke(width = 5f))

        // Equipment silhouettes along the back wall (crates, tank)
        drawRect(silhouette, Offset(w * 0.16f, horizon - h * 0.09f),
            androidx.compose.ui.geometry.Size(w * 0.09f, h * 0.09f))
        drawRect(silhouette, Offset(w * 0.185f, horizon - h * 0.145f),
            androidx.compose.ui.geometry.Size(w * 0.06f, h * 0.055f))
        drawRect(Color(0xFF1B242F), Offset(w * 0.56f, horizon - h * 0.16f),
            androidx.compose.ui.geometry.Size(w * 0.055f, h * 0.16f))
        drawLine(orange.copy(alpha = 0.30f), Offset(w * 0.56f, horizon - h * 0.10f),
            Offset(w * 0.615f, horizon - h * 0.10f), strokeWidth = 2f)

        // Orange point lamps with glow bleed (warm light sources)
        lamps.forEachIndexed { index, c ->
            drawCircle(
                brush = lampGlowBrushes[index],
                radius = w * 0.16f, center = c
            )
            drawCircle(amber.copy(alpha = 0.95f), radius = 4.5f, center = c)
            drawCircle(Color(0xFFFFE3B3), radius = 2f, center = c)
        }
        // Teal only as tiny status glow points
        tealGlowPoints.forEachIndexed { index, c ->
            drawCircle(
                brush = tealGlowBrushes[index],
                radius = w * 0.045f, center = c
            )
            drawCircle(teal.copy(alpha = 0.9f), radius = 2.5f, center = c)
        }

        // Warm glow behind the avatar (left side brighter)
        drawCircle(
            brush = warmGlowBrush,
            radius = w * 0.58f,
            center = Offset(w * 0.32f, h * 0.46f)
        )

        // Floor
        drawRect(
            brush = floorGradient,
            topLeft = Offset(0f, horizon),
            size = androidx.compose.ui.geometry.Size(w, h - horizon)
        )
        // Perspective floor seams
        val vanishX = w * 0.34f
        for (i in 0..6) {
            drawLine(panelLine, Offset(vanishX, horizon), Offset(w * i / 6f, h), strokeWidth = 1.5f)
        }
        drawLine(panelLine, Offset(0f, h * 0.92f), Offset(w, h * 0.92f), strokeWidth = 1.5f)

        // Wet reflections: soft vertical streaks under the lamps
        lamps.forEach { c ->
            drawRect(
                brush = reflectionBrush,
                topLeft = Offset(c.x - w * 0.012f, horizon),
                size = androidx.compose.ui.geometry.Size(w * 0.024f, h - horizon)
            )
        }
        // Floor pool of light under the avatar
        drawOval(
            brush = floorPoolBrush,
            topLeft = Offset(0f, h * 0.84f),
            size = androidx.compose.ui.geometry.Size(w * 0.64f, h * 0.12f)
        )

        // Hazard band divider at the horizon: 8dp tall, -45deg stripes
        // (#ff7a1a 14px / #14171c 14px)
        hazardStripes.forEach { (p, color) ->
            drawPath(p, color = color)
        }

        // Parking marking: yellow x black diagonal stripes along the floor front
        parkingStripes.forEach { (p, color) ->
            drawPath(p, color = color)
        }

        // Thin steam near the floor / left equipment
        steamOvals.forEach { (c, r, brush) ->
            drawOval(
                brush = brush,
                topLeft = Offset(c.x - r, c.y - r * 0.32f),
                size = androidx.compose.ui.geometry.Size(r * 2f, r * 0.64f)
            )
        }

        // Right-side scrim: one step darker under the log panel
        // (stands in for backdrop blur; keeps translucent log readable)
        drawRect(
            brush = scrimBrush
        )
        }
        })
}

/** Log panel shape: 10dp chamfer on top-right and bottom-left corners. */
private object LogPanelShape : Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val c = with(density) { 10.dp.toPx() }
        val path = Path().apply {
            moveTo(0f, 0f)
            lineTo(size.width - c, 0f)
            lineTo(size.width, c)
            lineTo(size.width, size.height)
            lineTo(c, size.height)
            lineTo(0f, size.height - c)
            close()
        }
        return Outline.Generic(path)
    }
}

/**
 * Text input integrated into the log panel: a small blank speech bubble
 * under the log plus a send button. No mic button (hands-free toggle
 * replaces it).
 */
@Composable
private fun LogInputBubble(
    inputText: String,
    onInputTextChange: (String) -> Unit,
    thinking: Boolean,
    isSending: Boolean,
    onFocusChanged: (Boolean) -> Unit,
    onSendClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f),
            shape = RoundedCornerShape(14.dp, 14.dp, 4.dp, 14.dp),
            modifier = Modifier.weight(1f)
        ) {
            BasicTextField(
                value = inputText,
                onValueChange = onInputTextChange,
                textStyle = TextStyle(
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontSize = 13.sp,
                    lineHeight = 17.sp
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { onFocusChanged(it.isFocused) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                decorationBox = { inner ->
                    Box {
                        if (inputText.isEmpty()) {
                            Text(
                                "メッセージ…",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.55f)
                            )
                        }
                        inner()
                    }
                }
            )
        }

        val canSend = inputText.isNotBlank() && !thinking && !isSending
        IconButton(
            onClick = onSendClick,
            enabled = canSend,
            modifier = Modifier
                .size(38.dp)
                .background(
                    if (canSend) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
                    CircleShape
                )
        ) {
            if (thinking || isSending) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 2.dp
                )
            } else {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = "送信",
                    modifier = Modifier.size(18.dp),
                    tint = if (canSend) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SettingsDialog(
    store: ProfileStore,
    uiState: ServiceUiState,
    autoSendSpeech: Boolean,
    onToggleAutoSend: (Boolean) -> Unit,
    showAvatar: Boolean,
    onToggleShowAvatar: (Boolean) -> Unit,
    availableAvatars: List<AvatarInfo>,
    selectedAvatarId: String?,
    downloadedAvatars: Set<String>,
    avatarBusy: Boolean,
    onSelectAvatar: (AvatarInfo) -> Unit,
    onDownloadAvatar: () -> Unit,
    onSelectChannel: (String) -> Unit,
    onSetJiritsu: (Boolean?, Int?) -> Unit,
    onRequestExit: () -> Unit,
    onDismiss: () -> Unit,
    onServiceAction: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val profiles by store.profilesFlow.collectAsState(initial = emptyList())
    val activeId by store.activeIdFlow.collectAsState(initial = "funnel")

    val selectedProfile = profiles.firstOrNull { it.id == activeId } ?: profiles.firstOrNull()
    var editUrl by remember(selectedProfile?.id, selectedProfile?.baseUrl) {
        mutableStateOf(selectedProfile?.baseUrl ?: "")
    }
    var editToken by remember(selectedProfile?.id, selectedProfile?.token) {
        mutableStateOf(selectedProfile?.token ?: "")
    }
    var tokenVisible by remember { mutableStateOf(false) }
    var avatarMenuExpanded by remember { mutableStateOf(false) }
    var channelMenuExpanded by remember { mutableStateOf(false) }
    var jiritsuMenuExpanded by remember { mutableStateOf(false) }

    val isUrlValid = editUrl.isBlank() || BridgeApiClient.isValidBaseUrl(editUrl)
    val routeLabel = when (uiState.routeTarget) {
        "phone" -> "スマホ"
        "pc" -> "PC"
        "none" -> "ミュート"
        else -> "-"
    }

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var residentsLoading by remember { mutableStateOf(false) }
    var residentsError by remember { mutableStateOf<String?>(null) }

    fun refreshResidents() {
        val profile = selectedProfile ?: return
        if (profile.baseUrl.isBlank() || profile.token.isBlank()) return
        scope.launch {
            residentsLoading = true
            residentsError = null
            val res = BridgeApiClient.fetchChatResidents(profile.baseUrl, profile.token)
            res.onSuccess { snap ->
                BridgeEventBus.updateState {
                    it.copy(chatResidents = snap.chats, roleCatalog = snap.roles, unassignedChatCount = snap.unassignedCount)
                }
            }.onFailure { err ->
                residentsError = err.message ?: "チャット住人の取得に失敗しました"
            }
            residentsLoading = false
        }
    }

    LaunchedEffect(selectedProfile?.id) {
        refreshResidents()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.88f),
            shape = RoundedCornerShape(16.dp),
            tonalElevation = 6.dp
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "設定",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "閉じる")
                    }
                }

                val residentTabLabel = if (uiState.unassignedChatCount > 0) {
                    "チャット住人 (${uiState.unassignedChatCount})"
                } else {
                    "チャット住人"
                }
                PrimaryTabRow(selectedTabIndex = selectedTab) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text("基本・アプリ", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text(residentTabLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    if (selectedTab == 0) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // ---- 表示・入力（上部バーから格納。基本オン前提） ----
                            Text("表示・入力", fontWeight = FontWeight.Bold)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("アバター表示", fontSize = 13.sp)
                                Switch(checked = showAvatar, onCheckedChange = onToggleShowAvatar)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("ハンズフリー自動送信", fontSize = 13.sp)
                                Switch(checked = autoSendSpeech, onCheckedChange = onToggleAutoSend)
                            }

                            // ---- 自立モード（上部バーには置かない） ----
                            HorizontalDivider()
                            Text("自立モード", fontWeight = FontWeight.Bold)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("沈黙が続いたら自分から話す", fontSize = 13.sp)
                                Switch(
                                    checked = uiState.jiritsu.enabled,
                                    onCheckedChange = { onSetJiritsu(it, null) }
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("間隔: ", fontSize = 13.sp)
                                Box {
                                    TextButton(onClick = { jiritsuMenuExpanded = true }) {
                                        Text("${uiState.jiritsu.intervalMin}分", fontSize = 13.sp)
                                    }
                                    DropdownMenu(
                                        expanded = jiritsuMenuExpanded,
                                        onDismissRequest = { jiritsuMenuExpanded = false }
                                    ) {
                                        listOf(5, 10, 15, 30, 60).forEach { min ->
                                            DropdownMenuItem(
                                                text = { Text("${min}分") },
                                                onClick = {
                                                    jiritsuMenuExpanded = false
                                                    onSetJiritsu(null, min)
                                                }
                                            )
                                        }
                                    }
                                }
                                Text(
                                    "直近1時間 ${uiState.jiritsu.firesLastHour}/${uiState.jiritsu.hourlyCap}回",
                                    fontSize = 12.sp
                                )
                            }
                            Text(
                                "1回ごとに音声窓口の往復が発生します。ブリッジ再起動でオフに戻ります。",
                                fontSize = 11.sp
                            )
                            if (uiState.availableChannels.size > 1) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("窓口: ", fontSize = 13.sp)
                                    Box {
                                        val currentLabel = uiState.availableChannels
                                            .firstOrNull { it.id == uiState.selectedChannel }?.label
                                            ?: uiState.selectedChannel
                                        TextButton(onClick = { channelMenuExpanded = true }) {
                                            Text(currentLabel, fontSize = 13.sp)
                                        }
                                        DropdownMenu(
                                            expanded = channelMenuExpanded,
                                            onDismissRequest = { channelMenuExpanded = false }
                                        ) {
                                            uiState.availableChannels.forEach { ch ->
                                                DropdownMenuItem(
                                                    text = { Text(ch.label) },
                                                    onClick = {
                                                        channelMenuExpanded = false
                                                        onSelectChannel(ch.id)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // ---- アプリ独自の設定（遊ぶ用） ----
                            HorizontalDivider()
                            Text("アプリ独自の設定（遊ぶ用）", fontWeight = FontWeight.Bold)
                            Text(
                                "ここ（および上部バー）の声・アバター選択は、アプリ単体で遊ぶ時と音声窓口チャット用です。各チャットの住人設定は『チャット住人』タブで管理されます。",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (availableAvatars.isNotEmpty()) {
                                Text("アバター選択", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box {
                                        val selected = availableAvatars.firstOrNull { it.id == selectedAvatarId }
                                        TextButton(onClick = { avatarMenuExpanded = true }, enabled = !avatarBusy) {
                                            Text(
                                                (selected?.label ?: "未選択") +
                                                    if (selected != null && selected.id in downloadedAvatars) "（取得済み）" else ""
                                            )
                                        }
                                        DropdownMenu(
                                            expanded = avatarMenuExpanded,
                                            onDismissRequest = { avatarMenuExpanded = false }
                                        ) {
                                            availableAvatars.forEach { avatar ->
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            avatar.label +
                                                                (if (avatar.id in downloadedAvatars) "（取得済み）" else "（未取得）") +
                                                                " / モーション${avatar.motions.size}種"
                                                        )
                                                    },
                                                    onClick = {
                                                        avatarMenuExpanded = false
                                                        onSelectAvatar(avatar)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                    val selected = availableAvatars.firstOrNull { it.id == selectedAvatarId }
                                    if (selected != null) {
                                        // 取得済みはローカル素材の更新として再ダウンロード可能
                                        OutlinedButton(enabled = !avatarBusy, onClick = onDownloadAvatar) {
                                            Text(
                                                when {
                                                    avatarBusy -> "取得中…"
                                                    selected.id in downloadedAvatars -> "素材を更新"
                                                    else -> "ダウンロード"
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            // ---- 診断・操作（出力先/待機/HB/停止/再接続） ----
                            HorizontalDivider()
                            Text("状態・診断", fontWeight = FontWeight.Bold)
                            Text("状態: ${uiState.status.name} (${uiState.statusDetail})")
                            Text(
                                "出力先: $routeLabel / 再生中: ${if (uiState.isPlaying) "はい" else "いいえ"} / 待機: ${uiState.queuedCount}件"
                            )
                            Text(
                                "最終HB: ${uiState.lastHeartbeatTimeText} / PC: ${if (uiState.pcOnline) "ON" else "OFF"} / スマホ: ${if (uiState.phoneOnline) "ON" else "OFF"}"
                            )
                            PlaybackStatusBadge(
                                uiState = uiState,
                                onReconnect = { onServiceAction(MuseBridgeService.ACTION_RECONNECT) }
                            )

                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(onClick = { onServiceAction(MuseBridgeService.ACTION_RECONNECT) }) {
                                    Text("再接続")
                                }
                                Button(onClick = { onServiceAction(MuseBridgeService.ACTION_TOGGLE_MUTE) }) {
                                    Text(if (uiState.localMuted) "解除" else "ミュート")
                                }
                                OutlinedButton(onClick = { onServiceAction(MuseBridgeService.ACTION_STOP_PLAYBACK) }) {
                                    Text("停止")
                                }
                            }

                            HorizontalDivider()
                            Text("プロファイル切替", fontWeight = FontWeight.Bold)

                            profiles.forEach { p ->
                                FilterChip(
                                    selected = p.id == activeId,
                                    onClick = {
                                        scope.launch {
                                            store.setActiveProfileId(p.id)
                                            onServiceAction(MuseBridgeService.ACTION_RECONNECT)
                                        }
                                    },
                                    label = { Text(p.name) }
                                )
                            }

                            if (selectedProfile != null) {
                                OutlinedTextField(
                                    value = editUrl,
                                    onValueChange = { editUrl = it },
                                    label = { Text("接続先 URL") },
                                    isError = !isUrlValid,
                                    supportingText = if (!isUrlValid) {
                                        { Text("http:// または https:// から始まる有効なURLを入力してください") }
                                    } else null,
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = editToken,
                                    onValueChange = { editToken = it },
                                    label = { Text("phone_token") },
                                    singleLine = true,
                                    visualTransformation = if (tokenVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { tokenVisible = !tokenVisible }) {
                                            Icon(
                                                imageVector = if (tokenVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = if (tokenVisible) "トークンを隠す" else "トークンを表示"
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = {
                                        scope.launch {
                                            store.saveProfile(
                                                ConnectionProfile(
                                                    id = selectedProfile.id,
                                                    name = selectedProfile.name,
                                                    baseUrl = editUrl,
                                                    token = editToken
                                                )
                                            )
                                            onServiceAction(MuseBridgeService.ACTION_RECONNECT)
                                            onDismiss()
                                        }
                                    },
                                    enabled = editUrl.isNotBlank() && BridgeApiClient.isValidBaseUrl(editUrl),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("保存して再接続")
                                }
                            }

                            // ---- 終了（上部バーには置かない） ----
                            HorizontalDivider()
                            OutlinedButton(
                                onClick = onRequestExit,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PowerSettingsNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("アプリを終了")
                            }
                        }
                    } else {
                        ChatResidentsTab(
                            chats = uiState.chatResidents,
                            roleCatalog = uiState.roleCatalog,
                            unassignedCount = uiState.unassignedChatCount,
                            availableVoicePresets = uiState.availableVoicePresets,
                            availableAvatars = availableAvatars,
                            loading = residentsLoading,
                            errorMessage = residentsError,
                            onRefresh = { refreshResidents() },
                            onSaveResident = { chatId, patch, onDone ->
                                val profile = selectedProfile
                                if (profile == null || profile.baseUrl.isBlank() || profile.token.isBlank()) {
                                    onDone(Result.failure(IllegalStateException("接続先が未設定です")))
                                    return@ChatResidentsTab
                                }
                                scope.launch {
                                    val res = BridgeApiClient.updateChatResident(
                                        profile.baseUrl, profile.token, chatId, patch
                                    )
                                    res.onSuccess { snap ->
                                        BridgeEventBus.updateState {
                                            it.copy(
                                                chatResidents = snap.chats,
                                                roleCatalog = snap.roles,
                                                unassignedChatCount = snap.unassignedCount
                                            )
                                        }
                                    }
                                    onDone(res)
                                }
                            },
                            onDeleteResident = { chatId, onDone ->
                                val profile = selectedProfile
                                if (profile == null || profile.baseUrl.isBlank() || profile.token.isBlank()) {
                                    onDone(Result.failure(IllegalStateException("接続先が未設定です")))
                                    return@ChatResidentsTab
                                }
                                scope.launch {
                                    val res = BridgeApiClient.deleteChatResident(
                                        profile.baseUrl, profile.token, chatId
                                    )
                                    res.onSuccess { snap ->
                                        BridgeEventBus.updateState {
                                            it.copy(
                                                chatResidents = snap.chats,
                                                roleCatalog = snap.roles,
                                                unassignedChatCount = snap.unassignedCount
                                            )
                                        }
                                    }
                                    onDone(res)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExitConfirmDialog(
    onConfirmExit: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("アプリを終了") },
        text = {
            Text("アプリを終了し、音声ブリッジサービスを完全に停止します。\n（PC側のステータスは変更されません）")
        },
        confirmButton = {
            Button(
                onClick = onConfirmExit,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                )
            ) {
                Text("終了する")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("キャンセル")
            }
        }
    )
}
