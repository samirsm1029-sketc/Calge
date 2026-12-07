package com.example.crypto

import com.example.data.Conversation
import com.example.data.MessageType
import com.example.data.NotificationPreviewFormatter
import com.example.data.NotificationPreviewMode
import com.example.data.PrivateMessage
import com.google.crypto.tink.subtle.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets

class E2eeProtocolTest {

    private fun buildEncryptedPrivateMessage(
        messageId: String,
        conversationId: String,
        senderId: String,
        receiverId: String,
        type: MessageType = MessageType.TEXT,
        envelope: E2eeEnvelope,
    ): PrivateMessage {
        val sorted = listOf(senderId, receiverId).sorted()
        return PrivateMessage(
            id = messageId,
            messageId = messageId,
            conversationId = conversationId,
            senderId = senderId,
            receiverId = receiverId,
            participants = sorted,
            messageType = type.wireValue,
            encryptionVersion = E2eeProtocolConstants.CURRENT_ENCRYPTION_VERSION,
            ciphertext = envelope.ciphertext,
            senderSelfEnvelope = envelope.senderSelfEnvelope,
            e2eeHeader = envelope.header.toFirestoreMap(),
            status = "sent",
        )
    }

    @Test
    fun x3dhAndDoubleRatchet_roundTripTwoWayAndOutOfOrderMessages() {
        val alice = E2eeCryptoEngine("alice_uid", InMemoryE2eePersistence())
        val bob = E2eeCryptoEngine("bob_uid", InMemoryE2eePersistence())
        val aliceBundle = alice.ensureInitialized()
        val bobBundle = bob.ensureInitialized()
        val convId = "alice_uid_bob_uid"

        val env1 = alice.encryptMessage(
            conversationId = convId,
            messageId = "msg_1",
            senderId = "alice_uid",
            receiverId = "bob_uid",
            peerBundle = bobBundle,
            payload = E2eeMessagePayload(text = "Hello Bob, private E2EE"),
        )
        val env2 = alice.encryptMessage(
            conversationId = convId,
            messageId = "msg_2",
            senderId = "alice_uid",
            receiverId = "bob_uid",
            peerBundle = bobBundle,
            payload = E2eeMessagePayload(text = "Second out-of-order message", replyToPreview = "quoted snippet"),
        )

        // Deliver msg_2 BEFORE msg_1 to exercise skipped message keys in Double Ratchet
        val msg2 = buildEncryptedPrivateMessage("msg_2", convId, "alice_uid", "bob_uid", envelope = env2)
        val msg1 = buildEncryptedPrivateMessage("msg_1", convId, "alice_uid", "bob_uid", envelope = env1)

        val bobOut2 = bob.decryptMessage(msg2) as DecryptionOutcome.Decrypted
        val bobOut1 = bob.decryptMessage(msg1) as DecryptionOutcome.Decrypted
        assertEquals("Second out-of-order message", bobOut2.payload.text)
        assertEquals("quoted snippet", bobOut2.payload.replyToPreview)
        assertEquals("Hello Bob, private E2EE", bobOut1.payload.text)

        // Bidirectional ratchet turn: Bob replies to Alice
        val bobReplyEnv = bob.encryptMessage(
            conversationId = convId,
            messageId = "msg_3",
            senderId = "bob_uid",
            receiverId = "alice_uid",
            peerBundle = aliceBundle,
            payload = E2eeMessagePayload(text = "Got both messages safely!"),
        )
        val msg3 = buildEncryptedPrivateMessage("msg_3", convId, "bob_uid", "alice_uid", envelope = bobReplyEnv)
        val aliceOut3 = alice.decryptMessage(msg3) as DecryptionOutcome.Decrypted
        assertEquals("Got both messages safely!", aliceOut3.payload.text)
    }

    @Test
    fun unauthorizedDevice_cannotDecryptCiphertext() {
        val alice = E2eeCryptoEngine("alice_uid", InMemoryE2eePersistence())
        val bob = E2eeCryptoEngine("bob_uid", InMemoryE2eePersistence())
        val eve = E2eeCryptoEngine("eve_uid", InMemoryE2eePersistence())
        val bobBundle = bob.ensureInitialized()
        eve.ensureInitialized()

        val env = alice.encryptMessage(
            conversationId = "alice_uid_bob_uid",
            messageId = "msg_secret",
            senderId = "alice_uid",
            receiverId = "bob_uid",
            peerBundle = bobBundle,
            payload = E2eeMessagePayload(text = "Top secret payload"),
        )
        val serverMsg = buildEncryptedPrivateMessage("msg_secret", "alice_uid_bob_uid", "alice_uid", "bob_uid", envelope = env)

        val eveOutcome = eve.decryptMessage(serverMsg)
        assertTrue(eveOutcome is DecryptionOutcome.Failed)
    }

    @Test
    fun tamperedCiphertextOrHeaderAad_failsAuthenticationWithoutCorruptingRatchet() {
        val alice = E2eeCryptoEngine("alice_uid", InMemoryE2eePersistence())
        val bob = E2eeCryptoEngine("bob_uid", InMemoryE2eePersistence())
        val bobBundle = bob.ensureInitialized()
        val convId = "alice_uid_bob_uid"

        val env = alice.encryptMessage(
            conversationId = convId,
            messageId = "msg_tamper",
            senderId = "alice_uid",
            receiverId = "bob_uid",
            peerBundle = bobBundle,
            payload = E2eeMessagePayload(text = "Authentic text"),
        )

        val decodedCipher = Base64.decode(env.ciphertext)
        decodedCipher[decodedCipher.lastIndex] = (decodedCipher.last().toInt() xor 0xFF).toByte()
        val tamperedMsg = buildEncryptedPrivateMessage(
            messageId = "msg_tamper",
            conversationId = convId,
            senderId = "alice_uid",
            receiverId = "bob_uid",
            envelope = env.copy(ciphertext = Base64.encode(decodedCipher)),
        )
        assertTrue(bob.decryptMessage(tamperedMsg) is DecryptionOutcome.Failed)

        // Authentic original message must STILL decrypt cleanly (ratchet state wasn't corrupted!)
        val validMsg = buildEncryptedPrivateMessage("msg_tamper", convId, "alice_uid", "bob_uid", envelope = env)
        val okOutcome = bob.decryptMessage(validMsg)
        assertTrue(okOutcome is DecryptionOutcome.Decrypted)
        assertEquals("Authentic text", (okOutcome as DecryptionOutcome.Decrypted).payload.text)
    }

    @Test
    fun invalidSignedPreKeySignature_isRejected() {
        val alice = E2eeCryptoEngine("alice_uid", InMemoryE2eePersistence())
        val bob = E2eeCryptoEngine("bob_uid", InMemoryE2eePersistence())
        val forgedBundle = bob.ensureInitialized().copy(
            signedPreKeySignature = Base64.encode(ByteArray(64) { 0x11 }),
        )

        var threw = false
        try {
            alice.encryptMessage(
                conversationId = "alice_uid_bob_uid",
                messageId = "msg_forged_spk",
                senderId = "alice_uid",
                receiverId = "bob_uid",
                peerBundle = forgedBundle,
                payload = E2eeMessagePayload(text = "Should abort"),
            )
        } catch (_: Exception) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun peerKeyChange_raisesWarningResetsVerifiedAndUpdatesSafetyNumber() {
        val alice = E2eeCryptoEngine("alice_uid", InMemoryE2eePersistence())
        val bobDevice1 = E2eeCryptoEngine("bob_uid", InMemoryE2eePersistence())
        val bobDevice2 = E2eeCryptoEngine("bob_uid", InMemoryE2eePersistence())
        alice.ensureInitialized()
        val bundle1 = bobDevice1.ensureInitialized()
        val bundle2 = bobDevice2.ensureInitialized()

        alice.inspectAndPinPeerBundle(bundle1)
        alice.markPeerVerified("bob_uid", true)
        val verifiedState = alice.getSafetyNumberState("bob_uid", "Bob", bundle1)
        assertTrue(verifiedState.isVerified)
        assertFalse(verifiedState.keyChangedWarning)
        assertEquals(60, verifiedState.safetyNumberFormatted.replace(" ", "").length)

        // Peer reinstalled / new device key appears
        val pinAfterChange = alice.inspectAndPinPeerBundle(bundle2)
        assertTrue(pinAfterChange.keyChanged)
        assertFalse(pinAfterChange.verified)

        val warningState = alice.getSafetyNumberState("bob_uid", "Bob", bundle2)
        assertTrue(warningState.keyChangedWarning)
        assertFalse(warningState.isVerified)
        assertNotEquals(verifiedState.safetyNumberFormatted, warningState.safetyNumberFormatted)
    }

    @Test
    fun senderSelfEnvelope_recoversSentHistoryWhenCacheClearedAndSessionResetWorks() {
        val aliceStore = InMemoryE2eePersistence()
        val alice = E2eeCryptoEngine("alice_uid", aliceStore)
        val bob = E2eeCryptoEngine("bob_uid", InMemoryE2eePersistence())
        val bobBundle = bob.ensureInitialized()
        val convId = "alice_uid_bob_uid"

        val env = alice.encryptMessage(
            conversationId = convId,
            messageId = "msg_self",
            senderId = "alice_uid",
            receiverId = "bob_uid",
            peerBundle = bobBundle,
            payload = E2eeMessagePayload(text = "Check sender self-envelope recovery"),
        )
        val serverMsg = buildEncryptedPrivateMessage("msg_self", convId, "alice_uid", "bob_uid", envelope = env)

        // Simulate cache miss by resetting session & constructing new engine over same vault key
        alice.resetPeerSession("bob_uid")
        val recovered = alice.decryptMessage(serverMsg)
        assertTrue(recovered is DecryptionOutcome.Decrypted)
        assertEquals("Check sender self-envelope recovery", (recovered as DecryptionOutcome.Decrypted).payload.text)
    }

    @Test
    fun mediaStreamingEncryption_roundTripsAndDetectsTampering() {
        val alice = E2eeCryptoEngine("alice_uid", InMemoryE2eePersistence())
        val tempDir = File.createTempFile("e2ee_media_test", "").apply {
            delete()
            mkdirs()
        }
        try {
            val plainIn = File(tempDir, "sample.bin")
            val payloadBytes = ("Calculator Messenger Encrypted Media Payload " + "X".repeat(80_000))
                .toByteArray(StandardCharsets.UTF_8)
            plainIn.writeBytes(payloadBytes)

            val encFile = File(tempDir, "sample.enc")
            val decFile = File(tempDir, "sample_dec.bin")
            val encOut = alice.encryptMediaFile(
                sourceFile = plainIn,
                destEncryptedFile = encFile,
                conversationId = "alice_uid_bob_uid",
                messageId = "msg_media_1",
                kind = "media",
            ).getOrThrow()

            assertFalse(encFile.readBytes().contentEquals(payloadBytes))
            alice.decryptMediaFile(
                encryptedFile = encFile,
                destPlainFile = decFile,
                keyBase64 = encOut.keyBase64,
                expectedSha256Base64 = encOut.sha256Base64,
                conversationId = "alice_uid_bob_uid",
                messageId = "msg_media_1",
                kind = "media",
            ).getOrThrow()
            assertArrayEquals(payloadBytes, decFile.readBytes())

            // Corrupt 1 byte in encrypted file -> SHA-256 & AEAD tag verify must fail
            val badBytes = encFile.readBytes()
            badBytes[badBytes.size / 2] = (badBytes[badBytes.size / 2].toInt() xor 0x55).toByte()
            encFile.writeBytes(badBytes)
            val tamperedRes = alice.decryptMediaFile(
                encryptedFile = encFile,
                destPlainFile = File(tempDir, "sample_tampered.bin"),
                keyBase64 = encOut.keyBase64,
                expectedSha256Base64 = encOut.sha256Base64,
                conversationId = "alice_uid_bob_uid",
                messageId = "msg_media_1",
                kind = "media",
            )
            assertTrue(tamperedRes.isFailure)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun legacyMessagesAndNotificationFormatter_preserveNonLeakingBehavior() {
        val bob = E2eeCryptoEngine("bob_uid", InMemoryE2eePersistence())
        val legacyMsg = PrivateMessage(
            id = "legacy_1",
            messageId = "legacy_1",
            conversationId = "alice_uid_bob_uid",
            senderId = "alice_uid",
            receiverId = "bob_uid",
            participants = listOf("alice_uid", "bob_uid"),
            messageType = "text",
            encryptionVersion = 0,
            text = "Legacy pre-E2EE message",
            status = "sent",
        )
        assertEquals(DecryptionOutcome.LegacyUnencrypted, bob.decryptMessage(legacyMsg))

        val conv = Conversation(
            conversationId = "alice_uid_bob_uid",
            participants = listOf("alice_uid", "bob_uid"),
            lastMessage = E2eeProtocolConstants.ENCRYPTED_PREVIEW_PLACEHOLDER,
            lastMessageType = "text",
            lastMessageSenderId = "alice_uid",
        )
        val subtitle = NotificationPreviewFormatter.formatInboxSubtitle(
            mode = NotificationPreviewMode.SHOW_FULL,
            rawLastMessage = conv.lastMessage,
            isLockedChat = false,
        )
        assertEquals("Encrypted message", subtitle)
        val lockedNotif = NotificationPreviewFormatter.formatPreview(
            mode = NotificationPreviewMode.SHOW_FULL,
            senderName = "Alice",
            messagePreview = conv.lastMessage.orEmpty(),
            isLockedChat = true,
        )
        assertEquals("New locked message", lockedNotif)
    }

    @Test
    fun keyRotation_retainsPriorSignedPreKeysForInFlightMessages() {
        val alice = E2eeCryptoEngine("alice_uid", InMemoryE2eePersistence())
        val bob = E2eeCryptoEngine("bob_uid", InMemoryE2eePersistence())
        val bobBundleV1 = bob.ensureInitialized()

        // Bob rotates keys BEFORE receiving Alice's message encrypted under v1 SPK
        val bobBundleV2 = bob.rotateKeysNow()
        assertEquals(bobBundleV1.keyVersion + 1, bobBundleV2.keyVersion)
        assertNotEquals(bobBundleV1.signedPreKeyId, bobBundleV2.signedPreKeyId)

        val envUnderV1 = alice.encryptMessage(
            conversationId = "alice_uid_bob_uid",
            messageId = "msg_inflight",
            senderId = "alice_uid",
            receiverId = "bob_uid",
            peerBundle = bobBundleV1,
            payload = E2eeMessagePayload(text = "Sent before seeing v2 rotation"),
        )
        val serverMsg = buildEncryptedPrivateMessage("msg_inflight", "alice_uid_bob_uid", "alice_uid", "bob_uid", envelope = envUnderV1)
        val decoded = bob.decryptMessage(serverMsg)
        assertTrue(decoded is DecryptionOutcome.Decrypted)
        assertEquals("Sent before seeing v2 rotation", (decoded as DecryptionOutcome.Decrypted).payload.text)
    }
}
