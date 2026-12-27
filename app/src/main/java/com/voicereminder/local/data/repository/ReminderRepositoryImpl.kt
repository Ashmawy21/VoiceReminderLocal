package com.voicereminder.local.data.repository

import android.content.Context
import com.voicereminder.local.data.local.db.ReminderDao
import com.voicereminder.local.data.local.db.ReminderMapper
import com.voicereminder.local.domain.model.Reminder
import com.voicereminder.local.domain.repository.PreferencesRepository
import com.voicereminder.local.domain.repository.ReminderRepository
import com.voicereminder.local.domain.result.AppResult
import com.voicereminder.local.domain.result.ReminderError
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import java.time.Instant

class ReminderRepositoryImpl(
    private val dao: ReminderDao
) : ReminderRepository {

    override fun observeAll(): Flow<List<Reminder>> =
        dao.observeAll().map { entities -> entities.map(ReminderMapper::toDomain) }

    override fun observeById(id: Long): Flow<Reminder?> =
        dao.observeById(id).map { entity -> entity?.let(ReminderMapper::toDomain) }

    override suspend fun getById(id: Long): AppResult<Reminder?> = runDb {
        dao.getById(id)?.let(ReminderMapper::toDomain)
    }

    override suspend fun getActiveScheduledReminders(): AppResult<List<Reminder>> = runDb {
        dao.getActiveScheduled().map(ReminderMapper::toDomain)
    }

    override suspend fun upsert(reminder: Reminder): AppResult<Long> = runDb {
        dao.upsert(ReminderMapper.toEntity(reminder))
    }

    override suspend fun delete(id: Long): AppResult<Unit> = runDb {
        dao.deleteById(id)
    }

    override suspend fun markCompleted(id: Long, completedAt: Instant): AppResult<Unit> = runDb {
        dao.markCompleted(id, completedAt.toEpochMilli())
    }

    override suspend fun updatePinnedNotification(id: Long, isPinned: Boolean): AppResult<Unit> = runDb {
        dao.updatePinnedNotification(id, isPinned, System.currentTimeMillis())
    }

    private inline fun <T> runDb(block: () -> T): AppResult<T> = try {
        AppResult.Success(block())
    } catch (e: Exception) {
        AppResult.Failure(ReminderError.DatabaseError(e.message ?: "Local database error", e))
    }
}

class SharedPrefsPreferencesRepository(context: Context) : PreferencesRepository {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val defaultAdvanceFlow = MutableStateFlow(getDefaultAdvanceMinutes())

    override fun observeDefaultAdvanceMinutes(): Flow<Int> = defaultAdvanceFlow.asStateFlow()

    override fun getDefaultAdvanceMinutes(): Int =
        prefs.getInt(KEY_DEFAULT_ADVANCE_MINUTES, DEFAULT_ADVANCE_MINUTES)

    override fun setDefaultAdvanceMinutes(minutes: Int) {
        val clamped = minutes.coerceIn(0, 120)
        prefs.edit().putInt(KEY_DEFAULT_ADVANCE_MINUTES, clamped).apply()
        defaultAdvanceFlow.value = clamped
    }

    override fun isBatteryBannerDismissed(): Boolean =
        prefs.getBoolean(KEY_BATTERY_BANNER_DISMISSED, false)

    override fun setBatteryBannerDismissed(dismissed: Boolean) {
        prefs.edit().putBoolean(KEY_BATTERY_BANNER_DISMISSED, dismissed).apply()
    }

    override fun isOnboardingModelPromptSeen(): Boolean =
        prefs.getBoolean(KEY_ONBOARDING_MODEL_PROMPT_SEEN, false)

    override fun setOnboardingModelPromptSeen(seen: Boolean) {
        prefs.edit().putBoolean(KEY_ONBOARDING_MODEL_PROMPT_SEEN, seen).apply()
    }

    companion object {
        private const val PREFS_NAME = "voice_reminder_local_prefs"
        private const val KEY_DEFAULT_ADVANCE_MINUTES = "default_advance_minutes"
        private const val KEY_BATTERY_BANNER_DISMISSED = "battery_banner_dismissed"
        private const val KEY_ONBOARDING_MODEL_PROMPT_SEEN = "onboarding_model_prompt_seen"
        const val DEFAULT_ADVANCE_MINUTES = 15
    }
}
