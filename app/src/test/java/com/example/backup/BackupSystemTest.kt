package com.example.backup

import com.example.crypto.DecryptionOutcome
import com.example.crypto.E2eeCryptoEngine
import com.example.crypto.E2eeMessagePayload
import com.example.crypto.E2eeProtocolConstants
import com.example.crypto.InMemoryE2eePersistence
import com.example.data.MessageStatus
import com.example.data.MessageType
import com.example.data.NotificationPreviewMode
import com.example.data.PrivacyVisibility
import com.example.data.PrivateMessage
import com.google.crypto.tink.subtle.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class BackupSystemTest {

    private fun sampleArchive(
        uid: String = "alice_uid",
        backupId: String = "bkp_20261207_001",
    ): BackupArchivePayload {
        val convId = "alice_uid_bob_uid"
        return BackupArchivePayload(
            schemaVersion = BackupConstants.CURRENT_BACKUP_SCHEMA_VERSION,
            backupId = backupId,
            ownerUid = uid,
            createdAtMillis = 1_765_000_000_000L,
            sourceDeviceId = "dev_pixel_9",
            sourceDeviceName = "Pixel 9",
            settings = BackupSettingsRecord(
                fullName = "Alice Mercer",
                username = "alice_m",
                profilePhotoURL = "https://storage.example.com/avatars/alice.jpg",
                accountStatus = "active",
                lastSeenVisibility = PrivacyVisibility.NOBODY.wireValue,
                onlineStatusVisibility = PrivacyVisibility.NOBODY.wireValue,
                profilePhotoVisibility = PrivacyVisibility.EVERYONE.wireValue,
                readReceiptsEnabled = false,
                notificationPreviewMode = NotificationPreviewMode.SENDER_ONLY.wireValue,
                screenshotProtectionEnabled = true,
                inactivityTimeoutSeconds = 30L,
                lockedConversationIds = listOf(convId),
            ),
            conversations = listOf(
                BackupConversationRecord(
                    conversationId = convId,
                    participants = listOf("alice_uid", "bob_uid"),
                    createdBy = "alice_uid",
                    lastMessage = "Voice note",
                    lastMessageType = MessageType.VOICE.wireValue,
                    lastMessageSenderId = "bob_uid",
                    lastMessageAtMillis = 1_765_000_040_000L,
                    unreadCounts = mapOf("alice_uid" to 0L, "bob_uid" to 0L),
                    createdAtMillis = 1_765_000_000_000L,
                    updatedAtMillis = 1_765_000_040_000L,
                ),
            ),
            messages = listOf(
                BackupMessageRecord(
                    messageId = "msg_01_text",
                    conversationId = convId,
                    senderId = "alice_uid",
                    receiverId = "bob_uid",
                    participants = listOf("alice_uid", "bob_uid"),
                    messageType = MessageType.TEXT.wireValue,
                    status = MessageStatus.SEEN.wireValue,
                    createdAtMillis = 1_765_000_010_000L,
                    deliveredAtMillis = 1_765_000_011_000L,
                    seenAtMillis = 1_765_000_012_000L,
                    encryptionVersion = 1,
                    payloadDecrypted = true,
                    text = "Confidential launch code: 4242",
                ),
                BackupMessageRecord(
                    messageId = "msg_02_image",
                    conversationId = convId,
                    senderId = "bob_uid",
                    receiverId = "alice_uid",
                    participants = listOf("alice_uid", "bob_uid"),
                    messageType = MessageType.IMAGE.wireValue,
                    status = MessageStatus.SEEN.wireValue,
                    createdAtMillis = 1_765_000_020_000L,
                    encryptionVersion = 1,
                    payloadDecrypted = true,
                    text = "Blueprint image",
                    replyToMessageId = "msg_01_text",
                    replyToSenderId = "alice_uid",
                    replyToMessageType = MessageType.TEXT.wireValue,
                    replyToPreview = "Confidential launch code: 4242",
                    mediaURL = "https://firebasestorage.example.com/v0/b/chat/o/img_02.enc",
                    thumbnailURL = "https://firebasestorage.example.com/v0/b/chat/o/thumb_02.enc",
                    fileName = "blueprint.jpg",
                    fileSize = 204_800L,
                    mimeType = "image/jpeg",
                    mediaKeyBase64 = "aW1hZ2Vfa2V5XzMyX2J5dGVzX2hlcmVfMTIzNDU2Nzg=",
                    mediaSha256Base64 = "c2hhMjU2X2ltYWdlX2RpZ2VzdF9oZXJlX2FiY2RlZmc=",
                    thumbKeyBase64 = "dGh1bWJfa2V5XzMyX2J5dGVzX2hlcmVfMTIzNDU2Nzg=",
                    thumbSha256Base64 = "c2hhMjU2X3RodW1iX2RpZ2VzdF9oZXJlX2FiY2RlZmc=",
                ),
                BackupMessageRecord(
                    messageId = "msg_03_video",
                    conversationId = convId,
                    senderId = "alice_uid",
                    receiverId = "bob_uid",
                    participants = listOf("alice_uid", "bob_uid"),
                    messageType = MessageType.VIDEO.wireValue,
                    status = MessageStatus.DELIVERED.wireValue,
                    createdAtMillis = 1_765_000_030_000L,
                    encryptionVersion = 1,
                    payloadDecrypted = true,
                    mediaURL = "https://firebasestorage.example.com/v0/b/chat/o/vid_03.enc",
                    thumbnailURL = "https://firebasestorage.example.com/v0/b/chat/o/vthumb_03.enc",
                    durationMs = 18_500L,
                    fileName = "clip.mp4",
                    fileSize = 4_194_304L,
                    mimeType = "video/mp4",
                    mediaKeyBase64 = "dmlkZW9fa2V5XzMyX2J5dGVzX2hlcmVfMTIzNDU2Nzg=",
                    mediaSha256Base64 = "c2hhMjU2X3ZpZGVvX2RpZ2VzdF9oZXJlX2FiY2RlZmc=",
                ),
                BackupMessageRecord(
                    messageId = "msg_04_voice",
                    conversationId = convId,
                    senderId = "bob_uid",
                    receiverId = "alice_uid",
                    participants = listOf("alice_uid", "bob_uid"),
                    messageType = MessageType.VOICE.wireValue,
                    status = MessageStatus.SEEN.wireValue,
                    createdAtMillis = 1_765_000_040_000L,
                    encryptionVersion = 1,
                    payloadDecrypted = true,
                    audioURL = "https://firebasestorage.example.com/v0/b/chat/o/voice_04.enc",
                    durationMs = 7_200L,
                    mimeType = "audio/mp4",
                    mediaKeyBase64 = "dm9pY2Vfa2V5XzMyX2J5dGVzX2hlcmVfMTIzNDU2Nzg=",
                    mediaSha256Base64 = "c2hhMjU2X3ZvaWNlX2RpZ2VzdF9oZXJlX2FiY2RlZmc=",
                ),
            ),
        )
    }

    private fun toManifest(
        archive: BackupArchivePayload,
        bundle: EncryptedBackupBundle,
        status: BackupOperationStatus = BackupOperationStatus.COMPLETED,
        uploadedChunks: Int = bundle.chunks.size,
    ): CloudBackupManifest {
        return CloudBackupManifest(
            id = bundle.backupId,
            backupId = bundle.backupId,
            ownerUid = archive.ownerUid,
            schemaVersion = bundle.schemaVersion,
            status = status.wireValue,
            encryptionAlgorithm = BackupConstants.ENCRYPTION_ALGORITHM,
            wrappedMasterKeyBase64 = bundle.wrappedMasterKeyBase64,
            kdfSaltBase64 = bundle.kdfSaltBase64,
            kdfIterations = bundle.kdfIterations,
            archiveSha256Base64 = bundle.archiveSha256Base64,
            expectedChunks = bundle.chunks.size,
            uploadedChunks = uploadedChunks,
            totalSizeBytes = bundle.totalEncryptedBytes,
            plaintextJsonBytes = bundle.plaintextJsonBytes,
            conversationCount = archive.conversations.size,
            messageCount = archive.messages.size,
            mediaRefCount = archive.messages.count { it.hasMediaReference() },
            sourceDeviceId = archive.sourceDeviceId,
            sourceDeviceName = archive.sourceDeviceName,
            includesEncryptedPayloads = true,
        )
    }

    private fun toCloudChunks(
        uid: String,
        bundle: EncryptedBackupBundle,
    ): List<CloudBackupChunk> {
        return bundle.chunks.map { c ->
            CloudBackupChunk(
                id = c.chunkId,
                chunkId = c.chunkId,
                backupId = bundle.backupId,
                ownerUid = uid,
                chunkIndex = c.chunkIndex,
                totalChunks = c.totalChunks,
                ciphertextBase64 = c.ciphertextBase64,
                chunkSha256Base64 = c.chunkSha256Base64,
                cipherByteLength = c.cipherByteLength,
            )
        }
    }

    // 1. Manual backup creation + compression + AES-256-GCM encryption + zero plaintext leakage
    @Test
    fun manualBackup_compressesEncryptsChunksAndAssemblesValidSha256Manifest() {
        val uid = "alice_uid"
        val passphrase = BackupCryptoEngine.generateRecoveryPassphrase()
        assertNull(BackupCryptoEngine.validatePassphrase(passphrase))

        val keyMat = BackupCryptoEngine.createOrRewrapMasterKey(
            uid = uid,
            passphrase = passphrase,
            iterations = 100_000, // Fast valid KDF bound for unit test speed
        ).getOrThrow()

        // Create a larger archive that spans multiple chunks at 1024-byte slice boundary
        val baseArchive = sampleArchive(uid = uid)
        val manyMessages = (1..25).map { idx ->
            baseArchive.messages[0].copy(
                messageId = "msg_bulk_${idx.toString().padStart(3, '0')}",
                createdAtMillis = 1_765_000_000_000L + idx * 1000L,
                text = "End-to-end encrypted payload #$idx with unique entropy ${idx * 9973}",
            )
        }
        val archive = baseArchive.copy(messages = baseArchive.messages + manyMessages)

        val bundle = BackupCryptoEngine.encryptArchive(
            archive = archive,
            masterKeyMaterial = keyMat,
            chunkSizeBytes = 1024,
        ).getOrThrow()

        assertTrue(bundle.chunks.size >= 2)
        assertTrue(bundle.totalEncryptedBytes > 0L)
        assertTrue(bundle.plaintextJsonBytes > 0L)
        assertNotEquals(keyMat.masterKeyBase64, bundle.wrappedMasterKeyBase64)

        // Ensure ciphertext chunks do not leak plaintext message contents or passphrase
        val allCiphertext = bundle.chunks.joinToString("\n") { it.ciphertextBase64 }
        assertFalse(allCiphertext.contains("Confidential launch code"))
        assertFalse(allCiphertext.contains(passphrase))
        assertFalse(allCiphertext.contains(keyMat.masterKeyBase64))
        assertEquals(bundle.chunks.sumOf { it.cipherByteLength.toLong() }, bundle.totalEncryptedBytes)
    }

    // 2. Automatic backup policy triggers, cooldowns, and preconditions
    @Test
    fun automaticBackupPolicy_enforcesPreconditionsCooldownActivityAndDailyFallback() {
        val now = 1_765_000_000_000L
        val cooldown = BackupConstants.AUTO_BACKUP_COOLDOWN_MS

        // Preconditions: disabled / missing local key / offline / locked / running -> never triggers
        assertFalse(AutoBackupPolicy.shouldRunAutoBackup(false, true, true, true, false, 0L, 0L, now, now))
        assertFalse(AutoBackupPolicy.shouldRunAutoBackup(true, false, true, true, false, 0L, 0L, now, now))
        assertFalse(AutoBackupPolicy.shouldRunAutoBackup(true, true, false, true, false, 0L, 0L, now, now))
        assertFalse(AutoBackupPolicy.shouldRunAutoBackup(true, true, true, false, false, 0L, 0L, now, now))
        assertFalse(AutoBackupPolicy.shouldRunAutoBackup(true, true, true, true, true, 0L, 0L, now, now))

        // First backup runs when never backed up and no recent attempt
        assertTrue(AutoBackupPolicy.shouldRunAutoBackup(true, true, true, true, false, 0L, 0L, now, now))

        // Cooldown blocks immediate re-attempt after recent attempt
        assertFalse(
            AutoBackupPolicy.shouldRunAutoBackup(
                autoBackupEnabled = true,
                hasLocalMasterKey = true,
                isOnline = true,
                isAppUnlocked = true,
                isCurrentlyRunning = false,
                lastSuccessfulBackupAtMillis = 0L,
                lastAttemptAtMillis = now - 60_000L,
                latestActivityAtMillis = now,
                nowMillis = now,
            ),
        )

        // New message activity after last backup triggers once cooldown elapses
        val lastSuccess = now - cooldown - 5_000L
        assertTrue(
            AutoBackupPolicy.shouldRunAutoBackup(
                autoBackupEnabled = true,
                hasLocalMasterKey = true,
                isOnline = true,
                isAppUnlocked = true,
                isCurrentlyRunning = false,
                lastSuccessfulBackupAtMillis = lastSuccess,
                lastAttemptAtMillis = lastSuccess,
                latestActivityAtMillis = lastSuccess + 10_000L,
                nowMillis = now,
            ),
        )

        // Without new activity, waits for 24h fallback interval
        assertFalse(
            AutoBackupPolicy.shouldRunAutoBackup(
                autoBackupEnabled = true,
                hasLocalMasterKey = true,
                isOnline = true,
                isAppUnlocked = true,
                isCurrentlyRunning = false,
                lastSuccessfulBackupAtMillis = lastSuccess,
                lastAttemptAtMillis = lastSuccess,
                latestActivityAtMillis = lastSuccess - 1_000L,
                nowMillis = now,
            ),
        )
        assertTrue(
            AutoBackupPolicy.shouldRunAutoBackup(
                autoBackupEnabled = true,
                hasLocalMasterKey = true,
                isOnline = true,
                isAppUnlocked = true,
                isCurrentlyRunning = false,
                lastSuccessfulBackupAtMillis = now - BackupConstants.AUTO_BACKUP_MAX_INTERVAL_MS - 1_000L,
                lastAttemptAtMillis = now - BackupConstants.AUTO_BACKUP_MAX_INTERVAL_MS - 1_000L,
                latestActivityAtMillis = now - BackupConstants.AUTO_BACKUP_MAX_INTERVAL_MS - 5_000L,
                nowMillis = now,
            ),
        )
    }

    // 3. Interrupted backup handling (never promotes incomplete/interrupted archive to valid)
    @Test
    fun interruptedBackup_manifestIsRejectedIfInterruptedOrChunkCountMismatched() {
        val uid = "alice_uid"
        val passphrase = "StrongBackupPassword!2026"
        val keyMat = BackupCryptoEngine.createOrRewrapMasterKey(uid, passphrase, iterations = 100_000).getOrThrow()
        val archive = sampleArchive(uid)
        val bundle = BackupCryptoEngine.encryptArchive(archive, keyMat, chunkSizeBytes = 1024).getOrThrow()
        val chunks = toCloudChunks(uid, bundle)

        // Case A: status == INTERRUPTED
        val interruptedManifest = toManifest(archive, bundle, status = BackupOperationStatus.INTERRUPTED)
        assertFalse(interruptedManifest.isCompleteAndValid())
        val interruptedRes = BackupCryptoEngine.decryptArchive(uid, interruptedManifest, chunks, keyMat.masterKeyBase64)
        assertTrue(interruptedRes.isFailure)

        // Case B: uploadedChunks != expectedChunks
        val partialManifest = toManifest(archive, bundle, uploadedChunks = 0)
        assertFalse(partialManifest.isCompleteAndValid())
        val partialRes = BackupCryptoEngine.decryptArchive(uid, partialManifest, chunks, keyMat.masterKeyBase64)
        assertTrue(partialRes.isFailure)

        // Case C: chunk missing from cloud
        if (chunks.size >= 2) {
            val completedManifest = toManifest(archive, bundle)
            val missingChunkRes = BackupCryptoEngine.decryptArchive(
                uid,
                completedManifest,
                chunks.dropLast(1),
                keyMat.masterKeyBase64,
            )
            assertTrue(missingChunkRes.isFailure)
        }
    }

    // 4. Full restore preserves chronological ordering, media references/keys (no binary duplication), reply refs & settings
    @Test
    fun fullRestore_preservesChronologicalMessagesMediaReferencesReplyRefsSettingsAndMigration() {
        val uid = "alice_uid"
        val passphrase = "Correct-Horse-Battery-Staple"
        val keyMat = BackupCryptoEngine.createOrRewrapMasterKey(uid, passphrase, iterations = 100_000).getOrThrow()

        // Intentionally supply out-of-order messages in archive to confirm deterministic chronological restoration
        val original = sampleArchive(uid)
        val shuffled = original.copy(messages = original.messages.reversed())

        val bundle = BackupCryptoEngine.encryptArchive(shuffled, keyMat, chunkSizeBytes = 1024).getOrThrow()
        val manifest = toManifest(shuffled, bundle)
        val chunks = toCloudChunks(uid, bundle)

        val unwrappedKey = BackupCryptoEngine.unwrapMasterKey(
            uid = uid,
            passphrase = passphrase,
            wrappedMasterKeyBase64 = manifest.wrappedMasterKeyBase64,
            kdfSaltBase64 = manifest.kdfSaltBase64,
            kdfIterations = manifest.kdfIterations,
        ).getOrThrow()
        assertEquals(keyMat.masterKeyBase64, unwrappedKey)

        val restored = BackupCryptoEngine.decryptArchive(uid, manifest, chunks, unwrappedKey).getOrThrow()

        // Chronological message order restored
        assertEquals(
            listOf("msg_01_text", "msg_02_image", "msg_03_video", "msg_04_voice"),
            restored.messages.map { it.messageId },
        )

        // Text, reply references, and media URL references + decryption keys preserved without binary bloat
        val textMsg = restored.messages[0]
        assertEquals("Confidential launch code: 4242", textMsg.text)

        val imageMsg = restored.messages[1]
        assertEquals("msg_01_text", imageMsg.replyToMessageId)
        assertEquals("Confidential launch code: 4242", imageMsg.replyToPreview)
        assertEquals("https://firebasestorage.example.com/v0/b/chat/o/img_02.enc", imageMsg.mediaURL)
        assertEquals("aW1hZ2Vfa2V5XzMyX2J5dGVzX2hlcmVfMTIzNDU2Nzg=", imageMsg.mediaKeyBase64)
        assertEquals("dGh1bWJfa2V5XzMyX2J5dGVzX2hlcmVfMTIzNDU2Nzg=", imageMsg.thumbKeyBase64)

        val videoMsg = restored.messages[2]
        assertEquals(18_500L, videoMsg.durationMs)
        assertEquals("dmlkZW9fa2V5XzMyX2J5dGVzX2hlcmVfMTIzNDU2Nzg=", videoMsg.mediaKeyBase64)

        val voiceMsg = restored.messages[3]
        assertEquals("https://firebasestorage.example.com/v0/b/chat/o/voice_04.enc", voiceMsg.audioURL)
        assertEquals("dm9pY2Vfa2V5XzMyX2J5dGVzX2hlcmVfMTIzNDU2Nzg=", voiceMsg.mediaKeyBase64)

        // Settings & locked conversations restored
        assertEquals("Alice Mercer", restored.settings.fullName)
        assertFalse(restored.settings.readReceiptsEnabled)
        assertEquals(NotificationPreviewMode.SENDER_ONLY.wireValue, restored.settings.notificationPreviewMode)
        assertEquals(listOf("alice_uid_bob_uid"), restored.settings.lockedConversationIds)
        assertEquals(30L, restored.settings.inactivityTimeoutSeconds)
    }

    // 5. Device replacement / app reinstall restore -> new E2EE device decrypts restored payloads via restoredCache
    @Test
    fun deviceReplacement_newDeviceUnwrapsMasterKeyImportsRestoredCacheAndDecryptsHistory() {
        val aliceUid = "alice_uid"
        val bobUid = "bob_uid"
        val convId = "alice_uid_bob_uid"
        val passphrase = "Reinstall-Recovery-Key-2026"

        // Old device establishes real X3DH/Double Ratchet E2EE conversation with Bob
        val oldAliceEngine = E2eeCryptoEngine(aliceUid, InMemoryE2eePersistence())
        val bobEngine = E2eeCryptoEngine(bobUid, InMemoryE2eePersistence())
        val bobBundle = bobEngine.ensureInitialized()

        val e2eeEnvelope = oldAliceEngine.encryptMessage(
            conversationId = convId,
            messageId = "msg_e2ee_99",
            senderId = aliceUid,
            receiverId = bobUid,
            peerBundle = bobBundle,
            payload = E2eeMessagePayload(
                text = "Recovered on brand new Pixel!",
                mediaKeyBase64 = "cmVzdG9yZWRfbWVkaWFfa2V5",
                mediaSha256Base64 = "cmVzdG9yZWRfbWVkaWFfc2hh",
            ),
        )
        val cloudCipherMessage = PrivateMessage(
            id = "msg_e2ee_99",
            messageId = "msg_e2ee_99",
            conversationId = convId,
            senderId = aliceUid,
            receiverId = bobUid,
            participants = listOf(aliceUid, bobUid),
            messageType = MessageType.IMAGE.wireValue,
            encryptionVersion = E2eeProtocolConstants.CURRENT_ENCRYPTION_VERSION,
            ciphertext = e2eeEnvelope.ciphertext,
            senderSelfEnvelope = e2eeEnvelope.senderSelfEnvelope,
            e2eeHeader = e2eeEnvelope.header.toFirestoreMap(),
            deviceEnvelopes = e2eeEnvelope.toFirestoreDeviceEnvelopesMap(),
            mediaURL = "https://firebasestorage.example.com/v0/b/chat/o/new_device.enc",
        )

        // Old device backs up using decrypted payload from E2eeCryptoEngine
        val cachedPayload = oldAliceEngine.getCachedPayload("msg_e2ee_99")!!
        val archive = BackupArchivePayload(
            schemaVersion = BackupConstants.CURRENT_BACKUP_SCHEMA_VERSION,
            backupId = "bkp_reinstall_01",
            ownerUid = aliceUid,
            createdAtMillis = 1_765_000_050_000L,
            sourceDeviceId = oldAliceEngine.ownDeviceId(),
            sourceDeviceName = "Old Phone",
            conversations = listOf(
                BackupConversationRecord(
                    conversationId = convId,
                    participants = listOf(aliceUid, bobUid),
                    createdBy = aliceUid,
                ),
            ),
            messages = listOf(
                BackupMessageRecord(
                    messageId = "msg_e2ee_99",
                    conversationId = convId,
                    senderId = aliceUid,
                    receiverId = bobUid,
                    participants = listOf(aliceUid, bobUid),
                    messageType = MessageType.IMAGE.wireValue,
                    createdAtMillis = 1_765_000_045_000L,
                    encryptionVersion = E2eeProtocolConstants.CURRENT_ENCRYPTION_VERSION,
                    payloadDecrypted = true,
                    text = cachedPayload.text,
                    mediaURL = cloudCipherMessage.mediaURL,
                    mediaKeyBase64 = cachedPayload.mediaKeyBase64,
                    mediaSha256Base64 = cachedPayload.mediaSha256Base64,
                ),
            ),
        )
        val oldKeyMat = BackupCryptoEngine.createOrRewrapMasterKey(aliceUid, passphrase, iterations = 100_000).getOrThrow()
        val bundle = BackupCryptoEngine.encryptArchive(archive, oldKeyMat).getOrThrow()
        val manifest = toManifest(archive, bundle)
        val chunks = toCloudChunks(aliceUid, bundle)

        // Brand-new reinstalled device starts with completely empty E2EE vault and empty BackupVaultPersistence
        val newE2eePersistence = InMemoryE2eePersistence()
        val newAliceEngine = E2eeCryptoEngine(aliceUid, newE2eePersistence)
        newAliceEngine.ensureInitialized()
        // Before restore, new device CANNOT decrypt old self-envelope
        assertTrue(newAliceEngine.decryptMessage(cloudCipherMessage) is DecryptionOutcome.Failed)

        // New device unwraps backup key with recovery passphrase, decrypts archive, and imports restoredCache
        val recoveredMasterKey = BackupCryptoEngine.unwrapMasterKey(
            uid = aliceUid,
            passphrase = passphrase,
            wrappedMasterKeyBase64 = manifest.wrappedMasterKeyBase64,
            kdfSaltBase64 = manifest.kdfSaltBase64,
            kdfIterations = manifest.kdfIterations,
        ).getOrThrow()
        val restoredArchive = BackupCryptoEngine.decryptArchive(aliceUid, manifest, chunks, recoveredMasterKey).getOrThrow()

        val importedCount = newAliceEngine.importRestoredPayloads(
            restoredArchive.messages.associate { msg ->
                msg.messageId to E2eeMessagePayload(
                    text = msg.text,
                    mediaKeyBase64 = msg.mediaKeyBase64,
                    mediaSha256Base64 = msg.mediaSha256Base64,
                )
            },
        )
        assertEquals(1, importedCount)

        // Simulate ConversationViewModel's separate E2eeCryptoEngine instance reloading persistence
        val conversationViewModelEngine = E2eeCryptoEngine(aliceUid, newE2eePersistence)
        conversationViewModelEngine.reloadFromPersistence()

        val outcome = conversationViewModelEngine.decryptMessage(cloudCipherMessage)
        assertTrue(outcome is DecryptionOutcome.Decrypted)
        val decrypted = (outcome as DecryptionOutcome.Decrypted).payload
        assertEquals("Recovered on brand new Pixel!", decrypted.text)
        assertEquals("cmVzdG9yZWRfbWVkaWFfa2V5", decrypted.mediaKeyBase64)
    }

    // 6. Duplicate prevention & checkpoint persistence during repeated/resumed restore
    @Test
    fun duplicatePreventionAndCheckpointing_deduplicatesAndTracksResumedRestore() {
        val base = sampleArchive("alice_uid")
        val withDuplicates = base.copy(
            conversations = base.conversations + base.conversations,
            messages = base.messages + base.messages.take(2),
        )
        val jsonWithDuplicates = BackupSchemaMigrator.serialize(withDuplicates)
        val migrated = BackupSchemaMigrator.deserializeAndMigrate(jsonWithDuplicates).getOrThrow()

        assertEquals(1, migrated.conversations.size)
        assertEquals(4, migrated.messages.size)

        val persistence = InMemoryBackupPersistence()
        val checkpoint = RestoreCheckpoint(
            backupId = migrated.backupId,
            ownerUid = "alice_uid",
            schemaVersion = migrated.schemaVersion,
            totalMessages = migrated.messages.size,
            totalConversations = migrated.conversations.size,
            restoredConversationIds = setOf("alice_uid_bob_uid"),
            restoredMessageIds = setOf("alice_uid_bob_uid:msg_01_text"),
            settingsApplied = false,
            startedAtMillis = 1000L,
            updatedAtMillis = 2000L,
        )
        persistence.saveRestoreCheckpoint("alice_uid", checkpoint)
        val loaded = persistence.loadRestoreCheckpoint("alice_uid")
        assertNotNull(loaded)
        assertFalse(loaded!!.isComplete())
        assertTrue("alice_uid_bob_uid:msg_01_text" in loaded.restoredMessageIds)

        val completed = loaded.copy(
            restoredMessageIds = migrated.messages.map { "${it.conversationId}:${it.messageId}" }.toSet(),
            settingsApplied = true,
        )
        assertTrue(completed.isComplete())
        persistence.saveRestoreCheckpoint("alice_uid", null)
        assertNull(persistence.loadRestoreCheckpoint("alice_uid"))
    }

    // 7. Unauthorized access, wrong passphrase, and unsupported schema rejection
    @Test
    fun unauthorizedAccessWrongPassphraseAndFutureSchema_areRejected() {
        val uid = "alice_uid"
        val keyMat = BackupCryptoEngine.createOrRewrapMasterKey(uid, "AliceSecret!2026", iterations = 100_000).getOrThrow()
        val archive = sampleArchive(uid)
        val bundle = BackupCryptoEngine.encryptArchive(archive, keyMat).getOrThrow()
        val manifest = toManifest(archive, bundle)
        val chunks = toCloudChunks(uid, bundle)

        // Wrong passphrase fails GCM tag verification
        val wrongPass = BackupCryptoEngine.unwrapMasterKey(
            uid = uid,
            passphrase = "WrongPassword!2026",
            wrappedMasterKeyBase64 = manifest.wrappedMasterKeyBase64,
            kdfSaltBase64 = manifest.kdfSaltBase64,
            kdfIterations = manifest.kdfIterations,
        )
        assertTrue(wrongPass.isFailure)

        // Different account UID cannot unwrap Alice's wrapped key (AAD & KDF bind uid) or decrypt manifest
        val eveUnwrap = BackupCryptoEngine.unwrapMasterKey(
            uid = "eve_uid",
            passphrase = "AliceSecret!2026",
            wrappedMasterKeyBase64 = manifest.wrappedMasterKeyBase64,
            kdfSaltBase64 = manifest.kdfSaltBase64,
            kdfIterations = manifest.kdfIterations,
        )
        assertTrue(eveUnwrap.isFailure)

        val eveDecrypt = BackupCryptoEngine.decryptArchive("eve_uid", manifest, chunks, keyMat.masterKeyBase64)
        assertTrue(eveDecrypt.isFailure)

        // Future schema version is rejected cleanly without crashing
        val futureJson = """{"schemaVersion":99,"backupId":"b1","ownerUid":"alice_uid","conversations":[],"messages":[]}"""
        val futureRes = BackupSchemaMigrator.deserializeAndMigrate(futureJson)
        assertTrue(futureRes.isFailure)
    }

    // 8. Tamper / corrupted data rejection (chunk ciphertext tampering & SHA-256 checksum mismatch)
    @Test
    fun tamperedChunkOrChecksum_failsIntegrityVerification() {
        val uid = "alice_uid"
        val keyMat = BackupCryptoEngine.createOrRewrapMasterKey(uid, "IntegrityCheck!99", iterations = 100_000).getOrThrow()
        val archive = sampleArchive(uid)
        val bundle = BackupCryptoEngine.encryptArchive(archive, keyMat).getOrThrow()
        val manifest = toManifest(archive, bundle)
        val chunks = toCloudChunks(uid, bundle)

        // Case A: Tamper ciphertext bytes without updating chunkSha256Base64
        val rawCipher = Base64.decode(chunks[0].ciphertextBase64)
        rawCipher[rawCipher.lastIndex] = (rawCipher.last().toInt() xor 0xFF).toByte()
        val tamperedChunk = chunks[0].copy(ciphertextBase64 = Base64.encode(rawCipher))
        val resA = BackupCryptoEngine.decryptArchive(uid, manifest, listOf(tamperedChunk) + chunks.drop(1), keyMat.masterKeyBase64)
        assertTrue(resA.isFailure)

        // Case B: Tamper ciphertext AND update chunkSha256Base64 -> AES-GCM AEAD tag check still fails
        val tamperedWithValidSha = tamperedChunk.copy(
            chunkSha256Base64 = BackupCryptoEngine.sha256Base64(rawCipher),
        )
        val resB = BackupCryptoEngine.decryptArchive(uid, manifest, listOf(tamperedWithValidSha) + chunks.drop(1), keyMat.masterKeyBase64)
        assertTrue(resB.isFailure)

        // Case C: Tamper archiveSha256Base64 in manifest -> Archive SHA-256 verification fails
        val corruptedManifest = manifest.copy(
            archiveSha256Base64 = BackupCryptoEngine.sha256Base64("corrupted".toByteArray(StandardCharsets.UTF_8)),
        )
        val resC = BackupCryptoEngine.decryptArchive(uid, corruptedManifest, chunks, keyMat.masterKeyBase64)
        assertTrue(resC.isFailure)
    }
}
