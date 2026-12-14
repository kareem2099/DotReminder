package com.FreeRave.remindme.screens.auth

import kotlinx.coroutines.*
import com.FreeRave.remindme.security.AuthRateLimiter
import com.FreeRave.remindme.security.InMemoryRateLimitStore
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class SignUpControllerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    @After fun closeScope() { scope.cancel() }

    private inner class Gateway : RegistrationGateway {
        var creates = 0
        var profiles = 0
        var createFailure: RegistrationError? = null
        var profileFailure = false
        var creationTimedOut = false
        var createGate: CompletableDeferred<Unit>? = null
        var lastDetails: RegistrationDetails? = null

        override suspend fun createAccount(details: RegistrationDetails): PendingRegistration {
            creates++
            lastDetails = details
            return PendingRegistration {
                createGate?.await()
                createFailure?.let { throw RegistrationFailure(it) }
                if (creationTimedOut) null else "email-user"
            }
        }

        override suspend fun saveProfile(uid: String, name: String, email: String) {
            profiles++
            assertEquals("email-user", uid)
            if (profileFailure) throw RegistrationFailure(RegistrationError.PROFILE)
        }
    }

    private fun controller(gateway: Gateway, limiter: AuthRateLimiter? = null) =
        SignUpController(gateway, scope, { it.name }, limiter).also {
        it.edit(SignUpField.NAME, "Kareem")
        it.edit(SignUpField.EMAIL, "user@example.com")
        it.edit(SignUpField.PASSWORD, "Strong-pass1")
        it.edit(SignUpField.CONFIRMATION, "Strong-pass1")
    }

    @Test fun invalidDetailsCannotCreateAnAccount() {
        val gateway = Gateway()
        val controller = controller(gateway)
        controller.edit(SignUpField.EMAIL, "not-an-email")
        controller.createAccount()
        assertEquals(0, gateway.creates)
        assertTrue(controller.state.value.submitted)
    }

    @Test fun validDetailsCreateAccountSaveProfileAndClearPasswords() {
        val gateway = Gateway()
        val controller = controller(gateway)
        controller.createAccount()
        assertEquals(1, gateway.creates)
        assertEquals(1, gateway.profiles)
        assertEquals(SignUpStep.COMPLETE, controller.state.value.step)
        assertEquals("", controller.state.value.password)
        assertEquals("", controller.state.value.confirmation)
    }

    @Test fun duplicateSubmitWhileBusyIsIgnored() {
        val gate = CompletableDeferred<Unit>()
        val gateway = Gateway().apply { createGate = gate }
        val controller = controller(gateway)
        controller.createAccount()
        assertTrue(controller.state.value.busy)
        controller.createAccount()
        assertEquals(1, gateway.creates)
        gate.complete(Unit)
        assertEquals(SignUpStep.COMPLETE, controller.state.value.step)
    }

    @Test fun accountCreationErrorReturnsToDetailsWithMessage() {
        val gateway = Gateway().apply { createFailure = RegistrationError.EMAIL_USED }
        val controller = controller(gateway)
        controller.createAccount()
        assertEquals(SignUpStep.DETAILS, controller.state.value.step)
        assertEquals(RegistrationError.EMAIL_USED.name, controller.state.value.error)
        assertFalse(controller.state.value.busy)
        assertEquals(0, gateway.profiles)
    }

    @Test fun profileFailureOffersRetryWithoutCreatingASecondAccount() {
        val gateway = Gateway().apply { profileFailure = true }
        val controller = controller(gateway)
        controller.createAccount()
        assertEquals(SignUpStep.PROFILE, controller.state.value.step)
        assertEquals(RegistrationError.PROFILE.name, controller.state.value.error)
        assertEquals(1, gateway.creates)
        assertEquals(1, gateway.profiles)
        assertEquals("", controller.state.value.password)

        gateway.profileFailure = false
        controller.retryProfile()
        assertEquals(SignUpStep.COMPLETE, controller.state.value.step)
        assertEquals(1, gateway.creates)
        assertEquals(2, gateway.profiles)
    }

    @Test fun creationTimeoutChecksTheSameRequestAndThenSavesProfile() {
        val gateway = Gateway().apply { creationTimedOut = true }
        val controller = controller(gateway, AuthRateLimiter(InMemoryRateLimitStore()) { 1_000L })
        controller.createAccount()

        assertTrue(controller.state.value.awaitingAccount)
        assertEquals(RegistrationError.NETWORK.name, controller.state.value.error)
        assertEquals("", controller.state.value.password)
        assertEquals(0, gateway.profiles)
        controller.edit(SignUpField.EMAIL, "another@example.com")
        assertEquals("user@example.com", controller.state.value.email)

        gateway.creationTimedOut = false
        controller.createAccount()

        assertEquals(1, gateway.creates)
        assertEquals(1, gateway.profiles)
        assertEquals(SignUpStep.COMPLETE, controller.state.value.step)
        assertFalse(controller.state.value.awaitingAccount)
    }

    @Test fun closingTheFormClearsCredentialsAndNeverLogsPasswords() {
        val controller = controller(Gateway())
        controller.close()
        assertEquals("", controller.state.value.password)
        assertEquals("", controller.state.value.confirmation)
        assertFalse(RegistrationDetails("Name", "user@example.com", "PRIVATE-PASSWORD").toString().contains("PRIVATE-PASSWORD"))
    }

    @Test fun closingAfterCreationTimeoutAbandonsPendingRegistration() {
        var abandoned = 0
        val gateway = object : RegistrationGateway {
            override suspend fun createAccount(details: RegistrationDetails) = object : PendingRegistration {
                override suspend fun awaitUid(): String? = null
                override fun abandon() { abandoned++ }
            }
            override suspend fun saveProfile(uid: String, name: String, email: String) {}
        }
        val controller = SignUpController(gateway, scope, { it.name }).also {
            it.edit(SignUpField.NAME, "Kareem")
            it.edit(SignUpField.EMAIL, "user@example.com")
            it.edit(SignUpField.PASSWORD, "Strong-pass1")
            it.edit(SignUpField.CONFIRMATION, "Strong-pass1")
        }
        controller.createAccount()
        assertTrue(controller.state.value.awaitingAccount)
        assertEquals(0, abandoned)
        controller.close()
        assertEquals(1, abandoned)
    }
}
