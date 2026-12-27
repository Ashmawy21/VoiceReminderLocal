package com.voicereminder.local.platform.alarm

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.voicereminder.local.R
import com.voicereminder.local.domain.adapter.AlarmSchedulerAdapter
import com.voicereminder.local.domain.model.AlarmScheduleOutcome
import com.voicereminder.local.domain.model.Reminder
import com.voicereminder.local.domain.result.AppResult
import com.voicereminder.local.domain.result.ReminderError
import com.voicereminder.local.platform.receiver.ReminderActionReceiver
import com.voicereminder.local.platform.receiver.ReminderAlarmReceiver
import com.voicereminder.local.presentation.MainActivity
import java.time.Instant

/**
 * Adapter Pattern wrapping Android's [AlarmManager] and [NotificationManager].
 *
 * Reliability guarantees:
 * - Uses `setExactAndAllowWhileIdle` for Doze resilience, and falls back gracefully
 *   to `setAndAllowWhileIdle` without crashing if `SCHEDULE_EXACT_ALARM` is denied on Android 12+.
 * - Uses deterministic distinct request codes for `MAIN` and `ADVANCE` intents so
 *   delete/complete always cancels both cleanly.
 * - Skips advance pre-alert cleanly if `dueAt - advanceMinutes <= now`.
 */
class AndroidAlarmSchedulerAdapter(
    private val context: Context
) : AlarmSchedulerAdapter {

    private val alarmManager: AlarmManager =
        context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private val notificationManager: NotificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        ensureNotificationChannels()
    }

    fun ensureNotificationChannels() {
        val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val scheduledChannel = NotificationChannel(
            CHANNEL_SCHEDULED_ALARMS,
            "Scheduled Reminders",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "High-priority alerts for scheduled voice reminders and pre-alerts"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 350, 200, 350)
            setSound(alarmSound, audioAttributes)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
        }

        val untimedChannel = NotificationChannel(
            CHANNEL_UNTIMED_PINNED,
            "Quick Notes & Pinned Reminders",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Quiet, ongoing quick-note reminders without a fixed clock time"
            setShowBadge(false)
            enableVibration(false)
        }

        notificationManager.createNotificationChannel(scheduledChannel)
        notificationManager.createNotificationChannel(untimedChannel)
    }

    override fun canScheduleExactAlarms(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
    }

    override fun scheduleReminder(reminder: Reminder): AppResult<AlarmScheduleOutcome> {
        val dueAt = reminder.dueAt
            ?: return AppResult.Success(
                AlarmScheduleOutcome(
                    mainScheduled = false,
                    advanceScheduled = false,
                    usedExactAlarm = false,
                    advanceSkippedBecausePast = false
                )
            )

        return try {
            cancelReminder(reminder.id)
            val now = Instant.now()
            val canExact = canScheduleExactAlarms()
            var mainScheduled = false
            var advanceScheduled = false
            var advanceSkippedBecausePast = false

            if (dueAt.isAfter(now)) {
                val mainPi = buildAlarmPendingIntent(
                    reminderId = reminder.id,
                    title = reminder.title,
                    isAdvance = false,
                    advanceMinutes = reminder.advanceMinutes
                )
                scheduleAtMillis(dueAt.toEpochMilli(), mainPi, canExact)
                mainScheduled = true
            }

            val advanceAt = reminder.advanceAlertAt
            if (advanceAt != null && reminder.advanceMinutes > 0) {
                if (advanceAt.isAfter(now)) {
                    val advancePi = buildAlarmPendingIntent(
                        reminderId = reminder.id,
                        title = reminder.title,
                        isAdvance = true,
                        advanceMinutes = reminder.advanceMinutes
                    )
                    scheduleAtMillis(advanceAt.toEpochMilli(), advancePi, canExact)
                    advanceScheduled = true
                } else {
                    advanceSkippedBecausePast = true
                }
            }

            AppResult.Success(
                AlarmScheduleOutcome(
                    mainScheduled = mainScheduled,
                    advanceScheduled = advanceScheduled,
                    usedExactAlarm = canExact,
                    advanceSkippedBecausePast = advanceSkippedBecausePast
                )
            )
        } catch (e: SecurityException) {
            // Defensive fallback if exact alarm permission was revoked mid-flight
            runCatching {
                val mainPi = buildAlarmPendingIntent(
                    reminderId = reminder.id,
                    title = reminder.title,
                    isAdvance = false,
                    advanceMinutes = reminder.advanceMinutes
                )
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, dueAt.toEpochMilli(), mainPi)
            }
            AppResult.Success(
                AlarmScheduleOutcome(
                    mainScheduled = true,
                    advanceScheduled = false,
                    usedExactAlarm = false,
                    advanceSkippedBecausePast = false
                )
            )
        } catch (e: Exception) {
            AppResult.Failure(ReminderError.AlarmSchedulingError(e.message ?: "Failed to schedule alarm", e))
        }
    }

    override fun cancelReminder(reminderId: Long) {
        val mainPi = buildAlarmPendingIntent(reminderId, "", isAdvance = false, advanceMinutes = 0)
        val advancePi = buildAlarmPendingIntent(reminderId, "", isAdvance = true, advanceMinutes = 0)
        alarmManager.cancel(mainPi)
        alarmManager.cancel(advancePi)
        mainPi.cancel()
        advancePi.cancel()
        NotificationManagerCompat.from(context).cancel(notificationIdMain(reminderId))
        NotificationManagerCompat.from(context).cancel(notificationIdAdvance(reminderId))
    }

    override fun showUntimedNotification(reminder: Reminder) {
        if (!hasNotificationPermission()) return
        ensureNotificationChannels()

        val openAppIntent = PendingIntent.getActivity(
            context,
            reminder.id.toInt(),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val donePi = buildActionPendingIntent(
            reminderId = reminder.id,
            action = ReminderActionReceiver.ACTION_MARK_DONE,
            requestCodeOffset = 100
        )
        val unpinPi = buildActionPendingIntent(
            reminderId = reminder.id,
            action = ReminderActionReceiver.ACTION_UNPIN,
            requestCodeOffset = 200
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_UNTIMED_PINNED)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(reminder.title)
            .setContentText("Quick reminder (no time set)")
            .setOngoing(true)
            .setAutoCancel(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent)
            .addAction(0, "Done", donePi)
            .addAction(0, "Unpin", unpinPi)
            .build()

        NotificationManagerCompat.from(context).notify(notificationIdUntimed(reminder.id), notification)
    }

    override fun cancelUntimedNotification(reminderId: Long) {
        NotificationManagerCompat.from(context).cancel(notificationIdUntimed(reminderId))
    }

    fun postFiredReminderNotification(
        reminderId: Long,
        title: String,
        isAdvance: Boolean,
        advanceMinutes: Int
    ) {
        if (!hasNotificationPermission()) return
        ensureNotificationChannels()

        val openAppIntent = PendingIntent.getActivity(
            context,
            reminderId.toInt(),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val donePi = buildActionPendingIntent(reminderId, ReminderActionReceiver.ACTION_MARK_DONE, 300)
        val snooze10Pi = buildActionPendingIntent(reminderId, ReminderActionReceiver.ACTION_SNOOZE_10M, 400)
        val snooze30Pi = buildActionPendingIntent(reminderId, ReminderActionReceiver.ACTION_SNOOZE_30M, 500)

        val headerText = if (isAdvance) {
            "Upcoming in $advanceMinutes min"
        } else {
            "Reminder"
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_SCHEDULED_ALARMS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(headerText)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent)
            .addAction(0, "Done", donePi)
            .addAction(0, "Snooze 10m", snooze10Pi)
            .addAction(0, "Snooze 30m", snooze30Pi)
            .build()

        val notifId = if (isAdvance) notificationIdAdvance(reminderId) else notificationIdMain(reminderId)
        NotificationManagerCompat.from(context).notify(notifId, notification)
    }

    private fun scheduleAtMillis(triggerAtMillis: Long, pendingIntent: PendingIntent, exact: Boolean) {
        if (exact) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
        }
    }

    private fun buildAlarmPendingIntent(
        reminderId: Long,
        title: String,
        isAdvance: Boolean,
        advanceMinutes: Int
    ): PendingIntent {
        val intent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            putExtra(EXTRA_REMINDER_ID, reminderId)
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_IS_ADVANCE, isAdvance)
            putExtra(EXTRA_ADVANCE_MINUTES, advanceMinutes)
        }
        val requestCode = if (isAdvance) {
            (reminderId * 2L + 1L).toInt()
        } else {
            (reminderId * 2L).toInt()
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildActionPendingIntent(
        reminderId: Long,
        action: String,
        requestCodeOffset: Int
    ): PendingIntent {
        val intent = Intent(context, ReminderActionReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_REMINDER_ID, reminderId)
        }
        val requestCode = (reminderId.toInt() * 1000) + requestCodeOffset
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    companion object {
        const val CHANNEL_SCHEDULED_ALARMS = "voice_reminder_scheduled_v1"
        const val CHANNEL_UNTIMED_PINNED = "voice_reminder_untimed_pinned_v1"

        const val EXTRA_REMINDER_ID = "extra_reminder_id"
        const val EXTRA_TITLE = "extra_reminder_title"
        const val EXTRA_IS_ADVANCE = "extra_is_advance"
        const val EXTRA_ADVANCE_MINUTES = "extra_advance_minutes"

        fun notificationIdMain(reminderId: Long): Int = (10_000 + (reminderId % 100_000) * 3).toInt()
        fun notificationIdAdvance(reminderId: Long): Int = (10_001 + (reminderId % 100_000) * 3).toInt()
        fun notificationIdUntimed(reminderId: Long): Int = (10_002 + (reminderId % 100_000) * 3).toInt()
    }
}
