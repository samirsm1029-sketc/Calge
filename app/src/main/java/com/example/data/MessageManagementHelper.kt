package com.example.data

data class ReplyMetadata(
    val replyToMessageId: String,
    val replyToSenderId: String,
    val replyToMessageType: String,
    val replyToPreview: String,
)

data class ReplyDraft(
    val messageId: String,
    val senderId: String,
    val senderDisplayName: String,
    val messageType: MessageType,
    val preview: String,
) {
    fun toMetadata(): ReplyMetadata {
        val safePreview = MessageManagementHelper.sanitizeReplyPreview(
            messageType = messageType,
            rawPreview = preview,
            deletedForEveryone = false,
        )
        return ReplyMetadata(
            replyToMessageId = messageId,
            replyToSenderId = senderId,
            replyToMessageType = messageType.wireValue,
            replyToPreview = safePreview,
        )
    }
}

data class MessageActionSummary(
    val messageId: String,
    val senderId: String,
    val messageType: MessageType,
    val text: String,
    val status: MessageStatus,
    val createdAtMillis: Long,
    val deletedForEveryone: Boolean,
    val hasDecryptionError: Boolean = false,
)

data class MessageActionEligibility(
    val canReply: Boolean,
    val canCopy: Boolean,
    val canDeleteForMe: Boolean,
    val canDeleteForEveryone: Boolean,
    val canViewDetails: Boolean,
) {
    val hasAnyAction: Boolean
        get() = canReply || canCopy || canDeleteForMe || canDeleteForEveryone || canViewDetails
}

object MessageManagementHelper {
    const val DELETE_FOR_EVERYONE_WINDOW_MS = 15L * 60L * 1000L
    const val CLOCK_SKEW_TOLERANCE_MS = 60_000L
    const val MAX_REPLY_PREVIEW_LENGTH = 200
    const val DELETED_MESSAGE_PLACEHOLDER = "This message was deleted"

    fun buildSafeReplyPreview(
        messageType: MessageType,
        text: String?,
        deletedForEveryone: Boolean = false,
    ): String {
        if (deletedForEveryone) return DELETED_MESSAGE_PLACEHOLDER
        val cleaned = text.orEmpty()
            .replace(Regex("\\s+"), " ")
            .trim()
        val looksLikePrivateUrl = cleaned.startsWith("https://firebasestorage.", ignoreCase = true) ||
            cleaned.startsWith("gs://", ignoreCase = true)
        val safeText = if (looksLikePrivateUrl) "" else cleaned
        return when (messageType) {
            MessageType.TEXT -> safeText.ifBlank { "Message" }.take(MAX_REPLY_PREVIEW_LENGTH)
            MessageType.IMAGE -> safeText.ifBlank { "Photo" }.take(MAX_REPLY_PREVIEW_LENGTH)
            MessageType.VIDEO -> safeText.ifBlank { "Video" }.take(MAX_REPLY_PREVIEW_LENGTH)
            MessageType.VOICE -> "Voice message"
        }
    }

    fun sanitizeReplyPreview(
        messageType: MessageType,
        rawPreview: String?,
        deletedForEveryone: Boolean,
    ): String {
        return buildSafeReplyPreview(
            messageType = messageType,
            text = rawPreview,
            deletedForEveryone = deletedForEveryone,
        )
    }

    fun canDeleteForEveryone(
        senderId: String,
        currentUserId: String,
        status: MessageStatus,
        deletedForEveryone: Boolean,
        createdAtMillis: Long,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        if (senderId != currentUserId || deletedForEveryone) return false
        if (status == MessageStatus.PENDING || status == MessageStatus.FAILED) return false
        val ageMs = nowMillis - createdAtMillis
        return ageMs in -CLOCK_SKEW_TOLERANCE_MS..DELETE_FOR_EVERYONE_WINDOW_MS
    }

    fun computeActionEligibility(
        selectedMessages: List<MessageActionSummary>,
        currentUserId: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): MessageActionEligibility {
        if (selectedMessages.isEmpty()) {
            return MessageActionEligibility(
                canReply = false,
                canCopy = false,
                canDeleteForMe = false,
                canDeleteForEveryone = false,
                canViewDetails = false,
            )
        }

        val single = selectedMessages.singleOrNull()
        val canReply = single != null &&
            !single.deletedForEveryone &&
            !single.hasDecryptionError &&
            single.status != MessageStatus.PENDING &&
            single.status != MessageStatus.FAILED

        // Only allow copying non-deleted decrypted text messages; never copy media URLs or voice notes.
        val canCopy = selectedMessages.all { msg ->
            !msg.deletedForEveryone &&
                !msg.hasDecryptionError &&
                msg.messageType == MessageType.TEXT &&
                msg.text.isNotBlank()
        }

        val canDeleteForMe = selectedMessages.isNotEmpty()

        val canDeleteForEveryone = single != null && canDeleteForEveryone(
            senderId = single.senderId,
            currentUserId = currentUserId,
            status = single.status,
            deletedForEveryone = single.deletedForEveryone,
            createdAtMillis = single.createdAtMillis,
            nowMillis = nowMillis,
        )

        val canViewDetails = single != null &&
            !single.deletedForEveryone &&
            single.status != MessageStatus.PENDING &&
            single.status != MessageStatus.FAILED

        return MessageActionEligibility(
            canReply = canReply,
            canCopy = canCopy,
            canDeleteForMe = canDeleteForMe,
            canDeleteForEveryone = canDeleteForEveryone,
            canViewDetails = canViewDetails,
        )
    }

    fun copyablePlainText(selectedMessages: List<MessageActionSummary>): String? {
        if (selectedMessages.isEmpty()) return null
        val eligible = selectedMessages.all { msg ->
            !msg.deletedForEveryone &&
                msg.messageType == MessageType.TEXT &&
                msg.text.isNotBlank()
        }
        if (!eligible) return null
        return selectedMessages.joinToString(separator = "\n") { it.text.trim() }
            .takeIf { it.isNotBlank() }
    }
}
