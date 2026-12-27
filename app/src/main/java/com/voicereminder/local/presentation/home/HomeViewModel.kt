package com.voicereminder.local.presentation.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.voicereminder.local.di.AppContainer
import com.voicereminder.local.domain.model.ModelStatus
import com.voicereminder.local.domain.model.RecurrenceRule
import com.voicereminder.local.domain.model.Reminder
import com.voicereminder.local.domain.model.ReminderMode
import com.voicereminder.local.domain.model.SpeechCaptureState
import com.voicereminder.local.domain.result.AppResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant

enum class HomeTab(val label: String) {
    SCHEDULED("Scheduled"),
    UNTIMED("Quick Notes"),
    COMPLETED("Completed")
}

data class CaptureDraftUiState(
    val isSheetOpen: Boolean = false,
    val editingReminderId: Long? = null,
    val speechState: SpeechCaptureState = SpeechCaptureState.Idle,
    val rawInputText: String = "",
    val title: String = "",
    val mode: ReminderMode = ReminderMode.UNTIMED_NOTE,
    val dueAt: Instant? = null,
    val advanceMinutes: Int = 15,
    val recurrence: RecurrenceRule = RecurrenceRule.None,
    val isPinnedNotification: Boolean = true,
    val isPastTimeRollover: Boolean = false,
    val advanceSkippedBecausePast: Boolean = false,
    val voiceLanguageMode: String = "ar",
    val isParsing: Boolean = false,
    val parsedByLabel: String? = null,
    val isSaving: Boolean = false,
    val errorMessage: String? = null
)

data class HomeUiState(
    val selectedTab: HomeTab = HomeTab.SCHEDULED,
    val scheduledReminders: List<Reminder> = emptyList(),
    val untimedReminders: List<Reminder> = emptyList(),
    val completedReminders: List<Reminder> = emptyList(),
    val modelStatus: ModelStatus = ModelStatus.NotDownloaded,
    val isGeminiReady: Boolean = false,
    val activeSpeechEngineName: String = "",
    val showBatteryBanner: Boolean = false,
    val showOnboardingModelDialog: Boolean = false,
    val captureDraft: CaptureDraftUiState = CaptureDraftUiState(),
    val snackbarMessage: String? = null
)

class HomeViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        HomeUiState(
            isGeminiReady = container.preferencesRepository.isGeminiReady(),
            activeSpeechEngineName = container.speechRecognitionStrategy.engineName,
            showBatteryBanner = !container.permissionAndBatteryHelper.isIgnoringBatteryOptimizations() &&
                !container.preferencesRepository.isBatteryBannerDismissed(),
            showOnboardingModelDialog = !container.preferencesRepository.isOnboardingModelPromptSeen() &&
                !container.preferencesRepository.isGeminiReady() &&
                container.localModelManager.modelStatus.value !is ModelStatus.Ready
        )
    )
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private var speechJob: Job? = null
    private var lastSaveTimestampMs: Long = 0L

    init {
        viewModelScope.launch {
            combine(
                container.reminderRepository.observeAll(),
                container.localModelManager.modelStatus,
                container.preferencesRepository.observeGeminiHybridEnabled()
            ) { allReminders, modelStatus, _ ->
                Triple(allReminders, modelStatus, container.preferencesRepository.isGeminiReady())
            }.collect { (allReminders, modelStatus, geminiReady) ->
                val scheduled = allReminders.filter { !it.isCompleted && it.mode == ReminderMode.SCHEDULED }
                val untimed = allReminders.filter { !it.isCompleted && it.mode == ReminderMode.UNTIMED_NOTE }
                val completed = allReminders.filter { it.isCompleted }

                _uiState.update { state ->
                    state.copy(
                        scheduledReminders = scheduled,
                        untimedReminders = untimed,
                        completedReminders = completed,
                        modelStatus = modelStatus,
                        isGeminiReady = geminiReady,
                        activeSpeechEngineName = container.speechRecognitionStrategy.engineName
                    )
                }
            }
        }
    }

    fun refreshEngineStatus() {
        _uiState.update {
            it.copy(
                isGeminiReady = container.preferencesRepository.isGeminiReady(),
                activeSpeechEngineName = container.speechRecognitionStrategy.engineName
            )
        }
    }

    fun selectTab(tab: HomeTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun dismissBatteryBanner() {
        container.preferencesRepository.setBatteryBannerDismissed(true)
        _uiState.update { it.copy(showBatteryBanner = false) }
    }

    fun refreshBatteryStatus() {
        val ignored = container.permissionAndBatteryHelper.isIgnoringBatteryOptimizations()
        _uiState.update {
            it.copy(
                showBatteryBanner = !ignored && !container.preferencesRepository.isBatteryBannerDismissed()
            )
        }
    }

    fun dismissOnboardingModelDialog() {
        container.preferencesRepository.setOnboardingModelPromptSeen(true)
        _uiState.update { it.copy(showOnboardingModelDialog = false) }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    // --- Voice & Manual Capture Sheet ---

    fun openVoiceCapture(startListeningImmediately: Boolean = true) {
        val defaultAdvance = container.preferencesRepository.getDefaultAdvanceMinutes()
        val anyVoiceReady = container.preferencesRepository.isGeminiReady() ||
            container.localModelManager.modelStatus.value is ModelStatus.Ready
        _uiState.update {
            it.copy(
                captureDraft = CaptureDraftUiState(
                    isSheetOpen = true,
                    advanceMinutes = defaultAdvance,
                    voiceLanguageMode = it.captureDraft.voiceLanguageMode
                )
            )
        }
        if (startListeningImmediately && anyVoiceReady) {
            startVoiceListening()
        }
    }

    fun openManualEntry() {
        val defaultAdvance = container.preferencesRepository.getDefaultAdvanceMinutes()
        _uiState.update {
            it.copy(
                captureDraft = CaptureDraftUiState(
                    isSheetOpen = true,
                    advanceMinutes = defaultAdvance,
                    voiceLanguageMode = it.captureDraft.voiceLanguageMode
                )
            )
        }
    }

    fun openEditReminder(reminder: Reminder) {
        _uiState.update {
            it.copy(
                captureDraft = CaptureDraftUiState(
                    isSheetOpen = true,
                    editingReminderId = reminder.id,
                    rawInputText = reminder.rawTranscript.ifBlank { reminder.title },
                    title = reminder.title,
                    mode = reminder.mode,
                    dueAt = reminder.dueAt,
                    advanceMinutes = reminder.advanceMinutes,
                    recurrence = reminder.recurrence,
                    isPinnedNotification = reminder.isPinnedNotification,
                    voiceLanguageMode = it.captureDraft.voiceLanguageMode
                )
            )
        }
    }

    fun closeCaptureSheet() {
        cancelVoiceListening()
        _uiState.update {
            it.copy(
                captureDraft = CaptureDraftUiState(
                    isSheetOpen = false,
                    voiceLanguageMode = it.captureDraft.voiceLanguageMode
                )
            )
        }
    }

    fun onVoiceLanguageChanged(lang: String) {
        _uiState.update {
            it.copy(captureDraft = it.captureDraft.copy(voiceLanguageMode = lang))
        }
    }

    fun startVoiceListening() {
        cancelVoiceListening()
        val langMode = _uiState.value.captureDraft.voiceLanguageMode
        speechJob = viewModelScope.launch {
            container.speechRecognitionStrategy.startListening(localeTag = langMode).collect { state ->
                _uiState.update { ui ->
                    ui.copy(
                        captureDraft = ui.captureDraft.copy(
                            speechState = state,
                            errorMessage = (state as? SpeechCaptureState.Error)?.error?.message
                        )
                    )
                }
                if (state is SpeechCaptureState.Result) {
                    val preParsed = state.preParsedDraft
                    if (preParsed != null) {
                        applyParsedDraft(preParsed, sourceLabel = state.engineName)
                    } else {
                        applySmartParse(state.transcript)
                    }
                }
            }
        }
    }

    /**
     * Signals the active STT engine to finish recording and run transcription.
     * Deliberately does NOT cancel [speechJob] or reset state to Idle so Gemini/Whisper emits Processing -> Result.
     */
    fun stopVoiceListening() {
        container.speechRecognitionStrategy.stopListening()
    }

    /**
     * Aborts recording/transcription immediately and clears the capture state.
     */
    fun cancelVoiceListening() {
        container.speechRecognitionStrategy.cancel()
        speechJob?.cancel()
        speechJob = null
        _uiState.update {
            it.copy(captureDraft = it.captureDraft.copy(speechState = SpeechCaptureState.Idle))
        }
    }

    fun onRawInputChanged(text: String) {
        _uiState.update {
            it.copy(captureDraft = it.captureDraft.copy(rawInputText = text, errorMessage = null))
        }
    }

    fun applySmartParse(text: String = _uiState.value.captureDraft.rawInputText) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            _uiState.update {
                it.copy(captureDraft = it.captureDraft.copy(errorMessage = "Please speak or type a reminder first."))
            }
            return
        }

        if (container.preferencesRepository.isGeminiReady()) {
            _uiState.update {
                it.copy(captureDraft = it.captureDraft.copy(isParsing = true, errorMessage = null))
            }
            viewModelScope.launch {
                val outcome = container.geminiApiClient.parseTextCommand(
                    rawText = trimmed,
                    now = Instant.now(),
                    zoneId = java.time.ZoneId.systemDefault(),
                    defaultAdvanceMinutes = container.preferencesRepository.getDefaultAdvanceMinutes(),
                    apiKey = container.preferencesRepository.getGeminiApiKey(),
                    modelId = container.preferencesRepository.getGeminiModelId()
                )
                when (outcome) {
                    is com.voicereminder.local.data.remote.GeminiApiClient.ApiOutcome.Success -> {
                        applyParsedDraft(
                            draft = outcome.data,
                            sourceLabel = "Parsed by Gemini (${container.preferencesRepository.getGeminiModelId()})"
                        )
                    }
                    is com.voicereminder.local.data.remote.GeminiApiClient.ApiOutcome.Failure -> {
                        applyLocalParse(trimmed, sourceLabel = "Local parser (offline fallback)")
                    }
                }
            }
        } else {
            applyLocalParse(trimmed, sourceLabel = "Local parser")
        }
    }

    private fun applyLocalParse(text: String, sourceLabel: String) {
        when (val result = container.parseVoiceCommandUseCase(text)) {
            is AppResult.Failure -> {
                _uiState.update {
                    it.copy(
                        captureDraft = it.captureDraft.copy(
                            rawInputText = text,
                            isParsing = false,
                            errorMessage = result.error.message
                        )
                    )
                }
            }
            is AppResult.Success -> applyParsedDraft(result.data, sourceLabel)
        }
    }

    private fun applyParsedDraft(
        draft: com.voicereminder.local.domain.model.ParsedReminderDraft,
        sourceLabel: String
    ) {
        _uiState.update {
            it.copy(
                captureDraft = it.captureDraft.copy(
                    rawInputText = draft.rawTranscript,
                    title = draft.title,
                    mode = draft.mode,
                    dueAt = draft.dueAt,
                    advanceMinutes = draft.advanceMinutes,
                    recurrence = draft.recurrence,
                    isPastTimeRollover = draft.isPastTimeRollover,
                    advanceSkippedBecausePast = draft.advanceSkippedBecausePast,
                    isPinnedNotification = draft.mode == ReminderMode.UNTIMED_NOTE,
                    isParsing = false,
                    parsedByLabel = sourceLabel,
                    errorMessage = null
                )
            )
        }
    }

    fun onDraftTitleChanged(title: String) {
        _uiState.update {
            it.copy(captureDraft = it.captureDraft.copy(title = title, errorMessage = null))
        }
    }

    fun onDraftDueAtChanged(newDueAt: Instant?) {
        val defaultAdvance = container.preferencesRepository.getDefaultAdvanceMinutes()
        _uiState.update { ui ->
            val current = ui.captureDraft
            if (newDueAt == null) {
                ui.copy(
                    captureDraft = current.copy(
                        mode = ReminderMode.UNTIMED_NOTE,
                        dueAt = null,
                        advanceMinutes = 0,
                        recurrence = RecurrenceRule.None,
                        isPastTimeRollover = false,
                        advanceSkippedBecausePast = false
                    )
                )
            } else {
                val adv = if (current.advanceMinutes > 0) current.advanceMinutes else defaultAdvance
                val skipped = adv > 0 && !newDueAt.minusSeconds(adv * 60L).isAfter(Instant.now())
                ui.copy(
                    captureDraft = current.copy(
                        mode = ReminderMode.SCHEDULED,
                        dueAt = newDueAt,
                        advanceMinutes = adv,
                        isPastTimeRollover = false,
                        advanceSkippedBecausePast = skipped
                    )
                )
            }
        }
    }

    fun onDraftAdvanceMinutesChanged(minutes: Int) {
        _uiState.update { ui ->
            val due = ui.captureDraft.dueAt
            val skipped = due != null && minutes > 0 && !due.minusSeconds(minutes * 60L).isAfter(Instant.now())
            ui.copy(
                captureDraft = ui.captureDraft.copy(
                    advanceMinutes = minutes,
                    advanceSkippedBecausePast = skipped
                )
            )
        }
    }

    fun onDraftRecurrenceChanged(rule: RecurrenceRule) {
        _uiState.update {
            it.copy(captureDraft = it.captureDraft.copy(recurrence = rule))
        }
    }

    fun onDraftPinToggled(pinned: Boolean) {
        _uiState.update {
            it.copy(captureDraft = it.captureDraft.copy(isPinnedNotification = pinned))
        }
    }

    fun saveDraft() {
        val nowMs = System.currentTimeMillis()
        // Double-tap debounce protection (700 ms)
        if (nowMs - lastSaveTimestampMs < 700L) return
        val draft = _uiState.value.captureDraft
        if (draft.isSaving) return

        val effectiveTitle = draft.title.ifBlank { draft.rawInputText }.trim()
        if (effectiveTitle.isEmpty()) {
            _uiState.update {
                it.copy(captureDraft = it.captureDraft.copy(errorMessage = "Please enter or speak a reminder title."))
            }
            return
        }

        lastSaveTimestampMs = nowMs
        _uiState.update { it.copy(captureDraft = it.captureDraft.copy(isSaving = true)) }

        viewModelScope.launch {
            val reminder = Reminder(
                id = draft.editingReminderId ?: 0L,
                title = effectiveTitle,
                rawTranscript = draft.rawInputText.trim(),
                mode = if (draft.dueAt != null) ReminderMode.SCHEDULED else ReminderMode.UNTIMED_NOTE,
                dueAt = draft.dueAt,
                advanceMinutes = if (draft.dueAt != null) draft.advanceMinutes else 0,
                recurrence = if (draft.dueAt != null) draft.recurrence else RecurrenceRule.None,
                isPinnedNotification = if (draft.dueAt == null) draft.isPinnedNotification else false
            )

            val message = if (draft.editingReminderId != null) {
                when (val res = container.updateReminderUseCase(reminder)) {
                    is AppResult.Success -> "Reminder updated"
                    is AppResult.Failure -> res.error.message
                }
            } else {
                when (val res = container.createReminderUseCase(reminder)) {
                    is AppResult.Success -> {
                        val outcome = res.data.alarmOutcome
                        when {
                            outcome == null && reminder.isPinnedNotification -> "Saved & pinned as quick notification"
                            outcome == null -> "Saved as quick note (no time)"
                            !outcome.usedExactAlarm -> "Saved (using inexact alarm — grant Exact Alarm in Settings for precision)"
                            outcome.advanceSkippedBecausePast -> "Saved (pre-alert skipped because due soon)"
                            else -> "Reminder scheduled"
                        }
                    }
                    is AppResult.Failure -> res.error.message
                }
            }

            _uiState.update {
                it.copy(
                    captureDraft = CaptureDraftUiState(isSheetOpen = false),
                    snackbarMessage = message,
                    selectedTab = if (reminder.isScheduled) HomeTab.SCHEDULED else HomeTab.UNTIMED
                )
            }

            // Pre-cache spoken audio in background so alarms play instantly offline
            if (reminder.isScheduled) {
                launch {
                    container.geminiTtsAudioManager.preCacheReminder(effectiveTitle)
                }
            }
        }
    }

    // --- Reminder Actions ---

    fun speakReminder(reminder: Reminder) {
        viewModelScope.launch {
            val announcement = container.geminiTtsAudioManager.buildReminderAnnouncement(reminder.title)
            when (val outcome = container.geminiTtsAudioManager.speakReminder(announcement, asAlarm = false)) {
                is com.voicereminder.local.platform.tts.GeminiTtsAudioManager.SpeakOutcome.PlayedGemini -> {
                    val note = if (outcome.fromCache) "Playing cached Gemini voice" else "Playing Gemini 3.8 TTS"
                    _uiState.update { it.copy(snackbarMessage = note) }
                }
                is com.voicereminder.local.platform.tts.GeminiTtsAudioManager.SpeakOutcome.PlayedFallbackTts -> {
                    _uiState.update { it.copy(snackbarMessage = "Playing device voice (offline fallback)") }
                }
                is com.voicereminder.local.platform.tts.GeminiTtsAudioManager.SpeakOutcome.Failed -> {
                    _uiState.update { it.copy(snackbarMessage = outcome.message) }
                }
            }
        }
    }

    fun completeReminder(reminderId: Long) {
        viewModelScope.launch {
            container.completeReminderUseCase(reminderId)
            _uiState.update { it.copy(snackbarMessage = "Marked as done") }
        }
    }

    fun deleteReminder(reminderId: Long) {
        viewModelScope.launch {
            container.deleteReminderUseCase(reminderId)
            _uiState.update { it.copy(snackbarMessage = "Reminder deleted") }
        }
    }

    fun snoozeReminder(reminderId: Long, minutes: Int) {
        viewModelScope.launch {
            when (val res = container.snoozeReminderUseCase(reminderId, minutes)) {
                is AppResult.Success -> _uiState.update { it.copy(snackbarMessage = "Snoozed for $minutes min") }
                is AppResult.Failure -> _uiState.update { it.copy(snackbarMessage = res.error.message) }
            }
        }
    }

    fun togglePinNotification(reminderId: Long, pin: Boolean) {
        viewModelScope.launch {
            container.togglePinNotificationUseCase(reminderId, pin)
            _uiState.update {
                it.copy(snackbarMessage = if (pin) "Pinned to notifications" else "Unpinned from notifications")
            }
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HomeViewModel(container) as T
        }
    }
}
