package com.voicereminder.local.presentation.capture

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voicereminder.local.domain.model.ModelStatus
import com.voicereminder.local.domain.model.RecurrenceRule
import com.voicereminder.local.domain.model.ReminderMode
import com.voicereminder.local.domain.model.SpeechCaptureState
import com.voicereminder.local.presentation.home.CaptureDraftUiState
import com.voicereminder.local.presentation.home.formatInstant
import com.voicereminder.local.presentation.home.formatRecurrence
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VoiceCaptureSheet(
    draft: CaptureDraftUiState,
    isGeminiReady: Boolean,
    modelStatus: ModelStatus,
    onOpenModelSetup: () -> Unit,
    onVoiceLanguageChanged: (String) -> Unit,
    onDismiss: () -> Unit,
    onStartListening: () -> Unit,
    onStopListening: () -> Unit,
    onRawInputChanged: (String) -> Unit,
    onParseNow: () -> Unit,
    onTitleChanged: (String) -> Unit,
    onDueAtChanged: (Instant?) -> Unit,
    onAdvanceMinutesChanged: (Int) -> Unit,
    onRecurrenceChanged: (RecurrenceRule) -> Unit,
    onPinToggled: (Boolean) -> Unit,
    onSave: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isModelReady = modelStatus is ModelStatus.Ready
    val isAnyVoiceReady = isGeminiReady || isModelReady
    val isRecording = draft.speechState is SpeechCaptureState.Listening
    val isProcessing = draft.speechState is SpeechCaptureState.Processing

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (draft.editingReminderId != null) "Edit Reminder" else "Smart Reminder",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    enabled = isAnyVoiceReady && !isProcessing && !draft.isParsing,
                    onClick = { if (isRecording) onStopListening() else onStartListening() }
                ) {
                    Icon(
                        imageVector = if (isRecording) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        when {
                            isProcessing -> "Wait..."
                            isRecording -> "Stop"
                            else -> "Listen"
                        }
                    )
                }
            }

            // Show setup prompt only when neither Gemini nor local Whisper is ready
            if (!isAnyVoiceReady) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Set Up Voice Recognition",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Text(
                            text = when (modelStatus) {
                                is ModelStatus.Downloading -> "Downloading offline backup: ${modelStatus.currentFileLabel} (${modelStatus.progressPercent}%)"
                                is ModelStatus.Verifying -> "Verifying downloaded voice engine..."
                                else -> "Recommended: add your free Gemini API key in Settings for Gemini-level Egyptian Arabic accuracy & smart text processing. You can also download the offline Whisper backup."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        if (modelStatus is ModelStatus.Downloading) {
                            LinearProgressIndicator(
                                progress = { modelStatus.progressPercent / 100f },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Button(onClick = onOpenModelSetup) {
                            Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open Voice & Gemini Settings")
                        }
                    }
                }
            } else if (isGeminiReady) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isModelReady) {
                            "Gemini Hybrid Active • Offline Whisper ready as backup"
                        } else {
                            "Gemini Hybrid Active • Voice + smart text extraction"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            } else {
                // Language selector for standalone Whisper decoding
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(
                        "ar" to "عربي",
                        "auto" to "Auto (عربي / EN)",
                        "en" to "English"
                    ).forEach { (code, label) ->
                        FilterChip(
                            selected = draft.voiceLanguageMode == code,
                            enabled = !isRecording && !isProcessing,
                            onClick = { onVoiceLanguageChanged(code) },
                            label = { Text(label) }
                        )
                    }
                }
            }

            // Live voice capture banner with elapsed time & audio level meter
            when (val state = draft.speechState) {
                is SpeechCaptureState.Listening -> {
                    val mins = state.elapsedSeconds / 60
                    val secs = state.elapsedSeconds % 60
                    val timerText = String.format("%d:%02d", mins, secs)
                    val normalizedLevel = ((state.rmsDb + 60f) / 60f).coerceIn(0.03f, 1f)

                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Recording locally...",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = timerText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            LinearProgressIndicator(
                                progress = { normalizedLevel },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = "Speak now — tap Stop when finished (auto-stops after a pause)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
                is SpeechCaptureState.Processing -> {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Processing with ${state.engineName}...",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                fontWeight = FontWeight.SemiBold
                            )
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
                else -> {}
            }

            // Raw spoken/typed input with instant smart parse button
            OutlinedTextField(
                value = draft.rawInputText,
                onValueChange = onRawInputChanged,
                label = { Text("Spoken or typed command (Arabic / English)") },
                placeholder = { Text("e.g. فكرني أكلم أحمد بكرة الساعة 5 قبلها بربع ساعة") },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 3
            )

            OutlinedButton(
                onClick = onParseNow,
                enabled = !draft.isParsing && !isProcessing,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    when {
                        draft.isParsing -> "Processing smartly..."
                        isGeminiReady -> "Smart Extract with Gemini"
                        else -> "Extract Time & Clean Title Locally"
                    }
                )
            }

            // Clean formatted title
            OutlinedTextField(
                value = draft.title,
                onValueChange = onTitleChanged,
                label = { Text("Reminder Title") },
                supportingText = if (!draft.parsedByLabel.isNullOrBlank()) {
                    { Text(draft.parsedByLabel) }
                } else null,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )

            // Due time summary & quick presets
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.AccessTime,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (draft.dueAt != null) {
                                formatInstant(draft.dueAt)
                            } else {
                                "No time — quick notification"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (draft.isPastTimeRollover) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Time already passed today — scheduled for tomorrow.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = draft.dueAt == null,
                            onClick = { onDueAtChanged(null) },
                            label = { Text("No time") }
                        )
                        FilterChip(
                            selected = false,
                            onClick = { onDueAtChanged(Instant.now().plusSeconds(15 * 60L)) },
                            label = { Text("+15m") }
                        )
                        FilterChip(
                            selected = false,
                            onClick = { onDueAtChanged(Instant.now().plusSeconds(60 * 60L)) },
                            label = { Text("+1h") }
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                val tomorrow9am = ZonedDateTime.now(ZoneId.systemDefault())
                                    .plusDays(1)
                                    .with(LocalTime.of(9, 0))
                                    .toInstant()
                                onDueAtChanged(tomorrow9am)
                            },
                            label = { Text("Tomorrow 9 AM") }
                        )
                    }
                }
            }

            // Scheduled options: Advance alert & Recurrence
            if (draft.dueAt != null && draft.mode == ReminderMode.SCHEDULED) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Pre-alert before reminder", style = MaterialTheme.typography.labelLarge)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0, 5, 10, 15, 30, 60).forEach { mins ->
                            FilterChip(
                                selected = draft.advanceMinutes == mins,
                                onClick = { onAdvanceMinutesChanged(mins) },
                                label = { Text(if (mins == 0) "Off" else "${mins}m") }
                            )
                        }
                    }
                    if (draft.advanceSkippedBecausePast) {
                        Text(
                            text = "Pre-alert time is already in the past; only the main alarm will fire.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Repeat, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Repeat: ${formatRecurrence(draft.recurrence)}", style = MaterialTheme.typography.labelLarge)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val options = listOf(
                            RecurrenceRule.None to "None",
                            RecurrenceRule.Hourly to "Hourly",
                            RecurrenceRule.Daily to "Daily",
                            RecurrenceRule.Weekly(null) to "Weekly"
                        )
                        options.forEach { (rule, label) ->
                            FilterChip(
                                selected = draft.recurrence::class == rule::class,
                                onClick = { onRecurrenceChanged(rule) },
                                label = { Text(label) }
                            )
                        }
                    }
                }
            } else {
                // Untimed option: Pin ongoing quick notification
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.PushPin, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text("Pin as quick notification", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                "Keep visible in your notification shade until marked done",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(checked = draft.isPinnedNotification, onCheckedChange = onPinToggled)
                }
            }

            if (draft.errorMessage != null) {
                Text(
                    text = draft.errorMessage,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            Button(
                onClick = onSave,
                enabled = !draft.isSaving,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Text(if (draft.isSaving) "Saving..." else "Save Reminder")
            }
        }
    }
}
