package com.FreeRave.remindme.utils

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import android.util.Log
import androidx.core.app.NotificationCompat
import com.FreeRave.remindme.MainActivity
import com.FreeRave.remindme.R
import com.FreeRave.remindme.data.UserPreferencesRepository
import com.FreeRave.remindme.reminders.AlarmDeliveryDecision
import com.FreeRave.remindme.reminders.MAX_SNOOZE_COUNT
import com.FreeRave.remindme.reminders.MAX_SNOOZE_MINUTES
import com.FreeRave.remindme.reminders.ReminderAlarm
import com.FreeRave.remindme.reminders.ReminderAlarmStore
import com.FreeRave.remindme.reminders.WakeKind
import com.FreeRave.remindme.reminders.alternateSnoozeMinutes
import com.FreeRave.remindme.reminders.computeSnoozeWakeTime
import com.FreeRave.remindme.reminders.evaluateWakeDelivery
import com.FreeRave.remindme.reminders.nextReminderOccurrence
import com.FreeRave.remindme.widget.UpcomingRemindersWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Date

class NotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(NotificationUtils.REMINDER_ID_STRING_KEY) ?: return
        if (intent.action == NotificationUtils.ACTION_STOP_ALARM) {
            NotificationUtils.dismiss(context, id)
            LocationBasedNotificationUtils.dismiss(context, id)
            return
        }
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeout(8_000) { handle(context.applicationContext, intent, id) }
            } catch (error: Exception) {
                Log.e("ReminderAlarm", "Could not deliver reminder alert", error)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun handle(context: Context, intent: Intent, id: String) {
        if (intent.action == NotificationUtils.ACTION_CANCEL_SNOOZE) {
            NotificationUtils.cancelSnooze(context, id)
            return
        }
        var sound: String? = null
        var vibration = UserPreferencesRepository.DEFAULT_VIBRATION_ENABLED
        var defaultSnoozeMinutes: Int? = null
        var appLocked = false
        if (intent.action == NotificationUtils.ACTION_SHOW_ALARM || intent.action == NotificationUtils.ACTION_SNOOZE_ALARM) {
            try {
                withTimeoutOrNull(1_500) {
                    val preferences = UserPreferencesRepository(context)
                    defaultSnoozeMinutes = preferences.defaultSnoozeMinutes.first()
                    val uid = NotificationUtils.currentUserId()
                    appLocked = !uid.isNullOrBlank() && preferences.biometricLockPreference.first().protects(uid)
                    if (intent.action == NotificationUtils.ACTION_SHOW_ALARM) {
                        sound = preferences.selectedNotificationSound.first()
                        vibration = preferences.isVibrationEnabled.first()
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                /* Use the saved alarm's settings if preferences cannot be read. */
            }
        }
        val shouldRefreshWidget = synchronized(NotificationUtils.alarmLock) {
            handleLocked(context, intent, id, sound, vibration, defaultSnoozeMinutes, appLocked)
        }
        if (shouldRefreshWidget) {
            try {
                UpcomingRemindersWidgetProvider.refreshAll(context)
            } catch (error: Exception) {
                Log.w("ReminderAlarm", "Could not refresh widget after alarm event", error)
            }
        }
    }

    private fun handleLocked(
        context: Context,
        intent: Intent,
        id: String,
        sound: String?,
        vibration: Boolean,
        defaultSnoozeMinutes: Int?,
        appLocked: Boolean
    ): Boolean {
        val store = ReminderAlarmStore(context)
        val record = store.get(id)
        if (record == null) {
            // Clean up any stale notification if the reminder was already deleted.
            if (intent.action == NotificationUtils.ACTION_SNOOZE_ALARM) {
                NotificationUtils.dismiss(context, id)
                LocationBasedNotificationUtils.dismiss(context, id)
                NotificationUtils.dismissSnoozeStatus(context, id)
            }
            return false
        }
        if (record.reminder.userId != NotificationUtils.currentUserId()) {
            NotificationUtils.cancelPendingAlarm(context, id)
            NotificationUtils.dismiss(context, id)
            LocationBasedNotificationUtils.dismiss(context, id)
            NotificationUtils.dismissSnoozeStatus(context, id)
            return false
        }
        val now = System.currentTimeMillis()
        val effectiveDefault = defaultSnoozeMinutes?.coerceIn(1, MAX_SNOOZE_MINUTES) ?: record.snoozeMinutes
        return when (intent.action) {
            NotificationUtils.ACTION_SNOOZE_ALARM -> {
                NotificationUtils.dismiss(context, id)
                LocationBasedNotificationUtils.dismiss(context, id)
                val requestedMinutes = intent.getIntExtra(NotificationUtils.EXTRA_SNOOZE_MINUTES, -1)
                val chosenMinutes = if (requestedMinutes > 0) {
                    requestedMinutes.coerceIn(1, MAX_SNOOZE_MINUTES)
                } else {
                    effectiveDefault
                }
                val snoozedUntil = computeSnoozeWakeTime(now, chosenMinutes)
                // Keep scheduled triggerAt/delivered intact so recurring occurrences are never overwritten.
                val snoozed = record.copy(
                    snoozeMinutes = effectiveDefault,
                    snoozedUntil = snoozedUntil,
                    snoozeCount = (record.snoozeCount + 1).coerceAtMost(MAX_SNOOZE_COUNT)
                )
                store.put(snoozed)
                snoozed.nextWakeAt(now)?.let { NotificationUtils.arm(context, snoozed, it) }
                if (NotificationUtils.notificationsAllowed(context)) {
                    showSnoozeStatus(context, snoozed, snoozedUntil, now, appLocked)
                }
                true
            }
            NotificationUtils.ACTION_SHOW_ALARM -> {
                val intentTrigger = intent.getLongExtra(NotificationUtils.TRIGGER_KEY, -1L)
                val evaluation = evaluateWakeDelivery(
                    triggerAt = record.triggerAt,
                    delivered = record.delivered,
                    snoozedUntil = record.snoozedUntil,
                    intentTriggerAt = intentTrigger,
                    now = now
                )
                when (evaluation.decision) {
                    AlarmDeliveryDecision.IGNORE -> return false
                    AlarmDeliveryDecision.REARM -> {
                        NotificationUtils.arm(context, record, evaluation.expectedWakeAt)
                        return false
                    }
                    AlarmDeliveryDecision.DELIVER -> Unit
                }
                val wasSnooze = evaluation.kind == WakeKind.SNOOZE || evaluation.kind == WakeKind.BOTH
                if (wasSnooze) NotificationUtils.dismissSnoozeStatus(context, id)

                val activeRecord = if (record.snoozeMinutes != effectiveDefault) {
                    record.copy(snoozeMinutes = effectiveDefault)
                } else record
                val channel = NotificationUtils.createNotificationChannel(context, sound ?: activeRecord.sound, vibration)
                val posted = NotificationUtils.notificationsAllowed(context) &&
                    context.getSystemService(NotificationManager::class.java)
                        .getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE
                if (posted) show(context, activeRecord, channel, wasSnooze, appLocked)

                val deliveryDelay = if (posted) {
                    System.currentTimeMillis() - evaluation.expectedWakeAt
                } else activeRecord.lastDeliveryDelayMillis

                val updated = when (evaluation.kind) {
                    WakeKind.SNOOZE -> activeRecord.copy(
                        snoozedUntil = null,
                        lastDeliveryDelayMillis = deliveryDelay
                    )
                    WakeKind.SCHEDULED, WakeKind.BOTH -> {
                        val next = if (activeRecord.reminder.isRecurring) {
                            nextReminderOccurrence(
                                activeRecord.reminder.reminderTime,
                                activeRecord.reminder.recurrenceIntervalMillis,
                                activeRecord.reminder.recurrenceEndTime,
                                maxOf(now, activeRecord.triggerAt)
                            )
                        } else null
                        activeRecord.copy(
                            triggerAt = next ?: activeRecord.triggerAt,
                            delivered = if (next != null) false else posted,
                            snoozedUntil = if (evaluation.kind == WakeKind.BOTH) null else activeRecord.snoozedUntil,
                            lastDeliveryDelayMillis = deliveryDelay
                        )
                    }
                }
                store.put(updated)
                val nextWake = updated.nextWakeAt(System.currentTimeMillis())
                if (nextWake != null) NotificationUtils.arm(context, updated, nextWake)
                else NotificationUtils.cancelPendingAlarm(context, id)
                true
            }
            else -> false
        }
    }

    private fun show(
        context: Context,
        record: ReminderAlarm,
        channel: String,
        wasSnooze: Boolean,
        appLocked: Boolean
    ) {
        val id = record.reminder.id
        val defaultMinutes = record.snoozeMinutes
        val altMinutes = alternateSnoozeMinutes(defaultMinutes)

        fun actionPendingIntent(action: String, minutes: Int? = null) = PendingIntent.getBroadcast(
            context,
            0,
            NotificationUtils.alarmIntent(context, id, action, minutes),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val open = Intent(context, MainActivity::class.java).apply {
            data = Uri.Builder().scheme("dotreminder").authority("reminder-alert").appendPath(id).build()
            putExtra("navigate_to", "edit_reminder")
            putExtra("reminder_id", id)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val content = PendingIntent.getActivity(
            context,
            0,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = if (appLocked) context.getString(R.string.reminder_alert_locked_title) else record.reminder.title
        val body = if (appLocked) {
            context.getString(R.string.reminder_alert_locked_body)
        } else {
            record.reminder.description.ifBlank { context.getString(R.string.reminder_alert_due) }
        }

        val dismissAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_media_pause,
            context.getString(R.string.reminder_alert_dismiss),
            actionPendingIntent(NotificationUtils.ACTION_STOP_ALARM)
        ).setShowsUserInterface(false).build()

        val defaultSnoozeAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_popup_reminder,
            formatSnoozeActionLabel(context, defaultMinutes),
            actionPendingIntent(NotificationUtils.ACTION_SNOOZE_ALARM, defaultMinutes)
        ).setShowsUserInterface(false).build()

        val altSnoozeAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_popup_reminder,
            formatSnoozeActionLabel(context, altMinutes),
            actionPendingIntent(NotificationUtils.ACTION_SNOOZE_ALARM, altMinutes)
        ).setShowsUserInterface(false).build()

        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(content)
            .setAutoCancel(true)
            // Keep Dismiss at index 0 and Default Snooze at index 1 for consistency and tests.
            .addAction(dismissAction)
            .addAction(defaultSnoozeAction)
            .addAction(altSnoozeAction)

        if (wasSnooze && record.snoozeCount > 0) {
            builder.setSubText(context.getString(R.string.reminder_alert_snoozed_badge, record.snoozeCount))
        }

        context.getSystemService(NotificationManager::class.java)
            .notify(NotificationUtils.notificationTag(id), 0, builder.build())
    }

    private fun showSnoozeStatus(
        context: Context,
        record: ReminderAlarm,
        snoozedUntil: Long,
        now: Long,
        appLocked: Boolean
    ) {
        val id = record.reminder.id
        val channel = NotificationUtils.ensureSnoozeStatusChannel(context)
        val formattedTime = DateFormat.getTimeFormat(context).format(Date(snoozedUntil))
        val title = context.getString(R.string.reminder_snooze_status_title, formattedTime)
        val body = if (appLocked) {
            context.getString(R.string.reminder_alert_locked_body)
        } else {
            record.reminder.title
        }
        val cancelIntent = PendingIntent.getBroadcast(
            context,
            0,
            NotificationUtils.alarmIntent(context, id, NotificationUtils.ACTION_CANCEL_SNOOZE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_close_clear_cancel,
            context.getString(R.string.reminder_snooze_cancel),
            cancelIntent
        ).setShowsUserInterface(false).build()

        val timeoutMillis = (snoozedUntil - now).coerceAtLeast(1_000L)
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setSilent(true)
            .setAutoCancel(true)
            .setTimeoutAfter(timeoutMillis)
            .addAction(cancelAction)
            .build()

        context.getSystemService(NotificationManager::class.java)
            .notify(NotificationUtils.snoozeStatusTag(id), 0, notification)
    }
}

internal fun formatSnoozeActionLabel(context: Context, minutes: Int): String =
    if (minutes >= 60 && minutes % 60 == 0) {
        context.getString(R.string.reminder_alert_snooze_hours, minutes / 60)
    } else {
        context.getString(R.string.reminder_alert_snooze, minutes)
    }
