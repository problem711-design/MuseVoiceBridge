package com.muse.voicebridge

import com.muse.voicebridge.api.BridgeApiClient
import com.muse.voicebridge.bus.BridgeEventBus
import com.muse.voicebridge.model.ServiceUiState
import com.muse.voicebridge.model.VoicePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
