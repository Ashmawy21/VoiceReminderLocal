package com.voicereminder.local.data.local.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.voicereminder.local.domain.model.RecurrenceRule
import com.voicereminder.local.domain.model.Reminder
import com.voicereminder.local.domain.model.ReminderMode
import java.time.Instant

@Entity(tableName = "reminders")
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val title: String,
    val rawTranscript: String,
    val mode: String,
    val dueAtEpochMillis: Long?,
    val advanceMinutes: Int,
    val recurrenceRaw: String,
    val isCompleted: Boolean,
    val isPinnedNotification: Boolean,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
    val completedAtEpochMillis: Long?
)

object ReminderMapper {
    fun toDomain(entity: ReminderEntity): Reminder = Reminder(
        id = entity.id,
        title = entity.title,
        rawTranscript = entity.rawTranscript,
        mode = runCatching { ReminderMode.valueOf(entity.mode) }.getOrDefault(ReminderMode.UNTIMED_NOTE),
        dueAt = entity.dueAtEpochMillis?.let { Instant.ofEpochMilli(it) },
        advanceMinutes = entity.advanceMinutes,
        recurrence = RecurrenceRule.fromStorageString(entity.recurrenceRaw),
        isCompleted = entity.isCompleted,
        isPinnedNotification = entity.isPinnedNotification,
        createdAt = Instant.ofEpochMilli(entity.createdAtEpochMillis),
        updatedAt = Instant.ofEpochMilli(entity.updatedAtEpochMillis),
        completedAt = entity.completedAtEpochMillis?.let { Instant.ofEpochMilli(it) }
    )

    fun toEntity(domain: Reminder): ReminderEntity = ReminderEntity(
        id = domain.id,
        title = domain.title,
        rawTranscript = domain.rawTranscript,
        mode = domain.mode.name,
        dueAtEpochMillis = domain.dueAt?.toEpochMilli(),
        advanceMinutes = domain.advanceMinutes,
        recurrenceRaw = domain.recurrence.toStorageString(),
        isCompleted = domain.isCompleted,
        isPinnedNotification = domain.isPinnedNotification,
        createdAtEpochMillis = domain.createdAt.toEpochMilli(),
        updatedAtEpochMillis = domain.updatedAt.toEpochMilli(),
        completedAtEpochMillis = domain.completedAt?.toEpochMilli()
    )
}
