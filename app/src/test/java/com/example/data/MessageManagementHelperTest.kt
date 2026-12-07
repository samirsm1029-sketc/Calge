package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageManagementHelperTest {

    private val alice = "alice_uid_101"
    private val bob = "bob_uid_202"
    private val baseTime = 1_700_000_000_000L

    @Test
    fun buildSafeReplyPreview_handlesAllMessageTypesAndRedactsPrivateUrls() {
        assertEquals(
            "Hello there!",
            MessageManagementHelper.buildSafeReplyPreview(MessageType.TEXT, "  Hello   there! "),
        )
        assertEquals(
            "Photo",
            MessageManagementHelper.buildSafeReplyPreview(MessageType.IMAGE, null),
        )
        assertEquals(
            "Sunset caption",
            MessageManagementHelper.buildSafeReplyPreview(MessageType.IMAGE, "Sunset caption"),
        )
        assertEquals(
            "Video",
            MessageManagementHelper.buildSafeReplyPreview(MessageType.VIDEO, ""),
        )
        assertEquals(
            "Voice message",
            MessageManagementHelper.buildSafeReplyPreview(MessageType.VOICE, "ignored"),
        )
        assertEquals(
            "This message was deleted",
            MessageManagementHelper.buildSafeReplyPreview(
                messageType = MessageType.TEXT,
                text = "Secret",
                deletedForEveryone = true,
            ),
        )
        assertEquals(
            "Photo",
            MessageManagementHelper.sanitizeReplyPreview(
                messageType = MessageType.IMAGE,
                rawPreview = "https://firebasestorage.googleapis.com/v0/b/app/o/secret.jpg?token=123",
                deletedForEveryone = false,
            ),
        )
        val overLong = "a".repeat(250)
        assertEquals(200, MessageManagementHelper.buildSafeReplyPreview(MessageType.TEXT, overLong).length)
    }

    @Test
    fun canDeleteForEveryone_enforcesSenderIdentityAnd15MinuteWindow() {
        val sentByAliceAt14m59s = MessageManagementHelper.canDeleteForEveryone(
            senderId = alice,
            currentUserId = alice,
            status = MessageStatus.SENT,
            deletedForEveryone = false,
            createdAtMillis = baseTime,
            nowMillis = baseTime + (14 * 60 + 59) * 1000L,
        )
        assertTrue(sentByAliceAt14m59s)

        val expiredAt15m01s = MessageManagementHelper.canDeleteForEveryone(
            senderId = alice,
            currentUserId = alice,
            status = MessageStatus.SEEN,
            deletedForEveryone = false,
            createdAtMillis = baseTime,
            nowMillis = baseTime + (15 * 60 + 1) * 1000L,
        )
        assertFalse(expiredAt15m01s)

        val bobTryingOnAliceMsg = MessageManagementHelper.canDeleteForEveryone(
            senderId = alice,
            currentUserId = bob,
            status = MessageStatus.DELIVERED,
            deletedForEveryone = false,
            createdAtMillis = baseTime,
            nowMillis = baseTime + 5_000L,
        )
        assertFalse(bobTryingOnAliceMsg)

        val alreadyDeletedTombstone = MessageManagementHelper.canDeleteForEveryone(
            senderId = alice,
            currentUserId = alice,
            status = MessageStatus.SENT,
            deletedForEveryone = true,
            createdAtMillis = baseTime,
            nowMillis = baseTime + 5_000L,
        )
        assertFalse(alreadyDeletedTombstone)
    }

    @Test
    fun computeActionEligibility_respectsValidActionsPerMessageAndMultiSelect() {
        val now = baseTime + 60_000L

        val recentText = MessageActionSummary(
            messageId = "m1",
            senderId = alice,
            messageType = MessageType.TEXT,
            text = "Hello Alice",
            status = MessageStatus.SENT,
            createdAtMillis = baseTime,
            deletedForEveryone = false,
        )
        val singleTextElig = MessageManagementHelper.computeActionEligibility(listOf(recentText), alice, now)
        assertTrue(singleTextElig.canReply)
        assertTrue(singleTextElig.canCopy)
        assertTrue(singleTextElig.canDeleteForMe)
        assertTrue(singleTextElig.canDeleteForEveryone)
        assertTrue(singleTextElig.canViewDetails)

        val incomingImage = MessageActionSummary(
            messageId = "m2",
            senderId = bob,
            messageType = MessageType.IMAGE,
            text = "",
            status = MessageStatus.DELIVERED,
            createdAtMillis = baseTime,
            deletedForEveryone = false,
        )
        val imageElig = MessageManagementHelper.computeActionEligibility(listOf(incomingImage), alice, now)
        assertTrue(imageElig.canReply)
        assertFalse(imageElig.canCopy)
        assertTrue(imageElig.canDeleteForMe)
        assertFalse(imageElig.canDeleteForEveryone)
        assertTrue(imageElig.canViewDetails)

        val tombstone = MessageActionSummary(
            messageId = "m3",
            senderId = alice,
            messageType = MessageType.TEXT,
            text = "",
            status = MessageStatus.SENT,
            createdAtMillis = baseTime,
            deletedForEveryone = true,
        )
        val tombstoneElig = MessageManagementHelper.computeActionEligibility(listOf(tombstone), alice, now)
        assertFalse(tombstoneElig.canReply)
        assertFalse(tombstoneElig.canCopy)
        assertTrue(tombstoneElig.canDeleteForMe)
        assertFalse(tombstoneElig.canDeleteForEveryone)
        assertFalse(tombstoneElig.canViewDetails)

        val multiMixed = MessageManagementHelper.computeActionEligibility(listOf(recentText, incomingImage), alice, now)
        assertFalse(multiMixed.canReply)
        assertFalse(multiMixed.canCopy)
        assertTrue(multiMixed.canDeleteForMe)
        assertFalse(multiMixed.canDeleteForEveryone)
        assertFalse(multiMixed.canViewDetails)
        assertNull(MessageManagementHelper.copyablePlainText(listOf(recentText, incomingImage)))

        val secondText = recentText.copy(messageId = "m4", text = "Second line")
        val multiTexts = MessageManagementHelper.computeActionEligibility(listOf(recentText, secondText), alice, now)
        assertFalse(multiTexts.canReply)
        assertTrue(multiTexts.canCopy)
        assertTrue(multiTexts.canDeleteForMe)
        assertFalse(multiTexts.canDeleteForEveryone)
        assertFalse(multiTexts.canViewDetails)
        assertEquals("Hello Alice\nSecond line", MessageManagementHelper.copyablePlainText(listOf(recentText, secondText)))
    }

    @Test
    fun replyAndCopyRules_coverVideoVoiceAndNeverExposeMediaUrls() {
        val now = baseTime + 60_000L
        val videoMsg = MessageActionSummary(
            messageId = "vid1",
            senderId = alice,
            messageType = MessageType.VIDEO,
            text = "https://firebasestorage.googleapis.com/v0/b/app/o/vid.mp4?token=abc",
            status = MessageStatus.SENT,
            createdAtMillis = baseTime,
            deletedForEveryone = false,
        )
        val voiceMsg = MessageActionSummary(
            messageId = "voc1",
            senderId = bob,
            messageType = MessageType.VOICE,
            text = "",
            status = MessageStatus.DELIVERED,
            createdAtMillis = baseTime,
            deletedForEveryone = false,
        )

        val videoElig = MessageManagementHelper.computeActionEligibility(listOf(videoMsg), alice, now)
        assertTrue(videoElig.canReply)
        assertFalse(videoElig.canCopy)
        assertTrue(videoElig.canDeleteForEveryone)
        assertNull(MessageManagementHelper.copyablePlainText(listOf(videoMsg)))

        val voiceElig = MessageManagementHelper.computeActionEligibility(listOf(voiceMsg), alice, now)
        assertTrue(voiceElig.canReply)
        assertFalse(voiceElig.canCopy)
        assertFalse(voiceElig.canDeleteForEveryone)
        assertNull(MessageManagementHelper.copyablePlainText(listOf(voiceMsg)))

        assertEquals(
            "Video",
            MessageManagementHelper.buildSafeReplyPreview(MessageType.VIDEO, videoMsg.text),
        )
        assertEquals(
            "Voice message",
            MessageManagementHelper.buildSafeReplyPreview(MessageType.VOICE, null),
        )
    }

    @Test
    fun privateMessage_legacyDefaultsAndNonInventedTimestamps() {
        val legacy = PrivateMessage(
            messageId = "legacy_1",
            conversationId = "a_b",
            senderId = alice,
            receiverId = bob,
            participants = listOf(alice, bob),
            text = "Pre-phase-8 message",
            status = "sent",
        )
        assertFalse(legacy.deletedForEveryone)
        assertFalse(legacy.isDeletedFor(alice))
        assertFalse(legacy.isDeletedFor(bob))
        assertNull(legacy.replyToMessageId)
        assertNull(legacy.deliveredAt)
        assertNull(legacy.seenAt)
        assertNull(legacy.deletedAt)

        val hiddenForAlice = legacy.copy(deletedFor = listOf(alice))
        assertTrue(hiddenForAlice.isDeletedFor(alice))
        assertFalse(hiddenForAlice.isDeletedFor(bob))
    }
}
