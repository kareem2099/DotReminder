package com.FreeRave.remindme.service

import com.FreeRave.remindme.model.User
import com.FreeRave.remindme.screens.auth.*
import com.FreeRave.remindme.security.AuthNetworkTimeout
import com.FreeRave.remindme.security.authNetworkCall
import com.FreeRave.remindme.security.awaitAuth
import com.FreeRave.remindme.security.lock.AppLockSession
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.userProfileChangeRequest
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FirebaseSignUpGateway @Inject constructor(
    private val primary: FirebaseAuth,
    private val firestore: FirebaseFirestore,
    private val appLock: AppLockSession,
    private val sessionRecorder: AuthSessionRecorder,
    private val biometricAuthManager: BiometricAuthManager
) : RegistrationGateway {

    override suspend fun createAccount(details: RegistrationDetails): PendingRegistration = registrationCall {
        if (primary.currentUser != null) throw RegistrationFailure(RegistrationError.ACCOUNT)
        // Register the sign-in attempt BEFORE starting Firebase creation to prevent race conditions.
        val attempt = appLock.controller.beginSignIn()
        val abandoned = AtomicBoolean(false)
        val creation = try {
            primary.createUserWithEmailAndPassword(details.email, details.password)
        } catch (error: Exception) {
            appLock.controller.cancelSignIn(attempt)
            throw error
        }

        // If the user abandons the screen after a timeout and Firebase completes later,
        // sign out the orphaned unprofiled account immediately.
        creation.addOnCompleteListener { task ->
            if (abandoned.get() && task.isSuccessful) {
                val createdUid = task.result?.user?.uid
                if (createdUid != null && primary.currentUser?.uid == createdUid) {
                    primary.signOut()
                }
            }
        }

        object : PendingRegistration {
            override suspend fun awaitUid(): String? = registrationCall awaitCreation@{
                if (abandoned.get()) throw RegistrationFailure(RegistrationError.ACCOUNT)
                try {
                    val result = try {
                        creation.awaitAuth()
                    } catch (_: AuthNetworkTimeout) {
                        // Keep the sign-in attempt active while the same creation task can still be retried.
                        return@awaitCreation null
                    }
                    val uid = result.user?.uid ?: throw RegistrationFailure(RegistrationError.ACCOUNT)
                    if (abandoned.get() || primary.currentUser?.uid != uid) {
                        if (abandoned.get() && primary.currentUser?.uid == uid) primary.signOut()
                        appLock.controller.cancelSignIn(attempt)
                        throw RegistrationFailure(RegistrationError.ACCOUNT)
                    }
                    appLock.controller.verifiedSignIn(uid, attempt)
                    biometricAuthManager.resetBiometricKey()
                    sessionRecorder.record(uid, rememberedEmail = null)
                    uid
                } catch (error: Exception) {
                    appLock.controller.cancelSignIn(attempt)
                    throw error
                }
            }

            override fun abandon() {
                if (!abandoned.compareAndSet(false, true)) return
                appLock.controller.cancelSignIn(attempt)
                if (creation.isComplete && creation.isSuccessful) {
                    val createdUid = creation.result?.user?.uid
                    if (createdUid != null && primary.currentUser?.uid == createdUid) {
                        primary.signOut()
                    }
                }
            }
        }
    }

    override suspend fun saveProfile(uid: String, name: String, email: String) = registrationCall {
        val user = primary.currentUser ?: throw RegistrationFailure(RegistrationError.PROFILE)
        if (user.uid != uid || !user.email.equals(email, ignoreCase = true)) {
            throw RegistrationFailure(RegistrationError.PROFILE)
        }
        val profile = User(id = uid, name = name, email = email, isEmailVerified = user.isEmailVerified)
        firestore.collection("users").document(uid).set(profile.toMap(), SetOptions.merge()).awaitAuth()
        if (primary.currentUser?.uid != uid) throw RegistrationFailure(RegistrationError.PROFILE)
        try {
            authNetworkCall(timeoutMillis = 5_000) {
                user.updateProfile(userProfileChangeRequest { displayName = name }).await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The name is already saved in Firestore.
        }
        Unit
    }
}

private fun registrationError(error: Exception): RegistrationError = when (error) {
    is RegistrationFailure -> error.reason
    is AuthNetworkTimeout, is FirebaseNetworkException -> RegistrationError.NETWORK
    is FirebaseTooManyRequestsException -> RegistrationError.RATE_LIMIT
    is FirebaseAuthException -> when (error.errorCode) {
        "ERROR_EMAIL_ALREADY_IN_USE", "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL" -> RegistrationError.EMAIL_USED
        "ERROR_WEAK_PASSWORD", "ERROR_PASSWORD_DOES_NOT_MEET_REQUIREMENTS" -> RegistrationError.WEAK_PASSWORD
        "ERROR_TOO_MANY_REQUESTS" -> RegistrationError.RATE_LIMIT
        else -> RegistrationError.ACCOUNT
    }
    else -> RegistrationError.ACCOUNT
}

private suspend fun <T> registrationCall(block: suspend () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (error: Exception) {
    throw RegistrationFailure(registrationError(error))
}
