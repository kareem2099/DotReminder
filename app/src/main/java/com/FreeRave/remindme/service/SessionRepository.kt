package com.FreeRave.remindme.service

import com.FreeRave.remindme.model.Session
import com.FreeRave.remindme.model.User
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

enum class SessionTouchResult { UPDATED, REVOKED, FAILED }

@Singleton
class SessionRepository @Inject constructor(
    private val firestore: FirebaseFirestore,
    private val firebaseAuth: FirebaseAuth
) {
    private fun userDocument(userId: String) = firestore.collection("users").document(userId)

    private fun sessionsCollection(userId: String) = userDocument(userId).collection("sessions")

    suspend fun upsertUserProfile(user: User, expectedUid: String): Boolean {
        val userId = firebaseAuth.currentUser?.uid ?: return false
        if (userId != expectedUid || user.id != expectedUid) return false
        return try {
            userDocument(userId).set(user.toMap(), SetOptions.merge()).await()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    suspend fun saveSession(session: Session, expectedUid: String): Boolean {
        val userId = firebaseAuth.currentUser?.uid ?: return false
        if (userId != expectedUid) return false
        return try {
            sessionsCollection(userId)
                .document(session.sessionId)
                .set(session.toMap())
                .await()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    fun getSessions(userId: String): Flow<List<Session>> = callbackFlow {
        val listener = sessionsCollection(userId)
            .orderBy("lastActive", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }
                val sessions = snapshot?.documents?.mapNotNull { doc ->
                    try {
                        Session(
                            sessionId = doc.id,
                            deviceName = doc.getString("deviceName") ?: "Unknown Device",
                            deviceModel = doc.getString("deviceModel") ?: "",
                            loginTime = doc.getTimestamp("loginTime") ?: Timestamp(0, 0),
                            lastActive = doc.getTimestamp("lastActive") ?: Timestamp(0, 0)
                        )
                    } catch (_: Exception) {
                        null
                    }
                } ?: emptyList()
                trySend(sessions)
            }
        awaitClose { listener.remove() }
    }

    /**
     * Emits true only when the Firestore server (not local cache) confirms that this device's
     * previously confirmed session document no longer exists.
     */
    fun observeSessionRevocation(userId: String, sessionId: String): Flow<Boolean> = callbackFlow {
        val listener = sessionsCollection(userId)
            .document(sessionId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    // Do not falsely sign out on transient network/permission glitches.
                    return@addSnapshotListener
                }
                if (snapshot != null && !snapshot.metadata.isFromCache && !snapshot.exists()) {
                    trySend(true)
                }
            }
        awaitClose { listener.remove() }
    }

    suspend fun deleteSession(sessionId: String, expectedUid: String? = null): Boolean {
        val userId = firebaseAuth.currentUser?.uid ?: return false
        if (expectedUid != null && userId != expectedUid) return false
        return try {
            sessionsCollection(userId).document(sessionId).delete().await()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    suspend fun deleteAllSessionsExcept(currentSessionId: String): Boolean {
        val userId = firebaseAuth.currentUser?.uid ?: return false
        return try {
            val snapshot = sessionsCollection(userId).get().await()
            val batch = firestore.batch()
            snapshot.documents
                .filter { it.id != currentSessionId }
                .forEach { batch.delete(it.reference) }
            batch.commit().await()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    suspend fun updateLastActive(sessionId: String, expectedUid: String? = null): SessionTouchResult {
        val userId = firebaseAuth.currentUser?.uid ?: return SessionTouchResult.FAILED
        if (expectedUid != null && userId != expectedUid) return SessionTouchResult.FAILED
        return try {
            sessionsCollection(userId).document(sessionId)
                .update("lastActive", Timestamp.now()).await()
            SessionTouchResult.UPDATED
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            if (e.code == FirebaseFirestoreException.Code.NOT_FOUND) SessionTouchResult.REVOKED
            else SessionTouchResult.FAILED
        } catch (_: Exception) {
            SessionTouchResult.FAILED
        }
    }
}
