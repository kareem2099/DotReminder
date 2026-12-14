package com.FreeRave.remindme.service

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.FreeRave.remindme.model.Reminder
import com.FreeRave.remindme.reminders.locationTrigger
import com.FreeRave.remindme.utils.GeofenceBroadcastReceiver
import com.FreeRave.remindme.utils.LocationBasedNotificationUtils
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "GeofenceService"
private const val MAX_GEOFENCES = 100
private const val REQUEST_TIMEOUT_MS = 8_000L
private const val REGISTERED = "location_reminders"
private const val REMOVALS = "registered_geofences"
private const val COMPLETED = "completed_location_reminders"

internal enum class LocationAccess {
    PRECISE, BACKGROUND, LOCATION_OFF, READY;

    companion object {
        fun current(context: Context): LocationAccess = when {
            !context.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) -> PRECISE
            !context.hasPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) -> BACKGROUND
            !context.getSystemService(LocationManager::class.java).isLocationEnabled -> LOCATION_OFF
            else -> READY
        }

        private fun Context.hasPermission(permission: String): Boolean =
            ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }
}

@Singleton
class GeofenceService @Inject constructor(@ApplicationContext private val context: Context) {
    private val client = LocationServices.getGeofencingClient(context)
    private val prefs = context.getSharedPreferences("geofence_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val mutex = Mutex()
    private val registered = read<Map<String, Reminder>>(REGISTERED).orEmpty().toMutableMap()
    // This key also contains request IDs registered by older versions.
    private val pendingRemovals = read<Set<String>>(REMOVALS).orEmpty().toMutableSet()
    private val completed = prefs.getStringSet(COMPLETED, emptySet()).orEmpty().toMutableSet()
    private val confirmedThisProcess = mutableSetOf<String>()

    private val pendingIntent by lazy {
        val intent = Intent(context, GeofenceBroadcastReceiver::class.java)
            .setAction(GeofenceBroadcastReceiver.ACTION_GEOFENCE)
        val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
    }

    suspend fun syncReminder(reminder: Reminder): Boolean = mutex.withLock {
        if (reminder.isLocationBased) {
            retryRemovals()
            register(reminder)
        } else remove(setOf(reminder.id))
    }

    internal suspend fun invalidateRegistrations() = mutex.withLock { confirmedThisProcess.clear() }

    suspend fun reconcile(userId: String, reminders: List<Reminder>, authoritative: Boolean) {
        val completedOnServer = reminders.filter { it.userId == userId && it.locationCompleted }
            .mapTo(mutableSetOf()) { it.id }
        val candidates = reminders.asSequence()
            .filter { it.userId == userId && it.locationTrigger() != null }
            .sortedWith(compareByDescending<Reminder> { it.geofencePriority }.thenBy { it.id })
            .take(MAX_GEOFENCES).associateBy { it.id }

        mutex.withLock {
            val stale = registered.values.filter {
                it.userId != userId || it.id in completedOnServer || authoritative && it.id !in candidates
            }.mapTo(mutableSetOf()) { it.id }
            remove(stale)
            retryRemovals()
        }
        candidates.values.forEach { reminder ->
            mutex.withLock {
                if ((registered[reminder.id]?.time ?: Long.MIN_VALUE) <= reminder.time) register(reminder)
            }
        }
    }

    suspend fun restore(userId: String) {
        val saved = mutex.withLock { registered.values.toList() }
        reconcile(userId, saved, authoritative = false)
    }

    suspend fun unregisterGeofence(reminderId: String) = unregisterGeofences(setOf(reminderId))

    suspend fun unregisterGeofences(ids: Set<String>) = mutex.withLock {
        if (completed.removeAll(ids)) {
            prefs.edit().putStringSet(COMPLETED, completed.toSet()).apply()
        }
        remove(ids)
    }

    suspend fun clearAll() = mutex.withLock {
        val allIds = registered.keys.toSet()
        confirmedThisProcess.clear()
        if (allIds.isNotEmpty()) remove(allIds)
        else retryRemovals()
    }

    internal suspend fun deliverTransition(
        id: String,
        userId: String,
        transition: Int,
        deliver: suspend (Reminder) -> Unit
    ) {
        val target = mutex.withLock {
            val reminder = registered[id] ?: return
            reminder.takeIf {
                it.userId == userId && id !in completed && it.locationTrigger()?.accepts(transition) == true
            }
        } ?: return
        deliver(target)
    }

    internal suspend fun completeReminder(id: String, userId: String, enqueueCompletion: () -> Unit) {
        mutex.withLock {
            if (registered[id]?.userId != userId) return
            completed.add(id)
            // Persist the local confirmation before dismissing the notification.
            prefs.edit().putStringSet(COMPLETED, completed.toSet()).apply()
            try {
                enqueueCompletion()
            } finally {
                com.FreeRave.remindme.utils.NotificationUtils.cancelSnooze(context, id)
                remove(setOf(id))
            }
        }
    }

    internal suspend fun clearCompleted(reminderId: String) {
        mutex.withLock {
            if (completed.remove(reminderId)) {
                prefs.edit().putStringSet(COMPLETED, completed.toSet()).apply()
            }
            confirmedThisProcess.remove(reminderId)
        }
    }

    private suspend fun register(reminder: Reminder): Boolean {
        if (reminder.locationCompleted || reminder.id in completed) return remove(setOf(reminder.id))
        val trigger = reminder.locationTrigger() ?: run {
            remove(setOf(reminder.id))
            return false
        }
        val old = registered[reminder.id]
        val sameBoundary = old?.locationTrigger() == trigger
        if (LocationAccess.current(context) != LocationAccess.READY || reminder.id in pendingRemovals) {
            if (old != null && !sameBoundary) remove(setOf(reminder.id))
            confirmedThisProcess.remove(reminder.id)
            return false
        }
        if (sameBoundary && reminder.id in confirmedThisProcess) {
            if (old != reminder) {
                registered[reminder.id] = reminder
                persist()
            }
            return true
        }
        if (old == null && registered.size >= MAX_GEOFENCES) return false
        val geofence = Geofence.Builder()
            .setRequestId(reminder.id)
            .setCircularRegion(trigger.latitude, trigger.longitude, trigger.radius)
            .setExpirationDuration(Geofence.NEVER_EXPIRE)
            .setTransitionTypes(trigger.monitoredTransitions)
            .apply {
                if (trigger.monitoredTransitions and Geofence.GEOFENCE_TRANSITION_DWELL != 0) {
                    setLoiteringDelay(checkNotNull(trigger.dwellMillis))
                }
            }.build()
        val initialTrigger = when {
            sameBoundary -> 0
            trigger.monitoredTransitions and Geofence.GEOFENCE_TRANSITION_DWELL != 0 -> GeofencingRequest.INITIAL_TRIGGER_DWELL
            trigger.includesArrival -> GeofencingRequest.INITIAL_TRIGGER_ENTER
            else -> 0
        }
        val request = GeofencingRequest.Builder().setInitialTrigger(initialTrigger).addGeofence(geofence).build()
        return withContext(NonCancellable) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                confirmedThisProcess.remove(reminder.id)
                return@withContext false
            }
            try {
                withTimeout(REQUEST_TIMEOUT_MS) { client.addGeofences(request, pendingIntent).await() }
                registered[reminder.id] = reminder
                confirmedThisProcess.add(reminder.id)
                persist()
                true
            } catch (error: SecurityException) {
                Log.w(TAG, "Location permission missing while registering geofence", error)
                confirmedThisProcess.remove(reminder.id)
                false
            } catch (error: Exception) {
                Log.w(TAG, "Could not register the location reminder", error)
                if (old != null && !sameBoundary) remove(setOf(reminder.id))
                false
            }
        }
    }

    private suspend fun remove(ids: Set<String>): Boolean {
        if (ids.isEmpty()) return true
        val known = ids.filter { it in registered || it in pendingRemovals }
        if (known.isEmpty()) return true
        known.forEach { id ->
            registered.remove(id)
            confirmedThisProcess.remove(id)
            pendingRemovals.add(id)
            LocationBasedNotificationUtils.dismiss(context, id)
        }
        persist()
        retryRemovals()
        return known.none { it in pendingRemovals }
    }

    private suspend fun retryRemovals() {
        if (pendingRemovals.isEmpty()) return
        withContext(NonCancellable) {
            try {
                withTimeout(REQUEST_TIMEOUT_MS) { client.removeGeofences(pendingRemovals.toList()).await() }
                pendingRemovals.clear()
                persist()
            } catch (error: Exception) {
                Log.w(TAG, "Could not remove old location reminders", error)
            }
        }
    }

    private inline fun <reified T> read(key: String): T? = try {
        prefs.getString(key, null)?.let { gson.fromJson(it, object : TypeToken<T>() {}.type) }
    } catch (error: RuntimeException) {
        Log.w(TAG, "Could not read local location reminders", error)
        null
    }

    private fun persist() {
        prefs.edit().putString(REGISTERED, gson.toJson(registered))
            .putString(REMOVALS, gson.toJson(pendingRemovals)).apply()
    }
}
