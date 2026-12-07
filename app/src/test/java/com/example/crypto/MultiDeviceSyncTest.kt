package com.example.crypto

import com.example.data.MessageType
import com.example.data.PrivateMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiDeviceSyncTest {

    private fun toPrivateMessage(
        messageId: String,
        conversationId: String,
        senderId: String,
        receiverId: String,
        envelope: E2eeEnvelope,
        type: MessageType = MessageType.TEXT,
    ): PrivateMessage {
        return PrivateMessage(
            id = messageId,
            messageId = messageId,
            conversationId = conversationId,
            senderId = senderId,
            receiverId = receiverId,
            participants = listOf(senderId, receiverId).sorted(),
            messageType = type.wireValue,
            encryptionVersion = E2eeProtocolConstants.CURRENT_ENCRYPTION_VERSION,
            ciphertext = envelope.ciphertext,
            senderSelfEnvelope = envelope.senderSelfEnvelope,
            e2eeHeader = envelope.header.toFirestoreMap(),
            deviceEnvelopes = envelope.toFirestoreDeviceEnvelopesMap(),
            status = "sent",
        )
    }

    private fun requireDecrypted(label: String, outcome: DecryptionOutcome): E2eeMessagePayload {
        if (outcome is DecryptionOutcome.Decrypted) return outcome.payload
        val reason = (outcome as? DecryptionOutcome.Failed)?.reason ?: outcome.toString()
        throw AssertionError("$label failed to decrypt: $reason")
    }

    @Test
    fun twoUsersTwoDevicesEach_syncsMessagesAcrossAllAuthorizedDevicesAndBlocksRevokedDevice() {
        val alicePhone = E2eeCryptoEngine("alice_uid", InMemoryE2eePersistence())
        val aliceTablet = E2eeCryptoEngine("alice_uid", InMemoryE2eePersistence())
        val bobPhone = E2eeCryptoEngine("bob_uid", InMemoryE2eePersistence())
        val bobWeb = E2eeCryptoEngine("bob_uid", InMemoryE2eePersistence())

        val alicePhoneBundle = alicePhone.ensureInitialized().copy(deviceName = "Alice Phone", deviceType = "android_phone")
        val aliceTabletBundle = aliceTablet.ensureInitialized().copy(deviceName = "Alice Tablet", deviceType = "android_tablet")
        val bobPhoneBundle = bobPhone.ensureInitialized().copy(deviceName = "Bob Phone", deviceType = "android_phone")
        val bobWebBundle = bobWeb.ensureInitialized().copy(deviceName = "Bob Web", deviceType = "web_app")

        val convId = "alice_uid_bob_uid"
        val allActiveBundles = listOf(alicePhoneBundle, aliceTabletBundle, bobPhoneBundle, bobWebBundle)

        // 1. Alice Phone sends message -> Bob Phone, Bob Web, AND Alice Tablet all decrypt it
        val env1 = alicePhone.encryptMessageForDevices(
            conversationId = convId,
            messageId = "msg_1",
            senderId = "alice_uid",
            receiverId = "bob_uid",
            targetBundles = allActiveBundles,
            payload = E2eeMessagePayload(text = "Hello across all authorized devices!"),
        )
        assertTrue(env1.deviceEnvelopes.containsKey("bob_uid:${bobPhoneBundle.deviceId}"))
        assertTrue(env1.deviceEnvelopes.containsKey("bob_uid:${bobWebBundle.deviceId}"))
        assertTrue(env1.deviceEnvelopes.containsKey("alice_uid:${aliceTabletBundle.deviceId}"))
        assertFalse(env1.deviceEnvelopes.containsKey("alice_uid:${alicePhoneBundle.deviceId}"))

        val msg1 = toPrivateMessage("msg_1", convId, "alice_uid", "bob_uid", env1)
        assertEquals(
            "Hello across all authorized devices!",
            requireDecrypted("bobPhone msg1", bobPhone.decryptMessage(msg1)).text,
        )
        assertEquals(
            "Hello across all authorized devices!",
            requireDecrypted("bobWeb msg1", bobWeb.decryptMessage(msg1)).text,
        )
        assertEquals(
            "Hello across all authorized devices!",
            requireDecrypted("aliceTablet msg1", aliceTablet.decryptMessage(msg1)).text,
        )

        // 2. Refresh public key bundles (reflecting OPK consumption after msg1) & Bob Web replies
        val refreshedBundles = listOf(
            alicePhone.getPublicKeyBundle().copy(deviceName = "Alice Phone", deviceType = "android_phone"),
            aliceTablet.getPublicKeyBundle().copy(deviceName = "Alice Tablet", deviceType = "android_tablet"),
            bobPhone.getPublicKeyBundle().copy(deviceName = "Bob Phone", deviceType = "android_phone"),
            bobWeb.getPublicKeyBundle().copy(deviceName = "Bob Web", deviceType = "web_app"),
        )
        val env2 = bobWeb.encryptMessageForDevices(
            conversationId = convId,
            messageId = "msg_2",
            senderId = "bob_uid",
            receiverId = "alice_uid",
            targetBundles = refreshedBundles,
            payload = E2eeMessagePayload(text = "Reply synced from Web client"),
        )
        val msg2 = toPrivateMessage("msg_2", convId, "bob_uid", "alice_uid", env2)
        assertEquals(
            "Reply synced from Web client",
            requireDecrypted("alicePhone msg2", alicePhone.decryptMessage(msg2)).text,
        )
        assertEquals(
            "Reply synced from Web client",
            requireDecrypted("aliceTablet msg2", aliceTablet.decryptMessage(msg2)).text,
        )
        assertEquals(
            "Reply synced from Web client",
            requireDecrypted("bobPhone msg2", bobPhone.decryptMessage(msg2)).text,
        )

        // 3. Multi-device Safety Number matches symmetrically between Alice's and Bob's devices
        val aliceState = alicePhone.getMultiDeviceSafetyNumberState(
            peerUid = "bob_uid",
            peerDisplayName = "Bob",
            peerBundles = listOf(bobPhoneBundle, bobWebBundle),
            ownBundles = listOf(alicePhoneBundle, aliceTabletBundle),
        )
        val bobState = bobWeb.getMultiDeviceSafetyNumberState(
            peerUid = "alice_uid",
            peerDisplayName = "Alice",
            peerBundles = listOf(alicePhoneBundle, aliceTabletBundle),
            ownBundles = listOf(bobPhoneBundle, bobWebBundle),
        )
        assertTrue(aliceState.safetyNumberFormatted.isNotBlank())
        assertEquals(aliceState.safetyNumberFormatted, bobState.safetyNumberFormatted)
        assertEquals(2, aliceState.peerDevices.size)
        assertEquals(2, aliceState.ownActiveDevices.size)

        // 4. Revoke Bob Web -> future messages omit Bob Web and Bob Web fails decryption while Bob Phone + Alice Tablet continue
        val revokedBobWebBundle = bobWebBundle.copy(revoked = true)
        alicePhone.forgetDeviceSession("bob_uid", bobWebBundle.deviceId)
        val postRevokeBundles = listOf(alicePhoneBundle, aliceTabletBundle, bobPhoneBundle, revokedBobWebBundle)

        val env3 = alicePhone.encryptMessageForDevices(
            conversationId = convId,
            messageId = "msg_3",
            senderId = "alice_uid",
            receiverId = "bob_uid",
            targetBundles = postRevokeBundles,
            payload = E2eeMessagePayload(text = "After Bob Web was revoked"),
        )
        assertFalse(env3.deviceEnvelopes.containsKey("bob_uid:${bobWebBundle.deviceId}"))
        assertTrue(env3.deviceEnvelopes.containsKey("bob_uid:${bobPhoneBundle.deviceId}"))
        assertTrue(env3.deviceEnvelopes.containsKey("alice_uid:${aliceTabletBundle.deviceId}"))

        val msg3 = toPrivateMessage("msg_3", convId, "alice_uid", "bob_uid", env3)
        assertEquals(
            "After Bob Web was revoked",
            requireDecrypted("bobPhone msg3", bobPhone.decryptMessage(msg3)).text,
        )
        assertEquals(
            "After Bob Web was revoked",
            requireDecrypted("aliceTablet msg3", aliceTablet.decryptMessage(msg3)).text,
        )
        assertTrue(bobWeb.decryptMessage(msg3) is DecryptionOutcome.Failed)
    }

    @Test
    fun addingNewPeerDeviceAfterVerification_raisesKeyChangedWarning() {
        val alice = E2eeCryptoEngine("alice_uid", InMemoryE2eePersistence())
        val bob1 = E2eeCryptoEngine("bob_uid", InMemoryE2eePersistence())
        val bob2 = E2eeCryptoEngine("bob_uid", InMemoryE2eePersistence())

        val bob1Bundle = bob1.ensureInitialized()
        val bob2Bundle = bob2.ensureInitialized()

        alice.inspectAndPinPeerDevices("bob_uid", listOf(bob1Bundle))
        alice.markPeerVerified("bob_uid", true)

        val afterNewDevice = alice.inspectAndPinPeerDevices("bob_uid", listOf(bob1Bundle, bob2Bundle))
        assertTrue(afterNewDevice?.keyChanged == true)
        assertFalse(afterNewDevice?.verified == true)
    }
}
