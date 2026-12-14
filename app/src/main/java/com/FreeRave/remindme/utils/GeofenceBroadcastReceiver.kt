package com.FreeRave.remindme.utils

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.FreeRave.remindme.service.FirebaseAuthServiceInterface
import com.FreeRave.remindme.service.GeofenceService
import com.FreeRave.remindme.service.ReminderService
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

@AndroidEntryPoint
class GeofenceBroadcastReceiver : BroadcastReceiver() {
    @Inject lateinit var geofences: GeofenceService
    @Inject lateinit var auth: FirebaseAuthServiceInterface
    @Inject lateinit var notifications: LocationBasedNotificationUtils
    @Inject lateinit var reminders: ReminderService

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_COMPLETE) {
            val id = intent.data?.lastPathSegment ?: return
            val userId = intent.getStringExtra(EXTRA_USER_ID) ?: return
            if (userId.isNotBlank() && auth.getCurrentUserId() == userId) {
                runAsync { if (auth.getCurrentUserId() == userId) reminders.completeLocationReminder(id, userId) }
            }
            return
        }
        if (intent.action != ACTION_GEOFENCE) return
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) {
            Log.w(TAG, "Location event error: ${event.errorCode}")
            if (event.errorCode == GeofenceStatusCodes.GEOFENCE_NOT_AVAILABLE) {
                runAsync { geofences.invalidateRegistrations() }
            }
            return
        }
        val triggers = event.triggeringGeofences.orEmpty()
        if (triggers.isEmpty()) return
        runAsync {
            val userId = auth.getCurrentUserId()
            if (userId.isBlank()) return@runAsync
            for (trigger in triggers) {
                geofences.deliverTransition(trigger.requestId, userId, event.geofenceTransition) { reminder ->
                    if (auth.getCurrentUserId() == userId) notifications.show(reminder, event.geofenceTransition)
                }
            }
        }
    }

    private fun runAsync(work: suspend () -> Unit) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000) { work() }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Could not handle the location reminder", error)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        internal const val ACTION_GEOFENCE = "com.FreeRave.remindme.GEOFENCE_TRANSITION"
        internal const val ACTION_COMPLETE = "com.FreeRave.remindme.COMPLETE_LOCATION_REMINDER"
        internal const val EXTRA_USER_ID = "location_reminder_user_id"
        private const val TAG = "GeofenceReceiver"
    }
}
