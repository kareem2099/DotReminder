package com.FreeRave.remindme.service

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.exceptions.GetCredentialException
import com.FreeRave.remindme.model.AuthProvider
import com.FreeRave.remindme.model.User
import com.FreeRave.remindme.security.awaitAuth
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GoogleAuthServiceImpl @Inject constructor(
    private val firebaseAuth: FirebaseAuth,
    private val credentialSource: GoogleCredentialSource
) : GoogleAuthServiceInterface {

    override suspend fun signInWithGoogleCredentialManager(
        context: Context,
        onSuccess: (User) -> Unit,
        onFailure: (Exception) -> Unit
    ) {
        try {
            val authCredential = credentialSource.credential(context)
            val authResult = firebaseAuth.signInWithCredential(authCredential).awaitAuth()

            authResult.user?.let { firebaseUser ->
                val user = User(
                    id = firebaseUser.uid,
                    name = firebaseUser.displayName ?: firebaseUser.email?.split("@")?.get(0) ?: "User",
                    email = firebaseUser.email ?: "",
                    photoUrl = firebaseUser.photoUrl?.toString(),
                    isEmailVerified = firebaseUser.isEmailVerified,
                    provider = AuthProvider.GOOGLE
                )
                onSuccess(user)
            } ?: onFailure(Exception("Firebase user not found after Google Sign-In."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialException) {
            onFailure(e)
        } catch (e: Exception) {
            onFailure(e)
        }
    }

    override suspend fun clearCredentialState(context: Context) {
        try {
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Credential-provider cleanup is best effort after Firebase sign-out.
        }
    }
}
