package com.muse.voicebridge.api

import com.muse.voicebridge.model.ChannelInfo
import com.muse.voicebridge.model.VoicePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object BridgeApiClient {

    // Dedicated OkHttpClient with long read timeout for /api/talk
    private val talkClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(130, TimeUnit.SECONDS)
        .build()

    // Quick client for voice, channels, stop
    private val quickClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun sendTalk(baseUrl: String, token: String, text: String, channel: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = "${baseUrl.trim().trimEnd('/')}/api/talk"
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
                val url = "${baseUrl.trim().trimEnd('/')}/api/channels"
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
                    val list = (0 until arr.length()).map { i ->
                        val o = arr.getJSONObject(i)
                        ChannelInfo(
                            id = o.getString("id"),
                            label = o.optString("label", o.getString("id")),
                            ttsMode = if (o.has("tts_mode")) o.optString("tts_mode") else null
                        )
                    }
                    Pair(defaultCh, list.ifEmpty { listOf(ChannelInfo("voice", "音声会話（専用）")) })
                }
            }
        }

    suspend fun fetchVoice(baseUrl: String, token: String): Result<Pair<String, List<VoicePreset>>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = "${baseUrl.trim().trimEnd('/')}/api/voice"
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
                    val list = (0 until arr.length()).map { i ->
                        val o = arr.getJSONObject(i)
                        VoicePreset(
                            id = o.getString("id"),
                            label = o.optString("label", o.getString("id"))
                        )
                    }
                    Pair(current, list)
                }
            }
        }

    suspend fun setVoice(baseUrl: String, token: String, presetId: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = "${baseUrl.trim().trimEnd('/')}/api/voice"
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

    suspend fun sendStop(baseUrl: String, token: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = "${baseUrl.trim().trimEnd('/')}/api/stop"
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
