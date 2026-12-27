package com.voicereminder.local.data.stt

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.voicereminder.local.data.modelmanager.LocalModelManagerImpl
import com.voicereminder.local.domain.model.SpeechCaptureState
import com.voicereminder.local.domain.modelmanager.LocalModelManager
import com.voicereminder.local.domain.parser.VoiceActivityTracker
import com.voicereminder.local.domain.parser.WhisperTranscriptCleaner
import com.voicereminder.local.domain.result.ReminderError
import com.voicereminder.local.domain.strategy.SpeechRecognitionStrategy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * 100% standalone on-device Whisper speech recognition strategy powered by
 * Sherpa-ONNX v2.0.3 (`OfflineRecognizer`) + Android `AudioRecord`.
 *
 * Works completely independently of Xiaomi/HyperOS/Google phone speech services.
 */
class WhisperOnnxSpeechStrategy(
    private val context: Context,
    private val localModelManager: LocalModelManager
) : SpeechRecognitionStrategy {

    override val engineName: String = "Whisper Large-v3 Turbo (Offline)"

    private val recognizerLock = Any()
    @Volatile
    private var cachedRecognizer: OfflineRecognizer? = null
    @Volatile
    private var cachedModelDir: String? = null

    private val stopRequested = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)

    override fun isAvailable(): Boolean = localModelManager.getModelDirectoryPath() != null

    fun releaseRecognizer() {
        synchronized(recognizerLock) {
            runCatching { cachedRecognizer?.release() }
            cachedRecognizer = null
            cachedModelDir = null
        }
    }

    private fun getOrCreateRecognizer(modelDir: String): OfflineRecognizer {
        synchronized(recognizerLock) {
            val existing = cachedRecognizer
            if (existing != null && cachedModelDir == modelDir) {
                return existing
            }
            // Model directory changed or re-downloaded; release stale native instance first
            runCatching { existing?.release() }
            cachedRecognizer = null
            cachedModelDir = null

            val config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    whisper = OfflineWhisperModelConfig(
                        encoder = File(modelDir, LocalModelManagerImpl.ENCODER_FILE).absolutePath,
                        decoder = File(modelDir, LocalModelManagerImpl.DECODER_FILE).absolutePath,
                        // Must stay empty so per-stream 'language' or 'language_candidates' works properly
                        language = "",
                        task = "transcribe",
                        tailPaddings = 1000
                    ),
                    tokens = File(modelDir, LocalModelManagerImpl.TOKENS_FILE).absolutePath,
                    modelType = "whisper",
                    numThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
                    provider = "cpu",
                    debug = false
                ),
                decodingMethod = "greedy_search"
            )

            return OfflineRecognizer(assetManager = null, config = config).also {
                cachedRecognizer = it
                cachedModelDir = modelDir
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun startListening(localeTag: String): Flow<SpeechCaptureState> = flow {
        val hasMicPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasMicPermission) {
            emit(SpeechCaptureState.Error(ReminderError.MicrophonePermissionDenied()))
            return@flow
        }

        val modelDir = localModelManager.getModelDirectoryPath()
        if (modelDir == null) {
            emit(
                SpeechCaptureState.Error(
                    ReminderError.SpeechEngineUnavailable(
                        "Built-in Whisper model is not downloaded yet. Tap 'Download Built-in Voice Model' to set it up once over Wi-Fi."
                    )
                )
            )
            return@flow
        }

        stopRequested.set(false)
        cancelRequested.set(false)

        val minBufferBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(CHUNK_SAMPLES * 2 * 4)

        val audioRecord = createAudioRecord(minBufferBytes)
        if (audioRecord == null || audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { audioRecord?.release() }
            emit(
                SpeechCaptureState.Error(
                    ReminderError.SpeechEngineUnavailable("Unable to open device microphone for local recording.")
                )
            )
            return@flow
        }

        val samplesBuffer = ArrayList<Float>(SAMPLE_RATE * 10)
        val pcmChunk = ShortArray(CHUNK_SAMPLES)
        val tracker = VoiceActivityTracker()
        var lastDecision = VoiceActivityTracker.RecordingDecision.CONTINUE

        try {
            audioRecord.startRecording()
            if (audioRecord.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                emit(
                    SpeechCaptureState.Error(
                        ReminderError.SpeechEngineUnavailable("Microphone is busy or blocked by another app.")
                    )
                )
                return@flow
            }

            var chunksRecorded = 0
            emit(
                SpeechCaptureState.Listening(
                    partialText = "",
                    engineName = engineName,
                    rmsDb = -60f,
                    elapsedSeconds = 0
                )
            )

            while (currentCoroutineContext().isActive && !stopRequested.get() && !cancelRequested.get()) {
                val readCount = audioRecord.read(pcmChunk, 0, pcmChunk.size)
                if (readCount <= 0) continue

                var sumSquares = 0.0
                for (i in 0 until readCount) {
                    val sample = pcmChunk[i] / 32768f
                    samplesBuffer.add(sample)
                    sumSquares += sample * sample
                }

                val rms = sqrt(sumSquares / readCount).toFloat()
                val rmsDb = (20.0 * log10(rms.toDouble().coerceAtLeast(1e-4))).toFloat().coerceIn(-60f, 0f)
                chunksRecorded++
                val elapsedSeconds = (chunksRecorded * CHUNK_SAMPLES) / SAMPLE_RATE

                emit(
                    SpeechCaptureState.Listening(
                        partialText = "",
                        engineName = engineName,
                        rmsDb = rmsDb,
                        elapsedSeconds = elapsedSeconds
                    )
                )

                lastDecision = tracker.onAudioChunk(rms)
                if (lastDecision != VoiceActivityTracker.RecordingDecision.CONTINUE) {
                    break
                }
            }
        } catch (e: Exception) {
            if (!cancelRequested.get()) {
                emit(
                    SpeechCaptureState.Error(
                        ReminderError.SpeechEngineUnavailable("Audio capture failed: ${e.message}")
                    )
                )
            }
            return@flow
        } finally {
            runCatching {
                if (audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    audioRecord.stop()
                }
            }
            runCatching { audioRecord.release() }
        }

        if (cancelRequested.get() || !currentCoroutineContext().isActive) {
            return@flow
        }

        val userStoppedEarly = stopRequested.get()
        if (samplesBuffer.size < MIN_AUDIO_SAMPLES ||
            (!userStoppedEarly && lastDecision == VoiceActivityTracker.RecordingDecision.STOP_NO_SPEECH)
        ) {
            emit(SpeechCaptureState.Error(ReminderError.EmptyTranscript()))
            return@flow
        }

        emit(SpeechCaptureState.Processing(engineName = engineName))

        val transcriptResult = transcribeSamples(samplesBuffer.toFloatArray(), localeTag)
        when (transcriptResult) {
            is com.voicereminder.local.domain.result.AppResult.Success ->
                emit(SpeechCaptureState.Result(transcript = transcriptResult.data, engineName = engineName))
            is com.voicereminder.local.domain.result.AppResult.Failure ->
                emit(SpeechCaptureState.Error(transcriptResult.error))
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Transcribes pre-recorded 16 kHz mono float samples in [-1, 1] locally with Whisper.
     * Reused by [GeminiHybridSpeechStrategy] for seamless offline fallback on the same audio.
     */
    suspend fun transcribeSamples(
        samples: FloatArray,
        localeTag: String
    ): com.voicereminder.local.domain.result.AppResult<String> {
        val modelDir = localModelManager.getModelDirectoryPath()
            ?: return com.voicereminder.local.domain.result.AppResult.Failure(
                ReminderError.SpeechEngineUnavailable("Offline Whisper model is not downloaded.")
            )
        return try {
            val cleaned = withContext(Dispatchers.Default) {
                val rec = getOrCreateRecognizer(modelDir)
                val stream = rec.createStream()
                try {
                    // CRITICAL: never set both 'language' and 'language_candidates' on the same stream.
                    when {
                        localeTag.equals("auto", ignoreCase = true) ->
                            stream.setOption("language_candidates", "ar,en")
                        localeTag.startsWith("ar", ignoreCase = true) ->
                            stream.setOption("language", "ar")
                        localeTag.startsWith("en", ignoreCase = true) ->
                            stream.setOption("language", "en")
                        else ->
                            stream.setOption("language_candidates", "ar,en")
                    }
                    stream.acceptWaveform(samples, SAMPLE_RATE)
                    rec.decode(stream)
                    val raw = rec.getResult(stream).text
                    WhisperTranscriptCleaner.clean(raw)
                } finally {
                    stream.release()
                }
            }
            if (cleaned.isEmpty()) {
                com.voicereminder.local.domain.result.AppResult.Failure(ReminderError.EmptyTranscript())
            } else {
                com.voicereminder.local.domain.result.AppResult.Success(cleaned)
            }
        } catch (e: Exception) {
            com.voicereminder.local.domain.result.AppResult.Failure(
                ReminderError.SpeechEngineUnavailable(
                    "Local Whisper transcription failed: ${e.message ?: "unknown error"}. Try again or type manually."
                )
            )
        }
    }

    override fun stopListening() {
        // Signal recording loop to exit and proceed to Whisper decoding
        stopRequested.set(true)
    }

    override fun cancel() {
        cancelRequested.set(true)
        stopRequested.set(true)
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(bufferSizeBytes: Int): AudioRecord? {
        val sources = listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
        for (source in sources) {
            val record = runCatching {
                AudioRecord(
                    source,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSizeBytes
                )
            }.getOrNull()
            if (record != null && record.state == AudioRecord.STATE_INITIALIZED) {
                return record
            }
            runCatching { record?.release() }
        }
        return null
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val CHUNK_SAMPLES = 1_600 // 100 ms chunks at 16 kHz
        private const val MIN_AUDIO_SAMPLES = 6_400 // 0.4 s minimum audio
    }
}

/**
 * Composite Strategy Pattern selector:
 * Prioritizes the standalone built-in Whisper engine so recognition works independently of
 * Xiaomi/Google phone speech services.
 */
class CompositeSpeechRecognitionStrategy(
    private val primaryStrategy: SpeechRecognitionStrategy,
    private val fallbackStrategy: SpeechRecognitionStrategy,
    private val allowSystemFallback: Boolean = false
) : SpeechRecognitionStrategy {

    private val activeStrategy: SpeechRecognitionStrategy
        get() = when {
            primaryStrategy.isAvailable() -> primaryStrategy
            allowSystemFallback -> fallbackStrategy
            else -> primaryStrategy
        }

    override val engineName: String
        get() = activeStrategy.engineName

    override fun isAvailable(): Boolean =
        primaryStrategy.isAvailable() || (allowSystemFallback && fallbackStrategy.isAvailable())

    override fun startListening(localeTag: String): Flow<SpeechCaptureState> =
        activeStrategy.startListening(localeTag)

    override fun stopListening() = activeStrategy.stopListening()

    override fun cancel() = activeStrategy.cancel()
}
