package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NotificationPreviewFormatterTest {

    @Test
    fun formatPreview_appliesAllModesAndRedactsLockedChats() {
        assertEquals(
            "Alice: Secret code 42",
            NotificationPreviewFormatter.formatPreview(
                mode = NotificationPreviewMode.SHOW_FULL,
                senderName = "Alice",
                messagePreview = "Secret code 42",
                isLockedChat = false,
            ),
        )
        assertEquals(
            "Alice sent a message",
            NotificationPreviewFormatter.formatPreview(
                mode = NotificationPreviewMode.SENDER_ONLY,
                senderName = "Alice",
                messagePreview = "Secret code 42",
                isLockedChat = false,
            ),
        )
        assertEquals(
            "New private message",
            NotificationPreviewFormatter.formatPreview(
                mode = NotificationPreviewMode.HIDE_CONTENT,
                senderName = "Alice",
                messagePreview = "Secret code 42",
                isLockedChat = false,
            ),
        )
        assertNull(
            NotificationPreviewFormatter.formatPreview(
                mode = NotificationPreviewMode.DISABLED,
                senderName = "Alice",
                messagePreview = "Secret code 42",
                isLockedChat = false,
            ),
        )

        // Locked chats always redact sender and body
        assertEquals(
            "New locked message",
            NotificationPreviewFormatter.formatPreview(
                mode = NotificationPreviewMode.SHOW_FULL,
                senderName = "Alice",
                messagePreview = "Secret code 42",
                isLockedChat = true,
            ),
        )
        assertNull(
            NotificationPreviewFormatter.formatPreview(
                mode = NotificationPreviewMode.DISABLED,
                senderName = "Alice",
                messagePreview = "Secret code 42",
                isLockedChat = true,
            ),
        )
    }

    @Test
    fun formatInboxSubtitle_respectsPreviewModeAndLockedChats() {
        assertEquals(
            "Locked conversation",
            NotificationPreviewFormatter.formatInboxSubtitle(
                mode = NotificationPreviewMode.SHOW_FULL,
                rawLastMessage = "Private note",
                isLockedChat = true,
            ),
        )
        assertEquals(
            "Private note",
            NotificationPreviewFormatter.formatInboxSubtitle(
                mode = NotificationPreviewMode.SHOW_FULL,
                rawLastMessage = "Private note",
                isLockedChat = false,
            ),
        )
        assertEquals(
            "Message preview hidden",
            NotificationPreviewFormatter.formatInboxSubtitle(
                mode = NotificationPreviewMode.SENDER_ONLY,
                rawLastMessage = "Private note",
                isLockedChat = false,
            ),
        )
        assertEquals(
            "Message hidden",
            NotificationPreviewFormatter.formatInboxSubtitle(
                mode = NotificationPreviewMode.HIDE_CONTENT,
                rawLastMessage = "Private note",
                isLockedChat = false,
            ),
        )
        assertEquals(
            "Preview disabled",
            NotificationPreviewFormatter.formatInboxSubtitle(
                mode = NotificationPreviewMode.DISABLED,
                rawLastMessage = "Private note",
                isLockedChat = false,
            ),
        )
        assertNull(
            NotificationPreviewFormatter.formatInboxSubtitle(
                mode = NotificationPreviewMode.HIDE_CONTENT,
                rawLastMessage = null,
                isLockedChat = false,
            ),
        )
    }
}
