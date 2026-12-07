package com.example.security

import com.google.crypto.tink.subtle.Base64
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class PinHashRecord(
    val saltBase64: String,
    val hashBase64: String,
    val iterations: Int,
)

enum class AppLockTimeoutOption(val seconds: Long, val label: String) {
    IMMEDIATE(0L, "Immediately"),
    THIRTY_SECONDS(30L, "30 seconds"),
    ONE_MINUTE(60L, "1 minute"),
    FIVE_MINUTES(300L, "5 minutes"),
    FIFTEEN_MINUTES(900L, "15 minutes");

    companion object {
        fun fromSeconds(seconds: Long): AppLockTimeoutOption {
            return entries.firstOrNull { it.seconds == seconds } ?: ONE_MINUTE
        }
    }
}

object PinHashHelper {
    const val MIN_PIN_LENGTH = 4
    const val MAX_PIN_LENGTH = 8
    const val DEFAULT_ITERATIONS = 120_000
    const val MAX_FAILED_ATTEMPTS = 5
    const val LOCKOUT_COOLDOWN_MS = 30_000L

    private const val SALT_BYTES = 16
    private const val KEY_BITS = 256

    fun validatePinFormat(rawPin: String): String? {
        if (rawPin.length !in MIN_PIN_LENGTH..MAX_PIN_LENGTH) {
            return "PIN must be $MIN_PIN_LENGTH to $MAX_PIN_LENGTH digits."
        }
        if (!rawPin.all { it in '0'..'9' }) {
            return "PIN must contain digits (0–9) only."
        }
        return null
    }

    fun hashPin(
        pin: String,
        salt: ByteArray = generateSalt(),
        iterations: Int = DEFAULT_ITERATIONS,
    ): PinHashRecord {
        require(validatePinFormat(pin) == null) { "Invalid PIN format." }
        val chars = pin.toCharArray()
        return try {
            val derived = deriveDigest(chars, salt, iterations)
            PinHashRecord(
                saltBase64 = Base64.encode(salt),
                hashBase64 = Base64.encode(derived),
                iterations = iterations,
            )
        } finally {
            chars.fill('\u0000')
        }
    }

    fun verifyPin(
        candidatePin: String,
        stored: PinHashRecord,
    ): Boolean {
        if (validatePinFormat(candidatePin) != null) return false
        val salt = runCatching { Base64.decode(stored.saltBase64) }.getOrNull() ?: return false
        val expectedHash = runCatching { Base64.decode(stored.hashBase64) }.getOrNull() ?: return false
        if (salt.isEmpty() || expectedHash.isEmpty() || stored.iterations < 10_000) return false

        val chars = candidatePin.toCharArray()
        return try {
            val actualHash = deriveDigest(chars, salt, stored.iterations)
            MessageDigest.isEqual(actualHash, expectedHash)
        } finally {
            chars.fill('\u0000')
        }
    }

    fun isInactivityExpired(
        appLockEnabled: Boolean,
        timeoutSeconds: Long,
        lastActiveEpochMs: Long,
        nowEpochMs: Long,
    ): Boolean {
        if (!appLockEnabled) return false
        if (lastActiveEpochMs <= 0L) return true
        val elapsedMs = (nowEpochMs - lastActiveEpochMs).coerceAtLeast(0L)
        return if (timeoutSeconds <= 0L) {
            elapsedMs >= 1_500L
        } else {
            elapsedMs >= timeoutSeconds * 1_000L
        }
    }

    private fun generateSalt(): ByteArray {
        return ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
    }

    private fun deriveDigest(
        chars: CharArray,
        salt: ByteArray,
        iterations: Int,
    ): ByteArray {
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val spec = PBEKeySpec(chars, salt, iterations, KEY_BITS)
            try {
                factory.generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
        } catch (_: NoSuchAlgorithmException) {
            // Fallback key stretching for older JCE providers without PBKDF2WithHmacSHA256
            val digest = MessageDigest.getInstance("SHA-256")
            val pinBytes = String(chars).toByteArray(Charsets.UTF_8)
            var current = ByteArray(salt.size + pinBytes.size)
            System.arraycopy(salt, 0, current, 0, salt.size)
            System.arraycopy(pinBytes, 0, current, salt.size, pinBytes.size)
            pinBytes.fill(0)
            repeat(iterations.coerceAtMost(50_000)) {
                digest.reset()
                digest.update(salt)
                current = digest.digest(current)
            }
            current
        }
    }
}
