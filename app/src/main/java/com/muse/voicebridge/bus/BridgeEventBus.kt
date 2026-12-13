package com.muse.voicebridge.bus

import com.muse.voicebridge.model.BridgeEvent
import com.muse.voicebridge.model.LogMessage
import com.muse.voicebridge.model.ServiceUiState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object BridgeEventBus {
    private val _uiState = MutableStateFlow(ServiceUiState())
    val uiState = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 64)
    val events = _events.asSharedFlow()

    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.JAPAN)

    fun updateState(transform: (ServiceUiState) -> ServiceUiState) {
        _uiState.update(transform)
    }

    fun emitEvent(event: BridgeEvent) {
        _events.tryEmit(event)
    }

    fun addLog(role: String, text: String) {
        if (text.isBlank()) return
        val timeStr = timeFmt.format(Date())
        _uiState.update { state ->
            val item = LogMessage(
                id = System.currentTimeMillis() + (0..999).random(),
                role = role,
                text = text,
                timestampText = timeStr
            )
            val newLogs = (state.logs + item).takeLast(30)
            state.copy(logs = newLogs)
        }
    }
}
