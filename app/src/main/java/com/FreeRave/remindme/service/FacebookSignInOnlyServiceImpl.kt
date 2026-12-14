package com.FreeRave.remindme.service

import androidx.activity.ComponentActivity
import com.FreeRave.remindme.model.AuthProvider
import com.FreeRave.remindme.model.User
import com.FreeRave.remindme.security.awaitAuth
import com.FreeRave.remindme.security.mfa.MfaCancelled
import com.facebook.CallbackManager
import com.facebook.FacebookCallback
import com.facebook.FacebookException
import com.facebook.login.LoginManager
import com.facebook.login.LoginResult
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.FacebookAuthProvider
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Singleton
class FacebookSignInOnlyServiceImpl @Inject constructor(
    private val firebaseAuth: FirebaseAuth
) : FacebookSignInOnlyService {
    private val callbackManager = CallbackManager.Factory.create()

    override fun requestCredential(
        activity: ComponentActivity,
        onCredential: (AuthCredential) -> Unit,
        onFailure: (Exception) -> Unit
    ) {
        val loginManager = LoginManager.getInstance()
        loginManager.unregisterCallback(callbackManager)
        loginManager.registerCallback(callbackManager, object : FacebookCallback<LoginResult> {
            override fun onSuccess(result: LoginResult) {
                loginManager.unregisterCallback(callbackManager)
                onCredential(FacebookAuthProvider.getCredential(result.accessToken.token))
            }

            override fun onCancel() {
                loginManager.unregisterCallback(callbackManager)
                onFailure(MfaCancelled())
            }

            override fun onError(error: FacebookException) {
                loginManager.unregisterCallback(callbackManager)
                onFailure(error)
            }
        })
        // Modern AndroidX Activity Result API (no deprecated Activity.onActivityResult forwarding).
        loginManager.logInWithReadPermissions(activity, callbackManager, listOf("email", "public_profile"))
    }

    override fun clearPendingCallback() {
        try {
            LoginManager.getInstance().unregisterCallback(callbackManager)
        } catch (_: RuntimeException) {
            /* Ignore if SDK isn't initialized. */
        }
    }

    override suspend fun signIn(
        activity: ComponentActivity,
        onSuccess: (User) -> Unit,
        onFailure: (Exception) -> Unit
    ) {
        try {
            val credential = suspendCancellableCoroutine<AuthCredential> { continuation ->
                continuation.invokeOnCancellation { clearPendingCallback() }
                requestCredential(
                    activity,
                    onCredential = { if (continuation.isActive) continuation.resume(it) },
                    onFailure = { if (continuation.isActive) continuation.resumeWithException(it) }
                )
            }
            val user = firebaseAuth.signInWithCredential(credential).awaitAuth().user
                ?: throw IllegalStateException()
            onSuccess(
                User(
                    id = user.uid,
                    name = user.displayName.orEmpty(),
                    email = user.email.orEmpty(),
                    photoUrl = user.photoUrl?.toString(),
                    isEmailVerified = user.isEmailVerified,
                    provider = AuthProvider.FACEBOOK
                )
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            onFailure(error)
        }
    }
}
