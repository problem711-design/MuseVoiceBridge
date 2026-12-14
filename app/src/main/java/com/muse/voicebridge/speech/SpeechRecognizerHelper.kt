package com.muse.voicebridge.speech

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class SpeechRecognizerHelper(private val context: Context) {

    private var speechRecognizer: SpeechRecognizer? = null
    @Volatile private var cancelled = false

    /**
     * 認識セッションの世代。cancelled フラグだけだと、停止→再開後に
     * 旧セッションの遅延結果が届いたとき cancelled=false に戻っていて
     * 旧コールバックへ流れてしまうため、世代でも弾く。
     */
    @Volatile private var sessionGeneration = 0L
    private val _isListening = MutableStateFlow(false)
    val isListening = _isListening.asStateFlow()

    fun startListening(
        onPartialResult: (String) -> Unit,
        onFinalResult: (String) -> Unit,
        onErrorMsg: (String) -> Unit,
        onNoSpeech: () -> Unit = {},
        onFinalResults: (List<String>) -> Unit = {}
    ) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onErrorMsg("音声認識機能がお使いの端末で利用できません")
            return
        }

        stopAndDestroy()
        cancelled = false
        val session = ++sessionGeneration
        fun isStale() = cancelled || session != sessionGeneration

        val sr = SpeechRecognizer.createSpeechRecognizer(context)
        speechRecognizer = sr

        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (!isStale()) _isListening.value = true
            }

            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                if (!isStale()) _isListening.value = false
            }

            override fun onError(error: Int) {
                if (isStale()) return
                _isListening.value = false
                // 発話ゲート等でキャンセル済みのセッションのエラーは通知しない
                if (error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                ) {
                    onNoSpeech()
                    return
                }
                val message = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH -> "音声が聞き取れませんでした"
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "音声入力がタイムアウトしました"
                    SpeechRecognizer.ERROR_AUDIO -> "録音エラー"
                    SpeechRecognizer.ERROR_NETWORK -> "ネットワークエラー"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "マイク権限がありません"
                    else -> "音声認識エラー ($error)"
                }
                onErrorMsg(message)
            }

            override fun onResults(results: Bundle?) {
                // キャンセル済み／旧セッションの結果で自動送信されないよう破棄する
                if (isStale()) return
                _isListening.value = false
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val candidates = matches?.take(3) ?: emptyList()
                val text = candidates.firstOrNull()
                onFinalResults(candidates)
                // 空結果でも必ずコールバックする（待ち側のハング防止）
                onFinalResult(text ?: "")
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (isStale()) return
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val text = matches?.firstOrNull()
                if (!text.isNullOrBlank()) {
                    onPartialResult(text)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ja-JP")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }

        runCatching {
            sr.startListening(intent)
        }.onFailure {
            if (!isStale()) {
                _isListening.value = false
                onErrorMsg("音声認識の起動に失敗しました: ${it.message}")
            }
        }
    }

    fun stopListening() {
        // 停止後に届いた認識結果で自動送信されないよう、結果を破棄する
        cancelled = true
        sessionGeneration++
        _isListening.value = false
        runCatching { speechRecognizer?.cancel() }
    }

    fun currentSessionGeneration(): Long = sessionGeneration

    fun stopListeningIfGeneration(generation: Long) {
        if (sessionGeneration == generation) {
            stopListening()
        }
    }

    fun destroy() {
        stopAndDestroy()
    }

    private fun stopAndDestroy() {
        cancelled = true
        sessionGeneration++
        _isListening.value = false
        runCatching {
            speechRecognizer?.destroy()
        }
        speechRecognizer = null
    }
}
