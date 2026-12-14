package com.FreeRave.remindme.screens.auth

enum class RegistrationError { NETWORK, RATE_LIMIT, EMAIL_USED, WEAK_PASSWORD, ACCOUNT, PROFILE }

class RegistrationFailure(val reason: RegistrationError) : Exception()

class RegistrationDetails(val name: String, val email: String, val password: String) {
    override fun toString() = "RegistrationDetails(redacted)"
}

interface RegistrationGateway {
    suspend fun createAccount(details: RegistrationDetails): PendingRegistration
    suspend fun saveProfile(uid: String, name: String, email: String)
}

fun interface PendingRegistration {
    /** Returns null if the wait timed out and the same request can still be checked. */
    suspend fun awaitUid(): String?

    /** Cancels any pending lock attempt and cleans up an orphaned account if creation finishes after close. */
    fun abandon() {}
}
