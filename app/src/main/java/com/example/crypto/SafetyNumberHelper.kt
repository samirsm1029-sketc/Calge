package com.example.crypto

import com.google.crypto.tink.subtle.Base64
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

object SafetyNumberHelper {

    private const val SAFETY_VERSION = 1
    private const val ITERATIONS = 5200

    /**
     * Generates a deterministic 60-digit safety number (12 groups of 5 digits) identical on both
     * peers' devices regardless of order, following standard iterated SHA-512 fingerprint folding.
     */
    fun computeSafetyNumber(
        localUid: String,
        localIdentityKeyBase64: String,
        peerUid: String,
        peerIdentityKeyBase64: String,
    ): String {
        if (localUid.isBlank() ||
            localIdentityKeyBase64.isBlank() ||
            peerUid.isBlank() ||
            peerIdentityKeyBase64.isBlank()
        ) {
            return ""
        }
        val localFp = iterateFingerprint(localUid, localIdentityKeyBase64)
        val peerFp = iterateFingerprint(peerUid, peerIdentityKeyBase64)

        val localChunk = encodeToThirtyDigits(localFp)
        val peerChunk = encodeToThirtyDigits(peerFp)
        val combined = if (localUid <= peerUid) {
            localChunk + peerChunk
        } else {
            peerChunk + localChunk
        }
        return combined.chunked(5).joinToString(" ")
    }

    /**
     * Multi-device safety number across all authorized active devices of both peers.
     * Collapses cleanly to the standard 60-digit single-device computation when each peer has 1 device.
     */
    fun computeMultiDeviceSafetyNumber(
        localUid: String,
        localIdentityKeysBase64: List<String>,
        peerUid: String,
        peerIdentityKeysBase64: List<String>,
    ): String {
        val localSorted = localIdentityKeysBase64.filter { it.isNotBlank() }.distinct().sorted()
        val peerSorted = peerIdentityKeysBase64.filter { it.isNotBlank() }.distinct().sorted()
        if (localSorted.isEmpty() || peerSorted.isEmpty()) return ""
        if (localSorted.size == 1 && peerSorted.size == 1) {
            return computeSafetyNumber(localUid, localSorted.first(), peerUid, peerSorted.first())
        }
        val localCombinedKey = localSorted.joinToString("|")
        val peerCombinedKey = peerSorted.joinToString("|")
        return computeSafetyNumber(localUid, localCombinedKey, peerUid, peerCombinedKey)
    }

    /**
     * Short human-readable SHA-256 hex fingerprint (32 hex chars in 8 groups) for account inspection.
     */
    fun shortKeyFingerprint(publicKeyBase64: String): String {
        if (publicKeyBase64.isBlank()) return ""
        val raw = runCatching { Base64.decode(publicKeyBase64) }.getOrNull()
            ?: return ""
        val digest = MessageDigest.getInstance("SHA-256").digest(raw)
        val hex = digest.take(16).joinToString("") { "%02X".format(it) }
        return hex.chunked(4).joinToString(" ")
    }

    private fun iterateFingerprint(uid: String, identityKeyBase64: String): ByteArray {
        val digest = MessageDigest.getInstance("SHA-512")
        val keyBytes = runCatching { Base64.decode(identityKeyBase64) }
            .getOrElse { identityKeyBase64.toByteArray(StandardCharsets.UTF_8) }
        val uidBytes = uid.toByteArray(StandardCharsets.UTF_8)
        val versionBytes = byteArrayOf(0x00, SAFETY_VERSION.toByte())

        var hash = versionBytes + keyBytes + uidBytes
        repeat(ITERATIONS) {
            digest.reset()
            digest.update(hash)
            digest.update(keyBytes)
            hash = digest.digest()
        }
        return hash
    }

    private fun encodeToThirtyDigits(hashBytes: ByteArray): String {
        val sb = StringBuilder(30)
        for (i in 0 until 6) {
            val offset = i * 5
            val value = ((hashBytes[offset].toLong() and 0xFFL) shl 32) or
                ((hashBytes[offset + 1].toLong() and 0xFFL) shl 24) or
                ((hashBytes[offset + 2].toLong() and 0xFFL) shl 16) or
                ((hashBytes[offset + 3].toLong() and 0xFFL) shl 8) or
                (hashBytes[offset + 4].toLong() and 0xFFL)
            val fiveDigits = (value.ushr(0) % 100_000L).let { if (it < 0) -it else it }
            sb.append(fiveDigits.toString().padStart(5, '0'))
        }
        return sb.toString()
    }
}
