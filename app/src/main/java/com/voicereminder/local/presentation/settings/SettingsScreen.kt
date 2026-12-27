package com.voicereminder.local.presentation.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voicereminder.local.domain.model.ModelStatus

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    onBack: () -> Unit,
    onGeminiToggle: (Boolean) -> Unit,
    onGeminiApiKeyChanged: (String) -> Unit,
    onGeminiModelSelected: (String) -> Unit,
    onTestGeminiConnection: () -> Unit,
    onTtsToggle: (Boolean) -> Unit,
    onTtsModelSelected: (String) -> Unit,
    onTtsVoiceSelected: (String) -> Unit,
    onPreviewTtsVoice: () -> Unit,
    onSelectDefaultAdvance: (Int) -> Unit,
    onDownloadModel: () -> Unit,
    onCancelDownload: () -> Unit,
    onDeleteModel: () -> Unit,
    onOpenExactAlarmSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onClearMessage: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.statusMessage) {
        val msg = uiState.statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            onClearMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Settings & AI Engines") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 0. Gemini Smart Mode (Hybrid)
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Gemini Smart Mode (Hybrid)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Gemini-level Egyptian Arabic STT & smart text processing. Falls back offline automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = uiState.geminiHybridEnabled,
                            onCheckedChange = onGeminiToggle
                        )
                    }

                    androidx.compose.material3.OutlinedTextField(
                        value = uiState.geminiApiKey,
                        onValueChange = onGeminiApiKeyChanged,
                        label = { Text("Your Gemini API Key (aistudio.google.com)") },
                        placeholder = { Text("AIza...") },
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("gemini-2.5-flash", "gemini-3.5-flash-lite", "gemini-3.8-flash").forEach { modelId ->
                            FilterChip(
                                selected = uiState.geminiModelId == modelId,
                                onClick = { onGeminiModelSelected(modelId) },
                                label = { Text(modelId) }
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onTestGeminiConnection,
                            enabled = !uiState.isTestingGemini && uiState.geminiApiKey.isNotBlank()
                        ) {
                            Text(if (uiState.isTestingGemini) "Testing..." else "Test API Key")
                        }
                        Text(
                            text = if (uiState.geminiHybridEnabled && uiState.geminiApiKey.isNotBlank()) {
                                "Stored locally on device"
                            } else {
                                "Free key at aistudio.google.com/apikey"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 0.5 Gemini 3.8 Voice Alerts (TTS)
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Spoken Reminders (Gemini 3.8 TTS)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Speaks alarms & reminder cards in natural Egyptian Arabic / English. Cached locally for offline playback.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = uiState.geminiTtsEnabled,
                            onCheckedChange = onTtsToggle
                        )
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "gemini-3.8-flash-lite-tts" to "Flash-Lite TTS (Fast)",
                            "gemini-3.8-flash-tts" to "Flash TTS (Studio)"
                        ).forEach { (id, label) ->
                            FilterChip(
                                selected = uiState.geminiTtsModelId == id,
                                onClick = { onTtsModelSelected(id) },
                                label = { Text(label) }
                            )
                        }
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Kore", "Puck", "Sulafat", "Zephyr", "Charon", "Aoede").forEach { voice ->
                            FilterChip(
                                selected = uiState.geminiTtsVoice == voice,
                                onClick = { onTtsVoiceSelected(voice) },
                                label = { Text(voice) }
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = onPreviewTtsVoice,
                        enabled = !uiState.isPreviewingTts
                    ) {
                        Text(if (uiState.isPreviewingTts) "Generating preview..." else "Preview Voice (مصري)")
                    }
                }
            }

            // 1. Offline Speech Model Manager (Automatic Fallback)
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Offline Backup Voice Model (Whisper)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = uiState.modelSpec.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "${uiState.modelSpec.description}\nAvailable internal storage: ${uiState.availableStorageMb} MB",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    when (val status = uiState.modelStatus) {
                        is ModelStatus.Ready -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Verified, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Ready (${status.sizeBytes / (1024 * 1024)} MB stored locally)",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            OutlinedButton(onClick = onDeleteModel) {
                                Icon(Icons.Default.Delete, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Remove Downloaded Model")
                            }
                        }
                        is ModelStatus.Downloading -> {
                            val downloadedMb = status.downloadedBytes / (1024L * 1024L)
                            val totalMb = status.totalBytes / (1024L * 1024L)
                            if (status.currentFileLabel.isNotBlank()) {
                                Text(
                                    text = status.currentFileLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Text(
                                text = "Downloading over Wi-Fi... $downloadedMb / $totalMb MB (${status.progressPercent}%)",
                                style = MaterialTheme.typography.labelLarge
                            )
                            LinearProgressIndicator(
                                progress = { status.progressPercent / 100f },
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedButton(onClick = onCancelDownload) {
                                Text("Cancel Download")
                            }
                        }
                        is ModelStatus.Verifying -> {
                            Text("Verifying model integrity...", style = MaterialTheme.typography.labelLarge)
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        is ModelStatus.Error -> {
                            Text(
                                text = status.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Button(onClick = onDownloadModel) {
                                Icon(Icons.Default.CloudDownload, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Retry One-Time Download")
                            }
                        }
                        else -> {
                            Text(
                                text = "Not downloaded yet. Download the complete Whisper bundle once over Wi-Fi — voice recognition will run 100% inside the app on any phone.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(onClick = onDownloadModel) {
                                Icon(Icons.Default.CloudDownload, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Download Once (~${uiState.modelSpec.expectedSizeBytes / (1024 * 1024)} MB)")
                            }
                        }
                    }
                }
            }

            // 2. Default Pre-Alert Minutes
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Default Pre-Alert Lead Time",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Applied automatically to scheduled reminders when you don't specify a custom pre-alert.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0, 5, 10, 15, 30, 60).forEach { mins ->
                            FilterChip(
                                selected = uiState.defaultAdvanceMinutes == mins,
                                onClick = { onSelectDefaultAdvance(mins) },
                                label = { Text(if (mins == 0) "Off" else "$mins min") }
                            )
                        }
                    }
                }
            }

            // 3. System Reliability: Exact Alarms & OEM Battery Optimization
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Alarm Reliability & Battery",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Exact Alarms (Android 12+)", fontWeight = FontWeight.Medium)
                            Text(
                                text = if (uiState.canScheduleExactAlarms) "Granted — exact timing active" else "Not granted — using inexact fallback",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!uiState.canScheduleExactAlarms) {
                            OutlinedButton(onClick = onOpenExactAlarmSettings) { Text("Grant") }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Battery Optimization", fontWeight = FontWeight.Medium)
                            Text(
                                text = if (uiState.isIgnoringBatteryOptimizations) {
                                    "Unrestricted — protected from Doze/MIUI/OneUI kills"
                                } else {
                                    "Optimized — tap Exempt for reliable alarms"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!uiState.isIgnoringBatteryOptimizations) {
                            OutlinedButton(onClick = onOpenBatterySettings) {
                                Icon(Icons.Default.BatteryChargingFull, contentDescription = null)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Exempt")
                            }
                        }
                    }
                }
            }

            // 4. Local Engine Diagnostics
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("Local Runtime Engines (Zero Cloud APIs)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Text("STT: ${uiState.activeSpeechEngineName}", style = MaterialTheme.typography.bodySmall)
                    Text("NLP: ${uiState.activeParserName}", style = MaterialTheme.typography.bodySmall)
                    Spacer(modifier = Modifier.height(2.dp))
                    Text("Version: ${com.voicereminder.local.BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
