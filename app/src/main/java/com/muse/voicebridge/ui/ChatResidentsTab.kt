package com.muse.voicebridge.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.muse.voicebridge.model.AvatarInfo
import com.muse.voicebridge.model.ChatResident
import com.muse.voicebridge.model.ChatResidentFilter
import com.muse.voicebridge.model.ChatResidentMode
import com.muse.voicebridge.model.ChatResidentPatch
import com.muse.voicebridge.model.ChatResidentsSnapshot
import com.muse.voicebridge.model.RoleCatalogEntry
import com.muse.voicebridge.model.VoicePreset
import com.muse.voicebridge.model.filterAndSortChatResidents

@Composable
fun ChatResidentsTab(
    chats: List<ChatResident>,
    roleCatalog: List<RoleCatalogEntry> = emptyList(),
    unassignedCount: Int,
    availableVoicePresets: List<VoicePreset>,
    availableAvatars: List<AvatarInfo>,
    loading: Boolean,
    errorMessage: String?,
    onRefresh: () -> Unit,
    onSaveResident: (chatId: String, patch: ChatResidentPatch, onDone: (Result<ChatResidentsSnapshot>) -> Unit) -> Unit,
    onDeleteResident: (chatId: String, onDone: (Result<ChatResidentsSnapshot>) -> Unit) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(ChatResidentFilter.ALL) }
    var editingResident by remember { mutableStateOf<ChatResident?>(null) }

    val presetLabels = remember(availableVoicePresets) {
        availableVoicePresets.associate { it.id to it.displayLabel }
    }
    val avatarLabels = remember(availableAvatars) {
        availableAvatars.associate { it.id to it.label }
    }
    val roleLabels = remember(roleCatalog) {
        roleCatalog.associate { it.roleId to it.displayName }
    }

    val filteredChats = remember(chats, searchQuery, selectedFilter, presetLabels) {
        filterAndSortChatResidents(chats, searchQuery, selectedFilter, presetLabels)
    }

    val fixedCount = remember(chats) { chats.count { it.mode == ChatResidentMode.FIXED } }
    val selectedCount = remember(chats) { chats.count { it.mode == ChatResidentMode.SELECTED } }
    val appOwnedCount = remember(chats) {
        chats.count { it.assignmentSource == "app" || it.nameSource == "app" }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("名前・ID・ロール・声で検索…", fontSize = 13.sp) },
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "検索クリア", modifier = Modifier.size(18.dp))
                        }
                    }
                } else null,
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onRefresh, enabled = !loading) {
                if (loading) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = "再読み込み")
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = selectedFilter == ChatResidentFilter.ALL,
                onClick = { selectedFilter = ChatResidentFilter.ALL },
                label = { Text("すべて ${chats.size}", fontSize = 12.sp) }
            )
            FilterChip(
                selected = selectedFilter == ChatResidentFilter.UNASSIGNED,
                onClick = { selectedFilter = ChatResidentFilter.UNASSIGNED },
                label = { Text("未設定 $unassignedCount", fontSize = 12.sp) }
            )
            FilterChip(
                selected = selectedFilter == ChatResidentFilter.FIXED,
                onClick = { selectedFilter = ChatResidentFilter.FIXED },
                label = { Text("固定 $fixedCount", fontSize = 12.sp) }
            )
            FilterChip(
                selected = selectedFilter == ChatResidentFilter.SELECTED,
                onClick = { selectedFilter = ChatResidentFilter.SELECTED },
                label = { Text("音声窓口 $selectedCount", fontSize = 12.sp) }
            )
            FilterChip(
                selected = selectedFilter == ChatResidentFilter.APP_OWNED,
                onClick = { selectedFilter = ChatResidentFilter.APP_OWNED },
                label = { Text("アプリ優先 $appOwnedCount", fontSize = 12.sp) }
            )
        }

        if (!errorMessage.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = errorMessage,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        if (filteredChats.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (chats.isEmpty()) "登録されたチャットはありません" else "条件に一致するチャットがありません",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filteredChats, key = { it.chatId }) { resident ->
                    ChatResidentRowCard(
                        resident = resident,
                        roleLabel = resident.role?.let { roleLabels[it] ?: it },
                        presetLabel = resident.preset?.let { presetLabels[it] ?: it },
                        avatarLabel = resident.avatar?.let { avatarLabels[it] ?: it },
                        onClick = { editingResident = resident }
                    )
                }
            }
        }
    }

    editingResident?.let { target ->
        ChatResidentEditDialog(
            resident = target,
            roleCatalog = roleCatalog,
            availableVoicePresets = availableVoicePresets,
            availableAvatars = availableAvatars,
            onSave = { patch, onDone -> onSaveResident(target.chatId, patch, onDone) },
            onDelete = { onDone -> onDeleteResident(target.chatId, onDone) },
            onDismiss = { editingResident = null }
        )
    }
}

@Composable
private fun ChatResidentRowCard(
    resident: ChatResident,
    roleLabel: String?,
    presetLabel: String?,
    avatarLabel: String?,
    onClick: () -> Unit
) {
    val (modeLabel, modeBg, modeFg) = when (resident.mode) {
        ChatResidentMode.UNASSIGNED -> Triple(
            "未設定",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer
        )
        ChatResidentMode.SELECTED -> Triple(
            "音声窓口",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer
        )
        ChatResidentMode.FIXED -> Triple(
            "固定",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer
        )
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(color = modeBg, shape = RoundedCornerShape(6.dp)) {
                    Text(
                        text = modeLabel,
                        color = modeFg,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                sourceLabel(resident.assignmentSource)?.let { src ->
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = src,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                if (resident.mode == ChatResidentMode.FIXED && !resident.presetValid) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                        Text(
                            text = "未登録の声",
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                if (resident.chatStatus != "active") {
                    Text(
                        text = if (resident.chatStatus == "archived") "アーカイブ済み" else "見つからない",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (resident.scope == "common") {
                    Text(text = "共通話題", fontSize = 11.sp)
                }
                if (resident.isDefault) {
                    Text(text = "既定", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                if (!resident.role.isNullOrBlank() && !resident.roleValid) {
                    Text(
                        text = "⚠ 未知のロール",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                if (resident.blockedCount > 0) {
                    val timeHint = formatShortTime(resident.lastBlockedAt)
                    Text(
                        text = if (timeHint != null) "停止 ${resident.blockedCount}回 ($timeHint)" else "停止 ${resident.blockedCount}回",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 11.sp
                    )
                }
            }

            Text(
                text = resident.name ?: "(名前未設定)",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = resident.chatId,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            val summary = when (resident.mode) {
                ChatResidentMode.UNASSIGNED -> "発話停止中（タップして住人を割り当て）"
                ChatResidentMode.SELECTED -> buildString {
                    append("選択中の声・アバターに追従")
                    if (!roleLabel.isNullOrBlank()) append(" / $roleLabel")
                }
                ChatResidentMode.FIXED -> buildString {
                    append(presetLabel ?: "(声未指定)")
                    if (!roleLabel.isNullOrBlank()) append(" / $roleLabel")
                    if (!avatarLabel.isNullOrBlank()) append(" / 姿: $avatarLabel")
                }
            }
            Text(
                text = summary,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ChatResidentEditDialog(
    resident: ChatResident,
    roleCatalog: List<RoleCatalogEntry>,
    availableVoicePresets: List<VoicePreset>,
    availableAvatars: List<AvatarInfo>,
    onSave: (ChatResidentPatch, onDone: (Result<ChatResidentsSnapshot>) -> Unit) -> Unit,
    onDelete: (onDone: (Result<ChatResidentsSnapshot>) -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var name by remember(resident.chatId) { mutableStateOf(resident.name ?: "") }
    var mode by remember(resident.chatId) { mutableStateOf(resident.mode) }
    var preset by remember(resident.chatId) {
        mutableStateOf(
            resident.preset ?: availableVoicePresets.firstOrNull()?.id ?: ""
        )
    }
    var avatar by remember(resident.chatId) { mutableStateOf(resident.avatar) }
    var role by remember(resident.chatId) { mutableStateOf(resident.role) }
    var scope by remember(resident.chatId) { mutableStateOf(resident.scope) }
    var exposeToSpace by remember(resident.chatId) { mutableStateOf(resident.exposeToSpace) }
    var isDefault by remember(resident.chatId) { mutableStateOf(resident.isDefault) }
    var roleExpanded by remember { mutableStateOf(false) }
    var voiceExpanded by remember { mutableStateOf(false) }
    var avatarExpanded by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!submitting) onDismiss() },
        title = { Text("住人設定") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("chat_id", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = resident.chatId,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("chat_id", resident.chatId))
                        Toast.makeText(context, "chat_idをコピーしました", Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "chat_idをコピー", modifier = Modifier.size(18.dp))
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 80) name = it },
                    label = { Text("チャット表示名（任意・最大80文字）") },
                    singleLine = true,
                    enabled = !submitting,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("種別", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = mode == ChatResidentMode.FIXED,
                        onClick = {
                            mode = ChatResidentMode.FIXED
                            if (preset.isBlank()) {
                                preset = availableVoicePresets.firstOrNull()?.id ?: ""
                            }
                        },
                        enabled = !submitting,
                        label = { Text("固定") }
                    )
                    FilterChip(
                        selected = mode == ChatResidentMode.SELECTED,
                        onClick = { mode = ChatResidentMode.SELECTED },
                        enabled = !submitting,
                        label = { Text("音声窓口（選択中の声）") }
                    )
                    FilterChip(
                        selected = mode == ChatResidentMode.UNASSIGNED,
                        onClick = { mode = ChatResidentMode.UNASSIGNED },
                        enabled = !submitting,
                        label = { Text("未設定（発話停止）") }
                    )
                }

                if (mode == ChatResidentMode.FIXED) {
                    HorizontalDivider()
                    Text("ボイス", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    val matchedPreset = availableVoicePresets.firstOrNull { it.id == preset }
                    val presetText = when {
                        matchedPreset != null -> matchedPreset.displayLabel
                        preset.isNotBlank() -> "⚠ 未登録: $preset"
                        else -> "（未選択）"
                    }
                    Box {
                        OutlinedButton(
                            onClick = { voiceExpanded = true },
                            enabled = !submitting,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(presetText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DropdownMenu(
                            expanded = voiceExpanded,
                            onDismissRequest = { voiceExpanded = false }
                        ) {
                            availableVoicePresets.forEach { p ->
                                DropdownMenuItem(
                                    text = { Text(p.displayLabel) },
                                    onClick = {
                                        preset = p.id
                                        voiceExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    Text("アバター（任意）", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    val avatarText = avatar?.let { id ->
                        availableAvatars.firstOrNull { it.id == id }?.label ?: id
                    } ?: "指定なし（アプリ選択に干渉しない）"
                    Box {
                        OutlinedButton(
                            onClick = { avatarExpanded = true },
                            enabled = !submitting,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(avatarText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DropdownMenu(
                            expanded = avatarExpanded,
                            onDismissRequest = { avatarExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("指定なし（アプリ選択に干渉しない）") },
                                onClick = {
                                    avatar = null
                                    avatarExpanded = false
                                }
                            )
                            availableAvatars.forEach { av ->
                                DropdownMenuItem(
                                    text = { Text(av.label) },
                                    onClick = {
                                        avatar = av.id
                                        avatarExpanded = false
                                    }
                                )
                            }
                        }
                    }

                }

                HorizontalDivider()
                Text("ロール（住人）", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                val matchedRole = roleCatalog.firstOrNull { it.roleId == role }
                val roleText = when {
                    role == null -> "未設定"
                    matchedRole != null && matchedRole.active -> matchedRole.displayName
                    matchedRole != null -> "⚠ 無効化済み: ${matchedRole.displayName}"
                    else -> "⚠ 未知のロール: $role（保持中）"
                }
                Box {
                    OutlinedButton(
                        onClick = { roleExpanded = true },
                        enabled = !submitting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(roleText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    DropdownMenu(
                        expanded = roleExpanded,
                        onDismissRequest = { roleExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("未設定") },
                            onClick = { role = null; roleExpanded = false }
                        )
                        roleCatalog.filter { it.active }.forEach { entry ->
                            DropdownMenuItem(
                                text = { Text(entry.displayName) },
                                onClick = {
                                    role = entry.roleId
                                    // 既定ボイス/アバターがあれば空欄時のみ補う
                                    if (mode == ChatResidentMode.FIXED) {
                                        entry.defaultVoice?.let { preset = it }
                                        if (avatar == null) avatar = entry.defaultAvatar
                                    }
                                    roleExpanded = false
                                }
                            )
                        }
                        if (role != null && matchedRole == null) {
                            DropdownMenuItem(
                                text = { Text("⚠ 未知のロール: $role（保持）") },
                                onClick = { roleExpanded = false }
                            )
                        }
                    }
                }
                if (roleCatalog.none { it.active }) {
                    Text(
                        "ロール一覧がまだ同期されていません。Muse側から同期すると選べるようになります。",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Text("話題の範囲", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = scope == "resident",
                        onClick = { scope = "resident" },
                        enabled = !submitting,
                        label = { Text("住人の話題") }
                    )
                    FilterChip(
                        selected = scope == "common",
                        onClick = { scope = "common" },
                        enabled = !submitting,
                        label = { Text("共通話題（全住人）") }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("街（MuseCity）に公開", fontSize = 13.sp)
                        Text(
                            "公開には有効なロールか共通話題が必要です",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = exposeToSpace,
                        onCheckedChange = { exposeToSpace = it },
                        enabled = !submitting
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("既定の話題にする", fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = isDefault,
                        onCheckedChange = { isDefault = it },
                        enabled = !submitting
                    )
                }
                if (resident.chatStatus != "active") {
                    Text(
                        if (resident.chatStatus == "archived") "このチャットはアーカイブ済みです（街には出ません）"
                        else "このチャットは見つかりません（街には出ません）",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                HorizontalDivider()
                val assignOwner = when (resident.assignmentSource) {
                    "app" -> "アプリで設定済み（Claude流し込みから保護）"
                    "muse" -> "Muse（Claude）から設定"
                    "migrated" -> "初期移行データ"
                    "auto" -> "未設定として自動登録"
                    else -> "-"
                }
                Text("割り当て元: $assignOwner", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val nameOwner = when (resident.nameSource) {
                    "app" -> "アプリで編集済み（Claude流し込みから保護）"
                    "muse" -> "Muse（Claude）から取得"
                    "migrated" -> "初期移行データ"
                    "auto" -> "初回発話時に自動取得"
                    else -> "-"
                }
                Text("名前元: $nameOwner", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (resident.blockedCount > 0) {
                    Text(
                        "ブロック回数: ${resident.blockedCount}回（最終: ${resident.lastBlockedAt ?: "-"}）",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                if (!errorMsg.isNullOrBlank()) {
                    Text(errorMsg!!, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }

                Spacer(modifier = Modifier.height(2.dp))
                OutlinedButton(
                    onClick = { showDeleteConfirm = true },
                    enabled = !submitting,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("一覧から削除")
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !submitting,
                onClick = {
                    if (mode == ChatResidentMode.FIXED && preset.isBlank()) {
                        errorMsg = "固定モードではボイスを選択してください"
                        return@Button
                    }
                    errorMsg = null
                    submitting = true
                    val trimmedName = name.trim().takeIf { it.isNotEmpty() }
                    val selectedRole = if (mode == ChatResidentMode.UNASSIGNED) null else role
                    // 公開要件を満たさない場合は自動で非公開にして保存を通す
                    val roleActive = roleCatalog.any { it.roleId == selectedRole && it.active }
                    val effectiveExpose = exposeToSpace && (scope == "common" || roleActive)
                    val patch = ChatResidentPatch(
                        name = trimmedName,
                        hasName = true,
                        mode = mode,
                        hasMode = true,
                        preset = if (mode == ChatResidentMode.FIXED) preset.trim() else null,
                        hasPreset = true,
                        avatar = if (mode == ChatResidentMode.FIXED) avatar else null,
                        hasAvatar = true,
                        role = selectedRole,
                        hasRole = true,
                        scope = scope,
                        hasScope = true,
                        isDefault = isDefault,
                        hasIsDefault = true,
                        exposeToSpace = effectiveExpose,
                        hasExposeToSpace = true
                    )
                    onSave(patch) { res ->
                        submitting = false
                        res.onSuccess { onDismiss() }
                            .onFailure { err -> errorMsg = err.message ?: "保存に失敗しました" }
                    }
                }
            ) {
                Text(if (submitting) "保存中…" else "保存")
            }
        },
        dismissButton = {
            TextButton(enabled = !submitting, onClick = onDismiss) {
                Text("キャンセル")
            }
        }
    )

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { if (!submitting) showDeleteConfirm = false },
            title = { Text("チャットを削除") },
            text = {
                Text("「${resident.name ?: resident.chatId}」を対応表から削除します。\n（このチャットが再度発話すると未設定として再登録されます）")
            },
            confirmButton = {
                Button(
                    enabled = !submitting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    onClick = {
                        submitting = true
                        errorMsg = null
                        onDelete { res ->
                            submitting = false
                            showDeleteConfirm = false
                            res.onSuccess { onDismiss() }
                                .onFailure { err -> errorMsg = err.message ?: "削除に失敗しました" }
                        }
                    }
                ) {
                    Text("削除する")
                }
            },
            dismissButton = {
                TextButton(enabled = !submitting, onClick = { showDeleteConfirm = false }) {
                    Text("キャンセル")
                }
            }
        )
    }
}

private fun sourceLabel(source: String?): String? = when (source) {
    "app" -> "アプリ"
    "muse" -> "Muse"
    "migrated" -> "移行"
    "auto" -> "自動"
    else -> null
}

private fun formatShortTime(iso: String?): String? {
    if (iso.isNullOrBlank()) return null
    val tIdx = iso.indexOf('T')
    if (tIdx < 0 || iso.length < tIdx + 6) return null
    return iso.substring(tIdx + 1, tIdx + 6)
}
