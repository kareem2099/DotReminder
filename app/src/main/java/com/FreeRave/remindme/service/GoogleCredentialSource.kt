package com.FreeRave.remindme.service

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.FreeRave.remindme.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.GoogleAuthProvider
import com.google.gson.JsonParser
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.inject.Inject

/** Shared by sign-in and account-bound reauthentication. Never signs a Firebase user in. */
class GoogleCredentialSource @Inject constructor() {
    suspend fun credential(context: Context): AuthCredential {
        val hashedNonce = generateHashedNonce()
        val option = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(false)
            .setServerClientId(context.getString(R.string.default_web_client_id))
            .setAutoSelectEnabled(false)
            .setNonce(hashedNonce)
            .build()
        val result = CredentialManager.create(context).getCredential(
            context,
            GetCredentialRequest.Builder().addCredentialOption(option).build()
        ).credential
        check(result is CustomCredential && result.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL)
        val idToken = GoogleIdTokenCredential.createFrom(result.data).idToken
        check(verifyGoogleIdTokenNonce(idToken, hashedNonce)) { "Google ID token nonce mismatch" }
        return GoogleAuthProvider.getCredential(idToken, null)
    }

    companion object {
        private val secureRandom = SecureRandom()

        internal fun generateHashedNonce(): String {
            val rawBytes = ByteArray(32)
            secureRandom.nextBytes(rawBytes)
            val digest = MessageDigest.getInstance("SHA-256").digest(rawBytes)
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}

internal fun verifyGoogleIdTokenNonce(idToken: String, expectedNonce: String): Boolean {
    if (expectedNonce.isBlank()) return false
    val parts = idToken.split('.')
    if (parts.size != 3) return false
    return try {
        val payloadBytes = Base64.getUrlDecoder().decode(parts[1])
        val payload = JsonParser.parseString(String(payloadBytes, Charsets.UTF_8)).asJsonObject
        val nonceElement = payload.get("nonce")
        val tokenNonce = if (nonceElement != null && nonceElement.isJsonPrimitive) nonceElement.asString else ""
        tokenNonce.isNotEmpty() && MessageDigest.isEqual(
            tokenNonce.toByteArray(Charsets.UTF_8),
            expectedNonce.toByteArray(Charsets.UTF_8)
        )
    } catch (_: Exception) {
        false
    }
}
