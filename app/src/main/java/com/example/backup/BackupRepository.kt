package com.example.backup

import android.os.Build
import com.example.crypto.E2eeCryptoEngine
import com.example.crypto.E2eeMessagePayload
import com.example.crypto.E2eeProtocolConstants
import com.example.data.Conversation
import com.example.data.ConversationIdHelper
import com.example.data.MessageManagementHelper
import com.example.data.MessageType
import com.example.data.OperationType
import com.example.data.PrivateMessage
import com.example.data.SecurityValidator
import com.example.data.UserProfile
import com.example.data.handleFirestoreError
import com.example.security.AppLockVaultConfig
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.Date
import java.util.UUID

class BackupRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        check(!uid.isNullOrBlank()) {
            "User must be signed in with Google before accessing backups."
        }
        return uid
    }

    fun observeBackupConfig(userId: String): Flow<CloudBackupConfig?> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Refusing cross-user backup config observation." }
        val path = "users/$uid/backupConfig/state"
        emitAll(
            db.collection("users").document(uid)
                .collection("backupConfig").document("state")
                .snapshots()
                .map { snap ->
                    if (!snap.exists()) null
                    else snap.toObject(
                        CloudBackupConfig::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val ex = firestoreError ?: (error as? Exception)
                    if (ex != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(ex, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeBackupManifests(userId: String): Flow<List<CloudBackupManifest>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Refusing cross-user backup manifest observation." }
        val path = "users/$uid/backups"
        emitAll(
            db.collection("users").document(uid).collection("backups")
                .snapshots()
                .map { snap ->
                    snap.documents.mapNotNull { doc ->
                        doc.toObject(
                            CloudBackupManifest::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                        )
                    }.sortedByDescending {
                        it.completedAt?.toDate()?.time ?: it.updatedAt?.toDate()?.time ?: it.createdAt?.toDate()?.time ?: 0L
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val ex = firestoreError ?: (error as? Exception)
                    if (ex != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(ex, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun setAutoBackupEnabled(userId: String, enabled: Boolean): Result<Unit> {
        val path = "users/$userId/backupConfig/state"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user backup preference update." }
            val ref = db.collection("users").document(uid)
                .collection("backupConfig").document("state")
            val snap = ref.get().await()
            if (!snap.exists()) {
                ref.set(
                    mapOf(
                        "ownerUid" to uid,
                        "autoBackupEnabled" to enabled,
                        "schemaVersion" to BackupConstants.CURRENT_BACKUP_SCHEMA_VERSION,
                        "lastBackupStatus" to BackupOperationStatus.IDLE.wireValue,
                        "lastBackupSizeBytes" to 0L,
                        "lastBackupMessageCount" to 0,
                        "lastBackupConversationCount" to 0,
                        "lastBackupMediaRefCount" to 0,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                ).await()
            } else {
                ref.update(
                    mapOf(
                        "autoBackupEnabled" to enabled,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun collectBackupArchive(
        userId: String,
        backupId: String,
        deviceId: String,
        appLockConfig: AppLockVaultConfig,
        e2eeEngine: E2eeCryptoEngine,
        restoredArchiveFallback: BackupArchivePayload?,
        onProgress: (BackupProgressState) -> Unit,
    ): Result<BackupArchivePayload> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user backup collection." }

            onProgress(
                BackupProgressState(
                    isRunning = true,
                    isRestore = false,
                    phase = BackupProgressPhase.COLLECTING,
                    fraction = 0.08f,
                    detail = "Collecting settings and conversations…",
                ),
            )

            val userSnap = db.collection("users").document(uid).get().await()
            val profile = userSnap.toObject(
                UserProfile::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            ) ?: error("Profile must exist before creating a backup.")

            val lockedSnap = db.collection("users").document(uid)
                .collection("lockedChats").get().await()
            val lockedIds = lockedSnap.documents.map { it.id }.sorted()

            val convSnap = db.collection("conversations")
                .whereArrayContains("participants", uid)
                .get().await()
            val serverConvs = convSnap.documents.mapNotNull { doc ->
                doc.toObject(
                    Conversation::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                )
            }

            val convRecordsMap = linkedMapOf<String, BackupConversationRecord>()
            restoredArchiveFallback?.conversations?.forEach { conv ->
                if (conv.conversationId.isNotBlank() && uid in conv.participants) {
                    convRecordsMap[conv.conversationId] = conv
                }
            }
            for (conv in serverConvs) {
                val cid = conv.resolvedId
                if (cid.isNotBlank()) {
                    convRecordsMap[cid] = BackupConversationRecord(
                        conversationId = cid,
                        participants = conv.participants,
                        createdBy = conv.createdBy,
                        lastMessage = conv.lastMessage,
                        lastMessageType = conv.lastMessageType,
                        lastMessageSenderId = conv.lastMessageSenderId,
                        lastMessageAtMillis = conv.lastMessageAt?.toDate()?.time,
                        unreadCounts = conv.unreadCounts,
                        createdAtMillis = conv.createdAt?.toDate()?.time ?: System.currentTimeMillis(),
                        updatedAtMillis = conv.updatedAt?.toDate()?.time ?: System.currentTimeMillis(),
                    )
                }
            }

            val fallbackByMsgKey = restoredArchiveFallback?.messages
                ?.associateBy { "${it.conversationId}:${it.messageId}" }
                ?: emptyMap()
            val messageRecordsMap = linkedMapOf<String, BackupMessageRecord>()
            fallbackByMsgKey.forEach { (k, msg) -> messageRecordsMap[k] = msg }

            val convIds = convRecordsMap.keys.toList()
            for ((index, cid) in convIds.withIndex()) {
                val frac = 0.12f + (0.28f * ((index + 1).toFloat() / convIds.size.coerceAtLeast(1)))
                onProgress(
                    BackupProgressState(
                        isRunning = true,
                        isRestore = false,
                        phase = BackupProgressPhase.COLLECTING,
                        fraction = frac,
                        detail = "Reading conversation ${index + 1} of ${convIds.size}…",
                    ),
                )

                val messages = fetchAllMessagesForConversation(cid, uid)
                for (msg in messages) {
                    if (msg.isDeletedFor(uid)) continue
                    val msgId = msg.resolvedId
                    if (msgId.isBlank()) continue
                    val key = "$cid:$msgId"
                    val isTombstone = msg.deletedForEveryone
                    val isEncrypted = msg.encryptionVersion >= E2eeProtocolConstants.CURRENT_ENCRYPTION_VERSION

                    var decryptedPayload: E2eeMessagePayload? = null
                    var payloadDecrypted = !isEncrypted
                    if (!isTombstone && isEncrypted) {
                        decryptedPayload = e2eeEngine.getCachedPayload(msgId)
                        if (decryptedPayload == null) {
                            val outcome = withContext(Dispatchers.Default) {
                                e2eeEngine.decryptMessage(msg)
                            }
                            if (outcome is com.example.crypto.DecryptionOutcome.Decrypted) {
                                decryptedPayload = outcome.payload
                            }
                        }
                        payloadDecrypted = decryptedPayload != null
                    }

                    val fallback = fallbackByMsgKey[key]
                    val resolvedText = when {
                        isTombstone -> null
                        isEncrypted -> decryptedPayload?.text ?: fallback?.text
                        else -> msg.text
                    }
                    val resolvedReplyPreview = when {
                        isTombstone -> null
                        isEncrypted -> decryptedPayload?.replyToPreview ?: fallback?.replyToPreview
                        else -> msg.replyToPreview
                    }
                    val resolvedMediaKey = if (isTombstone) null else decryptedPayload?.mediaKeyBase64 ?: fallback?.mediaKeyBase64
                    val resolvedMediaSha = if (isTombstone) null else decryptedPayload?.mediaSha256Base64 ?: fallback?.mediaSha256Base64
                    val resolvedThumbKey = if (isTombstone) null else decryptedPayload?.thumbKeyBase64 ?: fallback?.thumbKeyBase64
                    val resolvedThumbSha = if (isTombstone) null else decryptedPayload?.thumbSha256Base64 ?: fallback?.thumbSha256Base64

                    messageRecordsMap[key] = BackupMessageRecord(
                        messageId = msgId,
                        conversationId = cid,
                        senderId = msg.senderId,
                        receiverId = msg.receiverId,
                        participants = msg.participants,
                        messageType = msg.messageType,
                        status = msg.status,
                        createdAtMillis = msg.createdAt?.toDate()?.time ?: System.currentTimeMillis(),
                        deliveredAtMillis = if (isTombstone) null else msg.deliveredAt?.toDate()?.time,
                        seenAtMillis = if (isTombstone) null else msg.seenAt?.toDate()?.time,
                        deletedForEveryone = isTombstone,
                        deletedAtMillis = if (isTombstone) msg.deletedAt?.toDate()?.time else null,
                        encryptionVersion = msg.encryptionVersion,
                        payloadDecrypted = payloadDecrypted || fallback?.payloadDecrypted == true,
                        text = resolvedText,
                        replyToMessageId = if (isTombstone) null else msg.replyToMessageId,
                        replyToSenderId = if (isTombstone) null else msg.replyToSenderId,
                        replyToMessageType = if (isTombstone) null else msg.replyToMessageType,
                        replyToPreview = resolvedReplyPreview,
                        mediaURL = if (isTombstone) null else msg.mediaURL,
                        audioURL = if (isTombstone) null else (msg.audioURL ?: msg.mediaURL),
                        thumbnailURL = if (isTombstone) null else msg.thumbnailURL,
                        durationMs = if (isTombstone) null else (decryptedPayload?.durationMs ?: msg.duration ?: fallback?.durationMs),
                        fileName = if (isTombstone) null else (decryptedPayload?.fileName ?: msg.fileName ?: fallback?.fileName),
                        fileSize = if (isTombstone) null else (msg.fileSize ?: fallback?.fileSize),
                        mimeType = if (isTombstone) null else (decryptedPayload?.mimeType ?: msg.mimeType ?: fallback?.mimeType),
                        mediaKeyBase64 = resolvedMediaKey,
                        mediaSha256Base64 = resolvedMediaSha,
                        thumbKeyBase64 = resolvedThumbKey,
                        thumbSha256Base64 = resolvedThumbSha,
                    )
                }
            }

            val orderedMessages = messageRecordsMap.values.sortedWith(
                compareBy<BackupMessageRecord> { it.createdAtMillis }
                    .thenByDescending { it.messageId }
            )

            val settings = BackupSettingsRecord(
                fullName = profile.fullName,
                username = profile.username,
                profilePhotoURL = profile.profilePhotoURL,
                accountStatus = profile.accountStatus,
                lastSeenVisibility = profile.lastSeenVisibility,
                onlineStatusVisibility = profile.onlineStatusVisibility,
                profilePhotoVisibility = profile.profilePhotoVisibility,
                readReceiptsEnabled = profile.readReceiptsEnabled,
                notificationPreviewMode = profile.notificationPreviewMode,
                screenshotProtectionEnabled = appLockConfig.screenshotProtectionEnabled,
                inactivityTimeoutSeconds = appLockConfig.inactivityTimeoutSeconds,
                lockedConversationIds = lockedIds,
            )

            Result.success(
                BackupArchivePayload(
                    schemaVersion = BackupConstants.CURRENT_BACKUP_SCHEMA_VERSION,
                    backupId = backupId,
                    ownerUid = uid,
                    createdAtMillis = System.currentTimeMillis(),
                    sourceDeviceId = deviceId.ifBlank { "unknown_device" },
                    sourceDeviceName = sanitizedDeviceLabel(),
                    settings = settings,
                    conversations = convRecordsMap.values.toList(),
                    messages = orderedMessages,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    private suspend fun fetchAllMessagesForConversation(
        conversationId: String,
        uid: String,
    ): List<PrivateMessage> {
        val all = mutableListOf<PrivateMessage>()
        var cursor: DocumentSnapshot? = null
        val col = db.collection("conversations").document(conversationId).collection("messages")
        while (true) {
            val baseQuery = col.whereArrayContains("participants", uid).limit(200)
            val snap = (if (cursor != null) baseQuery.startAfter(cursor) else baseQuery).get().await()
            if (snap.isEmpty) break
            snap.documents.mapNotNull { doc ->
                doc.toObject(
                    PrivateMessage::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                )
            }.forEach(all::add)
            if (snap.size() < 200) break
            cursor = snap.documents.lastOrNull() ?: break
        }
        return all
    }

    suspend fun uploadEncryptedBackup(
        userId: String,
        archive: BackupArchivePayload,
        bundle: EncryptedBackupBundle,
        autoBackupEnabled: Boolean,
        onProgress: (BackupProgressState) -> Unit,
    ): Result<CloudBackupManifest> {
        val backupId = archive.backupId
        val manifestRef = db.collection("users").document(userId)
            .collection("backups").document(backupId)
        val configRef = db.collection("users").document(userId)
            .collection("backupConfig").document("state")
        val path = "users/$userId/backups/$backupId"

        var manifestCreated = false
        return try {
            val uid = requireUserId()
            check(uid == userId && archive.ownerUid == uid) { "Refusing cross-user backup upload." }
            val mediaRefCount = archive.messages.count { it.hasMediaReference() }
            val totalChunks = bundle.chunks.size

            onProgress(
                BackupProgressState(
                    isRunning = true,
                    isRestore = false,
                    phase = BackupProgressPhase.UPLOADING,
                    fraction = 0.55f,
                    detail = "Creating encrypted backup manifest…",
                ),
            )

            val manifestPayload = mapOf(
                "backupId" to backupId,
                "ownerUid" to uid,
                "schemaVersion" to bundle.schemaVersion,
                "status" to BackupOperationStatus.IN_PROGRESS.wireValue,
                "encryptionAlgorithm" to BackupConstants.ENCRYPTION_ALGORITHM,
                "wrappedMasterKeyBase64" to bundle.wrappedMasterKeyBase64,
                "kdfSaltBase64" to bundle.kdfSaltBase64,
                "kdfIterations" to bundle.kdfIterations,
                "archiveSha256Base64" to bundle.archiveSha256Base64,
                "expectedChunks" to totalChunks,
                "uploadedChunks" to 0,
                "totalSizeBytes" to bundle.totalEncryptedBytes,
                "plaintextJsonBytes" to bundle.plaintextJsonBytes,
                "conversationCount" to archive.conversations.size,
                "messageCount" to archive.messages.size,
                "mediaRefCount" to mediaRefCount,
                "sourceDeviceId" to archive.sourceDeviceId.take(128),
                "sourceDeviceName" to archive.sourceDeviceName.take(80),
                "includesEncryptedPayloads" to true,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            withTimeout(UPLOAD_TIMEOUT_MS) {
                manifestRef.set(manifestPayload).await()
            }
            manifestCreated = true

            val existingConfigSnap = configRef.get().await()
            if (!existingConfigSnap.exists()) {
                configRef.set(
                    mapOf(
                        "ownerUid" to uid,
                        "autoBackupEnabled" to autoBackupEnabled,
                        "schemaVersion" to bundle.schemaVersion,
                        "lastBackupStatus" to BackupOperationStatus.IN_PROGRESS.wireValue,
                        "lastBackupSizeBytes" to 0L,
                        "lastBackupMessageCount" to 0,
                        "lastBackupConversationCount" to 0,
                        "lastBackupMediaRefCount" to 0,
                        "lastAttemptAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                ).await()
            } else {
                configRef.update(
                    mapOf(
                        "lastBackupStatus" to BackupOperationStatus.IN_PROGRESS.wireValue,
                        "lastAttemptAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                ).await()
            }

            bundle.chunks.forEachIndexed { idx, chunk ->
                val frac = 0.60f + (0.32f * ((idx + 1).toFloat() / totalChunks.coerceAtLeast(1)))
                onProgress(
                    BackupProgressState(
                        isRunning = true,
                        isRestore = false,
                        phase = BackupProgressPhase.UPLOADING,
                        fraction = frac,
                        detail = "Uploading encrypted chunk ${idx + 1} of $totalChunks…",
                    ),
                )
                val chunkPayload = mapOf(
                    "chunkId" to chunk.chunkId,
                    "backupId" to backupId,
                    "ownerUid" to uid,
                    "chunkIndex" to chunk.chunkIndex,
                    "totalChunks" to chunk.totalChunks,
                    "ciphertextBase64" to chunk.ciphertextBase64,
                    "chunkSha256Base64" to chunk.chunkSha256Base64,
                    "cipherByteLength" to chunk.cipherByteLength,
                    "createdAt" to FieldValue.serverTimestamp(),
                )
                withTimeout(UPLOAD_TIMEOUT_MS) {
                    manifestRef.collection("chunks").document(chunk.chunkId)
                        .set(chunkPayload).await()
                }
            }

            onProgress(
                BackupProgressState(
                    isRunning = true,
                    isRestore = false,
                    phase = BackupProgressPhase.VERIFYING,
                    fraction = 0.95f,
                    detail = "Finalizing and verifying cloud backup…",
                ),
            )

            withTimeout(UPLOAD_TIMEOUT_MS) {
                db.runBatch { batch ->
                    batch.update(
                        manifestRef,
                        mapOf(
                            "status" to BackupOperationStatus.COMPLETED.wireValue,
                            "uploadedChunks" to totalChunks,
                            "completedAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                    batch.update(
                        configRef,
                        mapOf(
                            "autoBackupEnabled" to autoBackupEnabled,
                            "schemaVersion" to bundle.schemaVersion,
                            "activeBackupId" to backupId,
                            "lastBackupStatus" to BackupOperationStatus.COMPLETED.wireValue,
                            "lastBackupSizeBytes" to bundle.totalEncryptedBytes,
                            "lastBackupMessageCount" to archive.messages.size,
                            "lastBackupConversationCount" to archive.conversations.size,
                            "lastBackupMediaRefCount" to mediaRefCount,
                            "lastBackupAt" to FieldValue.serverTimestamp(),
                            "lastAttemptAt" to FieldValue.serverTimestamp(),
                            "lastErrorMessage" to FieldValue.delete(),
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                }.await()
            }

            // Clean up superseded older backup snapshots ONLY after the new backup is verified COMPLETED
            cleanupSupersededBackups(uid, keepBackupId = backupId)

            val completedManifest = manifestRef.get().await().toObject(
                CloudBackupManifest::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            ) ?: CloudBackupManifest(
                id = backupId,
                backupId = backupId,
                ownerUid = uid,
                schemaVersion = bundle.schemaVersion,
                status = BackupOperationStatus.COMPLETED.wireValue,
                wrappedMasterKeyBase64 = bundle.wrappedMasterKeyBase64,
                kdfSaltBase64 = bundle.kdfSaltBase64,
                kdfIterations = bundle.kdfIterations,
                archiveSha256Base64 = bundle.archiveSha256Base64,
                expectedChunks = totalChunks,
                uploadedChunks = totalChunks,
                totalSizeBytes = bundle.totalEncryptedBytes,
                plaintextJsonBytes = bundle.plaintextJsonBytes,
                conversationCount = archive.conversations.size,
                messageCount = archive.messages.size,
                mediaRefCount = mediaRefCount,
                sourceDeviceId = archive.sourceDeviceId,
                sourceDeviceName = archive.sourceDeviceName,
            )
            Result.success(completedManifest)
        } catch (e: CancellationException) {
            if (manifestCreated) {
                runCatching {
                    manifestRef.update(
                        mapOf(
                            "status" to BackupOperationStatus.INTERRUPTED.wireValue,
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ),
                    ).await()
                    configRef.update(
                        mapOf(
                            "lastBackupStatus" to BackupOperationStatus.INTERRUPTED.wireValue,
                            "lastErrorMessage" to "Backup was interrupted before completion.",
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ),
                    ).await()
                }
            }
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            if (manifestCreated) {
                runCatching {
                    manifestRef.update(
                        mapOf(
                            "status" to BackupOperationStatus.INTERRUPTED.wireValue,
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ),
                    ).await()
                    configRef.update(
                        mapOf(
                            "lastBackupStatus" to BackupOperationStatus.INTERRUPTED.wireValue,
                            "lastErrorMessage" to SecurityValidator.toSafeUiErrorMessage(e, "Backup interrupted.")
                                .take(280),
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ),
                    ).await()
                }
            }
            Result.failure(e)
        }
    }

    suspend fun fetchLatestRestorableManifest(userId: String): Result<CloudBackupManifest?> {
        val path = "users/$userId/backups"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user backup manifest lookup." }

            val configSnap = db.collection("users").document(uid)
                .collection("backupConfig").document("state").get().await()
            val activeId = configSnap.getString("activeBackupId")?.takeIf { it.isNotBlank() }
            if (activeId != null) {
                val activeSnap = db.collection("users").document(uid)
                    .collection("backups").document(activeId).get().await()
                val activeManifest = activeSnap.takeIf { it.exists() }?.toObject(
                    CloudBackupManifest::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                )
                if (activeManifest?.isCompleteAndValid() == true) {
                    return Result.success(activeManifest)
                }
            }

            val allSnap = db.collection("users").document(uid).collection("backups").get().await()
            val latestCompleted = allSnap.documents.mapNotNull { doc ->
                doc.toObject(
                    CloudBackupManifest::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                )
            }
                .filter { it.isCompleteAndValid() }
                .maxByOrNull { it.completedAt?.toDate()?.time ?: it.createdAt?.toDate()?.time ?: 0L }
            Result.success(latestCompleted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    suspend fun downloadAndDecryptBackup(
        userId: String,
        manifest: CloudBackupManifest,
        passphrase: String,
        onProgress: (BackupProgressState) -> Unit,
    ): Result<Pair<BackupArchivePayload, MasterKeyMaterial>> {
        val backupId = manifest.resolvedBackupId
        val path = "users/$userId/backups/$backupId/chunks"
        return try {
            val uid = requireUserId()
            check(uid == userId && manifest.ownerUid == uid) {
                "Unauthorized backup access: account ownership verification failed."
            }
            require(manifest.isCompleteAndValid()) {
                "The selected backup is incomplete or interrupted."
            }

            onProgress(
                BackupProgressState(
                    isRunning = true,
                    isRestore = true,
                    phase = BackupProgressPhase.DECRYPTING,
                    fraction = 0.15f,
                    detail = "Verifying recovery passphrase…",
                ),
            )

            val masterKeyBase64 = withContext(Dispatchers.Default) {
                BackupCryptoEngine.unwrapMasterKey(
                    uid = uid,
                    passphrase = passphrase,
                    wrappedMasterKeyBase64 = manifest.wrappedMasterKeyBase64,
                    kdfSaltBase64 = manifest.kdfSaltBase64,
                    kdfIterations = manifest.kdfIterations,
                ).getOrElse {
                    throw SecurityException("Incorrect recovery passphrase or corrupted key material.")
                }
            }

            onProgress(
                BackupProgressState(
                    isRunning = true,
                    isRestore = true,
                    phase = BackupProgressPhase.DOWNLOADING,
                    fraction = 0.35f,
                    detail = "Downloading ${manifest.expectedChunks} encrypted backup chunk(s)…",
                ),
            )

            val chunksSnap = withTimeout(UPLOAD_TIMEOUT_MS) {
                db.collection("users").document(uid)
                    .collection("backups").document(backupId)
                    .collection("chunks")
                    .get().await()
            }
            val chunks = chunksSnap.documents.mapNotNull { doc ->
                doc.toObject(
                    CloudBackupChunk::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                )
            }

            onProgress(
                BackupProgressState(
                    isRunning = true,
                    isRestore = true,
                    phase = BackupProgressPhase.DECRYPTING,
                    fraction = 0.58f,
                    detail = "Decrypting and verifying integrity checksums…",
                ),
            )

            val archive = withContext(Dispatchers.Default) {
                BackupCryptoEngine.decryptArchive(
                    uid = uid,
                    manifest = manifest,
                    chunks = chunks,
                    masterKeyBase64 = masterKeyBase64,
                ).getOrThrow()
            }

            val keyMaterial = MasterKeyMaterial(
                masterKeyBase64 = masterKeyBase64,
                wrappedMasterKeyBase64 = manifest.wrappedMasterKeyBase64,
                kdfSaltBase64 = manifest.kdfSaltBase64,
                kdfIterations = manifest.kdfIterations,
            )
            Result.success(archive to keyMaterial)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun applyRestoredBackup(
        userId: String,
        archive: BackupArchivePayload,
        e2eeEngine: E2eeCryptoEngine,
        backupPersistence: BackupVaultPersistence,
        existingVault: AppLockVaultConfig,
        onUpdateLocalVault: (AppLockVaultConfig) -> Unit,
        onProgress: (BackupProgressState) -> Unit,
    ): Result<RestoreSummary> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId && archive.ownerUid == uid) {
                "Refusing restore: authenticated account does not match backup owner."
            }

            val existingCkpt = backupPersistence.loadRestoreCheckpoint(uid)
            val resumableCkpt = existingCkpt?.takeIf {
                it.backupId == archive.backupId && !it.isComplete()
            }
            val resumed = resumableCkpt != null
            var checkpoint = resumableCkpt ?: RestoreCheckpoint(
                backupId = archive.backupId,
                ownerUid = uid,
                schemaVersion = archive.schemaVersion,
                totalMessages = archive.messages.size,
                totalConversations = archive.conversations.size,
                startedAtMillis = System.currentTimeMillis(),
                updatedAtMillis = System.currentTimeMillis(),
            )
            backupPersistence.saveRestoreCheckpoint(uid, checkpoint)

            // Step 1: Import all decrypted E2EE message payloads & media keys into E2eeCryptoEngine
            onProgress(
                BackupProgressState(
                    isRunning = true,
                    isRestore = true,
                    phase = BackupProgressPhase.RESTORING,
                    fraction = 0.68f,
                    detail = "Restoring encrypted message payloads and media keys…",
                ),
            )
            val payloadsToImport = linkedMapOf<String, E2eeMessagePayload>()
            var mediaRefCount = 0
            archive.messages.forEach { msg ->
                if (msg.hasMediaReference()) mediaRefCount += 1
                if (!msg.deletedForEveryone && msg.encryptionVersion >= E2eeProtocolConstants.CURRENT_ENCRYPTION_VERSION) {
                    if (msg.payloadDecrypted || !msg.text.isNullOrBlank() || !msg.mediaKeyBase64.isNullOrBlank()) {
                        payloadsToImport[msg.messageId] = E2eeMessagePayload(
                            text = msg.text,
                            replyToPreview = msg.replyToPreview,
                            fileName = msg.fileName,
                            mimeType = msg.mimeType,
                            durationMs = msg.durationMs,
                            mediaKeyBase64 = msg.mediaKeyBase64,
                            mediaSha256Base64 = msg.mediaSha256Base64,
                            thumbKeyBase64 = msg.thumbKeyBase64,
                            thumbSha256Base64 = msg.thumbSha256Base64,
                        )
                    }
                }
            }
            withContext(Dispatchers.Default) {
                e2eeEngine.importRestoredPayloads(payloadsToImport)
            }

            // Merge & persist local restored fallback archive (deduplicated by conversationId + messageId)
            val prevFallback = backupPersistence.loadRestoredArchive(uid)
            val mergedFallback = mergeRestoredArchives(prevFallback, archive)
            backupPersistence.saveRestoredArchive(uid, mergedFallback)

            // Step 2: Reconcile missing conversations in Firestore (without overwriting existing live state)
            var convsRestored = 0
            val restoredConvIds = checkpoint.restoredConversationIds.toMutableSet()
            archive.conversations.forEach { conv ->
                if (conv.conversationId !in restoredConvIds && conv.participants.size == 2 && uid in conv.participants) {
                    val convRef = db.collection("conversations").document(conv.conversationId)
                    val snap = convRef.get().await()
                    if (!snap.exists()) {
                        val sorted = ConversationIdHelper.sortedParticipants(conv.participants[0], conv.participants[1])
                        val peerUid = sorted.first { it != uid }
                        val peerDirExists = runCatching {
                            db.collection("userDirectory").document(peerUid).get().await().exists()
                        }.getOrDefault(false)
                        if (peerDirExists) {
                            runCatching {
                                convRef.set(
                                    buildMap<String, Any> {
                                        put("conversationId", conv.conversationId)
                                        put("participants", sorted)
                                        put("createdBy", uid)
                                        put("unreadCounts", mapOf(sorted[0] to 0L, sorted[1] to 0L))
                                        conv.lastMessage?.take(200)?.let { put("lastMessage", it) }
                                        conv.lastMessageType?.let { put("lastMessageType", it) }
                                        put("createdAt", Timestamp(Date(conv.createdAtMillis.coerceAtMost(System.currentTimeMillis() - 1000L))))
                                        put("updatedAt", FieldValue.serverTimestamp())
                                    },
                                ).await()
                            }
                        }
                    }
                    restoredConvIds.add(conv.conversationId)
                    convsRestored += 1
                }
            }
            checkpoint = checkpoint.copy(
                restoredConversationIds = restoredConvIds,
                updatedAtMillis = System.currentTimeMillis(),
            )
            backupPersistence.saveRestoreCheckpoint(uid, checkpoint)

            // Step 3: Track duplicate-free message restoration
            onProgress(
                BackupProgressState(
                    isRunning = true,
                    isRestore = true,
                    phase = BackupProgressPhase.RESTORING,
                    fraction = 0.82f,
                    detail = "Verifying chronological messages & deduplicating…",
                ),
            )
            val restoredMsgIds = checkpoint.restoredMessageIds.toMutableSet()
            var duplicatesSkipped = 0
            var messagesRestored = 0

            val messagesByConv = archive.messages.groupBy { it.conversationId }
            for ((cid, convMessages) in messagesByConv) {
                val existingIdsInCloud = fetchExistingMessageIdsForConversation(cid, uid)
                for (msg in convMessages) {
                    val msgKey = "$cid:${msg.messageId}"
                    if (msgKey in restoredMsgIds) {
                        duplicatesSkipped += 1
                        continue
                    }
                    if (msg.messageId in existingIdsInCloud) {
                        // Already present in Firestore — skip write to avoid duplicates; decrypted payload already imported above
                        duplicatesSkipped += 1
                    } else if (msg.senderId == uid && !msg.deletedForEveryone) {
                        // Recreate missing own legacy message if absent from Firestore; encrypted E2EE messages
                        // remain safely available from restoredPayloads + local encrypted RestoredArchiveStore
                        if (msg.encryptionVersion < E2eeProtocolConstants.CURRENT_ENCRYPTION_VERSION) {
                            runCatching {
                                recreateLegacyMessageIfMissing(uid, msg)
                            }
                        }
                        messagesRestored += 1
                    } else {
                        messagesRestored += 1
                    }
                    restoredMsgIds.add(msgKey)
                }
                checkpoint = checkpoint.copy(
                    restoredMessageIds = restoredMsgIds,
                    updatedAtMillis = System.currentTimeMillis(),
                )
                backupPersistence.saveRestoreCheckpoint(uid, checkpoint)
            }

            // Step 4: Restore user profile settings, privacy preferences, locked chats & local screen privacy
            onProgress(
                BackupProgressState(
                    isRunning = true,
                    isRestore = true,
                    phase = BackupProgressPhase.RESTORING,
                    fraction = 0.94f,
                    detail = "Restoring profile and privacy preferences…",
                ),
            )
            var settingsRestored = false
            if (!checkpoint.settingsApplied) {
                restoreSettingsToProfileAndDirectory(uid, archive.settings)
                for (lockedCid in archive.settings.lockedConversationIds) {
                    if (SecurityValidator.isValidConversationIdForUser(lockedCid, uid)) {
                        runCatching {
                            val lockRef = db.collection("users").document(uid)
                                .collection("lockedChats").document(lockedCid)
                            if (!lockRef.get().await().exists()) {
                                val convExists = db.collection("conversations").document(lockedCid).get().await().exists()
                                if (convExists) {
                                    lockRef.set(
                                        mapOf(
                                            "conversationId" to lockedCid,
                                            "lockedAt" to FieldValue.serverTimestamp(),
                                        ),
                                    ).await()
                                }
                            }
                        }
                    }
                }
                onUpdateLocalVault(
                    existingVault.copy(
                        screenshotProtectionEnabled = archive.settings.screenshotProtectionEnabled,
                        inactivityTimeoutSeconds = archive.settings.inactivityTimeoutSeconds,
                    ),
                )
                settingsRestored = true
            }

            // Completed — clear restore checkpoint
            backupPersistence.saveRestoreCheckpoint(uid, null)

            Result.success(
                RestoreSummary(
                    backupId = archive.backupId,
                    schemaVersion = archive.schemaVersion,
                    conversationsRestored = convsRestored,
                    messagesRestored = messagesRestored,
                    duplicatesSkipped = duplicatesSkipped,
                    mediaReferencesRestored = mediaRefCount,
                    settingsRestored = settingsRestored,
                    resumedFromCheckpoint = resumed,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val current = backupPersistence.loadRestoreCheckpoint(userId)
            if (current != null) {
                backupPersistence.saveRestoreCheckpoint(
                    userId,
                    current.copy(
                        updatedAtMillis = System.currentTimeMillis(),
                        interruptedReason = SecurityValidator.toSafeUiErrorMessage(e, "Restore was interrupted."),
                    ),
                )
            }
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    private suspend fun fetchExistingMessageIdsForConversation(
        conversationId: String,
        uid: String,
    ): Set<String> {
        val ids = mutableSetOf<String>()
        var cursor: DocumentSnapshot? = null
        val col = db.collection("conversations").document(conversationId).collection("messages")
        while (true) {
            val baseQuery = col.whereArrayContains("participants", uid).limit(200)
            val snap = runCatching {
                (if (cursor != null) baseQuery.startAfter(cursor) else baseQuery).get().await()
            }.getOrNull() ?: break
            if (snap.isEmpty) break
            snap.documents.forEach { ids.add(it.id) }
            if (snap.size() < 200) break
            cursor = snap.documents.lastOrNull() ?: break
        }
        return ids
    }

    private suspend fun recreateLegacyMessageIfMissing(uid: String, msg: BackupMessageRecord) {
        if (msg.participants.size != 2 || uid !in msg.participants) return
        val sorted = ConversationIdHelper.sortedParticipants(msg.participants[0], msg.participants[1])
        val msgRef = db.collection("conversations").document(msg.conversationId)
            .collection("messages").document(msg.messageId)
        val payload = buildMap<String, Any> {
            put("messageId", msg.messageId)
            put("conversationId", msg.conversationId)
            put("senderId", uid)
            put("receiverId", sorted.first { it != uid })
            put("participants", sorted)
            put("messageType", msg.messageType)
            put("status", "sent")
            msg.text?.take(4000)?.let { put("text", it) }
            msg.mediaURL?.let { put("mediaURL", it) }
            msg.audioURL?.let { put("audioURL", it) }
            msg.thumbnailURL?.let { put("thumbnailURL", it) }
            msg.durationMs?.let { put("duration", it) }
            msg.fileName?.let { put("fileName", it) }
            msg.fileSize?.let { put("fileSize", it) }
            msg.mimeType?.let { put("mimeType", it) }
            put("createdAt", Timestamp(Date(msg.createdAtMillis.coerceAtMost(System.currentTimeMillis() - 1000L))))
        }
        msgRef.set(payload).await()
    }

    private suspend fun restoreSettingsToProfileAndDirectory(uid: String, settings: BackupSettingsRecord) {
        val userRef = db.collection("users").document(uid)
        val dirRef = db.collection("userDirectory").document(uid)
        val userSnap = userRef.get().await()
        if (!userSnap.exists()) return

        val privacy = settings.toPrivacySettings()
        val allowOnline = privacy.onlineStatusVisibility == com.example.data.PrivacyVisibility.EVERYONE
        val allowLastSeen = privacy.lastSeenVisibility == com.example.data.PrivacyVisibility.EVERYONE
        val allowPhoto = privacy.profilePhotoVisibility == com.example.data.PrivacyVisibility.EVERYONE
        val validPhoto = settings.profilePhotoURL?.trim()?.takeIf { SecurityValidator.isValidPhotoUrl(it) }
        val cleanName = settings.fullName.trim().take(80)

        val userUpdates = mutableMapOf<String, Any>(
            "lastSeenVisibility" to privacy.lastSeenVisibility.wireValue,
            "onlineStatusVisibility" to privacy.onlineStatusVisibility.wireValue,
            "profilePhotoVisibility" to privacy.profilePhotoVisibility.wireValue,
            "readReceiptsEnabled" to privacy.readReceiptsEnabled,
            "notificationPreviewMode" to privacy.notificationPreviewMode.wireValue,
            "lastSeen" to FieldValue.serverTimestamp(),
        )
        if (cleanName.length >= 2) {
            userUpdates["fullName"] = cleanName
        }
        if (validPhoto != null) {
            userUpdates["profilePhotoURL"] = validPhoto
        }

        val dirUpdates = mutableMapOf<String, Any>(
            "lastSeenVisibility" to privacy.lastSeenVisibility.wireValue,
            "onlineStatusVisibility" to privacy.onlineStatusVisibility.wireValue,
            "profilePhotoVisibility" to privacy.profilePhotoVisibility.wireValue,
            "isOnline" to allowOnline,
            "updatedAt" to FieldValue.serverTimestamp(),
        )
        if (cleanName.length >= 2) {
            dirUpdates["fullName"] = cleanName
            dirUpdates["fullNameLower"] = cleanName.lowercase()
        }
        dirUpdates["lastSeen"] = if (allowLastSeen) FieldValue.serverTimestamp() else FieldValue.delete()
        dirUpdates["profilePhotoURL"] = if (allowPhoto && validPhoto != null) validPhoto else FieldValue.delete()

        db.runBatch { batch ->
            batch.update(userRef, userUpdates)
            batch.update(dirRef, dirUpdates)
        }.await()
    }

    suspend fun deleteAllCloudBackups(userId: String): Result<Unit> {
        val path = "users/$userId/backups"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user backup deletion." }

            val backupsSnap = db.collection("users").document(uid).collection("backups").get().await()
            for (manifestDoc in backupsSnap.documents) {
                val chunksSnap = manifestDoc.reference.collection("chunks").get().await()
                for (chunkGroup in chunksSnap.documents.chunked(400)) {
                    db.runBatch { batch ->
                        chunkGroup.forEach { batch.delete(it.reference) }
                    }.await()
                }
                manifestDoc.reference.delete().await()
            }

            val configRef = db.collection("users").document(uid)
                .collection("backupConfig").document("state")
            runCatching { configRef.delete().await() }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    private suspend fun cleanupSupersededBackups(uid: String, keepBackupId: String) {
        runCatching {
            val allBackups = db.collection("users").document(uid).collection("backups").get().await()
            for (doc in allBackups.documents) {
                if (doc.id == keepBackupId) continue
                val chunksSnap = doc.reference.collection("chunks").get().await()
                for (chunkGroup in chunksSnap.documents.chunked(400)) {
                    db.runBatch { batch ->
                        chunkGroup.forEach { batch.delete(it.reference) }
                    }.await()
                }
                doc.reference.delete().await()
            }
        }
    }

    private fun mergeRestoredArchives(
        previous: BackupArchivePayload?,
        incoming: BackupArchivePayload,
    ): BackupArchivePayload {
        if (previous == null) return incoming
        val convMap = linkedMapOf<String, BackupConversationRecord>()
        previous.conversations.forEach { convMap[it.conversationId] = it }
        incoming.conversations.forEach { convMap[it.conversationId] = it }

        val msgMap = linkedMapOf<String, BackupMessageRecord>()
        previous.messages.forEach { msgMap["${it.conversationId}:${it.messageId}"] = it }
        incoming.messages.forEach { msgMap["${it.conversationId}:${it.messageId}"] = it }

        return incoming.copy(
            conversations = convMap.values.toList(),
            messages = msgMap.values.sortedWith(
                compareBy<BackupMessageRecord> { it.createdAtMillis }
                    .thenByDescending { it.messageId }
            ),
        )
    }

    private fun sanitizedDeviceLabel(): String {
        val raw = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        return raw.replace(Regex("[\\r\\n]+"), " ").take(80).ifEmpty { "Android Device" }
    }

    companion object {
        private const val UPLOAD_TIMEOUT_MS = 30_000L

        fun newBackupId(): String {
            return "bkp_${System.currentTimeMillis()}_${UUID.randomUUID().toString().replace("-", "").take(6)}"
        }
    }
}
