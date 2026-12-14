package com.FreeRave.remindme.utils

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import com.FreeRave.remindme.MainActivity
import com.FreeRave.remindme.R
import com.FreeRave.remindme.data.UserPreferencesRepository
import com.FreeRave.remindme.model.Reminder
import com.google.android.gms.location.Geofence
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LocationBasedNotificationUtils @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferences: UserPreferencesRepository
) {
    suspend fun show(reminder: Reminder, transition: Int) {
        val message = context.getString(
            when (transition) {
                Geofence.GEOFENCE_TRANSITION_ENTER -> R.string.location_alert_enter
                Geofence.GEOFENCE_TRANSITION_EXIT -> R.string.location_alert_exit
                Geofence.GEOFENCE_TRANSITION_DWELL -> R.string.location_alert_dwell
                else -> return
            }
        )
        val manager = context.getSystemService(NotificationManager::class.java)
        ensureChannel(context)
        if (!manager.areNotificationsEnabled() || isChannelBlocked(context)) return

        var snoozeMinutes = UserPreferencesRepository.DEFAULT_SNOOZE_MINUTES_VALUE
        var sound = UserPreferencesRepository.DEFAULT_SOUND_RESOURCE_NAME
        var appLocked = false
        try {
            withTimeoutOrNull(1_500) {
                snoozeMinutes = preferences.defaultSnoozeMinutes.first()
                sound = preferences.selectedNotificationSound.first()
                    ?: UserPreferencesRepository.DEFAULT_SOUND_RESOURCE_NAME
                appLocked = preferences.biometricLockPreference.first().protects(reminder.userId)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            /* Fall back to default snooze and sound settings if preferences are unavailable. */
        }

        // Ensure even location-only reminders have a local snooze target before showing the Snooze action.
        NotificationUtils.prepareSnoozeTarget(context, reminder, snoozeMinutes, sound)

        val open = Intent(context, MainActivity::class.java).apply {
            data = Uri.Builder().scheme("dotreminder").authority("location-alert").appendPath(reminder.id).build()
            putExtra("navigate_to", "edit_reminder")
            putExtra("reminder_id", reminder.id)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val content = PendingIntent.getActivity(
            context,
            0,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = if (appLocked) context.getString(R.string.reminder_alert_locked_title) else reminder.title
        val body = if (appLocked) {
            context.getString(R.string.reminder_alert_locked_body)
        } else {
            listOf(message, reminder.description).filter { it.isNotBlank() }.joinToString("\n\n")
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(title)
            .setContentText(if (appLocked) body else message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(content)

        val complete = Intent(context, GeofenceBroadcastReceiver::class.java).apply {
            action = GeofenceBroadcastReceiver.ACTION_COMPLETE
            data = open.data
            putExtra(GeofenceBroadcastReceiver.EXTRA_USER_ID, reminder.userId)
        }
        val completeIntent = PendingIntent.getBroadcast(
            context,
            0,
            complete,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val completeLabel = if (transition == Geofence.GEOFENCE_TRANSITION_EXIT) R.string.location_alert_done
            else R.string.location_alert_arrived
        notification.addAction(
            NotificationCompat.Action.Builder(
                android.R.drawable.checkbox_on_background,
                context.getText(completeLabel),
                completeIntent
            )
                .setAuthenticationRequired(true)
                .setShowsUserInterface(false)
                .build()
        )

        val snoozeIntent = PendingIntent.getBroadcast(
            context,
            0,
            NotificationUtils.alarmIntent(context, reminder.id, NotificationUtils.ACTION_SNOOZE_ALARM, snoozeMinutes),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        notification.addAction(
            NotificationCompat.Action.Builder(
                android.R.drawable.ic_popup_reminder,
                formatSnoozeActionLabel(context, snoozeMinutes),
                snoozeIntent
            )
                .setShowsUserInterface(false)
                .build()
        )
        manager.notify(tag(reminder.id), 0, notification.build())
    }

    companion object {
        const val CHANNEL_ID = "location_reminder_channel"

        fun ensureChannel(context: Context) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.location_alert_channel),
                NotificationManager.IMPORTANCE_HIGH
            ).apply { enableVibration(true) }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        fun isChannelBlocked(context: Context): Boolean =
            context.getSystemService(NotificationManager::class.java)
                .getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE

        fun dismiss(context: Context, id: String) {
            context.getSystemService(NotificationManager::class.java).apply {
                cancel(tag(id), 0)
                cancel(id.hashCode())
            }
        }

        private fun tag(id: String) = "location-reminder:$id"
    }
}
