package com.voicereminder.local.platform.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.voicereminder.local.VoiceReminderApp
import com.voicereminder.local.platform.alarm.AndroidAlarmSchedulerAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Fires scheduled reminder and advance pre-alert notifications.
 */
class ReminderAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reminderId = intent.getLongExtra(AndroidAlarmSchedulerAdapter.EXTRA_REMINDER_ID, -1L)
        if (reminderId <= 0L) return

        val fallbackTitle = intent.getStringExtra(AndroidAlarmSchedulerAdapter.EXTRA_TITLE).orEmpty()
        val isAdvance = intent.getBooleanExtra(AndroidAlarmSchedulerAdapter.EXTRA_IS_ADVANCE, false)
        val advanceMinutes = intent.getIntExtra(AndroidAlarmSchedulerAdapter.EXTRA_ADVANCE_MINUTES, 0)

        val pendingResult = goAsync()
        val app = context.applicationContext as? VoiceReminderApp
        if (app == null) {
            pendingResult.finish()
            return
        }

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val reminder = app.container.reminderRepository.getById(reminderId).getOrNull()
                if (reminder != null && !reminder.isCompleted) {
                    app.container.androidAlarmSchedulerAdapter.postFiredReminderNotification(
                        reminderId = reminder.id,
                        title = reminder.title,
                        isAdvance = isAdvance,
                        advanceMinutes = advanceMinutes
                    )
                    app.container.geminiTtsAudioManager.playAlarmAnnouncement(
                        title = reminder.title,
                        isAdvance = isAdvance,
                        advanceMinutes = advanceMinutes
                    )
                } else if (reminder == null && fallbackTitle.isNotBlank()) {
                    app.container.androidAlarmSchedulerAdapter.postFiredReminderNotification(
                        reminderId = reminderId,
                        title = fallbackTitle,
                        isAdvance = isAdvance,
                        advanceMinutes = advanceMinutes
                    )
                    app.container.geminiTtsAudioManager.playAlarmAnnouncement(
                        title = fallbackTitle,
                        isAdvance = isAdvance,
                        advanceMinutes = advanceMinutes
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}

/**
 * Handles Done, Snooze, and Unpin buttons directly from the Android notification shade.
 */
class ReminderActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reminderId = intent.getLongExtra(AndroidAlarmSchedulerAdapter.EXTRA_REMINDER_ID, -1L)
        if (reminderId <= 0L) return

        val app = context.applicationContext as? VoiceReminderApp ?: return
        val pendingResult = goAsync()

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    ACTION_MARK_DONE -> app.container.completeReminderUseCase(reminderId)
                    ACTION_SNOOZE_10M -> app.container.snoozeReminderUseCase(reminderId, 10)
                    ACTION_SNOOZE_30M -> app.container.snoozeReminderUseCase(reminderId, 30)
                    ACTION_SNOOZE_60M -> app.container.snoozeReminderUseCase(reminderId, 60)
                    ACTION_UNPIN -> app.container.togglePinNotificationUseCase(reminderId, false)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_MARK_DONE = "com.voicereminder.local.action.MARK_DONE"
        const val ACTION_SNOOZE_10M = "com.voicereminder.local.action.SNOOZE_10M"
        const val ACTION_SNOOZE_30M = "com.voicereminder.local.action.SNOOZE_30M"
        const val ACTION_SNOOZE_60M = "com.voicereminder.local.action.SNOOZE_60M"
        const val ACTION_UNPIN = "com.voicereminder.local.action.UNPIN"
    }
}

/**
 * Automatically reschedules all active future alarms on reboot, time change,
 * timezone change, or exact-alarm permission state change.
 */
class SystemRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val validActions = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
        )
        if (intent.action !in validActions) return

        val app = context.applicationContext as? VoiceReminderApp ?: return
        val pendingResult = goAsync()

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                app.container.rescheduleAllAlarmsUseCase()
            } finally {
                pendingResult.finish()
            }
        }
    }
}
