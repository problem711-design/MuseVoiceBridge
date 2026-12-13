package com.muse.voicebridge.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.muse.voicebridge.api.BridgeApiClient
import com.muse.voicebridge.bus.BridgeEventBus
import com.muse.voicebridge.data.ProfileStore
import com.muse.voicebridge.model.ConnectionProfile
import com.muse.voicebridge.model.ConnectionStatus
import com.muse.voicebridge.model.LogMessage
import com.muse.voicebridge.service.MuseBridgeService
import com.muse.voicebridge.speech.SpeechRecognizerHelper
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var speechHelper: SpeechRecognizerHelper

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Permission result */ }

    private var onAudioPermissionGranted: (() -> Unit)? = null
    private val audioPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            onAudioPermissionGranted?.invoke()
        } else {
            Toast.makeText(this, "マイクの使用許可が必要です", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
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
        startBridgeService(MuseBridgeService.ACTION_START)

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    MainScreen(
                        store = store,
                        speechHelper = speechHelper,
                        onRequestAudioPermission = { onGranted ->
                            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                                == PackageManager.PERMISSION_GRANTED
                            ) {
                                onGranted()
                            } else {
                                onAudioPermissionGranted = onGranted
                                audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        onServiceAction = { action -> startBridgeService(action) }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        speechHelper.destroy()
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
}

@Composable
private fun MainScreen(
    store: ProfileStore,
    speechHelper: SpeechRecognizerHelper,
    onRequestAudioPermission: (() -> Unit) -> Unit,
    onServiceAction: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val uiState by BridgeEventBus.uiState.collectAsState()
    val isListening by speechHelper.isListening.collectAsState()

    var showSettingsDialog by remember { mutableStateOf(false) }
    var autoSendSpeech by remember { mutableStateOf(true) }
    var inputText by remember { mutableStateOf("") }
    var isSending by remember { mutableStateOf(false) }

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

    Column(modifier = Modifier.fillMaxSize()) {
        // Top Header
        TopHeaderBar(
            uiState = uiState,
            autoSendSpeech = autoSendSpeech,
            onToggleAutoSend = { autoSendSpeech = it },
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
            onOpenSettings = { showSettingsDialog = true }
        )

        // Conversation Log Area
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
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
                    onRequestAudioPermission {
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
                }
            },
            onSendClick = {
                sendTalkMessage(inputText)
            }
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
}

@Composable
private fun TopHeaderBar(
    uiState: com.muse.voicebridge.model.ServiceUiState,
    autoSendSpeech: Boolean,
    onToggleAutoSend: (Boolean) -> Unit,
    onSelectVoice: (String) -> Unit,
    onOpenSettings: () -> Unit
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
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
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
                        fontSize = 15.sp
                    )
                }

                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Default.Settings, contentDescription = "設定")
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Voice selector dropdown chip
                Box {
                    val currentLabel = uiState.availableVoicePresets.firstOrNull { it.id == uiState.currentVoice }?.label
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

                // Auto Send Switch
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("音声自動送信", fontSize = 12.sp)
                    Spacer(modifier = Modifier.width(6.dp))
                    Switch(
                        checked = autoSendSpeech,
                        onCheckedChange = onToggleAutoSend
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatLogView(logs: List<LogMessage>) {
    val listState = rememberLazyListState()

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            listState.animateScrollToItem(logs.size - 1)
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
                            color = Color.Gray,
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
                            color = Color.Gray,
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
    uiState: com.muse.voicebridge.model.ServiceUiState,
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
        Column(modifier = Modifier.padding(8.dp)) {
            if (uiState.availableChannels.size > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("窓口: ", fontSize = 12.sp)
                    Box {
                        val currentLabel = uiState.availableChannels.firstOrNull { it.id == uiState.selectedChannel }?.label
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
                IconButton(
                    onClick = onSendClick,
                    enabled = inputText.isNotBlank() && !uiState.thinking && !isSending,
                    modifier = Modifier
                        .background(
                            if (inputText.isNotBlank() && !uiState.thinking && !isSending)
                                MaterialTheme.colorScheme.primary
                            else Color.LightGray,
                            CircleShape
                        )
                ) {
                    if (uiState.thinking || isSending) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Send,
                            contentDescription = "送信",
                            tint = Color.White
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
    uiState: com.muse.voicebridge.model.ServiceUiState,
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
                Text("ルーティング: ${uiState.routeTarget} / 再生中: ${if (uiState.isPlaying) "はい" else "いいえ"}")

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
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editToken,
                        onValueChange = { editToken = it },
                        label = { Text("phone_token") },
                        singleLine = true,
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
