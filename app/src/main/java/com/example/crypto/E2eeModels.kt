package com.example.crypto

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import com.google.gson.JsonObject
import com.google.gson.JsonParser

object E2eeProtocolConstants {
    const val CURRENT_ENCRYPTION_VERSION = 1
    const val LEGACY_ENCRYPTION_VERSION = 0
    const val ENCRYPTED_PREVIEW_PLACEHOLDER = "Encrypted message"
    const val SIGNED_PREKEY_ROTATION_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L
    const val TARGET_ONE_TIME_PREKEYS = 16
    const val MAX_SKIPPED_MESSAGE_KEYS = 100
    const val MAX_RETAINED_SIGNED_PREKEYS = 3
}

@Keep
@IgnoreExtraProperties
data class PublicKeyBundle(
    @DocumentId val id: String = "",
    val uid: String = "",
    val deviceId: String = "",
    val deviceName: String = "",
    val deviceType: String = "android_phone",
    val keyVersion: Int = 1,
    val identityKey: String = "",
    val signingPublicKey: String = "",
    val signedPreKeyId: Int = 0,
    val signedPreKeyPublic: String = "",
    val signedPreKeySignature: String = "",
    val oneTimePreKeys: Map<String, String> = emptyMap(),
    val revoked: Boolean = false,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun hasCompletePublicMaterial(): Boolean {
        return !revoked &&
            uid.isNotBlank() &&
            deviceId.isNotBlank() &&
            keyVersion >= 1 &&
            identityKey.isNotBlank() &&
            signingPublicKey.isNotBlank() &&
            signedPreKeyId >= 1 &&
            signedPreKeyPublic.isNotBlank() &&
            signedPreKeySignature.isNotBlank()
    }
}

@Keep
@IgnoreExtraProperties
data class E2eeHeader(
    val protocolVersion: Int = E2eeProtocolConstants.CURRENT_ENCRYPTION_VERSION,
    val senderIdentityKey: String = "",
    val senderSigningKey: String = "",
    val ratchetKey: String = "",
    val counter: Int = 0,
    val prevChainLength: Int = 0,
    val x3dhEphemeralKey: String? = null,
    val signedPreKeyId: Int = 0,
    val oneTimePreKeyId: String? = null,
    val senderDeviceId: String = "",
    val recipientKeyVersion: Int = 1,
) {
    fun toFirestoreMap(): Map<String, Any> {
        val map = mutableMapOf<String, Any>(
            "protocolVersion" to protocolVersion,
            "senderIdentityKey" to senderIdentityKey,
            "senderSigningKey" to senderSigningKey,
            "ratchetKey" to ratchetKey,
            "counter" to counter,
            "prevChainLength" to prevChainLength,
            "signedPreKeyId" to signedPreKeyId,
            "senderDeviceId" to senderDeviceId,
            "recipientKeyVersion" to recipientKeyVersion,
        )
        x3dhEphemeralKey?.takeIf { it.isNotBlank() }?.let { map["x3dhEphemeralKey"] = it }
        oneTimePreKeyId?.takeIf { it.isNotBlank() }?.let { map["oneTimePreKeyId"] = it }
        return map
    }

    fun canonicalAadSuffix(): String {
        return listOf(
            protocolVersion.toString(),
            senderIdentityKey,
            senderSigningKey,
            ratchetKey,
            counter.toString(),
            prevChainLength.toString(),
            x3dhEphemeralKey.orEmpty(),
            signedPreKeyId.toString(),
            oneTimePreKeyId.orEmpty(),
            senderDeviceId,
            recipientKeyVersion.toString(),
        ).joinToString("|")
    }

    companion object {
        fun fromFirestoreMap(raw: Map<*, *>?): E2eeHeader? {
            if (raw == null) return null
            val senderIdentityKey = raw["senderIdentityKey"] as? String ?: return null
            val senderSigningKey = raw["senderSigningKey"] as? String ?: return null
            val ratchetKey = raw["ratchetKey"] as? String ?: return null
            val senderDeviceId = raw["senderDeviceId"] as? String ?: return null
            if (senderIdentityKey.isBlank() || ratchetKey.isBlank() || senderDeviceId.isBlank()) {
                return null
            }
            return E2eeHeader(
                protocolVersion = (raw["protocolVersion"] as? Number)?.toInt() ?: 1,
                senderIdentityKey = senderIdentityKey,
                senderSigningKey = senderSigningKey,
                ratchetKey = ratchetKey,
                counter = (raw["counter"] as? Number)?.toInt() ?: 0,
                prevChainLength = (raw["prevChainLength"] as? Number)?.toInt() ?: 0,
                x3dhEphemeralKey = (raw["x3dhEphemeralKey"] as? String)?.takeIf { it.isNotBlank() },
                signedPreKeyId = (raw["signedPreKeyId"] as? Number)?.toInt() ?: 0,
                oneTimePreKeyId = (raw["oneTimePreKeyId"] as? String)?.takeIf { it.isNotBlank() },
                senderDeviceId = senderDeviceId,
                recipientKeyVersion = (raw["recipientKeyVersion"] as? Number)?.toInt() ?: 1,
            )
        }
    }
}

data class E2eeMessagePayload(
    val text: String? = null,
    val replyToPreview: String? = null,
    val fileName: String? = null,
    val mimeType: String? = null,
    val durationMs: Long? = null,
    val mediaKeyBase64: String? = null,
    val mediaSha256Base64: String? = null,
    val thumbKeyBase64: String? = null,
    val thumbSha256Base64: String? = null,
) {
    fun encodeJson(): String {
        return JsonObject().apply {
            addProperty("v", 1)
            text?.let { addProperty("text", it) }
            replyToPreview?.let { addProperty("replyToPreview", it) }
            fileName?.let { addProperty("fileName", it) }
            mimeType?.let { addProperty("mimeType", it) }
            durationMs?.let { addProperty("durationMs", it) }
            mediaKeyBase64?.let { addProperty("mediaKey", it) }
            mediaSha256Base64?.let { addProperty("mediaSha256", it) }
            thumbKeyBase64?.let { addProperty("thumbKey", it) }
            thumbSha256Base64?.let { addProperty("thumbSha256", it) }
        }.toString()
    }

    companion object {
        private fun JsonObject.optStringOrNull(key: String): String? {
            val elem = get(key) ?: return null
            return if (elem.isJsonNull) null else runCatching { elem.asString }.getOrNull()
        }

        private fun JsonObject.optLongOrNull(key: String): Long? {
            val elem = get(key) ?: return null
            return if (elem.isJsonNull) null else runCatching { elem.asLong }.getOrNull()
        }

        fun decodeJson(raw: String): E2eeMessagePayload? {
            return runCatching {
                val obj = JsonParser.parseString(raw).asJsonObject
                E2eeMessagePayload(
                    text = obj.optStringOrNull("text"),
                    replyToPreview = obj.optStringOrNull("replyToPreview"),
                    fileName = obj.optStringOrNull("fileName"),
                    mimeType = obj.optStringOrNull("mimeType"),
                    durationMs = obj.optLongOrNull("durationMs"),
                    mediaKeyBase64 = obj.optStringOrNull("mediaKey"),
                    mediaSha256Base64 = obj.optStringOrNull("mediaSha256"),
                    thumbKeyBase64 = obj.optStringOrNull("thumbKey"),
                    thumbSha256Base64 = obj.optStringOrNull("thumbSha256"),
                )
            }.getOrNull()
        }
    }
}

data class PeerTrustRecord(
    val peerUid: String,
    val identityKeyBase64: String,
    val signingKeyBase64: String,
    val verified: Boolean = false,
    val keyChanged: Boolean = false,
    val lastChangedAtMillis: Long = 0L,
)

data class DeviceEncryptedEnvelope(
    val targetUid: String,
    val targetDeviceId: String,
    val ciphertext: String,
    val header: E2eeHeader,
) {
    fun envelopeKey(): String = "${targetUid}:${targetDeviceId}"

    fun toFirestoreMap(): Map<String, Any> = mapOf(
        "targetUid" to targetUid,
        "targetDeviceId" to targetDeviceId,
        "ciphertext" to ciphertext,
        "header" to header.toFirestoreMap(),
    )

    companion object {
        fun fromFirestoreMap(raw: Map<*, *>?): DeviceEncryptedEnvelope? {
            if (raw == null) return null
            val targetUid = raw["targetUid"] as? String ?: return null
            val targetDeviceId = raw["targetDeviceId"] as? String ?: return null
            val ciphertext = raw["ciphertext"] as? String ?: return null
            val header = E2eeHeader.fromFirestoreMap(raw["header"] as? Map<*, *>) ?: return null
            if (targetUid.isBlank() || targetDeviceId.isBlank() || ciphertext.isBlank()) return null
            return DeviceEncryptedEnvelope(
                targetUid = targetUid,
                targetDeviceId = targetDeviceId,
                ciphertext = ciphertext,
                header = header,
            )
        }
    }
}

data class E2eeEnvelope(
    val ciphertext: String,
    val senderSelfEnvelope: String,
    val header: E2eeHeader,
    val deviceEnvelopes: Map<String, DeviceEncryptedEnvelope> = emptyMap(),
) {
    fun toFirestoreDeviceEnvelopesMap(): Map<String, Map<String, Any>> {
        return deviceEnvelopes.mapValues { it.value.toFirestoreMap() }
    }
}

sealed interface DecryptionOutcome {
    data class Decrypted(val payload: E2eeMessagePayload) : DecryptionOutcome
    data object LegacyUnencrypted : DecryptionOutcome
    data class Failed(val reason: String) : DecryptionOutcome
}

data class EncryptedMediaSpec(
    val messageId: String,
    val kind: String,
    val remoteUrl: String,
    val keyBase64: String,
    val sha256Base64: String,
    val targetFileName: String,
)

data class DeviceKeySummary(
    val uid: String = "",
    val deviceId: String = "",
    val deviceName: String = "",
    val deviceType: String = "android_phone",
    val fingerprint: String = "",
    val keyVersion: Int = 1,
    val isCurrentDevice: Boolean = false,
    val verified: Boolean = false,
    val keyChanged: Boolean = false,
)

data class E2eeVerificationState(
    val peerUid: String = "",
    val peerDisplayName: String = "",
    val safetyNumberFormatted: String = "",
    val ownFingerprint: String = "",
    val peerFingerprint: String = "",
    val ownDeviceId: String = "",
    val isVerified: Boolean = false,
    val keyChangedWarning: Boolean = false,
    val hasPeerBundle: Boolean = false,
    val peerKeyVersion: Int = 0,
    val ownKeyVersion: Int = 0,
    val ownSignedPreKeyRotatedAtMillis: Long = 0L,
    val peerDevices: List<DeviceKeySummary> = emptyList(),
    val ownActiveDevices: List<DeviceKeySummary> = emptyList(),
)
