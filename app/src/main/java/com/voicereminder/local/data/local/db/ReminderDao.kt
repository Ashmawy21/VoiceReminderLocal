package com.voicereminder.local.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ReminderDao {

    @Query("SELECT * FROM reminders ORDER BY isCompleted ASC, CASE WHEN dueAtEpochMillis IS NULL THEN 1 ELSE 0 END ASC, dueAtEpochMillis ASC, updatedAtEpochMillis DESC")
    fun observeAll(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders WHERE id = :id LIMIT 1")
    fun observeById(id: Long): Flow<ReminderEntity?>

    @Query("SELECT * FROM reminders WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ReminderEntity?

    @Query("SELECT * FROM reminders WHERE isCompleted = 0 AND mode = 'SCHEDULED' AND dueAtEpochMillis IS NOT NULL")
    suspend fun getActiveScheduled(): List<ReminderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ReminderEntity): Long

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE reminders SET isCompleted = 1, isPinnedNotification = 0, completedAtEpochMillis = :completedAtMillis, updatedAtEpochMillis = :completedAtMillis WHERE id = :id")
    suspend fun markCompleted(id: Long, completedAtMillis: Long)

    @Query("UPDATE reminders SET isPinnedNotification = :isPinned, updatedAtEpochMillis = :updatedAtMillis WHERE id = :id")
    suspend fun updatePinnedNotification(id: Long, isPinned: Boolean, updatedAtMillis: Long)
}
