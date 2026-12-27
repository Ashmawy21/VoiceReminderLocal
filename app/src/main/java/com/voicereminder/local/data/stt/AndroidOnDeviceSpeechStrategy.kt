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

        val deviceLocaleTag = java.util.Locale.getDefault().toLanguageTag()
        // Ordered offline locale fallback chain to avoid ERROR_LANGUAGE_NOT_SUPPORTED (12)
        // when a specific regional pack like ar-EG is not downloaded on the device.
        val localeCandidates: List<String?> = buildList {
            add(localeTag)
            if (localeTag.equals("ar-EG", ignoreCase = true)) {
                add("ar-SA")
                add("ar")
            }
            if (deviceLocaleTag.isNotBlank() && none { it.equals(deviceLocaleTag, ignoreCase = true) }) {
                add(deviceLocaleTag)
            }
            add(null) // Let Android pick any installed offline language pack
        }

        var attemptIndex = 0
        var closed = false

        fun launchAttempt() {
            if (closed) return
            val targetLocale = localeCandidates.getOrNull(attemptIndex)

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                if (targetLocale != null) {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, targetLocale)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, targetLocale)
                }
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }

            mainHandler.post {
                if (closed) return@post
                runCatching {
                    activeRecognizer?.destroy()
                    val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
                    activeRecognizer = recognizer

                    recognizer.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            val label = if (targetLocale != null) "$engineName ($targetLocale)" else engineName
                            trySend(SpeechCaptureState.Listening(partialText = "", engineName = label))
                        }

                        override fun onBeginningOfSpeech() {}

                        override fun onRmsChanged(rmsdB: Float) {
                            val label = if (targetLocale != null) "$engineName ($targetLocale)" else engineName
                            trySend(SpeechCaptureState.Listening(partialText = "", engineName = label, rmsDb = rmsdB))
                        }

                        override fun onBufferReceived(buffer: ByteArray?) {}

                        override fun onEndOfSpeech() {
                            trySend(SpeechCaptureState.Processing(engineName = engineName))
                        }

                        override fun onError(error: Int) {
                            // 12 = ERROR_LANGUAGE_NOT_SUPPORTED, 13 = ERROR_LANGUAGE_UNAVAILABLE
                            val isLanguageMissing = error == 12 || error == 13
                            if (isLanguageMissing && attemptIndex + 1 < localeCandidates.size) {
                                attemptIndex++
                                launchAttempt()
                                return
                            }

                            val mapped = when (error) {
                                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                                    ReminderError.MicrophonePermissionDenied()
                                SpeechRecognizer.ERROR_NO_MATCH,
                                SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                                    ReminderError.EmptyTranscript()
                                12, 13 ->
                                    ReminderError.SpeechEngineUnavailable(
                                        "No offline speech pack found on your phone (code $error). " +
                                            "To enable voice offline: Phone Settings → Google → Voice → Offline speech recognition → download Arabic (Egypt) or English. " +
                                            "Or type your reminder above."
                                    )
                                else ->
                                    ReminderError.SpeechEngineUnavailable(
                                        "Offline speech recognition could not capture audio (code $error). Try again or type manually."
                                    )
                            }
                            closed = true
                            trySend(SpeechCaptureState.Error(mapped))
                            close()
                        }

                        override fun onResults(results: Bundle?) {
                            closed = true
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
                    closed = true
                    trySend(
                        SpeechCaptureState.Error(
                            ReminderError.SpeechEngineUnavailable("Failed to start Android offline recognizer: ${it.message}")
                        )
                    )
                    close()
                }
            }
        }

        launchAttempt()

        awaitClose {
            closed = true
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
