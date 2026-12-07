package com.example.backup

import androidx.annotation.Keep
import com.example.data.AccountStatus
import com.example.data.MessageStatus
import com.example.data.MessageType
import com.example.data.NotificationPreviewMode
import com.example.data.PrivacySettings
import com.example.data.PrivacyVisibility
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import com.google.gson.Gson
import com.google.gson.JsonParser
import java.util.Locale

object BackupConstants {
    const val CURRENT_BACKUP_SCHEMA_VERSION = 1
    const val MIN_SUPPORTED_SCHEMA_VERSION = 1
    const val ENCRYPTION_ALGORITHM = "AES-256-GCM-PBKDF2-SHA256"
    const val KDF_ITERATIONS = 210_000
    const val MAX_CHUNK_RAW_BYTES = 220 * 1024 // ~294 KB Base64 per Firestore chunk doc (safely < 1 MiB)
    const val MAX_ALLOWED_CHUNKS = 200
    const val MIN_PASSPHRASE_LENGTH = 8
    const val AUTO_BACKUP_COOLDOWN_MS = 15 * 60 * 1000L
    const val AUTO_BACKUP_MAX_INTERVAL_MS = 24 * 60 * 60 * 1000L
}

enum class BackupOperationStatus(val wireValue: String) {
    IDLE("idle"),
    IN_PROGRESS("in_progress"),
    COMPLETED("completed"),
    INTERRUPTED("interrupted"),
    FAILED("failed");

    companion object {
        fun fromWireValue(raw: String?): BackupOperationStatus {
            return entries.firstOrNull { it.wireValue == raw } ?: IDLE
        }
    }
}

enum class BackupProgressPhase {
    PREPARING,
    COLLECTING,
    ENCRYPTING,
    UPLOADING,
    VERIFYING,
    DOWNLOADING,
    DECRYPTING,
    RESTORING,
}

data class BackupProgressState(
    val isRunning: Boolean = false,
    val isRestore: Boolean = false,
    val phase: BackupProgressPhase = BackupProgressPhase.PREPARING,
    val fraction: Float = 0f,
    val detail: String = "",
)

data class BackupSettingsRecord(
    val fullName: String = "",
    val username: String = "",
    val profilePhotoURL: String? = null,
    val accountStatus: String = AccountStatus.ACTIVE.wireValue,
    val lastSeenVisibility: String = PrivacyVisibility.EVERYONE.wireValue,
    val onlineStatusVisibility: String = PrivacyVisibility.EVERYONE.wireValue,
    val profilePhotoVisibility: String = PrivacyVisibility.EVERYONE.wireValue,
    val readReceiptsEnabled: Boolean = true,
    val notificationPreviewMode: String = NotificationPreviewMode.SHOW_FULL.wireValue,
    val screenshotProtectionEnabled: Boolean = true,
    val inactivityTimeoutSeconds: Long = 60L,
    val lockedConversationIds: List<String> = emptyList(),
) {
    fun toPrivacySettings(): PrivacySettings = PrivacySettings(
        lastSeenVisibility = PrivacyVisibility.fromWireValue(lastSeenVisibility),
        onlineStatusVisibility = PrivacyVisibility.fromWireValue(onlineStatusVisibility),
        profilePhotoVisibility = PrivacyVisibility.fromWireValue(profilePhotoVisibility),
        readReceiptsEnabled = readReceiptsEnabled,
        notificationPreviewMode = NotificationPreviewMode.fromWireValue(notificationPreviewMode),
    )
}

data class BackupConversationRecord(
    val conversationId: String = "",
    val participants: List<String> = emptyList(),
    val createdBy: String = "",
    val lastMessage: String? = null,
    val lastMessageType: String? = null,
    val lastMessageSenderId: String? = null,
    val lastMessageAtMillis: Long? = null,
    val unreadCounts: Map<String, Long> = emptyMap(),
    val createdAtMillis: Long = 0L,
    val updatedAtMillis: Long = 0L,
)

data class BackupMessageRecord(
    val messageId: String = "",
    val conversationId: String = "",
    val senderId: String = "",
    val receiverId: String = "",
    val participants: List<String> = emptyList(),
    val messageType: String = MessageType.TEXT.wireValue,
    val status: String = MessageStatus.SENT.wireValue,
    val createdAtMillis: Long = 0L,
    val deliveredAtMillis: Long? = null,
    val seenAtMillis: Long? = null,
    val deletedForEveryone: Boolean = false,
    val deletedAtMillis: Long? = null,
    val encryptionVersion: Int = 1,
    val payloadDecrypted: Boolean = true,
    val text: String? = null,
    val replyToMessageId: String? = null,
    val replyToSenderId: String? = null,
    val replyToMessageType: String? = null,
    val replyToPreview: String? = null,
    // Media references ONLY (zero binary media duplication) + decryption keys
    val mediaURL: String? = null,
    val audioURL: String? = null,
    val thumbnailURL: String? = null,
    val durationMs: Long? = null,
    val fileName: String? = null,
    val fileSize: Long? = null,
    val mimeType: String? = null,
    val mediaKeyBase64: String? = null,
    val mediaSha256Base64: String? = null,
    val thumbKeyBase64: String? = null,
    val thumbSha256Base64: String? = null,
) {
    fun hasMediaReference(): Boolean {
        return !mediaURL.isNullOrBlank() || !audioURL.isNullOrBlank() || !thumbnailURL.isNullOrBlank()
    }
}

data class BackupArchivePayload(
    val schemaVersion: Int = BackupConstants.CURRENT_BACKUP_SCHEMA_VERSION,
    val backupId: String = "",
    val ownerUid: String = "",
    val createdAtMillis: Long = 0L,
    val sourceDeviceId: String = "",
    val sourceDeviceName: String = "",
    val settings: BackupSettingsRecord = BackupSettingsRecord(),
    val conversations: List<BackupConversationRecord> = emptyList(),
    val messages: List<BackupMessageRecord> = emptyList(),
)

@Keep
@IgnoreExtraProperties
data class CloudBackupConfig(
    @DocumentId val id: String = "",
    val ownerUid: String = "",
    val autoBackupEnabled: Boolean = false,
    val schemaVersion: Int = BackupConstants.CURRENT_BACKUP_SCHEMA_VERSION,
    val activeBackupId: String? = null,
    val lastBackupStatus: String = BackupOperationStatus.IDLE.wireValue,
    val lastBackupSizeBytes: Long = 0L,
    val lastBackupMessageCount: Int = 0,
    val lastBackupConversationCount: Int = 0,
    val lastBackupMediaRefCount: Int = 0,
    val lastErrorMessage: String? = null,
    @ServerTimestamp val lastBackupAt: Timestamp? = null,
    @ServerTimestamp val lastAttemptAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val resolvedStatus: BackupOperationStatus
        get() = BackupOperationStatus.fromWireValue(lastBackupStatus)
}

@Keep
@IgnoreExtraProperties
data class CloudBackupManifest(
    @DocumentId val id: String = "",
    val backupId: String = "",
    val ownerUid: String = "",
    val schemaVersion: Int = BackupConstants.CURRENT_BACKUP_SCHEMA_VERSION,
    val status: String = BackupOperationStatus.IN_PROGRESS.wireValue,
    val encryptionAlgorithm: String = BackupConstants.ENCRYPTION_ALGORITHM,
    val wrappedMasterKeyBase64: String = "",
    val kdfSaltBase64: String = "",
    val kdfIterations: Int = BackupConstants.KDF_ITERATIONS,
    val archiveSha256Base64: String = "",
    val expectedChunks: Int = 1,
    val uploadedChunks: Int = 0,
    val totalSizeBytes: Long = 0L,
    val plaintextJsonBytes: Long = 0L,
    val conversationCount: Int = 0,
    val messageCount: Int = 0,
    val mediaRefCount: Int = 0,
    val sourceDeviceId: String = "",
    val sourceDeviceName: String = "",
    val includesEncryptedPayloads: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
    @ServerTimestamp val completedAt: Timestamp? = null,
) {
    val resolvedBackupId: String
        get() = backupId.ifBlank { id }

    val resolvedStatus: BackupOperationStatus
        get() = BackupOperationStatus.fromWireValue(status)

    fun isCompleteAndValid(): Boolean {
        return resolvedStatus == BackupOperationStatus.COMPLETED &&
            expectedChunks >= 1 &&
            uploadedChunks == expectedChunks &&
            wrappedMasterKeyBase64.isNotBlank() &&
            kdfSaltBase64.isNotBlank() &&
            archiveSha256Base64.isNotBlank()
    }
}

@Keep
@IgnoreExtraProperties
data class CloudBackupChunk(
    @DocumentId val id: String = "",
    val chunkId: String = "",
    val backupId: String = "",
    val ownerUid: String = "",
    val chunkIndex: Int = 0,
    val totalChunks: Int = 1,
    val ciphertextBase64: String = "",
    val chunkSha256Base64: String = "",
    val cipherByteLength: Int = 0,
    @ServerTimestamp val createdAt: Timestamp? = null,
)

data class RestoreCheckpoint(
    val backupId: String = "",
    val ownerUid: String = "",
    val schemaVersion: Int = BackupConstants.CURRENT_BACKUP_SCHEMA_VERSION,
    val totalMessages: Int = 0,
    val totalConversations: Int = 0,
    val restoredConversationIds: Set<String> = emptySet(),
    val restoredMessageIds: Set<String> = emptySet(),
    val settingsApplied: Boolean = false,
    val startedAtMillis: Long = 0L,
    val updatedAtMillis: Long = 0L,
    val interruptedReason: String? = null,
) {
    fun isComplete(): Boolean {
        return settingsApplied &&
            restoredConversationIds.size >= totalConversations &&
            restoredMessageIds.size >= totalMessages
    }
}

data class RestoreSummary(
    val backupId: String,
    val schemaVersion: Int,
    val conversationsRestored: Int,
    val messagesRestored: Int,
    val duplicatesSkipped: Int,
    val mediaReferencesRestored: Int,
    val settingsRestored: Boolean,
    val resumedFromCheckpoint: Boolean,
)

object BackupSchemaMigrator {
    private val gson = Gson()

    fun serialize(archive: BackupArchivePayload): String {
        return gson.toJson(archive)
    }

    /**
     * Parses and safely migrates backup archives from any supported schema version
     * to [BackupConstants.CURRENT_BACKUP_SCHEMA_VERSION]. Rejects unknown future versions.
     */
    fun deserializeAndMigrate(rawJson: String): Result<BackupArchivePayload> {
        return runCatching {
            val root = JsonParser.parseString(rawJson).asJsonObject
            val version = root.get("schemaVersion")?.takeIf { !it.isJsonNull }?.asInt ?: 1
            require(version >= BackupConstants.MIN_SUPPORTED_SCHEMA_VERSION) {
                "Unsupported legacy backup schema version ($version)."
            }
            require(version <= BackupConstants.CURRENT_BACKUP_SCHEMA_VERSION) {
                "This backup was created by a newer app version (schema v$version). Update the app to restore it."
            }

            val parsed = gson.fromJson(root, BackupArchivePayload::class.java)
                ?: error("Backup archive payload is empty.")
            require(parsed.ownerUid.isNotBlank()) { "Backup archive missing owner UID." }
            require(parsed.backupId.isNotBlank()) { "Backup archive missing backup ID." }

            // Deduplicate conversations and messages deterministically while preserving chronological ordering
            val dedupConversations = parsed.conversations
                .filter { it.conversationId.isNotBlank() && it.participants.size == 2 }
                .distinctBy { it.conversationId }
            val dedupMessages = parsed.messages
                .filter { it.messageId.isNotBlank() && it.conversationId.isNotBlank() }
                .distinctBy { "${it.conversationId}:${it.messageId}" }
                .sortedWith(
                    compareBy<BackupMessageRecord> { it.createdAtMillis }
                        .thenByDescending { it.messageId }
                )

            parsed.copy(
                schemaVersion = BackupConstants.CURRENT_BACKUP_SCHEMA_VERSION,
                conversations = dedupConversations,
                messages = dedupMessages,
            )
        }
    }
}

object AutoBackupPolicy {
    fun shouldRunAutoBackup(
        autoBackupEnabled: Boolean,
        hasLocalMasterKey: Boolean,
        isOnline: Boolean,
        isAppUnlocked: Boolean,
        isCurrentlyRunning: Boolean,
        lastSuccessfulBackupAtMillis: Long,
        lastAttemptAtMillis: Long,
        latestActivityAtMillis: Long,
        nowMillis: Long,
    ): Boolean {
        if (!autoBackupEnabled || !hasLocalMasterKey || !isOnline || !isAppUnlocked || isCurrentlyRunning) {
            return false
        }
        // Always prevent rapid retry loops if an attempt happened very recently
        if (lastAttemptAtMillis > 0L && nowMillis - lastAttemptAtMillis < BackupConstants.AUTO_BACKUP_COOLDOWN_MS) {
            return false
        }
        if (lastSuccessfulBackupAtMillis <= 0L) {
            return true
        }
        if (latestActivityAtMillis > lastSuccessfulBackupAtMillis) {
            return nowMillis - lastSuccessfulBackupAtMillis >= BackupConstants.AUTO_BACKUP_COOLDOWN_MS
        }
        return nowMillis - lastSuccessfulBackupAtMillis >= BackupConstants.AUTO_BACKUP_MAX_INTERVAL_MS
    }

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "$safe B"
            safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
            else -> String.format(Locale.US, "%.2f MB", safe / (1024.0 * 1024.0))
        }
    }
}
