package com.voicereminder.local.domain.parser

import com.voicereminder.local.domain.model.ParsedReminderDraft
import com.voicereminder.local.domain.model.RecurrenceRule
import com.voicereminder.local.domain.model.ReminderMode
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Pure Kotlin helper that validates and converts structured JSON returned by Gemini
 * into a strongly typed [ParsedReminderDraft].
 */
object GeminiDraftNormalizer {

    data class RawAiDraft(
        val transcript: String?,
        val title: String?,
        val mode: String?,
        val dueAtIso: String?,
        val advanceMinutes: Int?,
        val recurrence: String?
    )

    fun toParsedDraft(
        raw: RawAiDraft,
        fallbackRawText: String,
        now: Instant,
        zoneId: ZoneId,
        defaultAdvanceMinutes: Int
    ): ParsedReminderDraft {
        val transcript = raw.transcript?.trim()?.takeIf { it.isNotBlank() } ?: fallbackRawText.trim()
        val title = raw.title?.trim()?.takeIf { it.isNotBlank() } ?: transcript
        val parsedDueAt = parseIsoInstant(raw.dueAtIso, zoneId)
        val recurrence = RecurrenceRule.fromStorageString(raw.recurrence?.trim()?.uppercase())

        val isScheduled = parsedDueAt != null && !raw.mode.equals("UNTIMED_NOTE", ignoreCase = true)
        if (!isScheduled) {
            return ParsedReminderDraft(
                title = title,
                rawTranscript = transcript,
                mode = ReminderMode.UNTIMED_NOTE,
                dueAt = null,
                advanceMinutes = 0,
                recurrence = RecurrenceRule.None,
                isPastTimeRollover = false,
                advanceSkippedBecausePast = false,
                detectedTimeLabel = null
            )
        }

        val nowZdt = now.atZone(zoneId)
        var targetZdt = parsedDueAt!!.atZone(zoneId)
        var isRollover = false

        // Safety rollover if the AI returned a time earlier today
        if (!targetZdt.isAfter(nowZdt)) {
            targetZdt = when (recurrence) {
                RecurrenceRule.Hourly -> nowZdt.plusHours(1).withSecond(0).withNano(0)
                is RecurrenceRule.Weekly -> targetZdt.plusWeeks(1)
                else -> targetZdt.plusDays(1)
            }
            isRollover = true
        }

        val dueInstant = targetZdt.toInstant()
        val advance = (raw.advanceMinutes ?: defaultAdvanceMinutes).coerceIn(0, 240)
        val advanceSkipped = advance > 0 && !dueInstant.minusSeconds(advance * 60L).isAfter(now)

        return ParsedReminderDraft(
            title = title,
            rawTranscript = transcript,
            mode = ReminderMode.SCHEDULED,
            dueAt = dueInstant,
            advanceMinutes = advance,
            recurrence = recurrence,
            isPastTimeRollover = isRollover,
            advanceSkippedBecausePast = advanceSkipped,
            detectedTimeLabel = formatTimeLabel(targetZdt, isRollover)
        )
    }

    /**
     * Strips optional markdown code fences (```json ... ```) from LLM output before parsing.
     */
    fun stripCodeFences(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        return trimmed
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
    }

    private fun parseIsoInstant(iso: String?, zoneId: ZoneId): Instant? {
        if (iso.isNullOrBlank() || iso.equals("null", ignoreCase = true)) return null
        val cleaned = iso.trim()
        runCatching { return Instant.parse(cleaned) }
        runCatching { return OffsetDateTime.parse(cleaned).toInstant() }
        runCatching { return ZonedDateTime.parse(cleaned).toInstant() }
        runCatching { return LocalDateTime.parse(cleaned).atZone(zoneId).toInstant() }
        return null
    }

    private fun formatTimeLabel(zdt: ZonedDateTime, isRollover: Boolean): String {
        val h12 = when {
            zdt.hour == 0 -> 12
            zdt.hour > 12 -> zdt.hour - 12
            else -> zdt.hour
        }
        val amPm = if (zdt.hour < 12) "AM" else "PM"
        val base = String.format("%d:%02d %s", h12, zdt.minute, amPm)
        return if (isRollover) "$base (Tomorrow)" else base
    }
}
