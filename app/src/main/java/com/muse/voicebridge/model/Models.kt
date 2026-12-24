package com.muse.voicebridge.model

enum class ConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING
}

data class ConnectionProfile(
    val id: String,
    val name: String,
    val baseUrl: String,
    val token: String
)

data class SpeakPayload(
    val seq: Long,
    val wavUrl: String?,
    val text: String,
    val target: String,
    val expiresAtEpochSec: Double,
    val expression: String? = null,
    val motion: String? = null,
    val pose: String? = null,
    val playbackSpeed: Float = 1f
)

data class ChannelInfo(
    val id: String,
    val label: String,
    val ttsMode: String? = null
)

data class VoicePreset(
    val id: String,
    val label: String,
    /** ロール（キャラ）名。ブリッジが送らない旧形式では null。 */
    val role: String? = null,
    /** VOICEVOX等のクレジット表記（選択中は表示する）。 */
    val credit: String? = null
) {
    /** role があれば「女性ボイス（後輩）」形式、無ければ従来の label のみ。 */
    val displayLabel: String
        get() {
            val r = role?.trim().orEmpty()
            return if (r.isEmpty() || label.contains(r)) label else "$label（$r）"
        }
}

/** 自立モード（沈黙時にMuseが自分から話す）のブリッジ側状態。 */
data class JiritsuInfo(
    val enabled: Boolean = false,
    val intervalMin: Int = 10,
    val firesLastHour: Int = 0,
    val hourlyCap: Int = 6,
    val nextDueInSec: Int? = null
)

data class ApprovalRequest(
    val id: String,
    val title: String,
    val detail: String,
    val level: String,
    val code: String,
    val expiresAtEpochSec: Double
)

data class LogMessage(
    val id: Long,
    val role: String, // "user", "muse", "system", "status", "error"
    val text: String,
    val timestampText: String
)

enum class ChatResidentMode(val wireValue: String) {
    UNASSIGNED("unassigned"),
    FIXED("fixed"),
    SELECTED("selected");

    companion object {
        fun fromWire(value: String?): ChatResidentMode =
            entries.firstOrNull { it.wireValue == value } ?: UNASSIGNED
    }
}

enum class ChatResidentFilter {
    ALL,
    UNASSIGNED,
    FIXED,
    SELECTED,
    APP_OWNED
}

/** ロールカタログ1件（Muse側からブリッジへ同期される正本）。 */
data class RoleCatalogEntry(
    val roleId: String,
    val displayName: String,
    val defaultVoice: String? = null,
    val defaultAvatar: String? = null,
    val active: Boolean = true
)

data class ChatResident(
    val chatId: String,
    val name: String? = null,
    val mode: ChatResidentMode = ChatResidentMode.UNASSIGNED,
    val preset: String? = null,
    val avatar: String? = null,
    val role: String? = null,
    val scope: String = "resident",
    val sortOrder: Int = 0,
    val isDefault: Boolean = false,
    val exposeToSpace: Boolean = true,
    val chatStatus: String = "active",
    val roleSource: String? = null,
    val roleValid: Boolean = true,
    val assignmentSource: String? = null,
    val nameSource: String? = null,
    val presetValid: Boolean = true,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val lastSeenAt: String? = null,
    val lastBlockedAt: String? = null,
    val blockedCount: Int = 0
)

data class ChatResidentPatch(
    val name: String? = null,
    val hasName: Boolean = false,
    val mode: ChatResidentMode? = null,
    val hasMode: Boolean = false,
    val preset: String? = null,
    val hasPreset: Boolean = false,
    val avatar: String? = null,
    val hasAvatar: Boolean = false,
    val role: String? = null,
    val hasRole: Boolean = false,
    val scope: String? = null,
    val hasScope: Boolean = false,
    val sortOrder: Int? = null,
    val hasSortOrder: Boolean = false,
    val isDefault: Boolean? = null,
    val hasIsDefault: Boolean = false,
    val exposeToSpace: Boolean? = null,
    val hasExposeToSpace: Boolean = false
)

data class ChatResidentsSnapshot(
    val schemaVersion: Int = 1,
    val unassignedCount: Int = 0,
    val chats: List<ChatResident> = emptyList(),
    val roles: List<RoleCatalogEntry> = emptyList()
)

fun filterAndSortChatResidents(
    chats: List<ChatResident>,
    query: String,
    filter: ChatResidentFilter,
    presetLabels: Map<String, String> = emptyMap()
): List<ChatResident> {
    val q = query.trim().lowercase()
    return chats
        .filter { item ->
            val matchesFilter = when (filter) {
                ChatResidentFilter.ALL -> true
                ChatResidentFilter.UNASSIGNED -> item.mode == ChatResidentMode.UNASSIGNED
                ChatResidentFilter.FIXED -> item.mode == ChatResidentMode.FIXED
                ChatResidentFilter.SELECTED -> item.mode == ChatResidentMode.SELECTED
                ChatResidentFilter.APP_OWNED ->
                    item.assignmentSource == "app" || item.nameSource == "app"
            }
            if (!matchesFilter) return@filter false
            if (q.isEmpty()) return@filter true
            val presetLabel = item.preset?.let { presetLabels[it] }.orEmpty()
            listOfNotNull(item.name, item.chatId, item.role, item.preset, presetLabel)
                .any { it.lowercase().contains(q) }
        }
        .sortedWith { a, b ->
            val groupA = when (a.mode) {
                ChatResidentMode.UNASSIGNED -> 0
                ChatResidentMode.SELECTED -> 1
                ChatResidentMode.FIXED -> 2
            }
            val groupB = when (b.mode) {
                ChatResidentMode.UNASSIGNED -> 0
                ChatResidentMode.SELECTED -> 1
                ChatResidentMode.FIXED -> 2
            }
            if (groupA != groupB) return@sortedWith groupA.compareTo(groupB)
            if (a.mode == ChatResidentMode.UNASSIGNED) {
                val blkCmp = (b.lastBlockedAt ?: "").compareTo(a.lastBlockedAt ?: "")
                if (blkCmp != 0) return@sortedWith blkCmp
                val updCmp = (b.updatedAt ?: "").compareTo(a.updatedAt ?: "")
                if (updCmp != 0) return@sortedWith updCmp
            } else if (a.mode == ChatResidentMode.FIXED) {
                val validCmp = a.presetValid.compareTo(b.presetValid) // false(無効)を先に表示
                if (validCmp != 0) return@sortedWith validCmp
            }
            val labelA = (a.name ?: a.chatId).lowercase()
            val labelB = (b.name ?: b.chatId).lowercase()
            val nameCmp = labelA.compareTo(labelB)
            if (nameCmp != 0) nameCmp else a.chatId.compareTo(b.chatId)
        }
}

sealed class BridgeEvent {
    data class Status(val state: String) : BridgeEvent()
    data class Subtitle(val role: String, val text: String) : BridgeEvent()
    data class Speak(val payload: SpeakPayload) : BridgeEvent()
    data class RouteChanged(
        val target: String,
        val override: String,
        val phoneOnline: Boolean,
        val pcOnline: Boolean
    ) : BridgeEvent()
    data class VoiceChanged(
        val current: String,
        val presets: List<VoicePreset> = emptyList()
    ) : BridgeEvent()
    data class JiritsuChanged(val info: JiritsuInfo) : BridgeEvent()
    data class ChannelsUpdated(
        val defaultChannel: String,
        val channels: List<ChannelInfo>
    ) : BridgeEvent()
    data class Error(val message: String) : BridgeEvent()
    data class ApprovalRequested(val request: ApprovalRequest) : BridgeEvent()
    data class ApprovalResolved(val id: String, val status: String) : BridgeEvent()
    data class ChatResidentsChanged(val snapshot: ChatResidentsSnapshot) : BridgeEvent()
}

data class ServiceUiState(
    val status: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val statusDetail: String = "未接続",
    val activeProfileId: String = "funnel",
    val isPlaying: Boolean = false,
    val localMuted: Boolean = false,
    val routeTarget: String = "-",
    val currentVoice: String = "muse",
    val availableVoicePresets: List<VoicePreset> = listOf(
        VoicePreset("muse", "女性ボイス (Muse)"),
        VoicePreset("muse-male", "男性ボイス (Muse)")
    ),
    val selectedChannel: String = "voice",
    val availableChannels: List<ChannelInfo> = listOf(
        ChannelInfo("voice", "音声会話（専用）")
    ),
    val thinking: Boolean = false,
    val lastSubtitle: String = "",
    val lastEventTimeText: String = "-",
    val lastHeartbeatTimeText: String = "-",
    val queuedCount: Int = 0,
    val phoneOnline: Boolean = false,
    val pcOnline: Boolean = false,
    val jiritsu: JiritsuInfo = JiritsuInfo(),
    val logs: List<LogMessage> = emptyList(),
    val pendingApproval: ApprovalRequest? = null,
    val chatResidents: List<ChatResident> = emptyList(),
    val roleCatalog: List<RoleCatalogEntry> = emptyList(),
    val unassignedChatCount: Int = 0
)

data class AvatarInfo(
    val id: String,
    val label: String,
    val motions: List<String> = emptyList(),
    val fallbacks: Map<String, String> = emptyMap()
) {
    /** 宣言に無いモーションは引かず、フォールバックを辿る。無ければ null。 */
    fun resolveMotion(motionId: String): String? {
        val seen = mutableSetOf<String>()
        var current: String? = motionId
        while (current != null && seen.add(current)) {
            if (current in motions) return current
            current = fallbacks[current]
        }
        return null
    }
}

data class AvatarPackageFile(
    val path: String,
    val size: Long,
    val sha256: String
)

data class AvatarPackage(
    val id: String,
    val label: String,
    val motions: List<String>,
    val fallbacks: Map<String, String>,
    val files: List<AvatarPackageFile>,
    val totalSize: Long
)
