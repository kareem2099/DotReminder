package com.FreeRave.remindme.service

import android.content.Context
import com.FreeRave.remindme.model.User

interface GoogleAuthServiceInterface {
    /** Authenticates with Google using Android Credential Manager API. */
    suspend fun signInWithGoogleCredentialManager(
        context: Context,
        onSuccess: (User) -> Unit,
        onFailure: (Exception) -> Unit
    )

    /** Clears saved Google credential state from Android Credential Manager. */
    suspend fun clearCredentialState(context: Context)
}
