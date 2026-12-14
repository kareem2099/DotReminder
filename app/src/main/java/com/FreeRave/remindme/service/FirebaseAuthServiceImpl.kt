package com.FreeRave.remindme.service

import com.FreeRave.remindme.model.User
import com.FreeRave.remindme.security.awaitAuth
import com.FreeRave.remindme.security.mfa.FirebaseMfaChallenge
import com.FreeRave.remindme.security.mfa.MfaRequired
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthMultiFactorException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

class FirebaseAuthServiceImpl @Inject constructor(
    private val firebaseAuth: FirebaseAuth
) : FirebaseAuthServiceInterface {

    private val stateRefreshSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override fun getCurrentUserId(): String = firebaseAuth.currentUser?.uid ?: ""

    override fun requiresEmailVerification(): Boolean = firebaseAuth.currentUser.requiresEmailVerification()

    override fun currentAuthState(): AuthSessionState {
        val user = firebaseAuth.currentUser
        return AuthSessionState(
            userId = user?.uid ?: "",
            requiresEmailVerification = user.requiresEmailVerification()
        )
    }

    override fun authStateFlow(): Flow<AuthSessionState> = callbackFlow {
        fun emitCurrent() { trySend(currentAuthState()) }
        val authListener = FirebaseAuth.AuthStateListener { emitCurrent() }
        val tokenListener = FirebaseAuth.IdTokenListener { emitCurrent() }
        firebaseAuth.addAuthStateListener(authListener)
        firebaseAuth.addIdTokenListener(tokenListener)
        val refreshJob = launch { stateRefreshSignal.collect { emitCurrent() } }
        emitCurrent()
        awaitClose {
            refreshJob.cancel()
            firebaseAuth.removeAuthStateListener(authListener)
            firebaseAuth.removeIdTokenListener(tokenListener)
        }
    }.distinctUntilChanged()

    override fun currentUserIdFlow(): Flow<String> =
        authStateFlow().map { it.userId }.distinctUntilChanged()

    override fun notifyAuthStateChanged() {
        stateRefreshSignal.tryEmit(Unit)
    }

    override fun getUserDisplayName(): String? {
        val user = firebaseAuth.currentUser ?: return null
        val rawName = user.displayName?.takeIf { it.isNotBlank() }
            ?: user.email?.split("@")?.getOrNull(0)?.takeIf { it.isNotBlank() }
            ?: return null

        val parts = rawName.trim().split("\\s+".toRegex())
        return if (parts.size >= 2) "${parts[0]} ${parts[1]}" else parts.firstOrNull() ?: rawName
    }

    override suspend fun refreshCurrentUser() {
        firebaseAuth.currentUser?.reload()?.awaitAuth()
        notifyAuthStateChanged()
    }

    override suspend fun sendPasswordResetEmail(email: String) {
        firebaseAuth.sendPasswordResetEmail(email).awaitAuth()
    }

    override suspend fun loginWithEmail(
        email: String,
        password: String,
        onSuccess: (User) -> Unit,
        onFailure: (Exception) -> Unit
    ) {
        try {
            val authResult = firebaseAuth.signInWithEmailAndPassword(email, password).awaitAuth()
            authResult.user?.let { firebaseUser ->
                val user = User(
                    id = firebaseUser.uid,
                    email = firebaseUser.email ?: "",
                    name = firebaseUser.displayName ?: "",
                    photoUrl = firebaseUser.photoUrl?.toString(),
                    isEmailVerified = firebaseUser.isEmailVerified
                )
                onSuccess(user)
            } ?: onFailure(Exception("User not found"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onFailure(e)
        }
    }

    override suspend fun reauthenticateAndChangePassword(
        currentPassword: String,
        newPassword: String,
        onSuccess: () -> Unit,
        onFailure: (Exception) -> Unit
    ) {
        try {
            val user = firebaseAuth.currentUser ?: throw Exception("No user logged in")
            val email = user.email ?: throw Exception("User email not found")
            val credential = EmailAuthProvider.getCredential(email, currentPassword)

            try {
                user.reauthenticate(credential).awaitAuth()
            } catch (e: FirebaseAuthMultiFactorException) {
                onFailure(
                    MfaRequired(
                        FirebaseMfaChallenge(e.resolver, user.uid, afterVerified = { verified ->
                            verified.updatePassword(newPassword).awaitAuth()
                        })
                    )
                )
                return
            }

            user.updatePassword(newPassword).awaitAuth()
            onSuccess()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onFailure(e)
        }
    }
}
