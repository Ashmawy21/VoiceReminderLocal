package com.voicereminder.local.data.stt

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.voicereminder.local.domain.model.SpeechCaptureState
import com.voicereminder.local.domain.result.ReminderError
import com.voicereminder.local.domain.strategy.SpeechRecognitionStrategy
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Fallback On-Device Speech Recognition Strategy using Android's [SpeechRecognizer]
 * configured with [RecognizerIntent.EXTRA_PREFER_OFFLINE] = true.
 *
 * Used automatically when the local Whisper/ONNX model has not been downloaded yet.
 */
class AndroidOnDeviceSpeechStrategy(
    private val context: Context
) : SpeechRecognitionStrategy {

    override val engineName: String = "Android On-Device Offline STT"

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeRecognizer: SpeechRecognizer? = null

    override fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

    override fun startListening(localeTag: String): Flow<SpeechCaptureState> = callbackFlow {
        val hasMicPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasMicPermission) {
            trySend(SpeechCaptureState.Error(ReminderError.MicrophonePermissionDenied()))
            close()
            return@callbackFlow
        }

        if (!isAvailable()) {
            trySend(SpeechCaptureState.Error(ReminderError.SpeechEngineUnavailable()))
            close()
            return@callbackFlow
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }

        mainHandler.post {
            runCatching {
                activeRecognizer?.destroy()
                val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
                activeRecognizer = recognizer

                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        trySend(SpeechCaptureState.Listening(partialText = "", engineName = engineName))
                    }

                    override fun onBeginningOfSpeech() {}

                    override fun onRmsChanged(rmsdB: Float) {
                        trySend(SpeechCaptureState.Listening(partialText = "", engineName = engineName, rmsDb = rmsdB))
                    }

                    override fun onBufferReceived(buffer: ByteArray?) {}

                    override fun onEndOfSpeech() {
                        trySend(SpeechCaptureState.Processing(engineName = engineName))
                    }

                    override fun onError(error: Int) {
                        val mapped = when (error) {
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                                ReminderError.MicrophonePermissionDenied()
                            SpeechRecognizer.ERROR_NO_MATCH,
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                                ReminderError.EmptyTranscript()
                            else ->
                                ReminderError.SpeechEngineUnavailable(
                                    "Offline speech recognition could not capture audio (code $error). Try again or type manually."
                                )
                        }
                        trySend(SpeechCaptureState.Error(mapped))
                        close()
                    }

                    override fun onResults(results: Bundle?) {
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val best = matches?.firstOrNull()?.trim().orEmpty()
                        if (best.isEmpty()) {
                            trySend(SpeechCaptureState.Error(ReminderError.EmptyTranscript()))
                        } else {
                            trySend(SpeechCaptureState.Result(transcript = best, engineName = engineName))
                        }
                        close()
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (partial.isNotEmpty()) {
                            trySend(SpeechCaptureState.Listening(partialText = partial, engineName = engineName))
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })

                recognizer.startListening(intent)
            }.onFailure {
                trySend(
                    SpeechCaptureState.Error(
                        ReminderError.SpeechEngineUnavailable("Failed to start Android offline recognizer: ${it.message}")
                    )
                )
                close()
            }
        }

        awaitClose {
            mainHandler.post {
                runCatching {
                    activeRecognizer?.cancel()
                    activeRecognizer?.destroy()
                    activeRecognizer = null
                }
            }
        }
    }

    override fun stopListening() {
        mainHandler.post {
            runCatching { activeRecognizer?.stopListening() }
        }
    }

    override fun cancel() {
        mainHandler.post {
            runCatching {
                activeRecognizer?.cancel()
                activeRecognizer?.destroy()
                activeRecognizer = null
            }
        }
    }
}
