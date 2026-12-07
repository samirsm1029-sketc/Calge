package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.PropertyName
import com.google.firebase.firestore.ServerTimestamp
import java.util.Date

enum class AccountStatus(val wireValue: String) {
    ACTIVE("active"),
    INACTIVE("inactive");

    companion object {
        fun fromWireValue(raw: String?): AccountStatus {
            return entries.firstOrNull { it.wireValue == raw } ?: ACTIVE
        }
    }
}

enum class PrivacyVisibility(val wireValue: String) {
    EVERYONE("everyone"),
    NOBODY("nobody");

    companion object {
        fun fromWireValue(raw: String?): PrivacyVisibility {
            return entries.firstOrNull { it.wireValue == raw } ?: EVERYONE
        }
    }
}

enum class NotificationPreviewMode(val wireValue: String, val label: String) {
    SHOW_FULL("full", "Show full message"),
    SENDER_ONLY("sender_only", "Show sender name only"),
    HIDE_CONTENT("hide_content", "Hide message content"),
    DISABLED("disabled", "Disable message previews");

    companion object {
        fun fromWireValue(raw: String?): NotificationPreviewMode {
            return entries.firstOrNull { it.wireValue == raw } ?: SHOW_FULL
        }
    }
}

data class PrivacySettings(
    val lastSeenVisibility: PrivacyVisibility = PrivacyVisibility.EVERYONE,
    val onlineStatusVisibility: PrivacyVisibility = PrivacyVisibility.EVERYONE,
    val profilePhotoVisibility: PrivacyVisibility = PrivacyVisibility.EVERYONE,
    val readReceiptsEnabled: Boolean = true,
    val notificationPreviewMode: NotificationPreviewMode = NotificationPreviewMode.SHOW_FULL,
)

enum class MessageType(val wireValue: String) {
    TEXT("text"),
    IMAGE("image"),
    VIDEO("video"),
    VOICE("voice");

    companion object {
        fun fromWireValue(raw: String?): MessageType {
            return entries.firstOrNull { it.wireValue == raw } ?: TEXT
        }
    }
}

enum class MessageStatus(val wireValue: String) {
    PENDING("pending"),
    FAILED("failed"),
    SENT("sent"),
    DELIVERED("delivered"),
    SEEN("seen");

    companion object {
        fun fromWireValue(raw: String?): MessageStatus {
            return entries.firstOrNull { it.wireValue == raw } ?: SENT
        }
    }
}

object AvatarPresets {
    const val PREFIX = "preset:"
    val tokens = listOf(
        "preset:cobalt",
        "preset:emerald",
        "preset:indigo",
        "preset:amber",
        "preset:rose",
        "preset:slate",
    )
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val uid: String = "",
    val fullName: String = "",
    val username: String = "",
    val email: String = "",
    val profilePhotoURL: String? = null,
    val accountStatus: String = AccountStatus.ACTIVE.wireValue,
    val lastSeenVisibility: String = PrivacyVisibility.EVERYONE.wireValue,
    val onlineStatusVisibility: String = PrivacyVisibility.EVERYONE.wireValue,
    val profilePhotoVisibility: String = PrivacyVisibility.EVERYONE.wireValue,
    val readReceiptsEnabled: Boolean = true,
    val notificationPreviewMode: String = NotificationPreviewMode.SHOW_FULL.wireValue,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val lastSeen: Timestamp? = null,
) {
    val resolvedStatus: AccountStatus
        get() = AccountStatus.fromWireValue(accountStatus)

    val resolvedPrivacySettings: PrivacySettings
        get() = PrivacySettings(
            lastSeenVisibility = PrivacyVisibility.fromWireValue(lastSeenVisibility),
            onlineStatusVisibility = PrivacyVisibility.fromWireValue(onlineStatusVisibility),
            profilePhotoVisibility = PrivacyVisibility.fromWireValue(profilePhotoVisibility),
            readReceiptsEnabled = readReceiptsEnabled,
            notificationPreviewMode = NotificationPreviewMode.fromWireValue(notificationPreviewMode),
        )
}

@Keep
@IgnoreExtraProperties
data class UserDirectoryEntry(
    @DocumentId val id: String = "",
    val uid: String = "",
    val username: String = "",
    val fullName: String = "",
    val fullNameLower: String = "",
    val profilePhotoURL: String? = null,
    @get:PropertyName("isOnline")
    @PropertyName("isOnline")
    val isOnline: Boolean = false,
    val lastSeenVisibility: String = PrivacyVisibility.EVERYONE.wireValue,
    val onlineStatusVisibility: String = PrivacyVisibility.EVERYONE.wireValue,
    val profilePhotoVisibility: String = PrivacyVisibility.EVERYONE.wireValue,
    @ServerTimestamp val lastSeen: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val resolvedLastSeenVisibility: PrivacyVisibility
        get() = PrivacyVisibility.fromWireValue(lastSeenVisibility)

    val resolvedOnlineVisibility: PrivacyVisibility
        get() = PrivacyVisibility.fromWireValue(onlineStatusVisibility)

    val resolvedPhotoVisibility: PrivacyVisibility
        get() = PrivacyVisibility.fromWireValue(profilePhotoVisibility)

    val visiblePhotoUrl: String?
        get() = if (resolvedPhotoVisibility == PrivacyVisibility.EVERYONE) {
            profilePhotoURL?.takeIf { it.isNotBlank() }
        } else {
            null
        }

    fun visibleLastSeenDate(): Date? {
        if (resolvedLastSeenVisibility == PrivacyVisibility.NOBODY) return null
        return lastSeen?.toDate()
    }

    fun isCurrentlyOnline(nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (resolvedOnlineVisibility == PrivacyVisibility.NOBODY) return false
        if (!isOnline) return false
        val heartbeatDate = updatedAt?.toDate() ?: lastSeen?.toDate() ?: return false
        return (nowMillis - heartbeatDate.time) in -60_000L..95_000L
    }
}

@Keep
@IgnoreExtraProperties
data class Conversation(
    @DocumentId val id: String = "",
    val conversationId: String = "",
    val participants: List<String> = emptyList(),
    val createdBy: String = "",
    val lastMessage: String? = null,
    val lastMessageType: String? = null,
    val lastMessageSenderId: String? = null,
    val lastMessageAt: Timestamp? = null,
    val unreadCounts: Map<String, Long> = emptyMap(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val resolvedId: String
        get() = conversationId.ifBlank { id }

    val resolvedLastMessageType: MessageType
        get() = MessageType.fromWireValue(lastMessageType)

    fun unreadCountFor(uid: String): Int = (unreadCounts[uid] ?: 0L).toInt().coerceAtLeast(0)

    fun peerUidFor(currentUserId: String): String {
        return participants.firstOrNull { it != currentUserId } ?: ""
    }
}

@Keep
@IgnoreExtraProperties
data class PrivateMessage(
    @DocumentId val id: String = "",
    val messageId: String = "",
    val conversationId: String = "",
    val senderId: String = "",
    val receiverId: String = "",
    val participants: List<String> = emptyList(),
    val messageType: String = MessageType.TEXT.wireValue,
    val text: String? = null,
    val mediaURL: String? = null,
    val audioURL: String? = null,
    val thumbnailURL: String? = null,
    val duration: Long? = null,
    val fileName: String? = null,
    val fileSize: Long? = null,
    val mimeType: String? = null,
    val status: String = MessageStatus.SENT.wireValue,
    val replyToMessageId: String? = null,
    val replyToSenderId: String? = null,
    val replyToMessageType: String? = null,
    val replyToPreview: String? = null,
    val encryptionVersion: Int = 0,
    val ciphertext: String? = null,
    val senderSelfEnvelope: String? = null,
    val e2eeHeader: Map<String, Any>? = null,
    val deviceEnvelopes: Map<String, Map<String, Any>>? = null,
    val deletedFor: List<String> = emptyList(),
    val deletedForEveryone: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val deliveredAt: Timestamp? = null,
    @ServerTimestamp val seenAt: Timestamp? = null,
    @ServerTimestamp val deletedAt: Timestamp? = null,
) {
    val resolvedId: String
        get() = messageId.ifBlank { id }

    val resolvedType: MessageType
        get() = MessageType.fromWireValue(messageType)

    val resolvedStatus: MessageStatus
        get() = MessageStatus.fromWireValue(status)

    fun isDeletedFor(userId: String): Boolean = userId in deletedFor
}

@Keep
@IgnoreExtraProperties
data class LockedChatRecord(
    @DocumentId val id: String = "",
    val conversationId: String = "",
    @ServerTimestamp val lockedAt: Timestamp? = null,
    val unlockedUntil: Timestamp? = null,
) {
    val resolvedConversationId: String
        get() = conversationId.ifBlank { id }
}

enum class DeviceType(val wireValue: String, val displayLabel: String) {
    ANDROID_PHONE("android_phone", "Android Phone"),
    ANDROID_TABLET("android_tablet", "Android Tablet"),
    WEB_APP("web_app", "Web Application"),
    OTHER("other", "Authorized Device");

    companion object {
        fun fromWireValue(raw: String?): DeviceType {
            return entries.firstOrNull { it.wireValue == raw || it.displayLabel.equals(raw, ignoreCase = true) }
                ?: ANDROID_PHONE
        }
    }
}

@Keep
@IgnoreExtraProperties
data class DeviceSessionRecord(
    @DocumentId val id: String = "",
    val sessionId: String = "",
    val deviceId: String = "",
    val deviceLabel: String = "",
    val deviceType: String = DeviceType.ANDROID_PHONE.wireValue,
    val platform: String = "Android",
    val keyFingerprint: String = "",
    val keyVersion: Int = 1,
    val customNamed: Boolean = false,
    val revoked: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val lastActiveAt: Timestamp? = null,
) {
    val resolvedSessionId: String
        get() = sessionId.ifBlank { id }

    val resolvedDeviceType: DeviceType
        get() = DeviceType.fromWireValue(deviceType)
}

object NotificationPreviewFormatter {
    fun formatPreview(
        mode: NotificationPreviewMode,
        senderName: String,
        messagePreview: String,
        isLockedChat: Boolean,
    ): String? {
        if (mode == NotificationPreviewMode.DISABLED) return null
        if (isLockedChat) {
            return "New locked message"
        }
        val cleanSender = senderName.trim().ifEmpty { "Private contact" }
        val cleanBody = messagePreview.trim().ifEmpty { "New message" }
        return when (mode) {
            NotificationPreviewMode.SHOW_FULL -> "$cleanSender: $cleanBody"
            NotificationPreviewMode.SENDER_ONLY -> "$cleanSender sent a message"
            NotificationPreviewMode.HIDE_CONTENT -> "New private message"
            NotificationPreviewMode.DISABLED -> null
        }
    }

    fun formatInboxSubtitle(
        mode: NotificationPreviewMode,
        rawLastMessage: String?,
        isLockedChat: Boolean,
    ): String? {
        if (isLockedChat) return "Locked conversation"
        return when (mode) {
            NotificationPreviewMode.SHOW_FULL -> rawLastMessage
            NotificationPreviewMode.SENDER_ONLY -> rawLastMessage?.let { "Message preview hidden" }
            NotificationPreviewMode.HIDE_CONTENT -> rawLastMessage?.let { "Message hidden" }
            NotificationPreviewMode.DISABLED -> rawLastMessage?.let { "Preview disabled" }
        }
    }
}
