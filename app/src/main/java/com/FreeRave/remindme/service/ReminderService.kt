package com.FreeRave.remindme.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.FreeRave.remindme.model.Reminder
import com.FreeRave.remindme.utils.NotificationUtils
import com.FreeRave.remindme.widget.UpcomingRemindersWidgetProvider
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

private const val WRITE_SERVER_ACK_TIMEOUT_MS = 4_000L

data class ReminderSaveResult(val reminder: Reminder, val locationAlertReady: Boolean)

internal data class ReminderSnapshot(val reminders: List<Reminder>, val authoritative: Boolean, val hasPendingWrites: Boolean)

class ReminderService @Inject constructor(
    private val db: FirebaseFirestore,
    private val geofenceService: GeofenceService,
    @ApplicationContext private val context: Context
) {
    private val remindersCollection = db.collection("reminders")

    suspend fun addReminder(reminder: Reminder): ReminderSaveResult {
        val docRef = remindersCollection.document()
        val savedReminder = reminder.copy(id = docRef.id)
        awaitWriteOrOfflineQueue(docRef.set(savedReminder.toMap() + ("id" to docRef.id)), "addReminder")
        return saveResult(savedReminder)
    }

    suspend fun getReminder(id: String): Reminder? = try {
        val doc = remindersCollection.document(id).get().await()
        doc.data?.let { Reminder.fromMap(it, doc.id) }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.e("ReminderService", "Error getting reminder $id", error)
        null
    }

    suspend fun updateReminder(
        reminder: Reminder,
        resetLocationCompleted: Boolean = false
    ): ReminderSaveResult {
        val effective = if (resetLocationCompleted) reminder.copy(locationCompleted = false) else reminder
        val updates = if (resetLocationCompleted) {
            effective.toMap() - "userId"
        } else {
            effective.toMap() - "userId" - "locationCompleted"
        }
        awaitWriteOrOfflineQueue(remindersCollection.document(effective.id).update(updates), "updateReminder")
        if (resetLocationCompleted) {
            withContext(NonCancellable) {
                geofenceService.clearCompleted(effective.id)
            }
        }
        return saveResult(effective)
    }

    internal suspend fun completeLocationReminder(id: String, userId: String) {
        geofenceService.completeReminder(id, userId) {
            // Firestore queues this update on disk when the device is offline.
            remindersCollection.document(id).update("locationCompleted", true)
                .addOnFailureListener { Log.w("ReminderService", "Could not sync location completion", it) }
        }
        refreshWidget()
    }

    private suspend fun saveResult(reminder: Reminder): ReminderSaveResult = withContext(NonCancellable) {
        val ready = try {
            geofenceService.syncReminder(reminder)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("ReminderService", "Saved the reminder but could not update its location alert", error)
            false
        }
        refreshWidget()
        ReminderSaveResult(reminder, ready || !reminder.isLocationBased)
    }

    suspend fun deleteReminder(reminderId: String) {
        awaitWriteOrOfflineQueue(remindersCollection.document(reminderId).delete(), "deleteReminder")
        withContext(NonCancellable) {
            geofenceService.unregisterGeofence(reminderId)
            refreshWidget()
        }
    }

    suspend fun deleteAllRemindersForUser(userId: String): Boolean {
        if (userId.isBlank()) return false
        return try {
            val reminders = remindersCollection.whereEqualTo("userId", userId).get(Source.SERVER).await()
            for (documents in reminders.documents.chunked(400)) {
                val batch = db.batch()
                documents.forEach { batch.delete(it.reference) }
                batch.commit().await()
                withContext(NonCancellable) {
                    val ids = documents.mapTo(mutableSetOf()) { it.id }
                    ids.forEach { NotificationUtils.cancelNotification(context, it) }
                    geofenceService.unregisterGeofences(ids)
                }
            }
            refreshWidget()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("ReminderService", "Error deleting all reminders for user $userId", e)
            false
        }
    }

    /**
     * Firestore writes are immediately persisted in the local offline cache, while the returned Task
     * only resolves once the server acknowledges them. When offline (or on a stalled link), wait at
     * most [WRITE_SERVER_ACK_TIMEOUT_MS] so genuine permission/validation errors still surface online
     * without hanging local scheduling and UI saves forever offline.
     */
    private suspend fun awaitWriteOrOfflineQueue(task: Task<Void>, operation: String) {
        if (!isDeviceOnline()) {
            task.addOnFailureListener { Log.w("ReminderService", "Queued offline $operation later failed", it) }
            return
        }
        val completed = withTimeoutOrNull(WRITE_SERVER_ACK_TIMEOUT_MS) {
            task.await()
            true
        }
        if (completed == null) {
            task.addOnFailureListener { Log.w("ReminderService", "Deferred $operation later failed", it) }
        }
    }

    private fun isDeviceOnline(): Boolean = try {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val network = cm?.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (_: Exception) {
        true
    }

    private fun refreshWidget() {
        try {
            UpcomingRemindersWidgetProvider.refreshAll(context)
        } catch (e: Exception) {
            Log.w("ReminderService", "Could not refresh upcoming reminders widget", e)
        }
    }

    fun getReminders(userId: String): Flow<List<Reminder>> =
        observeReminders(userId).map { it.reminders }.distinctUntilChanged()

    internal fun observeReminders(userId: String): Flow<ReminderSnapshot> = callbackFlow {
        val listener = remindersCollection
            .whereEqualTo("userId", userId)
            .orderBy("time", Query.Direction.ASCENDING)
            .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    val reminders = snapshot.documents.map { doc ->
                        Reminder.fromMap(doc.data.orEmpty(), doc.id)
                    }
                    trySend(ReminderSnapshot(reminders, !snapshot.metadata.isFromCache, snapshot.metadata.hasPendingWrites()))
                }
            }
        awaitClose { listener.remove() }
    }

    fun searchReminders(userId: String, query: String): Flow<List<Reminder>> = callbackFlow {
        val listener = remindersCollection
            .whereEqualTo("userId", userId)
            .orderBy("title")
            .startAt(query)
            .endAt("$query~")
            .addSnapshotListener { snapshot, e ->
                if (e != null) {
                    close(e)
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    val reminders = snapshot.documents.map { doc ->
                        Reminder.fromMap(doc.data ?: emptyMap(), doc.id)
                    }
                    trySend(reminders)
                }
            }
        awaitClose { listener.remove() }
    }

    suspend fun getRemindersOnce(userId: String): List<Reminder> {
        return try {
            val querySnapshot = remindersCollection.whereEqualTo("userId", userId).get().await()
            querySnapshot.documents.map { doc ->
                Reminder.fromMap(doc.data ?: emptyMap(), doc.id)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("ReminderService", "Error getting reminders once for user $userId", e)
            emptyList()
        }
    }
}
