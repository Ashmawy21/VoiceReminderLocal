package com.voicereminder.local.data.stt

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.voicereminder.local.data.remote.GeminiApiClient
import com.voicereminder.local.domain.model.SpeechCaptureState
import com.voicereminder.local.domain.parser.VoiceActivityTracker
import com.voicereminder.local.domain.parser.WavEncoder
import com.voicereminder.local.domain.repository.PreferencesRepository
import com.voicereminder.local.domain.result.ReminderError
import com.voicereminder.local.domain.strategy.SpeechRecognitionStrategy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Hybrid Speech Strategy:
 * 1. Records directly from the device microphone (`AudioRecord`, 16 kHz mono PCM) — independent of OEM speech services.
 * 2. When Gemini Hybrid Mode is enabled with an API key, encodes the audio to WAV and sends one single
 *    request to Gemini Flash to get BOTH an accurate Egyptian Arabic/English transcript AND a cleanly
 *    parsed reminder draft (`preParsedDraft`).
 * 3. If offline, key missing, or Gemini fails, automatically falls back to the local on-device Whisper
 *    engine using the **exact same recorded audio** without asking the user to speak again!
 */
class GeminiHybridSpeechStrategy(
    private val context: Context,
    private val preferencesRepository: PreferencesRepository,
    private val geminiApiClient: GeminiApiClient,
    private val offlineWhisperStrategy: WhisperOnnxSpeechStrategy
) : SpeechRecognitionStrategy {

    override val engineName: String
        get() = when {
            preferencesRepository.isGeminiReady() -> "Gemini Hybrid (Offline Fallback)"
            offlineWhisperStrategy.isAvailable() -> offlineWhisperStrategy.engineName
            else -> "Gemini Hybrid (Set API Key in Settings)"
        }

    private val stopRequested = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)

    override fun isAvailable(): Boolean =
        preferencesRepository.isGeminiReady() || offlineWhisperStrategy.isAvailable()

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

        val geminiReady = preferencesRepository.isGeminiReady()
        val whisperReady = offlineWhisperStrategy.isAvailable()
        if (!geminiReady && !whisperReady) {
            emit(
                SpeechCaptureState.Error(
                    ReminderError.SpeechEngineUnavailable(
                        "Add your free Gemini API key in Settings (recommended for Egyptian Arabic) or download the offline Whisper model."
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
            emit(SpeechCaptureState.Error(ReminderError.SpeechEngineUnavailable("Unable to open device microphone.")))
            return@flow
        }

        val shortBuffer = ArrayList<Short>(SAMPLE_RATE * 10)
        val pcmChunk = ShortArray(CHUNK_SAMPLES)
        val tracker = VoiceActivityTracker()
        var lastDecision = VoiceActivityTracker.RecordingDecision.CONTINUE
        val activeLabel = if (geminiReady) "Gemini Hybrid" else offlineWhisperStrategy.engineName

        try {
            audioRecord.startRecording()
            if (audioRecord.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                emit(SpeechCaptureState.Error(ReminderError.SpeechEngineUnavailable("Microphone is busy or blocked.")))
                return@flow
            }

            var chunksRecorded = 0
            emit(
                SpeechCaptureState.Listening(
                    partialText = "",
                    engineName = activeLabel,
                    rmsDb = -60f,
                    elapsedSeconds = 0
                )
            )

            while (currentCoroutineContext().isActive && !stopRequested.get() && !cancelRequested.get()) {
                val readCount = audioRecord.read(pcmChunk, 0, pcmChunk.size)
                if (readCount <= 0) continue

                var sumSquares = 0.0
                for (i in 0 until readCount) {
                    val s = pcmChunk[i]
                    shortBuffer.add(s)
                    val norm = s / 32768.0
                    sumSquares += norm * norm
                }

                val rms = sqrt(sumSquares / readCount).toFloat()
                val rmsDb = (20.0 * log10(rms.toDouble().coerceAtLeast(1e-4))).toFloat().coerceIn(-60f, 0f)
                chunksRecorded++
                val elapsedSeconds = (chunksRecorded * CHUNK_SAMPLES) / SAMPLE_RATE

                emit(
                    SpeechCaptureState.Listening(
                        partialText = "",
                        engineName = activeLabel,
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
                emit(SpeechCaptureState.Error(ReminderError.SpeechEngineUnavailable("Audio capture failed: ${e.message}")))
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

        if (cancelRequested.get() || !currentCoroutineContext().isActive) return@flow

        val userStoppedEarly = stopRequested.get()
        if (shortBuffer.size < MIN_AUDIO_SAMPLES ||
            (!userStoppedEarly && lastDecision == VoiceActivityTracker.RecordingDecision.STOP_NO_SPEECH)
        ) {
            emit(SpeechCaptureState.Error(ReminderError.EmptyTranscript()))
            return@flow
        }

        // Convert once to ShortArray
        val pcmSamples = ShortArray(shortBuffer.size) { shortBuffer[it] }

        // 1. Primary: Gemini Hybrid (best accuracy for Egyptian Arabic + smart JSON extraction in 1 shot)
        var geminiFailureMsg: String? = null
        if (geminiReady) {
            emit(SpeechCaptureState.Processing(engineName = "Gemini AI (Arabic / English)"))
            val wavBytes = WavEncoder.encodePcm16Mono(pcmSamples, SAMPLE_RATE)
            val outcome = geminiApiClient.transcribeAndParseAudio(
                wavBytes = wavBytes,
                now = Instant.now(),
                zoneId = ZoneId.systemDefault(),
                defaultAdvanceMinutes = preferencesRepository.getDefaultAdvanceMinutes(),
                apiKey = preferencesRepository.getGeminiApiKey(),
                modelId = preferencesRepository.getGeminiModelId()
            )
            when (outcome) {
                is GeminiApiClient.ApiOutcome.Success -> {
                    val draft = outcome.data
                    emit(
                        SpeechCaptureState.Result(
                            transcript = draft.rawTranscript,
                            engineName = "Gemini (${preferencesRepository.getGeminiModelId()})",
                            preParsedDraft = draft
                        )
                    )
                    return@flow
                }
                is GeminiApiClient.ApiOutcome.Failure -> {
                    geminiFailureMsg = outcome.message
                }
            }
        }

        // 2. Automatic offline fallback on the EXACT same recorded audio using local Whisper
        if (whisperReady) {
            emit(SpeechCaptureState.Processing(engineName = "${offlineWhisperStrategy.engineName} (Offline fallback)"))
            val floatSamples = FloatArray(pcmSamples.size) { pcmSamples[it] / 32768f }
            val result = offlineWhisperStrategy.transcribeSamples(floatSamples, localeTag)
            if (result.isSuccess) {
                emit(
                    SpeechCaptureState.Result(
                        transcript = result.getOrNull().orEmpty(),
                        engineName = "${offlineWhisperStrategy.engineName} (Fallback)"
                    )
                )
            } else {
                emit(SpeechCaptureState.Error(result.errorOrNull() ?: ReminderError.EmptyTranscript()))
            }
        } else {
            emit(
                SpeechCaptureState.Error(
                    ReminderError.SpeechEngineUnavailable(
                        geminiFailureMsg ?: "No speech engine available. Check internet or download the offline Whisper model."
                    )
                )
            )
        }
    }.flowOn(Dispatchers.IO)

    override fun stopListening() {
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
        private const val CHUNK_SAMPLES = 1_600 // 100 ms
        private const val MIN_AUDIO_SAMPLES = 6_400 // 0.4 s
    }
}
