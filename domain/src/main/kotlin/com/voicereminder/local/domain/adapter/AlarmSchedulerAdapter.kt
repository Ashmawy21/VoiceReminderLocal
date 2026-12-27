package com.voicereminder.local.domain.adapter

import com.voicereminder.local.domain.model.AlarmScheduleOutcome
import com.voicereminder.local.domain.model.Reminder
import com.voicereminder.local.domain.result.AppResult

/**
 * Adapter Pattern abstracting Android AlarmManager & NotificationManager from the pure domain layer.
 */
interface AlarmSchedulerAdapter {
    fun canScheduleExactAlarms(): Boolean
    fun scheduleReminder(reminder: Reminder): AppResult<AlarmScheduleOutcome>
    fun cancelReminder(reminderId: Long)
    fun showUntimedNotification(reminder: Reminder)
    fun cancelUntimedNotification(reminderId: Long)
}
