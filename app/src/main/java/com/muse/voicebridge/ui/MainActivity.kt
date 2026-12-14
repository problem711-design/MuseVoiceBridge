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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.muse.voicebridge.data.ProfileStore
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

        if (showAvatar) {
            val profile = activeProfile
            if (profile != null && profile.baseUrl.isNotBlank()) {
                androidx.compose.runtime.key(profile.baseUrl, profile.token) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(340.dp),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.mediaPlaybackRequiresUserGesture = false
                                loadUrl(
                                    profile.baseUrl.trim().trimEnd('/') + "/avatar/?embed=phone",
                                    mapOf("Authorization" to "Bearer ${profile.token}")
                                )
                            }
                        },
                        onRelease = { it.destroy() }
                    )
                }
            } else {
                Text("接続先が未設定です", modifier = Modifier.padding(12.dp), fontSize = 12.sp)
            }
        }

        // Conversation Log Area
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = 12.dp)
        ) {
            ChatLogView(logs = uiState.logs)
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
private fun ChatLogView(logs: List<LogMessage>) {
    val listState = rememberLazyListState()

    LaunchedEffect(logs.lastOrNull()?.id) {
        if (logs.isNotEmpty()) {
            // 最新項目の末尾まで追従（件数上限でsizeが変わらない場合も発火）
            listState.scrollToItem(logs.size - 1, Int.MAX_VALUE)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        items(logs, key = { it.id }) { log ->
            ChatLogItem(log = log)
        }
    }
}

@Composable
private fun ChatLogItem(log: LogMessage) {
    when (log.role) {
        "user" -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp),
                    modifier = Modifier.widthIn(max = 280.dp)
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(log.text, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            log.timestampText,
                            style = MaterialTheme.typography.labelSmall,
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
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    shape = RoundedCornerShape(16.dp, 16.dp, 16.dp, 4.dp),
                    modifier = Modifier.widthIn(max = 280.dp)
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("Muse", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(log.text, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            log.timestampText,
                            style = MaterialTheme.typography.labelSmall,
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
                    color = MaterialTheme.colorScheme.surfaceVariant,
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
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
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
                    maxLines = 3,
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
