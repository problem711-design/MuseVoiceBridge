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
    val pendingApproval: ApprovalRequest? = null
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
