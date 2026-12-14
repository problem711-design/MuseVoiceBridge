package com.muse.voicebridge.speech

import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

enum class HandsFreeState {
    OFF,
    LISTENING,
    WAITING_REPLY,
    ECHO_GUARD,
}

class HandsFreeController(
    private val helper: SpeechRecognizerHelper,
    private val scope: CoroutineScope,
    private var onUtterance: (String) -> Unit = {},
    private var isBusy: () -> Boolean = { false },
    private var onError: (String) -> Unit = {},
) {
    private val _state = MutableStateFlow(HandsFreeState.OFF)
    val state: StateFlow<HandsFreeState> = _state.asStateFlow()

    private val _volumeLevel = MutableStateFlow(0f)
    val volumeLevel: StateFlow<Float> = _volumeLevel.asStateFlow()

    private var loopJob: Job? = null
    private var watchdogJob: Job? = null

    @Volatile
    private var isSessionActive = false

    @Volatile
    private var currentAttemptId = 0L

    @Volatile
    private var sessionStartMs = 0L

    @Volatile
    private var lastSpeechMs = 0L

    private sealed interface ListenOutcome {
        data class Final(val text: String) : ListenOutcome
        data class Error(val message: String) : ListenOutcome
    }

    fun start(
        onUtterance: ((String) -> Unit)? = null,
        isBusy: (() -> Boolean)? = null,
        onError: ((String) -> Unit)? = null,
    ) {
        onUtterance?.let { this.onUtterance = it }
        isBusy?.let { this.isBusy = it }
        onError?.let { this.onError = it }

        if (isSessionActive) return

        val now = System.currentTimeMillis()
        sessionStartMs = now
        lastSpeechMs = now
        isSessionActive = true
        _volumeLevel.value = 0f

        watchdogJob = scope.launch {
            while (isSessionActive) {
                delay(1000L)
                if (!isSessionActive) break
                val current = System.currentTimeMillis()
                val noSpeechElapsed = current - lastSpeechMs
                val totalElapsed = current - sessionStartMs
                if (noSpeechElapsed >= NO_SPEECH_TIMEOUT_MS || totalElapsed >= MAX_SESSION_TIMEOUT_MS) {
                    stop()
                    break
                }
            }
        }

        loopJob = scope.launch {
            runLoop()
        }
    }

    fun stop() {
        isSessionActive = false
        currentAttemptId++
        loopJob?.cancel()
        loopJob = null
        watchdogJob?.cancel()
        watchdogJob = null
        _state.value = HandsFreeState.OFF
        _volumeLevel.value = 0f
        stopHelperSafely()
    }

    private suspend fun runLoop() {
        var consecutiveErrors = 0

        while (isSessionActive) {
            if (hasTimedOut()) {
                stop()
                break
            }

            if (isBusy()) {
                waitWhileBusyAndEchoGuard()
                continue
            }

            _state.value = HandsFreeState.LISTENING
            _volumeLevel.value = 0f

            when (val outcome = awaitSpeechResult()) {
                is ListenOutcome.Final -> {
                    consecutiveErrors = 0
                    val trimmed = outcome.text.trim()
                    if (trimmed.length <= MIN_VALID_LENGTH) {
                        continue
                    }

                    lastSpeechMs = System.currentTimeMillis()

                    if (!isSessionActive || _state.value == HandsFreeState.OFF) {
                        break
                    }

                    _state.value = HandsFreeState.WAITING_REPLY
                    onUtterance(trimmed)

                    waitWhileBusyAndEchoGuard()
                }

                is ListenOutcome.Error -> {
                    consecutiveErrors++
                    if (consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
                        val callback = onError
                        stop()
                        callback(outcome.message)
                        break
                    }
                    delay(ERROR_RETRY_DELAY_MS)
                }
            }
        }
    }

    private suspend fun waitWhileBusyAndEchoGuard() {
        _state.value = HandsFreeState.WAITING_REPLY
        do {
            delay(BUSY_POLL_INTERVAL_MS)
        } while (isSessionActive && isBusy())

        if (!isSessionActive) return

        _state.value = HandsFreeState.ECHO_GUARD
        delay(ECHO_GUARD_DELAY_MS)
    }

    private suspend fun awaitSpeechResult(): ListenOutcome {
        val attemptId = ++currentAttemptId
        return withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { cont ->
                val completed = AtomicBoolean(false)

                cont.invokeOnCancellation {
                    if (currentAttemptId == attemptId) {
                        currentAttemptId++
                    }
                    _volumeLevel.value = 0f
                    stopHelperSafely()
                }

                if (!isSessionActive || isBusy()) {
                    if (completed.compareAndSet(false, true)) {
                        cont.resume(ListenOutcome.Final(""))
                    }
                    return@suspendCancellableCoroutine
                }

                helper.startListening(
                    onPartialResult = { partial ->
                        if (isSessionActive && currentAttemptId == attemptId) {
                            _volumeLevel.value = if (partial.isBlank()) {
                                0f
                            } else {
                                (0.35f + (partial.length % 6) * 0.1f).coerceIn(0f, 1f)
                            }
                        }
                    },
                    onFinalResult = { finalText ->
                        if (isSessionActive && currentAttemptId == attemptId && completed.compareAndSet(false, true)) {
                            _volumeLevel.value = 0f
                            cont.resume(ListenOutcome.Final(finalText))
                        }
                    },
                    onErrorMsg = { errorMsg ->
                        if (isSessionActive && currentAttemptId == attemptId && completed.compareAndSet(false, true)) {
                            _volumeLevel.value = 0f
                            cont.resume(ListenOutcome.Error(errorMsg))
                        }
                    },
                )
            }
        }
    }

    private fun hasTimedOut(): Boolean {
        val now = System.currentTimeMillis()
        return (now - lastSpeechMs >= NO_SPEECH_TIMEOUT_MS) ||
            (now - sessionStartMs >= MAX_SESSION_TIMEOUT_MS)
    }

    private fun stopHelperSafely() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            helper.stopListening()
        } else {
            scope.launch(Dispatchers.Main.immediate) {
                helper.stopListening()
            }
        }
    }

    private companion object {
        const val MIN_VALID_LENGTH = 2
        const val BUSY_POLL_INTERVAL_MS = 300L
        const val ECHO_GUARD_DELAY_MS = 800L
        const val ERROR_RETRY_DELAY_MS = 1000L
        const val MAX_CONSECUTIVE_ERRORS = 5
        const val NO_SPEECH_TIMEOUT_MS = 3L * 60L * 1000L
        const val MAX_SESSION_TIMEOUT_MS = 30L * 60L * 1000L
    }
}
