package com.voicereminder.local.domain.parser

import com.voicereminder.local.domain.model.ParsedReminderDraft
import com.voicereminder.local.domain.result.AppResult
import com.voicereminder.local.domain.strategy.IntentParserStrategy
import java.time.Instant
import java.time.ZoneId

/**
 * Phase 2 Extension Hook: On-Device Quantized Small Language Model (SLM) Intent Parser.
 *
 * In Phase 2 / v2.0.0, this class can be wired to an on-device runtime such as
 * MediaPipe LLM Inference API (Gemma 2B/3n int4) or Llama.cpp Android JNI bindings
 * to handle complex multi-clause utterances, while falling back to [fallbackParser]
 * whenever the SLM is not yet downloaded or produces invalid JSON.
 *
 * Because all UseCases and ViewModels depend only on [IntentParserStrategy], swapping
 * this strategy in `AppContainer` requires zero changes to domain UseCases or UI screens.
 */
class Phase2SlmParserStub(
    private val fallbackParser: IntentParserStrategy
) : IntentParserStrategy {

    override val parserName: String = "Phase2OnDeviceSlmStub -> ${fallbackParser.parserName}"

    override fun parse(
        rawText: String,
        now: Instant,
        zoneId: ZoneId,
        defaultAdvanceMinutes: Int
    ): AppResult<ParsedReminderDraft> {
        // Phase 2 TODO:
        // 1. Check if quantized GGUF / MediaPipe .task model exists in internal storage.
        // 2. Run structured JSON prompt locally (0 network calls).
        // 3. Validate JSON output into ParsedReminderDraft; on any error, delegate to fallbackParser.
        return fallbackParser.parse(rawText, now, zoneId, defaultAdvanceMinutes)
    }
}
