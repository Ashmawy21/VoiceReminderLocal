package com.voicereminder.local.domain.repository

import com.voicereminder.local.domain.model.Reminder
import com.voicereminder.local.domain.result.AppResult
import kotlinx.coroutines.flow.Flow
import java.time.Instant

interface ReminderRepository {
    fun observeAll(): Flow<List<Reminder>>
    fun observeById(id: Long): Flow<Reminder?>
    suspend fun getById(id: Long): AppResult<Reminder?>
    suspend fun getActiveScheduledReminders(): AppResult<List<Reminder>>
    suspend fun upsert(reminder: Reminder): AppResult<Long>
    suspend fun delete(id: Long): AppResult<Unit>
    suspend fun markCompleted(id: Long, completedAt: Instant): AppResult<Unit>
    suspend fun updatePinnedNotification(id: Long, isPinned: Boolean): AppResult<Unit>
}

interface PreferencesRepository {
    fun observeDefaultAdvanceMinutes(): Flow<Int>
    fun getDefaultAdvanceMinutes(): Int
    fun setDefaultAdvanceMinutes(minutes: Int)

    fun isBatteryBannerDismissed(): Boolean
    fun setBatteryBannerDismissed(dismissed: Boolean)

    fun isOnboardingModelPromptSeen(): Boolean
    fun setOnboardingModelPromptSeen(seen: Boolean)

    fun observeGeminiHybridEnabled(): Flow<Boolean>
    fun isGeminiHybridEnabled(): Boolean
    fun setGeminiHybridEnabled(enabled: Boolean)

    fun getGeminiApiKey(): String
    fun setGeminiApiKey(apiKey: String)

    fun getGeminiModelId(): String
    fun setGeminiModelId(modelId: String)

    fun observeGeminiTtsEnabled(): Flow<Boolean>
    fun isGeminiTtsEnabled(): Boolean
    fun setGeminiTtsEnabled(enabled: Boolean)

    fun getGeminiTtsModelId(): String
    fun setGeminiTtsModelId(modelId: String)

    fun getGeminiTtsVoice(): String
    fun setGeminiTtsVoice(voice: String)

    fun isGeminiReady(): Boolean = isGeminiHybridEnabled() && getGeminiApiKey().isNotBlank()
    fun isGeminiTtsReady(): Boolean = isGeminiTtsEnabled() && getGeminiApiKey().isNotBlank()
}
