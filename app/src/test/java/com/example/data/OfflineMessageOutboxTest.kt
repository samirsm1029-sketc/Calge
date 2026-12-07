package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineMessageOutboxTest {

    @Test
    fun outbox_persistsAcrossInstancesMaintainsChronologicalOrderAndPreventsDuplicates() {
        val persistence = InMemoryOutboxPersistence()
        val outboxA = OfflineMessageOutbox("alice_uid", persistence)

        val first = QueuedOutgoingMessage(
            messageId = "00_8230000000020_m1",
            conversationId = "alice_uid_bob_uid",
            participants = listOf("alice_uid", "bob_uid"),
            messageType = MessageType.TEXT,
            text = "First queued offline message",
            createdAtMillis = 1000L,
            status = MessageStatus.PENDING,
            replyTo = ReplyMetadata(
                replyToMessageId = "orig_1",
                replyToSenderId = "bob_uid",
                replyToMessageType = MessageType.TEXT.wireValue,
                replyToPreview = "Previous",
            ),
        )
        val second = QueuedOutgoingMessage(
            messageId = "00_8230000000010_m2",
            conversationId = "alice_uid_bob_uid",
            participants = listOf("alice_uid", "bob_uid"),
            messageType = MessageType.IMAGE,
            text = "Photo caption",
            createdAtMillis = 2000L,
            status = MessageStatus.PENDING,
            mediaMetadata = OutboxMediaMetadata(
                localMediaPath = "/tmp/photo.jpg",
                localThumbnailPath = "/tmp/thumb.jpg",
                safeFileName = "photo.jpg",
                mimeType = "image/jpeg",
                fileSize = 20480L,
                widthPx = 800,
                heightPx = 600,
            ),
        )

        outboxA.enqueueOrUpdate(second)
        outboxA.enqueueOrUpdate(first)
        // Re-enqueue same messageId must update in-place without duplicating
        outboxA.enqueueOrUpdate(first.copy(text = "First queued offline message"))

        // Reconstruct outbox (simulating app restart)
        val outboxB = OfflineMessageOutbox("alice_uid", persistence)
        val restored = outboxB.getQueuedForConversation("alice_uid_bob_uid")
        assertEquals(2, restored.size)
        // FIFO order by createdAtMillis ascending
        assertEquals("00_8230000000020_m1", restored[0].messageId)
        assertEquals("00_8230000000010_m2", restored[1].messageId)
        assertEquals("orig_1", restored[0].replyTo?.replyToMessageId)
        assertEquals("/tmp/photo.jpg", restored[1].mediaMetadata?.localMediaPath)
    }

    @Test
    fun outbox_tracksFailureRetriesUploadedArtifactsAndServerConfirmationRemoval() {
        val persistence = InMemoryOutboxPersistence()
        val outbox = OfflineMessageOutbox("alice_uid", persistence)
        val msgId = "00_8230000000050_voice1"

        outbox.enqueueOrUpdate(
            QueuedOutgoingMessage(
                messageId = msgId,
                conversationId = "alice_uid_bob_uid",
                participants = listOf("alice_uid", "bob_uid"),
                messageType = MessageType.VOICE,
                text = "",
                createdAtMillis = 5000L,
                status = MessageStatus.PENDING,
                mediaMetadata = OutboxMediaMetadata(
                    localAudioPath = "/tmp/note.m4a",
                    safeFileName = "note.m4a",
                    mimeType = "audio/mp4",
                    fileSize = 32000L,
                    durationMs = 4200L,
                    waveformBars = listOf(0.2f, 0.7f, 0.4f),
                ),
            ),
        )

        val uploaded = MessengerRepository.UploadedEncryptedMediaArtifacts(
            mediaUrl = "https://firebasestorage.googleapis.com/v0/b/demo/o/voice_enc.bin",
            mediaKeyBase64 = "aes_key_b64",
            mediaSha256Base64 = "sha256_b64",
            encryptedMediaSizeBytes = 32064L,
        )
        outbox.updateUploadedArtifacts(msgId, uploaded)
        outbox.markFailed(msgId, "Network unavailable")

        val failedEntry = outbox.getQueuedForConversation("alice_uid_bob_uid").single()
        assertEquals(MessageStatus.FAILED, failedEntry.status)
        assertEquals(1, failedEntry.retryCount)
        assertEquals("aes_key_b64", failedEntry.uploadedArtifacts?.mediaKeyBase64)

        outbox.markPendingForRetry(msgId)
        val retrying = outbox.getQueuedForConversation("alice_uid_bob_uid").single()
        assertEquals(MessageStatus.PENDING, retrying.status)
        assertEquals(null, retrying.errorMessage)

        outbox.removeConfirmed(msgId)
        assertTrue(outbox.getQueuedForConversation("alice_uid_bob_uid").isEmpty())
    }
}
