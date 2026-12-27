package com.voicereminder.local.di

import android.content.Context
import com.voicereminder.local.data.local.db.VoiceReminderDatabase
import com.voicereminder.local.data.modelmanager.LocalModelManagerImpl
import com.voicereminder.local.data.repository.ReminderRepositoryImpl
import com.voicereminder.local.data.repository.SharedPrefsPreferencesRepository
import com.voicereminder.local.data.stt.AndroidOnDeviceSpeechStrategy
import com.voicereminder.local.data.stt.CompositeSpeechRecognitionStrategy
import com.voicereminder.local.data.stt.WhisperOnnxSpeechStrategy
import com.voicereminder.local.domain.adapter.AlarmSchedulerAdapter
import com.voicereminder.local.domain.modelmanager.LocalModelManager
import com.voicereminder.local.domain.parser.RuleBasedSmartParserStrategy
import com.voicereminder.local.domain.repository.PreferencesRepository
import com.voicereminder.local.domain.repository.ReminderRepository
import com.voicereminder.local.domain.strategy.IntentParserStrategy
import com.voicereminder.local.domain.strategy.SpeechRecognitionStrategy
import com.voicereminder.local.domain.usecase.CompleteReminderUseCase
import com.voicereminder.local.domain.usecase.CreateReminderUseCase
import com.voicereminder.local.domain.usecase.DeleteReminderUseCase
import com.voicereminder.local.domain.usecase.ParseVoiceCommandUseCase
import com.voicereminder.local.domain.usecase.RescheduleAllAlarmsUseCase
import com.voicereminder.local.domain.usecase.SnoozeReminderUseCase
import com.voicereminder.local.domain.usecase.SyncOfflineModelsUseCase
import com.voicereminder.local.domain.usecase.TogglePinNotificationUseCase
import com.voicereminder.local.domain.usecase.UpdateReminderUseCase
import com.voicereminder.local.platform.alarm.AndroidAlarmSchedulerAdapter
import com.voicereminder.local.platform.permission.PermissionAndBatteryHelper

/**
 * Manual Dependency Injection container enforcing Dependency Inversion:
 * All UseCases and ViewModels receive pure domain abstractions so Phase 2 engines
 * (e.g., on-device SLM parser or Sherpa-ONNX full decoder) can be swapped in one place.
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    // Database & Repositories
    private val database: VoiceReminderDatabase by lazy {
        VoiceReminderDatabase.create(appContext)
    }

    val reminderRepository: ReminderRepository by lazy {
        ReminderRepositoryImpl(database.reminderDao())
    }

    val preferencesRepository: PreferencesRepository by lazy {
        SharedPrefsPreferencesRepository(appContext)
    }

    // Platform Adapters & Helpers
    val androidAlarmSchedulerAdapter: AndroidAlarmSchedulerAdapter by lazy {
        AndroidAlarmSchedulerAdapter(appContext)
    }

    val alarmSchedulerAdapter: AlarmSchedulerAdapter
        get() = androidAlarmSchedulerAdapter

    val permissionAndBatteryHelper: PermissionAndBatteryHelper by lazy {
        PermissionAndBatteryHelper(appContext)
    }

    // Offline Model Manager & Swappable STT / NLP Strategies
    val localModelManager: LocalModelManager by lazy {
        LocalModelManagerImpl(appContext)
    }

    private val androidFallbackSpeechStrategy: SpeechRecognitionStrategy by lazy {
        AndroidOnDeviceSpeechStrategy(appContext)
    }

    // Gemini Hybrid API Client (zero intermediary servers; user key stored locally)
    val geminiApiClient: com.voicereminder.local.data.remote.GeminiApiClient by lazy {
        com.voicereminder.local.data.remote.GeminiApiClient()
    }

    // Gemini 3.8 TTS Audio Manager (local WAV cache + alarm speech playback + offline TTS fallback)
    val geminiTtsAudioManager: com.voicereminder.local.platform.tts.GeminiTtsAudioManager by lazy {
        com.voicereminder.local.platform.tts.GeminiTtsAudioManager(
            context = appContext,
            preferencesRepository = preferencesRepository,
            geminiApiClient = geminiApiClient
        )
    }

    val whisperOnnxSpeechStrategy: WhisperOnnxSpeechStrategy by lazy {
        WhisperOnnxSpeechStrategy(
            context = appContext,
            localModelManager = localModelManager
        )
    }

    val speechRecognitionStrategy: SpeechRecognitionStrategy by lazy {
        com.voicereminder.local.data.stt.GeminiHybridSpeechStrategy(
            context = appContext,
            preferencesRepository = preferencesRepository,
            geminiApiClient = geminiApiClient,
            offlineWhisperStrategy = whisperOnnxSpeechStrategy
        )
    }

    // Local deterministic fallback parser (also used offline when Gemini is unavailable)
    val intentParserStrategy: IntentParserStrategy by lazy {
        RuleBasedSmartParserStrategy()
    }

    // Domain UseCases
    val parseVoiceCommandUseCase: ParseVoiceCommandUseCase by lazy {
        ParseVoiceCommandUseCase(intentParserStrategy, preferencesRepository)
    }

    val createReminderUseCase: CreateReminderUseCase by lazy {
        CreateReminderUseCase(reminderRepository, alarmSchedulerAdapter)
    }

    val updateReminderUseCase: UpdateReminderUseCase by lazy {
        UpdateReminderUseCase(reminderRepository, alarmSchedulerAdapter)
    }

    val deleteReminderUseCase: DeleteReminderUseCase by lazy {
        DeleteReminderUseCase(reminderRepository, alarmSchedulerAdapter)
    }

    val completeReminderUseCase: CompleteReminderUseCase by lazy {
        CompleteReminderUseCase(reminderRepository, alarmSchedulerAdapter)
    }

    val snoozeReminderUseCase: SnoozeReminderUseCase by lazy {
        SnoozeReminderUseCase(reminderRepository, alarmSchedulerAdapter)
    }

    val rescheduleAllAlarmsUseCase: RescheduleAllAlarmsUseCase by lazy {
        RescheduleAllAlarmsUseCase(reminderRepository, alarmSchedulerAdapter)
    }

    val togglePinNotificationUseCase: TogglePinNotificationUseCase by lazy {
        TogglePinNotificationUseCase(reminderRepository, alarmSchedulerAdapter)
    }

    val syncOfflineModelsUseCase: SyncOfflineModelsUseCase by lazy {
        SyncOfflineModelsUseCase(localModelManager)
    }
}
