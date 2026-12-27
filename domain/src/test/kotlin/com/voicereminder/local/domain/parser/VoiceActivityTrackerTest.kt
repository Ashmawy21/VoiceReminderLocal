package com.voicereminder.local.domain.parser

import com.voicereminder.local.domain.parser.VoiceActivityTracker.RecordingDecision
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceActivityTrackerTest {

    @Test
    fun `stops with STOP_NO_SPEECH after 8 seconds (80 chunks) of silence`() {
        val tracker = VoiceActivityTracker(
            speechRmsThreshold = 0.02f,
            silenceStopChunks = 20,
            minSpeechChunksBeforeAutoStop = 10,
            noSpeechTimeoutChunks = 80,
            maxRecordingChunks = 280
        )

        var last = RecordingDecision.CONTINUE
        repeat(79) {
            last = tracker.onAudioChunk(0.005f)
            assertEquals(RecordingDecision.CONTINUE, last)
        }
        last = tracker.onAudioChunk(0.005f)
        assertEquals(RecordingDecision.STOP_NO_SPEECH, last)
    }

    @Test
    fun `auto-stops with STOP_FOR_TRANSCRIPTION after speech followed by 2 seconds silence`() {
        val tracker = VoiceActivityTracker(
            speechRmsThreshold = 0.02f,
            silenceStopChunks = 20,
            minSpeechChunksBeforeAutoStop = 10,
            noSpeechTimeoutChunks = 80,
            maxRecordingChunks = 280
        )

        // 15 chunks (1.5s) of speech
        repeat(15) {
            assertEquals(RecordingDecision.CONTINUE, tracker.onAudioChunk(0.08f))
        }
        // 19 chunks of trailing silence -> still continue
        repeat(19) {
            assertEquals(RecordingDecision.CONTINUE, tracker.onAudioChunk(0.005f))
        }
        // 20th chunk of trailing silence -> stop for transcription
        assertEquals(RecordingDecision.STOP_FOR_TRANSCRIPTION, tracker.onAudioChunk(0.005f))
    }

    @Test
    fun `resets silence counter when user continues speaking`() {
        val tracker = VoiceActivityTracker()
        repeat(12) { assertEquals(RecordingDecision.CONTINUE, tracker.onAudioChunk(0.09f)) }
        repeat(15) { assertEquals(RecordingDecision.CONTINUE, tracker.onAudioChunk(0.004f)) }
        // Brief pause ends, user speaks again
        assertEquals(RecordingDecision.CONTINUE, tracker.onAudioChunk(0.07f))
        repeat(19) { assertEquals(RecordingDecision.CONTINUE, tracker.onAudioChunk(0.004f)) }
        assertEquals(RecordingDecision.STOP_FOR_TRANSCRIPTION, tracker.onAudioChunk(0.004f))
    }

    @Test
    fun `hard-caps recording at 28 seconds (280 chunks) when speech continues`() {
        val tracker = VoiceActivityTracker()
        repeat(279) {
            assertEquals(RecordingDecision.CONTINUE, tracker.onAudioChunk(0.1f))
        }
        assertEquals(RecordingDecision.STOP_FOR_TRANSCRIPTION, tracker.onAudioChunk(0.1f))
    }
}
