package com.voicereminder.local.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [ReminderEntity::class],
    version = 1,
    exportSchema = false
)
abstract class VoiceReminderDatabase : RoomDatabase() {
    abstract fun reminderDao(): ReminderDao

    companion object {
        private const val DB_NAME = "voice_reminder_local.db"

        fun create(context: Context): VoiceReminderDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                VoiceReminderDatabase::class.java,
                DB_NAME
            ).fallbackToDestructiveMigration().build()
        }
    }
}
