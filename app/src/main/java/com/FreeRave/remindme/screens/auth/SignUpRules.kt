package com.FreeRave.remindme.screens.auth

import com.FreeRave.remindme.utils.ValidationUtils

internal data class SignUpValidation(
    val nameInvalid: Boolean,
    val emailInvalid: Boolean,
    val passwordInvalid: Boolean,
    val confirmationInvalid: Boolean
) {
    val valid get() = !nameInvalid && !emailInvalid && !passwordInvalid && !confirmationInvalid
}

internal fun validateSignUp(state: SignUpUiState) = SignUpValidation(
    nameInvalid = !ValidationUtils.isValidName(state.name),
    emailInvalid = !ValidationUtils.isValidEmail(state.email.trim()),
    passwordInvalid = !ValidationUtils.isValidPassword(state.password),
    confirmationInvalid = state.confirmation.isEmpty() || state.confirmation != state.password
)
