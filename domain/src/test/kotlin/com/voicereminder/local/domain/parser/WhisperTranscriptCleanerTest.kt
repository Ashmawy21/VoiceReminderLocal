package com.voicereminder.local.domain.parser

import org.junit.Assert.assertEquals
import org.junit.Test

class WhisperTranscriptCleanerTest {

    @Test
    fun `strips BLANK_AUDIO and silence bracket tags`() {
        assertEquals("", WhisperTranscriptCleaner.clean("[BLANK_AUDIO]"))
        assertEquals("", WhisperTranscriptCleaner.clean("[SILENCE]"))
        assertEquals("فكرني أكلم أحمد", WhisperTranscriptCleaner.clean("[BLANK_AUDIO] فكرني أكلم أحمد [Music]"))
    }

    @Test
    fun `strips whisper special tokens and parenthetical non-speech tags`() {
        val raw = "<|startoftranscript|><|ar|> (music) فكرني أعمل call مع محمد بكرة الساعة 4 (applause) <|endoftext|>"
        assertEquals("فكرني أعمل call مع محمد بكرة الساعة 4", WhisperTranscriptCleaner.clean(raw))
    }

    @Test
    fun `strips Arabic parenthetical noise tags and collapses spaces`() {
        val raw = "  (موسيقى)   كلم   أحمد   الساعة 5   (صمت) .  "
        assertEquals("كلم أحمد الساعة 5", WhisperTranscriptCleaner.clean(raw))
    }

    @Test
    fun `returns empty string when only punctuation remains`() {
        assertEquals("", WhisperTranscriptCleaner.clean("... ؟! —"))
        assertEquals("", WhisperTranscriptCleaner.clean("   "))
    }

    @Test
    fun `preserves Egyptian Arabic and English code-switching cleanly`() {
        val raw = "فكرني أعمل call مع Mohamed tomorrow الساعة 4 قبلها بربع ساعة."
        assertEquals(
            "فكرني أعمل call مع Mohamed tomorrow الساعة 4 قبلها بربع ساعة",
            WhisperTranscriptCleaner.clean(raw)
        )
    }
}
