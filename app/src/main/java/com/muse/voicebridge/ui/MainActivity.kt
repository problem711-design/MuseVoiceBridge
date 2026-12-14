package com.muse.voicebridge.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.muse.voicebridge.api.BridgeApiClient
import com.muse.voicebridge.bus.BridgeEventBus
import com.muse.voicebridge.data.AvatarStore
import com.muse.voicebridge.data.ProfileStore
import com.muse.voicebridge.model.AvatarInfo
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
    val isListening by speechHelper.isListening.collectAsState()

    var showSettingsDialog by rememberSaveable { mutableStateOf(false) }
    var showExitDialog by rememberSaveable { mutableStateOf(false) }
    var autoSendSpeech by rememberSaveable { mutableStateOf(true) }
    var inputText by rememberSaveable { mutableStateOf("") }
    var isSending by remember { mutableStateOf(false) }
    var showAvatar by rememberSaveable { mutableStateOf(false) }
    var approvalRecognized by remember { mutableStateOf("") }
    var activeProfile by remember { mutableStateOf<ConnectionProfile?>(null) }
    val avatarStore = remember { AvatarStore(context) }
    var availableAvatars by remember { mutableStateOf<List<AvatarInfo>>(emptyList()) }
    var downloadedAvatars by remember { mutableStateOf(avatarStore.downloadedIds()) }
    var selectedAvatarId by remember { mutableStateOf(avatarStore.selectedAvatarId) }
    var avatarMenuExpanded by remember { mutableStateOf(false) }
    var avatarBusy by remember { mutableStateOf(false) }
    LaunchedEffect(activeProfile) {
        val profile = activeProfile ?: return@LaunchedEffect
        if (profile.baseUrl.isBlank()) return@LaunchedEffect
        // 接続先が変わった場合に前の接続先の一覧を残さない
        availableAvatars = emptyList()
        BridgeApiClient.fetchAvatars(profile.baseUrl, profile.token).onSuccess { (current, list) ->
            availableAvatars = list
            if (selectedAvatarId == null) {
                selectedAvatarId = current ?: list.firstOrNull()?.id
            }
        }.onFailure { err ->
            BridgeEventBus.addLog("system", "アバター一覧の取得失敗: ${err.message}")
        }
    }
    LaunchedEffect(showSettingsDialog) { if (!showSettingsDialog) activeProfile = store.getActiveProfile() }

    val uiStateLatest by rememberUpdatedState(uiState)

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
            onUtterance = { text -> sendTalkMessage(text) },
            isBusy = {
                val st = uiStateLatest
                st.thinking || st.isPlaying || st.queuedCount > 0 || st.pendingApproval != null
            },
            onError = { err -> BridgeEventBus.addLog("system", "ハンズフリー停止: $err") }
        )
    }
    val handsFreeState by handsFree.state.collectAsState()
    DisposableEffect(Unit) { onDispose { handsFree.stop() } }

    fun startSpeechCapture() {
        onServiceAction(MuseBridgeService.ACTION_STOP_PLAYBACK)
        speechHelper.startListening(
            onPartialResult = { partial ->
                inputText = partial
            },
            onFinalResult = { finalResult ->
                inputText = finalResult
                if (autoSendSpeech && finalResult.isNotBlank()) {
                    sendTalkMessage(finalResult)
                }
            },
            onErrorMsg = { err ->
                BridgeEventBus.addLog("system", "音声認識: $err")
            }
        )
    }

    val audioPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            startSpeechCapture()
        } else {
            Toast.makeText(context, "マイクの使用許可が必要です", Toast.LENGTH_SHORT).show()
        }
    }

    val handsFreePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            handsFree.start()
        } else {
            Toast.makeText(context, "マイクの使用許可が必要です", Toast.LENGTH_SHORT).show()
        }
    }

    val backState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(
        state = backState,
        isBackEnabled = !showSettingsDialog && !showExitDialog,
        onBackCompleted = { showExitDialog = true }
    )

    Column(modifier = Modifier.fillMaxSize()) {
        // Top Header
        TopHeaderBar(
            uiState = uiState,
            autoSendSpeech = autoSendSpeech,
            onToggleAutoSend = { autoSendSpeech = it },
            onToggleMute = { onServiceAction(MuseBridgeService.ACTION_TOGGLE_MUTE) },
            onStopPlayback = { onServiceAction(MuseBridgeService.ACTION_STOP_PLAYBACK) },
            onReconnect = { onServiceAction(MuseBridgeService.ACTION_RECONNECT) },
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
            onRequestExit = { showExitDialog = true }
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("アバター", fontSize = 12.sp)
                Spacer(modifier = Modifier.width(4.dp))
                Switch(checked = showAvatar, onCheckedChange = { showAvatar = it })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("ハンズフリー", fontSize = 12.sp)
                Spacer(modifier = Modifier.width(4.dp))
                Switch(
                    checked = handsFreeState != HandsFreeState.OFF,
                    onCheckedChange = { on ->
                        if (on) {
                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                                == PackageManager.PERMISSION_GRANTED
                            ) handsFree.start() else handsFreePermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        } else {
                            handsFree.stop()
                        }
                    }
                )
            }
            Text(
                text = when (handsFreeState) {
                    HandsFreeState.OFF -> ""
                    HandsFreeState.LISTENING -> "聞き取り中"
                    HandsFreeState.WAITING_REPLY -> "返答待ち"
                    HandsFreeState.ECHO_GUARD -> "残響待ち"
                },
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (availableAvatars.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("アバター選択", fontSize = 12.sp)
                Box {
                    val selected = availableAvatars.firstOrNull { it.id == selectedAvatarId }
                    TextButton(onClick = { avatarMenuExpanded = true }, enabled = !avatarBusy) {
                        Text(
                            (selected?.label ?: "未選択") +
                                if (selected != null && selected.id in downloadedAvatars) "（取得済み）" else ""
                        )
                    }
                    DropdownMenu(expanded = avatarMenuExpanded, onDismissRequest = { avatarMenuExpanded = false }) {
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
                                    val previousAvatarId = selectedAvatarId
                                    selectedAvatarId = avatar.id
                                    avatarStore.selectedAvatarId = avatar.id
                                    scope.launch {
                                        val profile = store.getActiveProfile()
                                        val res = BridgeApiClient.setAvatar(
                                            profile.baseUrl, profile.token, avatar.id
                                        )
                                        if (!res.getOrDefault(false)) {
                                            // ブリッジ側と食い違ったままにしない
                                            if (selectedAvatarId == avatar.id) {
                                                selectedAvatarId = previousAvatarId
                                                avatarStore.selectedAvatarId = previousAvatarId
                                            }
                                            BridgeEventBus.addLog(
                                                "system", "アバター切替をブリッジへ通知できませんでした"
                                            )
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
                val selected = availableAvatars.firstOrNull { it.id == selectedAvatarId }
                if (selected != null && selected.id !in downloadedAvatars) {
                    OutlinedButton(
                        enabled = !avatarBusy,
                        onClick = {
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
                    ) { Text(if (avatarBusy) "取得中…" else "ダウンロード") }
                }
            }
        }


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
                if (profile != null && profile.baseUrl.isNotBlank()) {
                    androidx.compose.runtime.key(profile.baseUrl, profile.token, selectedAvatarId) {
                        AndroidView(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .fillMaxWidth(0.72f)
                                .fillMaxHeight(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.mediaPlaybackRequiresUserGesture = false
                                    // Let the hangar background show through;
                                    // embed=phone CSS is transparent too.
                                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                                    loadUrl(
                                        profile.baseUrl.trim().trimEnd('/') + "/avatar/?embed=phone" +
                                            (selectedAvatarId?.let { "&avatar=$it" } ?: ""),
                                        mapOf("Authorization" to "Bearer ${profile.token}")
                                    )
                                }
                            },
                            onRelease = { it.destroy() }
                        )
                    }
                } else {
                    Text(
                        "接続先が未設定です",
                        modifier = Modifier.align(Alignment.CenterStart)
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                            .padding(12.dp),
                        fontSize = 12.sp
                    )
                }
            }

            // Conversation log: right-side translucent panel, smaller font.
            // Scrollable by touch to look back through history; auto-follow
            // pauses while the user is scrolled up (see ChatLogView).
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
                    .padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xB30D141C))
                    .padding(horizontal = 8.dp)
            ) {
                ChatLogView(logs = uiState.logs, compact = showAvatar)
            }
        }

        // Bottom Input Area
        BottomInputBar(
            inputText = inputText,
            onInputTextChange = { inputText = it },
            uiState = uiState,
            isListening = isListening,
            isSending = isSending,
            onSelectChannel = { chId ->
                BridgeEventBus.updateState { it.copy(selectedChannel = chId) }
            },
            onMicClick = {
                if (isListening) {
                    speechHelper.stopListening()
                } else {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                        == PackageManager.PERMISSION_GRANTED
                    ) {
                        startSpeechCapture()
                    } else {
                        audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            },
            onSendClick = {
                sendTalkMessage(inputText)
            }
        )
    }

    uiState.pendingApproval?.let { approval ->
        fun respondApproval(decision: String, code: String?, via: String) {
            scope.launch {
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
                } else if (System.currentTimeMillis() / 1000.0 > approval.expiresAtEpochSec) {
                    BridgeEventBus.updateState {
                        if (it.pendingApproval?.id == approval.id) it.copy(pendingApproval = null) else it
                    }
                    approvalRecognized = ""
                } else {
                    BridgeEventBus.addLog("system", "承認応答に失敗 (HTTP ${http ?: "-"})")
                }
            }
        }
        // 承認待ちの間だけ声を聞く。相槌だけでは進めない。
        LaunchedEffect(approval.id) {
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
                        when {
                            listOf("キャンセル", "中止", "やめて").any { normalized.contains(it) } ->
                                respondApproval("reject", null, "voice")
                            approval.level == "L2" && normalized.contains("承認") && digits == approval.code ->
                                respondApproval("approve", approval.code, "voice")
                            approval.level == "L1" && normalized.contains("承認") ->
                                respondApproval("approve", null, "voice")
                            else -> {
                                BridgeEventBus.addLog("system", "相槌として聞きました。承認は未実行です")
                                listenOnce()
                            }
                        }
                    },
                    onErrorMsg = {
                        if (++listenRetries <= 10) {
                            scope.launch {
                                kotlinx.coroutines.delay(1000)
                                listenOnce()
                            }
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
    autoSendSpeech: Boolean,
    onToggleAutoSend: (Boolean) -> Unit,
    onToggleMute: () -> Unit,
    onStopPlayback: () -> Unit,
    onReconnect: () -> Unit,
    onSelectVoice: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onRequestExit: () -> Unit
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
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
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

                Row(verticalAlignment = Alignment.CenterVertically) {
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

                    IconButton(
                        onClick = onStopPlayback,
                        enabled = uiState.isPlaying,
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = if (uiState.isPlaying) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                Color.Transparent
                            },
                            contentColor = if (uiState.isPlaying) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = "再生停止"
                        )
                    }

                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "設定")
                    }

                    IconButton(onClick = onRequestExit) {
                        Icon(
                            imageVector = Icons.Default.PowerSettingsNew,
                            contentDescription = "アプリ終了"
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PlaybackStatusBadge(
                        uiState = uiState,
                        onReconnect = onReconnect
                    )

                    // Voice selector dropdown chip
                    Box {
                        val currentLabel = uiState.availableVoicePresets
                            .firstOrNull { it.id == uiState.currentVoice }?.label
                            ?: uiState.currentVoice
                        FilterChip(
                            selected = true,
                            onClick = { voiceMenuExpanded = true },
                            label = { Text("声: $currentLabel", fontSize = 12.sp) }
                        )

                        DropdownMenu(
                            expanded = voiceMenuExpanded,
                            onDismissRequest = { voiceMenuExpanded = false }
                        ) {
                            uiState.availableVoicePresets.forEach { preset ->
                                DropdownMenuItem(
                                    text = { Text(preset.label) },
                                    onClick = {
                                        voiceMenuExpanded = false
                                        onSelectVoice(preset.id)
                                    }
                                )
                            }
                        }
                    }
                }

                // Auto Send Switch
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("自動送信", fontSize = 12.sp)
                    Spacer(modifier = Modifier.width(6.dp))
                    Switch(
                        checked = autoSendSpeech,
                        onCheckedChange = onToggleAutoSend
                    )
                }
            }

            // Diagnostics line: route target, queue count, last heartbeat
            val routeLabel = when (uiState.routeTarget) {
                "phone" -> "スマホ"
                "pc" -> "PC"
                "none" -> "ミュート"
                else -> "-"
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "出力先: $routeLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "待機: ${uiState.queuedCount}件",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "HB: ${uiState.lastHeartbeatTimeText}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
private fun ChatLogView(logs: List<LogMessage>, compact: Boolean = false) {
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
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
        contentPadding = PaddingValues(vertical = 10.dp)
    ) {
        items(logs, key = { it.id }) { log ->
            ChatLogItem(log = log, compact = compact)
        }
    }
}

@Composable
private fun ChatLogItem(log: LogMessage, compact: Boolean = false) {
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
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)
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
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f)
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
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f),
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
 * Hangar-style stage background: dark metal panels with teal accent
 * lighting, matching the Hangar Space mood. Kept dark enough that the
 * avatar stays clearly readable in front of it.
 */
@Composable
private fun HangarBackground(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        // Base metal gradient
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color(0xFF1B2530), Color(0xFF11161D), Color(0xFF0B0F14))
            )
        )
        // Soft teal glow behind the avatar (left side)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x2E2DD4BF), Color.Transparent),
                center = Offset(size.width * 0.34f, size.height * 0.42f),
                radius = size.width * 0.62f
            ),
            radius = size.width * 0.62f,
            center = Offset(size.width * 0.34f, size.height * 0.42f)
        )
        val panelLine = Color(0x1A9FB3C8)
        val tealLine = Color(0x402DD4BF)
        // Wall panel seams
        val seamCount = 5
        for (i in 1 until seamCount) {
            val x = size.width * i / seamCount
            drawLine(panelLine, Offset(x, 0f), Offset(x, size.height * 0.82f), strokeWidth = 1.5f)
        }
        drawLine(panelLine, Offset(0f, size.height * 0.30f), Offset(size.width, size.height * 0.30f), strokeWidth = 1.5f)
        // Teal guide light strip along the wall
        drawLine(tealLine, Offset(0f, size.height * 0.30f + 3f), Offset(size.width, size.height * 0.30f + 3f), strokeWidth = 2f)
        // Floor: horizon + perspective seams converging toward center-left
        val horizon = size.height * 0.82f
        drawLine(Color(0x332DD4BF), Offset(0f, horizon), Offset(size.width, horizon), strokeWidth = 2f)
        val vanishX = size.width * 0.34f
        for (i in 0..6) {
            val bottomX = size.width * i / 6f
            drawLine(panelLine, Offset(vanishX, horizon), Offset(bottomX, size.height), strokeWidth = 1.5f)
        }
        drawLine(panelLine, Offset(0f, size.height * 0.92f), Offset(size.width, size.height * 0.92f), strokeWidth = 1.5f)
        // Floor pool of light under the avatar
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x262DD4BF), Color.Transparent),
                center = Offset(size.width * 0.34f, size.height * 0.90f),
                radius = size.width * 0.34f
            ),
            topLeft = Offset(size.width * 0.02f, size.height * 0.845f),
            size = androidx.compose.ui.geometry.Size(size.width * 0.64f, size.height * 0.11f)
        )
    }
}

@Composable
private fun BottomInputBar(
    inputText: String,
    onInputTextChange: (String) -> Unit,
    uiState: ServiceUiState,
    isListening: Boolean,
    isSending: Boolean,
    onSelectChannel: (String) -> Unit,
    onMicClick: () -> Unit,
    onSendClick: () -> Unit
) {
    var channelMenuExpanded by remember { mutableStateOf(false) }

    Surface(
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        // imePadding keeps the input field visible above the keyboard
        // (edge-to-edge + adjustResize alone left it covered).
        modifier = Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
    ) {
        Column(
            modifier = Modifier
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
                )
                .padding(8.dp)
        ) {
            if (uiState.availableChannels.size > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("窓口: ", fontSize = 12.sp)
                    Box {
                        val currentLabel = uiState.availableChannels
                            .firstOrNull { it.id == uiState.selectedChannel }?.label
                            ?: uiState.selectedChannel
                        TextButton(onClick = { channelMenuExpanded = true }) {
                            Text(currentLabel, fontSize = 12.sp)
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Mic Button
                IconButton(
                    onClick = onMicClick,
                    modifier = Modifier
                        .background(
                            if (isListening) Color(0xFFE53935) else MaterialTheme.colorScheme.surfaceVariant,
                            CircleShape
                        )
                ) {
                    Icon(
                        imageVector = if (isListening) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = "マイク",
                        tint = if (isListening) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))

                // Input Field
                OutlinedTextField(
                    value = inputText,
                    onValueChange = onInputTextChange,
                    placeholder = {
                        Text(if (isListening) "音声聞き取り中…" else "メッセージを入力…")
                    },
                    modifier = Modifier.weight(1f),
                    maxLines = 4,
                    shape = RoundedCornerShape(20.dp)
                )

                Spacer(modifier = Modifier.width(6.dp))

                // Send Button
                val canSend = inputText.isNotBlank() && !uiState.thinking && !isSending
                IconButton(
                    onClick = onSendClick,
                    enabled = canSend,
                    modifier = Modifier
                        .background(
                            if (canSend) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceVariant,
                            CircleShape
                        )
                ) {
                    if (uiState.thinking || isSending) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.primary,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "送信",
                            tint = if (canSend) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsDialog(
    store: ProfileStore,
    uiState: ServiceUiState,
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

    val isUrlValid = editUrl.isBlank() || BridgeApiClient.isValidBaseUrl(editUrl)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("接続 ＆ サービス設定") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("状態: ${uiState.status.name} (${uiState.statusDetail})")
                Text(
                    "出力先: ${uiState.routeTarget} / 再生中: ${if (uiState.isPlaying) "はい" else "いいえ"} / 待機: ${uiState.queuedCount}件"
                )
                Text(
                    "最終HB: ${uiState.lastHeartbeatTimeText} / PC: ${if (uiState.pcOnline) "ON" else "OFF"} / スマホ: ${if (uiState.phoneOnline) "ON" else "OFF"}"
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
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("閉じる")
            }
        }
    )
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
