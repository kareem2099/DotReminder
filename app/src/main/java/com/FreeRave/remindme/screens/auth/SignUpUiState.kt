package com.FreeRave.remindme.screens.auth

internal enum class SignUpStep { DETAILS, PROFILE, COMPLETE }

internal data class SignUpUiState(
    val name: String = "",
    val email: String = "",
    val password: String = "",
    val confirmation: String = "",
    val step: SignUpStep = SignUpStep.DETAILS,
    val submitted: Boolean = false,
    val busy: Boolean = false,
    val awaitingAccount: Boolean = false,
    val error: String? = null
)

internal enum class SignUpField { NAME, EMAIL, PASSWORD, CONFIRMATION }
