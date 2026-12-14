package com.muse.voicebridge.api

import com.muse.voicebridge.model.ChannelInfo
import com.muse.voicebridge.model.VoicePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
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

    fun isValidBaseUrl(rawUrl: String): Boolean {
        val normalized = rawUrl.trim().trimEnd('/')
        val httpUrl = normalized.toHttpUrlOrNull() ?: return false
        return httpUrl.host.isNotBlank()
    }

    private fun buildEndpointUrl(baseUrl: String, path: String): String {
        val normalized = baseUrl.trim().trimEnd('/')
        val full = "$normalized$path"
        requireNotNull(full.toHttpUrlOrNull()) { "接続先URLの形式が正しくありません" }
        return full
    }

    suspend fun sendTalk(baseUrl: String, token: String, text: String, channel: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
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
            runCatching {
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
            runCatching {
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
                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                        val id = o.optString("id", "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        VoicePreset(
                            id = id,
                            label = o.optString("label", id)
                        )
                    }
                    Pair(current, list)
                }
            }
        }

    suspend fun setVoice(baseUrl: String, token: String, presetId: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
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

    suspend fun respondApproval(
        baseUrl: String, token: String, approvalId: String,
        decision: String, code: String?, via: String
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val url = buildEndpointUrl(baseUrl, "/api/approval/$approvalId/respond")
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

    suspend fun sendStop(baseUrl: String, token: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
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
}
