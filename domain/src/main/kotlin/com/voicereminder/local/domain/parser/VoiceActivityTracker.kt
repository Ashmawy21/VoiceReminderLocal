package com.voicereminder.local.domain.parser

/**
 * Pure Kotlin Voice Activity / Auto-Stop tracker operating on fixed-size audio chunks (~100 ms each).
 *
 * Behavior:
 * - Waits up to [noSpeechTimeoutChunks] (~8s) for speech to begin; if silent, stops with [RecordingDecision.STOP_NO_SPEECH].
 * - Once at least [minSpeechChunksBeforeAutoStop] (~1s) of recording has elapsed since speech started,
 *   trailing silence of [silenceStopChunks] (~2s) triggers [RecordingDecision.STOP_FOR_TRANSCRIPTION].
 * - Hard-caps recording at [maxRecordingChunks] (~28s) to keep Whisper decoding fast on mobile CPUs.
 */
class VoiceActivityTracker(
    private val speechRmsThreshold: Float = 0.02f,
    private val silenceStopChunks: Int = 20,
    private val minSpeechChunksBeforeAutoStop: Int = 10,
    private val noSpeechTimeoutChunks: Int = 80,
    private val maxRecordingChunks: Int = 280
) {
    enum class RecordingDecision {
        CONTINUE,
        STOP_FOR_TRANSCRIPTION,
        STOP_NO_SPEECH
    }

    private var totalChunks = 0
    private var speechDetected = false
    private var chunksSinceSpeechStart = 0
    private var trailingSilenceChunks = 0

    fun onAudioChunk(rms: Float): RecordingDecision {
        totalChunks++
        val isSpeech = rms >= speechRmsThreshold

        if (isSpeech) {
            if (!speechDetected) {
                speechDetected = true
                chunksSinceSpeechStart = 0
            }
            trailingSilenceChunks = 0
        } else if (speechDetected) {
            trailingSilenceChunks++
        }

        if (speechDetected) {
            chunksSinceSpeechStart++
        }

        if (totalChunks >= maxRecordingChunks) {
            return if (speechDetected) {
                RecordingDecision.STOP_FOR_TRANSCRIPTION
            } else {
                RecordingDecision.STOP_NO_SPEECH
            }
        }

        if (!speechDetected && totalChunks >= noSpeechTimeoutChunks) {
            return RecordingDecision.STOP_NO_SPEECH
        }

        if (speechDetected &&
            chunksSinceSpeechStart >= minSpeechChunksBeforeAutoStop &&
            trailingSilenceChunks >= silenceStopChunks
        ) {
            return RecordingDecision.STOP_FOR_TRANSCRIPTION
        }

        return RecordingDecision.CONTINUE
    }
}
