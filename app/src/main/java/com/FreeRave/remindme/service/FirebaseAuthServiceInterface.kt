package com.FreeRave.remindme.service

import com.FreeRave.remindme.model.User
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.flow.Flow

data class AuthSessionState(
    val userId: String = "",
    val requiresEmailVerification: Boolean = false
) {
    val isAuthenticated: Boolean get() = userId.isNotBlank()
}

internal fun FirebaseUser?.requiresEmailVerification(): Boolean {
    if (this == null) return false
    val hasPasswordProvider = providerData.any { it.providerId == EmailAuthProvider.PROVIDER_ID }
    return hasPasswordProvider && !email.isNullOrBlank() && !isEmailVerified
}

interface FirebaseAuthServiceInterface {
    fun getCurrentUserId(): String
    fun currentUserIdFlow(): Flow<String>
    fun currentAuthState(): AuthSessionState
    fun authStateFlow(): Flow<AuthSessionState>
    fun requiresEmailVerification(): Boolean
    fun notifyAuthStateChanged()
    fun getUserDisplayName(): String?
    suspend fun refreshCurrentUser()
    suspend fun sendPasswordResetEmail(email: String)
    suspend fun loginWithEmail(
        email: String,
        password: String,
        onSuccess: (User) -> Unit,
        onFailure: (Exception) -> Unit
    )
    suspend fun reauthenticateAndChangePassword(
        currentPassword: String,
        newPassword: String,
        onSuccess: () -> Unit,
        onFailure: (Exception) -> Unit
    )
}
