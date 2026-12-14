package com.muse.voicebridge.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.muse.voicebridge.model.ConnectionProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.dataStore by preferencesDataStore(name = "muse_bridge_prefs")

class ProfileStore(private val context: Context) {

    private val KEY_PROFILES = stringPreferencesKey("profiles_json")
    private val KEY_ACTIVE_ID = stringPreferencesKey("active_profile_id")

    // トークンは AndroidKeyStore の AES/GCM 鍵で暗号化して保存する。
    // "enc:v1:" プレフィックス無しは移行前の平文としてそのまま読む（後方互換）。
    private val keyAlias = "muse_bridge_token_key"

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encryptToken(plain: String): String {
        if (plain.isEmpty()) return ""
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val combined = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            "enc:v1:" + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.getOrDefault(plain)
    }

    private fun decryptToken(raw: String): String {
        if (!raw.startsWith("enc:v1:")) return raw
        return runCatching {
            val combined = Base64.decode(raw.removePrefix("enc:v1:"), Base64.NO_WRAP)
            val iv = combined.copyOfRange(0, 12)
            val ct = combined.copyOfRange(12, combined.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrDefault("")
    }

    private fun defaultProfiles(): List<ConnectionProfile> = listOf(
        ConnectionProfile(
            id = "funnel",
            name = "外出先 / 通常 (Funnel HTTPS)",
            baseUrl = "https://your-tailscale-funnel.ts.net",
            token = ""
        ),
        ConnectionProfile(
            id = "lan",
            name = "自宅Wi-Fi直結 (LAN HTTP)",
            baseUrl = "http://192.168.x.x:8767",
            token = ""
        ),
        ConnectionProfile(
            id = "custom",
            name = "カスタムURL",
            baseUrl = "https://",
            token = ""
        )
    )

    val profilesFlow: Flow<List<ConnectionProfile>> = context.dataStore.data.map { prefs ->
        val raw = prefs[KEY_PROFILES]
        if (raw.isNullOrBlank()) {
            defaultProfiles()
        } else {
            runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    ConnectionProfile(
                        id = o.getString("id"),
                        name = o.getString("name"),
                        baseUrl = o.getString("baseUrl"),
                        token = decryptToken(o.optString("token", ""))
                    )
                }
            }.getOrElse { defaultProfiles() }
        }
    }

    val activeIdFlow: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_ACTIVE_ID] ?: "funnel"
    }

    companion object {
        private val cacheMutex = Mutex()

        @Volatile
        private var cachedProfiles: List<ConnectionProfile>? = null

        @Volatile
        private var cachedActiveId: String? = null
    }

    private fun pickActiveProfile(list: List<ConnectionProfile>, activeId: String): ConnectionProfile {
        return list.firstOrNull { it.id == activeId } ?: list.first()
    }

    suspend fun getActiveProfile(): ConnectionProfile {
        val cachedList = cachedProfiles
        val cachedId = cachedActiveId
        if (cachedList != null && cachedId != null) {
            return pickActiveProfile(cachedList, cachedId)
        }
        return cacheMutex.withLock {
            val lockedList = cachedProfiles
            val lockedId = cachedActiveId
            if (lockedList != null && lockedId != null) {
                pickActiveProfile(lockedList, lockedId)
            } else {
                val list = profilesFlow.first()
                val activeId = activeIdFlow.first()
                cachedProfiles = list
                cachedActiveId = activeId
                pickActiveProfile(list, activeId)
            }
        }
    }

    suspend fun setActiveProfileId(id: String) {
        cacheMutex.withLock {
            context.dataStore.edit { it[KEY_ACTIVE_ID] = id }
            if (cachedProfiles != null) {
                cachedActiveId = id
            }
        }
    }

    suspend fun saveProfile(updated: ConnectionProfile) {
        cacheMutex.withLock {
            val current = profilesFlow.first().toMutableList()
            val idx = current.indexOfFirst { it.id == updated.id }
            val normalized = updated.copy(
                baseUrl = updated.baseUrl.trim().trimEnd('/'),
                token = updated.token.trim()
            )
            if (idx >= 0) current[idx] = normalized else current.add(normalized)

            val arr = JSONArray()
            for (p in current) {
                arr.put(JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("baseUrl", p.baseUrl)
                    put("token", encryptToken(p.token.trim()))
                })
            }
            context.dataStore.edit {
                it[KEY_PROFILES] = arr.toString()
                it[KEY_ACTIVE_ID] = normalized.id
            }
            cachedProfiles = current.toList()
            cachedActiveId = normalized.id
        }
    }
}
