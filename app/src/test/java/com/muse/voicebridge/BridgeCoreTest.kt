package com.muse.voicebridge

import com.muse.voicebridge.api.BridgeApiClient
import com.muse.voicebridge.bus.BridgeEventBus
import com.muse.voicebridge.model.ChatResident
import com.muse.voicebridge.model.ChatResidentFilter
import com.muse.voicebridge.model.ChatResidentMode
import com.muse.voicebridge.model.ServiceUiState
import com.muse.voicebridge.model.VoicePreset
import com.muse.voicebridge.model.filterAndSortChatResidents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeCoreTest {

    @Test
    fun isValidBaseUrl_acceptsHttpAndHttpsWithHost() {
        assertTrue(BridgeApiClient.isValidBaseUrl("https://example.ts.net"))
        assertTrue(BridgeApiClient.isValidBaseUrl("http://192.168.1.10:8767/"))
        assertFalse(BridgeApiClient.isValidBaseUrl("https://"))
        assertFalse(BridgeApiClient.isValidBaseUrl("192.168.1.10:8767"))
        assertFalse(BridgeApiClient.isValidBaseUrl(""))
    }

    @Test
    fun addLog_generatesUniqueIdsAndKeepsLast30() {
        repeat(40) { idx ->
            BridgeEventBus.addLog("user", "msg-$idx")
        }
        val logs = BridgeEventBus.uiState.value.logs
        assertEquals(30, logs.size)
        assertEquals(30, logs.map { it.id }.distinct().size)
        assertEquals("msg-39", logs.last().text)
    }

    @Test
    fun voicePreset_displayLabel_appendsRoleWhenPresent() {
        assertEquals("女性ボイス（後輩）", VoicePreset("muse", "女性ボイス", role = "後輩").displayLabel)
        assertEquals("女性ボイス", VoicePreset("muse", "女性ボイス").displayLabel)
        assertEquals("女性ボイス", VoicePreset("muse", "女性ボイス", role = "  ").displayLabel)
        // label に既にロールが含まれる場合は二重に付けない
        assertEquals("女性ボイス（後輩）", VoicePreset("muse", "女性ボイス（後輩）", role = "後輩").displayLabel)
    }

    @Test
    fun serviceUiState_hasDiagnosticsDefaults() {
        val state = ServiceUiState()
        assertEquals("-", state.lastHeartbeatTimeText)
        assertEquals(0, state.queuedCount)
        assertFalse(state.phoneOnline)
        assertFalse(state.pcOnline)
    }

    @Test
    fun jiritsu_defaultsToOff() {
        val state = ServiceUiState()
        assertFalse(state.jiritsu.enabled)
        assertEquals(10, state.jiritsu.intervalMin)
        assertEquals(6, state.jiritsu.hourlyCap)
    }

    @Test
    fun speechGate_defaultsOpen() {
        assertFalse(BridgeEventBus.speechGate.value)
    }

    @Test
    fun parseChatResidents_parsesValidAndIgnoresMalformedEntries() {
        val json = JSONObject().apply {
            put("schema_version", 1)
            put("unassigned_count", 1)
            put("chats", JSONArray().apply {
                put(JSONObject().apply {
                    put("chat_id", "c-1")
                    put("name", "メイン")
                    put("mode", "fixed")
                    put("preset", "muse")
                    put("avatar", JSONObject.NULL)
                    put("role", "後輩")
                    put("assignment_source", "app")
                    put("name_source", "muse")
                    put("preset_valid", true)
                    put("blocked_count", 0)
                })
                put(JSONObject().apply {
                    put("chat_id", "c-2")
                    put("name", JSONObject.NULL)
                    put("mode", "unassigned")
                    put("blocked_count", 3)
                    put("last_blocked_at", "2026-12-22T23:41:00+09:00")
                })
                // chat_id が空の不正要素は落とされる
                put(JSONObject().apply {
                    put("chat_id", "")
                    put("mode", "fixed")
                })
            })
        }
        val snap = BridgeApiClient.parseChatResidents(json)
        assertEquals(1, snap.unassignedCount)
        assertEquals(2, snap.chats.size)
        assertEquals(ChatResidentMode.FIXED, snap.chats[0].mode)
        assertEquals("muse", snap.chats[0].preset)
        assertNull(snap.chats[0].avatar)
        assertEquals("app", snap.chats[0].assignmentSource)
        assertEquals(ChatResidentMode.UNASSIGNED, snap.chats[1].mode)
        assertNull(snap.chats[1].name)
        assertEquals(3, snap.chats[1].blockedCount)
    }

    @Test
    fun parseChatResidents_fallsBackUnassignedCountWhenMissing() {
        val json = JSONObject().apply {
            put("chats", JSONArray().apply {
                put(JSONObject().put("chat_id", "u1").put("mode", "unassigned"))
                put(JSONObject().put("chat_id", "u2").put("mode", "unknown_mode"))
                put(JSONObject().put("chat_id", "s1").put("mode", "selected"))
            })
        }
        val snap = BridgeApiClient.parseChatResidents(json)
        assertEquals(2, snap.unassignedCount)
        assertEquals(ChatResidentMode.UNASSIGNED, snap.chats[1].mode)
        assertEquals(ChatResidentMode.SELECTED, snap.chats[2].mode)
    }

    @Test
    fun filterAndSortChatResidents_ordersUnassignedSelectedFixedAndFiltersCorrectly() {
        val items = listOf(
            ChatResident(chatId = "fix-ok", name = "A固定正常", mode = ChatResidentMode.FIXED, preset = "muse", presetValid = true),
            ChatResident(chatId = "fix-bad", name = "Z固定警告", mode = ChatResidentMode.FIXED, preset = "missing", presetValid = false, assignmentSource = "app"),
            ChatResident(chatId = "sel-1", name = "音声窓口", mode = ChatResidentMode.SELECTED),
            ChatResident(chatId = "un-old", name = "古い未設定", mode = ChatResidentMode.UNASSIGNED, lastBlockedAt = "2026-12-22T10:00:00+09:00"),
            ChatResident(chatId = "un-new", name = "新しい未設定", mode = ChatResidentMode.UNASSIGNED, lastBlockedAt = "2026-12-22T23:00:00+09:00")
        )
        val sortedAll = filterAndSortChatResidents(items, "", ChatResidentFilter.ALL)
        assertEquals(
            listOf("un-new", "un-old", "sel-1", "fix-bad", "fix-ok"),
            sortedAll.map { it.chatId }
        )
        val appOwned = filterAndSortChatResidents(items, "", ChatResidentFilter.APP_OWNED)
        assertEquals(listOf("fix-bad"), appOwned.map { it.chatId })
        val byLabel = filterAndSortChatResidents(
            items,
            "女性ボイス",
            ChatResidentFilter.ALL,
            presetLabels = mapOf("muse" to "女性ボイス (Muse)")
        )
        assertEquals(listOf("fix-ok"), byLabel.map { it.chatId })
    }
}
