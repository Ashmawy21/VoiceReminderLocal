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
                container.localModelManager.modelStatus
            ) { defaultAdv, modelStatus ->
                Pair(defaultAdv, modelStatus)
            }.collect { (defaultAdv, modelStatus) ->
                _uiState.update {
                    it.copy(
                        defaultAdvanceMinutes = defaultAdv,
                        modelStatus = modelStatus,
                        availableStorageMb = container.localModelManager.getAvailableStorageBytes() / (1024L * 1024L),
                        activeSpeechEngineName = container.speechRecognitionStrategy.engineName
                    )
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
                activeSpeechEngineName = container.speechRecognitionStrategy.engineName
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
