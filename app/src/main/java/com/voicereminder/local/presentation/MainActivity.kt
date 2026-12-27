package com.voicereminder.local.presentation

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.voicereminder.local.VoiceReminderApp
import com.voicereminder.local.presentation.capture.VoiceCaptureSheet
import com.voicereminder.local.presentation.home.HomeScreen
import com.voicereminder.local.presentation.home.HomeViewModel
import com.voicereminder.local.presentation.settings.SettingsScreen
import com.voicereminder.local.presentation.settings.SettingsViewModel
import com.voicereminder.local.presentation.theme.VoiceReminderTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as VoiceReminderApp).container

        setContent {
            VoiceReminderTheme {
                val homeViewModel: HomeViewModel = viewModel(factory = HomeViewModel.Factory(container))
                val settingsViewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory(container))

                val homeState by homeViewModel.uiState.collectAsState()
                val settingsState by settingsViewModel.uiState.collectAsState()
                var showSettings by remember { mutableStateOf(false) }

                val micPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) {
                        homeViewModel.openVoiceCapture(startListeningImmediately = true)
                    } else {
                        homeViewModel.openManualEntry()
                    }
                }

                val notifPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { _ -> }

                LaunchedEffect(Unit) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        !container.permissionAndBatteryHelper.hasNotificationPermission()
                    ) {
                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }

                if (showSettings) {
                    LaunchedEffect(Unit) { settingsViewModel.refreshSystemChecks() }
                    SettingsScreen(
                        uiState = settingsState,
                        onBack = {
                            showSettings = false
                            homeViewModel.refreshBatteryStatus()
                            homeViewModel.refreshEngineStatus()
                        },
                        onGeminiToggle = settingsViewModel::setGeminiHybridEnabled,
                        onGeminiApiKeyChanged = settingsViewModel::onGeminiApiKeyChanged,
                        onGeminiModelSelected = settingsViewModel::setGeminiModelId,
                        onTestGeminiConnection = settingsViewModel::testGeminiConnection,
                        onTtsToggle = settingsViewModel::setGeminiTtsEnabled,
                        onTtsModelSelected = settingsViewModel::setGeminiTtsModelId,
                        onTtsVoiceSelected = settingsViewModel::setGeminiTtsVoice,
                        onPreviewTtsVoice = settingsViewModel::previewTtsVoice,
                        onSelectDefaultAdvance = settingsViewModel::setDefaultAdvanceMinutes,
                        onDownloadModel = settingsViewModel::startModelDownload,
                        onCancelDownload = settingsViewModel::cancelModelDownload,
                        onDeleteModel = settingsViewModel::deleteModel,
                        onOpenExactAlarmSettings = {
                            container.permissionAndBatteryHelper.createExactAlarmSettingsIntent()
                                ?.let { startActivity(it) }
                        },
                        onOpenBatterySettings = {
                            startActivity(container.permissionAndBatteryHelper.createBatteryOptimizationIntent())
                        },
                        onClearMessage = settingsViewModel::clearStatusMessage
                    )
                } else {
                    HomeScreen(
                        uiState = homeState,
                        onSelectTab = homeViewModel::selectTab,
                        onOpenSettings = { showSettings = true },
                        onMicClick = {
                            if (container.permissionAndBatteryHelper.hasMicrophonePermission()) {
                                homeViewModel.openVoiceCapture(startListeningImmediately = true)
                            } else {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        onManualEntryClick = { homeViewModel.openManualEntry() },
                        onCompleteReminder = homeViewModel::completeReminder,
                        onDeleteReminder = homeViewModel::deleteReminder,
                        onSnoozeReminder = homeViewModel::snoozeReminder,
                        onTogglePin = homeViewModel::togglePinNotification,
                        onSpeakReminder = homeViewModel::speakReminder,
                        onEditReminder = homeViewModel::openEditReminder,
                        onOpenBatterySettings = {
                            startActivity(container.permissionAndBatteryHelper.createBatteryOptimizationIntent())
                        },
                        onDismissBatteryBanner = homeViewModel::dismissBatteryBanner,
                        onClearSnackbar = homeViewModel::clearSnackbar
                    )

                    if (homeState.captureDraft.isSheetOpen) {
                        VoiceCaptureSheet(
                            draft = homeState.captureDraft,
                            isGeminiReady = homeState.isGeminiReady,
                            modelStatus = homeState.modelStatus,
                            onOpenModelSetup = {
                                homeViewModel.closeCaptureSheet()
                                showSettings = true
                            },
                            onVoiceLanguageChanged = homeViewModel::onVoiceLanguageChanged,
                            onDismiss = homeViewModel::closeCaptureSheet,
                            onStartListening = homeViewModel::startVoiceListening,
                            onStopListening = homeViewModel::stopVoiceListening,
                            onRawInputChanged = homeViewModel::onRawInputChanged,
                            onParseNow = { homeViewModel.applySmartParse() },
                            onTitleChanged = homeViewModel::onDraftTitleChanged,
                            onDueAtChanged = homeViewModel::onDraftDueAtChanged,
                            onAdvanceMinutesChanged = homeViewModel::onDraftAdvanceMinutesChanged,
                            onRecurrenceChanged = homeViewModel::onDraftRecurrenceChanged,
                            onPinToggled = homeViewModel::onDraftPinToggled,
                            onSave = homeViewModel::saveDraft
                        )
                    }

                    if (homeState.showOnboardingModelDialog) {
                        AlertDialog(
                            onDismissRequest = homeViewModel::dismissOnboardingModelDialog,
                            title = { Text("Enable Gemini Hybrid Mode") },
                            text = {
                                Text(
                                    "For Gemini-level Egyptian Arabic voice recognition & smart text extraction, paste your free Gemini API key in Settings. Your reminders and alarms stay 100% local on your phone, with automatic offline Whisper fallback."
                                )
                            },
                            confirmButton = {
                                Button(onClick = {
                                    homeViewModel.dismissOnboardingModelDialog()
                                    showSettings = true
                                }) {
                                    Text("Open Settings")
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = homeViewModel::dismissOnboardingModelDialog) {
                                    Text("Later")
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}
