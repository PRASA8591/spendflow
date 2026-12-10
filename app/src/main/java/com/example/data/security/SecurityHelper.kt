package com.example.data.security

import android.content.Context
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.MessageDigest
import java.security.SecureRandom

object PinSecurityHelper {
    private val random = SecureRandom()

    fun generateSalt(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    fun hashPin(pin: String, salt: String): String {
        val normalized = pin.trim()
        val digest = MessageDigest.getInstance("SHA-256")
        val input = "$salt:$normalized".toByteArray(Charsets.UTF_8)
        // Multiple stretching rounds for brute-force resistance
        var current = digest.digest(input)
        repeat(1000) {
            digest.reset()
            current = digest.digest(current + input)
        }
        return current.joinToString("") { "%02x".format(it) }
    }

    fun verifyPin(pin: String, expectedHash: String?, salt: String?): Boolean {
        if (expectedHash.isNullOrBlank() || salt.isNullOrBlank()) return false
        val computed = hashPin(pin, salt)
        return MessageDigest.isEqual(
            computed.toByteArray(Charsets.UTF_8),
            expectedHash.toByteArray(Charsets.UTF_8)
        )
    }

    fun isValidPinFormat(pin: String): Boolean {
        val trimmed = pin.trim()
        return trimmed.length in 4..8 && trimmed.all { it.isDigit() }
    }

    fun shouldLockAfterResume(
        lastBackgroundAtMillis: Long,
        timeoutSeconds: Int,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (lastBackgroundAtMillis <= 0L) return false
        val effectiveTimeoutMs = timeoutSeconds.coerceAtLeast(0) * 1000L
        return (nowMillis - lastBackgroundAtMillis) >= effectiveTimeoutMs
    }
}

object BiometricAuthHelper {
    fun canAuthenticate(context: Context): Boolean {
        val manager = BiometricManager.from(context)
        val result = manager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
        )
        return result == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun promptBiometric(
        activity: FragmentActivity,
        title: String = "Unlock PrasaTek SpendFlow",
        subtitle: String = "Confirm your identity to access your finances",
        negativeButtonText: String = "Use PIN",
        onSuccess: () -> Unit,
        onError: (String) -> Unit = {}
    ) {
        if (!canAuthenticate(activity)) {
            onError("Biometric authentication is unavailable on this device.")
            return
        }
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                        errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_CANCELED
                    ) {
                        onError(errString.toString())
                    }
                }
            }
        )
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setNegativeButtonText(negativeButtonText)
            .build()
        prompt.authenticate(promptInfo)
    }
}
