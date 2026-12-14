package com.FreeRave.remindme.security

import com.FreeRave.remindme.model.User
import com.FreeRave.remindme.screens.ai.*
import com.FreeRave.remindme.screens.auth.*
import com.FreeRave.remindme.security.mfa.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class AuthRateLimiterTest {

    @Test fun signUpEnforcesMinIntervalWindowAndDailyCap() {
        var now = 1_000_000L
        val limiter = AuthRateLimiter(InMemoryRateLimitStore()) { now }

        // 1st attempt allowed
        assertEquals(0L, limiter.tryConsume(RateLimitAction.SIGN_UP))
        // Immediately blocked for 5s
        assertEquals(5_000L, limiter.tryConsume(RateLimitAction.SIGN_UP))

        // Consume remaining 4 slots in the 1-hour window (total 5/hour)
        repeat(4) {
            now += 5_000L
            assertEquals(0L, limiter.tryConsume(RateLimitAction.SIGN_UP))
        }

        // 6th attempt is blocked by the 1-hour window cap
        now += 5_000L
        val windowWait = limiter.tryConsume(RateLimitAction.SIGN_UP)
        assertTrue("Expected > 50 minutes remaining, got $windowWait", windowWait > 50 * 60_000L)

        // Advance past 1-hour window -> 5 more allowed (total 10/day)
        now += 61 * 60_000L
        repeat(5) {
            now += 5_000L
            assertEquals(0L, limiter.tryConsume(RateLimitAction.SIGN_UP))
        }

        // 11th attempt within 24 hours is blocked by daily cap (10/day)
        now += 61 * 60_000L
        val dailyWait = limiter.tryConsume(RateLimitAction.SIGN_UP)
        assertTrue("Expected multi-hour daily wait, got $dailyWait", dailyWait > 20L * 60 * 60_000L)
    }

    @Test fun loginFailuresTriggerProgressiveBackoffAndResetOnSuccess() {
        var now = 5_000_000L
        val limiter = AuthRateLimiter(InMemoryRateLimitStore()) { now }

        repeat(4) {
            assertEquals(0L, limiter.recordFailure(RateLimitAction.LOGIN))
            assertEquals(0L, limiter.remainingWaitMillis(RateLimitAction.LOGIN))
        }
        // 5th failure triggers 30s lockout
        assertEquals(30_000L, limiter.recordFailure(RateLimitAction.LOGIN))
        assertEquals(30_000L, limiter.remainingWaitMillis(RateLimitAction.LOGIN))

        // Next failure after lockout escalates to 60s
        now += 30_000L
        assertEquals(60_000L, limiter.recordFailure(RateLimitAction.LOGIN))

        // Successful login resets strikes and lockout
        limiter.reset(RateLimitAction.LOGIN)
        assertEquals(0L, limiter.remainingWaitMillis(RateLimitAction.LOGIN))
        assertEquals(0L, limiter.recordFailure(RateLimitAction.LOGIN))
    }

    @Test fun backwardsClockManipulationCannotBypassActiveRateLimits() {
        var now = 10_000_000L
        val store = InMemoryRateLimitStore()
        val limiter = AuthRateLimiter(store) { now }

        assertEquals(0L, limiter.tryConsume(RateLimitAction.PASSWORD_RESET))
        // Move clock backwards by 1 hour — must STILL block for at least 60s
        now -= 60 * 60_000L
        assertTrue(limiter.remainingWaitMillis(RateLimitAction.PASSWORD_RESET) >= 60_000L)
    }

    @Test fun passwordActionsCountRejectedCredentialsAndServerThrottling() {
        val limiter = AuthRateLimiter(InMemoryRateLimitStore()) { 5_000_000L }
        val wrongPassword = "ERROR_WRONG_PASSWORD"

        for (action in listOf(RateLimitAction.LOGIN, RateLimitAction.PASSWORD_CHANGE)) {
            repeat(action.maxInWindow) {
                assertFalse(limiter.recordAuthFailure(action, java.io.IOException("Offline"), passwordAttempt = true))
                assertFalse(limiter.recordAuthFailure(action, AuthNetworkTimeout(), passwordAttempt = true))
                assertFalse(limiter.recordAuthFailure(action, passwordAttempt = true, firebaseErrorCode = "ERROR_WEAK_PASSWORD"))
                assertFalse(limiter.recordAuthFailure(action, passwordAttempt = false, firebaseErrorCode = wrongPassword))
            }
            assertEquals(0L, limiter.remainingWaitMillis(action))
            repeat(action.maxInWindow - 1) {
                assertFalse(limiter.recordAuthFailure(action, passwordAttempt = true, firebaseErrorCode = wrongPassword))
            }
            assertTrue(limiter.recordAuthFailure(action, passwordAttempt = true, firebaseErrorCode = wrongPassword))
            limiter.reset(action)
            assertTrue(limiter.recordAuthFailure(action, passwordAttempt = false, firebaseErrorCode = null, throttledByFirebase = true))
        }
    }

    @Test fun signUpRateLimitPersistsAcrossControllerRecreation() {
        var now = 1_000_000L
        val store = InMemoryRateLimitStore()
        val limiter = AuthRateLimiter(store) { now }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var creates = 0
            val gateway = object : RegistrationGateway {
                override suspend fun createAccount(details: RegistrationDetails): PendingRegistration {
                    creates++
                    throw RegistrationFailure(RegistrationError.NETWORK)
                }
                override suspend fun saveProfile(uid: String, name: String, email: String) {}
            }
            val first = SignUpController(gateway, scope, { it.name }, limiter)
            first.edit(SignUpField.NAME, "Kareem")
            first.edit(SignUpField.EMAIL, "user@example.com")
            first.edit(SignUpField.PASSWORD, "Strong-pass1")
            first.edit(SignUpField.CONFIRMATION, "Strong-pass1")
            first.createAccount()
            assertEquals(1, creates)

            // Reopen SignUpScreen immediately (fresh controller with same persistent limiter)
            val reopened = SignUpController(gateway, scope, { it.name }, limiter)
            reopened.edit(SignUpField.NAME, "Kareem")
            reopened.edit(SignUpField.EMAIL, "user@example.com")
            reopened.edit(SignUpField.PASSWORD, "Strong-pass1")
            reopened.edit(SignUpField.CONFIRMATION, "Strong-pass1")
            reopened.createAccount()
            assertEquals(1, creates)
            assertEquals(RegistrationError.RATE_LIMIT.name, reopened.state.value.error)
        } finally {
            scope.cancel()
        }
    }

    @Test fun mfaChallengeEnforcesBruteForceLockoutAfterFiveInvalidCodes() {
        var now = 1_000_000L
        val limiter = AuthRateLimiter(InMemoryRateLimitStore()) { now }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var calls = 0
            val challenge = object : MfaChallenge {
                override val factors = listOf(MfaFactor("f1", "Authenticator"))
                override suspend fun verify(factorId: String, code: String): User {
                    calls++
                    throw MfaFailure(MfaError.INVALID_CODE)
                }
            }
            val controller = MfaChallengeController(scope, {}, {}, limiter)
            controller.present(challenge)
            repeat(4) {
                controller.verify("111111")
                assertEquals(MfaError.INVALID_CODE, controller.state.value?.error)
            }
            // 5th failure locks out
            controller.verify("111111")
            assertEquals(MfaError.RATE_LIMIT, controller.state.value?.error)
            assertEquals(5, calls)

            // 6th attempt is rejected locally without calling Firebase
            controller.verify("111111")
            assertEquals(5, calls)
            assertEquals(MfaError.RATE_LIMIT, controller.state.value?.error)
        } finally {
            scope.cancel()
        }
    }

    @Test fun aiChatControllerThrottlesRapidSpamAndServer429() = runBlocking {
        var now = 1_000_000L
        val limiter = AuthRateLimiter(InMemoryRateLimitStore()) { now }
        var gatewayCalls = 0
        var failWith429 = false
        val controller = AiChatController(
            gateway = {
                gatewayCalls++
                if (failWith429) throw AiChatException(AiChatError.RATE_LIMIT)
                AiChatReply(text = "OK")
            },
            rateLimiter = limiter
        )

        controller.updateInput("First message")
        controller.send()
        assertEquals(1, gatewayCalls)

        // Immediate rapid second send within 2s is blocked locally
        controller.updateInput("Spam message")
        controller.send()
        assertEquals(1, gatewayCalls)
        assertEquals(AiChatError.RATE_LIMIT, controller.state.value.error)

        // After 2s, send reaches gateway; server 429 triggers 30s local cooldown
        now += 2_000L
        failWith429 = true
        controller.send()
        assertEquals(2, gatewayCalls)
        assertEquals(AiChatError.RATE_LIMIT, controller.state.value.error)

        now += 5_000L
        failWith429 = false
        controller.retry()
        assertEquals(2, gatewayCalls) // Still blocked locally by server-429 backoff
    }
}
