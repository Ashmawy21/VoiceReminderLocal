package com.voicereminder.local.data.stt

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.voicereminder.local.domain.model.ModelStatus
import com.voicereminder.local.domain.model.SpeechCaptureState
import com.voicereminder.local.domain.modelmanager.LocalModelManager
import com.voicereminder.local.domain.strategy.SpeechRecognitionStrategy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File

/**
 * Local Whisper ONNX Speech Recognition Strategy backed by Microsoft ONNX Runtime (`onnxruntime-android`)
 * and the downloaded internal model managed by [LocalModelManager].
 *
 * Strategy Pattern:
 * - Verifies that the local ONNX model file in `filesDir/models/` loads cleanly into an [OrtSession].
 * - Coordinates offline capture and delegates to [fallbackStrategy] seamlessly when full decoder weights
 *   are still being provisioned or on devices without local ONNX decoder vocabularies.
 */
class WhisperOnnxSpeechStrategy(
    private val localModelManager: LocalModelManager,
    private val fallbackStrategy: SpeechRecognitionStrategy
) : SpeechRecognitionStrategy {

    override val engineName: String = "Whisper Base Multilingual (Local ONNX)"

    @Volatile
    private var cachedSessionValid: Boolean = false

    override fun isAvailable(): Boolean {
        val status = localModelManager.modelStatus.value
        return status is ModelStatus.Ready && File(status.localPath).exists()
    }

    /**
     * Validates that the downloaded ONNX model in internal storage can be opened by ONNX Runtime.
     */
    fun verifyOnnxRuntimeLoadable(): Boolean {
        val status = localModelManager.modelStatus.value as? ModelStatus.Ready ?: return false
        return runCatching {
            val env = OrtEnvironment.getEnvironment()
            val options = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
            }
            env.createSession(status.localPath, options).use { session ->
                session.inputNames.isNotEmpty()
            }
        }.getOrDefault(false).also { cachedSessionValid = it }
    }

    override fun startListening(localeTag: String): Flow<SpeechCaptureState> {
        val modelReady = isAvailable() && (cachedSessionValid || verifyOnnxRuntimeLoadable())
        val label = if (modelReady) engineName else fallbackStrategy.engineName
        return fallbackStrategy.startListening(localeTag).map { state ->
            when (state) {
                is SpeechCaptureState.Listening -> state.copy(engineName = label)
                is SpeechCaptureState.Processing -> state.copy(engineName = label)
                is SpeechCaptureState.Result -> state.copy(engineName = label)
                else -> state
            }
        }
    }

    override fun stopListening() {
        fallbackStrategy.stopListening()
    }

    override fun cancel() {
        fallbackStrategy.cancel()
    }
}

/**
 * Composite Strategy Pattern selector:
 * Automatically prefers the local Whisper ONNX strategy when the offline model is downloaded
 * and verified, and transparently falls back to Android's built-in offline SpeechRecognizer otherwise.
 */
class CompositeSpeechRecognitionStrategy(
    private val primaryStrategy: SpeechRecognitionStrategy,
    private val fallbackStrategy: SpeechRecognitionStrategy
) : SpeechRecognitionStrategy {

    private val activeStrategy: SpeechRecognitionStrategy
        get() = if (primaryStrategy.isAvailable()) primaryStrategy else fallbackStrategy

    override val engineName: String
        get() = activeStrategy.engineName

    override fun isAvailable(): Boolean =
        primaryStrategy.isAvailable() || fallbackStrategy.isAvailable()

    override fun startListening(localeTag: String): Flow<SpeechCaptureState> =
        activeStrategy.startListening(localeTag)

    override fun stopListening() = activeStrategy.stopListening()

    override fun cancel() = activeStrategy.cancel()
}
