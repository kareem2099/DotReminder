package com.FreeRave.remindme.service

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.inject.Inject
import javax.inject.Singleton

enum class BiometricAvailability {
    AVAILABLE,
    NO_HARDWARE,
    HARDWARE_UNAVAILABLE,
    NONE_ENROLLED,
    UNSUPPORTED
}

class BiometricKeyInvalidatedException : IllegalStateException("Biometric keystore key was invalidated")

@Singleton
class BiometricAuthManager @Inject constructor() {

    fun getBiometricAvailability(context: Context): BiometricAvailability {
        val biometricManager = BiometricManager.from(context)
        return when (biometricManager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)) {
            BiometricManager.BIOMETRIC_SUCCESS -> BiometricAvailability.AVAILABLE
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> BiometricAvailability.NO_HARDWARE
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> BiometricAvailability.HARDWARE_UNAVAILABLE
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricAvailability.NONE_ENROLLED
            BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED,
            BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED,
            BiometricManager.BIOMETRIC_STATUS_UNKNOWN -> BiometricAvailability.UNSUPPORTED
            else -> BiometricAvailability.UNSUPPORTED
        }
    }

    /**
     * Regenerates the hardware-backed biometric key after a fresh verified server sign-in
     * so future unlocks work even if OS biometrics were re-enrolled while signed out.
     */
    fun resetBiometricKey() {
        try {
            deleteKey()
            generateKey()
        } catch (_: Exception) {
            // Best effort; enrollment or next unlock will handle missing hardware/keys safely.
        }
    }

    /**
     * Prompts with a hardware-backed [BiometricPrompt.CryptoObject] so authentication is
     * cryptographically verified by Android Keystore and automatically invalidated when
     * OS biometric enrollments change.
     *
     * @param recreateKeyIfInvalidated true during initial App Lock setup; false during unlock/disable
     *   so newly added OS fingerprints cannot silently unlock an existing protected session.
     * @throws BiometricKeyInvalidatedException when [recreateKeyIfInvalidated] is false and the
     *   Keystore key was invalidated by a biometric enrollment change.
     */
    fun authenticate(
        activity: FragmentActivity,
        title: String = "Biometric Login",
        subtitle: String = "Log in using your biometric credential",
        negativeButtonText: String = "Cancel",
        recreateKeyIfInvalidated: Boolean = false,
        onSuccess: () -> Unit,
        onFailedAttempt: () -> Unit,
        onError: (errorCode: Int, errString: CharSequence) -> Unit
    ): BiometricPrompt {
        val cipher = prepareEncryptionCipher(recreateKeyIfInvalidated)
        val executor = ContextCompat.getMainExecutor(activity)
        val biometricPrompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    onError(errorCode, errString)
                }

                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    val verifiedCipher = result.cryptoObject?.cipher
                    if (verifiedCipher == null || !verifyHardwareUnlock(verifiedCipher)) {
                        onError(BiometricPrompt.ERROR_CANCELED, "Cryptographic verification failed")
                        return
                    }
                    onSuccess()
                }

                override fun onAuthenticationFailed() {
                    super.onAuthenticationFailed()
                    onFailedAttempt()
                }
            }
        )

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setNegativeButtonText(negativeButtonText)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()

        biometricPrompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
        return biometricPrompt
    }

    private fun prepareEncryptionCipher(recreateIfInvalidated: Boolean): Cipher {
        val key = getExistingKey() ?: generateKey()
        return try {
            Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }
        } catch (_: KeyPermanentlyInvalidatedException) {
            if (!recreateIfInvalidated) throw BiometricKeyInvalidatedException()
            deleteKey()
            val freshKey = generateKey()
            Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, freshKey) }
        }
    }

    private fun verifyHardwareUnlock(cipher: Cipher): Boolean = try {
        cipher.doFinal(VERIFICATION_CHALLENGE).isNotEmpty()
    } catch (_: Exception) {
        false
    }

    private fun getExistingKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun deleteKey() {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
    }

    private fun generateKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }

        generator.init(builder.build())
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "dotreminder_app_lock_v1"
        private const val TRANSFORMATION =
            "${KeyProperties.KEY_ALGORITHM_AES}/${KeyProperties.BLOCK_MODE_GCM}/${KeyProperties.ENCRYPTION_PADDING_NONE}"
        private val VERIFICATION_CHALLENGE = "dotreminder-biometric-verify".toByteArray()
    }
}
