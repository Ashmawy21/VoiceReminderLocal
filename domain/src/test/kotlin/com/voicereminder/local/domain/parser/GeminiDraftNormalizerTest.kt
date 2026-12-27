package com.voicereminder.local.domain.parser

import com.voicereminder.local.domain.model.RecurrenceRule
import com.voicereminder.local.domain.model.ReminderMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class GeminiDraftNormalizerTest {

    private val cairoZone = ZoneId.of("Africa/Cairo")
    private val now = ZonedDateTime.of(
        LocalDate.of(2026, 12, 28),
        LocalTime.of(10, 0),
        cairoZone
    ).toInstant()

    @Test
    fun `wav encoder creates valid 44-byte RIFF WAVE header`() {
        val samples = shortArrayOf(0, 1000, -1000, 32767)
        val wav = WavEncoder.encodePcm16Mono(samples, sampleRate = 16_000)
        assertEquals(44 + samples.size * 2, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
    }

    @Test
    fun `strips markdown code fences from LLM JSON output`() {
        val raw = """
            ```json
            {"title":"أكلم أحمد"}
            ```
        """.trimIndent()
        assertEquals("""{"title":"أكلم أحمد"}""", GeminiDraftNormalizer.stripCodeFences(raw))
    }

    @Test
    fun `untimed Gemini draft never forces a fake clock time`() {
        val draft = GeminiDraftNormalizer.toParsedDraft(
            raw = GeminiDraftNormalizer.RawAiDraft(
                transcript = "فكرني أكلم أحمد",
                title = "أكلم أحمد",
                mode = "UNTIMED_NOTE",
                dueAtIso = null,
                advanceMinutes = null,
                recurrence = "NONE"
            ),
            fallbackRawText = "فكرني أكلم أحمد",
            now = now,
            zoneId = cairoZone,
            defaultAdvanceMinutes = 15
        )
        assertEquals(ReminderMode.UNTIMED_NOTE, draft.mode)
        assertNull(draft.dueAt)
        assertEquals(0, draft.advanceMinutes)
        assertEquals(RecurrenceRule.None, draft.recurrence)
    }

    @Test
    fun `scheduled Gemini draft parses ISO offset, custom advance, and weekday recurrence`() {
        val draft = GeminiDraftNormalizer.toParsedDraft(
            raw = GeminiDraftNormalizer.RawAiDraft(
                transcript = "فكرني أعمل call مع محمد يوم الجمعة الساعة 4 قبلها بنص ساعة",
                title = "أعمل call مع محمد",
                mode = "SCHEDULED",
                dueAtIso = "2027-01-01T16:00:00+02:00",
                advanceMinutes = 30,
                recurrence = "WEEKLY:FRIDAY"
            ),
            fallbackRawText = "",
            now = now,
            zoneId = cairoZone,
            defaultAdvanceMinutes = 15
        )
        assertEquals(ReminderMode.SCHEDULED, draft.mode)
        assertEquals(30, draft.advanceMinutes)
        assertEquals(RecurrenceRule.Weekly(DayOfWeek.FRIDAY), draft.recurrence)
        assertEquals(Instant.parse("2027-01-01T14:00:00Z"), draft.dueAt)
    }

    @Test
    fun `past scheduled time rolls over to tomorrow cleanly`() {
        val draft = GeminiDraftNormalizer.toParsedDraft(
            raw = GeminiDraftNormalizer.RawAiDraft(
                transcript = "كلم الدكتور الساعة 8",
                title = "كلم الدكتور",
                mode = "SCHEDULED",
                dueAtIso = "2026-12-28T08:00:00+02:00",
                advanceMinutes = 15,
                recurrence = "NONE"
            ),
            fallbackRawText = "",
            now = now,
            zoneId = cairoZone,
            defaultAdvanceMinutes = 15
        )
        assertTrue(draft.isPastTimeRollover)
        assertEquals(LocalDate.of(2026, 12, 29), draft.dueAt!!.atZone(cairoZone).toLocalDate())
    }
}
