package com.voicereminder.local.presentation.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.voicereminder.local.di.AppContainer
import com.voicereminder.local.domain.model.ModelStatus
import com.voicereminder.local.domain.model.OfflineModelSpec
import com.voicereminder.local.domain.result.AppResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val defaultAdvanceMinutes: Int = 15,
    val modelSpec: OfflineModelSpec,
    val modelStatus: ModelStatus = ModelStatus.NotDownloaded,
    val availableStorageMb: Long = 0L,
    val canScheduleExactAlarms: Boolean = true,
    val isIgnoringBatteryOptimizations: Boolean = false,
    val geminiHybridEnabled: Boolean = true,
    val geminiApiKey: String = "",
    val geminiModelId: String = "gemini-2.5-flash",
    val isTestingGemini: Boolean = false,
    val activeSpeechEngineName: String = "",
    val activeParserName: String = "",
    val statusMessage: String? = null
)

class SettingsViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SettingsUiState(
            defaultAdvanceMinutes = container.preferencesRepository.getDefaultAdvanceMinutes(),
            modelSpec = container.localModelManager.getModelSpec(),
            modelStatus = container.localModelManager.modelStatus.value,
            availableStorageMb = container.localModelManager.getAvailableStorageBytes() / (1024L * 1024L),
            canScheduleExactAlarms = container.permissionAndBatteryHelper.canScheduleExactAlarms(),
            isIgnoringBatteryOptimizations = container.permissionAndBatteryHelper.isIgnoringBatteryOptimizations(),
            geminiHybridEnabled = container.preferencesRepository.isGeminiHybridEnabled(),
            geminiApiKey = container.preferencesRepository.getGeminiApiKey(),
            geminiModelId = container.preferencesRepository.getGeminiModelId(),
            activeSpeechEngineName = container.speechRecognitionStrategy.engineName,
            activeParserName = container.intentParserStrategy.parserName
        )
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private var downloadJob: Job? = null

    init {
        viewModelScope.launch {
            combine(
                container.preferencesRepository.observeDefaultAdvanceMinutes(),
                container.localModelManager.modelStatus,
                container.preferencesRepository.observeGeminiHybridEnabled()
            ) { defaultAdv, modelStatus, geminiEnabled ->
                Triple(defaultAdv, modelStatus, geminiEnabled)
            }.collect { (defaultAdv, modelStatus, geminiEnabled) ->
                _uiState.update {
                    it.copy(
                        defaultAdvanceMinutes = defaultAdv,
                        modelStatus = modelStatus,
                        geminiHybridEnabled = geminiEnabled,
                        availableStorageMb = container.localModelManager.getAvailableStorageBytes() / (1024L * 1024L),
                        activeSpeechEngineName = container.speechRecognitionStrategy.engineName
                    )
                }
            }
        }
    }

    fun setGeminiHybridEnabled(enabled: Boolean) {
        container.preferencesRepository.setGeminiHybridEnabled(enabled)
        _uiState.update {
            it.copy(
                geminiHybridEnabled = enabled,
                activeSpeechEngineName = container.speechRecognitionStrategy.engineName,
                statusMessage = if (enabled) "Gemini Hybrid enabled" else "Switched to 100% offline mode"
            )
        }
    }

    fun onGeminiApiKeyChanged(key: String) {
        _uiState.update { it.copy(geminiApiKey = key) }
        container.preferencesRepository.setGeminiApiKey(key)
        _uiState.update {
            it.copy(activeSpeechEngineName = container.speechRecognitionStrategy.engineName)
        }
    }

    fun setGeminiModelId(modelId: String) {
        container.preferencesRepository.setGeminiModelId(modelId)
        _uiState.update {
            it.copy(
                geminiModelId = modelId,
                statusMessage = "Gemini model set to $modelId"
            )
        }
    }

    fun testGeminiConnection() {
        val key = _uiState.value.geminiApiKey.trim()
        val modelId = _uiState.value.geminiModelId
        container.preferencesRepository.setGeminiApiKey(key)
        _uiState.update { it.copy(isTestingGemini = true) }
        viewModelScope.launch {
            when (val res = container.geminiApiClient.testConnection(key, modelId)) {
                is com.voicereminder.local.data.remote.GeminiApiClient.ApiOutcome.Success -> {
                    _uiState.update {
                        it.copy(
                            isTestingGemini = false,
                            activeSpeechEngineName = container.speechRecognitionStrategy.engineName,
                            statusMessage = res.data
                        )
                    }
                }
                is com.voicereminder.local.data.remote.GeminiApiClient.ApiOutcome.Failure -> {
                    _uiState.update {
                        it.copy(
                            isTestingGemini = false,
                            statusMessage = res.message
                        )
                    }
                }
            }
        }
    }

    fun setDefaultAdvanceMinutes(minutes: Int) {
        container.preferencesRepository.setDefaultAdvanceMinutes(minutes)
        _uiState.update { it.copy(statusMessage = "Default pre-alert updated to $minutes min") }
    }

    fun refreshSystemChecks() {
        container.syncOfflineModelsUseCase.refreshStatus()
        _uiState.update {
            it.copy(
                canScheduleExactAlarms = container.permissionAndBatteryHelper.canScheduleExactAlarms(),
                isIgnoringBatteryOptimizations = container.permissionAndBatteryHelper.isIgnoringBatteryOptimizations(),
                availableStorageMb = container.localModelManager.getAvailableStorageBytes() / (1024L * 1024L),
                activeSpeechEngineName = container.speechRecognitionStrategy.engineName,
                geminiApiKey = container.preferencesRepository.getGeminiApiKey(),
                geminiModelId = container.preferencesRepository.getGeminiModelId(),
                geminiHybridEnabled = container.preferencesRepository.isGeminiHybridEnabled()
            )
        }
    }

    fun startModelDownload() {
        if (downloadJob?.isActive == true) return
        downloadJob = viewModelScope.launch {
            container.syncOfflineModelsUseCase.downloadAndVerify().collect { status ->
                if (status is ModelStatus.Ready) {
                    _uiState.update { it.copy(statusMessage = "Offline model downloaded & verified!") }
                } else if (status is ModelStatus.Error) {
                    _uiState.update { it.copy(statusMessage = status.message) }
                }
            }
        }
    }

    fun cancelModelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        container.syncOfflineModelsUseCase.refreshStatus()
        _uiState.update { it.copy(statusMessage = "Download cancelled and partial files cleaned up") }
    }

    fun deleteModel() {
        downloadJob?.cancel()
        downloadJob = null
        container.whisperOnnxSpeechStrategy.releaseRecognizer()
        when (val res = container.syncOfflineModelsUseCase.deleteModel()) {
            is AppResult.Success -> _uiState.update { it.copy(statusMessage = "Offline model removed") }
            is AppResult.Failure -> _uiState.update { it.copy(statusMessage = res.error.message) }
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(container) as T
        }
    }
}
