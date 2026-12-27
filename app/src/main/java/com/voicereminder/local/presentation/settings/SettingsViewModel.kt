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
    val geminiTtsEnabled: Boolean = true,
    val geminiTtsModelId: String = "gemini-3.8-flash-lite-tts",
    val geminiTtsVoice: String = "Kore",
    val isPreviewingTts: Boolean = false,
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
            geminiTtsEnabled = container.preferencesRepository.isGeminiTtsEnabled(),
            geminiTtsModelId = container.preferencesRepository.getGeminiTtsModelId(),
            geminiTtsVoice = container.preferencesRepository.getGeminiTtsVoice(),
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
                container.preferencesRepository.observeGeminiHybridEnabled(),
                container.preferencesRepository.observeGeminiTtsEnabled()
            ) { defaultAdv, modelStatus, geminiEnabled, ttsEnabled ->
                Pair(Pair(defaultAdv, modelStatus), Pair(geminiEnabled, ttsEnabled))
            }.collect { (first, second) ->
                _uiState.update {
                    it.copy(
                        defaultAdvanceMinutes = first.first,
                        modelStatus = first.second,
                        geminiHybridEnabled = second.first,
                        geminiTtsEnabled = second.second,
                        availableStorageMb = container.localModelManager.getAvailableStorageBytes() / (1024L * 1024L),
                        activeSpeechEngineName = container.speechRecognitionStrategy.engineName
                    )
                }
            }
        }
    }

    fun setGeminiTtsEnabled(enabled: Boolean) {
        container.preferencesRepository.setGeminiTtsEnabled(enabled)
        _uiState.update {
            it.copy(
                geminiTtsEnabled = enabled,
                statusMessage = if (enabled) "Spoken alerts (Gemini 3.8 TTS) enabled" else "Spoken alerts muted"
            )
        }
    }

    fun setGeminiTtsModelId(modelId: String) {
        container.preferencesRepository.setGeminiTtsModelId(modelId)
        _uiState.update {
            it.copy(
                geminiTtsModelId = modelId,
                statusMessage = "TTS model set to $modelId"
            )
        }
    }

    fun setGeminiTtsVoice(voice: String) {
        container.preferencesRepository.setGeminiTtsVoice(voice)
        _uiState.update {
            it.copy(
                geminiTtsVoice = voice,
                statusMessage = "TTS voice set to $voice"
            )
        }
    }

    fun previewTtsVoice() {
        val sampleText = "أهلاً بيك! ده صوت التنبيهات بتاعتك في التطبيق."
        _uiState.update { it.copy(isPreviewingTts = true) }
        viewModelScope.launch {
            val outcome = container.geminiTtsAudioManager.speakReminder(
                text = sampleText,
                asAlarm = false,
                style = "cheerful and friendly"
            )
            val message = when (outcome) {
                is com.voicereminder.local.platform.tts.GeminiTtsAudioManager.SpeakOutcome.PlayedGemini ->
                    "Playing ${container.preferencesRepository.getGeminiTtsVoice()} (${container.preferencesRepository.getGeminiTtsModelId()})"
                is com.voicereminder.local.platform.tts.GeminiTtsAudioManager.SpeakOutcome.PlayedFallbackTts ->
                    "Playing device voice fallback (add Gemini API key for Gemini 3.8 TTS)"
                is com.voicereminder.local.platform.tts.GeminiTtsAudioManager.SpeakOutcome.Failed ->
                    outcome.message
            }
            _uiState.update { it.copy(isPreviewingTts = false, statusMessage = message) }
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
