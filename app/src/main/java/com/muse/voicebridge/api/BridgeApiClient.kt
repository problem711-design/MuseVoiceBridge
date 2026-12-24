package com.muse.voicebridge.api

import com.muse.voicebridge.model.AvatarInfo
import com.muse.voicebridge.model.AvatarPackage
import com.muse.voicebridge.model.AvatarPackageFile
import com.muse.voicebridge.model.ChannelInfo
import com.muse.voicebridge.model.ChatResident
import com.muse.voicebridge.model.ChatResidentMode
import com.muse.voicebridge.model.ChatResidentPatch
import com.muse.voicebridge.model.ChatResidentsSnapshot
import com.muse.voicebridge.model.RoleCatalogEntry
import com.muse.voicebridge.model.JiritsuInfo
import com.muse.voicebridge.model.VoicePreset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

object BridgeApiClient {

    private val baseClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .build()

    // Dedicated OkHttpClient with long read timeout for /api/talk
    private val talkClient = baseClient.newBuilder()
        .readTimeout(130, TimeUnit.SECONDS)
        .build()

    // Quick client for voice, channels, stop
    private val quickClient = baseClient.newBuilder()
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    internal fun newClientBuilder(): OkHttpClient.Builder = baseClient.newBuilder()

    /** suspend 内で CancellationException だけは必ず再送出する runCatching。 */
    private inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }

    fun isValidBaseUrl(rawUrl: String): Boolean {
        val normalized = rawUrl.trim().trimEnd('/')
        val httpUrl = normalized.toHttpUrlOrNull() ?: return false
        return httpUrl.host.isNotBlank()
    }

    private fun buildEndpointUrl(baseUrl: String, path: String): String {
        val base = baseUrl.trim().toHttpUrlOrNull()
        requireNotNull(base) { "接続先URLの形式が正しくありません" }
        require(base.host.isNotBlank()) { "接続先URLの形式が正しくありません" }
        val resolved = base.resolve(path)
        requireNotNull(resolved) { "接続先URLの形式が正しくありません" }
        return resolved.toString()
    }

    /** 動的セグメント（ID・相対パス等）をエンコードして組み立てる。 */
    private fun buildEndpointUrl(baseUrl: String, segments: List<String>): String {
        val base = baseUrl.trim().trimEnd('/').toHttpUrlOrNull()
        requireNotNull(base) { "接続先URLの形式が正しくありません" }
        val builder = base.newBuilder()
        segments.forEach { builder.addPathSegment(it) }
        return builder.build().toString()
    }

    suspend fun sendTalk(baseUrl: String, token: String, text: String, channel: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                val url = buildEndpointUrl(baseUrl, "/api/talk")
                val json = JSONObject().apply {
                    put("text", text)
                    put("channel", channel)
                }
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .post(json.toString().toRequestBody(jsonMediaType))
                    .build()
                talkClient.newCall(req).execute().use { resp ->
                    if (resp.code == 403) {
                        error("スマホからのトーク機能が無効化されています (403)")
                    } else if (!resp.isSuccessful) {
                        error("送信エラー (HTTP ${resp.code})")
                    } else {
                        true
                    }
                }
            }
        }

    suspend fun fetchChannels(baseUrl: String, token: String): Result<Pair<String, List<ChannelInfo>>> =
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                val url = buildEndpointUrl(baseUrl, "/api/channels")
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                quickClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("GET /api/channels failed (HTTP ${resp.code})")
                    val body = resp.body?.string() ?: ""
                    val obj = JSONObject(body)
                    val defaultCh = obj.optString("default", "voice")
                    val arr = obj.optJSONArray("channels") ?: JSONArray()
                    val list = (0 until arr.length()).mapNotNull { i ->
                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                        val id = o.optString("id", "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        ChannelInfo(
                            id = id,
                            label = o.optString("label", id),
                            ttsMode = if (o.has("tts_mode") && !o.isNull("tts_mode")) o.optString("tts_mode") else null
                        )
                    }
                    Pair(defaultCh, list.ifEmpty { listOf(ChannelInfo("voice", "音声会話（専用）")) })
                }
            }
        }

    suspend fun fetchVoice(baseUrl: String, token: String): Result<Pair<String, List<VoicePreset>>> =
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                val url = buildEndpointUrl(baseUrl, "/api/voice")
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                quickClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("GET /api/voice failed (HTTP ${resp.code})")
                    val body = resp.body?.string() ?: ""
                    val obj = JSONObject(body)
                    val current = obj.optString("current", "muse")
                    val arr = obj.optJSONArray("presets") ?: JSONArray()
                    val list = (0 until arr.length()).mapNotNull { i ->
                        arr.optJSONObject(i)?.let { parseVoicePreset(it) }
                    }
                    Pair(current, list)
                }
            }
        }

    /**
     * プリセット1件のパース。role は文字列（"後輩"）でも
     * オブジェクト（{"name": "後輩"} 等）でも受け付け、無ければ null。
     * SSE の voice_changed（MuseBridgeService）と共用する。
     */
    fun parseVoicePreset(o: JSONObject): VoicePreset? {
        val id = o.optString("id", "").takeIf { it.isNotBlank() } ?: return null
        val roleObj = o.optJSONObject("role")
        val role = when {
            roleObj != null -> listOf("name", "label", "id")
                .firstNotNullOfOrNull { k -> roleObj.optString(k, "").takeIf { it.isNotBlank() } }
            o.has("role") && !o.isNull("role") ->
                o.optString("role", "").takeIf { it.isNotBlank() }
            else -> listOf("role_name", "role_label")
                .firstNotNullOfOrNull { k -> o.optString(k, "").takeIf { it.isNotBlank() } }
        }
        return VoicePreset(id = id, label = o.optString("label", id), role = role,
            credit = o.optString("credit", "").takeIf { it.isNotBlank() })
    }

    suspend fun setVoice(baseUrl: String, token: String, presetId: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                val url = buildEndpointUrl(baseUrl, "/api/voice")
                val json = JSONObject().apply {
                    put("preset", presetId)
                }
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .post(json.toString().toRequestBody(jsonMediaType))
                    .build()
                quickClient.newCall(req).execute().use { resp ->
                    resp.isSuccessful
                }
            }
        }

    /**
     * 自立モード状態のパース。SSE / heartbeat 応答と共用する。
     * 部分JSONでも欠けた項目（型が合わない項目も）は [current] の値を
     * 維持し、既定値で実状態を上書きしない。next_due_in_sec は
     * 明示的な null のときだけクリアし、キー自体が無ければ維持する。
     */
    fun parseJiritsu(o: JSONObject, current: JiritsuInfo = JiritsuInfo()): JiritsuInfo =
        JiritsuInfo(
            enabled = o.optBoolean("enabled", current.enabled),
            intervalMin = o.optInt("interval_min", current.intervalMin),
            firesLastHour = o.optInt("fires_last_hour", current.firesLastHour),
            hourlyCap = o.optInt("hourly_cap", current.hourlyCap),
            nextDueInSec = when {
                !o.has("next_due_in_sec") -> current.nextDueInSec
                o.isNull("next_due_in_sec") -> null
                else -> o.optInt("next_due_in_sec", current.nextDueInSec ?: 0)
            }
        )

    suspend fun fetchJiritsu(
        baseUrl: String,
        token: String,
        current: JiritsuInfo = JiritsuInfo()
    ): Result<JiritsuInfo> =
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                val url = buildEndpointUrl(baseUrl, "/api/jiritsu")
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                quickClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("GET /api/jiritsu failed (HTTP ${resp.code})")
                    parseJiritsu(JSONObject(resp.body?.string() ?: ""), current)
                }
            }
        }

    /** 自立モードのON/OFF・間隔設定。null の項目は変更しない。 */
    suspend fun setJiritsu(
        baseUrl: String,
        token: String,
        enabled: Boolean? = null,
        intervalMin: Int? = null,
        current: JiritsuInfo = JiritsuInfo()
    ): Result<JiritsuInfo> =
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                // 変更項目が無いのに {} を POST しない（呼び出し側の誤りとして失敗させる）
                require(enabled != null || intervalMin != null) {
                    "自立モード設定: enabled と intervalMin の両方が null です"
                }
                val url = buildEndpointUrl(baseUrl, "/api/jiritsu")
                val json = JSONObject().apply {
                    if (enabled != null) put("enabled", enabled)
                    if (intervalMin != null) put("interval_min", intervalMin)
                }
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .post(json.toString().toRequestBody(jsonMediaType))
                    .build()
                quickClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("POST /api/jiritsu failed (HTTP ${resp.code})")
                    parseJiritsu(JSONObject(resp.body?.string() ?: ""), current)
                }
            }
        }

    suspend fun respondApproval(
        baseUrl: String, token: String, approvalId: String,
        decision: String, code: String?, via: String
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val url = buildEndpointUrl(baseUrl, listOf("api", "approval", approvalId, "respond"))
            val json = JSONObject().apply {
                put("decision", decision)
                if (code != null) put("code", code)
                put("via", via)
            }
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .post(json.toString().toRequestBody(jsonMediaType))
                .build()
            quickClient.newCall(req).execute().use { resp -> resp.code }
        }
    }

    /** ネイティブ再生の開始をブリッジへ通知し、WebView側の口パク・
     *  モーション開始を音声に同期させる。失敗しても再生は止めない。 */
    suspend fun notifyPlaybackStarted(baseUrl: String, token: String, seq: Long): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                val url = buildEndpointUrl(baseUrl, "/api/playback_started")
                val json = JSONObject().apply { put("seq", seq) }
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .post(json.toString().toRequestBody(jsonMediaType))
                    .build()
                quickClient.newCall(req).execute().use { resp ->
                    resp.isSuccessful
                }
            }
        }

    /** ネイティブ再生の終了をブリッジへ通知する（playback_started の対）。 */
    suspend fun notifyPlaybackFinished(baseUrl: String, token: String, seq: Long): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                val url = buildEndpointUrl(baseUrl, "/api/playback_finished")
                val json = JSONObject().apply { put("seq", seq) }
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .post(json.toString().toRequestBody(jsonMediaType))
                    .build()
                quickClient.newCall(req).execute().use { resp ->
                    resp.isSuccessful
                }
            }
        }

    suspend fun sendStop(baseUrl: String, token: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                val url = buildEndpointUrl(baseUrl, "/api/stop")
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .post("{}".toRequestBody(jsonMediaType))
                    .build()
                quickClient.newCall(req).execute().use { resp ->
                    resp.isSuccessful
                }
            }
        }

    private fun parseFallbacks(obj: JSONObject): Map<String, String> {
        val fb = obj.optJSONObject("fallbacks") ?: return emptyMap()
        return fb.keys().asSequence().associateWith { fb.optString(it, "") }
            .filterValues { it.isNotBlank() }
    }

    private fun parseMotions(obj: JSONObject): List<String> {
        val arr = obj.optJSONArray("motions") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it, "").takeIf { v -> v.isNotBlank() } }
    }

    /** ブリッジが持つアバター一覧（モーション宣言付き）。 */
    suspend fun fetchAvatars(baseUrl: String, token: String): Result<Pair<String?, List<AvatarInfo>>> =
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                val url = buildEndpointUrl(baseUrl, "/api/avatars")
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                quickClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("GET /api/avatars failed (HTTP ${resp.code})")
                    val obj = JSONObject(resp.body?.string() ?: "")
                    val current = obj.optString("current", "").takeIf { it.isNotBlank() }
                    val arr = obj.optJSONArray("avatars") ?: JSONArray()
                    val list = (0 until arr.length()).mapNotNull { i ->
                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                        val id = o.optString("id", "").takeIf { it.isNotBlank() }
                            ?: return@mapNotNull null
                        AvatarInfo(
                            id = id,
                            label = o.optString("label", id),
                            motions = parseMotions(o),
                            fallbacks = parseFallbacks(o)
                        )
                    }
                    Pair(current, list)
                }
            }
        }

    /** ダウンロード用マニフェスト（宣言＋ファイル一覧＋ハッシュ）。 */
    suspend fun fetchAvatarPackage(baseUrl: String, token: String, avatarId: String): Result<AvatarPackage> =
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                val url = buildEndpointUrl(baseUrl, listOf("api", "avatars", avatarId))
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                quickClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("GET /api/avatars/$avatarId failed (HTTP ${resp.code})")
                    val obj = JSONObject(resp.body?.string() ?: "")
                    val responseId = obj.optString("id", "")
                    if (responseId != avatarId) {
                        error("アバターID不一致: 要求 $avatarId / 応答 $responseId")
                    }
                    val arr = obj.optJSONArray("files") ?: JSONArray()
                    val files = (0 until arr.length()).map { i ->
                        val o = arr.optJSONObject(i)
                            ?: error("マニフェスト不正: files[$i] がオブジェクトではありません")
                        val path = o.optString("path", "").takeIf { it.isNotBlank() }
                            ?: error("マニフェスト不正: files[$i].path がありません")
                        if (!o.has("size") || o.isNull("size")) {
                            error("マニフェスト不正: $path の size がありません")
                        }
                        val sha256 = o.optString("sha256", "").takeIf { it.isNotBlank() }
                            ?: error("マニフェスト不正: $path の sha256 がありません")
                        AvatarPackageFile(
                            path = path,
                            size = o.optLong("size", -1L),
                            sha256 = sha256
                        )
                    }
                    AvatarPackage(
                        id = responseId,
                        label = obj.optString("label", avatarId),
                        motions = parseMotions(obj),
                        fallbacks = parseFallbacks(obj),
                        files = files,
                        totalSize = obj.optLong("total_size", 0L)
                    )
                }
            }
        }

    /**
     * アバターファイルをストリームで [outFile] へ書き出し、
     * 実サイズと SHA-256 を返す（全量をメモリに載せない）。
     */
    suspend fun downloadAvatarFileTo(
        baseUrl: String, token: String, avatarId: String, relPath: String, outFile: File,
        expectedSize: Long = -1L
    ): Result<Pair<Long, String>> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val segments = listOf("api", "avatars", avatarId, "files") +
                relPath.split('/').filter { it.isNotEmpty() }
            val url = buildEndpointUrl(baseUrl, segments)
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            quickClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("GET avatar file failed (HTTP ${resp.code})")
                val body = resp.body ?: error("空のレスポンス")
                val digest = MessageDigest.getInstance("SHA-256")
                var total = 0L
                body.byteStream().use { input ->
                    outFile.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (expectedSize >= 0 && total + read > expectedSize) {
                                error("ダウンロードサイズ上限超過: $avatarId/$relPath")
                            }
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                            total += read
                        }
                    }
                }
                total to digest.digest().joinToString("") { "%02x".format(it) }
            }
        }
    }

    /** 現在のアバターをブリッジ側にも通知（PC/スマホで共通化）。 */
    suspend fun setAvatar(baseUrl: String, token: String, avatarId: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                val url = buildEndpointUrl(baseUrl, "/api/avatar")
                val json = JSONObject().apply { put("avatar", avatarId) }
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .post(json.toString().toRequestBody(jsonMediaType))
                    .build()
                quickClient.newCall(req).execute().use { resp -> resp.isSuccessful }
            }
        }

    private fun JSONObject.optNullableString(key: String): String? =
        if (has(key) && !isNull(key)) optString(key, "").takeIf { it.isNotBlank() } else null

    /**
     * チャット住人対応表のパース（GET /api/chats、PUT/DELETE 応答、SSE chat_residents_changed 共用）。
     */
    fun parseChatResidents(obj: JSONObject): ChatResidentsSnapshot {
        val arr = obj.optJSONArray("chats") ?: JSONArray()
        val list = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val chatId = o.optString("chat_id", "").takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            ChatResident(
                chatId = chatId,
                name = o.optNullableString("name"),
                mode = ChatResidentMode.fromWire(o.optNullableString("mode")),
                preset = o.optNullableString("preset"),
                avatar = o.optNullableString("avatar"),
                role = o.optNullableString("role"),
                scope = o.optNullableString("scope") ?: "resident",
                sortOrder = o.optInt("sort_order", 0),
                isDefault = o.optBoolean("is_default", false),
                exposeToSpace = o.optBoolean("expose_to_space", true),
                chatStatus = o.optNullableString("chat_status") ?: "active",
                roleSource = o.optNullableString("role_source"),
                roleValid = o.optBoolean("role_valid", true),
                assignmentSource = o.optNullableString("assignment_source"),
                nameSource = o.optNullableString("name_source"),
                presetValid = o.optBoolean("preset_valid", true),
                createdAt = o.optNullableString("created_at"),
                updatedAt = o.optNullableString("updated_at"),
                lastSeenAt = o.optNullableString("last_seen_at"),
                lastBlockedAt = o.optNullableString("last_blocked_at"),
                blockedCount = o.optInt("blocked_count", 0).coerceAtLeast(0)
            )
        }
        val computedUnassigned = list.count { it.mode == ChatResidentMode.UNASSIGNED }
        val unassignedCount = if (obj.has("unassigned_count") && !obj.isNull("unassigned_count")) {
            obj.optInt("unassigned_count", computedUnassigned).coerceAtLeast(0)
        } else {
            computedUnassigned
        }
        val rolesArr = obj.optJSONArray("roles") ?: JSONArray()
        val roles = (0 until rolesArr.length()).mapNotNull { i ->
            val o = rolesArr.optJSONObject(i) ?: return@mapNotNull null
            val roleId = o.optString("role_id", "").takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            RoleCatalogEntry(
                roleId = roleId,
                displayName = o.optNullableString("display_name") ?: roleId,
                defaultVoice = o.optNullableString("default_voice"),
                defaultAvatar = o.optNullableString("default_avatar"),
                active = o.optBoolean("active", true)
            )
        }
        return ChatResidentsSnapshot(
            schemaVersion = obj.optInt("schema_version", 1),
            unassignedCount = unassignedCount,
            chats = list,
            roles = roles
        )
    }

    suspend fun fetchChatResidents(
        baseUrl: String,
        token: String
    ): Result<ChatResidentsSnapshot> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val url = buildEndpointUrl(baseUrl, "/api/chats")
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            quickClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("GET /api/chats failed (HTTP ${resp.code})")
                parseChatResidents(JSONObject(resp.body?.string() ?: "{}"))
            }
        }
    }

    suspend fun updateChatResident(
        baseUrl: String,
        token: String,
        chatId: String,
        patch: ChatResidentPatch
    ): Result<ChatResidentsSnapshot> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val url = buildEndpointUrl(baseUrl, listOf("api", "chats", chatId))
            val json = JSONObject().apply {
                if (patch.hasName) put("name", patch.name ?: JSONObject.NULL)
                if (patch.hasMode && patch.mode != null) put("mode", patch.mode.wireValue)
                if (patch.hasPreset) put("preset", patch.preset ?: JSONObject.NULL)
                if (patch.hasAvatar) put("avatar", patch.avatar ?: JSONObject.NULL)
                if (patch.hasRole) put("role", patch.role ?: JSONObject.NULL)
                if (patch.hasScope && patch.scope != null) put("scope", patch.scope)
                if (patch.hasSortOrder && patch.sortOrder != null) put("sort_order", patch.sortOrder)
                if (patch.hasIsDefault && patch.isDefault != null) put("is_default", patch.isDefault)
                if (patch.hasExposeToSpace && patch.exposeToSpace != null) {
                    put("expose_to_space", patch.exposeToSpace)
                }
            }
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .put(json.toString().toRequestBody(jsonMediaType))
                .build()
            quickClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string() ?: ""
                if (!resp.isSuccessful) {
                    val detail = runCatching { JSONObject(body).optString("detail", "") }.getOrNull()
                    error(if (!detail.isNullOrBlank()) detail else "PUT /api/chats/$chatId failed (HTTP ${resp.code})")
                }
                parseChatResidents(JSONObject(body.ifBlank { "{}" }))
            }
        }
    }

    suspend fun deleteChatResident(
        baseUrl: String,
        token: String,
        chatId: String
    ): Result<ChatResidentsSnapshot> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val url = buildEndpointUrl(baseUrl, listOf("api", "chats", chatId))
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .delete()
                .build()
            quickClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string() ?: ""
                if (!resp.isSuccessful) {
                    val detail = runCatching { JSONObject(body).optString("detail", "") }.getOrNull()
                    error(if (!detail.isNullOrBlank()) detail else "DELETE /api/chats/$chatId failed (HTTP ${resp.code})")
                }
                parseChatResidents(JSONObject(body.ifBlank { "{}" }))
            }
        }
    }
}
