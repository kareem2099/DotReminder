package com.FreeRave.remindme.service

import androidx.activity.ComponentActivity
import com.FreeRave.remindme.model.User
import com.google.firebase.auth.AuthCredential

interface FacebookSignInOnlyService {
    suspend fun signIn(
        activity: ComponentActivity,
        onSuccess: (User) -> Unit,
        onFailure: (Exception) -> Unit
    )

    fun requestCredential(
        activity: ComponentActivity,
        onCredential: (AuthCredential) -> Unit,
        onFailure: (Exception) -> Unit
    )

    fun clearPendingCallback() {}
}
