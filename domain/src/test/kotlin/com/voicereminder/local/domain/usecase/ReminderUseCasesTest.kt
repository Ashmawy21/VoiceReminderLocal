package com.voicereminder.local.domain.usecase

import com.voicereminder.local.domain.adapter.AlarmSchedulerAdapter
import com.voicereminder.local.domain.model.AlarmScheduleOutcome
import com.voicereminder.local.domain.model.RecurrenceRule
import com.voicereminder.local.domain.model.Reminder
import com.voicereminder.local.domain.model.ReminderMode
import com.voicereminder.local.domain.repository.ReminderRepository
import com.voicereminder.local.domain.result.AppResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class ReminderUseCasesTest {

    private val fixedNow = Instant.parse("2026-12-28T10:00:00Z")
    private val fixedClock = Clock.fixed(fixedNow, ZoneOffset.UTC)

    private class FakeReminderRepository : ReminderRepository {
        private var nextId = 1L
        private val items = MutableStateFlow<Map<Long, Reminder>>(emptyMap())

        override fun observeAll(): Flow<List<Reminder>> = items.map { it.values.toList() }
        override fun observeById(id: Long): Flow<Reminder?> = items.map { it[id] }
        override suspend fun getById(id: Long): AppResult<Reminder?> = AppResult.Success(items.value[id])
        override suspend fun getActiveScheduledReminders(): AppResult<List<Reminder>> =
            AppResult.Success(items.value.values.filter { !it.isCompleted && it.isScheduled })

        override suspend fun upsert(reminder: Reminder): AppResult<Long> {
            val id = if (reminder.id == 0L) nextId++ else reminder.id
            val stored = reminder.copy(id = id)
            items.value = items.value + (id to stored)
            return AppResult.Success(id)
        }

        override suspend fun delete(id: Long): AppResult<Unit> {
            items.value = items.value - id
            return AppResult.Success(Unit)
        }

        override suspend fun markCompleted(id: Long, completedAt: Instant): AppResult<Unit> {
            val cur = items.value[id] ?: return AppResult.Success(Unit)
            items.value = items.value + (id to cur.copy(isCompleted = true, completedAt = completedAt))
            return AppResult.Success(Unit)
        }

        override suspend fun updatePinnedNotification(id: Long, isPinned: Boolean): AppResult<Unit> {
            val cur = items.value[id] ?: return AppResult.Success(Unit)
            items.value = items.value + (id to cur.copy(isPinnedNotification = isPinned))
            return AppResult.Success(Unit)
        }

        fun snapshot(): List<Reminder> = items.value.values.toList()
    }

    private class FakeAlarmScheduler : AlarmSchedulerAdapter {
        val scheduledIds = mutableListOf<Long>()
        val cancelledIds = mutableListOf<Long>()
        val pinnedIds = mutableSetOf<Long>()

        override fun canScheduleExactAlarms(): Boolean = true
        override fun scheduleReminder(reminder: Reminder): AppResult<AlarmScheduleOutcome> {
            scheduledIds.add(reminder.id)
            return AppResult.Success(AlarmScheduleOutcome(true, reminder.advanceMinutes > 0, true, false))
        }

        override fun cancelReminder(reminderId: Long) {
            cancelledIds.add(reminderId)
        }

        override fun showUntimedNotification(reminder: Reminder) {
            pinnedIds.add(reminder.id)
        }

        override fun cancelUntimedNotification(reminderId: Long) {
            pinnedIds.remove(reminderId)
        }
    }

    @Test
    fun `creating untimed pinned reminder shows untimed notification and schedules no alarm`() = runTest {
        val repo = FakeReminderRepository()
        val scheduler = FakeAlarmScheduler()
        val createUseCase = CreateReminderUseCase(repo, scheduler, fixedClock)

        val result = createUseCase(
            Reminder(
                title = "Buy milk",
                mode = ReminderMode.UNTIMED_NOTE,
                dueAt = null,
                isPinnedNotification = true
            )
        )

        assertTrue(result is AppResult.Success)
        val id = (result as AppResult.Success).data.reminderId
        assertTrue(scheduler.scheduledIds.isEmpty())
        assertTrue(id in scheduler.pinnedIds)
    }

    @Test
    fun `completing recurring daily reminder spawns next occurrence and cancels old alarm`() = runTest {
        val repo = FakeReminderRepository()
        val scheduler = FakeAlarmScheduler()
        val createUseCase = CreateReminderUseCase(repo, scheduler, fixedClock)
        val completeUseCase = CompleteReminderUseCase(repo, scheduler, fixedClock)

        val due = fixedNow.plusSeconds(3600)
        val createdId = (createUseCase(
            Reminder(
                title = "Take vitamins",
                mode = ReminderMode.SCHEDULED,
                dueAt = due,
                advanceMinutes = 15,
                recurrence = RecurrenceRule.Daily
            )
        ) as AppResult.Success).data.reminderId

        completeUseCase(createdId)

        assertTrue(createdId in scheduler.cancelledIds)
        val all = repo.snapshot()
        assertEquals(2, all.size)
        val activeNext = all.first { !it.isCompleted }
        assertEquals(due.plusSeconds(86_400), activeNext.dueAt)
    }

    @Test
    fun `rescheduleAllAlarms only reschedules future active reminders`() = runTest {
        val repo = FakeReminderRepository()
        val scheduler = FakeAlarmScheduler()
        repo.upsert(
            Reminder(
                title = "Past",
                mode = ReminderMode.SCHEDULED,
                dueAt = fixedNow.minusSeconds(600)
            )
        )
        repo.upsert(
            Reminder(
                title = "Future",
                mode = ReminderMode.SCHEDULED,
                dueAt = fixedNow.plusSeconds(3600)
            )
        )

        val reschedule = RescheduleAllAlarmsUseCase(repo, scheduler, fixedClock)
        val res = reschedule() as AppResult.Success
        assertEquals(1, res.data)
        assertEquals(1, scheduler.scheduledIds.size)
    }
}
