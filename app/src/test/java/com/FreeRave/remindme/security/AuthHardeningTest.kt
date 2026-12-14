package com.FreeRave.remindme.security

import com.FreeRave.remindme.service.AccountVerificationResult
import com.FreeRave.remindme.service.GoogleCredentialSource
import com.FreeRave.remindme.service.verifyFirebaseAccountIntegrity
import com.FreeRave.remindme.service.verifyGoogleIdTokenNonce
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class AuthHardeningTest {

    private fun fakeJwtWithPayload(payloadJson: String): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val header = encoder.encodeToString("""{"alg":"RS256","typ":"JWT"}""".toByteArray())
        val payload = encoder.encodeToString(payloadJson.toByteArray())
        return "$header.$payload.signature"
    }

    @Test fun googleNonceGeneratorProducesUniqueSha256HexStrings() {
        val first = GoogleCredentialSource.generateHashedNonce()
        val second = GoogleCredentialSource.generateHashedNonce()
        assertEquals(64, first.length)
        assertEquals(64, second.length)
        assertNotEquals(first, second)
        assertTrue(first.matches(Regex("[0-9a-f]{64}")))
    }

    @Test fun googleIdTokenNonceVerificationMatchesExactNonceOnly() {
        val nonce = GoogleCredentialSource.generateHashedNonce()
        val validToken = fakeJwtWithPayload("""{"sub":"123","nonce":"$nonce"}""")
        val wrongNonceToken = fakeJwtWithPayload("""{"sub":"123","nonce":"different"}""")
        val missingNonceToken = fakeJwtWithPayload("""{"sub":"123"}""")

        assertTrue(verifyGoogleIdTokenNonce(validToken, nonce))
        assertFalse(verifyGoogleIdTokenNonce(wrongNonceToken, nonce))
        assertFalse(verifyGoogleIdTokenNonce(missingNonceToken, nonce))
        assertFalse(verifyGoogleIdTokenNonce("not-a-jwt", nonce))
        assertFalse(verifyGoogleIdTokenNonce(validToken, ""))
    }

    @Test fun accountIntegrityCheckTriggersSignOutOnRevocationErrorOnly() = runBlocking {
        var revokedCalls = 0
        val revokedResult = verifyFirebaseAccountIntegrity(
            expectedUid = "user-1",
            currentUid = { "user-1" },
            reloadAndRefreshToken = { throw IllegalStateException("revoked") },
            onRevoked = { revokedCalls++ },
            isRevocation = { true }
        )
        assertEquals(AccountVerificationResult.REVOKED, revokedResult)
        assertEquals(1, revokedCalls)

        val transientResult = verifyFirebaseAccountIntegrity(
            expectedUid = "user-1",
            currentUid = { "user-1" },
            reloadAndRefreshToken = { throw IllegalStateException("offline") },
            onRevoked = { revokedCalls++ },
            isRevocation = { false }
        )
        assertEquals(AccountVerificationResult.TRANSIENT_ERROR, transientResult)
        assertEquals(1, revokedCalls)
    }

    @Test fun accountIntegrityCheckSkipsWhenAccountChangedAndPropagatesCancellation() = runBlocking {
        var revokedCalls = 0
        var uid = "user-1"
        val skipped = verifyFirebaseAccountIntegrity(
            expectedUid = "user-1",
            currentUid = { uid },
            reloadAndRefreshToken = { uid = "user-2"; throw IllegalStateException("revoked") },
            onRevoked = { revokedCalls++ },
            isRevocation = { true }
        )
        assertEquals(AccountVerificationResult.TRANSIENT_ERROR, skipped)
        assertEquals(0, revokedCalls)

        try {
            verifyFirebaseAccountIntegrity(
                expectedUid = "user-1",
                currentUid = { "user-1" },
                reloadAndRefreshToken = { throw CancellationException("cancelled") },
                onRevoked = { revokedCalls++ }
            )
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            // Expected
        }
    }
}
