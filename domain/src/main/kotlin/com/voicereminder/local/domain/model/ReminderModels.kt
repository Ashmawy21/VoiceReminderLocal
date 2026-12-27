package com.voicereminder.local.domain.model

import java.time.DayOfWeek
import java.time.Instant

enum class ReminderMode {
    SCHEDULED,
    UNTIMED_NOTE
}

sealed interface RecurrenceRule {
    data object None : RecurrenceRule
    data object Hourly : RecurrenceRule
    data object Daily : RecurrenceRule
    data class Weekly(val dayOfWeek: DayOfWeek? = null) : RecurrenceRule

    fun toStorageString(): String = when (this) {
        None -> "NONE"
        Hourly -> "HOURLY"
        Daily -> "DAILY"
        is Weekly -> if (dayOfWeek != null) "WEEKLY:${dayOfWeek.name}" else "WEEKLY"
    }

    companion object {
        fun fromStorageString(raw: String?): RecurrenceRule {
            if (raw.isNullOrBlank() || raw == "NONE") return None
            return when {
                raw == "HOURLY" -> Hourly
                raw == "DAILY" -> Daily
                raw == "WEEKLY" -> Weekly(null)
                raw.startsWith("WEEKLY:") -> {
                    val dayName = raw.removePrefix("WEEKLY:")
                    val day = runCatching { DayOfWeek.valueOf(dayName) }.getOrNull()
                    Weekly(day)
                }
                else -> None
            }
        }
    }
}

data class Reminder(
    val id: Long = 0L,
    val title: String,
    val rawTranscript: String = "",
    val mode: ReminderMode,
    val dueAt: Instant? = null,
    val advanceMinutes: Int = 0,
    val recurrence: RecurrenceRule = RecurrenceRule.None,
    val isCompleted: Boolean = false,
    val isPinnedNotification: Boolean = false,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now(),
    val completedAt: Instant? = null
) {
    val isScheduled: Boolean
        get() = mode == ReminderMode.SCHEDULED && dueAt != null

    val advanceAlertAt: Instant?
        get() = if (isScheduled && advanceMinutes > 0 && dueAt != null) {
            dueAt.minusSeconds(advanceMinutes * 60L)
        } else {
            null
        }
}

data class ParsedReminderDraft(
    val title: String,
    val rawTranscript: String,
    val mode: ReminderMode,
    val dueAt: Instant?,
    val advanceMinutes: Int,
    val recurrence: RecurrenceRule,
    val isPastTimeRollover: Boolean = false,
    val advanceSkippedBecausePast: Boolean = false,
    val detectedTimeLabel: String? = null
)
