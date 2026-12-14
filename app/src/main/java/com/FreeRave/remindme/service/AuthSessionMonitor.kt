package com.FreeRave.remindme.service

import android.os.SystemClock
import com.FreeRave.remindme.data.UserPreferencesRepository
import com.FreeRave.remindme.screens.auth.FirebaseSignOutGateway
import com.FreeRave.remindme.security.authNetworkCall
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Monitors signed-in session integrity across the application lifecycle:
 * 1. Verifies the account is still enabled and refresh tokens are not revoked on startup/foreground.
 * 2. Listens for server-confirmed remote deletion of this device's session record and signs out.
 */
@Singleton
class AuthSessionMonitor @Inject constructor(
    private val auth: FirebaseAuth,
    private val authService: FirebaseAuthServiceInterface,
    private val preferences: UserPreferencesRepository,
    private val sessionRepository: SessionRepository,
    private val signOutGateway: FirebaseSignOutGateway
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val verifyMutex = Mutex()
    private var lastVerifiedUid: String? = null
    private var lastVerifiedElapsedMillis: Long = 0L
    private var monitoringStarted = false

    @OptIn(ExperimentalCoroutinesApi::class)
    fun startMonitoring() {
        if (monitoringStarted) return
        monitoringStarted = true
        scope.launch {
            combine(
                authService.currentUserIdFlow(),
                preferences.currentSessionId,
                preferences.currentSessionConfirmed
            ) { uid, sessionId, confirmed ->
                Triple(uid, sessionId.orEmpty(), confirmed)
            }.distinctUntilChanged().flatMapLatest { (uid, sessionId, confirmed) ->
                if (uid.isBlank() || sessionId.isBlank() || !confirmed) {
                    emptyFlow()
                } else {
                    sessionRepository.observeSessionRevocation(uid, sessionId)
                }
            }.collect { revoked ->
                if (revoked) {
                    signOutGateway.signOutCompletely()
                }
            }
        }
    }

    fun verifyActiveAccount(force: Boolean = false, minIntervalMillis: Long = 5 * 60_000L) {
        val uid = auth.currentUser?.uid ?: return
        scope.launch {
            verifyMutex.withLock {
                val now = SystemClock.elapsedRealtime()
                if (!force && lastVerifiedUid == uid && now - lastVerifiedElapsedMillis < minIntervalMillis) {
                    return@withLock
                }
                val result = verifyFirebaseAccountIntegrity(
                    expectedUid = uid,
                    currentUid = { auth.currentUser?.uid },
                    reloadAndRefreshToken = {
                        val user = auth.currentUser?.takeIf { it.uid == uid } ?: return@verifyFirebaseAccountIntegrity
                        authNetworkCall(timeoutMillis = 10_000) {
                            user.reload().await()
                            user.getIdToken(true).await()
                        }
                    },
                    onRevoked = { signOutGateway.signOutCompletely() }
                )
                if (result == AccountVerificationResult.VALID) {
                    lastVerifiedUid = uid
                    lastVerifiedElapsedMillis = SystemClock.elapsedRealtime()
                    authService.notifyAuthStateChanged()
                }
            }
        }
    }
}

internal enum class AccountVerificationResult { VALID, REVOKED, SKIPPED, TRANSIENT_ERROR }

internal fun isAccountRevocationError(error: Exception): Boolean {
    if (error is FirebaseAuthInvalidUserException) return true
    val code = (error as? FirebaseAuthException)?.errorCode ?: return false
    return code in REVOKED_AUTH_ERROR_CODES
}

internal suspend fun verifyFirebaseAccountIntegrity(
    expectedUid: String,
    currentUid: () -> String?,
    reloadAndRefreshToken: suspend () -> Unit,
    onRevoked: suspend () -> Unit,
    isRevocation: (Exception) -> Boolean = ::isAccountRevocationError
): AccountVerificationResult {
    if (expectedUid.isBlank() || currentUid() != expectedUid) return AccountVerificationResult.SKIPPED
    return try {
        reloadAndRefreshToken()
        if (currentUid() == expectedUid) AccountVerificationResult.VALID else AccountVerificationResult.SKIPPED
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (isRevocation(e) && currentUid() == expectedUid) {
            onRevoked()
            AccountVerificationResult.REVOKED
        } else {
            AccountVerificationResult.TRANSIENT_ERROR
        }
    }
}

private val REVOKED_AUTH_ERROR_CODES = setOf(
    "ERROR_USER_DISABLED",
    "ERROR_USER_NOT_FOUND",
    "ERROR_USER_TOKEN_EXPIRED",
    "ERROR_INVALID_USER_TOKEN"
)
