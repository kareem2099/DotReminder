package com.FreeRave.remindme.security.mfa

import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.FreeRave.remindme.data.UserPreferencesRepository
import com.FreeRave.remindme.screens.auth.FirebaseSignOutGateway
import com.FreeRave.remindme.security.AuthRateLimiter
import com.FreeRave.remindme.security.lock.AppLockSession
import com.FreeRave.remindme.service.FirebaseAuthServiceInterface
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
internal class MfaSettingsViewModel @Inject constructor(
    gateway: FirebaseMfaGateway,
    private val reauthentication: FirebaseReauthentication,
    auth: FirebaseAuthServiceInterface,
    preferences: UserPreferencesRepository,
    private val appLockSession: AppLockSession,
    private val signOutGateway: FirebaseSignOutGateway,
    rateLimiter: AuthRateLimiter
) : ViewModel() {
    val controller = MfaSettingsController(gateway, viewModelScope, rateLimiter)
    val state = controller.state
    val hiddenByAppLock get() = !appLockSession.controller.state.value.canReveal
    private var signingOut = false

    init {
        viewModelScope.launch { preferences.clearLegacyTwoFactorDemo() }
        viewModelScope.launch { auth.currentUserIdFlow().distinctUntilChanged().collect { controller.accountChanged() } }
    }

    fun reauthenticate(activity: ComponentActivity, provider: MfaProvider, password: String) {
        controller.reauthenticate(passwordAttempt = provider == MfaProvider.PASSWORD) {
            reauthentication.verify(activity, provider, password)
        }
    }

    fun signOutForReauthentication(onSignedOut: () -> Unit) {
        if (signingOut) return
        signingOut = true
        controller.clearSensitiveState()
        viewModelScope.launch {
            try {
                if (signOutGateway.signOutCompletely()) onSignedOut()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                /* Leave user on Account Security to retry if sign-out fails. */
            } finally {
                signingOut = false
            }
        }
    }

    override fun onCleared() {
        controller.clearSensitiveState()
    }
}
