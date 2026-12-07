package com.example.data

import android.content.Context
import android.net.Uri
import android.os.Build
import com.example.R
import com.example.auth.AuthFormValidator
import com.example.backup.AndroidKeyStoreBackupPersistence
import com.example.crypto.AndroidKeyStoreE2eePersistence
import com.example.crypto.E2eeCryptoEngine
import com.example.crypto.E2eeMessagePayload
import com.example.crypto.E2eeProtocolConstants
import com.example.crypto.PublicKeyBundle
import com.example.media.MediaAttachmentManager
import com.example.media.MediaValidator
import com.example.media.RecordedVoiceAttachment
import com.example.media.StagedMediaAttachment
import com.example.security.AppLockVaultStorage
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.storage
import com.google.firebase.storage.storageMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.Date
import java.util.UUID

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

class UsernameAlreadyTakenException : IllegalStateException("That username is already taken.")

data class MessagesPage(
    val messages: List<PrivateMessage>,
    val oldestSnapshot: DocumentSnapshot?,
    val hasMore: Boolean,
)

object ConversationIdHelper {
    fun sortedParticipants(uidA: String, uidB: String): List<String> {
        require(uidA.isNotBlank() && uidB.isNotBlank()) { "Participant UIDs must not be blank." }
        require(uidA != uidB) { "1-to-1 conversations require two distinct users." }
        return if (uidA < uidB) listOf(uidA, uidB) else listOf(uidB, uidA)
    }

    fun deterministicId(uidA: String, uidB: String): String {
        val sorted = sortedParticipants(uidA, uidB)
        return "${sorted[0]}_${sorted[1]}"
    }
}

object MessageIdHelper {
    private const val MAX_MILLIS = 9_999_999_999_999L

    fun generateChronologicalDescendingId(
        nowMillis: Long = System.currentTimeMillis(),
        randomSuffix: String = UUID.randomUUID().toString().replace("-", "").take(8),
    ): String {
        val inverted = (MAX_MILLIS - nowMillis).coerceAtLeast(0L).toString().padStart(13, '0')
        val cleanSuffix = randomSuffix.filter { it.isLetterOrDigit() }.ifEmpty { "0000" }
        return "00_${inverted}_$cleanSuffix"
    }
}

class MessengerRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
    private val storage: FirebaseStorage = Firebase.storage,
) {
    private val sendRateLimiter = MessageSendRateLimiter()

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        check(!uid.isNullOrBlank()) {
            "User must be signed in with Google before accessing Firestore."
        }
        return uid
    }

    fun observeUserProfile(userId: String): Flow<UserProfile?> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Refusing cross-user profile observation." }
        val path = "users/$uid"
        emitAll(
            db.collection("users").document(uid)
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) {
                        null
                    } else {
                        snapshot.toObject(
                            UserProfile::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                        )
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun ensureDirectorySynced(profile: UserProfile): Result<Unit> {
        val dirPath = "userDirectory/${profile.uid}"
        return try {
            val uid = requireUserId()
            check(uid == profile.uid) { "Refusing cross-user directory sync." }
            val privacy = profile.resolvedPrivacySettings
            val allowOnline = privacy.onlineStatusVisibility == PrivacyVisibility.EVERYONE
            val allowLastSeen = privacy.lastSeenVisibility == PrivacyVisibility.EVERYONE
            val allowPhoto = privacy.profilePhotoVisibility == PrivacyVisibility.EVERYONE
            val validPhoto = profile.profilePhotoURL?.takeIf {
                allowPhoto && SecurityValidator.isValidPhotoUrl(it)
            }

            val dirRef = db.collection("userDirectory").document(uid)
            val snap = dirRef.get().await()
            if (!snap.exists()) {
                val payload = buildMap<String, Any> {
                    put("uid", uid)
                    put("username", profile.username)
                    put("fullName", profile.fullName)
                    put("fullNameLower", profile.fullName.trim().lowercase())
                    if (validPhoto != null) put("profilePhotoURL", validPhoto)
                    put("isOnline", allowOnline)
                    if (allowLastSeen) put("lastSeen", FieldValue.serverTimestamp())
                    put("lastSeenVisibility", privacy.lastSeenVisibility.wireValue)
                    put("onlineStatusVisibility", privacy.onlineStatusVisibility.wireValue)
                    put("profilePhotoVisibility", privacy.profilePhotoVisibility.wireValue)
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                dirRef.set(payload).await()
            } else {
                val updates = mutableMapOf<String, Any>(
                    "isOnline" to allowOnline,
                    "lastSeenVisibility" to privacy.lastSeenVisibility.wireValue,
                    "onlineStatusVisibility" to privacy.onlineStatusVisibility.wireValue,
                    "profilePhotoVisibility" to privacy.profilePhotoVisibility.wireValue,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                updates["lastSeen"] = if (allowLastSeen) FieldValue.serverTimestamp() else FieldValue.delete()
                updates["profilePhotoURL"] = validPhoto ?: FieldValue.delete()
                dirRef.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, dirPath)
            Result.failure(e)
        }
    }

    suspend fun registerUserProfile(
        user: FirebaseUser,
        fullName: String,
        rawUsername: String,
    ): Result<Unit> {
        val normalizedUsername = AuthFormValidator.normalizeUsername(rawUsername)
        val trimmedName = fullName.trim()
        val userPath = "users/${user.uid}"
        return try {
            val uid = requireUserId()
            check(uid == user.uid) { "Signed-in user changed; refusing cross-user registration." }

            val nameError = AuthFormValidator.validateFullName(trimmedName)
            require(nameError == null) { nameError ?: "Invalid full name." }

            val usernameError = AuthFormValidator.validateUsername(normalizedUsername)
            require(usernameError == null) { usernameError ?: "Invalid username." }

            val email = (user.email?.trim()?.takeIf { it.length >= 3 } ?: "unknown@example.com").take(160)
            val photoUrl = user.photoUrl?.toString()?.trim()?.takeIf { SecurityValidator.isValidPhotoUrl(it) }

            val usernameRef = db.collection("usernames").document(normalizedUsername)
            val existingReservation = usernameRef.get().await()
            if (existingReservation.exists()) {
                val ownerUid = existingReservation.getString("uid")
                if (ownerUid != uid) {
                    return Result.failure(UsernameAlreadyTakenException())
                }
            }

            val userRef = db.collection("users").document(uid)
            val directoryRef = db.collection("userDirectory").document(uid)

            val userPayload = mapOf(
                "uid" to uid,
                "fullName" to trimmedName.take(80),
                "username" to normalizedUsername,
                "email" to email,
                "profilePhotoURL" to photoUrl,
                "accountStatus" to AccountStatus.ACTIVE.wireValue,
                "lastSeenVisibility" to PrivacyVisibility.EVERYONE.wireValue,
                "onlineStatusVisibility" to PrivacyVisibility.EVERYONE.wireValue,
                "profilePhotoVisibility" to PrivacyVisibility.EVERYONE.wireValue,
                "readReceiptsEnabled" to true,
                "notificationPreviewMode" to NotificationPreviewMode.SHOW_FULL.wireValue,
                "createdAt" to FieldValue.serverTimestamp(),
                "lastSeen" to FieldValue.serverTimestamp(),
            ).filterValues { it != null }

            val usernamePayload = mapOf(
                "uid" to uid,
                "createdAt" to FieldValue.serverTimestamp(),
            )

            val directoryPayload = mapOf(
                "uid" to uid,
                "username" to normalizedUsername,
                "fullName" to trimmedName.take(80),
                "fullNameLower" to trimmedName.take(80).lowercase(),
                "profilePhotoURL" to photoUrl,
                "isOnline" to true,
                "lastSeenVisibility" to PrivacyVisibility.EVERYONE.wireValue,
                "onlineStatusVisibility" to PrivacyVisibility.EVERYONE.wireValue,
                "profilePhotoVisibility" to PrivacyVisibility.EVERYONE.wireValue,
                "lastSeen" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ).filterValues { it != null }

            db.runBatch { batch ->
                batch.set(userRef, userPayload)
                batch.set(usernameRef, usernamePayload)
                batch.set(directoryRef, directoryPayload)
            }.await()

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            handleFirestoreError(e, OperationType.CREATE, userPath)
            if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                e.code == FirebaseFirestoreException.Code.ALREADY_EXISTS
            ) {
                Result.failure(UsernameAlreadyTakenException())
            } else {
                Result.failure(e)
            }
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, userPath)
            Result.failure(e)
        }
    }

    suspend fun updatePresence(
        userId: String,
        isOnline: Boolean,
        privacy: PrivacySettings = PrivacySettings(),
    ): Result<Unit> {
        val dirPath = "userDirectory/$userId"
        return try {
            val uid = auth.currentUser?.uid ?: return Result.success(Unit)
            if (uid != userId) return Result.success(Unit)

            val userRef = db.collection("users").document(uid)
            val dirRef = db.collection("userDirectory").document(uid)

            val allowOnline = privacy.onlineStatusVisibility == PrivacyVisibility.EVERYONE
            val allowLastSeen = privacy.lastSeenVisibility == PrivacyVisibility.EVERYONE

            db.runBatch { batch ->
                batch.update(userRef, mapOf("lastSeen" to FieldValue.serverTimestamp()))
                if (allowOnline || allowLastSeen) {
                    val dirUpdates = mutableMapOf<String, Any>(
                        "isOnline" to (isOnline && allowOnline),
                        "lastSeenVisibility" to privacy.lastSeenVisibility.wireValue,
                        "onlineStatusVisibility" to privacy.onlineStatusVisibility.wireValue,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                    dirUpdates["lastSeen"] = if (allowLastSeen) {
                        FieldValue.serverTimestamp()
                    } else {
                        FieldValue.delete()
                    }
                    batch.update(dirRef, dirUpdates)
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            if (e.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                Result.success(Unit)
            } else {
                handleFirestoreError(e, OperationType.UPDATE, dirPath)
                Result.failure(e)
            }
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, dirPath)
            Result.failure(e)
        }
    }

    suspend fun updatePrivacySettings(
        userId: String,
        settings: PrivacySettings,
        profilePhotoUrl: String?,
        currentlyOnline: Boolean = true,
    ): Result<Unit> {
        val docPath = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user privacy update." }

            val allowOnline = settings.onlineStatusVisibility == PrivacyVisibility.EVERYONE
            val allowLastSeen = settings.lastSeenVisibility == PrivacyVisibility.EVERYONE
            val allowPhoto = settings.profilePhotoVisibility == PrivacyVisibility.EVERYONE
            val validPhoto = profilePhotoUrl?.trim()?.takeIf {
                allowPhoto && SecurityValidator.isValidPhotoUrl(it)
            }

            val userRef = db.collection("users").document(uid)
            val dirRef = db.collection("userDirectory").document(uid)

            val userUpdates = mapOf(
                "lastSeenVisibility" to settings.lastSeenVisibility.wireValue,
                "onlineStatusVisibility" to settings.onlineStatusVisibility.wireValue,
                "profilePhotoVisibility" to settings.profilePhotoVisibility.wireValue,
                "readReceiptsEnabled" to settings.readReceiptsEnabled,
                "notificationPreviewMode" to settings.notificationPreviewMode.wireValue,
                "lastSeen" to FieldValue.serverTimestamp(),
            )
            val directoryUpdates = mutableMapOf<String, Any>(
                "lastSeenVisibility" to settings.lastSeenVisibility.wireValue,
                "onlineStatusVisibility" to settings.onlineStatusVisibility.wireValue,
                "profilePhotoVisibility" to settings.profilePhotoVisibility.wireValue,
                "isOnline" to (allowOnline && currentlyOnline),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            directoryUpdates["lastSeen"] = if (allowLastSeen) FieldValue.serverTimestamp() else FieldValue.delete()
            directoryUpdates["profilePhotoURL"] = validPhoto ?: FieldValue.delete()

            db.runBatch { batch ->
                batch.update(userRef, userUpdates)
                batch.update(dirRef, directoryUpdates)
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateProfile(
        userId: String,
        fullName: String,
        profilePhotoUrl: String?,
        profilePhotoVisibility: PrivacyVisibility = PrivacyVisibility.EVERYONE,
    ): Result<Unit> {
        val docPath = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user profile update." }
            val trimmed = fullName.trim()
            val error = AuthFormValidator.validateFullName(trimmed)
            require(error == null) { error ?: "Invalid full name." }

            val sanitizedPhoto = profilePhotoUrl?.trim()?.takeIf { it.isNotEmpty() }
            if (sanitizedPhoto != null) {
                require(SecurityValidator.isValidPhotoUrl(sanitizedPhoto)) {
                    "Use an https:// image URL or pick an avatar badge."
                }
            }

            val userUpdates = mutableMapOf<String, Any>(
                "fullName" to trimmed.take(80),
                "lastSeen" to FieldValue.serverTimestamp(),
            )
            val directoryUpdates = mutableMapOf<String, Any>(
                "fullName" to trimmed.take(80),
                "fullNameLower" to trimmed.take(80).lowercase(),
                "profilePhotoVisibility" to profilePhotoVisibility.wireValue,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            if (sanitizedPhoto != null) {
                userUpdates["profilePhotoURL"] = sanitizedPhoto
            } else {
                userUpdates["profilePhotoURL"] = FieldValue.delete()
            }
            if (sanitizedPhoto != null && profilePhotoVisibility == PrivacyVisibility.EVERYONE) {
                directoryUpdates["profilePhotoURL"] = sanitizedPhoto
            } else {
                directoryUpdates["profilePhotoURL"] = FieldValue.delete()
            }

            val userRef = db.collection("users").document(uid)
            val dirRef = db.collection("userDirectory").document(uid)
            db.runBatch { batch ->
                batch.update(userRef, userUpdates)
                batch.update(dirRef, directoryUpdates)
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun searchUsers(
        rawQuery: String,
        currentUserId: String,
    ): Result<List<UserDirectoryEntry>> {
        val path = "userDirectory"
        return try {
            val uid = requireUserId()
            check(uid == currentUserId) { "Refusing unauthenticated search." }
            val q = rawQuery.trim().lowercase().removePrefix("@")
            if (q.isEmpty()) {
                return Result.success(emptyList())
            }

            val byUsernameSnapshot = db.collection(path)
                .whereGreaterThanOrEqualTo("username", q)
                .whereLessThanOrEqualTo("username", "$q\uF8FF")
                .limit(20)
                .get()
                .await()

            val byNameSnapshot = db.collection(path)
                .whereGreaterThanOrEqualTo("fullNameLower", q)
                .whereLessThanOrEqualTo("fullNameLower", "$q\uF8FF")
                .limit(20)
                .get()
                .await()

            val merged = linkedMapOf<String, UserDirectoryEntry>()
            val allDocs = byUsernameSnapshot.documents + byNameSnapshot.documents
            for (doc in allDocs) {
                val entry = doc.toObject(
                    UserDirectoryEntry::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                ) ?: continue
                if (entry.uid.isNotBlank() && entry.uid != uid) {
                    merged[entry.uid] = entry
                }
            }

            val sorted = merged.values.sortedWith(
                compareByDescending<UserDirectoryEntry> { it.username == q }
                    .thenBy { it.username }
                    .thenBy { it.fullNameLower }
            )
            Result.success(sorted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    fun observePeerProfile(peerUid: String): Flow<UserDirectoryEntry?> = flow {
        requireUserId()
        if (peerUid.isBlank()) {
            emit(null)
            return@flow
        }
        val path = "userDirectory/$peerUid"
        emitAll(
            db.collection("userDirectory").document(peerUid)
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) {
                        null
                    } else {
                        snapshot.toObject(
                            UserDirectoryEntry::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                        )
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser != null) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    emit(null)
                }
        )
    }

    fun observePeerProfiles(peerUids: List<String>): Flow<Map<String, UserDirectoryEntry>> {
        val uniquePeers = peerUids.filter { it.isNotBlank() }.distinct()
        if (uniquePeers.isEmpty()) return flowOf(emptyMap())
        val flows = uniquePeers.map { peerUid ->
            observePeerProfile(peerUid).map { entry -> peerUid to entry }
        }
        return combine(flows) { pairs ->
            buildMap {
                for ((uid, entry) in pairs) {
                    if (entry != null) put(uid, entry)
                }
            }
        }
    }

    fun observeConversations(userId: String): Flow<List<Conversation>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Refusing cross-user conversation observation." }
        val path = "conversations"
        emitAll(
            db.collection(path)
                .whereArrayContains("participants", uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Conversation::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    ).sortedByDescending {
                        it.lastMessageAt ?: it.updatedAt ?: it.createdAt
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun getOrCreateConversation(
        currentUserId: String,
        peerUserId: String,
    ): Result<Conversation> {
        val uid = try {
            requireUserId()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        if (uid != currentUserId || peerUserId.isBlank() || peerUserId == uid) {
            return Result.failure(IllegalArgumentException("Two distinct authenticated users are required."))
        }

        val participants = ConversationIdHelper.sortedParticipants(uid, peerUserId)
        val conversationId = ConversationIdHelper.deterministicId(uid, peerUserId)
        val docPath = "conversations/$conversationId"
        val convRef = db.collection("conversations").document(conversationId)

        return try {
            val result = withTimeout(OPERATION_TIMEOUT_MILLIS) {
                db.runTransaction { transaction ->
                    val existing = transaction.get(convRef)
                    if (existing.exists()) {
                        existing.toObject(
                            Conversation::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                        ) ?: Conversation(
                            id = conversationId,
                            conversationId = conversationId,
                            participants = participants,
                            createdBy = uid,
                        )
                    } else {
                        val payload = mapOf(
                            "conversationId" to conversationId,
                            "participants" to participants,
                            "createdBy" to uid,
                            "unreadCounts" to mapOf(
                                participants[0] to 0L,
                                participants[1] to 0L,
                            ),
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp(),
                        )
                        transaction.set(convRef, payload)
                        Conversation(
                            id = conversationId,
                            conversationId = conversationId,
                            participants = participants,
                            createdBy = uid,
                            unreadCounts = mapOf(participants[0] to 0L, participants[1] to 0L),
                        )
                    }
                }.await()
            }
            Result.success(result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    fun observeConversation(conversationId: String, currentUserId: String): Flow<Conversation?> = flow {
        val uid = requireUserId()
        check(uid == currentUserId) { "Refusing cross-user conversation observation." }
        val path = "conversations/$conversationId"
        emitAll(
            db.collection("conversations").document(conversationId)
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) null
                    else snapshot.toObject(
                        Conversation::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeLatestMessages(
        conversationId: String,
        currentUserId: String,
        pageSize: Long = MESSAGE_PAGE_SIZE,
    ): Flow<MessagesPage> = flow {
        val uid = requireUserId()
        check(uid == currentUserId) { "Refusing cross-user message observation." }
        val path = "conversations/$conversationId/messages"
        emitAll(
            db.collection("conversations").document(conversationId).collection("messages")
                .whereArrayContains("participants", uid)
                .limit(pageSize)
                .snapshots()
                .map { snapshot ->
                    val docs = snapshot.documents
                    val items = docs.mapNotNull { doc ->
                        doc.toObject(
                            PrivateMessage::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                        )
                    }
                    MessagesPage(
                        messages = items,
                        oldestSnapshot = docs.lastOrNull(),
                        hasMore = docs.size >= pageSize,
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun loadOlderMessages(
        conversationId: String,
        currentUserId: String,
        afterSnapshot: DocumentSnapshot,
        pageSize: Long = MESSAGE_PAGE_SIZE,
    ): Result<MessagesPage> {
        val path = "conversations/$conversationId/messages"
        return try {
            val uid = requireUserId()
            check(uid == currentUserId) { "Refusing cross-user pagination read." }
            val snapshot = db.collection("conversations").document(conversationId).collection("messages")
                .whereArrayContains("participants", uid)
                .startAfter(afterSnapshot)
                .limit(pageSize)
                .get()
                .await()
            val docs = snapshot.documents
            val items = docs.mapNotNull { doc ->
                doc.toObject(
                    PrivateMessage::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                )
            }
            Result.success(
                MessagesPage(
                    messages = items,
                    oldestSnapshot = docs.lastOrNull(),
                    hasMore = docs.size >= pageSize,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun publishPublicKeyBundle(
        bundle: PublicKeyBundle,
        deviceName: String = sanitizedDeviceLabel(),
        deviceType: DeviceType = DeviceType.ANDROID_PHONE,
    ): Result<Unit> {
        val path = "publicKeys/${bundle.uid}/devices/${bundle.deviceId}"
        return try {
            val uid = requireUserId()
            check(uid == bundle.uid) { "Refusing cross-user public key upload." }
            require(bundle.hasCompletePublicMaterial()) { "Public key bundle is incomplete." }
            val cleanDeviceName = deviceName.trim().take(60).ifEmpty { sanitizedDeviceLabel() }
            val devPayload = mapOf(
                "uid" to uid,
                "deviceId" to bundle.deviceId,
                "deviceName" to cleanDeviceName,
                "deviceType" to deviceType.wireValue,
                "keyVersion" to bundle.keyVersion,
                "identityKey" to bundle.identityKey,
                "signingPublicKey" to bundle.signingPublicKey,
                "signedPreKeyId" to bundle.signedPreKeyId,
                "signedPreKeyPublic" to bundle.signedPreKeyPublic,
                "signedPreKeySignature" to bundle.signedPreKeySignature,
                "oneTimePreKeys" to bundle.oneTimePreKeys,
                "revoked" to false,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            val devRef = db.collection("publicKeys").document(uid)
                .collection("devices").document(bundle.deviceId)
            val existingDevSnap = devRef.get().await()
            if (existingDevSnap.exists() && existingDevSnap.getBoolean("revoked") == true) {
                return Result.failure(SecurityException("This device key has been revoked."))
            }
            val primaryRef = db.collection("publicKeys").document(uid)
            val primaryPayload = mapOf(
                "uid" to uid,
                "deviceId" to bundle.deviceId,
                "keyVersion" to bundle.keyVersion,
                "identityKey" to bundle.identityKey,
                "signingPublicKey" to bundle.signingPublicKey,
                "signedPreKeyId" to bundle.signedPreKeyId,
                "signedPreKeyPublic" to bundle.signedPreKeyPublic,
                "signedPreKeySignature" to bundle.signedPreKeySignature,
                "oneTimePreKeys" to bundle.oneTimePreKeys,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            db.runBatch { batch ->
                batch.set(devRef, devPayload)
                batch.set(primaryRef, primaryPayload)
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observeActiveDeviceKeyBundles(targetUid: String): Flow<List<PublicKeyBundle>> = flow {
        requireUserId()
        if (targetUid.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val path = "publicKeys/$targetUid/devices"
        emitAll(
            db.collection("publicKeys").document(targetUid).collection("devices")
                .snapshots()
                .map { snapshot ->
                    val devices = snapshot.documents.mapNotNull { doc ->
                        doc.toObject(
                            PublicKeyBundle::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                        )?.takeIf { it.hasCompletePublicMaterial() }
                    }
                    if (devices.isNotEmpty()) {
                        devices
                    } else {
                        val legacySnap = runCatching {
                            db.collection("publicKeys").document(targetUid).get().await()
                        }.getOrNull()
                        val legacyBundle = legacySnap?.takeIf { it.exists() }?.toObject(
                            PublicKeyBundle::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                        )?.takeIf { it.hasCompletePublicMaterial() }
                        listOfNotNull(legacyBundle)
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser != null) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    emit(emptyList())
                }
        )
    }

    suspend fun fetchActiveDeviceKeyBundles(targetUid: String): Result<List<PublicKeyBundle>> {
        val path = "publicKeys/$targetUid/devices"
        return try {
            requireUserId()
            require(SecurityValidator.isValidId(targetUid)) { "Invalid user UID." }
            val devSnap = db.collection("publicKeys").document(targetUid).collection("devices")
                .get().await()
            val devices = devSnap.documents.mapNotNull { doc ->
                doc.toObject(
                    PublicKeyBundle::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                )?.takeIf { it.hasCompletePublicMaterial() }
            }
            if (devices.isNotEmpty()) {
                return Result.success(devices)
            }
            val legacySnap = db.collection("publicKeys").document(targetUid).get().await()
            val legacy = if (legacySnap.exists()) {
                legacySnap.toObject(
                    PublicKeyBundle::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                )?.takeIf { it.hasCompletePublicMaterial() }
            } else {
                null
            }
            if (legacy != null) {
                Result.success(listOf(legacy))
            } else {
                Result.failure(
                    IllegalStateException(
                        "Contact has not published encryption keys yet. Ask them to open Messenger once to activate end-to-end encryption."
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    fun observePeerPublicKey(peerUid: String): Flow<PublicKeyBundle?> =
        observeActiveDeviceKeyBundles(peerUid).map { it.firstOrNull() }

    suspend fun fetchPeerPublicKey(peerUid: String): Result<PublicKeyBundle> =
        fetchActiveDeviceKeyBundles(peerUid).mapCatching { bundles ->
            bundles.firstOrNull()
                ?: error("Contact has not published encryption keys yet.")
        }

    suspend fun sendTextMessage(
        messageId: String,
        conversationId: String,
        participants: List<String>,
        senderId: String,
        rawText: String,
        e2eeEngine: E2eeCryptoEngine,
        peerPublicKeyBundle: PublicKeyBundle? = null,
        peerPublicKeyBundles: List<PublicKeyBundle> = emptyList(),
        ownPublicKeyBundles: List<PublicKeyBundle> = emptyList(),
        replyTo: ReplyMetadata? = null,
    ): Result<Unit> {
        val path = "conversations/$conversationId/messages/$messageId"
        return try {
            val uid = requireUserId()
            check(uid == senderId) { "Refusing spoofed sender write." }
            require(SecurityValidator.isValidId(messageId)) { "Invalid message identifier." }
            require(participants.size == 2 && uid in participants) {
                "Invalid 1-to-1 conversation participants."
            }
            val sortedParticipants = ConversationIdHelper.sortedParticipants(participants[0], participants[1])
            val expectedConvId = ConversationIdHelper.deterministicId(sortedParticipants[0], sortedParticipants[1])
            require(conversationId == expectedConvId) { "Conversation participant mismatch." }
            check(sendRateLimiter.tryAcquire()) {
                "Sending messages too quickly. Please wait a moment."
            }
            val trimmed = SecurityValidator.sanitizeMessageText(rawText)
            require(trimmed.isNotEmpty() && trimmed.length <= SecurityValidator.MAX_MESSAGE_LENGTH) {
                "Message must be between 1 and 4000 characters."
            }
            val receiverId = sortedParticipants.first { it != uid }
            val recipientBundles = peerPublicKeyBundles.filter { it.hasCompletePublicMaterial() }
                .ifEmpty { listOfNotNull(peerPublicKeyBundle?.takeIf { it.hasCompletePublicMaterial() }) }
                .ifEmpty { fetchActiveDeviceKeyBundles(receiverId).getOrThrow() }
            val ownSiblingBundles = ownPublicKeyBundles.filter { it.hasCompletePublicMaterial() }
                .ifEmpty { fetchActiveDeviceKeyBundles(uid).getOrDefault(emptyList()) }

            val encryptedEnvelope = e2eeEngine.encryptMessageForDevices(
                conversationId = conversationId,
                messageId = messageId,
                senderId = uid,
                receiverId = receiverId,
                targetBundles = recipientBundles + ownSiblingBundles,
                payload = E2eeMessagePayload(
                    text = trimmed,
                    replyToPreview = replyTo?.replyToPreview?.take(MessageManagementHelper.MAX_REPLY_PREVIEW_LENGTH),
                ),
            )

            val convRef = db.collection("conversations").document(conversationId)
            val msgRef = convRef.collection("messages").document(messageId)

            withTimeout(OPERATION_TIMEOUT_MILLIS) {
                db.runTransaction { transaction ->
                    val convSnap = transaction.get(convRef)
                    val existingMsg = transaction.get(msgRef)
                    if (existingMsg.exists()) {
                        return@runTransaction
                    }
                    val existingUnread = (convSnap.get("unreadCounts.$receiverId") as? Number)?.toLong() ?: 0L

                    val msgPayload = buildMap<String, Any> {
                        put("messageId", messageId)
                        put("conversationId", conversationId)
                        put("senderId", uid)
                        put("receiverId", receiverId)
                        put("participants", sortedParticipants)
                        put("messageType", MessageType.TEXT.wireValue)
                        put("encryptionVersion", E2eeProtocolConstants.CURRENT_ENCRYPTION_VERSION)
                        put("ciphertext", encryptedEnvelope.ciphertext)
                        put("senderSelfEnvelope", encryptedEnvelope.senderSelfEnvelope)
                        put("e2eeHeader", encryptedEnvelope.header.toFirestoreMap())
                        if (encryptedEnvelope.deviceEnvelopes.isNotEmpty()) {
                            put("deviceEnvelopes", encryptedEnvelope.toFirestoreDeviceEnvelopesMap())
                        }
                        put("status", MessageStatus.SENT.wireValue)
                        put("createdAt", FieldValue.serverTimestamp())
                        if (replyTo != null && replyTo.replyToMessageId != messageId) {
                            put("replyToMessageId", replyTo.replyToMessageId)
                            put("replyToSenderId", replyTo.replyToSenderId)
                            put("replyToMessageType", replyTo.replyToMessageType)
                        }
                    }
                    transaction.set(msgRef, msgPayload)

                    transaction.update(
                        convRef,
                        mapOf(
                            "lastMessage" to E2eeProtocolConstants.ENCRYPTED_PREVIEW_PLACEHOLDER,
                            "lastMessageType" to MessageType.TEXT.wireValue,
                            "lastMessageSenderId" to uid,
                            "lastMessageAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp(),
                            "unreadCounts" to mapOf(
                                uid to 0L,
                                receiverId to existingUnread + 1L,
                            ),
                        ),
                    )
                }.await()
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    data class UploadedEncryptedMediaArtifacts(
        val mediaUrl: String,
        val mediaKeyBase64: String,
        val mediaSha256Base64: String,
        val encryptedMediaSizeBytes: Long,
        val thumbnailUrl: String? = null,
        val thumbKeyBase64: String? = null,
        val thumbSha256Base64: String? = null,
    )

    suspend fun sendMediaMessage(
        appContext: Context,
        conversationId: String,
        participants: List<String>,
        senderId: String,
        staged: StagedMediaAttachment,
        captionText: String?,
        e2eeEngine: E2eeCryptoEngine,
        peerPublicKeyBundle: PublicKeyBundle? = null,
        peerPublicKeyBundles: List<PublicKeyBundle> = emptyList(),
        ownPublicKeyBundles: List<PublicKeyBundle> = emptyList(),
        replyTo: ReplyMetadata? = null,
        existingArtifacts: UploadedEncryptedMediaArtifacts? = null,
        onUploadedArtifacts: (UploadedEncryptedMediaArtifacts) -> Unit = {},
        onProgress: (Float) -> Unit = {},
    ): Result<Unit> {
        val path = "conversations/$conversationId/messages/${staged.messageId}"
        val encDir = File(appContext.cacheDir, "e2ee_upload_enc")
        val tempEncThumb = File(encDir, "${staged.messageId}_thumb.enc")
        val tempEncMedia = File(encDir, "${staged.messageId}_media.enc")
        return try {
            val uid = requireUserId()
            check(uid == senderId) { "Refusing spoofed sender media upload." }
            require(SecurityValidator.isValidId(staged.messageId)) { "Invalid message identifier." }
            require(participants.size == 2 && uid in participants) {
                "Invalid 1-to-1 conversation participants."
            }
            val sortedParticipants = ConversationIdHelper.sortedParticipants(participants[0], participants[1])
            val expectedConvId = ConversationIdHelper.deterministicId(sortedParticipants[0], sortedParticipants[1])
            require(conversationId == expectedConvId) { "Conversation participant mismatch." }
            require(staged.messageType == MessageType.IMAGE || staged.messageType == MessageType.VIDEO) {
                "Only image or video attachments are supported."
            }
            check(sendRateLimiter.tryAcquire()) {
                "Sending attachments too quickly. Please wait a moment."
            }
            val trimmedCaption = captionText?.let { SecurityValidator.sanitizeMessageText(it) }?.takeIf { it.isNotEmpty() }
            if (trimmedCaption != null) {
                require(trimmedCaption.length <= SecurityValidator.MAX_MESSAGE_LENGTH) {
                    "Caption cannot exceed 4000 characters."
                }
            }

            val receiverId = sortedParticipants.first { it != uid }
            val recipientBundles = peerPublicKeyBundles.filter { it.hasCompletePublicMaterial() }
                .ifEmpty { listOfNotNull(peerPublicKeyBundle?.takeIf { it.hasCompletePublicMaterial() }) }
                .ifEmpty { fetchActiveDeviceKeyBundles(receiverId).getOrThrow() }
            val ownSiblingBundles = ownPublicKeyBundles.filter { it.hasCompletePublicMaterial() }
                .ifEmpty { fetchActiveDeviceKeyBundles(uid).getOrDefault(emptyList()) }

            val artifacts: UploadedEncryptedMediaArtifacts = if (existingArtifacts != null) {
                existingArtifacts
            } else {
                var resolvedThumbUrl: String? = null
                var thumbKey: String? = null
                var thumbSha: String? = null

                val localThumb = staged.localThumbnailFile
                if (localThumb != null && localThumb.exists()) {
                    val encThumb = withContext(Dispatchers.IO) {
                        e2eeEngine.encryptMediaFile(
                            sourceFile = localThumb,
                            destEncryptedFile = tempEncThumb,
                            conversationId = conversationId,
                            messageId = staged.messageId,
                            kind = "thumb",
                        ).getOrThrow()
                    }
                    val thumbRef = storage.reference
                        .child("conversations/$conversationId/encrypted/${staged.messageId}_thumb.enc")
                    val thumbMeta = storageMetadata {
                        contentType = ENCRYPTED_BLOB_MIME
                        setCustomMetadata("senderId", uid)
                    }
                    resolvedThumbUrl = uploadFileWithProgress(
                        ref = thumbRef,
                        fileUri = Uri.fromFile(encThumb.encryptedFile),
                        metadata = thumbMeta,
                    ) { frac -> onProgress(frac * 0.15f) }
                    thumbKey = encThumb.keyBase64
                    thumbSha = encThumb.sha256Base64
                    // Seed decrypted cache with our own thumb so chat list needs zero network decrypt
                    cacheLocalDecryptedFile(appContext, staged.messageId, "thumb", ".jpg", localThumb)
                }

                val encMedia = withContext(Dispatchers.IO) {
                    e2eeEngine.encryptMediaFile(
                        sourceFile = staged.localMediaFile,
                        destEncryptedFile = tempEncMedia,
                        conversationId = conversationId,
                        messageId = staged.messageId,
                        kind = "media",
                    ).getOrThrow()
                }
                val mediaRef = storage.reference
                    .child("conversations/$conversationId/encrypted/${staged.messageId}_media.enc")
                val mediaMeta = storageMetadata {
                    contentType = ENCRYPTED_BLOB_MIME
                    setCustomMetadata("senderId", uid)
                }
                val resolvedMediaUrl = uploadFileWithProgress(
                    ref = mediaRef,
                    fileUri = Uri.fromFile(encMedia.encryptedFile),
                    metadata = mediaMeta,
                ) { frac ->
                    val base = if (localThumb != null) 0.15f else 0f
                    onProgress(base + frac * (0.95f - base))
                }
                val mediaExt = extensionForMime(staged.mimeType, if (staged.messageType == MessageType.VIDEO) ".mp4" else ".jpg")
                cacheLocalDecryptedFile(appContext, staged.messageId, "media", mediaExt, staged.localMediaFile)

                UploadedEncryptedMediaArtifacts(
                    mediaUrl = resolvedMediaUrl,
                    mediaKeyBase64 = encMedia.keyBase64,
                    mediaSha256Base64 = encMedia.sha256Base64,
                    encryptedMediaSizeBytes = encMedia.encryptedSizeBytes,
                    thumbnailUrl = resolvedThumbUrl,
                    thumbKeyBase64 = thumbKey,
                    thumbSha256Base64 = thumbSha,
                )
            }

            require(SecurityValidator.isValidFirebaseStorageDownloadUrl(artifacts.mediaUrl)) {
                "Uploaded media URL failed verification."
            }
            if (!artifacts.thumbnailUrl.isNullOrBlank()) {
                require(SecurityValidator.isValidFirebaseStorageDownloadUrl(artifacts.thumbnailUrl)) {
                    "Uploaded thumbnail URL failed verification."
                }
            }

            onUploadedArtifacts(artifacts)
            onProgress(0.98f)

            val encryptedEnvelope = e2eeEngine.encryptMessageForDevices(
                conversationId = conversationId,
                messageId = staged.messageId,
                senderId = uid,
                receiverId = receiverId,
                targetBundles = recipientBundles + ownSiblingBundles,
                payload = E2eeMessagePayload(
                    text = trimmedCaption,
                    replyToPreview = replyTo?.replyToPreview?.take(MessageManagementHelper.MAX_REPLY_PREVIEW_LENGTH),
                    fileName = staged.safeFileName,
                    mimeType = staged.mimeType,
                    durationMs = if (staged.messageType == MessageType.VIDEO) staged.durationMs else null,
                    mediaKeyBase64 = artifacts.mediaKeyBase64,
                    mediaSha256Base64 = artifacts.mediaSha256Base64,
                    thumbKeyBase64 = artifacts.thumbKeyBase64,
                    thumbSha256Base64 = artifacts.thumbSha256Base64,
                ),
            )

            val convRef = db.collection("conversations").document(conversationId)
            val msgRef = convRef.collection("messages").document(staged.messageId)

            withTimeout(OPERATION_TIMEOUT_MILLIS) {
                db.runTransaction { transaction ->
                    val convSnap = transaction.get(convRef)
                    val existingMsg = transaction.get(msgRef)
                    if (existingMsg.exists()) {
                        return@runTransaction
                    }
                    val existingUnread = (convSnap.get("unreadCounts.$receiverId") as? Number)?.toLong() ?: 0L

                    val msgPayload = buildMap<String, Any> {
                        put("messageId", staged.messageId)
                        put("conversationId", conversationId)
                        put("senderId", uid)
                        put("receiverId", receiverId)
                        put("participants", sortedParticipants)
                        put("messageType", staged.messageType.wireValue)
                        put("encryptionVersion", E2eeProtocolConstants.CURRENT_ENCRYPTION_VERSION)
                        put("ciphertext", encryptedEnvelope.ciphertext)
                        put("senderSelfEnvelope", encryptedEnvelope.senderSelfEnvelope)
                        put("e2eeHeader", encryptedEnvelope.header.toFirestoreMap())
                        if (encryptedEnvelope.deviceEnvelopes.isNotEmpty()) {
                            put("deviceEnvelopes", encryptedEnvelope.toFirestoreDeviceEnvelopesMap())
                        }
                        put("mediaURL", artifacts.mediaUrl)
                        if (!artifacts.thumbnailUrl.isNullOrBlank()) {
                            put("thumbnailURL", artifacts.thumbnailUrl)
                        }
                        if (staged.messageType == MessageType.VIDEO) {
                            put("duration", staged.durationMs)
                        }
                        put("fileSize", artifacts.encryptedMediaSizeBytes)
                        put("mimeType", ENCRYPTED_BLOB_MIME)
                        put("status", MessageStatus.SENT.wireValue)
                        put("createdAt", FieldValue.serverTimestamp())
                        if (replyTo != null && replyTo.replyToMessageId != staged.messageId) {
                            put("replyToMessageId", replyTo.replyToMessageId)
                            put("replyToSenderId", replyTo.replyToSenderId)
                            put("replyToMessageType", replyTo.replyToMessageType)
                        }
                    }
                    transaction.set(msgRef, msgPayload)

                    transaction.update(
                        convRef,
                        mapOf(
                            "lastMessage" to E2eeProtocolConstants.ENCRYPTED_PREVIEW_PLACEHOLDER,
                            "lastMessageType" to staged.messageType.wireValue,
                            "lastMessageSenderId" to uid,
                            "lastMessageAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp(),
                            "unreadCounts" to mapOf(
                                uid to 0L,
                                receiverId to existingUnread + 1L,
                            ),
                        ),
                    )
                }.await()
            }

            onProgress(1f)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: StorageException) {
            val friendly = when (e.errorCode) {
                StorageException.ERROR_NOT_AUTHORIZED ->
                    "Media upload unauthorized. Ensure Firebase Storage rules (/storage.rules) are deployed."
                StorageException.ERROR_BUCKET_NOT_FOUND,
                StorageException.ERROR_PROJECT_NOT_FOUND,
                -> "Firebase Storage is not yet enabled for this project. Enable Storage in Firebase Console."
                else -> SecurityValidator.toSafeUiErrorMessage(e, "Media upload failed.")
            }
            Result.failure(IllegalStateException(friendly, e))
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        } finally {
            runCatching { tempEncThumb.delete() }
            runCatching { tempEncMedia.delete() }
        }
    }

    suspend fun sendVoiceMessage(
        appContext: Context,
        conversationId: String,
        participants: List<String>,
        senderId: String,
        voice: RecordedVoiceAttachment,
        e2eeEngine: E2eeCryptoEngine,
        peerPublicKeyBundle: PublicKeyBundle? = null,
        peerPublicKeyBundles: List<PublicKeyBundle> = emptyList(),
        ownPublicKeyBundles: List<PublicKeyBundle> = emptyList(),
        replyTo: ReplyMetadata? = null,
        existingArtifacts: UploadedEncryptedMediaArtifacts? = null,
        onUploadedArtifacts: (UploadedEncryptedMediaArtifacts) -> Unit = {},
        onProgress: (Float) -> Unit = {},
    ): Result<Unit> {
        val path = "conversations/$conversationId/messages/${voice.messageId}"
        val encDir = File(appContext.cacheDir, "e2ee_upload_enc")
        val tempEncVoice = File(encDir, "${voice.messageId}_voice.enc")
        return try {
            val uid = requireUserId()
            check(uid == senderId) { "Refusing spoofed sender voice upload." }
            require(SecurityValidator.isValidId(voice.messageId)) { "Invalid message identifier." }
            require(participants.size == 2 && uid in participants) {
                "Invalid 1-to-1 conversation participants."
            }
            val sortedParticipants = ConversationIdHelper.sortedParticipants(participants[0], participants[1])
            val expectedConvId = ConversationIdHelper.deterministicId(sortedParticipants[0], sortedParticipants[1])
            require(conversationId == expectedConvId) { "Conversation participant mismatch." }
            require(voice.durationMs in 1L..MediaValidator.MAX_VOICE_DURATION_MS) {
                "Voice message duration must be between 1 ms and 5 minutes."
            }
            require(voice.fileSize in 1L..MediaValidator.MAX_VOICE_BYTES) {
                "Voice file exceeds the 20 MB limit."
            }
            require(voice.mimeType in MediaValidator.SUPPORTED_VOICE_MIMES) {
                "Unsupported voice audio MIME type: ${voice.mimeType}"
            }
            check(sendRateLimiter.tryAcquire()) {
                "Sending voice messages too quickly. Please wait a moment."
            }

            val receiverId = sortedParticipants.first { it != uid }
            val recipientBundles = peerPublicKeyBundles.filter { it.hasCompletePublicMaterial() }
                .ifEmpty { listOfNotNull(peerPublicKeyBundle?.takeIf { it.hasCompletePublicMaterial() }) }
                .ifEmpty { fetchActiveDeviceKeyBundles(receiverId).getOrThrow() }
            val ownSiblingBundles = ownPublicKeyBundles.filter { it.hasCompletePublicMaterial() }
                .ifEmpty { fetchActiveDeviceKeyBundles(uid).getOrDefault(emptyList()) }

            val artifacts: UploadedEncryptedMediaArtifacts = if (existingArtifacts != null) {
                existingArtifacts
            } else {
                require(voice.localAudioFile.exists() && voice.localAudioFile.length() > 0L) {
                    "Recorded voice file is missing or empty."
                }
                val encVoice = withContext(Dispatchers.IO) {
                    e2eeEngine.encryptMediaFile(
                        sourceFile = voice.localAudioFile,
                        destEncryptedFile = tempEncVoice,
                        conversationId = conversationId,
                        messageId = voice.messageId,
                        kind = "voice",
                    ).getOrThrow()
                }
                val voiceRef = storage.reference
                    .child("conversations/$conversationId/encrypted/${voice.messageId}_voice.enc")
                val voiceMeta = storageMetadata {
                    contentType = ENCRYPTED_BLOB_MIME
                    setCustomMetadata("senderId", uid)
                }
                val resolvedAudioUrl = uploadFileWithProgress(
                    ref = voiceRef,
                    fileUri = Uri.fromFile(encVoice.encryptedFile),
                    metadata = voiceMeta,
                ) { frac -> onProgress(frac * 0.94f) }

                val voiceExt = extensionForMime(voice.mimeType, ".m4a")
                cacheLocalDecryptedFile(appContext, voice.messageId, "voice", voiceExt, voice.localAudioFile)

                UploadedEncryptedMediaArtifacts(
                    mediaUrl = resolvedAudioUrl,
                    mediaKeyBase64 = encVoice.keyBase64,
                    mediaSha256Base64 = encVoice.sha256Base64,
                    encryptedMediaSizeBytes = encVoice.encryptedSizeBytes,
                )
            }

            require(SecurityValidator.isValidFirebaseStorageDownloadUrl(artifacts.mediaUrl)) {
                "Uploaded voice audio URL failed verification."
            }

            onUploadedArtifacts(artifacts)
            onProgress(0.98f)

            val encryptedEnvelope = e2eeEngine.encryptMessageForDevices(
                conversationId = conversationId,
                messageId = voice.messageId,
                senderId = uid,
                receiverId = receiverId,
                targetBundles = recipientBundles + ownSiblingBundles,
                payload = E2eeMessagePayload(
                    replyToPreview = replyTo?.replyToPreview?.take(MessageManagementHelper.MAX_REPLY_PREVIEW_LENGTH),
                    fileName = voice.safeFileName,
                    mimeType = voice.mimeType,
                    durationMs = voice.durationMs,
                    mediaKeyBase64 = artifacts.mediaKeyBase64,
                    mediaSha256Base64 = artifacts.mediaSha256Base64,
                ),
            )

            val convRef = db.collection("conversations").document(conversationId)
            val msgRef = convRef.collection("messages").document(voice.messageId)

            withTimeout(OPERATION_TIMEOUT_MILLIS) {
                db.runTransaction { transaction ->
                    val convSnap = transaction.get(convRef)
                    val existingMsg = transaction.get(msgRef)
                    if (existingMsg.exists()) {
                        return@runTransaction
                    }
                    val existingUnread = (convSnap.get("unreadCounts.$receiverId") as? Number)?.toLong() ?: 0L

                    val msgPayload = buildMap<String, Any> {
                        put("messageId", voice.messageId)
                        put("conversationId", conversationId)
                        put("senderId", uid)
                        put("receiverId", receiverId)
                        put("participants", sortedParticipants)
                        put("messageType", MessageType.VOICE.wireValue)
                        put("encryptionVersion", E2eeProtocolConstants.CURRENT_ENCRYPTION_VERSION)
                        put("ciphertext", encryptedEnvelope.ciphertext)
                        put("senderSelfEnvelope", encryptedEnvelope.senderSelfEnvelope)
                        put("e2eeHeader", encryptedEnvelope.header.toFirestoreMap())
                        if (encryptedEnvelope.deviceEnvelopes.isNotEmpty()) {
                            put("deviceEnvelopes", encryptedEnvelope.toFirestoreDeviceEnvelopesMap())
                        }
                        put("audioURL", artifacts.mediaUrl)
                        put("duration", voice.durationMs)
                        put("fileSize", artifacts.encryptedMediaSizeBytes)
                        put("mimeType", ENCRYPTED_BLOB_MIME)
                        put("status", MessageStatus.SENT.wireValue)
                        put("createdAt", FieldValue.serverTimestamp())
                        if (replyTo != null && replyTo.replyToMessageId != voice.messageId) {
                            put("replyToMessageId", replyTo.replyToMessageId)
                            put("replyToSenderId", replyTo.replyToSenderId)
                            put("replyToMessageType", replyTo.replyToMessageType)
                        }
                    }
                    transaction.set(msgRef, msgPayload)

                    transaction.update(
                        convRef,
                        mapOf(
                            "lastMessage" to E2eeProtocolConstants.ENCRYPTED_PREVIEW_PLACEHOLDER,
                            "lastMessageType" to MessageType.VOICE.wireValue,
                            "lastMessageSenderId" to uid,
                            "lastMessageAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp(),
                            "unreadCounts" to mapOf(
                                uid to 0L,
                                receiverId to existingUnread + 1L,
                            ),
                        ),
                    )
                }.await()
            }

            onProgress(1f)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: StorageException) {
            val friendly = when (e.errorCode) {
                StorageException.ERROR_NOT_AUTHORIZED ->
                    "Voice upload unauthorized. Ensure Firebase Storage rules (/storage.rules) are deployed."
                StorageException.ERROR_BUCKET_NOT_FOUND,
                StorageException.ERROR_PROJECT_NOT_FOUND,
                -> "Firebase Storage is not yet enabled for this project. Enable Storage in Firebase Console."
                else -> SecurityValidator.toSafeUiErrorMessage(e, "Voice upload failed.")
            }
            Result.failure(IllegalStateException(friendly, e))
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        } finally {
            runCatching { tempEncVoice.delete() }
        }
    }

    suspend fun downloadAndDecryptMediaFile(
        appContext: Context,
        e2eeEngine: E2eeCryptoEngine,
        conversationId: String,
        messageId: String,
        kind: String,
        remoteUrl: String,
        keyBase64: String,
        sha256Base64: String?,
        mimeType: String?,
    ): Result<File> {
        val ext = extensionForMime(
            mimeType,
            defaultExt = when (kind) {
                "voice" -> ".m4a"
                "thumb" -> ".jpg"
                else -> if (mimeType?.startsWith("video/") == true) ".mp4" else ".jpg"
            },
        )
        val decryptedDir = File(appContext.cacheDir, "e2ee_decrypted_media").apply { mkdirs() }
        val destPlainFile = File(decryptedDir, "${messageId}_${kind}$ext")
        if (destPlainFile.exists() && destPlainFile.length() > 0L) {
            return Result.success(destPlainFile)
        }
        val tempEncFile = File(decryptedDir, "${messageId}_${kind}.enc.dl")
        return try {
            requireUserId()
            require(SecurityValidator.isValidFirebaseStorageDownloadUrl(remoteUrl)) {
                "Refusing download from untrusted media URL."
            }
            storage.getReferenceFromUrl(remoteUrl).getFile(tempEncFile).await()
            withContext(Dispatchers.IO) {
                e2eeEngine.decryptMediaFile(
                    encryptedFile = tempEncFile,
                    destPlainFile = destPlainFile,
                    keyBase64 = keyBase64,
                    expectedSha256Base64 = sha256Base64,
                    conversationId = conversationId,
                    messageId = messageId,
                    kind = kind,
                ).getOrThrow()
            }
            Result.success(destPlainFile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            runCatching { tempEncFile.delete() }
        }
    }

    private fun cacheLocalDecryptedFile(
        appContext: Context,
        messageId: String,
        kind: String,
        ext: String,
        sourceFile: File,
    ) {
        runCatching {
            val decryptedDir = File(appContext.cacheDir, "e2ee_decrypted_media").apply { mkdirs() }
            val target = File(decryptedDir, "${messageId}_${kind}$ext")
            if (!target.exists() || target.length() <= 0L) {
                sourceFile.copyTo(target, overwrite = true)
            }
        }
    }

    private fun extensionForMime(mimeType: String?, defaultExt: String): String {
        return when (mimeType?.lowercase()) {
            "image/png" -> ".png"
            "image/webp" -> ".webp"
            "image/jpeg", "image/jpg" -> ".jpg"
            "video/mp4" -> ".mp4"
            "video/webm" -> ".webm"
            "audio/mp4", "audio/m4a" -> ".m4a"
            "audio/aac" -> ".aac"
            "audio/ogg" -> ".ogg"
            "audio/3gpp" -> ".3gp"
            "audio/webm" -> ".webm"
            else -> defaultExt
        }
    }

    private suspend fun uploadFileWithProgress(
        ref: com.google.firebase.storage.StorageReference,
        fileUri: Uri,
        metadata: com.google.firebase.storage.StorageMetadata,
        onProgress: (Float) -> Unit,
    ): String {
        val task = ref.putFile(fileUri, metadata)
        task.addOnProgressListener { snapshot ->
            val total = snapshot.totalByteCount
            if (total > 0L) {
                onProgress((snapshot.bytesTransferred.toFloat() / total.toFloat()).coerceIn(0f, 1f))
            }
        }
        task.await()
        return ref.downloadUrl.await().toString()
    }

    suspend fun acknowledgeDeliveredForConversation(
        conversationId: String,
        currentUserId: String,
    ): Result<Unit> {
        val path = "conversations/$conversationId/messages"
        return try {
            val uid = requireUserId()
            if (uid != currentUserId) return Result.success(Unit)

            val snapshot = db.collection("conversations").document(conversationId).collection("messages")
                .whereArrayContains("participants", uid)
                .limit(MESSAGE_PAGE_SIZE)
                .get()
                .await()

            val toDeliver = snapshot.documents.filter { doc ->
                doc.getString("receiverId") == uid &&
                    doc.getString("status") == MessageStatus.SENT.wireValue &&
                    doc.getBoolean("deletedForEveryone") != true
            }
            if (toDeliver.isEmpty()) return Result.success(Unit)

            db.runBatch { batch ->
                for (doc in toDeliver) {
                    batch.update(
                        doc.reference,
                        mapOf(
                            "status" to MessageStatus.DELIVERED.wireValue,
                            "deliveredAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun acknowledgeSeenMessages(
        conversationId: String,
        currentUserId: String,
        messages: List<PrivateMessage>,
        readReceiptsEnabled: Boolean = true,
    ): Result<Unit> {
        if (!readReceiptsEnabled) return Result.success(Unit)
        val path = "conversations/$conversationId/messages"
        return try {
            val uid = requireUserId()
            check(uid == currentUserId) { "Refusing cross-user read receipt." }

            val toMarkSeen = messages.filter { msg ->
                msg.receiverId == uid &&
                    !msg.deletedForEveryone &&
                    (msg.resolvedStatus == MessageStatus.SENT || msg.resolvedStatus == MessageStatus.DELIVERED) &&
                    msg.resolvedId.isNotBlank()
            }
            if (toMarkSeen.isEmpty()) return Result.success(Unit)

            val msgsRef = db.collection("conversations").document(conversationId).collection("messages")
            for (chunk in toMarkSeen.chunked(400)) {
                db.runBatch { batch ->
                    for (msg in chunk) {
                        val updates = mutableMapOf<String, Any>(
                            "status" to MessageStatus.SEEN.wireValue,
                            "seenAt" to FieldValue.serverTimestamp(),
                        )
                        if (msg.deliveredAt == null) {
                            updates["deliveredAt"] = FieldValue.serverTimestamp()
                        }
                        batch.update(msgsRef.document(msg.resolvedId), updates)
                    }
                }.await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun markConversationRead(
        conversationId: String,
        currentUserId: String,
    ): Result<Unit> {
        val path = "conversations/$conversationId"
        return try {
            val uid = requireUserId()
            check(uid == currentUserId) { "Refusing cross-user read receipt." }
            val convRef = db.collection("conversations").document(conversationId)
            db.runTransaction { transaction ->
                val snap = transaction.get(convRef)
                if (!snap.exists()) return@runTransaction
                val rawCounts = snap.get("unreadCounts") as? Map<*, *> ?: emptyMap<Any, Any>()
                val currentUnread = (rawCounts[uid] as? Number)?.toLong() ?: 0L
                if (currentUnread > 0L) {
                    val participants = (snap.get("participants") as? List<*>)
                        ?.mapNotNull { it as? String }
                        ?: return@runTransaction
                    val updatedCounts = buildMap {
                        for (participant in participants) {
                            put(
                                participant,
                                if (participant == uid) 0L else ((rawCounts[participant] as? Number)?.toLong() ?: 0L),
                            )
                        }
                    }
                    transaction.update(
                        convRef,
                        mapOf(
                            "unreadCounts" to updatedCounts,
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteMessagesForMe(
        conversationId: String,
        currentUserId: String,
        messageIds: List<String>,
    ): Result<Unit> {
        val cleanIds = messageIds.filter { it.isNotBlank() }.distinct()
        if (cleanIds.isEmpty()) return Result.success(Unit)
        val path = "conversations/$conversationId/messages"
        return try {
            val uid = requireUserId()
            check(uid == currentUserId) { "Refusing cross-user message hide." }

            val msgsRef = db.collection("conversations").document(conversationId).collection("messages")
            for (chunk in cleanIds.chunked(400)) {
                db.runBatch { batch ->
                    for (id in chunk) {
                        batch.update(
                            msgsRef.document(id),
                            mapOf("deletedFor" to FieldValue.arrayUnion(uid)),
                        )
                    }
                }.await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteMessageForEveryone(
        conversationId: String,
        currentUserId: String,
        messageId: String,
    ): Result<Unit> {
        val path = "conversations/$conversationId/messages/$messageId"
        return try {
            val uid = requireUserId()
            check(uid == currentUserId) { "Refusing cross-user delete." }

            val convRef = db.collection("conversations").document(conversationId)
            val msgRef = convRef.collection("messages").document(messageId)

            withTimeout(OPERATION_TIMEOUT_MILLIS) {
                db.runTransaction { transaction ->
                    val msgSnap = transaction.get(msgRef)
                    val convSnap = transaction.get(convRef)
                    if (!msgSnap.exists()) {
                        throw IllegalStateException("Message could not be found.")
                    }
                    if (msgSnap.getString("senderId") != uid) {
                        throw SecurityException("Only the original sender can delete this message for everyone.")
                    }
                    if (msgSnap.getBoolean("deletedForEveryone") == true) {
                        return@runTransaction
                    }
                    val createdAt = msgSnap.getTimestamp("createdAt")
                    if (createdAt != null) {
                        val ageMs = System.currentTimeMillis() - createdAt.toDate().time
                        if (ageMs > MessageManagementHelper.DELETE_FOR_EVERYONE_WINDOW_MS) {
                            throw IllegalStateException("Messages can only be deleted for everyone within 15 minutes.")
                        }
                    }

                    transaction.update(
                        msgRef,
                        mapOf(
                            "deletedForEveryone" to true,
                            "deletedAt" to FieldValue.serverTimestamp(),
                            "text" to FieldValue.delete(),
                            "mediaURL" to FieldValue.delete(),
                            "audioURL" to FieldValue.delete(),
                            "thumbnailURL" to FieldValue.delete(),
                            "fileName" to FieldValue.delete(),
                            "fileSize" to FieldValue.delete(),
                            "mimeType" to FieldValue.delete(),
                            "duration" to FieldValue.delete(),
                            "replyToMessageId" to FieldValue.delete(),
                            "replyToSenderId" to FieldValue.delete(),
                            "replyToMessageType" to FieldValue.delete(),
                            "replyToPreview" to FieldValue.delete(),
                            "ciphertext" to FieldValue.delete(),
                            "senderSelfEnvelope" to FieldValue.delete(),
                            "e2eeHeader" to FieldValue.delete(),
                            "deviceEnvelopes" to FieldValue.delete(),
                        ),
                    )

                    if (convSnap.exists()) {
                        val convLastAt = convSnap.getTimestamp("lastMessageAt")
                        val convLastSender = convSnap.getString("lastMessageSenderId")
                        val isLatestMessage = createdAt != null &&
                            convLastAt != null &&
                            convLastSender == uid &&
                            createdAt.seconds == convLastAt.seconds &&
                            createdAt.nanoseconds == convLastAt.nanoseconds
                        if (isLatestMessage) {
                            transaction.update(
                                convRef,
                                mapOf(
                                    "lastMessage" to MessageManagementHelper.DELETED_MESSAGE_PLACEHOLDER,
                                    "lastMessageType" to MessageType.TEXT.wireValue,
                                    "updatedAt" to FieldValue.serverTimestamp(),
                                ),
                            )
                        }
                    }
                }.await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- Phase 13: Individual Chat Lock (Backend-Enforced), Sessions & Account Deletion ---

    fun observeLockedChats(userId: String): Flow<Map<String, LockedChatRecord>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Refusing cross-user locked chats observation." }
        val path = "users/$uid/lockedChats"
        emitAll(
            db.collection("users").document(uid).collection("lockedChats")
                .snapshots()
                .map { snapshot ->
                    snapshot.documents.mapNotNull { doc ->
                        val record = doc.toObject(
                            LockedChatRecord::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                        )
                        record?.let { it.resolvedConversationId to it }
                    }.toMap()
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun lockConversation(userId: String, conversationId: String): Result<Unit> {
        val path = "users/$userId/lockedChats/$conversationId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user chat lock." }
            require(SecurityValidator.isValidConversationIdForUser(conversationId, uid)) {
                "Invalid conversation identifier."
            }
            val lockRef = db.collection("users").document(uid).collection("lockedChats").document(conversationId)
            val snap = lockRef.get().await()
            if (!snap.exists()) {
                lockRef.set(
                    mapOf(
                        "conversationId" to conversationId,
                        "lockedAt" to FieldValue.serverTimestamp(),
                    ),
                ).await()
            } else {
                lockRef.update(mapOf("unlockedUntil" to FieldValue.delete())).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun unlockAndRemoveChatLock(userId: String, conversationId: String): Result<Unit> {
        val path = "users/$userId/lockedChats/$conversationId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user chat unlock." }
            require(SecurityValidator.isValidId(conversationId)) { "Invalid conversation identifier." }
            db.collection("users").document(uid).collection("lockedChats").document(conversationId)
                .delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun grantTemporaryChatUnlock(userId: String, conversationId: String): Result<Unit> {
        val path = "users/$userId/lockedChats/$conversationId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user chat unlock lease." }
            val lockRef = db.collection("users").document(uid).collection("lockedChats").document(conversationId)
            val snap = lockRef.get().await()
            if (!snap.exists()) return Result.success(Unit)
            // Bounded 10-minute unlock lease safely within 15-minute server rule cap
            val leaseUntil = Timestamp(Date(System.currentTimeMillis() + LOCKED_CHAT_LEASE_MS))
            lockRef.update(mapOf("unlockedUntil" to leaseUntil)).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun relockTemporaryChatLeases(userId: String, conversationIds: Collection<String>): Result<Unit> {
        if (conversationIds.isEmpty()) return Result.success(Unit)
        val path = "users/$userId/lockedChats"
        return try {
            val uid = auth.currentUser?.uid ?: return Result.success(Unit)
            if (uid != userId) return Result.success(Unit)
            val colRef = db.collection("users").document(uid).collection("lockedChats")
            for (cid in conversationIds) {
                runCatching {
                    colRef.document(cid).update(mapOf("unlockedUntil" to FieldValue.delete())).await()
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    fun observeActiveSessions(userId: String): Flow<List<DeviceSessionRecord>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Refusing cross-user session list." }
        val path = "users/$uid/sessions"
        emitAll(
            db.collection("users").document(uid).collection("sessions")
                .snapshots()
                .map { snapshot ->
                    snapshot.documents.mapNotNull { doc ->
                        doc.toObject(
                            DeviceSessionRecord::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                        )
                    }.sortedByDescending { it.lastActiveAt?.toDate()?.time ?: 0L }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun registerOrHeartbeatSession(
        userId: String,
        sessionId: String,
        deviceLabel: String = sanitizedDeviceLabel(),
        deviceId: String = "",
        deviceType: DeviceType = DeviceType.ANDROID_PHONE,
        keyFingerprint: String = "",
        keyVersion: Int = 1,
    ): Result<Unit> {
        val path = "users/$userId/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user session write." }
            require(SecurityValidator.isValidId(sessionId)) { "Invalid session ID." }
            val cleanLabel = deviceLabel.trim().take(60).ifEmpty { "Android Device" }
            val sessionRef = db.collection("users").document(uid).collection("sessions").document(sessionId)
            val snap = sessionRef.get().await()
            if (!snap.exists()) {
                val payload = buildMap<String, Any> {
                    put("sessionId", sessionId)
                    put("deviceLabel", cleanLabel)
                    put("deviceType", deviceType.wireValue)
                    put("platform", "Android ${Build.VERSION.RELEASE ?: ""}".trim().take(30))
                    put("customNamed", false)
                    put("revoked", false)
                    put("createdAt", FieldValue.serverTimestamp())
                    put("lastActiveAt", FieldValue.serverTimestamp())
                    if (deviceId.isNotBlank()) put("deviceId", deviceId)
                    if (keyFingerprint.isNotBlank()) put("keyFingerprint", keyFingerprint)
                    if (keyVersion >= 1) put("keyVersion", keyVersion)
                }
                sessionRef.set(payload).await()
            } else if (snap.getBoolean("revoked") != true) {
                val isCustomNamed = snap.getBoolean("customNamed") == true
                val updates = buildMap<String, Any> {
                    if (!isCustomNamed) {
                        put("deviceLabel", cleanLabel)
                    }
                    put("deviceType", deviceType.wireValue)
                    put("revoked", false)
                    put("lastActiveAt", FieldValue.serverTimestamp())
                    if (deviceId.isNotBlank()) put("deviceId", deviceId)
                    if (keyFingerprint.isNotBlank()) put("keyFingerprint", keyFingerprint)
                    if (keyVersion >= 1) put("keyVersion", keyVersion)
                }
                sessionRef.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun renameDeviceSession(
        userId: String,
        sessionId: String,
        deviceId: String?,
        newName: String,
    ): Result<Unit> {
        val path = "users/$userId/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user device rename." }
            val cleanName = newName.trim().replace(Regex("[\\r\\n\\t]+"), " ").take(50)
            require(cleanName.length >= 2) { "Device name must be at least 2 characters." }
            val sessionRef = db.collection("users").document(uid).collection("sessions").document(sessionId)
            sessionRef.update(
                mapOf(
                    "deviceLabel" to cleanName,
                    "customNamed" to true,
                    "lastActiveAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
            if (!deviceId.isNullOrBlank()) {
                val devKeyRef = db.collection("publicKeys").document(uid).collection("devices").document(deviceId)
                runCatching {
                    val snap = devKeyRef.get().await()
                    if (snap.exists()) {
                        devKeyRef.update(
                            mapOf(
                                "deviceName" to cleanName,
                                "updatedAt" to FieldValue.serverTimestamp(),
                            ),
                        ).await()
                    }
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun revokeDeviceAndKey(
        userId: String,
        targetSessionId: String,
        targetDeviceId: String?,
    ): Result<Unit> {
        val path = "users/$userId/sessions/$targetSessionId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user device revocation." }
            val sessionRef = db.collection("users").document(uid).collection("sessions").document(targetSessionId)
            sessionRef.update(
                mapOf(
                    "revoked" to true,
                    "lastActiveAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
            if (!targetDeviceId.isNullOrBlank()) {
                val devKeyRef = db.collection("publicKeys").document(uid).collection("devices").document(targetDeviceId)
                runCatching {
                    val devSnap = devKeyRef.get().await()
                    if (devSnap.exists()) {
                        devKeyRef.update(
                            mapOf(
                                "revoked" to true,
                                "oneTimePreKeys" to emptyMap<String, String>(),
                                "updatedAt" to FieldValue.serverTimestamp(),
                            ),
                        ).await()
                    }
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun revokeSession(userId: String, targetSessionId: String): Result<Unit> =
        revokeDeviceAndKey(userId = userId, targetSessionId = targetSessionId, targetDeviceId = null)

    suspend fun revokeAllOtherSessions(
        userId: String,
        currentSessionId: String,
        currentDeviceId: String = "",
    ): Result<Unit> {
        val path = "users/$userId/sessions"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user session revocation." }
            val snap = db.collection("users").document(uid).collection("sessions").get().await()
            val others = snap.documents.filter {
                it.id != currentSessionId && it.getBoolean("revoked") != true
            }
            if (others.isNotEmpty()) {
                db.runBatch { batch ->
                    for (doc in others) {
                        batch.update(
                            doc.reference,
                            mapOf(
                                "revoked" to true,
                                "lastActiveAt" to FieldValue.serverTimestamp(),
                            ),
                        )
                    }
                }.await()
            }
            val devSnap = db.collection("publicKeys").document(uid).collection("devices").get().await()
            val otherDevices = devSnap.documents.filter { doc ->
                val did = doc.getString("deviceId").orEmpty().ifBlank { doc.id }
                did != currentDeviceId && doc.getBoolean("revoked") != true
            }
            if (otherDevices.isNotEmpty()) {
                db.runBatch { batch ->
                    for (doc in otherDevices) {
                        batch.update(
                            doc.reference,
                            mapOf(
                                "revoked" to true,
                                "oneTimePreKeys" to emptyMap<String, String>(),
                                "updatedAt" to FieldValue.serverTimestamp(),
                            ),
                        )
                    }
                }.await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteUserAccount(
        user: FirebaseUser,
        username: String,
        appContext: Context,
    ): Result<Unit> {
        val uid = user.uid
        val path = "users/$uid"
        return try {
            val activeUid = requireUserId()
            check(activeUid == uid) { "Signed-in user changed before account deletion." }

            // 1. Delete user-owned profile photos in Firebase Storage (best-effort; ignores unenabled bucket)
            runCatching {
                val listResult = storage.reference.child("profilePictures/$uid").listAll().await()
                for (item in listResult.items) {
                    runCatching { item.delete().await() }
                }
            }

            // 2. Delete owner-only lockedChats, sessions, backups, backupConfig, and per-device publicKeys subcollections
            val lockedSnap = db.collection("users").document(uid).collection("lockedChats").get().await()
            val sessionsSnap = db.collection("users").document(uid).collection("sessions").get().await()
            val backupConfigSnap = db.collection("users").document(uid).collection("backupConfig").get().await()
            val backupsSnap = db.collection("users").document(uid).collection("backups").get().await()
            val backupChunkDocs = mutableListOf<DocumentSnapshot>()
            for (bDoc in backupsSnap.documents) {
                val cSnap = runCatching { bDoc.reference.collection("chunks").get().await() }.getOrNull()
                if (cSnap != null) backupChunkDocs.addAll(cSnap.documents)
            }
            val deviceKeysSnap = db.collection("publicKeys").document(uid).collection("devices").get().await()
            val subDocs = lockedSnap.documents + sessionsSnap.documents + backupConfigSnap.documents +
                backupChunkDocs + backupsSnap.documents + deviceKeysSnap.documents
            for (chunk in subDocs.chunked(400)) {
                db.runBatch { batch ->
                    for (doc in chunk) batch.delete(doc.reference)
                }.await()
            }

            // 3. Delete profile, publicKeys, directory entry, and release username atomically
            val userRef = db.collection("users").document(uid)
            val dirRef = db.collection("userDirectory").document(uid)
            val publicKeyRef = db.collection("publicKeys").document(uid)
            val usernameRef = if (username.isNotBlank()) db.collection("usernames").document(username) else null
            db.runBatch { batch ->
                batch.delete(dirRef)
                batch.delete(publicKeyRef)
                if (usernameRef != null) batch.delete(usernameRef)
                batch.delete(userRef)
            }.await()

            // 4. Delete Firebase Auth account
            user.delete().await()

            // 5. Wipe local encrypted vaults (App Lock + E2EE private keys + Offline Outbox + Backups) & media caches
            AppLockVaultStorage.deleteUserVaultCompletely(appContext, uid)
            AndroidKeyStoreE2eePersistence.deleteUserVaultCompletely(appContext, uid)
            AndroidKeyStoreOutboxPersistence.deleteUserOutboxCompletely(appContext, uid)
            AndroidKeyStoreBackupPersistence.deleteUserBackupStateCompletely(appContext, uid)
            MediaAttachmentManager.clearTemporaryMediaCaches(appContext)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    private fun sanitizedDeviceLabel(): String {
        val raw = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        return raw.replace(Regex("[\\r\\n]+"), " ").take(80).ifEmpty { "Android Device" }
    }

    companion object {
        const val MESSAGE_PAGE_SIZE = 30L
        const val ENCRYPTED_BLOB_MIME = "application/octet-stream"
        private const val OPERATION_TIMEOUT_MILLIS = 15_000L
        private const val LOCKED_CHAT_LEASE_MS = 10 * 60_000L
    }
}
