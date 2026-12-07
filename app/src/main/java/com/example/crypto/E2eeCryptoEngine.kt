package com.example.crypto

import com.example.data.PrivateMessage
import com.example.data.SecurityValidator
import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import com.google.crypto.tink.subtle.AesGcmJce
import com.google.crypto.tink.subtle.Base64
import com.google.crypto.tink.subtle.Ed25519Sign
import com.google.crypto.tink.subtle.Ed25519Verify
import com.google.crypto.tink.subtle.Hkdf
import com.google.crypto.tink.subtle.X25519
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * End-to-End Encryption engine implementing X3DH key agreement + Double Ratchet message keys +
 * streaming AES-256-GCM-HKDF media encryption built strictly on audited primitives from
 * com.google.crypto.tink:tink-android:1.24.0 (X25519, Ed25519, HKDF-SHA256, AesGcmJce,
 * AesGcmHkdfStreaming) and JCE HMAC-SHA256 / SHA-256.
 *
 * Notice: This is an explicit X3DH + Double Ratchet design built with Tink primitives, NOT a
 * wire-compatible libsignal binary implementation, and has not yet undergone an independent third-party
 * cryptographic audit.
 */
class E2eeCryptoEngine(
    private val localUid: String,
    private val persistence: E2eeVaultPersistence,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) {

    private data class KeyPairRecord(
        val publicBase64: String,
        val privateBase64: String,
    )

    private data class SignedPreKeyRecord(
        val id: Int,
        val keyPair: KeyPairRecord,
        val signatureBase64: String,
        val createdAtMillis: Long,
    )

    private data class RatchetSessionState(
        val peerUid: String,
        val peerIdentityKey: String,
        val peerSigningKey: String,
        val peerKeyVersion: Int,
        var rootKeyBase64: String,
        var dhSelf: KeyPairRecord,
        var dhRemotePublic: String?,
        var sendingChainKeyBase64: String?,
        var receivingChainKeyBase64: String?,
        var sendCounter: Int = 0,
        var recvCounter: Int = 0,
        var prevSendChainLength: Int = 0,
        var pendingX3dhEphemeralPub: String? = null,
        var pendingSignedPreKeyId: Int = 0,
        var pendingOneTimePreKeyId: String? = null,
        val skippedMessageKeys: LinkedHashMap<String, String> = linkedMapOf(),
    )

    private data class VaultState(
        var deviceId: String = "",
        var keyVersion: Int = 1,
        var identityDh: KeyPairRecord? = null,
        var identitySigning: KeyPairRecord? = null,
        var nextSignedPreKeyId: Int = 1,
        var currentSignedPreKey: SignedPreKeyRecord? = null,
        val previousSignedPreKeys: MutableMap<Int, SignedPreKeyRecord> = linkedMapOf(),
        var nextOneTimePreKeyId: Int = 1,
        val oneTimePreKeys: MutableMap<String, KeyPairRecord> = linkedMapOf(),
        val sessions: MutableMap<String, RatchetSessionState> = linkedMapOf(),
        val peerPins: MutableMap<String, PeerTrustRecord> = linkedMapOf(),
        val decryptedCache: LinkedHashMap<String, String> = linkedMapOf(),
        val restoredCache: LinkedHashMap<String, String> = linkedMapOf(),
    )

    private val secureRandom = SecureRandom()
    private val lock = Any()
    private var vault: VaultState = VaultState()
    private var loaded = false

    fun ensureInitialized(autoRotateIfStale: Boolean = true): PublicKeyBundle = synchronized(lock) {
        loadVaultIfNeeded()
        var dirty = false
        if (vault.deviceId.isBlank()) {
            vault.deviceId = "dev_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            dirty = true
        }
        if (vault.identityDh == null) {
            val priv = X25519.generatePrivateKey()
            val pub = X25519.publicFromPrivate(priv)
            vault.identityDh = KeyPairRecord(encodeB64(pub), encodeB64(priv))
            dirty = true
        }
        if (vault.identitySigning == null) {
            val kp = Ed25519Sign.KeyPair.newKeyPair()
            vault.identitySigning = KeyPairRecord(encodeB64(kp.publicKey), encodeB64(kp.privateKey))
            dirty = true
        }
        val now = clockMillis()
        val currentSpk = vault.currentSignedPreKey
        val shouldRotateSpk = currentSpk == null ||
            (autoRotateIfStale && now - currentSpk.createdAtMillis >= E2eeProtocolConstants.SIGNED_PREKEY_ROTATION_INTERVAL_MS)
        if (shouldRotateSpk) {
            rotateSignedPreKeyLocked(incrementVersion = currentSpk != null)
            dirty = true
        }
        if (vault.oneTimePreKeys.size < E2eeProtocolConstants.TARGET_ONE_TIME_PREKEYS) {
            refillOneTimePreKeysLocked()
            dirty = true
        }
        if (dirty) {
            persistVaultLocked()
        }
        buildPublicKeyBundleLocked()
    }

    fun rotateKeysNow(): PublicKeyBundle = synchronized(lock) {
        ensureInitialized(autoRotateIfStale = false)
        rotateSignedPreKeyLocked(incrementVersion = true)
        refillOneTimePreKeysLocked()
        persistVaultLocked()
        buildPublicKeyBundleLocked()
    }

    fun getPublicKeyBundle(): PublicKeyBundle = synchronized(lock) {
        ensureInitialized(autoRotateIfStale = true)
    }

    fun ownIdentityKeyBase64(): String = synchronized(lock) {
        ensureInitialized(autoRotateIfStale = false).identityKey
    }

    fun ownSigningKeyBase64(): String = synchronized(lock) {
        ensureInitialized(autoRotateIfStale = false).signingPublicKey
    }

    fun ownDeviceId(): String = synchronized(lock) {
        ensureInitialized(autoRotateIfStale = false).deviceId
    }

    fun ownKeyVersion(): Int = synchronized(lock) {
        ensureInitialized(autoRotateIfStale = false).keyVersion
    }

    fun ownSignedPreKeyCreatedAtMillis(): Long = synchronized(lock) {
        ensureInitialized(autoRotateIfStale = false)
        vault.currentSignedPreKey?.createdAtMillis ?: 0L
    }

    /**
     * Checks/pins a single peer identity bundle (TOFU with explicit key-change detection).
     * Never silently accepts a changed identity key without raising keyChanged=true.
     */
    fun inspectAndPinPeerBundle(peerBundle: PublicKeyBundle): PeerTrustRecord = synchronized(lock) {
        loadVaultIfNeeded()
        require(peerBundle.hasCompletePublicMaterial()) {
            "Peer public key bundle is incomplete."
        }
        verifySignedPreKeyBundle(peerBundle)

        val now = clockMillis()
        val existingPrimary = vault.peerPins[peerBundle.uid]
        val updatedPrimary = if (existingPrimary == null) {
            PeerTrustRecord(
                peerUid = peerBundle.uid,
                identityKeyBase64 = peerBundle.identityKey,
                signingKeyBase64 = peerBundle.signingPublicKey,
                verified = false,
                keyChanged = false,
                lastChangedAtMillis = now,
            )
        } else if (
            existingPrimary.identityKeyBase64 != peerBundle.identityKey ||
            existingPrimary.signingKeyBase64 != peerBundle.signingPublicKey
        ) {
            vault.sessions.remove(peerBundle.uid)
            vault.sessions.remove(sessionKey(peerBundle.uid, peerBundle.deviceId))
            PeerTrustRecord(
                peerUid = peerBundle.uid,
                identityKeyBase64 = peerBundle.identityKey,
                signingKeyBase64 = peerBundle.signingPublicKey,
                verified = false,
                keyChanged = true,
                lastChangedAtMillis = now,
            )
        } else {
            existingPrimary
        }

        val devKey = sessionKey(peerBundle.uid, peerBundle.deviceId)
        val existingDevPin = vault.peerPins[devKey]
        val updatedDevPin = if (existingDevPin == null) {
            PeerTrustRecord(
                peerUid = peerBundle.uid,
                identityKeyBase64 = peerBundle.identityKey,
                signingKeyBase64 = peerBundle.signingPublicKey,
                verified = existingPrimary?.verified == true && !updatedPrimary.keyChanged,
                keyChanged = updatedPrimary.keyChanged,
                lastChangedAtMillis = now,
            )
        } else if (
            existingDevPin.identityKeyBase64 != peerBundle.identityKey ||
            existingDevPin.signingKeyBase64 != peerBundle.signingPublicKey
        ) {
            vault.sessions.remove(devKey)
            PeerTrustRecord(
                peerUid = peerBundle.uid,
                identityKeyBase64 = peerBundle.identityKey,
                signingKeyBase64 = peerBundle.signingPublicKey,
                verified = false,
                keyChanged = true,
                lastChangedAtMillis = now,
            )
        } else {
            existingDevPin
        }

        var changed = false
        if (updatedPrimary != existingPrimary) {
            vault.peerPins[peerBundle.uid] = updatedPrimary
            changed = true
        }
        if (updatedDevPin != existingDevPin) {
            vault.peerPins[devKey] = updatedDevPin
            changed = true
        }
        if (changed) {
            persistVaultLocked()
        }
        updatedPrimary
    }

    /**
     * Inspects and pins all active public key bundles for a user (peer or sibling own devices).
     * Flags keyChanged if any pinned device's identity key changed OR a new device was added after verification.
     */
    fun inspectAndPinPeerDevices(targetUid: String, bundles: List<PublicKeyBundle>): PeerTrustRecord? = synchronized(lock) {
        loadVaultIfNeeded()
        inspectAndPinDevicesLocked(targetUid, bundles)
    }

    private fun inspectAndPinDevicesLocked(targetUid: String, bundles: List<PublicKeyBundle>): PeerTrustRecord? {
        val active = bundles.filter { it.uid == targetUid && it.hasCompletePublicMaterial() }
        if (active.isEmpty()) return vault.peerPins[targetUid]
        val now = clockMillis()
        var dirty = false
        var anyKeyChanged = false
        val primaryPin = vault.peerPins[targetUid]
        val wasVerified = primaryPin?.verified == true

        active.forEach { bundle ->
            verifySignedPreKeyBundle(bundle)
            val devKey = sessionKey(bundle.uid, bundle.deviceId)
            val existingDev = vault.peerPins[devKey]
            if (existingDev == null) {
                val newDeviceAfterVerify = wasVerified && targetUid != localUid
                if (newDeviceAfterVerify) {
                    anyKeyChanged = true
                }
                vault.peerPins[devKey] = PeerTrustRecord(
                    peerUid = bundle.uid,
                    identityKeyBase64 = bundle.identityKey,
                    signingKeyBase64 = bundle.signingPublicKey,
                    verified = false,
                    keyChanged = newDeviceAfterVerify,
                    lastChangedAtMillis = now,
                )
                dirty = true
            } else if (
                existingDev.identityKeyBase64 != bundle.identityKey ||
                existingDev.signingKeyBase64 != bundle.signingPublicKey
            ) {
                vault.sessions.remove(devKey)
                anyKeyChanged = true
                vault.peerPins[devKey] = PeerTrustRecord(
                    peerUid = bundle.uid,
                    identityKeyBase64 = bundle.identityKey,
                    signingKeyBase64 = bundle.signingPublicKey,
                    verified = false,
                    keyChanged = true,
                    lastChangedAtMillis = now,
                )
                dirty = true
            } else if (existingDev.keyChanged) {
                anyKeyChanged = true
            }
        }

        if (targetUid != localUid) {
            val firstBundle = active.first()
            if (primaryPin == null) {
                vault.peerPins[targetUid] = PeerTrustRecord(
                    peerUid = targetUid,
                    identityKeyBase64 = firstBundle.identityKey,
                    signingKeyBase64 = firstBundle.signingPublicKey,
                    verified = false,
                    keyChanged = false,
                    lastChangedAtMillis = now,
                )
                dirty = true
            } else if (anyKeyChanged) {
                vault.peerPins[targetUid] = primaryPin.copy(
                    verified = false,
                    keyChanged = true,
                    lastChangedAtMillis = now,
                )
                dirty = true
            }
        }

        if (dirty) {
            persistVaultLocked()
        }
        return vault.peerPins[targetUid]
    }

    fun getPeerTrustRecord(peerUid: String): PeerTrustRecord? = synchronized(lock) {
        loadVaultIfNeeded()
        vault.peerPins[peerUid]
    }

    fun markPeerVerified(peerUid: String, verified: Boolean) = synchronized(lock) {
        loadVaultIfNeeded()
        var dirty = false
        vault.peerPins[peerUid]?.let { existing ->
            vault.peerPins[peerUid] = existing.copy(
                verified = verified,
                keyChanged = if (verified) false else existing.keyChanged,
            )
            dirty = true
        }
        val prefix = "$peerUid:"
        vault.peerPins.keys.filter { it.startsWith(prefix) }.forEach { devKey ->
            vault.peerPins[devKey]?.let { existing ->
                vault.peerPins[devKey] = existing.copy(
                    verified = verified,
                    keyChanged = if (verified) false else existing.keyChanged,
                )
                dirty = true
            }
        }
        if (dirty) {
            persistVaultLocked()
        }
    }

    fun acknowledgePeerKeyChange(peerUid: String) = synchronized(lock) {
        loadVaultIfNeeded()
        var dirty = false
        vault.peerPins[peerUid]?.let { existing ->
            vault.peerPins[peerUid] = existing.copy(keyChanged = false)
            dirty = true
        }
        val prefix = "$peerUid:"
        vault.peerPins.keys.filter { it.startsWith(prefix) }.forEach { devKey ->
            vault.peerPins[devKey]?.let { existing ->
                vault.peerPins[devKey] = existing.copy(keyChanged = false)
                dirty = true
            }
        }
        if (dirty) {
            persistVaultLocked()
        }
    }

    fun resetPeerSession(peerUid: String) = synchronized(lock) {
        loadVaultIfNeeded()
        vault.sessions.remove(peerUid)
        val prefix = "$peerUid:"
        vault.sessions.keys.filter { it.startsWith(prefix) }.forEach { vault.sessions.remove(it) }
        persistVaultLocked()
    }

    fun forgetDeviceSession(uid: String, deviceId: String) = synchronized(lock) {
        loadVaultIfNeeded()
        val key = sessionKey(uid, deviceId)
        val removedSession = vault.sessions.remove(key)
        val removedPin = vault.peerPins.remove(key)
        if (removedSession != null || removedPin != null) {
            persistVaultLocked()
        }
    }

    fun encryptMessage(
        conversationId: String,
        messageId: String,
        senderId: String,
        receiverId: String,
        peerBundle: PublicKeyBundle,
        payload: E2eeMessagePayload,
    ): E2eeEnvelope = synchronized(lock) {
        require(senderId == localUid) { "Sender UID mismatch." }
        ensureInitialized(autoRotateIfStale = true)
        verifySignedPreKeyBundle(peerBundle)
        inspectAndPinPeerBundle(peerBundle)

        val plaintextJson = payload.encodeJson()
        val plaintextBytes = plaintextJson.toByteArray(StandardCharsets.UTF_8)
        val deviceEnvelope = encryptForSingleTargetLocked(
            conversationId = conversationId,
            messageId = messageId,
            senderId = senderId,
            receiverId = receiverId,
            targetBundle = peerBundle,
            plaintextBytes = plaintextBytes,
        )
        val selfEnvelope = encryptSenderSelfEnvelopeLocked(
            plaintextBytes = plaintextBytes,
            conversationId = conversationId,
            messageId = messageId,
            senderId = senderId,
            receiverId = receiverId,
        )
        cacheDecryptedPayloadLocked(messageId, plaintextJson)
        persistVaultLocked()

        E2eeEnvelope(
            ciphertext = deviceEnvelope.ciphertext,
            senderSelfEnvelope = selfEnvelope,
            header = deviceEnvelope.header,
            deviceEnvelopes = mapOf(deviceEnvelope.envelopeKey() to deviceEnvelope),
        )
    }

    /**
     * Multi-device E2EE fan-out: encrypts an independent X3DH/Double-Ratchet envelope for every
     * active non-revoked recipient device AND every sibling authorized device of the sender.
     */
    fun encryptMessageForDevices(
        conversationId: String,
        messageId: String,
        senderId: String,
        receiverId: String,
        targetBundles: List<PublicKeyBundle>,
        payload: E2eeMessagePayload,
    ): E2eeEnvelope = synchronized(lock) {
        require(senderId == localUid) { "Sender UID mismatch." }
        ensureInitialized(autoRotateIfStale = true)

        val eligibleBundles = targetBundles
            .filter { !it.revoked && it.hasCompletePublicMaterial() }
            .filter { !(it.uid == localUid && it.deviceId == vault.deviceId) }
            .distinctBy { "${it.uid}:${it.deviceId}" }

        val recipientBundles = eligibleBundles.filter { it.uid == receiverId }
        require(recipientBundles.isNotEmpty()) {
            "Recipient does not have an active encryption device."
        }
        val ownSiblingBundles = eligibleBundles.filter { it.uid == localUid }

        eligibleBundles.forEach { verifySignedPreKeyBundle(it) }
        inspectAndPinDevicesLocked(receiverId, recipientBundles)
        if (ownSiblingBundles.isNotEmpty()) {
            inspectAndPinDevicesLocked(localUid, ownSiblingBundles)
        }

        val plaintextJson = payload.encodeJson()
        val plaintextBytes = plaintextJson.toByteArray(StandardCharsets.UTF_8)
        val envelopesMap = linkedMapOf<String, DeviceEncryptedEnvelope>()

        (recipientBundles + ownSiblingBundles).forEach { target ->
            val env = encryptForSingleTargetLocked(
                conversationId = conversationId,
                messageId = messageId,
                senderId = senderId,
                receiverId = receiverId,
                targetBundle = target,
                plaintextBytes = plaintextBytes,
            )
            envelopesMap[env.envelopeKey()] = env
        }

        val primaryRecipientEnv = envelopesMap.values.first { it.targetUid == receiverId }
        val selfEnvelope = encryptSenderSelfEnvelopeLocked(
            plaintextBytes = plaintextBytes,
            conversationId = conversationId,
            messageId = messageId,
            senderId = senderId,
            receiverId = receiverId,
        )

        cacheDecryptedPayloadLocked(messageId, plaintextJson)
        persistVaultLocked()

        E2eeEnvelope(
            ciphertext = primaryRecipientEnv.ciphertext,
            senderSelfEnvelope = selfEnvelope,
            header = primaryRecipientEnv.header,
            deviceEnvelopes = envelopesMap,
        )
    }

    private fun encryptForSingleTargetLocked(
        conversationId: String,
        messageId: String,
        senderId: String,
        receiverId: String,
        targetBundle: PublicKeyBundle,
        plaintextBytes: ByteArray,
    ): DeviceEncryptedEnvelope {
        val session = getOrCreateInitiatorSessionLocked(targetBundle)
        if (session.sendingChainKeyBase64 == null) {
            val nextSelf = generateX25519Pair()
            val dhrBytes = decodeB64(
                session.dhRemotePublic ?: error("Missing remote ratchet key for session."),
            )
            val dhOut = X25519.computeSharedSecret(decodeB64(nextSelf.privateBase64), dhrBytes)
            val (nextRk, nextCkS) = kdfRootKey(decodeB64(session.rootKeyBase64), dhOut)
            session.prevSendChainLength = session.sendCounter
            session.sendCounter = 0
            session.dhSelf = nextSelf
            session.rootKeyBase64 = encodeB64(nextRk)
            session.sendingChainKeyBase64 = encodeB64(nextCkS)
        }

        val currentCkS = decodeB64(session.sendingChainKeyBase64!!)
        val (nextCkS, messageKey) = kdfChainKey(currentCkS)
        val msgCounter = session.sendCounter
        session.sendingChainKeyBase64 = encodeB64(nextCkS)
        session.sendCounter = msgCounter + 1

        val ownId = vault.identityDh!!
        val ownSign = vault.identitySigning!!
        val header = E2eeHeader(
            protocolVersion = E2eeProtocolConstants.CURRENT_ENCRYPTION_VERSION,
            senderIdentityKey = ownId.publicBase64,
            senderSigningKey = ownSign.publicBase64,
            ratchetKey = session.dhSelf.publicBase64,
            counter = msgCounter,
            prevChainLength = session.prevSendChainLength,
            x3dhEphemeralKey = session.pendingX3dhEphemeralPub,
            signedPreKeyId = session.pendingSignedPreKeyId.takeIf { it > 0 } ?: targetBundle.signedPreKeyId,
            oneTimePreKeyId = session.pendingOneTimePreKeyId,
            senderDeviceId = vault.deviceId,
            recipientKeyVersion = targetBundle.keyVersion,
        )

        val aad = buildMessageAad(conversationId, messageId, senderId, receiverId, header)
        val ciphertextBytes = AesGcmJce(messageKey).encrypt(plaintextBytes, aad)
        return DeviceEncryptedEnvelope(
            targetUid = targetBundle.uid,
            targetDeviceId = targetBundle.deviceId,
            ciphertext = encodeB64(ciphertextBytes),
            header = header,
        )
    }

    fun decryptMessage(message: PrivateMessage): DecryptionOutcome = synchronized(lock) {
        if (message.deletedForEveryone) {
            return@synchronized DecryptionOutcome.LegacyUnencrypted
        }
        if (message.encryptionVersion < E2eeProtocolConstants.CURRENT_ENCRYPTION_VERSION) {
            return@synchronized DecryptionOutcome.LegacyUnencrypted
        }

        ensureInitialized(autoRotateIfStale = false)
        val msgId = message.resolvedId

        // 1. Check local AndroidKeyStore-protected decrypted & restored caches first (avoids re-ratcheting)
        (vault.decryptedCache[msgId] ?: vault.restoredCache[msgId])?.let { cachedJson ->
            val decoded = E2eeMessagePayload.decodeJson(cachedJson)
            if (decoded != null) {
                return@synchronized DecryptionOutcome.Decrypted(decoded)
            }
        }

        // 2. Check for explicit per-device envelope addressed to THIS exact device (works for peer AND sibling sync)
        val myDeviceKey = "${localUid}:${vault.deviceId}"
        val deviceSpecificEnv = DeviceEncryptedEnvelope.fromFirestoreMap(
            message.deviceEnvelopes?.get(myDeviceKey),
        )
        if (deviceSpecificEnv != null) {
            return@synchronized decryptRatchetCiphertextLocked(
                message = message,
                msgId = msgId,
                ciphertextStr = deviceSpecificEnv.ciphertext,
                header = deviceSpecificEnv.header,
            )
        }

        val primaryHeader = E2eeHeader.fromFirestoreMap(message.e2eeHeader)

        // 3. If THIS exact device sent the message (cache evicted/rebuilt), use sender self-envelope
        if (message.senderId == localUid) {
            if (primaryHeader == null || primaryHeader.senderDeviceId == vault.deviceId) {
                val selfBlob = message.senderSelfEnvelope
                if (!selfBlob.isNullOrBlank()) {
                    val selfPlain = decryptSenderSelfEnvelopeLocked(
                        encoded = selfBlob,
                        conversationId = message.conversationId,
                        messageId = msgId,
                        senderId = message.senderId,
                        receiverId = message.receiverId,
                    )
                    if (selfPlain != null) {
                        val decoded = E2eeMessagePayload.decodeJson(String(selfPlain, StandardCharsets.UTF_8))
                        if (decoded != null) {
                            cacheDecryptedPayloadLocked(msgId, String(selfPlain, StandardCharsets.UTF_8))
                            persistVaultLocked()
                            return@synchronized DecryptionOutcome.Decrypted(decoded)
                        }
                    }
                }
            }
            return@synchronized DecryptionOutcome.Failed(
                "Sent from another device before this device was linked or after it was removed."
            )
        }

        // 4. If multi-device envelopes were attached and NONE matched this device, reject cleanly
        if (!message.deviceEnvelopes.isNullOrEmpty()) {
            return@synchronized DecryptionOutcome.Failed(
                "Encrypted before this device was linked or after this device was removed."
            )
        }

        // 5. Legacy single-device fallback (ciphertext + e2eeHeader)
        val header = primaryHeader
            ?: return@synchronized DecryptionOutcome.Failed("Missing or invalid encryption header.")
        val ciphertextStr = message.ciphertext
            ?: return@synchronized DecryptionOutcome.Failed("Missing encrypted ciphertext.")
        return@synchronized decryptRatchetCiphertextLocked(
            message = message,
            msgId = msgId,
            ciphertextStr = ciphertextStr,
            header = header,
        )
    }

    private fun decryptRatchetCiphertextLocked(
        message: PrivateMessage,
        msgId: String,
        ciphertextStr: String,
        header: E2eeHeader,
    ): DecryptionOutcome {
        return runCatching {
            val ciphertextBytes = decodeB64(ciphertextStr)
            val aad = buildMessageAad(
                conversationId = message.conversationId,
                messageId = msgId,
                senderId = message.senderId,
                receiverId = message.receiverId,
                header = header,
            )

            val sk = sessionKey(message.senderId, header.senderDeviceId)
            var workingSession = (
                vault.sessions[sk]
                    ?: vault.sessions[message.senderId]?.takeIf {
                        it.peerIdentityKey == header.senderIdentityKey
                    }
                )?.deepCopy()
            var consumedOpkId: String? = null
            var updatedDevicePin: PeerTrustRecord? = null
            var updatedPrimaryPin: PeerTrustRecord? = null

            val existingDevPin = vault.peerPins[sk]
                ?: if (message.senderId != localUid) vault.peerPins[message.senderId] else null

            if (existingDevPin == null) {
                val now = clockMillis()
                updatedDevicePin = PeerTrustRecord(
                    peerUid = message.senderId,
                    identityKeyBase64 = header.senderIdentityKey,
                    signingKeyBase64 = header.senderSigningKey,
                    verified = false,
                    keyChanged = false,
                    lastChangedAtMillis = now,
                )
                if (message.senderId != localUid && vault.peerPins[message.senderId] == null) {
                    updatedPrimaryPin = updatedDevicePin
                }
            } else if (
                existingDevPin.identityKeyBase64 != header.senderIdentityKey ||
                (header.senderSigningKey.isNotBlank() && existingDevPin.signingKeyBase64 != header.senderSigningKey)
            ) {
                val now = clockMillis()
                updatedDevicePin = PeerTrustRecord(
                    peerUid = message.senderId,
                    identityKeyBase64 = header.senderIdentityKey,
                    signingKeyBase64 = header.senderSigningKey,
                    verified = false,
                    keyChanged = true,
                    lastChangedAtMillis = now,
                )
                if (message.senderId != localUid) {
                    updatedPrimaryPin = updatedDevicePin
                }
                workingSession = null
            }

            if (workingSession == null) {
                val x3dhEph = header.x3dhEphemeralKey
                    ?: return@runCatching DecryptionOutcome.Failed(
                        "Session missing. Tap verification shield to reset encryption session."
                    )
                val matchedSpk = findSignedPreKeyLocked(header.signedPreKeyId)
                    ?: return@runCatching DecryptionOutcome.Failed(
                        "Encryption prekey rotated. Ask contact to resend or reset session."
                    )
                val opkPair = header.oneTimePreKeyId?.let { opkId ->
                    vault.oneTimePreKeys[opkId]
                        ?: return@runCatching DecryptionOutcome.Failed(
                            "One-time prekey already consumed. Refresh keys or reset session."
                        )
                }
                if (header.oneTimePreKeyId != null && opkPair != null) {
                    consumedOpkId = header.oneTimePreKeyId
                }
                workingSession = createResponderSessionLocked(
                    peerUid = message.senderId,
                    header = header,
                    x3dhEphemeralKey = x3dhEph,
                    signedPreKey = matchedSpk,
                    oneTimePreKey = opkPair,
                )
            } else if (
                header.x3dhEphemeralKey != null &&
                header.ratchetKey != workingSession.dhRemotePublic &&
                workingSession.recvCounter == 0 &&
                workingSession.sendCounter == 0
            ) {
                val matchedSpk = findSignedPreKeyLocked(header.signedPreKeyId)
                if (matchedSpk != null) {
                    val opkPair = header.oneTimePreKeyId?.let { vault.oneTimePreKeys[it] }
                    if (header.oneTimePreKeyId != null && opkPair != null) {
                        consumedOpkId = header.oneTimePreKeyId
                    }
                    workingSession = createResponderSessionLocked(
                        peerUid = message.senderId,
                        header = header,
                        x3dhEphemeralKey = header.x3dhEphemeralKey,
                        signedPreKey = matchedSpk,
                        oneTimePreKey = opkPair,
                    )
                }
            }

            val skipKeyId = "${header.ratchetKey}:${header.counter}"
            val plaintextBytes: ByteArray = if (workingSession.skippedMessageKeys.containsKey(skipKeyId)) {
                val mkB64 = workingSession.skippedMessageKeys.remove(skipKeyId)!!
                AesGcmJce(decodeB64(mkB64)).decrypt(ciphertextBytes, aad)
            } else {
                if (header.ratchetKey != workingSession.dhRemotePublic) {
                    skipMessageKeysInSession(workingSession, header.prevChainLength)
                    dhRatchetStepReceive(workingSession, header.ratchetKey)
                }
                skipMessageKeysInSession(workingSession, header.counter)
                val ckR = decodeB64(
                    workingSession.receivingChainKeyBase64
                        ?: error("Missing receiving chain key."),
                )
                val (nextCkR, mk) = kdfChainKey(ckR)
                workingSession.receivingChainKeyBase64 = encodeB64(nextCkR)
                workingSession.recvCounter = header.counter + 1
                AesGcmJce(mk).decrypt(ciphertextBytes, aad)
            }

            val plaintextJson = String(plaintextBytes, StandardCharsets.UTF_8)
            val decoded = E2eeMessagePayload.decodeJson(plaintextJson)
                ?: return@runCatching DecryptionOutcome.Failed("Malformed decrypted payload.")

            workingSession.pendingX3dhEphemeralPub = null
            workingSession.pendingOneTimePreKeyId = null
            vault.sessions[sk] = workingSession
            updatedDevicePin?.let { vault.peerPins[sk] = it }
            updatedPrimaryPin?.let { vault.peerPins[message.senderId] = it }
            consumedOpkId?.let { vault.oneTimePreKeys.remove(it) }
            cacheDecryptedPayloadLocked(msgId, plaintextJson)
            persistVaultLocked()
            DecryptionOutcome.Decrypted(decoded)
        }.getOrElse { err ->
            DecryptionOutcome.Failed(
                SecurityValidator.toSafeUiErrorMessage(err, "Unable to decrypt message on this device.")
            )
        }
    }

    /**
     * Encrypts a local media/thumbnail/voice file with a fresh random 256-bit key using
     * Tink AesGcmHkdfStreaming before uploading the ciphertext blob to Firebase Storage.
     */
    fun encryptMediaFile(
        sourceFile: File,
        destEncryptedFile: File,
        conversationId: String,
        messageId: String,
        kind: String,
    ): Result<EncryptedMediaFileOutput> {
        return runCatching {
            val mediaKey = ByteArray(32).also { secureRandom.nextBytes(it) }
            val streamingAead = AesGcmHkdfStreaming(
                mediaKey,
                "HmacSha256",
                32,
                STREAM_SEGMENT_BYTES,
                0,
            )
            val aad = buildMediaAad(conversationId, messageId, kind)
            destEncryptedFile.parentFile?.mkdirs()

            FileOutputStream(destEncryptedFile).use { fos ->
                val outChannel = streamingAead.newEncryptingChannel(fos.channel, aad)
                outChannel.use { ch ->
                    FileInputStream(sourceFile).use { fis ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            val read = fis.read(buffer)
                            if (read <= 0) break
                            val byteBuf = ByteBuffer.wrap(buffer, 0, read)
                            while (byteBuf.hasRemaining()) {
                                ch.write(byteBuf)
                            }
                        }
                    }
                }
            }

            val sha256 = sha256FileBase64(destEncryptedFile)
            EncryptedMediaFileOutput(
                encryptedFile = destEncryptedFile,
                keyBase64 = encodeB64(mediaKey),
                sha256Base64 = sha256,
                encryptedSizeBytes = destEncryptedFile.length(),
            )
        }
    }

    /**
     * Verifies the ciphertext SHA-256 digest and decrypts an encrypted Storage media blob
     * locally using Tink AesGcmHkdfStreaming before display or playback.
     */
    fun decryptMediaFile(
        encryptedFile: File,
        destPlainFile: File,
        keyBase64: String,
        expectedSha256Base64: String?,
        conversationId: String,
        messageId: String,
        kind: String,
    ): Result<File> {
        return runCatching {
            if (!encryptedFile.exists() || encryptedFile.length() <= 0L) {
                error("Encrypted media file is missing.")
            }
            if (!expectedSha256Base64.isNullOrBlank()) {
                val actualSha = sha256FileBase64(encryptedFile)
                val a = decodeB64(actualSha)
                val e = decodeB64(expectedSha256Base64)
                if (!MessageDigest.isEqual(a, e)) {
                    error("Encrypted media integrity verification failed.")
                }
            }
            val keyBytes = decodeB64(keyBase64)
            require(keyBytes.size == 32) { "Invalid media decryption key length." }

            val streamingAead = AesGcmHkdfStreaming(
                keyBytes,
                "HmacSha256",
                32,
                STREAM_SEGMENT_BYTES,
                0,
            )
            val aad = buildMediaAad(conversationId, messageId, kind)
            val tempOut = File(destPlainFile.parentFile ?: encryptedFile.parentFile, "${destPlainFile.name}.tmp")
            tempOut.parentFile?.mkdirs()

            try {
                FileInputStream(encryptedFile).use { fis ->
                    val inChannel = streamingAead.newDecryptingChannel(fis.channel, aad)
                    inChannel.use { ch ->
                        FileOutputStream(tempOut).use { fos ->
                            val outStream = Channels.newInputStream(ch)
                            outStream.copyTo(fos, bufferSize = 32 * 1024)
                        }
                    }
                }
                if (destPlainFile.exists()) {
                    destPlainFile.delete()
                }
                if (!tempOut.renameTo(destPlainFile)) {
                    tempOut.copyTo(destPlainFile, overwrite = true)
                    tempOut.delete()
                }
                destPlainFile
            } catch (e: Exception) {
                runCatching { tempOut.delete() }
                throw e
            }
        }
    }

    fun getSafetyNumberState(
        peerUid: String,
        peerDisplayName: String,
        peerBundle: PublicKeyBundle?,
    ): E2eeVerificationState = getMultiDeviceSafetyNumberState(
        peerUid = peerUid,
        peerDisplayName = peerDisplayName,
        peerBundles = listOfNotNull(peerBundle),
        ownBundles = emptyList(),
    )

    fun getMultiDeviceSafetyNumberState(
        peerUid: String,
        peerDisplayName: String,
        peerBundles: List<PublicKeyBundle>,
        ownBundles: List<PublicKeyBundle>,
    ): E2eeVerificationState = synchronized(lock) {
        val own = ensureInitialized(autoRotateIfStale = false)
        val activePeerBundles = peerBundles.filter { !it.revoked && it.identityKey.isNotBlank() }
        val primaryBundle = activePeerBundles.firstOrNull()
        val pin = vault.peerPins[peerUid]

        val ownKeys = (ownBundles.filter { !it.revoked }.map { it.identityKey } + own.identityKey)
            .filter { it.isNotBlank() }
            .distinct()
        val peerKeys = if (activePeerBundles.isNotEmpty()) {
            activePeerBundles.map { it.identityKey }.distinct()
        } else {
            listOfNotNull(pin?.identityKeyBase64?.takeIf { it.isNotBlank() })
        }

        val safety = if (peerKeys.isNotEmpty()) {
            SafetyNumberHelper.computeMultiDeviceSafetyNumber(
                localUid = localUid,
                localIdentityKeysBase64 = ownKeys,
                peerUid = peerUid,
                peerIdentityKeysBase64 = peerKeys,
            )
        } else {
            ""
        }

        val anyDevicePinWarning = activePeerBundles.any { bundle ->
            val dPin = vault.peerPins[sessionKey(bundle.uid, bundle.deviceId)]
            dPin?.keyChanged == true ||
                (dPin != null && dPin.identityKeyBase64 != bundle.identityKey)
        }
        val keyChanged = pin?.keyChanged == true ||
            anyDevicePinWarning ||
            (pin != null &&
                activePeerBundles.size == 1 &&
                primaryBundle != null &&
                pin.identityKeyBase64 != primaryBundle.identityKey)

        val peerSummaries = activePeerBundles.map { b ->
            val dPin = vault.peerPins[sessionKey(b.uid, b.deviceId)]
            DeviceKeySummary(
                uid = b.uid,
                deviceId = b.deviceId,
                deviceName = b.deviceName.ifBlank { "Authorized Device" },
                deviceType = b.deviceType,
                fingerprint = SafetyNumberHelper.shortKeyFingerprint(b.identityKey),
                keyVersion = b.keyVersion,
                isCurrentDevice = false,
                verified = (dPin?.verified == true || pin?.verified == true) && !keyChanged,
                keyChanged = dPin?.keyChanged == true,
            )
        }

        val ownSummaries = buildList {
            val seenIds = mutableSetOf<String>()
            ownBundles.filter { !it.revoked && it.deviceId.isNotBlank() }.forEach { b ->
                seenIds.add(b.deviceId)
                add(
                    DeviceKeySummary(
                        uid = b.uid,
                        deviceId = b.deviceId,
                        deviceName = b.deviceName.ifBlank { "Authorized Device" },
                        deviceType = b.deviceType,
                        fingerprint = SafetyNumberHelper.shortKeyFingerprint(b.identityKey),
                        keyVersion = b.keyVersion,
                        isCurrentDevice = b.deviceId == own.deviceId,
                        verified = true,
                        keyChanged = false,
                    ),
                )
            }
            if (own.deviceId !in seenIds) {
                add(
                    0,
                    DeviceKeySummary(
                        uid = localUid,
                        deviceId = own.deviceId,
                        deviceName = "This Device",
                        deviceType = "android_phone",
                        fingerprint = SafetyNumberHelper.shortKeyFingerprint(own.identityKey),
                        keyVersion = own.keyVersion,
                        isCurrentDevice = true,
                        verified = true,
                        keyChanged = false,
                    ),
                )
            }
        }

        val primaryPeerIdentity = primaryBundle?.identityKey ?: pin?.identityKeyBase64.orEmpty()
        E2eeVerificationState(
            peerUid = peerUid,
            peerDisplayName = peerDisplayName,
            safetyNumberFormatted = safety,
            ownFingerprint = SafetyNumberHelper.shortKeyFingerprint(own.identityKey),
            peerFingerprint = SafetyNumberHelper.shortKeyFingerprint(primaryPeerIdentity),
            ownDeviceId = own.deviceId,
            isVerified = pin?.verified == true && !keyChanged,
            keyChangedWarning = keyChanged,
            hasPeerBundle = activePeerBundles.any { it.hasCompletePublicMaterial() },
            peerKeyVersion = primaryBundle?.keyVersion ?: 0,
            ownKeyVersion = own.keyVersion,
            ownSignedPreKeyRotatedAtMillis = vault.currentSignedPreKey?.createdAtMillis ?: 0L,
            peerDevices = peerSummaries,
            ownActiveDevices = ownSummaries,
        )
    }

    private fun sessionKey(uid: String, deviceId: String): String {
        return if (deviceId.isBlank()) uid else "$uid:$deviceId"
    }

    private fun verifySignedPreKeyBundle(bundle: PublicKeyBundle) {
        val signPub = decodeB64(bundle.signingPublicKey)
        val sigBytes = decodeB64(bundle.signedPreKeySignature)
        val payload = signedPreKeyTranscript(
            deviceId = bundle.deviceId,
            signedPreKeyId = bundle.signedPreKeyId,
            signedPreKeyPublic = bundle.signedPreKeyPublic,
        )
        Ed25519Verify(signPub).verify(sigBytes, payload)
    }

    private fun getOrCreateInitiatorSessionLocked(peerBundle: PublicKeyBundle): RatchetSessionState {
        val sk = sessionKey(peerBundle.uid, peerBundle.deviceId)
        val existing = vault.sessions[sk]
            ?: vault.sessions[peerBundle.uid]?.takeIf {
                it.peerIdentityKey == peerBundle.identityKey &&
                    it.peerKeyVersion == peerBundle.keyVersion
            }
        if (existing != null &&
            existing.peerIdentityKey == peerBundle.identityKey &&
            existing.peerKeyVersion == peerBundle.keyVersion
        ) {
            if (!vault.sessions.containsKey(sk)) {
                vault.sessions[sk] = existing
            }
            return existing
        }

        // Perform X3DH initiator agreement
        val aliceIkPriv = decodeB64(vault.identityDh!!.privateBase64)
        val aliceEk = generateX25519Pair()
        val aliceEkPriv = decodeB64(aliceEk.privateBase64)

        val bobIkPub = decodeB64(peerBundle.identityKey)
        val bobSpkPub = decodeB64(peerBundle.signedPreKeyPublic)
        val opkList = peerBundle.oneTimePreKeys.entries.toList()
        val selectedOpkEntry = if (opkList.isNotEmpty()) {
            opkList[secureRandom.nextInt(opkList.size)]
        } else {
            null
        }
        val bobOpkPub = selectedOpkEntry?.let { decodeB64(it.value) }

        val dh1 = X25519.computeSharedSecret(aliceIkPriv, bobSpkPub)
        val dh2 = X25519.computeSharedSecret(aliceEkPriv, bobIkPub)
        val dh3 = X25519.computeSharedSecret(aliceEkPriv, bobSpkPub)
        val dh4 = bobOpkPub?.let { X25519.computeSharedSecret(aliceEkPriv, it) }

        val sharedSecret = deriveX3dhSharedSecret(dh1, dh2, dh3, dh4)
        val initialRatchetSelf = generateX25519Pair()
        val dhRatchet = X25519.computeSharedSecret(decodeB64(initialRatchetSelf.privateBase64), bobSpkPub)
        val (rootKey, ckS) = kdfRootKey(sharedSecret, dhRatchet)

        return RatchetSessionState(
            peerUid = peerBundle.uid,
            peerIdentityKey = peerBundle.identityKey,
            peerSigningKey = peerBundle.signingPublicKey,
            peerKeyVersion = peerBundle.keyVersion,
            rootKeyBase64 = encodeB64(rootKey),
            dhSelf = initialRatchetSelf,
            dhRemotePublic = peerBundle.signedPreKeyPublic,
            sendingChainKeyBase64 = encodeB64(ckS),
            receivingChainKeyBase64 = null,
            sendCounter = 0,
            recvCounter = 0,
            prevSendChainLength = 0,
            pendingX3dhEphemeralPub = aliceEk.publicBase64,
            pendingSignedPreKeyId = peerBundle.signedPreKeyId,
            pendingOneTimePreKeyId = selectedOpkEntry?.key,
        ).also {
            vault.sessions[sk] = it
        }
    }

    private fun createResponderSessionLocked(
        peerUid: String,
        header: E2eeHeader,
        x3dhEphemeralKey: String,
        signedPreKey: SignedPreKeyRecord,
        oneTimePreKey: KeyPairRecord?,
    ): RatchetSessionState {
        val bobIkPriv = decodeB64(vault.identityDh!!.privateBase64)
        val bobSpkPriv = decodeB64(signedPreKey.keyPair.privateBase64)
        val aliceIkPub = decodeB64(header.senderIdentityKey)
        val aliceEkPub = decodeB64(x3dhEphemeralKey)

        val dh1 = X25519.computeSharedSecret(bobSpkPriv, aliceIkPub)
        val dh2 = X25519.computeSharedSecret(bobIkPriv, aliceEkPub)
        val dh3 = X25519.computeSharedSecret(bobSpkPriv, aliceEkPub)
        val dh4 = oneTimePreKey?.let { X25519.computeSharedSecret(decodeB64(it.privateBase64), aliceEkPub) }

        val sharedSecret = deriveX3dhSharedSecret(dh1, dh2, dh3, dh4)
        return RatchetSessionState(
            peerUid = peerUid,
            peerIdentityKey = header.senderIdentityKey,
            peerSigningKey = header.senderSigningKey,
            peerKeyVersion = 1,
            rootKeyBase64 = encodeB64(sharedSecret),
            dhSelf = signedPreKey.keyPair,
            dhRemotePublic = null,
            sendingChainKeyBase64 = null,
            receivingChainKeyBase64 = null,
            sendCounter = 0,
            recvCounter = 0,
            prevSendChainLength = 0,
        )
    }

    private fun dhRatchetStepReceive(session: RatchetSessionState, nextRemoteRatchetKey: String) {
        session.prevSendChainLength = session.sendCounter
        session.sendCounter = 0
        session.recvCounter = 0
        session.dhRemotePublic = nextRemoteRatchetKey

        val remotePub = decodeB64(nextRemoteRatchetKey)
        val dhRecv = X25519.computeSharedSecret(decodeB64(session.dhSelf.privateBase64), remotePub)
        val (rk1, ckR) = kdfRootKey(decodeB64(session.rootKeyBase64), dhRecv)
        session.receivingChainKeyBase64 = encodeB64(ckR)

        val nextSelf = generateX25519Pair()
        val dhSend = X25519.computeSharedSecret(decodeB64(nextSelf.privateBase64), remotePub)
        val (rk2, ckS) = kdfRootKey(rk1, dhSend)
        session.dhSelf = nextSelf
        session.rootKeyBase64 = encodeB64(rk2)
        session.sendingChainKeyBase64 = encodeB64(ckS)
    }

    private fun skipMessageKeysInSession(session: RatchetSessionState, untilCounter: Int) {
        val currentRecvCkB64 = session.receivingChainKeyBase64 ?: return
        val remoteRatchet = session.dhRemotePublic ?: return
        if (untilCounter < session.recvCounter) return
        val delta = untilCounter - session.recvCounter
        require(delta <= E2eeProtocolConstants.MAX_SKIPPED_MESSAGE_KEYS) {
            "Too many skipped messages in ratchet chain."
        }
        var ckBytes = decodeB64(currentRecvCkB64)
        while (session.recvCounter < untilCounter) {
            val (nextCk, mk) = kdfChainKey(ckBytes)
            val skipKey = "$remoteRatchet:${session.recvCounter}"
            if (session.skippedMessageKeys.size >= E2eeProtocolConstants.MAX_SKIPPED_MESSAGE_KEYS) {
                val oldestKey = session.skippedMessageKeys.entries.firstOrNull()?.key
                if (oldestKey != null) {
                    session.skippedMessageKeys.remove(oldestKey)
                }
            }
            session.skippedMessageKeys[skipKey] = encodeB64(mk)
            ckBytes = nextCk
            session.recvCounter += 1
        }
        session.receivingChainKeyBase64 = encodeB64(ckBytes)
    }

    private fun encryptSenderSelfEnvelopeLocked(
        plaintextBytes: ByteArray,
        conversationId: String,
        messageId: String,
        senderId: String,
        receiverId: String,
    ): String {
        val ownDh = vault.identityDh!!
        val salt = ByteArray(16).also { secureRandom.nextBytes(it) }
        val selfSecret = X25519.computeSharedSecret(
            decodeB64(ownDh.privateBase64),
            decodeB64(ownDh.publicBase64),
        )
        val key = Hkdf.computeHkdf(
            "HmacSha256",
            selfSecret,
            salt,
            "CalcE2EE_SelfEnvelope_v1".toByteArray(StandardCharsets.UTF_8),
            32,
        )
        val aad = buildSelfAad(conversationId, messageId, senderId, receiverId)
        val encrypted = AesGcmJce(key).encrypt(plaintextBytes, aad)
        return encodeB64(salt + encrypted)
    }

    private fun decryptSenderSelfEnvelopeLocked(
        encoded: String,
        conversationId: String,
        messageId: String,
        senderId: String,
        receiverId: String,
    ): ByteArray? {
        return runCatching {
            val combined = decodeB64(encoded)
            if (combined.size <= 16) return null
            val salt = combined.copyOfRange(0, 16)
            val ciphertext = combined.copyOfRange(16, combined.size)
            val ownDh = vault.identityDh ?: return null
            val selfSecret = X25519.computeSharedSecret(
                decodeB64(ownDh.privateBase64),
                decodeB64(ownDh.publicBase64),
            )
            val key = Hkdf.computeHkdf(
                "HmacSha256",
                selfSecret,
                salt,
                "CalcE2EE_SelfEnvelope_v1".toByteArray(StandardCharsets.UTF_8),
                32,
            )
            val aad = buildSelfAad(conversationId, messageId, senderId, receiverId)
            AesGcmJce(key).decrypt(ciphertext, aad)
        }.getOrNull()
    }

    private fun findSignedPreKeyLocked(signedPreKeyId: Int): SignedPreKeyRecord? {
        val current = vault.currentSignedPreKey
        if (current != null && current.id == signedPreKeyId) return current
        return vault.previousSignedPreKeys[signedPreKeyId]
    }

    private fun rotateSignedPreKeyLocked(incrementVersion: Boolean) {
        val previous = vault.currentSignedPreKey
        if (previous != null) {
            vault.previousSignedPreKeys[previous.id] = previous
            while (vault.previousSignedPreKeys.size > E2eeProtocolConstants.MAX_RETAINED_SIGNED_PREKEYS) {
                val oldestKey = vault.previousSignedPreKeys.keys.minOrNull() ?: break
                vault.previousSignedPreKeys.remove(oldestKey)
            }
        }
        val newId = vault.nextSignedPreKeyId
        vault.nextSignedPreKeyId = newId + 1
        val spkPair = generateX25519Pair()
        val signer = Ed25519Sign(decodeB64(vault.identitySigning!!.privateBase64))
        val transcript = signedPreKeyTranscript(vault.deviceId, newId, spkPair.publicBase64)
        val sig = signer.sign(transcript)
        vault.currentSignedPreKey = SignedPreKeyRecord(
            id = newId,
            keyPair = spkPair,
            signatureBase64 = encodeB64(sig),
            createdAtMillis = clockMillis(),
        )
        if (incrementVersion) {
            vault.keyVersion += 1
        }
    }

    private fun refillOneTimePreKeysLocked() {
        while (vault.oneTimePreKeys.size < E2eeProtocolConstants.TARGET_ONE_TIME_PREKEYS) {
            val id = "opk_${vault.nextOneTimePreKeyId}"
            vault.nextOneTimePreKeyId += 1
            vault.oneTimePreKeys[id] = generateX25519Pair()
        }
    }

    private fun buildPublicKeyBundleLocked(): PublicKeyBundle {
        val spk = vault.currentSignedPreKey!!
        val opkPublicMap = vault.oneTimePreKeys.mapValues { it.value.publicBase64 }
        return PublicKeyBundle(
            id = localUid,
            uid = localUid,
            deviceId = vault.deviceId,
            keyVersion = vault.keyVersion,
            identityKey = vault.identityDh!!.publicBase64,
            signingPublicKey = vault.identitySigning!!.publicBase64,
            signedPreKeyId = spk.id,
            signedPreKeyPublic = spk.keyPair.publicBase64,
            signedPreKeySignature = spk.signatureBase64,
            oneTimePreKeys = opkPublicMap,
        )
    }

    fun getCachedPayload(messageId: String): E2eeMessagePayload? = synchronized(lock) {
        if (messageId.isBlank()) return@synchronized null
        loadVaultIfNeeded()
        val raw = vault.decryptedCache[messageId] ?: vault.restoredCache[messageId] ?: return@synchronized null
        E2eeMessagePayload.decodeJson(raw)
    }

    fun importRestoredPayloads(entries: Map<String, E2eeMessagePayload>): Int = synchronized(lock) {
        if (entries.isEmpty()) return@synchronized 0
        loadVaultIfNeeded()
        var imported = 0
        entries.forEach { (msgId, payload) ->
            if (msgId.isNotBlank() && !vault.restoredCache.containsKey(msgId)) {
                while (vault.restoredCache.size >= MAX_RESTORED_CACHE_ENTRIES) {
                    val oldest = vault.restoredCache.entries.firstOrNull()?.key ?: break
                    vault.restoredCache.remove(oldest)
                }
                vault.restoredCache[msgId] = payload.encodeJson()
                imported += 1
            }
        }
        if (imported > 0) {
            persistVaultLocked()
        }
        imported
    }

    fun reloadFromPersistence() = synchronized(lock) {
        loaded = false
        loadVaultIfNeeded()
    }

    private fun cacheDecryptedPayloadLocked(messageId: String, json: String) {
        if (vault.decryptedCache.size >= MAX_DECRYPTED_CACHE_ENTRIES && !vault.decryptedCache.containsKey(messageId)) {
            val oldest = vault.decryptedCache.entries.firstOrNull()?.key
            if (oldest != null) {
                vault.decryptedCache.remove(oldest)
            }
        }
        vault.decryptedCache[messageId] = json
    }

    private fun loadVaultIfNeeded() {
        if (loaded) return
        val raw = persistence.loadJson(localUid)
        if (!raw.isNullOrBlank()) {
            decodeVaultJson(raw)?.let { vault = it }
        }
        loaded = true
    }

    private fun persistVaultLocked() {
        persistence.saveJson(localUid, encodeVaultJson(vault))
    }

    private fun generateX25519Pair(): KeyPairRecord {
        val priv = X25519.generatePrivateKey()
        val pub = X25519.publicFromPrivate(priv)
        return KeyPairRecord(encodeB64(pub), encodeB64(priv))
    }

    private fun deriveX3dhSharedSecret(
        dh1: ByteArray,
        dh2: ByteArray,
        dh3: ByteArray,
        dh4: ByteArray?,
    ): ByteArray {
        val prefix = ByteArray(32) { 0xFF.toByte() }
        val ikm = if (dh4 != null) {
            prefix + dh1 + dh2 + dh3 + dh4
        } else {
            prefix + dh1 + dh2 + dh3
        }
        val salt = ByteArray(32)
        return Hkdf.computeHkdf(
            "HmacSha256",
            ikm,
            salt,
            "CalcE2EE_X3DH_v1".toByteArray(StandardCharsets.UTF_8),
            32,
        )
    }

    private fun kdfRootKey(rootKey: ByteArray, dhOutput: ByteArray): Pair<ByteArray, ByteArray> {
        val derived = Hkdf.computeHkdf(
            "HmacSha256",
            dhOutput,
            rootKey,
            "CalcE2EE_RK_v1".toByteArray(StandardCharsets.UTF_8),
            64,
        )
        return derived.copyOfRange(0, 32) to derived.copyOfRange(32, 64)
    }

    private fun kdfChainKey(chainKey: ByteArray): Pair<ByteArray, ByteArray> {
        val nextChain = hmacSha256(chainKey, byteArrayOf(0x02))
        val msgKey = hmacSha256(chainKey, byteArrayOf(0x01))
        return nextChain to msgKey
    }

    private fun hmacSha256(key: ByteArray, input: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(input)
    }

    private fun signedPreKeyTranscript(
        deviceId: String,
        signedPreKeyId: Int,
        signedPreKeyPublic: String,
    ): ByteArray {
        return "CalcE2EE_SPK_v1|$deviceId|$signedPreKeyId|$signedPreKeyPublic"
            .toByteArray(StandardCharsets.UTF_8)
    }

    private fun buildMessageAad(
        conversationId: String,
        messageId: String,
        senderId: String,
        receiverId: String,
        header: E2eeHeader,
    ): ByteArray {
        return "CalcMsg_v1|$conversationId|$messageId|$senderId|$receiverId|${header.canonicalAadSuffix()}"
            .toByteArray(StandardCharsets.UTF_8)
    }

    private fun buildSelfAad(
        conversationId: String,
        messageId: String,
        senderId: String,
        receiverId: String,
    ): ByteArray {
        return "CalcSelf_v1|$conversationId|$messageId|$senderId|$receiverId"
            .toByteArray(StandardCharsets.UTF_8)
    }

    private fun buildMediaAad(conversationId: String, messageId: String, kind: String): ByteArray {
        return "CalcMedia_v1|$conversationId|$messageId|$kind".toByteArray(StandardCharsets.UTF_8)
    }

    private fun sha256FileBase64(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = fis.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return encodeB64(digest.digest())
    }

    private fun encodeB64(bytes: ByteArray): String = Base64.encode(bytes)

    private fun decodeB64(value: String): ByteArray = Base64.decode(value)

    private fun RatchetSessionState.deepCopy(): RatchetSessionState {
        return copy(
            skippedMessageKeys = LinkedHashMap(skippedMessageKeys),
        )
    }

    private fun JsonObject.optString(key: String, defaultValue: String = ""): String {
        val el = get(key) ?: return defaultValue
        return if (el.isJsonNull) defaultValue else runCatching { el.asString }.getOrDefault(defaultValue)
    }

    private fun JsonObject.optInt(key: String, defaultValue: Int = 0): Int {
        val el = get(key) ?: return defaultValue
        return if (el.isJsonNull) defaultValue else runCatching { el.asInt }.getOrDefault(defaultValue)
    }

    private fun JsonObject.optLong(key: String, defaultValue: Long = 0L): Long {
        val el = get(key) ?: return defaultValue
        return if (el.isJsonNull) defaultValue else runCatching { el.asLong }.getOrDefault(defaultValue)
    }

    private fun JsonObject.optBoolean(key: String, defaultValue: Boolean = false): Boolean {
        val el = get(key) ?: return defaultValue
        return if (el.isJsonNull) defaultValue else runCatching { el.asBoolean }.getOrDefault(defaultValue)
    }

    private fun JsonObject.optObj(key: String): JsonObject? {
        val el = get(key) ?: return null
        return if (el.isJsonObject) el.asJsonObject else null
    }

    private fun encodeVaultJson(state: VaultState): String {
        val root = JsonObject().apply {
            addProperty("deviceId", state.deviceId)
            addProperty("keyVersion", state.keyVersion)
            addProperty("nextSignedPreKeyId", state.nextSignedPreKeyId)
            addProperty("nextOneTimePreKeyId", state.nextOneTimePreKeyId)
            state.identityDh?.let { add("identityDh", encodeKeyPair(it)) }
            state.identitySigning?.let { add("identitySigning", encodeKeyPair(it)) }
            state.currentSignedPreKey?.let { add("currentSignedPreKey", encodeSpk(it)) }

            val prevSpksJson = JsonObject()
            state.previousSignedPreKeys.forEach { (id, spk) ->
                prevSpksJson.add(id.toString(), encodeSpk(spk))
            }
            add("previousSignedPreKeys", prevSpksJson)

            val opksJson = JsonObject()
            state.oneTimePreKeys.forEach { (id, kp) ->
                opksJson.add(id, encodeKeyPair(kp))
            }
            add("oneTimePreKeys", opksJson)

            val sessionsJson = JsonObject()
            state.sessions.forEach { (peerUid, sess) ->
                sessionsJson.add(peerUid, encodeSession(sess))
            }
            add("sessions", sessionsJson)

            val pinsJson = JsonObject()
            state.peerPins.forEach { (peerUid, pin) ->
                pinsJson.add(
                    peerUid,
                    JsonObject().apply {
                        addProperty("peerUid", pin.peerUid)
                        addProperty("identityKeyBase64", pin.identityKeyBase64)
                        addProperty("signingKeyBase64", pin.signingKeyBase64)
                        addProperty("verified", pin.verified)
                        addProperty("keyChanged", pin.keyChanged)
                        addProperty("lastChangedAtMillis", pin.lastChangedAtMillis)
                    },
                )
            }
            add("peerPins", pinsJson)

            val cacheJson = JsonObject()
            state.decryptedCache.forEach { (msgId, payloadJson) ->
                cacheJson.addProperty(msgId, payloadJson)
            }
            add("decryptedCache", cacheJson)

            val restoredJson = JsonObject()
            state.restoredCache.forEach { (msgId, payloadJson) ->
                restoredJson.addProperty(msgId, payloadJson)
            }
            add("restoredCache", restoredJson)
        }
        return root.toString()
    }

    private fun decodeVaultJson(raw: String): VaultState? {
        return runCatching {
            val root = JsonParser.parseString(raw).asJsonObject
            val state = VaultState(
                deviceId = root.optString("deviceId", ""),
                keyVersion = root.optInt("keyVersion", 1),
                nextSignedPreKeyId = root.optInt("nextSignedPreKeyId", 1),
                nextOneTimePreKeyId = root.optInt("nextOneTimePreKeyId", 1),
                identityDh = root.optObj("identityDh")?.let(::decodeKeyPair),
                identitySigning = root.optObj("identitySigning")?.let(::decodeKeyPair),
                currentSignedPreKey = root.optObj("currentSignedPreKey")?.let(::decodeSpk),
            )
            root.optObj("previousSignedPreKeys")?.entrySet()?.forEach { (k, el) ->
                val id = k.toIntOrNull()
                val spk = if (el.isJsonObject) decodeSpk(el.asJsonObject) else null
                if (id != null && spk != null) {
                    state.previousSignedPreKeys[id] = spk
                }
            }
            root.optObj("oneTimePreKeys")?.entrySet()?.forEach { (k, el) ->
                if (el.isJsonObject) {
                    decodeKeyPair(el.asJsonObject)?.let { state.oneTimePreKeys[k] = it }
                }
            }
            root.optObj("sessions")?.entrySet()?.forEach { (peerUid, el) ->
                if (el.isJsonObject) {
                    decodeSession(el.asJsonObject)?.let { state.sessions[peerUid] = it }
                }
            }
            root.optObj("peerPins")?.entrySet()?.forEach { (peerUid, el) ->
                if (el.isJsonObject) {
                    val p = el.asJsonObject
                    state.peerPins[peerUid] = PeerTrustRecord(
                        peerUid = p.optString("peerUid", peerUid),
                        identityKeyBase64 = p.optString("identityKeyBase64", ""),
                        signingKeyBase64 = p.optString("signingKeyBase64", ""),
                        verified = p.optBoolean("verified", false),
                        keyChanged = p.optBoolean("keyChanged", false),
                        lastChangedAtMillis = p.optLong("lastChangedAtMillis", 0L),
                    )
                }
            }
            root.optObj("decryptedCache")?.entrySet()?.forEach { (msgId, el) ->
                if (!el.isJsonNull) {
                    val payload = runCatching { el.asString }.getOrDefault("")
                    if (payload.isNotBlank()) {
                        state.decryptedCache[msgId] = payload
                    }
                }
            }
            root.optObj("restoredCache")?.entrySet()?.forEach { (msgId, el) ->
                if (!el.isJsonNull) {
                    val payload = runCatching { el.asString }.getOrDefault("")
                    if (payload.isNotBlank()) {
                        state.restoredCache[msgId] = payload
                    }
                }
            }
            state
        }.getOrNull()
    }

    private fun encodeKeyPair(kp: KeyPairRecord): JsonObject {
        return JsonObject().apply {
            addProperty("pub", kp.publicBase64)
            addProperty("priv", kp.privateBase64)
        }
    }

    private fun decodeKeyPair(obj: JsonObject): KeyPairRecord? {
        val pub = obj.optString("pub", "")
        val priv = obj.optString("priv", "")
        return if (pub.isNotBlank() && priv.isNotBlank()) KeyPairRecord(pub, priv) else null
    }

    private fun encodeSpk(spk: SignedPreKeyRecord): JsonObject {
        return JsonObject().apply {
            addProperty("id", spk.id)
            add("kp", encodeKeyPair(spk.keyPair))
            addProperty("sig", spk.signatureBase64)
            addProperty("createdAt", spk.createdAtMillis)
        }
    }

    private fun decodeSpk(obj: JsonObject): SignedPreKeyRecord? {
        val id = obj.optInt("id", 0)
        val kp = obj.optObj("kp")?.let(::decodeKeyPair) ?: return null
        val sig = obj.optString("sig", "")
        val createdAt = obj.optLong("createdAt", 0L)
        return if (id >= 1 && sig.isNotBlank()) SignedPreKeyRecord(id, kp, sig, createdAt) else null
    }

    private fun encodeSession(s: RatchetSessionState): JsonObject {
        val skippedJson = JsonObject()
        s.skippedMessageKeys.forEach { (k, v) -> skippedJson.addProperty(k, v) }
        return JsonObject().apply {
            addProperty("peerUid", s.peerUid)
            addProperty("peerIdentityKey", s.peerIdentityKey)
            addProperty("peerSigningKey", s.peerSigningKey)
            addProperty("peerKeyVersion", s.peerKeyVersion)
            addProperty("rootKey", s.rootKeyBase64)
            add("dhSelf", encodeKeyPair(s.dhSelf))
            s.dhRemotePublic?.let { addProperty("dhRemotePublic", it) }
            s.sendingChainKeyBase64?.let { addProperty("ckS", it) }
            s.receivingChainKeyBase64?.let { addProperty("ckR", it) }
            addProperty("sendCounter", s.sendCounter)
            addProperty("recvCounter", s.recvCounter)
            addProperty("prevSendChainLength", s.prevSendChainLength)
            s.pendingX3dhEphemeralPub?.let { addProperty("pendingX3dhEph", it) }
            addProperty("pendingSpkId", s.pendingSignedPreKeyId)
            s.pendingOneTimePreKeyId?.let { addProperty("pendingOpkId", it) }
            add("skipped", skippedJson)
        }
    }

    private fun decodeSession(obj: JsonObject): RatchetSessionState? {
        val peerUid = obj.optString("peerUid", "")
        val peerIk = obj.optString("peerIdentityKey", "")
        val rootKey = obj.optString("rootKey", "")
        val dhSelf = obj.optObj("dhSelf")?.let(::decodeKeyPair) ?: return null
        if (peerUid.isBlank() || peerIk.isBlank() || rootKey.isBlank()) return null

        val skipped = linkedMapOf<String, String>()
        obj.optObj("skipped")?.entrySet()?.forEach { (k, el) ->
            if (!el.isJsonNull) {
                val v = runCatching { el.asString }.getOrDefault("")
                if (v.isNotBlank()) skipped[k] = v
            }
        }
        return RatchetSessionState(
            peerUid = peerUid,
            peerIdentityKey = peerIk,
            peerSigningKey = obj.optString("peerSigningKey", ""),
            peerKeyVersion = obj.optInt("peerKeyVersion", 1),
            rootKeyBase64 = rootKey,
            dhSelf = dhSelf,
            dhRemotePublic = obj.optString("dhRemotePublic", "").takeIf { it.isNotBlank() },
            sendingChainKeyBase64 = obj.optString("ckS", "").takeIf { it.isNotBlank() },
            receivingChainKeyBase64 = obj.optString("ckR", "").takeIf { it.isNotBlank() },
            sendCounter = obj.optInt("sendCounter", 0),
            recvCounter = obj.optInt("recvCounter", 0),
            prevSendChainLength = obj.optInt("prevSendChainLength", 0),
            pendingX3dhEphemeralPub = obj.optString("pendingX3dhEph", "").takeIf { it.isNotBlank() },
            pendingSignedPreKeyId = obj.optInt("pendingSpkId", 0),
            pendingOneTimePreKeyId = obj.optString("pendingOpkId", "").takeIf { it.isNotBlank() },
            skippedMessageKeys = skipped,
        )
    }

    data class EncryptedMediaFileOutput(
        val encryptedFile: File,
        val keyBase64: String,
        val sha256Base64: String,
        val encryptedSizeBytes: Long,
    )

    private companion object {
        const val STREAM_SEGMENT_BYTES = 64 * 1024
        const val MAX_DECRYPTED_CACHE_ENTRIES = 500
        const val MAX_RESTORED_CACHE_ENTRIES = 20_000
    }
}
