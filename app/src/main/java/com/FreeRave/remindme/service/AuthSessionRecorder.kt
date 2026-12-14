package com.FreeRave.remindme.service

import android.os.SystemClock
import com.FreeRave.remindme.data.UserPreferencesRepository
import com.FreeRave.remindme.model.Session
import com.FreeRave.remindme.model.User
import com.FreeRave.remindme.security.authNetworkCall
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Metadata can finish after the login screen is removed, without delaying authenticated navigation. */
@Singleton
class AuthSessionRecorder @Inject constructor(
    private val auth: FirebaseAuth,
    private val preferences: UserPreferencesRepository,
    private val sessions: SessionRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writes = Mutex()
    private var lastTouchUid: String? = null
    private var lastTouchElapsedMillis: Long = 0L

    fun record(uid: String, rememberedEmail: String?, profile: User? = null) {
        scope.launch {
            writes.withLock {
                if (profile != null && auth.currentUser?.uid == uid) {
                    try {
                        authNetworkCall { sessions.upsertUserProfile(profile, uid) }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        /* Profile sync is best effort and must not invalidate sign-in. */
                    }
                }
                persistAuthSession(
                    uid = uid,
                    currentUid = { auth.currentUser?.uid },
                    saveEmail = {
                        if (rememberedEmail != null && preferences.rememberMeEnabled.first()) {
                            preferences.saveRememberedEmail(rememberedEmail)
                        }
                    },
                    saveSessionId = { id -> preferences.saveCurrentSessionId(id, confirmedRemote = false) },
                    saveRemote = { id ->
                        if (sessions.saveSession(Session.createForCurrentDevice(id), uid)) {
                            preferences.markCurrentSessionConfirmed(id)
                        }
                    }
                )
                if (auth.currentUser?.uid == uid) {
                    lastTouchUid = uid
                    lastTouchElapsedMillis = SystemClock.elapsedRealtime()
                }
            }
        }
    }

    fun touchActiveSession(
        minIntervalMillis: Long = 5 * 60_000L,
        onSessionRevoked: suspend () -> Unit = {}
    ) {
        val uid = auth.currentUser?.uid ?: return
        scope.launch {
            var revoked = false
            writes.withLock {
                val now = SystemClock.elapsedRealtime()
                if (lastTouchUid == uid && now - lastTouchElapsedMillis < minIntervalMillis) return@withLock
                val confirmedRemote = try {
                    preferences.currentSessionConfirmed.first()
                } catch (_: Exception) {
                    false
                }
                val touched = touchAuthSession(
                    uid = uid,
                    currentUid = { auth.currentUser?.uid },
                    readSessionId = { preferences.currentSessionId.first() },
                    updateRemote = { id ->
                        when (sessions.updateLastActive(id, uid)) {
                            SessionTouchResult.UPDATED -> {
                                if (!confirmedRemote) preferences.markCurrentSessionConfirmed(id)
                                true
                            }
                            SessionTouchResult.REVOKED -> {
                                if (confirmedRemote) revoked = true
                                false
                            }
                            SessionTouchResult.FAILED -> false
                        }
                    }
                )
                if (touched) {
                    lastTouchUid = uid
                    lastTouchElapsedMillis = now
                }
            }
            if (revoked && auth.currentUser?.uid == uid) {
                onSessionRevoked()
            }
        }
    }
}

internal suspend fun persistAuthSession(
    uid: String,
    currentUid: () -> String?,
    saveEmail: suspend () -> Unit,
    saveSessionId: suspend (String) -> Unit,
    saveRemote: suspend (String) -> Unit
) {
    if (currentUid() != uid) return
    try {
        authNetworkCall { saveEmail() }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        /* Remembering an email is optional. */
    }
    if (currentUid() != uid) return
    try {
        authNetworkCall {
            val sessionId = UUID.randomUUID().toString()
            saveSessionId(sessionId)
            if (currentUid() == uid) saveRemote(sessionId)
        }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        /* Session metadata must not invalidate a successful sign-in. */
    }
}

internal suspend fun touchAuthSession(
    uid: String,
    currentUid: () -> String?,
    readSessionId: suspend () -> String?,
    updateRemote: suspend (String) -> Boolean
): Boolean {
    if (uid.isBlank() || currentUid() != uid) return false
    return try {
        authNetworkCall {
            val sessionId = readSessionId()?.takeIf(String::isNotBlank) ?: return@authNetworkCall false
            if (currentUid() != uid) return@authNetworkCall false
            updateRemote(sessionId)
        }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        false
    }
}
