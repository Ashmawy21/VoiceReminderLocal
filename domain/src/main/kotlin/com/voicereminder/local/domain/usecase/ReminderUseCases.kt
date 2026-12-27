package com.voicereminder.local.domain.usecase

import com.voicereminder.local.domain.adapter.AlarmSchedulerAdapter
import com.voicereminder.local.domain.model.AlarmScheduleOutcome
import com.voicereminder.local.domain.model.ModelStatus
import com.voicereminder.local.domain.model.ParsedReminderDraft
import com.voicereminder.local.domain.model.RecurrenceRule
import com.voicereminder.local.domain.model.Reminder
import com.voicereminder.local.domain.model.ReminderMode
import com.voicereminder.local.domain.modelmanager.LocalModelManager
import com.voicereminder.local.domain.repository.PreferencesRepository
import com.voicereminder.local.domain.repository.ReminderRepository
import com.voicereminder.local.domain.result.AppResult
import com.voicereminder.local.domain.result.ReminderError
import com.voicereminder.local.domain.result.onSuccess
import com.voicereminder.local.domain.strategy.IntentParserStrategy
import kotlinx.coroutines.flow.Flow
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/**
 * Parses a raw voice transcript or text command into a structured [ParsedReminderDraft].
 */
class ParseVoiceCommandUseCase(
    private val parserStrategy: IntentParserStrategy,
    private val preferencesRepository: PreferencesRepository,
    private val clock: Clock = Clock.systemDefaultZone()
) {
    operator fun invoke(
        rawText: String,
        now: Instant = Instant.now(clock),
        zoneId: ZoneId = clock.zone
    ): AppResult<ParsedReminderDraft> {
        val defaultAdvance = preferencesRepository.getDefaultAdvanceMinutes()
        return parserStrategy.parse(
            rawText = rawText,
            now = now,
            zoneId = zoneId,
            defaultAdvanceMinutes = defaultAdvance
        )
    }
}

data class CreateReminderOutcome(
    val reminderId: Long,
    val alarmOutcome: AlarmScheduleOutcome?
)

/**
 * Validates, persists, and schedules (or pins) a new reminder.
 */
class CreateReminderUseCase(
    private val repository: ReminderRepository,
    private val alarmScheduler: AlarmSchedulerAdapter,
    private val clock: Clock = Clock.systemDefaultZone()
) {
    suspend operator fun invoke(reminder: Reminder): AppResult<CreateReminderOutcome> {
        val cleanedTitle = reminder.title.trim()
        if (cleanedTitle.isEmpty()) {
            return AppResult.Failure(ReminderError.ValidationError("Reminder title cannot be empty."))
        }

        val now = Instant.now(clock)
        val normalized = if (reminder.mode == ReminderMode.UNTIMED_NOTE || reminder.dueAt == null) {
            reminder.copy(
                title = cleanedTitle,
                mode = ReminderMode.UNTIMED_NOTE,
                dueAt = null,
                advanceMinutes = 0,
                recurrence = RecurrenceRule.None,
                createdAt = now,
                updatedAt = now
            )
        } else {
            reminder.copy(
                title = cleanedTitle,
                mode = ReminderMode.SCHEDULED,
                advanceMinutes = reminder.advanceMinutes.coerceAtLeast(0),
                isPinnedNotification = false,
                createdAt = now,
                updatedAt = now
            )
        }

        return when (val saveResult = repository.upsert(normalized)) {
            is AppResult.Failure -> saveResult
            is AppResult.Success -> {
                val saved = normalized.copy(id = saveResult.data)
                if (saved.isScheduled) {
                    val alarmResult = alarmScheduler.scheduleReminder(saved)
                    AppResult.Success(
                        CreateReminderOutcome(
                            reminderId = saved.id,
                            alarmOutcome = alarmResult.getOrNull()
                        )
                    )
                } else {
                    if (saved.isPinnedNotification) {
                        alarmScheduler.showUntimedNotification(saved)
                    }
                    AppResult.Success(CreateReminderOutcome(reminderId = saved.id, alarmOutcome = null))
                }
            }
        }
    }
}

/**
 * Updates an existing reminder, cancelling old alarms/notifications and re-registering new ones cleanly.
 */
class UpdateReminderUseCase(
    private val repository: ReminderRepository,
    private val alarmScheduler: AlarmSchedulerAdapter,
    private val clock: Clock = Clock.systemDefaultZone()
) {
    suspend operator fun invoke(reminder: Reminder): AppResult<Unit> {
        val cleanedTitle = reminder.title.trim()
        if (cleanedTitle.isEmpty()) {
            return AppResult.Failure(ReminderError.ValidationError("Reminder title cannot be empty."))
        }

        alarmScheduler.cancelReminder(reminder.id)
        alarmScheduler.cancelUntimedNotification(reminder.id)

        val now = Instant.now(clock)
        val normalized = if (reminder.mode == ReminderMode.UNTIMED_NOTE || reminder.dueAt == null) {
            reminder.copy(
                title = cleanedTitle,
                mode = ReminderMode.UNTIMED_NOTE,
                dueAt = null,
                advanceMinutes = 0,
                recurrence = RecurrenceRule.None,
                updatedAt = now
            )
        } else {
            reminder.copy(
                title = cleanedTitle,
                mode = ReminderMode.SCHEDULED,
                advanceMinutes = reminder.advanceMinutes.coerceAtLeast(0),
                isPinnedNotification = false,
                updatedAt = now
            )
        }

        return when (val result = repository.upsert(normalized)) {
            is AppResult.Failure -> result
            is AppResult.Success -> {
                if (!normalized.isCompleted) {
                    if (normalized.isScheduled) {
                        alarmScheduler.scheduleReminder(normalized)
                    } else if (normalized.isPinnedNotification) {
                        alarmScheduler.showUntimedNotification(normalized)
                    }
                }
                AppResult.Success(Unit)
            }
        }
    }
}

/**
 * Deletes a reminder and cancels both advance and main pending intents plus any untimed notification.
 */
class DeleteReminderUseCase(
    private val repository: ReminderRepository,
    private val alarmScheduler: AlarmSchedulerAdapter
) {
    suspend operator fun invoke(reminderId: Long): AppResult<Unit> {
        alarmScheduler.cancelReminder(reminderId)
        alarmScheduler.cancelUntimedNotification(reminderId)
        return repository.delete(reminderId)
    }
}

/**
 * Marks a reminder as completed, cancels active alarms/notifications,
 * and spawns the next occurrence automatically if the reminder is recurring.
 */
class CompleteReminderUseCase(
    private val repository: ReminderRepository,
    private val alarmScheduler: AlarmSchedulerAdapter,
    private val clock: Clock = Clock.systemDefaultZone()
) {
    suspend operator fun invoke(reminderId: Long): AppResult<Unit> {
        alarmScheduler.cancelReminder(reminderId)
        alarmScheduler.cancelUntimedNotification(reminderId)

        val existing = repository.getById(reminderId).getOrNull()
        val now = Instant.now(clock)
        val markResult = repository.markCompleted(reminderId, now)
        if (markResult is AppResult.Failure) return markResult

        if (existing != null && existing.isScheduled && existing.recurrence != RecurrenceRule.None && existing.dueAt != null) {
            val nextDue = computeNextOccurrence(existing.dueAt, existing.recurrence, now, clock.zone)
            val nextReminder = existing.copy(
                id = 0L,
                dueAt = nextDue,
                isCompleted = false,
                completedAt = null,
                createdAt = now,
                updatedAt = now
            )
            repository.upsert(nextReminder).onSuccess { newId ->
                alarmScheduler.scheduleReminder(nextReminder.copy(id = newId))
            }
        }
        return AppResult.Success(Unit)
    }

    private fun computeNextOccurrence(
        previousDue: Instant,
        rule: RecurrenceRule,
        now: Instant,
        zoneId: ZoneId
    ): Instant {
        var next = previousDue.atZone(zoneId)
        val nowZdt = now.atZone(zoneId)
        do {
            next = when (rule) {
                RecurrenceRule.Hourly -> next.plusHours(1)
                RecurrenceRule.Daily -> next.plusDays(1)
                is RecurrenceRule.Weekly -> next.plusWeeks(1)
                RecurrenceRule.None -> return previousDue
            }
        } while (!next.isAfter(nowZdt))
        return next.toInstant()
    }
}

/**
 * Snoozes a scheduled reminder by [snoozeMinutes] from now and reschedules its alarm cleanly.
 */
class SnoozeReminderUseCase(
    private val repository: ReminderRepository,
    private val alarmScheduler: AlarmSchedulerAdapter,
    private val clock: Clock = Clock.systemDefaultZone()
) {
    suspend operator fun invoke(reminderId: Long, snoozeMinutes: Int): AppResult<Reminder> {
        if (snoozeMinutes <= 0) {
            return AppResult.Failure(ReminderError.ValidationError("Snooze duration must be positive."))
        }
        val existingResult = repository.getById(reminderId)
        val existing = when (existingResult) {
            is AppResult.Failure -> return existingResult
            is AppResult.Success -> existingResult.data
                ?: return AppResult.Failure(ReminderError.ValidationError("Reminder not found."))
        }

        alarmScheduler.cancelReminder(reminderId)
        val now = Instant.now(clock)
        val newDueAt = now.plusSeconds(snoozeMinutes * 60L)
        val updated = existing.copy(
            mode = ReminderMode.SCHEDULED,
            dueAt = newDueAt,
            isCompleted = false,
            completedAt = null,
            updatedAt = now
        )

        return when (val saveResult = repository.upsert(updated)) {
            is AppResult.Failure -> saveResult
            is AppResult.Success -> {
                alarmScheduler.scheduleReminder(updated)
                AppResult.Success(updated)
            }
        }
    }
}

/**
 * Reschedules all active future scheduled reminders (used after reboot, time change, or timezone change).
 */
class RescheduleAllAlarmsUseCase(
    private val repository: ReminderRepository,
    private val alarmScheduler: AlarmSchedulerAdapter,
    private val clock: Clock = Clock.systemDefaultZone()
) {
    suspend operator fun invoke(): AppResult<Int> {
        val now = Instant.now(clock)
        return when (val activeResult = repository.getActiveScheduledReminders()) {
            is AppResult.Failure -> activeResult
            is AppResult.Success -> {
                var count = 0
                for (reminder in activeResult.data) {
                    val dueAt = reminder.dueAt ?: continue
                    if (dueAt.isAfter(now)) {
                        alarmScheduler.scheduleReminder(reminder)
                        count++
                    }
                }
                AppResult.Success(count)
            }
        }
    }
}

/**
 * Toggles pinned ongoing notification status for an untimed quick-note reminder.
 */
class TogglePinNotificationUseCase(
    private val repository: ReminderRepository,
    private val alarmScheduler: AlarmSchedulerAdapter
) {
    suspend operator fun invoke(reminderId: Long, pin: Boolean): AppResult<Unit> {
        val existing = repository.getById(reminderId).getOrNull()
            ?: return AppResult.Failure(ReminderError.ValidationError("Reminder not found."))

        val result = repository.updatePinnedNotification(reminderId, pin)
        if (result is AppResult.Success) {
            if (pin && !existing.isCompleted) {
                alarmScheduler.showUntimedNotification(existing.copy(isPinnedNotification = true))
            } else {
                alarmScheduler.cancelUntimedNotification(reminderId)
            }
        }
        return result
    }
}

/**
 * Checks, downloads, verifies, or deletes local offline STT models via [LocalModelManager].
 */
class SyncOfflineModelsUseCase(
    private val localModelManager: LocalModelManager
) {
    fun refreshStatus(): ModelStatus = localModelManager.refreshStatus()
    fun downloadAndVerify(): Flow<ModelStatus> = localModelManager.downloadAndVerifyModel()
    fun deleteModel(): AppResult<Unit> = localModelManager.deleteModel()
}
