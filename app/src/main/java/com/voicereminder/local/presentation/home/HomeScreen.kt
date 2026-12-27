package com.voicereminder.local.presentation.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.voicereminder.local.domain.model.ModelStatus
import com.voicereminder.local.domain.model.RecurrenceRule
import com.voicereminder.local.domain.model.Reminder
import com.voicereminder.local.domain.model.ReminderMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    uiState: HomeUiState,
    onSelectTab: (HomeTab) -> Unit,
    onOpenSettings: () -> Unit,
    onMicClick: () -> Unit,
    onManualEntryClick: () -> Unit,
    onCompleteReminder: (Long) -> Unit,
    onDeleteReminder: (Long) -> Unit,
    onSnoozeReminder: (Long, Int) -> Unit,
    onTogglePin: (Long, Boolean) -> Unit,
    onSpeakReminder: (Reminder) -> Unit,
    onEditReminder: (Reminder) -> Unit,
    onOpenBatterySettings: () -> Unit,
    onDismissBatteryBanner: () -> Unit,
    onClearSnackbar: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            onClearSnackbar()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "VoiceReminder Local",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        OfflineStatusBadge(
                            isGeminiReady = uiState.isGeminiReady,
                            modelStatus = uiState.modelStatus,
                            onClick = onOpenSettings
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                }
            )
        },
        floatingActionButton = {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SmallFloatingActionButton(
                    onClick = onManualEntryClick,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                ) {
                    Icon(Icons.Default.Keyboard, contentDescription = "Type reminder")
                }
                ExtendedFloatingActionButton(
                    onClick = onMicClick,
                    icon = { Icon(Icons.Default.Mic, contentDescription = "Voice reminder") },
                    text = { Text("Speak") },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            if (uiState.showBatteryBanner) {
                BatteryOptimizationBanner(
                    onFixClick = onOpenBatterySettings,
                    onDismiss = onDismissBatteryBanner
                )
            }

            TabRow(selectedTabIndex = uiState.selectedTab.ordinal) {
                HomeTab.entries.forEach { tab ->
                    val count = when (tab) {
                        HomeTab.SCHEDULED -> uiState.scheduledReminders.size
                        HomeTab.UNTIMED -> uiState.untimedReminders.size
                        HomeTab.COMPLETED -> uiState.completedReminders.size
                    }
                    Tab(
                        selected = uiState.selectedTab == tab,
                        onClick = { onSelectTab(tab) },
                        text = {
                            Text(
                                text = "${tab.label} ($count)",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }

            val items = when (uiState.selectedTab) {
                HomeTab.SCHEDULED -> uiState.scheduledReminders
                HomeTab.UNTIMED -> uiState.untimedReminders
                HomeTab.COMPLETED -> uiState.completedReminders
            }

            if (items.isEmpty()) {
                EmptyRemindersState(tab = uiState.selectedTab)
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 12.dp,
                        bottom = 120.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(items, key = { it.id }) { reminder ->
                        ReminderCard(
                            reminder = reminder,
                            onComplete = { onCompleteReminder(reminder.id) },
                            onDelete = { onDeleteReminder(reminder.id) },
                            onSnooze = { mins -> onSnoozeReminder(reminder.id, mins) },
                            onTogglePin = { pin -> onTogglePin(reminder.id, pin) },
                            onSpeak = { onSpeakReminder(reminder) },
                            onEdit = { onEditReminder(reminder) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OfflineStatusBadge(
    isGeminiReady: Boolean,
    modelStatus: ModelStatus,
    onClick: () -> Unit
) {
    val (label, dotColor) = when {
        isGeminiReady && modelStatus is ModelStatus.Ready -> "Gemini Hybrid • Offline Whisper Backup Ready" to MaterialTheme.colorScheme.primary
        isGeminiReady -> "Gemini Hybrid Active • Local Alarms & DB" to MaterialTheme.colorScheme.primary
        modelStatus is ModelStatus.Ready -> "100% Offline • Whisper Turbo Ready" to MaterialTheme.colorScheme.primary
        modelStatus is ModelStatus.Downloading -> "Downloading Voice Engine (${modelStatus.progressPercent}%)..." to MaterialTheme.colorScheme.tertiary
        modelStatus is ModelStatus.Verifying -> "Verifying Built-in Voice Engine..." to MaterialTheme.colorScheme.tertiary
        else -> "Tap to Add Gemini Key or Offline Model" to MaterialTheme.colorScheme.tertiary
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun BatteryOptimizationBanner(
    onFixClick: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Default.BatteryAlert,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Keep Alarms Reliable",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Disable battery optimization so reminders fire on time in Doze mode (MIUI/OneUI).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }
            TextButton(onClick = onFixClick) {
                Text("Allow")
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "Dismiss",
                    tint = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReminderCard(
    reminder: Reminder,
    onComplete: () -> Unit,
    onDelete: () -> Unit,
    onSnooze: (Int) -> Unit,
    onTogglePin: (Boolean) -> Unit,
    onSpeak: () -> Unit,
    onEdit: () -> Unit
) {
    var snoozeMenuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = reminder.title,
                    style = MaterialTheme.typography.titleMedium,
                    textDecoration = if (reminder.isCompleted) TextDecoration.LineThrough else TextDecoration.None,
                    modifier = Modifier.weight(1f)
                )
                if (!reminder.isCompleted) {
                    IconButton(onClick = onComplete, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.Default.CheckCircle,
                            contentDescription = "Mark Done",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val dueAt = reminder.dueAt
                if (reminder.mode == ReminderMode.SCHEDULED && dueAt != null) {
                    InfoBadge(
                        icon = Icons.Default.AccessTime,
                        text = formatInstant(dueAt)
                    )
                    if (reminder.advanceMinutes > 0) {
                        InfoBadge(
                            icon = Icons.Default.NotificationsActive,
                            text = "${reminder.advanceMinutes}m before"
                        )
                    }
                    if (reminder.recurrence != RecurrenceRule.None) {
                        InfoBadge(
                            icon = Icons.Default.Repeat,
                            text = formatRecurrence(reminder.recurrence)
                        )
                    }
                } else {
                    InfoBadge(
                        icon = Icons.Default.PushPin,
                        text = if (reminder.isPinnedNotification) "Pinned notification" else "Quick note (no time)"
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!reminder.isCompleted && reminder.mode == ReminderMode.SCHEDULED) {
                    Box {
                        AssistChip(
                            onClick = { snoozeMenuExpanded = true },
                            label = { Text("Snooze") },
                            leadingIcon = {
                                Icon(Icons.Default.Snooze, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        )
                        DropdownMenu(
                            expanded = snoozeMenuExpanded,
                            onDismissRequest = { snoozeMenuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("+10 minutes") },
                                onClick = { snoozeMenuExpanded = false; onSnooze(10) }
                            )
                            DropdownMenuItem(
                                text = { Text("+30 minutes") },
                                onClick = { snoozeMenuExpanded = false; onSnooze(30) }
                            )
                            DropdownMenuItem(
                                text = { Text("+1 hour") },
                                onClick = { snoozeMenuExpanded = false; onSnooze(60) }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                }

                if (!reminder.isCompleted && reminder.mode == ReminderMode.UNTIMED_NOTE) {
                    AssistChip(
                        onClick = { onTogglePin(!reminder.isPinnedNotification) },
                        label = { Text(if (reminder.isPinnedNotification) "Unpin" else "Pin") },
                        leadingIcon = {
                            Icon(Icons.Default.PushPin, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    AssistChip(
                        onClick = onEdit,
                        label = { Text("Add Time") },
                        leadingIcon = {
                            Icon(Icons.Default.AccessTime, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }

                IconButton(onClick = onSpeak, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Default.NotificationsActive,
                        contentDescription = "Read aloud",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                if (!reminder.isCompleted) {
                    IconButton(onClick = onEdit, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit", modifier = Modifier.size(18.dp))
                    }
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = "Delete",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun InfoBadge(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun EmptyRemindersState(tab: HomeTab) {
    val (title, subtitle) = when (tab) {
        HomeTab.SCHEDULED -> "No scheduled reminders yet" to "Tap Speak and say e.g. \"فكرني أكلم أحمد بكرة الساعة 5 بالليل قبلها بربع ساعة\""
        HomeTab.UNTIMED -> "No quick notes yet" to "Speak a reminder without a time — it stays cleanly here with an optional pinned notification."
        HomeTab.COMPLETED -> "No completed reminders" to "Completed reminders will appear here."
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

fun formatInstant(instant: Instant): String {
    val zdt = instant.atZone(ZoneId.systemDefault())
    val formatter = DateTimeFormatter.ofPattern("EEE, d MMM • h:mm a", Locale.getDefault())
    return zdt.format(formatter)
}

fun formatRecurrence(rule: RecurrenceRule): String = when (rule) {
    RecurrenceRule.None -> "No repeat"
    RecurrenceRule.Hourly -> "Every hour"
    RecurrenceRule.Daily -> "Daily"
    is RecurrenceRule.Weekly -> {
        val dow = rule.dayOfWeek
        if (dow != null) {
            "Weekly (${dow.name.lowercase().replaceFirstChar { it.uppercase() }})"
        } else {
            "Weekly"
        }
    }
}
