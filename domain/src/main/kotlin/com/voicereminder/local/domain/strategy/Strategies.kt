package com.voicereminder.local.domain.strategy

import com.voicereminder.local.domain.model.ParsedReminderDraft
import com.voicereminder.local.domain.model.SpeechCaptureState
import com.voicereminder.local.domain.result.AppResult
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.ZoneId

/**
 * Strategy Pattern for swappable 100% offline Speech-to-Text engines
 * (e.g., Whisper/ONNX local model, Sherpa-ONNX, Android On-Device SpeechRecognizer fallback).
 */
interface SpeechRecognitionStrategy {
    val engineName: String
    fun isAvailable(): Boolean
    fun startListening(localeTag: String = "ar-EG"): Flow<SpeechCaptureState>
    fun stopListening()
    fun cancel()
}

/**
 * Strategy Pattern for swappable local NLP / Intent Parsing engines.
 *
 * Phase 1 uses [com.voicereminder.local.domain.parser.RuleBasedSmartParserStrategy].
 * Phase 2 can inject an on-device quantized SLM (MediaPipe LLM / Gemma / Llama.cpp)
 * implementing this interface without touching UseCases or Presentation layers.
 */
interface IntentParserStrategy {
    val parserName: String
    fun parse(
        rawText: String,
        now: Instant,
        zoneId: ZoneId,
        defaultAdvanceMinutes: Int
    ): AppResult<ParsedReminderDraft>
}
