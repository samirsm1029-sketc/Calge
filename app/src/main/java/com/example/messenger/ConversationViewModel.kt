package com.example.messenger

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.backup.AndroidKeyStoreBackupPersistence
import com.example.backup.BackupMessageRecord
import com.example.crypto.AndroidKeyStoreE2eePersistence
import com.example.crypto.DecryptionOutcome
import com.example.crypto.E2eeCryptoEngine
import com.example.crypto.E2eeMessagePayload
import com.example.crypto.E2eeProtocolConstants
import com.example.crypto.E2eeVerificationState
import com.example.crypto.PublicKeyBundle
import com.example.data.Conversation
import com.example.data.MessageActionSummary
import com.example.data.MessageIdHelper
import com.example.data.MessageManagementHelper
import com.example.data.MessageStatus
import com.example.data.MessageType
import com.example.data.MessengerRepository
import com.example.data.NetworkConnectivityObserver
import com.example.data.OfflineMessageOutbox
import com.example.data.OutboxMediaMetadata
import com.example.data.AndroidKeyStoreOutboxPersistence
import com.example.data.PrivateMessage
import com.example.data.QueuedOutgoingMessage
import com.example.data.ReplyDraft
import com.example.data.ReplyMetadata
import com.example.data.SecurityValidator
import com.example.data.UiState
import com.example.data.UserDirectoryEntry
import com.example.media.MediaAttachmentManager
import com.example.media.MediaValidator
import com.example.media.RecordedVoiceAttachment
import com.example.media.StagedMediaAttachment
import com.example.media.VoiceAudioPlayer
import com.example.media.VoicePlaybackState
import com.example.media.VoiceRecorderManager
import com.example.media.VoiceRecordingState
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class DecryptedMediaPaths(
    val mediaPath: String? = null,
    val thumbnailPath: String? = null,
    val audioPath: String? = null,
    val mediaDecryptFailed: Boolean = false,
)

data class ChatDisplayMessage(
    val messageId: String,
    val senderId: String,
    val text: String,
    val messageType: MessageType,
    val status: MessageStatus,
    val createdAtMillis: Long,
    val serverTimestamp: Timestamp?,
    val deliveredAtMillis: Long? = null,
    val seenAtMillis: Long? = null,
    val errorMessage: String? = null,
    val mediaURL: String? = null,
    val audioURL: String? = null,
    val thumbnailURL: String? = null,
    val localMediaPath: String? = null,
    val localThumbnailPath: String? = null,
    val localAudioPath: String? = null,
    val durationMs: Long? = null,
    val fileName: String? = null,
    val fileSize: Long? = null,
    val mimeType: String? = null,
    val uploadProgress: Float? = null,
    val waveformBars: List<Float> = emptyList(),
    val replyToMessageId: String? = null,
    val replyToSenderId: String? = null,
    val replyToMessageType: MessageType? = null,
    val replyToPreview: String? = null,
    val deletedForEveryone: Boolean = false,
    val deletedAtMillis: Long? = null,
    val isEndToEndEncrypted: Boolean = false,
    val isLegacyUnencrypted: Boolean = false,
    val decryptionError: String? = null,
    val mediaKeyBase64: String? = null,
    val mediaSha256Base64: String? = null,
    val thumbKeyBase64: String? = null,
    val thumbSha256Base64: String? = null,
    val mediaDecryptFailed: Boolean = false,
) {
    fun toActionSummary(): MessageActionSummary = MessageActionSummary(
        messageId = messageId,
        senderId = senderId,
        messageType = messageType,
        text = text,
        status = status,
        createdAtMillis = createdAtMillis,
        deletedForEveryone = deletedForEveryone,
        hasDecryptionError = decryptionError != null,
    )
}

private data class LocalOutgoingMessage(
    val messageId: String,
    val messageType: MessageType,
    val text: String,
    val createdAtMillis: Long,
    val status: MessageStatus,
    val errorMessage: String? = null,
    val stagedAttachment: StagedMediaAttachment? = null,
    val recordedVoice: RecordedVoiceAttachment? = null,
    val uploadProgress: Float? = null,
    val uploadedArtifacts: MessengerRepository.UploadedEncryptedMediaArtifacts? = null,
    val replyTo: ReplyMetadata? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationViewModel(
    application: Application,
    private val repository: MessengerRepository,
    private val currentUserId: String,
    private val conversationId: String,
) : ViewModel() {

    private val appCtx: Application = application
    private val voiceRecorder = VoiceRecorderManager(appCtx)
    private val voicePlayer = VoiceAudioPlayer(appCtx)
    private val e2eeEngine = E2eeCryptoEngine(
        localUid = currentUserId,
        persistence = AndroidKeyStoreE2eePersistence(appCtx),
    )
    private val offlineOutbox = OfflineMessageOutbox(
        localUid = currentUserId,
        persistence = AndroidKeyStoreOutboxPersistence(appCtx),
    )
    private val backupPersistence = AndroidKeyStoreBackupPersistence(appCtx)
    private val connectivityObserver = NetworkConnectivityObserver(appCtx)
    val isOnlineState: StateFlow<Boolean> = connectivityObserver.isOnline

    private val _serverMessagesById = MutableStateFlow<Map<String, PrivateMessage>>(emptyMap())
    private val _restoredFallbackMessages = MutableStateFlow<Map<String, BackupMessageRecord>>(emptyMap())
    private val _decryptedOutcomesById = MutableStateFlow<Map<String, DecryptionOutcome>>(emptyMap())
    private val _decryptedMediaPathsById = MutableStateFlow<Map<String, DecryptedMediaPaths>>(emptyMap())
    private val _localOutgoingMap = MutableStateFlow<Map<String, LocalOutgoingMessage>>(emptyMap())
    private val _verificationNonce = MutableStateFlow(0)
    private val inFlightIds = mutableSetOf<String>()
    private val mediaDecryptInFlightKeys = mutableSetOf<String>()
    private val voiceWaveformsByMessageId = mutableMapOf<String, List<Float>>()
    private val outboxSyncMutex = kotlinx.coroutines.sync.Mutex()

    val pendingOutboxCount: StateFlow<Int> = _localOutgoingMap
        .map { map -> map.values.count { it.status == MessageStatus.PENDING || it.status == MessageStatus.FAILED } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = 0,
        )

    private val _hasMoreOlder = MutableStateFlow(false)
    val hasMoreOlder: StateFlow<Boolean> = _hasMoreOlder.asStateFlow()

    private val _isLoadingOlder = MutableStateFlow(false)
    val isLoadingOlder: StateFlow<Boolean> = _isLoadingOlder.asStateFlow()

    private val _messagesLoadError = MutableStateFlow<String?>(null)
    private val _messagesLoaded = MutableStateFlow(false)

    private val _composerError = MutableStateFlow<String?>(null)
    val composerError: StateFlow<String?> = _composerError.asStateFlow()

    private val _voiceNotice = MutableStateFlow<String?>(null)
    val voiceNotice: StateFlow<String?> = _voiceNotice.asStateFlow()

    private val _pendingPreviewAttachment = MutableStateFlow<StagedMediaAttachment?>(null)
    val pendingPreviewAttachment: StateFlow<StagedMediaAttachment?> = _pendingPreviewAttachment.asStateFlow()

    private val _isStagingAttachment = MutableStateFlow(false)
    val isStagingAttachment: StateFlow<Boolean> = _isStagingAttachment.asStateFlow()

    val voiceRecordingState: StateFlow<VoiceRecordingState> = voiceRecorder.state
    val voicePlaybackState: StateFlow<VoicePlaybackState> = voicePlayer.state

    private val _pendingVoicePreview = MutableStateFlow<RecordedVoiceAttachment?>(null)
    val pendingVoicePreview: StateFlow<RecordedVoiceAttachment?> = _pendingVoicePreview.asStateFlow()

    private val _replyTarget = MutableStateFlow<ReplyDraft?>(null)
    val replyTarget: StateFlow<ReplyDraft?> = _replyTarget.asStateFlow()

    private val _selectedMessageIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedMessageIds: StateFlow<Set<String>> = _selectedMessageIds.asStateFlow()

    private val _isDeletionInProgress = MutableStateFlow(false)
    val isDeletionInProgress: StateFlow<Boolean> = _isDeletionInProgress.asStateFlow()

    private val _transientNotice = MutableStateFlow<String?>(null)
    val transientNotice: StateFlow<String?> = _transientNotice.asStateFlow()

    private var oldestCursor: DocumentSnapshot? = null
    private var didPaginateOlder = false
    private val _readReceiptsEnabled = MutableStateFlow(true)
    val readReceiptsEnabled: StateFlow<Boolean> = _readReceiptsEnabled.asStateFlow()
    private val _messagesRetryNonce = MutableStateFlow(0)

    val conversationState: StateFlow<UiState<Conversation?>> =
        _messagesRetryNonce
            .flatMapLatest {
                repository.observeConversation(conversationId, currentUserId)
                    .map<Conversation?, UiState<Conversation?>> { conversation ->
                        if (conversation != null && conversation.unreadCountFor(currentUserId) > 0) {
                            viewModelScope.launch {
                                repository.markConversationRead(conversationId, currentUserId)
                            }
                        }
                        UiState.Success(conversation)
                    }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val rootError = firestoreError ?: error
                        Log.w(TAG, "Error observing conversation", rootError)
                        emit(
                            UiState.Error(
                                SecurityValidator.toSafeUiErrorMessage(
                                    rootError,
                                    "Failed to load conversation.",
                                )
                            )
                        )
                    }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading,
            )

    val peerProfileState: StateFlow<UserDirectoryEntry?> =
        conversationState
            .map { state ->
                when (state) {
                    is UiState.Success -> state.data?.peerUidFor(currentUserId).orEmpty()
                    else -> ""
                }
            }
            .distinctUntilChanged()
            .flatMapLatest { peerUid ->
                if (peerUid.isBlank()) {
                    flowOf(null)
                } else {
                    repository.observePeerProfile(peerUid)
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = null,
            )

    val peerDeviceKeysState: StateFlow<List<PublicKeyBundle>> =
        conversationState
            .map { state ->
                when (state) {
                    is UiState.Success -> state.data?.peerUidFor(currentUserId).orEmpty()
                    else -> ""
                }
            }
            .distinctUntilChanged()
            .flatMapLatest { peerUid ->
                if (peerUid.isBlank()) {
                    flowOf(emptyList())
                } else {
                    repository.observeActiveDeviceKeyBundles(peerUid)
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyList(),
            )

    val ownDeviceKeysState: StateFlow<List<PublicKeyBundle>> =
        _messagesRetryNonce
            .flatMapLatest {
                repository.observeActiveDeviceKeyBundles(currentUserId)
                    .catch { emit(emptyList()) }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyList(),
            )

    val peerPublicKeyState: StateFlow<PublicKeyBundle?> =
        peerDeviceKeysState
            .map { it.firstOrNull() }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = null,
            )

    val e2eeVerificationState: StateFlow<E2eeVerificationState> =
        combine(
            peerProfileState,
            peerDeviceKeysState,
            ownDeviceKeysState,
            conversationState,
            _verificationNonce,
        ) { peerEntry, peerBundles, ownBundles, convState, _ ->
            val convPeerUid = (convState as? UiState.Success)?.data?.peerUidFor(currentUserId).orEmpty()
            val peerUid = peerBundles.firstOrNull()?.uid?.takeIf { it.isNotBlank() } ?: convPeerUid
            if (peerUid.isNotBlank() && peerBundles.isNotEmpty()) {
                runCatching { e2eeEngine.inspectAndPinPeerDevices(peerUid, peerBundles) }
            }
            val peerName = peerEntry?.fullName?.takeIf { it.isNotBlank() }
                ?: peerEntry?.username?.takeIf { it.isNotBlank() }?.let { "@$it" }
                ?: "Contact"
            if (peerUid.isBlank()) {
                E2eeVerificationState()
            } else {
                e2eeEngine.getMultiDeviceSafetyNumberState(
                    peerUid = peerUid,
                    peerDisplayName = peerName,
                    peerBundles = peerBundles,
                    ownBundles = ownBundles,
                )
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = E2eeVerificationState(),
        )

    private val combinedMessagesInput = combine(
        _messagesLoaded,
        _messagesLoadError,
        _serverMessagesById,
        _decryptedOutcomesById,
        _decryptedMediaPathsById,
    ) { loaded, loadError, serverMap, decryptedMap, mediaPathsMap ->
        MessagesCombineBundle(loaded, loadError, serverMap, decryptedMap, mediaPathsMap)
    }

    val messagesUiState: StateFlow<UiState<List<ChatDisplayMessage>>> =
        combine(
            combinedMessagesInput,
            _localOutgoingMap,
            _restoredFallbackMessages,
        ) { bundle, localMap, restoredMap ->
            val loaded = bundle.loaded
            val loadError = bundle.loadError
            val serverMap = bundle.serverMap
            val decryptedMap = bundle.decryptedMap
            val mediaPathsMap = bundle.mediaPathsMap
            when {
                loadError != null && serverMap.isEmpty() && localMap.isEmpty() && restoredMap.isEmpty() -> UiState.Error(loadError)
                !loaded && restoredMap.isEmpty() -> UiState.Loading
                else -> {
                    val merged = buildList {
                        for (msg in serverMap.values) {
                            if (msg.isDeletedFor(currentUserId)) continue
                            val ts = msg.createdAt
                            val resolvedType = msg.resolvedType
                            val isTombstone = msg.deletedForEveryone
                            val isEncryptedDoc = msg.encryptionVersion >= E2eeProtocolConstants.CURRENT_ENCRYPTION_VERSION
                            val outcome = decryptedMap[msg.resolvedId]
                            val decryptedPayload = (outcome as? DecryptionOutcome.Decrypted)?.payload
                            val decryptionErr = (outcome as? DecryptionOutcome.Failed)?.reason
                            val mediaPaths = mediaPathsMap[msg.resolvedId]

                            val displayText = if (isTombstone) {
                                ""
                            } else if (isEncryptedDoc) {
                                when (resolvedType) {
                                    MessageType.TEXT, MessageType.IMAGE, MessageType.VIDEO -> decryptedPayload?.text.orEmpty()
                                    MessageType.VOICE -> ""
                                }
                            } else {
                                when (resolvedType) {
                                    MessageType.TEXT, MessageType.IMAGE, MessageType.VIDEO -> msg.text.orEmpty()
                                    MessageType.VOICE -> ""
                                }
                            }
                            val resolvedBars = if (!isTombstone && resolvedType == MessageType.VOICE) {
                                voiceWaveformsByMessageId[msg.resolvedId]
                                    ?: MediaValidator.deterministicWaveform(msg.resolvedId)
                            } else {
                                emptyList()
                            }
                            add(
                                ChatDisplayMessage(
                                    messageId = msg.resolvedId,
                                    senderId = msg.senderId,
                                    text = displayText,
                                    messageType = resolvedType,
                                    status = msg.resolvedStatus,
                                    createdAtMillis = ts?.toDate()?.time ?: System.currentTimeMillis(),
                                    serverTimestamp = ts,
                                    deliveredAtMillis = if (isTombstone) null else msg.deliveredAt?.toDate()?.time,
                                    seenAtMillis = if (isTombstone) null else msg.seenAt?.toDate()?.time,
                                    mediaURL = if (isTombstone) null else msg.mediaURL,
                                    audioURL = if (isTombstone) null else (msg.audioURL ?: msg.mediaURL),
                                    thumbnailURL = if (isTombstone) null else msg.thumbnailURL,
                                    localMediaPath = if (isTombstone) null else mediaPaths?.mediaPath,
                                    localThumbnailPath = if (isTombstone) null else mediaPaths?.thumbnailPath,
                                    localAudioPath = if (isTombstone) null else mediaPaths?.audioPath,
                                    durationMs = if (isTombstone) null else (decryptedPayload?.durationMs ?: msg.duration),
                                    fileName = if (isTombstone) null else (decryptedPayload?.fileName ?: msg.fileName),
                                    fileSize = if (isTombstone) null else msg.fileSize,
                                    mimeType = if (isTombstone) null else (decryptedPayload?.mimeType ?: msg.mimeType),
                                    waveformBars = resolvedBars,
                                    replyToMessageId = if (isTombstone) null else msg.replyToMessageId,
                                    replyToSenderId = if (isTombstone) null else msg.replyToSenderId,
                                    replyToMessageType = if (isTombstone) null else msg.replyToMessageType?.let(MessageType::fromWireValue),
                                    replyToPreview = if (isTombstone) {
                                        null
                                    } else if (isEncryptedDoc) {
                                        decryptedPayload?.replyToPreview
                                    } else {
                                        msg.replyToPreview
                                    },
                                    deletedForEveryone = isTombstone,
                                    deletedAtMillis = if (isTombstone) msg.deletedAt?.toDate()?.time else null,
                                    isEndToEndEncrypted = !isTombstone && isEncryptedDoc,
                                    isLegacyUnencrypted = !isTombstone && !isEncryptedDoc,
                                    decryptionError = if (isTombstone) null else decryptionErr,
                                    mediaKeyBase64 = if (isTombstone) null else decryptedPayload?.mediaKeyBase64,
                                    mediaSha256Base64 = if (isTombstone) null else decryptedPayload?.mediaSha256Base64,
                                    thumbKeyBase64 = if (isTombstone) null else decryptedPayload?.thumbKeyBase64,
                                    thumbSha256Base64 = if (isTombstone) null else decryptedPayload?.thumbSha256Base64,
                                    mediaDecryptFailed = !isTombstone && (mediaPaths?.mediaDecryptFailed == true),
                                )
                            )
                        }
                        for (local in localMap.values) {
                            if (!serverMap.containsKey(local.messageId)) {
                                val staged = local.stagedAttachment
                                val voice = local.recordedVoice
                                val artifacts = local.uploadedArtifacts
                                add(
                                    ChatDisplayMessage(
                                        messageId = local.messageId,
                                        senderId = currentUserId,
                                        text = local.text,
                                        messageType = local.messageType,
                                        status = local.status,
                                        createdAtMillis = local.createdAtMillis,
                                        serverTimestamp = null,
                                        errorMessage = local.errorMessage,
                                        mediaURL = if (local.messageType == MessageType.VOICE) null else artifacts?.mediaUrl,
                                        audioURL = if (local.messageType == MessageType.VOICE) artifacts?.mediaUrl else null,
                                        thumbnailURL = artifacts?.thumbnailUrl,
                                        localMediaPath = staged?.localMediaFile?.absolutePath,
                                        localThumbnailPath = staged?.localThumbnailFile?.absolutePath,
                                        localAudioPath = voice?.localAudioFile?.absolutePath,
                                        durationMs = staged?.durationMs ?: voice?.durationMs,
                                        fileName = staged?.safeFileName ?: voice?.safeFileName,
                                        fileSize = staged?.fileSize ?: voice?.fileSize,
                                        mimeType = staged?.mimeType ?: voice?.mimeType,
                                        uploadProgress = local.uploadProgress,
                                        waveformBars = voice?.waveformBars.orEmpty(),
                                        replyToMessageId = local.replyTo?.replyToMessageId,
                                        replyToSenderId = local.replyTo?.replyToSenderId,
                                        replyToMessageType = local.replyTo?.replyToMessageType?.let(MessageType::fromWireValue),
                                        replyToPreview = local.replyTo?.replyToPreview,
                                        isEndToEndEncrypted = true,
                                    )
                                )
                            }
                        }
                        for (restored in restoredMap.values) {
                            if (!serverMap.containsKey(restored.messageId) && !localMap.containsKey(restored.messageId)) {
                                val resolvedType = MessageType.fromWireValue(restored.messageType)
                                val resolvedStatus = MessageStatus.fromWireValue(restored.status)
                                val isTombstone = restored.deletedForEveryone
                                val isEncrypted = !isTombstone &&
                                    restored.encryptionVersion >= E2eeProtocolConstants.CURRENT_ENCRYPTION_VERSION
                                val mediaPaths = mediaPathsMap[restored.messageId]
                                val resolvedBars = if (!isTombstone && resolvedType == MessageType.VOICE) {
                                    voiceWaveformsByMessageId[restored.messageId]
                                        ?: MediaValidator.deterministicWaveform(restored.messageId)
                                } else {
                                    emptyList()
                                }
                                add(
                                    ChatDisplayMessage(
                                        messageId = restored.messageId,
                                        senderId = restored.senderId,
                                        text = if (isTombstone) "" else restored.text.orEmpty(),
                                        messageType = resolvedType,
                                        status = resolvedStatus,
                                        createdAtMillis = restored.createdAtMillis,
                                        serverTimestamp = null,
                                        deliveredAtMillis = if (isTombstone) null else restored.deliveredAtMillis,
                                        seenAtMillis = if (isTombstone) null else restored.seenAtMillis,
                                        mediaURL = if (isTombstone) null else restored.mediaURL,
                                        audioURL = if (isTombstone) null else (restored.audioURL ?: restored.mediaURL),
                                        thumbnailURL = if (isTombstone) null else restored.thumbnailURL,
                                        localMediaPath = if (isTombstone) null else mediaPaths?.mediaPath,
                                        localThumbnailPath = if (isTombstone) null else mediaPaths?.thumbnailPath,
                                        localAudioPath = if (isTombstone) null else mediaPaths?.audioPath,
                                        durationMs = if (isTombstone) null else restored.durationMs,
                                        fileName = if (isTombstone) null else restored.fileName,
                                        fileSize = if (isTombstone) null else restored.fileSize,
                                        mimeType = if (isTombstone) null else restored.mimeType,
                                        waveformBars = resolvedBars,
                                        replyToMessageId = if (isTombstone) null else restored.replyToMessageId,
                                        replyToSenderId = if (isTombstone) null else restored.replyToSenderId,
                                        replyToMessageType = if (isTombstone) null else restored.replyToMessageType?.let(MessageType::fromWireValue),
                                        replyToPreview = if (isTombstone) null else restored.replyToPreview,
                                        deletedForEveryone = isTombstone,
                                        deletedAtMillis = restored.deletedAtMillis,
                                        isEndToEndEncrypted = isEncrypted,
                                        isLegacyUnencrypted = !isTombstone && !isEncrypted,
                                        mediaKeyBase64 = if (isTombstone) null else restored.mediaKeyBase64,
                                        mediaSha256Base64 = if (isTombstone) null else restored.mediaSha256Base64,
                                        thumbKeyBase64 = if (isTombstone) null else restored.thumbKeyBase64,
                                        thumbSha256Base64 = if (isTombstone) null else restored.thumbSha256Base64,
                                        mediaDecryptFailed = !isTombstone && (mediaPaths?.mediaDecryptFailed == true),
                                    )
                                )
                            }
                        }
                    }.sortedWith(
                        compareBy<ChatDisplayMessage> { it.createdAtMillis }
                            .thenByDescending { it.messageId }
                    )
                    UiState.Success(merged)
                }
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading,
        )

    init {
        if (!SecurityValidator.isValidConversationIdForUser(conversationId, currentUserId)) {
            _messagesLoadError.value = "You do not have access to this conversation."
        } else {
            hydrateOfflineOutbox()
            refreshRestoredArchiveAndDecrypt()
            viewModelScope.launch {
                runCatching {
                    val ownBundle = e2eeEngine.ensureInitialized(autoRotateIfStale = true)
                    repository.publishPublicKeyBundle(ownBundle)
                    _verificationNonce.update { it + 1 }
                }
            }
            viewModelScope.launch {
                combine(isOnlineState, conversationState) { online, convState ->
                    online to (convState as? UiState.Success)?.data?.participants.orEmpty()
                }.collect { (online, participants) ->
                    if (online && participants.size == 2 && currentUserId in participants) {
                        flushPendingOfflineOutbox(participants)
                    }
                }
            }
            viewModelScope.launch {
                _messagesRetryNonce
                    .flatMapLatest {
                        repository.observeLatestMessages(conversationId, currentUserId)
                            .map { Result.success(it) }
                            .catch { error ->
                                val firestoreError = generateSequence(error) { it.cause }
                                    .filterIsInstance<FirebaseFirestoreException>()
                                    .firstOrNull()
                                if (firestoreError == null && error is CancellationException) throw error
                                emit(Result.failure(firestoreError ?: error))
                            }
                    }
                    .collect { result ->
                        val page = result.getOrElse { rootError ->
                            Log.w(TAG, "Error observing messages", rootError)
                            _messagesLoadError.value = SecurityValidator.toSafeUiErrorMessage(
                                rootError,
                                "Failed to load messages.",
                            )
                            return@collect
                        }
                        _messagesLoadError.value = null
                        _messagesLoaded.value = true
                        if (!didPaginateOlder) {
                            oldestCursor = page.oldestSnapshot
                            _hasMoreOlder.value = page.hasMore
                        }
                        _serverMessagesById.update { existing ->
                            val next = existing.toMutableMap()
                            for (msg in page.messages) {
                                if (msg.resolvedId.isNotBlank()) {
                                    next[msg.resolvedId] = msg
                                    if (msg.deletedForEveryone || msg.isDeletedFor(currentUserId)) {
                                        voicePlayer.stopIfMatches(msg.resolvedId)
                                    }
                                }
                            }
                            next
                        }
                        decryptServerMessagesBatch(page.messages)

                        val hiddenOrDeletedIds = page.messages
                            .filter { it.deletedForEveryone || it.isDeletedFor(currentUserId) }
                            .mapTo(mutableSetOf()) { it.resolvedId }
                        if (hiddenOrDeletedIds.isNotEmpty()) {
                            _selectedMessageIds.update { it - hiddenOrDeletedIds }
                            if (_replyTarget.value?.messageId in hiddenOrDeletedIds) {
                                _replyTarget.value = null
                            }
                        }

                        val confirmedIds = page.messages.mapTo(mutableSetOf()) { it.resolvedId }
                        if (confirmedIds.isNotEmpty()) {
                            offlineOutbox.removeConfirmedBatch(confirmedIds)
                        }
                        val removedMedia = mutableListOf<StagedMediaAttachment>()
                        val removedVoice = mutableListOf<RecordedVoiceAttachment>()
                        _localOutgoingMap.update { local ->
                            for (id in confirmedIds) {
                                local[id]?.stagedAttachment?.let(removedMedia::add)
                                local[id]?.recordedVoice?.let(removedVoice::add)
                            }
                            local.filterKeys { it !in confirmedIds }
                        }
                        for (staged in removedMedia) {
                            MediaAttachmentManager.cleanupStaged(staged)
                        }
                        for (voice in removedVoice) {
                            voiceRecorder.cleanupRecordedFile(voice)
                        }
                        val unseenIncoming = page.messages.any { msg ->
                            msg.receiverId == currentUserId &&
                                !msg.deletedForEveryone &&
                                !msg.isDeletedFor(currentUserId) &&
                                (msg.resolvedStatus == MessageStatus.SENT || msg.resolvedStatus == MessageStatus.DELIVERED)
                        }
                        if (unseenIncoming) {
                            viewModelScope.launch {
                                if (_readReceiptsEnabled.value) {
                                    repository.acknowledgeSeenMessages(
                                        conversationId = conversationId,
                                        currentUserId = currentUserId,
                                        messages = page.messages,
                                        readReceiptsEnabled = true,
                                    )
                                } else {
                                    repository.acknowledgeDeliveredForConversation(
                                        conversationId = conversationId,
                                        currentUserId = currentUserId,
                                    )
                                }
                                repository.markConversationRead(conversationId, currentUserId)
                            }
                        }
                    }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        connectivityObserver.close()
        voiceRecorder.cancelRecording()
        voicePlayer.release()
        _pendingPreviewAttachment.value?.let(MediaAttachmentManager::cleanupStaged)
        _pendingVoicePreview.value?.let(voiceRecorder::cleanupRecordedFile)
        // Preserve queued/pending outbox files on disk so offline messages sync on next launch;
        // only clean up entries that already reached SENT and aren't queued.
        val queuedIds = offlineOutbox.getQueuedForConversation(conversationId).mapTo(mutableSetOf()) { it.messageId }
        _localOutgoingMap.value.values.forEach { entry ->
            if (entry.messageId !in queuedIds) {
                entry.stagedAttachment?.let(MediaAttachmentManager::cleanupStaged)
                entry.recordedVoice?.let(voiceRecorder::cleanupRecordedFile)
            }
        }
    }

    fun updateReadReceiptsEnabled(enabled: Boolean) {
        _readReceiptsEnabled.value = enabled
    }

    fun retryMessagesLoad() {
        _messagesLoadError.value = null
        _messagesRetryNonce.value += 1
    }

    fun onLifecycleStop() {
        voicePlayer.pause()
        if (voiceRecorder.state.value is VoiceRecordingState.Recording) {
            val result = voiceRecorder.stopRecording()
            result.onSuccess { recorded ->
                _pendingVoicePreview.value = recorded
            }
        }
    }

    fun loadOlderMessages() {
        val cursor = oldestCursor ?: return
        if (_isLoadingOlder.value || !_hasMoreOlder.value) return
        viewModelScope.launch {
            _isLoadingOlder.value = true
            val result = repository.loadOlderMessages(
                conversationId = conversationId,
                currentUserId = currentUserId,
                afterSnapshot = cursor,
            )
            _isLoadingOlder.value = false
            result.fold(
                onSuccess = { page ->
                    didPaginateOlder = true
                    oldestCursor = page.oldestSnapshot
                    _hasMoreOlder.value = page.hasMore
                    _serverMessagesById.update { existing ->
                        val next = existing.toMutableMap()
                        for (msg in page.messages) {
                            if (msg.resolvedId.isNotBlank()) {
                                next[msg.resolvedId] = msg
                            }
                        }
                        next
                    }
                    decryptServerMessagesBatch(page.messages)
                    val unseenOlder = page.messages.any { msg ->
                        msg.receiverId == currentUserId &&
                            !msg.deletedForEveryone &&
                            !msg.isDeletedFor(currentUserId) &&
                            (msg.resolvedStatus == MessageStatus.SENT || msg.resolvedStatus == MessageStatus.DELIVERED)
                    }
                    if (unseenOlder) {
                        if (_readReceiptsEnabled.value) {
                            repository.acknowledgeSeenMessages(
                                conversationId = conversationId,
                                currentUserId = currentUserId,
                                messages = page.messages,
                                readReceiptsEnabled = true,
                            )
                        }
                    }
                },
                onFailure = { error ->
                    _composerError.value = SecurityValidator.toSafeUiErrorMessage(
                        error,
                        "Failed to load older messages.",
                    )
                },
            )
        }
    }

    // --- Voice Recording, Preview & Playback ---

    fun startVoiceRecording(initiallyLocked: Boolean = false) {
        if (voiceRecorder.state.value is VoiceRecordingState.Recording) return
        voicePlayer.pause()
        discardVoicePreview()
        _composerError.value = null
        _voiceNotice.value = null

        val messageId = MessageIdHelper.generateChronologicalDescendingId()
        voiceRecorder.startRecording(
            messageId = messageId,
            scope = viewModelScope,
            initiallyLocked = initiallyLocked,
            onAutoMaxDurationReached = { result ->
                result.fold(
                    onSuccess = { recorded ->
                        _pendingVoicePreview.value = recorded
                        _voiceNotice.value = "Maximum 5:00 voice message duration reached."
                    },
                    onFailure = { err ->
                        _composerError.value = SecurityValidator.toSafeUiErrorMessage(
                            err,
                            "Voice recording failed.",
                        )
                    },
                )
            },
            onError = { errMsg ->
                _composerError.value = errMsg
            },
        )
    }

    fun lockVoiceRecording() {
        voiceRecorder.lockRecording()
    }

    fun stopVoiceRecording() {
        if (voiceRecorder.state.value !is VoiceRecordingState.Recording) return
        val result = voiceRecorder.stopRecording()
        result.fold(
            onSuccess = { recorded ->
                _pendingVoicePreview.value = recorded
            },
            onFailure = { err ->
                _composerError.value = SecurityValidator.toSafeUiErrorMessage(
                    err,
                    "Voice recording failed.",
                )
            },
        )
    }

    fun cancelVoiceRecording() {
        voiceRecorder.cancelRecording()
    }

    fun discardVoicePreview() {
        val current = _pendingVoicePreview.value ?: return
        voicePlayer.stopIfMatches(previewAudioId(current.messageId))
        _pendingVoicePreview.value = null
        _voiceNotice.value = null
        voiceRecorder.cleanupRecordedFile(current)
    }

    fun sendVoicePreview(participants: List<String>): Boolean {
        val recorded = _pendingVoicePreview.value ?: return false
        if (participants.size != 2 || currentUserId !in participants) {
            _composerError.value = "Conversation participants are unavailable."
            return false
        }

        val replyMeta = _replyTarget.value?.toMetadata()
        voicePlayer.stopIfMatches(previewAudioId(recorded.messageId))
        _pendingVoicePreview.value = null
        _replyTarget.value = null
        _voiceNotice.value = null
        _composerError.value = null
        voiceWaveformsByMessageId[recorded.messageId] = recorded.waveformBars

        val now = System.currentTimeMillis()
        val offlineHint = if (!connectivityObserver.refreshNow()) {
            "Offline — queued to send automatically"
        } else {
            null
        }
        val localEntry = LocalOutgoingMessage(
            messageId = recorded.messageId,
            messageType = MessageType.VOICE,
            text = "",
            createdAtMillis = now,
            status = MessageStatus.PENDING,
            errorMessage = offlineHint,
            recordedVoice = recorded,
            uploadProgress = if (connectivityObserver.refreshNow()) 0.02f else null,
            replyTo = replyMeta,
        )
        persistOutboxEntry(localEntry, participants)
        _localOutgoingMap.update { current -> current + (recorded.messageId to localEntry) }
        if (connectivityObserver.refreshNow()) {
            dispatchVoiceMessage(messageId = recorded.messageId, participants = participants)
        }
        return true
    }

    fun toggleVoicePlayback(
        audioId: String,
        sourceUri: String,
        fallbackDurationMs: Long,
    ) {
        if (voiceRecorder.state.value is VoiceRecordingState.Recording) return
        voicePlayer.togglePlayPause(
            audioId = audioId,
            sourceUri = sourceUri,
            fallbackDurationMs = fallbackDurationMs,
            scope = viewModelScope,
        )
    }

    fun seekVoicePlayback(
        audioId: String,
        fraction: Float,
        sourceUri: String,
        fallbackDurationMs: Long,
    ) {
        if (voiceRecorder.state.value is VoiceRecordingState.Recording) return
        voicePlayer.seekToFraction(
            audioId = audioId,
            fraction = fraction,
            sourceUri = sourceUri,
            fallbackDurationMs = fallbackDurationMs,
            scope = viewModelScope,
        )
    }

    fun clearVoiceNotice() {
        _voiceNotice.value = null
    }

    // --- Photo / Video Attachment Staging & Sending ---

    fun stageSelectedMedia(
        context: Context,
        kind: MessageType,
        uri: Uri,
    ) {
        if (_isStagingAttachment.value) return
        _composerError.value = null
        val appContext = context.applicationContext
        val previous = _pendingPreviewAttachment.value
        _pendingPreviewAttachment.value = null
        if (previous != null) {
            MediaAttachmentManager.cleanupStaged(previous)
        }

        viewModelScope.launch {
            _isStagingAttachment.value = true
            try {
                val messageId = MessageIdHelper.generateChronologicalDescendingId()
                val result = MediaAttachmentManager.stageFromUri(
                    context = appContext,
                    kind = kind,
                    uri = uri,
                    messageId = messageId,
                )
                result.fold(
                    onSuccess = { staged ->
                        _pendingPreviewAttachment.value = staged
                    },
                    onFailure = { err ->
                        _composerError.value = SecurityValidator.toSafeUiErrorMessage(
                            err,
                            "Unable to prepare selected file.",
                        )
                    },
                )
            } finally {
                _isStagingAttachment.value = false
            }
        }
    }

    fun dismissPreview() {
        val current = _pendingPreviewAttachment.value ?: return
        _pendingPreviewAttachment.value = null
        MediaAttachmentManager.cleanupStaged(current)
    }

    fun confirmSendMedia(
        participants: List<String>,
        rawCaption: String,
    ): Boolean {
        val staged = _pendingPreviewAttachment.value ?: return false
        val trimmedCaption = rawCaption.trim()
        if (trimmedCaption.length > MAX_MESSAGE_LENGTH) {
            _composerError.value = "Caption cannot exceed $MAX_MESSAGE_LENGTH characters."
            return false
        }
        if (participants.size != 2 || currentUserId !in participants) {
            _composerError.value = "Conversation participants are unavailable."
            return false
        }

        val replyMeta = _replyTarget.value?.toMetadata()
        _composerError.value = null
        _pendingPreviewAttachment.value = null
        _replyTarget.value = null
        val now = System.currentTimeMillis()
        val onlineNow = connectivityObserver.refreshNow()
        val localEntry = LocalOutgoingMessage(
            messageId = staged.messageId,
            messageType = staged.messageType,
            text = trimmedCaption,
            createdAtMillis = now,
            status = MessageStatus.PENDING,
            errorMessage = if (!onlineNow) "Offline — queued to send automatically" else null,
            stagedAttachment = staged,
            uploadProgress = if (onlineNow) 0.02f else null,
            replyTo = replyMeta,
        )
        persistOutboxEntry(localEntry, participants)
        _localOutgoingMap.update { current -> current + (staged.messageId to localEntry) }
        if (onlineNow) {
            dispatchMediaMessage(messageId = staged.messageId, participants = participants)
        }
        return true
    }

    fun sendMessage(
        participants: List<String>,
        rawText: String,
    ): Boolean {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.length > MAX_MESSAGE_LENGTH) {
            _composerError.value = "Message cannot exceed $MAX_MESSAGE_LENGTH characters."
            return false
        }
        if (participants.size != 2 || currentUserId !in participants) {
            _composerError.value = "Conversation participants are unavailable."
            return false
        }

        val replyMeta = _replyTarget.value?.toMetadata()
        _composerError.value = null
        _replyTarget.value = null
        val now = System.currentTimeMillis()
        val messageId = MessageIdHelper.generateChronologicalDescendingId(nowMillis = now)
        val onlineNow = connectivityObserver.refreshNow()
        val localEntry = LocalOutgoingMessage(
            messageId = messageId,
            messageType = MessageType.TEXT,
            text = trimmed,
            createdAtMillis = now,
            status = MessageStatus.PENDING,
            errorMessage = if (!onlineNow) "Offline — queued to send automatically" else null,
            replyTo = replyMeta,
        )
        persistOutboxEntry(localEntry, participants)
        _localOutgoingMap.update { current -> current + (messageId to localEntry) }
        if (onlineNow) {
            dispatchMessage(
                messageId = messageId,
                participants = participants,
                text = trimmed,
                replyTo = replyMeta,
            )
        }
        return true
    }

    fun retryMessage(participants: List<String>, messageId: String) {
        val entry = _localOutgoingMap.value[messageId] ?: return
        if (entry.status != MessageStatus.FAILED || messageId in inFlightIds) return
        if (participants.size != 2 || currentUserId !in participants) return

        _composerError.value = null
        offlineOutbox.markPendingForRetry(messageId)
        _localOutgoingMap.update { current ->
            current + (
                messageId to entry.copy(
                    status = MessageStatus.PENDING,
                    errorMessage = null,
                    uploadProgress = if (entry.stagedAttachment != null || entry.recordedVoice != null) {
                        entry.uploadProgress ?: 0.02f
                    } else {
                        null
                    },
                )
                )
        }
        when (entry.messageType) {
            MessageType.TEXT -> dispatchMessage(
                messageId = messageId,
                participants = participants,
                text = entry.text,
                replyTo = entry.replyTo,
            )
            MessageType.IMAGE, MessageType.VIDEO -> dispatchMediaMessage(messageId = messageId, participants = participants)
            MessageType.VOICE -> dispatchVoiceMessage(messageId = messageId, participants = participants)
        }
    }

    private fun hydrateOfflineOutbox() {
        val queued = offlineOutbox.getQueuedForConversation(conversationId)
        if (queued.isEmpty()) return
        val restored = linkedMapOf<String, LocalOutgoingMessage>()
        for (q in queued) {
            if (_serverMessagesById.value.containsKey(q.messageId)) {
                offlineOutbox.removeConfirmed(q.messageId)
                continue
            }
            val mm = q.mediaMetadata
            val staged = if ((q.messageType == MessageType.IMAGE || q.messageType == MessageType.VIDEO) && mm != null) {
                val mediaFile = mm.localMediaPath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() }
                if (mediaFile != null || q.uploadedArtifacts != null) {
                    StagedMediaAttachment(
                        messageId = q.messageId,
                        messageType = q.messageType,
                        localMediaFile = mediaFile ?: File(mm.localMediaPath.orEmpty()),
                        localThumbnailFile = mm.localThumbnailPath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() },
                        safeFileName = mm.safeFileName,
                        fileSize = mm.fileSize,
                        mimeType = mm.mimeType,
                        durationMs = mm.durationMs,
                    )
                } else {
                    null
                }
            } else {
                null
            }
            val voice = if (q.messageType == MessageType.VOICE && mm != null) {
                val audioFile = mm.localAudioPath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() }
                if (audioFile != null || q.uploadedArtifacts != null) {
                    voiceWaveformsByMessageId[q.messageId] = mm.waveformBars
                    RecordedVoiceAttachment(
                        messageId = q.messageId,
                        localAudioFile = audioFile ?: File(mm.localAudioPath.orEmpty()),
                        safeFileName = mm.safeFileName,
                        mimeType = mm.mimeType,
                        fileSize = mm.fileSize,
                        durationMs = mm.durationMs,
                        waveformBars = mm.waveformBars,
                    )
                } else {
                    null
                }
            } else {
                null
            }
            restored[q.messageId] = LocalOutgoingMessage(
                messageId = q.messageId,
                messageType = q.messageType,
                text = q.text,
                createdAtMillis = q.createdAtMillis,
                status = q.status,
                errorMessage = q.errorMessage,
                stagedAttachment = staged,
                recordedVoice = voice,
                uploadedArtifacts = q.uploadedArtifacts,
                replyTo = q.replyTo,
            )
        }
        if (restored.isNotEmpty()) {
            _localOutgoingMap.update { existing -> restored + existing }
        }
    }

    private fun persistOutboxEntry(entry: LocalOutgoingMessage, participants: List<String>) {
        val staged = entry.stagedAttachment
        val voice = entry.recordedVoice
        val mediaMeta = when {
            staged != null -> OutboxMediaMetadata(
                localMediaPath = staged.localMediaFile.absolutePath,
                localThumbnailPath = staged.localThumbnailFile?.absolutePath,
                safeFileName = staged.safeFileName,
                mimeType = staged.mimeType,
                fileSize = staged.fileSize,
                durationMs = staged.durationMs,
            )
            voice != null -> OutboxMediaMetadata(
                localAudioPath = voice.localAudioFile.absolutePath,
                safeFileName = voice.safeFileName,
                mimeType = voice.mimeType,
                fileSize = voice.fileSize,
                durationMs = voice.durationMs,
                waveformBars = voice.waveformBars,
            )
            else -> null
        }
        offlineOutbox.enqueueOrUpdate(
            QueuedOutgoingMessage(
                messageId = entry.messageId,
                conversationId = conversationId,
                participants = participants,
                messageType = entry.messageType,
                text = entry.text,
                createdAtMillis = entry.createdAtMillis,
                status = if (entry.status == MessageStatus.FAILED) MessageStatus.FAILED else MessageStatus.PENDING,
                errorMessage = entry.errorMessage,
                replyTo = entry.replyTo,
                mediaMetadata = mediaMeta,
                uploadedArtifacts = entry.uploadedArtifacts,
            ),
        )
    }

    private fun flushPendingOfflineOutbox(participants: List<String>) {
        viewModelScope.launch {
            if (!outboxSyncMutex.tryLock()) return@launch
            try {
                val queued = offlineOutbox.getQueuedForConversation(conversationId)
                for (q in queued) {
                    if (!connectivityObserver.refreshNow()) break
                    if (_serverMessagesById.value.containsKey(q.messageId)) {
                        offlineOutbox.removeConfirmed(q.messageId)
                        continue
                    }
                    if (q.messageId in inFlightIds) continue
                    val localEntry = _localOutgoingMap.value[q.messageId] ?: continue
                    if (localEntry.status != MessageStatus.PENDING && localEntry.status != MessageStatus.FAILED) {
                        continue
                    }
                    offlineOutbox.markPendingForRetry(q.messageId)
                    _localOutgoingMap.update { map ->
                        val cur = map[q.messageId] ?: return@update map
                        map + (q.messageId to cur.copy(status = MessageStatus.PENDING, errorMessage = null))
                    }
                    when (q.messageType) {
                        MessageType.TEXT -> dispatchTextSuspend(
                            messageId = q.messageId,
                            participants = participants,
                            text = localEntry.text,
                            replyTo = localEntry.replyTo,
                        )
                        MessageType.IMAGE, MessageType.VIDEO -> dispatchMediaSuspend(
                            messageId = q.messageId,
                            participants = participants,
                        )
                        MessageType.VOICE -> dispatchVoiceSuspend(
                            messageId = q.messageId,
                            participants = participants,
                        )
                    }
                }
            } finally {
                outboxSyncMutex.unlock()
            }
        }
    }

    private fun dispatchMessage(
        messageId: String,
        participants: List<String>,
        text: String,
        replyTo: ReplyMetadata? = null,
    ) {
        viewModelScope.launch {
            dispatchTextSuspend(messageId, participants, text, replyTo)
        }
    }

    private suspend fun dispatchTextSuspend(
        messageId: String,
        participants: List<String>,
        text: String,
        replyTo: ReplyMetadata? = null,
    ) {
        if (!inFlightIds.add(messageId)) return
        try {
            val result = repository.sendTextMessage(
                messageId = messageId,
                conversationId = conversationId,
                participants = participants,
                senderId = currentUserId,
                rawText = text,
                e2eeEngine = e2eeEngine,
                peerPublicKeyBundle = peerPublicKeyState.value,
                peerPublicKeyBundles = peerDeviceKeysState.value,
                ownPublicKeyBundles = ownDeviceKeysState.value,
                replyTo = replyTo,
            )
            _verificationNonce.update { it + 1 }
            result.fold(
                onSuccess = {
                    offlineOutbox.removeConfirmed(messageId)
                    _localOutgoingMap.update { current ->
                        val existing = current[messageId] ?: return@update current
                        current + (
                            messageId to existing.copy(
                                status = MessageStatus.SENT,
                                errorMessage = null,
                            )
                            )
                    }
                },
                onFailure = { error ->
                    val safeMsg = SecurityValidator.toSafeUiErrorMessage(
                        error,
                        "Could not send message.",
                    )
                    offlineOutbox.markFailed(messageId, safeMsg)
                    _localOutgoingMap.update { current ->
                        val existing = current[messageId] ?: return@update current
                        current + (
                            messageId to existing.copy(
                                status = MessageStatus.FAILED,
                                errorMessage = safeMsg,
                            )
                            )
                    }
                },
            )
        } finally {
            inFlightIds.remove(messageId)
        }
    }

    private fun dispatchMediaMessage(
        messageId: String,
        participants: List<String>,
    ) {
        viewModelScope.launch {
            dispatchMediaSuspend(messageId, participants)
        }
    }

    private suspend fun dispatchMediaSuspend(
        messageId: String,
        participants: List<String>,
    ) {
        val initialEntry = _localOutgoingMap.value[messageId] ?: return
        val staged = initialEntry.stagedAttachment ?: return
        if (!staged.localMediaFile.exists() && initialEntry.uploadedArtifacts == null) {
            val err = "Attachment file is no longer available locally. Tap delete and re-attach."
            offlineOutbox.markFailed(messageId, err, incrementRetry = false)
            _localOutgoingMap.update { current ->
                current + (messageId to initialEntry.copy(status = MessageStatus.FAILED, errorMessage = err))
            }
            return
        }
        if (!inFlightIds.add(messageId)) return

        try {
            val result = repository.sendMediaMessage(
                appContext = appCtx,
                conversationId = conversationId,
                participants = participants,
                senderId = currentUserId,
                staged = staged,
                captionText = initialEntry.text,
                e2eeEngine = e2eeEngine,
                peerPublicKeyBundle = peerPublicKeyState.value,
                peerPublicKeyBundles = peerDeviceKeysState.value,
                ownPublicKeyBundles = ownDeviceKeysState.value,
                replyTo = initialEntry.replyTo,
                existingArtifacts = initialEntry.uploadedArtifacts,
                onUploadedArtifacts = { artifacts ->
                    offlineOutbox.updateUploadedArtifacts(messageId, artifacts)
                    _localOutgoingMap.update { current ->
                        val existing = current[messageId] ?: return@update current
                        current + (
                            messageId to existing.copy(
                                uploadedArtifacts = artifacts,
                            )
                            )
                    }
                },
                onProgress = { progress ->
                    _localOutgoingMap.update { current ->
                        val existing = current[messageId] ?: return@update current
                        current + (
                            messageId to existing.copy(
                                uploadProgress = progress.coerceIn(0f, 1f),
                            )
                            )
                    }
                },
            )
            _verificationNonce.update { it + 1 }
            result.fold(
                onSuccess = {
                    offlineOutbox.removeConfirmed(messageId)
                    _localOutgoingMap.update { current ->
                        val existing = current[messageId] ?: return@update current
                        current + (
                            messageId to existing.copy(
                                status = MessageStatus.SENT,
                                errorMessage = null,
                                uploadProgress = 1f,
                            )
                            )
                    }
                },
                onFailure = { error ->
                    val safeMsg = SecurityValidator.toSafeUiErrorMessage(
                        error,
                        "Media upload failed.",
                    )
                    _composerError.value = safeMsg
                    offlineOutbox.markFailed(messageId, safeMsg)
                    _localOutgoingMap.update { current ->
                        val existing = current[messageId] ?: return@update current
                        current + (
                            messageId to existing.copy(
                                status = MessageStatus.FAILED,
                                errorMessage = safeMsg,
                            )
                            )
                    }
                },
            )
        } finally {
            inFlightIds.remove(messageId)
        }
    }

    private fun dispatchVoiceMessage(
        messageId: String,
        participants: List<String>,
    ) {
        viewModelScope.launch {
            dispatchVoiceSuspend(messageId, participants)
        }
    }

    private suspend fun dispatchVoiceSuspend(
        messageId: String,
        participants: List<String>,
    ) {
        val initialEntry = _localOutgoingMap.value[messageId] ?: return
        val voice = initialEntry.recordedVoice ?: return
        if (!voice.localAudioFile.exists() && initialEntry.uploadedArtifacts == null) {
            val err = "Voice recording file is no longer available locally."
            offlineOutbox.markFailed(messageId, err, incrementRetry = false)
            _localOutgoingMap.update { current ->
                current + (messageId to initialEntry.copy(status = MessageStatus.FAILED, errorMessage = err))
            }
            return
        }
        if (!inFlightIds.add(messageId)) return

        try {
            val result = repository.sendVoiceMessage(
                appContext = appCtx,
                conversationId = conversationId,
                participants = participants,
                senderId = currentUserId,
                voice = voice,
                e2eeEngine = e2eeEngine,
                peerPublicKeyBundle = peerPublicKeyState.value,
                peerPublicKeyBundles = peerDeviceKeysState.value,
                ownPublicKeyBundles = ownDeviceKeysState.value,
                replyTo = initialEntry.replyTo,
                existingArtifacts = initialEntry.uploadedArtifacts,
                onUploadedArtifacts = { artifacts ->
                    offlineOutbox.updateUploadedArtifacts(messageId, artifacts)
                    _localOutgoingMap.update { current ->
                        val existing = current[messageId] ?: return@update current
                        current + (
                            messageId to existing.copy(uploadedArtifacts = artifacts)
                            )
                    }
                },
                onProgress = { progress ->
                    _localOutgoingMap.update { current ->
                        val existing = current[messageId] ?: return@update current
                        current + (
                            messageId to existing.copy(
                                uploadProgress = progress.coerceIn(0f, 1f),
                            )
                            )
                    }
                },
            )
            _verificationNonce.update { it + 1 }
            result.fold(
                onSuccess = {
                    offlineOutbox.removeConfirmed(messageId)
                    _localOutgoingMap.update { current ->
                        val existing = current[messageId] ?: return@update current
                        current + (
                            messageId to existing.copy(
                                status = MessageStatus.SENT,
                                errorMessage = null,
                                uploadProgress = 1f,
                            )
                            )
                    }
                },
                onFailure = { error ->
                    val safeMsg = SecurityValidator.toSafeUiErrorMessage(
                        error,
                        "Voice upload failed.",
                    )
                    _composerError.value = safeMsg
                    offlineOutbox.markFailed(messageId, safeMsg)
                    _localOutgoingMap.update { current ->
                        val existing = current[messageId] ?: return@update current
                        current + (
                            messageId to existing.copy(
                                status = MessageStatus.FAILED,
                                errorMessage = safeMsg,
                            )
                            )
                    }
                },
            )
        } finally {
            inFlightIds.remove(messageId)
        }
    }

    // --- Phase 14: E2EE Decryption, Encrypted Media & Key Verification ---

    private fun decryptServerMessagesBatch(incomingMessages: List<PrivateMessage>) {
        if (incomingMessages.isEmpty()) return
        viewModelScope.launch {
            val ordered = incomingMessages
                .filter { it.resolvedId.isNotBlank() && !it.isDeletedFor(currentUserId) }
                .sortedWith(
                    compareBy<PrivateMessage> { it.createdAt?.toDate()?.time ?: Long.MAX_VALUE }
                        .thenByDescending { it.resolvedId },
                )

            val newOutcomes = mutableMapOf<String, DecryptionOutcome>()
            val pendingMediaJobs = mutableListOf<Triple<PrivateMessage, com.example.crypto.E2eeMessagePayload, String>>()

            withContext(Dispatchers.Default) {
                for (msg in ordered) {
                    val id = msg.resolvedId
                    val alreadySucceeded = _decryptedOutcomesById.value[id] is DecryptionOutcome.Decrypted
                    if (alreadySucceeded && msg.encryptionVersion >= E2eeProtocolConstants.CURRENT_ENCRYPTION_VERSION) {
                        continue
                    }
                    val outcome = if (msg.deletedForEveryone || msg.encryptionVersion < E2eeProtocolConstants.CURRENT_ENCRYPTION_VERSION) {
                        DecryptionOutcome.LegacyUnencrypted
                    } else {
                        e2eeEngine.decryptMessage(msg)
                    }
                    newOutcomes[id] = outcome
                    if (outcome is DecryptionOutcome.Decrypted) {
                        val payload = outcome.payload
                        if (!payload.thumbKeyBase64.isNullOrBlank() && !msg.thumbnailURL.isNullOrBlank()) {
                            pendingMediaJobs.add(Triple(msg, payload, "thumb"))
                        }
                        if (!payload.mediaKeyBase64.isNullOrBlank() &&
                            (!msg.mediaURL.isNullOrBlank() || !msg.audioURL.isNullOrBlank())
                        ) {
                            val kind = if (msg.resolvedType == MessageType.VOICE) "voice" else "media"
                            if (kind == "voice" || msg.resolvedType == MessageType.IMAGE) {
                                // Prefetch encrypted photos and voice notes automatically; videos prefetch thumbnails and decrypt video on viewer open
                                pendingMediaJobs.add(Triple(msg, payload, kind))
                            }
                        }
                    }
                }
            }

            if (newOutcomes.isNotEmpty()) {
                _decryptedOutcomesById.update { it + newOutcomes }
                _verificationNonce.update { it + 1 }
            }

            for ((msg, payload, kind) in pendingMediaJobs) {
                launchMediaDecryption(msg, payload, kind)
            }
        }
    }

    private fun launchMediaDecryption(
        msg: PrivateMessage,
        payload: com.example.crypto.E2eeMessagePayload,
        kind: String,
    ) {
        val id = msg.resolvedId
        val keyLock = "$id:$kind"
        if (!mediaDecryptInFlightKeys.add(keyLock)) return

        val remoteUrl = when (kind) {
            "thumb" -> msg.thumbnailURL
            "voice" -> msg.audioURL ?: msg.mediaURL
            else -> msg.mediaURL
        } ?: run {
            mediaDecryptInFlightKeys.remove(keyLock)
            return
        }
        val decKey = if (kind == "thumb") payload.thumbKeyBase64 else payload.mediaKeyBase64
        val decSha = if (kind == "thumb") payload.thumbSha256Base64 else payload.mediaSha256Base64
        val targetMime = if (kind == "thumb") "image/jpeg" else payload.mimeType
        if (decKey.isNullOrBlank()) {
            mediaDecryptInFlightKeys.remove(keyLock)
            return
        }

        viewModelScope.launch {
            try {
                val res = repository.downloadAndDecryptMediaFile(
                    appContext = appCtx,
                    e2eeEngine = e2eeEngine,
                    conversationId = conversationId,
                    messageId = id,
                    kind = kind,
                    remoteUrl = remoteUrl,
                    keyBase64 = decKey,
                    sha256Base64 = decSha,
                    mimeType = targetMime,
                )
                res.fold(
                    onSuccess = { plainFile ->
                        _decryptedMediaPathsById.update { map ->
                            val cur = map[id] ?: DecryptedMediaPaths()
                            val updated = when (kind) {
                                "thumb" -> cur.copy(thumbnailPath = plainFile.absolutePath)
                                "voice" -> cur.copy(audioPath = plainFile.absolutePath, mediaDecryptFailed = false)
                                else -> cur.copy(mediaPath = plainFile.absolutePath, mediaDecryptFailed = false)
                            }
                            map + (id to updated)
                        }
                    },
                    onFailure = {
                        if (kind != "thumb") {
                            _decryptedMediaPathsById.update { map ->
                                val cur = map[id] ?: DecryptedMediaPaths()
                                map + (id to cur.copy(mediaDecryptFailed = true))
                            }
                        }
                    },
                )
            } finally {
                mediaDecryptInFlightKeys.remove(keyLock)
            }
        }
    }

    fun refreshRestoredArchiveAndDecrypt() {
        viewModelScope.launch {
            val loadedFallback = withContext(Dispatchers.IO) {
                e2eeEngine.reloadFromPersistence()
                backupPersistence.loadRestoredArchive(currentUserId)
                    ?.messages
                    ?.filter { it.conversationId == conversationId && it.messageId.isNotBlank() }
                    ?.associateBy { it.messageId }
                    ?: emptyMap()
            }
            _restoredFallbackMessages.value = loadedFallback
            val serverSnapshot = _serverMessagesById.value
            loadedFallback.values.forEach { rec ->
                if (!serverSnapshot.containsKey(rec.messageId) &&
                    !rec.deletedForEveryone &&
                    rec.encryptionVersion >= E2eeProtocolConstants.CURRENT_ENCRYPTION_VERSION
                ) {
                    val msgStub = PrivateMessage(
                        id = rec.messageId,
                        messageId = rec.messageId,
                        conversationId = rec.conversationId,
                        senderId = rec.senderId,
                        receiverId = rec.receiverId,
                        participants = rec.participants,
                        messageType = rec.messageType,
                        mediaURL = rec.mediaURL,
                        audioURL = rec.audioURL,
                        thumbnailURL = rec.thumbnailURL,
                        encryptionVersion = rec.encryptionVersion,
                    )
                    val payload = E2eeMessagePayload(
                        text = rec.text,
                        replyToPreview = rec.replyToPreview,
                        fileName = rec.fileName,
                        mimeType = rec.mimeType,
                        durationMs = rec.durationMs,
                        mediaKeyBase64 = rec.mediaKeyBase64,
                        mediaSha256Base64 = rec.mediaSha256Base64,
                        thumbKeyBase64 = rec.thumbKeyBase64,
                        thumbSha256Base64 = rec.thumbSha256Base64,
                    )
                    if (!rec.thumbKeyBase64.isNullOrBlank() && !rec.thumbnailURL.isNullOrBlank()) {
                        launchMediaDecryption(msgStub, payload, "thumb")
                    }
                    val resolvedType = MessageType.fromWireValue(rec.messageType)
                    if (!rec.mediaKeyBase64.isNullOrBlank() &&
                        (!rec.mediaURL.isNullOrBlank() || !rec.audioURL.isNullOrBlank()) &&
                        (resolvedType == MessageType.VOICE || resolvedType == MessageType.IMAGE)
                    ) {
                        val kind = if (resolvedType == MessageType.VOICE) "voice" else "media"
                        launchMediaDecryption(msgStub, payload, kind)
                    }
                }
            }
            if (serverSnapshot.isNotEmpty()) {
                decryptServerMessagesBatch(serverSnapshot.values.toList())
            }
        }
    }

    suspend fun ensureEncryptedMediaDecrypted(message: ChatDisplayMessage): Result<String> {
        if (message.isLegacyUnencrypted) {
            return Result.success(message.mediaURL ?: message.audioURL.orEmpty())
        }
        val existingPath = message.localMediaPath ?: message.localAudioPath
        if (!existingPath.isNullOrBlank() && java.io.File(existingPath).exists()) {
            return Result.success(existingPath)
        }
        val kind = if (message.messageType == MessageType.VOICE) "voice" else "media"
        val remoteUrl = (if (kind == "voice") message.audioURL else message.mediaURL)
            ?: return Result.failure(IllegalStateException("Encrypted attachment URL is missing."))
        val key = message.mediaKeyBase64
            ?: return Result.failure(IllegalStateException("Missing attachment decryption key."))
        val res = repository.downloadAndDecryptMediaFile(
            appContext = appCtx,
            e2eeEngine = e2eeEngine,
            conversationId = conversationId,
            messageId = message.messageId,
            kind = kind,
            remoteUrl = remoteUrl,
            keyBase64 = key,
            sha256Base64 = message.mediaSha256Base64,
            mimeType = message.mimeType,
        )
        return res.map { file ->
            _decryptedMediaPathsById.update { map ->
                val cur = map[message.messageId] ?: DecryptedMediaPaths()
                val updated = if (kind == "voice") {
                    cur.copy(audioPath = file.absolutePath, mediaDecryptFailed = false)
                } else {
                    cur.copy(mediaPath = file.absolutePath, mediaDecryptFailed = false)
                }
                map + (message.messageId to updated)
            }
            file.absolutePath
        }
    }

    fun markPeerVerified(verified: Boolean) {
        val peerUid = e2eeVerificationState.value.peerUid
        if (peerUid.isBlank()) return
        e2eeEngine.markPeerVerified(peerUid, verified)
        _verificationNonce.update { it + 1 }
        _transientNotice.value = if (verified) {
            "Security code marked as verified"
        } else {
            "Verification mark cleared"
        }
    }

    fun acknowledgePeerKeyChange() {
        val peerUid = e2eeVerificationState.value.peerUid
        if (peerUid.isBlank()) return
        e2eeEngine.acknowledgePeerKeyChange(peerUid)
        _verificationNonce.update { it + 1 }
    }

    fun resetE2eeSessionAndRetry() {
        val peerUid = e2eeVerificationState.value.peerUid
        if (peerUid.isBlank()) return
        viewModelScope.launch {
            e2eeEngine.resetPeerSession(peerUid)
            repository.fetchActiveDeviceKeyBundles(peerUid).onSuccess { freshList ->
                runCatching { e2eeEngine.inspectAndPinPeerDevices(peerUid, freshList) }
            }
            val failedMsgs = _serverMessagesById.value.values.toList()
            _decryptedOutcomesById.update { map ->
                map.filterValues { it !is DecryptionOutcome.Failed }
            }
            _verificationNonce.update { it + 1 }
            decryptServerMessagesBatch(failedMsgs)
            _transientNotice.value = "Encryption session reset. New messages will use updated keys."
        }
    }

    // --- Phase 8: Reply, Selection, Delete, and Notices ---

    fun startReplyToMessage(
        message: ChatDisplayMessage,
        peerDisplayName: String,
    ) {
        if (message.deletedForEveryone ||
            message.status == MessageStatus.PENDING ||
            message.status == MessageStatus.FAILED
        ) {
            return
        }
        val senderName = if (message.senderId == currentUserId) "You" else peerDisplayName
        val preview = MessageManagementHelper.buildSafeReplyPreview(
            messageType = message.messageType,
            text = message.text,
            deletedForEveryone = false,
        )
        _replyTarget.value = ReplyDraft(
            messageId = message.messageId,
            senderId = message.senderId,
            senderDisplayName = senderName,
            messageType = message.messageType,
            preview = preview,
        )
        _selectedMessageIds.value = emptySet()
    }

    fun clearReplyTarget() {
        _replyTarget.value = null
    }

    fun selectSingleMessage(messageId: String) {
        _selectedMessageIds.value = setOf(messageId)
    }

    fun toggleMessageSelection(messageId: String) {
        _selectedMessageIds.update { current ->
            if (messageId in current) current - messageId else current + messageId
        }
    }

    fun clearSelection() {
        _selectedMessageIds.value = emptySet()
    }

    fun showTransientNotice(message: String) {
        _transientNotice.value = message
    }

    fun clearTransientNotice() {
        _transientNotice.value = null
    }

    fun deleteMessagesForMe(messageIds: List<String>) {
        if (_isDeletionInProgress.value || messageIds.isEmpty()) return
        val distinctIds = messageIds.filter { it.isNotBlank() }.distinct()
        if (distinctIds.isEmpty()) return

        val serverMap = _serverMessagesById.value
        val localOnlyIds = distinctIds.filter { !serverMap.containsKey(it) }
        val serverIds = distinctIds.filter { serverMap.containsKey(it) }

        distinctIds.forEach { voicePlayer.stopIfMatches(it) }
        if (_replyTarget.value?.messageId in distinctIds) {
            _replyTarget.value = null
        }

        if (localOnlyIds.isNotEmpty()) {
            offlineOutbox.removeConfirmedBatch(localOnlyIds)
            val removedMedia = mutableListOf<StagedMediaAttachment>()
            val removedVoice = mutableListOf<RecordedVoiceAttachment>()
            _localOutgoingMap.update { local ->
                for (id in localOnlyIds) {
                    local[id]?.stagedAttachment?.let(removedMedia::add)
                    local[id]?.recordedVoice?.let(removedVoice::add)
                }
                local.filterKeys { it !in localOnlyIds }
            }
            removedMedia.forEach(MediaAttachmentManager::cleanupStaged)
            removedVoice.forEach(voiceRecorder::cleanupRecordedFile)
        }

        _selectedMessageIds.value = emptySet()

        if (serverIds.isEmpty()) {
            _transientNotice.value = "Removed from your view"
            return
        }

        viewModelScope.launch {
            _isDeletionInProgress.value = true
            val result = repository.deleteMessagesForMe(
                conversationId = conversationId,
                currentUserId = currentUserId,
                messageIds = serverIds,
            )
            _isDeletionInProgress.value = false
            result.fold(
                onSuccess = {
                    _transientNotice.value = if (serverIds.size == 1) {
                        "Message deleted for you"
                    } else {
                        "${serverIds.size} messages deleted for you"
                    }
                },
                onFailure = { err ->
                    _composerError.value = SecurityValidator.toSafeUiErrorMessage(
                        err,
                        "Failed to delete message.",
                    )
                },
            )
        }
    }

    fun deleteMessageForEveryone(messageId: String) {
        if (_isDeletionInProgress.value || messageId.isBlank()) return
        voicePlayer.stopIfMatches(messageId)
        _selectedMessageIds.value = emptySet()
        if (_replyTarget.value?.messageId == messageId) {
            _replyTarget.value = null
        }

        viewModelScope.launch {
            _isDeletionInProgress.value = true
            val result = repository.deleteMessageForEveryone(
                conversationId = conversationId,
                currentUserId = currentUserId,
                messageId = messageId,
            )
            _isDeletionInProgress.value = false
            result.fold(
                onSuccess = {
                    _transientNotice.value = "Message deleted for everyone"
                },
                onFailure = { err ->
                    _composerError.value = SecurityValidator.toSafeUiErrorMessage(
                        err,
                        "Could not delete message for everyone.",
                    )
                },
            )
        }
    }

    fun clearComposerError() {
        _composerError.value = null
    }

    private data class MessagesCombineBundle(
        val loaded: Boolean,
        val loadError: String?,
        val serverMap: Map<String, PrivateMessage>,
        val decryptedMap: Map<String, DecryptionOutcome>,
        val mediaPathsMap: Map<String, DecryptedMediaPaths>,
    )

    companion object {
        private const val TAG = "ConversationVM"
        private const val STOP_TIMEOUT_MILLIS = 5000L
        private const val MAX_MESSAGE_LENGTH = 4000

        fun previewAudioId(messageId: String): String = "preview:$messageId"
    }
}
