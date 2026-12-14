package com.FreeRave.remindme.screens.auth

import com.FreeRave.remindme.security.AuthRateLimiter
import com.FreeRave.remindme.security.RateLimitAction
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class SignUpController(
    private val gateway: RegistrationGateway,
    private val scope: CoroutineScope,
    private val message: (RegistrationError) -> String,
    private val rateLimiter: AuthRateLimiter? = null
) {
    private val mutableState = MutableStateFlow(SignUpUiState())
    val state = mutableState.asStateFlow()
    private var operation: Job? = null
    private var pendingRegistration: PendingRegistration? = null
    private var createdUid: String? = null

    fun edit(field: SignUpField, value: String) {
        val current = state.value
        if (current.busy || current.awaitingAccount || current.step != SignUpStep.DETAILS) return
        mutableState.value = when (field) {
            SignUpField.NAME -> current.copy(name = value)
            SignUpField.EMAIL -> current.copy(email = value)
            SignUpField.PASSWORD -> current.copy(password = value)
            SignUpField.CONFIRMATION -> current.copy(confirmation = value)
        }.copy(error = null)
    }

    fun createAccount() {
        val current = state.value
        if (current.busy || current.step != SignUpStep.DETAILS) return
        mutableState.value = current.copy(submitted = true, error = null)
        val pending = pendingRegistration
        if (pending == null) {
            if (!validateSignUp(current).valid) return
            if ((rateLimiter?.tryConsume(RateLimitAction.SIGN_UP) ?: 0L) > 0L) {
                fail(RegistrationError.RATE_LIMIT)
                return
            }
        }
        mutableState.value = state.value.copy(busy = true)
        operation = scope.launch {
            try {
                val creation = pending ?: gateway.createAccount(
                    RegistrationDetails(current.name.trim(), current.email.trim(), current.password)
                ).also { pendingRegistration = it }
                val uid = creation.awaitUid()
                currentCoroutineContext().ensureActive()
                if (uid == null) {
                    mutableState.value = state.value.copy(
                        awaitingAccount = true,
                        password = "",
                        confirmation = ""
                    )
                    fail(RegistrationError.NETWORK)
                    return@launch
                }
                check(uid.isNotBlank())
                pendingRegistration = null
                createdUid = uid
                mutableState.value = state.value.copy(
                    step = SignUpStep.PROFILE,
                    awaitingAccount = false,
                    password = "",
                    confirmation = "",
                    error = null
                )
                saveProfile()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                pendingRegistration = null
                mutableState.value = state.value.copy(awaitingAccount = false)
                val reason = (e as? RegistrationFailure)?.reason ?: RegistrationError.ACCOUNT
                if (reason == RegistrationError.RATE_LIMIT) {
                    rateLimiter?.recordServerRateLimit(RateLimitAction.SIGN_UP)
                }
                fail(reason)
            }
        }
    }

    fun retryProfile() {
        if (state.value.busy || state.value.step != SignUpStep.PROFILE) return
        mutableState.value = state.value.copy(busy = true, error = null)
        operation = scope.launch { saveProfile() }
    }

    private suspend fun saveProfile() {
        try {
            val current = state.value
            withTimeout(36_000) {
                gateway.saveProfile(
                    createdUid ?: throw RegistrationFailure(RegistrationError.PROFILE),
                    current.name.trim(),
                    current.email.trim()
                )
            }
            currentCoroutineContext().ensureActive()
            mutableState.value = state.value.copy(step = SignUpStep.COMPLETE, busy = false, error = null)
        } catch (_: TimeoutCancellationException) {
            fail(RegistrationError.PROFILE)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            fail(RegistrationError.PROFILE)
        }
    }

    private fun fail(error: RegistrationError) {
        mutableState.value = state.value.copy(busy = false, error = message(error))
    }

    fun close() {
        operation?.cancel()
        pendingRegistration?.abandon()
        pendingRegistration = null
        createdUid = null
        mutableState.value = SignUpUiState()
    }
}
