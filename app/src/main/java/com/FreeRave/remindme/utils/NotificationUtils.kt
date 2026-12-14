package com.FreeRave.remindme.utils

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.util.Log
import com.FreeRave.remindme.MainActivity
import com.FreeRave.remindme.R
import com.FreeRave.remindme.data.UserPreferencesRepository
import com.FreeRave.remindme.model.Reminder
import com.FreeRave.remindme.model.hasScheduledTime
import com.FreeRave.remindme.reminders.*
import com.FreeRave.remindme.widget.UpcomingRemindersWidgetProvider
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.flow.first

object NotificationUtils {
    const val CHANNEL_ID = "reminder_alarm_channel" // Retained for existing system channel preferences.
    const val CHANNEL_NAME = "Reminder Alarms"
    const val SNOOZE_STATUS_CHANNEL_ID = "reminder_snooze_status_v1"
    const val REMINDER_ID_STRING_KEY = "reminder_id_string_key"
    const val EXTRA_SNOOZE_MINUTES = "extra_snooze_minutes"
    const val ACTION_SHOW_ALARM = "com.FreeRave.remindmeapp.ACTION_SHOW_ALARM"
    const val ACTION_STOP_ALARM = "com.FreeRave.remindmeapp.ACTION_STOP_ALARM"
    const val ACTION_SNOOZE_ALARM = "com.FreeRave.remindmeapp.ACTION_SNOOZE_ALARM"
    const val ACTION_CANCEL_SNOOZE = "com.FreeRave.remindmeapp.ACTION_CANCEL_SNOOZE"
    internal const val TRIGGER_KEY = "scheduled_trigger"
    internal val alarmLock = Any()

    fun createNotificationChannel(context: Context, soundResourceName: String, vibrationEnabled: Boolean): String {
        val manager = context.getSystemService(NotificationManager::class.java)
        val sound = normalizedSound(context, soundResourceName)
        val id = reminderChannelId(sound, vibrationEnabled)
        // Preserve a user's explicit block of the old reminder channel during migration.
        if (manager.getNotificationChannel(id) == null &&
            manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE
        ) {
            return CHANNEL_ID
        }
        val channel = NotificationChannel(id, CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Scheduled reminders"
            setSound(
                soundUri(context, sound),
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .build()
            )
            enableVibration(vibrationEnabled)
            if (vibrationEnabled) vibrationPattern = longArrayOf(0, 500, 250, 500)
        }
        // Recreating the same ID leaves system/user choices intact. Never delete channels to reset them.
        manager.createNotificationChannel(channel)
        return id
    }

    fun ensureSnoozeStatusChannel(context: Context): String {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            SNOOZE_STATUS_CHANNEL_ID,
            context.getString(R.string.reminder_snooze_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.reminder_snooze_channel_desc)
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
        return SNOOZE_STATUS_CHANNEL_ID
    }

    fun canSchedulePrecisely(context: Context): Boolean = Build.VERSION.SDK_INT < 31 ||
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun blockedChannel(context: Context, sound: String, vibration: Boolean): String? {
        val manager = context.getSystemService(NotificationManager::class.java)
        val id = reminderChannelId(normalizedSound(context, sound), vibration)
        val channel = manager.getNotificationChannel(id) ?: manager.getNotificationChannel(CHANNEL_ID)
        return channel?.takeIf { it.importance == NotificationManager.IMPORTANCE_NONE }?.id
    }

    fun notificationsAllowed(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    /**
     * Ensures a location-only reminder has a local record so tapping Snooze on its location
     * notification can schedule a snoozed alarm without breaking reconciliation.
     */
    fun prepareSnoozeTarget(
        context: Context,
        reminder: Reminder,
        snoozeMinutes: Int,
        soundResourceName: String
    ) = synchronized(alarmLock) {
        if (reminder.id.isBlank() || reminder.userId.isBlank()) return@synchronized
        val store = ReminderAlarmStore(context)
        val existing = store.get(reminder.id)
        val clampedSnooze = snoozeMinutes.coerceIn(1, MAX_SNOOZE_MINUTES)
        val sound = normalizedSound(context, soundResourceName)
        if (existing != null && existing.reminder.userId == reminder.userId) {
            store.put(existing.copy(reminder = reminder, snoozeMinutes = clampedSnooze, sound = sound))
        } else {
            store.put(
                ReminderAlarm(
                    reminder = reminder,
                    triggerAt = Reminder.NO_SCHEDULED_TIME,
                    snoozeMinutes = clampedSnooze,
                    sound = sound,
                    delivered = true
                )
            )
        }
    }

    fun scheduleNotification(
        context: Context,
        reminder: Reminder,
        snoozeMinutes: Int,
        soundResourceName: String,
        allowDueNow: Boolean = false
    ) = synchronized(alarmLock) {
        if (reminder.id.isBlank() || reminder.userId.isBlank()) return@synchronized
        val store = ReminderAlarmStore(context)
        val now = System.currentTimeMillis()
        if (!reminder.hasScheduledTime) {
            val existing = store.get(reminder.id)
            if (existing != null) {
                if (existing.reminder.userId == reminder.userId && existing.hasPendingSnooze(now)) {
                    // Preserve active snooze on a location-only reminder while refreshing title/description.
                    val updated = existing.copy(
                        reminder = reminder,
                        snoozeMinutes = snoozeMinutes.coerceIn(1, MAX_SNOOZE_MINUTES),
                        sound = normalizedSound(context, soundResourceName)
                    )
                    store.put(updated)
                    updated.nextWakeAt(now)?.let { arm(context, updated, it) }
                } else {
                    cancelNotification(context, reminder.id)
                }
            }
            return@synchronized
        }
        val previous = store.get(reminder.id)
        val retained = previous?.takeIf { it.sameTiming(reminder) }
        val recentUndelivered = retained?.let {
            shouldCatchUpMissedAlarm(it.triggerAt, it.delivered, reminder.isRecurring, now)
        } == true
        val preserved = retained?.takeIf {
            it.triggerAt > now || it.delivered && !reminder.isRecurring || recentUndelivered
        }
        val trigger = preserved?.triggerAt ?: initialReminderTrigger(
            reminder.reminderTime,
            reminder.recurrenceIntervalMillis.takeIf { reminder.isRecurring },
            reminder.recurrenceEndTime,
            now,
            allowDueNow
        ) ?: reminder.reminderTime

        // Preserve any active snooze when the user didn't reschedule the reminder's time.
        val preservedSnoozedUntil = retained?.snoozedUntil?.takeIf {
            it > now || shouldCatchUpMissedSnooze(it, now)
        }
        val preservedSnoozeCount = if (preservedSnoozedUntil != null) retained.snoozeCount else 0
        if (retained != null && previous.isSnoozed && preservedSnoozedUntil == null) {
            dismissSnoozeStatus(context, reminder.id)
        } else if (previous != null && retained == null && previous.isSnoozed) {
            dismissSnoozeStatus(context, reminder.id)
        }

        val record = ReminderAlarm(
            reminder = reminder,
            triggerAt = trigger,
            snoozeMinutes = snoozeMinutes.coerceIn(1, MAX_SNOOZE_MINUTES),
            sound = normalizedSound(context, soundResourceName),
            delivered = retained?.delivered == true && preserved != null,
            lastDeliveryDelayMillis = retained?.lastDeliveryDelayMillis,
            snoozedUntil = preservedSnoozedUntil,
            snoozeCount = preservedSnoozeCount
        )
        store.put(record)
        val wakeAt = record.nextWakeAt(now)
        if (wakeAt != null) arm(context, record, wakeAt)
        else cancelPendingAlarm(context, reminder.id)
    }

    /**
     * Snoozes any reminder (one-time, recurring, or location-only) directly from the app UI,
     * keeping recurring schedules intact while setting an independent snooze wake time.
     */
    fun snoozeReminderNow(
        context: Context,
        reminder: Reminder,
        minutes: Int,
        soundResourceName: String
    ): Long? {
        if (reminder.id.isBlank() || reminder.userId.isBlank()) return null
        val wakeAt = synchronized(alarmLock) {
            if (currentUserId() != reminder.userId) return@synchronized null
            val store = ReminderAlarmStore(context)
            val now = System.currentTimeMillis()
            val clampedMinutes = minutes.coerceIn(1, MAX_SNOOZE_MINUTES)
            val sound = normalizedSound(context, soundResourceName)
            val snoozedUntil = computeSnoozeWakeTime(now, clampedMinutes)
            val existing = store.get(reminder.id)?.takeIf { it.reminder.userId == reminder.userId }
            val updated = if (existing != null) {
                existing.copy(
                    reminder = reminder,
                    snoozeMinutes = clampedMinutes,
                    sound = sound,
                    snoozedUntil = snoozedUntil,
                    snoozeCount = (existing.snoozeCount + 1).coerceAtMost(MAX_SNOOZE_COUNT)
                )
            } else {
                val scheduledTrigger = if (reminder.hasScheduledTime) {
                    nextReminderOccurrence(
                        reminder.reminderTime,
                        reminder.recurrenceIntervalMillis.takeIf { reminder.isRecurring },
                        reminder.recurrenceEndTime,
                        now
                    ) ?: reminder.reminderTime
                } else {
                    Reminder.NO_SCHEDULED_TIME
                }
                ReminderAlarm(
                    reminder = reminder,
                    triggerAt = scheduledTrigger,
                    snoozeMinutes = clampedMinutes,
                    sound = sound,
                    delivered = !reminder.hasScheduledTime || scheduledTrigger <= now,
                    snoozedUntil = snoozedUntil,
                    snoozeCount = 1
                )
            }
            dismiss(context, reminder.id)
            LocationBasedNotificationUtils.dismiss(context, reminder.id)
            store.put(updated)
            updated.nextWakeAt(now)?.let { arm(context, updated, it) }
            snoozedUntil
        }
        if (wakeAt != null) {
            try { UpcomingRemindersWidgetProvider.refreshAll(context) } catch (_: Exception) { }
        }
        return wakeAt
    }

    /** Cancels only the active snooze while keeping any future scheduled/recurring alarm intact. */
    fun cancelSnooze(context: Context, reminderId: String): Boolean {
        val changed = synchronized(alarmLock) {
            val store = ReminderAlarmStore(context)
            val record = store.get(reminderId)
            dismissSnoozeStatus(context, reminderId)
            if (record == null || record.reminder.userId != currentUserId()) return@synchronized false
            if (!record.isSnoozed) return@synchronized false
            val now = System.currentTimeMillis()
            val cleared = record.copy(snoozedUntil = null, snoozeCount = 0)
            if (!cleared.reminder.hasScheduledTime) {
                cancelPendingAlarm(context, reminderId)
                store.remove(reminderId)
            } else {
                store.put(cleared)
                val nextWake = cleared.nextWakeAt(now)
                if (nextWake != null) arm(context, cleared, nextWake)
                else cancelPendingAlarm(context, reminderId)
            }
            true
        }
        if (changed) {
            try { UpcomingRemindersWidgetProvider.refreshAll(context) } catch (_: Exception) { }
        }
        return changed
    }

    internal fun arm(context: Context, record: ReminderAlarm) {
        val wakeAt = record.nextWakeAt(System.currentTimeMillis()) ?: record.triggerAt
        arm(context, record, wakeAt)
    }

    internal fun arm(context: Context, record: ReminderAlarm, wakeAt: Long) {
        if (wakeAt <= 0L) return
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        val intent = alarmIntent(context, record.reminder.id, ACTION_SHOW_ALARM).putExtra(TRIGGER_KEY, wakeAt)
        val pending = PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            if (canSchedulePrecisely(context)) {
                val show = PendingIntent.getActivity(
                    context,
                    0,
                    Intent(context, MainActivity::class.java).apply {
                        data = Uri.Builder().scheme("dotreminder").authority("upcoming-alarm")
                            .appendPath(record.reminder.id).build()
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(wakeAt, show), pending)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wakeAt, pending)
            }
        } catch (error: SecurityException) {
            Log.w("ReminderAlarm", "Exact alarm access was rejected; using approximate delivery", error)
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wakeAt, pending)
        }
    }

    internal fun alarmIntent(
        context: Context,
        id: String,
        action: String,
        snoozeMinutes: Int? = null
    ) = Intent(context, NotificationReceiver::class.java).apply {
        this.action = action
        val uriBuilder = Uri.Builder()
            .scheme("dotreminder")
            .authority("reminder-alarm")
            .appendPath(id)
        if (snoozeMinutes != null) {
            uriBuilder.appendQueryParameter("minutes", snoozeMinutes.toString())
            putExtra(EXTRA_SNOOZE_MINUTES, snoozeMinutes)
        }
        data = uriBuilder.build()
        putExtra(REMINDER_ID_STRING_KEY, id)
    }

    internal fun notificationTag(id: String) = "reminder:$id"
    internal fun snoozeStatusTag(id: String) = "reminder-snooze:$id"
    internal fun currentUserId(): String? = try { FirebaseAuth.getInstance().currentUser?.uid } catch (_: IllegalStateException) { null }

    internal fun cancelPendingAlarm(context: Context, id: String) {
        val manager = context.getSystemService(AlarmManager::class.java)
        PendingIntent.getBroadcast(
            context,
            0,
            alarmIntent(context, id, ACTION_SHOW_ALARM),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )?.let { manager.cancel(it); it.cancel() }
        // Clean up alarms scheduled by older builds using only hashCode request IDs.
        PendingIntent.getBroadcast(
            context,
            id.hashCode(),
            Intent(context, NotificationReceiver::class.java).setAction(ACTION_SHOW_ALARM),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )?.let { manager.cancel(it); it.cancel() }
    }

    fun cancelNotification(context: Context, reminderId: String) = synchronized(alarmLock) {
        cancelPendingAlarm(context, reminderId)
        ReminderAlarmStore(context).remove(reminderId)
        dismiss(context, reminderId)
        dismissSnoozeStatus(context, reminderId)
    }

    internal fun dismiss(context: Context, id: String) {
        context.getSystemService(NotificationManager::class.java).apply {
            cancel(notificationTag(id), 0)
            cancel(id.hashCode()) // Legacy displayed notification.
        }
    }

    internal fun dismissSnoozeStatus(context: Context, id: String) {
        context.getSystemService(NotificationManager::class.java).cancel(snoozeStatusTag(id), 0)
    }

    fun clearNotificationsForUser(context: Context, uid: String) = synchronized(alarmLock) {
        val store = ReminderAlarmStore(context)
        store.all().filter { it.reminder.userId == uid }.forEach { record ->
            cancelPendingAlarm(context, record.reminder.id)
            dismiss(context, record.reminder.id)
            dismissSnoozeStatus(context, record.reminder.id)
        }
        store.removeForUser(uid)
    }

    fun restoreNotifications(context: Context) = synchronized(alarmLock) {
        val uid = currentUserId()
        val store = ReminderAlarmStore(context)
        val now = System.currentTimeMillis()
        store.all().forEach { record ->
            if (record.reminder.userId != uid) {
                cancelPendingAlarm(context, record.reminder.id)
                dismiss(context, record.reminder.id)
                dismissSnoozeStatus(context, record.reminder.id)
                return@forEach
            }
            var updated = record
            // Drop expired snoozes older than the catch-up window.
            if (updated.isSnoozed && !updated.hasPendingSnooze(now)) {
                updated = updated.copy(snoozedUntil = null, snoozeCount = 0)
                dismissSnoozeStatus(context, updated.reminder.id)
            }
            // Advance recurring schedule independently without discarding an active snooze.
            if (updated.reminder.isRecurring &&
                (updated.delivered || (updated.triggerAt <= now && !shouldCatchUpMissedAlarm(updated.triggerAt, updated.delivered, isRecurring = true, now)))
            ) {
                val next = nextReminderOccurrence(
                    updated.reminder.reminderTime,
                    updated.reminder.recurrenceIntervalMillis,
                    updated.reminder.recurrenceEndTime,
                    now
                )
                if (next != null) {
                    updated = updated.copy(triggerAt = next, delivered = false)
                }
            }
            if (updated != record) store.put(updated)
            val wakeAt = updated.nextWakeAt(now)
            if (wakeAt != null) arm(context, updated, wakeAt)
            else cancelPendingAlarm(context, updated.reminder.id)
        }
    }

    suspend fun reconcileNotifications(context: Context, reminders: List<Reminder>, uid: String) {
        val preferences = UserPreferencesRepository(context.applicationContext)
        val snooze = preferences.defaultSnoozeMinutes.first()
        val sound = preferences.selectedNotificationSound.first() ?: UserPreferencesRepository.DEFAULT_SOUND_RESOURCE_NAME
        synchronized(alarmLock) {
            if (currentUserId() != uid) return
            val ids = reminders.map { it.id }.toSet()
            ReminderAlarmStore(context).all()
                .filter { it.reminder.userId == uid && it.reminder.id !in ids }
                .forEach { cancelNotification(context, it.reminder.id) }
            reminders.forEach { scheduleNotification(context, it, snooze, sound) }
        }
    }

    internal fun normalizedSound(context: Context, name: String): String =
        name.takeIf { it.matches(Regex("[a-z][a-z0-9_]{0,60}")) && context.resources.getIdentifier(it, "raw", context.packageName) != 0 }.orEmpty()

    internal fun soundUri(context: Context, name: String): Uri =
        if (name.isEmpty()) RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        else Uri.parse("android.resource://${context.packageName}/raw/$name")
}
