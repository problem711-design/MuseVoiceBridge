package com.muse.voicebridge.bus

import com.muse.voicebridge.model.BridgeEvent
import com.muse.voicebridge.model.LogMessage
import com.muse.voicebridge.model.ServiceUiState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

object BridgeEventBus {
    private val _uiState = MutableStateFlow(ServiceUiState())
    val uiState = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 64)
    val events = _events.asSharedFlow()

    private val nextLogId = AtomicLong(0L)
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.JAPAN)

    fun updateState(transform: (ServiceUiState) -> ServiceUiState) {
        _uiState.update(transform)
    }

    fun emitEvent(event: BridgeEvent) {
        _events.tryEmit(event)
    }

    private data class RecentLog(val role: String, val text: String, val atMs: Long)
    private val recentLogs = ArrayDeque<RecentLog>()

    @Synchronized
    fun addLog(role: String, text: String) {
        if (text.isBlank()) return
        // 同じ発言がローカル追加とブリッジのsubtitle等で二重に届くため、
        // 直近数件の同一role・同一本文は短時間内なら重複として捨てる。
        val nowMs = System.currentTimeMillis()
        if (recentLogs.any { it.role == role && it.text == text && nowMs - it.atMs < 5_000L }) return
        recentLogs.addLast(RecentLog(role, text, nowMs))
        while (recentLogs.size > 8) recentLogs.removeFirst()
        val timeStr = LocalTime.now().format(timeFmt)
        _uiState.update { state ->
            val item = LogMessage(
                id = nextLogId.incrementAndGet(),
                role = role,
                text = text,
                timestampText = timeStr
            )
            val newLogs = (state.logs + item).takeLast(30)
            state.copy(logs = newLogs)
        }
    }
}
