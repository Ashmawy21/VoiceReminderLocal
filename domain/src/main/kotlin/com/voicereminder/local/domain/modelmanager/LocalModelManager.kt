package com.voicereminder.local.domain.modelmanager

import com.voicereminder.local.domain.model.ModelStatus
import com.voicereminder.local.domain.model.OfflineModelSpec
import com.voicereminder.local.domain.result.AppResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Manages one-time provisioning, verification, and lifecycle of internal offline STT models.
 */
interface LocalModelManager {
    val modelStatus: StateFlow<ModelStatus>
    fun getModelSpec(): OfflineModelSpec
    fun refreshStatus(): ModelStatus
    fun hasEnoughStorage(requiredBytes: Long): Boolean
    fun getAvailableStorageBytes(): Long
    fun downloadAndVerifyModel(): Flow<ModelStatus>
    fun deleteModel(): AppResult<Unit>
    fun getModelDirectoryPath(): String?
}
