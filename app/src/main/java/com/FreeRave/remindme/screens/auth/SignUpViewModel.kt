package com.FreeRave.remindme.screens.auth

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.FreeRave.remindme.R
import com.FreeRave.remindme.security.AuthRateLimiter
import com.FreeRave.remindme.service.FirebaseSignUpGateway
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

@HiltViewModel
class SignUpViewModel @Inject constructor(
    gateway: FirebaseSignUpGateway,
    rateLimiter: AuthRateLimiter,
    @ApplicationContext context: Context
) : ViewModel() {
    private val controller = SignUpController(gateway, viewModelScope, { error ->
        context.getString(
            when (error) {
                RegistrationError.NETWORK -> R.string.signup_network_error
                RegistrationError.RATE_LIMIT -> R.string.signup_rate_limit
                RegistrationError.EMAIL_USED -> R.string.signup_email_used
                RegistrationError.WEAK_PASSWORD -> R.string.signup_password_error
                RegistrationError.ACCOUNT -> R.string.signup_account_error
                RegistrationError.PROFILE -> R.string.signup_profile_error
            }
        )
    }, rateLimiter)

    internal val state = controller.state
    internal fun edit(field: SignUpField, value: String) = controller.edit(field, value)
    internal fun createAccount() = controller.createAccount()
    internal fun retryProfile() = controller.retryProfile()
    override fun onCleared() = controller.close()
}
