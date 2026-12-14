package com.FreeRave.remindme.screens.auth

import android.content.Context
import com.FreeRave.remindme.data.UserPreferencesRepository
import com.FreeRave.remindme.service.GeofenceService
import com.FreeRave.remindme.service.GoogleAuthServiceInterface
import com.FreeRave.remindme.service.SessionRepository
import com.FreeRave.remindme.utils.CacheManager
import com.FreeRave.remindme.utils.NotificationUtils
import com.FreeRave.remindme.widget.UpcomingRemindersWidgetProvider
import com.facebook.login.LoginManager
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FirebaseSignOutGateway @Inject constructor(
    private val auth: FirebaseAuth,
    private val googleAuthService: GoogleAuthServiceInterface,
    private val preferences: UserPreferencesRepository,
    private val sessions: SessionRepository,
    private val geofenceService: GeofenceService,
    @ApplicationContext private val context: Context
) : SignOutGateway {
    override suspend fun endSession() {
        val previousUid = auth.currentUser?.uid
        endAuthenticatedSession(
            currentUid = { auth.currentUser?.uid },
            readCurrentSessionId = { preferences.currentSessionId.first() },
            deleteRemoteSession = { uid, sessionId -> sessions.deleteSession(sessionId, uid) },
            signOutFirebase = { auth.signOut() },
            clearLocalSessionId = { preferences.clearCurrentSessionId() },
            clearLocalAlerts = {
                if (!previousUid.isNullOrBlank()) {
                    NotificationUtils.clearNotificationsForUser(context, previousUid)
                }
                NotificationUtils.restoreNotifications(context)
                geofenceService.clearAll()
                CacheManager(context).clearAllCaches()
                UpcomingRemindersWidgetProvider.refreshAll(context)
            }
        )
    }

    override fun hasSession() = auth.currentUser != null

    override suspend fun clearProviderSessions() {
        // Attempt each provider independently, after the app session has ended.
        try {
            LoginManager.getInstance().logOut()
        } catch (_: RuntimeException) {
            /* Continue with Credential Manager cleanup. */
        }
        googleAuthService.clearCredentialState(context)
    }

    /**
     * Unified sign-out flow shared by App Lock fallback, MFA reauthentication reset,
     * and remote/revoked session termination. Returns true only if Firebase session ended.
     */
    suspend fun signOutCompletely(cleanupTimeoutMillis: Long = 5_000): Boolean {
        endSession()
        if (hasSession()) return false
        try {
            withContext(NonCancellable) {
                withTimeoutOrNull(cleanupTimeoutMillis) { clearProviderSessions() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            /* Local sign-out already completed. */
        }
        return !hasSession()
    }
}

/**
 * Removes the current device's remote session record on a best-effort bounded wait while still
 * authenticated, then unconditionally signs out Firebase and clears local session & alert state.
 */
internal suspend fun endAuthenticatedSession(
    currentUid: () -> String?,
    readCurrentSessionId: suspend () -> String?,
    deleteRemoteSession: suspend (uid: String, sessionId: String) -> Unit,
    signOutFirebase: () -> Unit,
    clearLocalSessionId: suspend () -> Unit,
    clearLocalAlerts: suspend () -> Unit = {},
    remoteTimeoutMillis: Long = 2_000
) {
    val uid = currentUid()
    if (!uid.isNullOrBlank()) {
        try {
            withTimeoutOrNull(remoteTimeoutMillis) {
                val sessionId = readCurrentSessionId()?.takeIf(String::isNotBlank) ?: return@withTimeoutOrNull
                if (currentUid() == uid) deleteRemoteSession(uid, sessionId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            /* Remote session cleanup must never block local sign-out. */
        }
    }
    signOutFirebase()
    try {
        withContext(NonCancellable) { clearLocalSessionId() }
    } catch (_: Exception) {
        /* Local preference cleanup is best effort after Firebase sign-out. */
    }
    try {
        withContext(NonCancellable) { clearLocalAlerts() }
    } catch (_: Exception) {
        /* Local alarm/geofence/cache cleanup is best effort after Firebase sign-out. */
    }
}
