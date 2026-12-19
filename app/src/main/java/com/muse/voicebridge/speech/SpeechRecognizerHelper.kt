package com.muse.voicebridge.speech

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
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
        onFinalResults: (List<String>) -> Unit = {},
        /** セッション所要時間（ready基準、無ければ開始基準）と発話開始有無。診断・バックオフ判定用。 */
        onSessionTiming: (elapsedMs: Long, beganSpeech: Boolean) -> Unit = { _, _ -> }
    ) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onErrorMsg("音声認識機能がお使いの端末で利用できません")
            return
        }

        // 毎回 destroy→再生成すると再バインドと録音解放が競合して
        // 2往復目以降に即終了しやすいため、通常はインスタンスを再利用する。
        // 致命的エラー・起動例外・destroy() 時だけ作り直す（onError 側で破棄）。
        runCatching { speechRecognizer?.cancel() }
        cancelled = false
        val session = ++sessionGeneration
        fun isStale() = cancelled || session != sessionGeneration

        val sr = speechRecognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also {
            speechRecognizer = it
        }
        val startAtMs = System.currentTimeMillis()
        var readyAtMs = 0L
        var beganSpeech = false
        fun elapsedMs(): Long =
            System.currentTimeMillis() - if (readyAtMs > 0L) readyAtMs else startAtMs
        Log.d(TAG, "startListening session=$session")

        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (isStale()) return
                readyAtMs = System.currentTimeMillis()
                Log.d(TAG, "onReadyForSpeech session=$session +${readyAtMs - startAtMs}ms")
                _isListening.value = true
            }

            override fun onBeginningOfSpeech() {
                if (isStale()) return
                beganSpeech = true
                Log.d(TAG, "onBeginningOfSpeech session=$session elapsed=${elapsedMs()}ms")
            }
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                if (isStale()) return
                Log.d(TAG, "onEndOfSpeech session=$session elapsed=${elapsedMs()}ms began=$beganSpeech")
                _isListening.value = false
            }

            override fun onError(error: Int) {
                if (isStale()) return
                _isListening.value = false
                Log.d(
                    TAG,
                    "onError session=$session code=$error elapsed=${elapsedMs()}ms began=$beganSpeech"
                )
                onSessionTiming(elapsedMs(), beganSpeech)
                // 状態不整合系はインスタンスを破棄して次回作り直す
                if (error == SpeechRecognizer.ERROR_AUDIO ||
                    error == SpeechRecognizer.ERROR_CLIENT ||
                    error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                    error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                ) {
                    runCatching { speechRecognizer?.destroy() }
                    if (speechRecognizer === sr) speechRecognizer = null
                }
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
                Log.d(
                    TAG,
                    "onResults session=$session chars=${candidates.firstOrNull()?.length ?: 0} " +
                        "empty=${candidates.isEmpty()} elapsed=${elapsedMs()}ms began=$beganSpeech"
                )
                onSessionTiming(elapsedMs(), beganSpeech)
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
            // 開始音直後の無音で即終了しにくくする（機種により無視される場合あり）
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 2000L)
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L
            )
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
        }

        runCatching {
            sr.startListening(intent)
        }.onFailure {
            // 起動例外時はインスタンスが壊れている可能性があるため破棄する
            runCatching { sr.destroy() }
            if (speechRecognizer === sr) speechRecognizer = null
            if (!isStale()) {
                _isListening.value = false
                Log.d(TAG, "startListening failed session=$session: ${it.message}")
                onSessionTiming(elapsedMs(), beganSpeech)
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

private const val TAG = "MuseSpeech"
