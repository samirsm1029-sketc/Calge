package com.example.messenger

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.auth.AuthFormValidator
import com.example.backup.AndroidKeyStoreBackupPersistence
import com.example.backup.AutoBackupPolicy
import com.example.backup.BackupArchivePayload
import com.example.backup.BackupCryptoEngine
import com.example.backup.BackupProgressPhase
import com.example.backup.BackupProgressState
import com.example.backup.BackupRepository
import com.example.backup.CloudBackupConfig
import com.example.backup.CloudBackupManifest
import com.example.backup.LocalBackupKeyVaultState
import com.example.backup.MasterKeyMaterial
import com.example.backup.RestoreCheckpoint
import com.example.backup.RestoreSummary
import com.example.crypto.AndroidKeyStoreE2eePersistence
import com.example.crypto.E2eeCryptoEngine
import com.example.crypto.SafetyNumberHelper
import com.example.data.Conversation
import com.example.data.DeviceSessionRecord
import com.example.data.DeviceType
import com.example.data.LockedChatRecord
import com.example.data.MessengerRepository
import com.example.data.NetworkConnectivityObserver
import com.example.data.NotificationPreviewFormatter
import com.example.data.PrivacySettings
import com.example.data.PrivacyVisibility
import com.example.data.SecurityValidator
import com.example.data.UiState
import com.example.data.UserDirectoryEntry
import com.example.data.UserProfile
import com.example.security.AppLockTimeoutOption
import com.example.security.AppLockVaultConfig
import com.example.security.AppLockVaultStorage
import com.example.security.PinHashHelper
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

sealed interface PinVerifyOutcome {
    data object Success : PinVerifyOutcome
    data class WrongPin(val remainingAttempts: Int) : PinVerifyOutcome
    data class LockedOut(val remainingSeconds: Long) : PinVerifyOutcome
}

data class OwnE2eeKeyInfo(
    val deviceId: String = "",
    val fingerprint: String = "",
    val keyVersion: Int = 1,
    val signedPreKeyRotatedAtMillis: Long = 0L,
    val isRotating: Boolean = false,
)

data class PendingRestorePreview(
    val manifest: CloudBackupManifest,
    val archive: BackupArchivePayload,
    val keyMaterial: MasterKeyMaterial,
)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class MessengerViewModel(
    private val appContext: Context,
    private val repository: MessengerRepository,
    private val currentUserId: String,
    backupRepository: BackupRepository? = null,
) : ViewModel() {

    private val _isRegistering = MutableStateFlow(false)
    val isRegistering: StateFlow<Boolean> = _isRegistering.asStateFlow()

    private val _registrationError = MutableStateFlow<String?>(null)
    val registrationError: StateFlow<String?> = _registrationError.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchResultsState =
        MutableStateFlow<UiState<List<UserDirectoryEntry>>>(UiState.Success(emptyList()))
    val searchResultsState: StateFlow<UiState<List<UserDirectoryEntry>>> =
        _searchResultsState.asStateFlow()

    private val _openingPeerUid = MutableStateFlow<String?>(null)
    val openingPeerUid: StateFlow<String?> = _openingPeerUid.asStateFlow()

    private val _startChatError = MutableStateFlow<String?>(null)
    val startChatError: StateFlow<String?> = _startChatError.asStateFlow()

    private val _pendingOpenConversationId = MutableStateFlow<String?>(null)
    val pendingOpenConversationId: StateFlow<String?> = _pendingOpenConversationId.asStateFlow()

    private val _isUpdatingProfile = MutableStateFlow(false)
    val isUpdatingProfile: StateFlow<Boolean> = _isUpdatingProfile.asStateFlow()

    private val _profileUpdateError = MutableStateFlow<String?>(null)
    val profileUpdateError: StateFlow<String?> = _profileUpdateError.asStateFlow()

    private val _profileUpdateSaved = MutableStateFlow(false)
    val profileUpdateSaved: StateFlow<Boolean> = _profileUpdateSaved.asStateFlow()

    private val _isUpdatingPrivacy = MutableStateFlow(false)
    val isUpdatingPrivacy: StateFlow<Boolean> = _isUpdatingPrivacy.asStateFlow()

    private val _privacyNotice = MutableStateFlow<String?>(null)
    val privacyNotice: StateFlow<String?> = _privacyNotice.asStateFlow()

    private val initialVault = AppLockVaultStorage.loadVault(appContext, currentUserId)
    private val _vaultConfig = MutableStateFlow(initialVault)
    val vaultConfig: StateFlow<AppLockVaultConfig> = _vaultConfig.asStateFlow()

    private val _isAppUnlocked = MutableStateFlow(!initialVault.appLockEnabled)
    val isAppUnlocked: StateFlow<Boolean> = _isAppUnlocked.asStateFlow()

    private val _inAppAlertBanner = MutableStateFlow<String?>(null)
    val inAppAlertBanner: StateFlow<String?> = _inAppAlertBanner.asStateFlow()

    private val _isDeletingAccount = MutableStateFlow(false)
    val isDeletingAccount: StateFlow<Boolean> = _isDeletingAccount.asStateFlow()

    private val _deleteAccountError = MutableStateFlow<String?>(null)
    val deleteAccountError: StateFlow<String?> = _deleteAccountError.asStateFlow()

    private val _sessionActionNotice = MutableStateFlow<String?>(null)
    val sessionActionNotice: StateFlow<String?> = _sessionActionNotice.asStateFlow()

    private val e2eeEngine = E2eeCryptoEngine(
        localUid = currentUserId,
        persistence = AndroidKeyStoreE2eePersistence(appContext),
    )
    private val backupPersistence = AndroidKeyStoreBackupPersistence(appContext)
    private val resolvedBackupRepo: BackupRepository = backupRepository
        ?: BackupRepository(FirebaseFirestore.getInstance(appContext.getString(R.string.firestore_database_id)))
    private val connectivityObserver = NetworkConnectivityObserver(appContext)
    val isOnlineState: StateFlow<Boolean> = connectivityObserver.isOnline
    private val _ownE2eeKeyInfo = MutableStateFlow(OwnE2eeKeyInfo())
    val ownE2eeKeyInfo: StateFlow<OwnE2eeKeyInfo> = _ownE2eeKeyInfo.asStateFlow()

    private val _localBackupVault = MutableStateFlow(backupPersistence.loadKeyVault(currentUserId))
    val localBackupVault: StateFlow<LocalBackupKeyVaultState> = _localBackupVault.asStateFlow()

    private val _backupProgressState = MutableStateFlow(BackupProgressState())
    val backupProgressState: StateFlow<BackupProgressState> = _backupProgressState.asStateFlow()

    private val _restoreCheckpointState = MutableStateFlow(backupPersistence.loadRestoreCheckpoint(currentUserId))
    val restoreCheckpointState: StateFlow<RestoreCheckpoint?> = _restoreCheckpointState.asStateFlow()

    private val _pendingRestorePreview = MutableStateFlow<PendingRestorePreview?>(null)
    val pendingRestorePreview: StateFlow<PendingRestorePreview?> = _pendingRestorePreview.asStateFlow()

    private val _lastRestoreSummary = MutableStateFlow<RestoreSummary?>(null)
    val lastRestoreSummary: StateFlow<RestoreSummary?> = _lastRestoreSummary.asStateFlow()

    private val _backupActionNotice = MutableStateFlow<String?>(null)
    val backupActionNotice: StateFlow<String?> = _backupActionNotice.asStateFlow()

    private val _backupError = MutableStateFlow<String?>(null)
    val backupError: StateFlow<String?> = _backupError.asStateFlow()

    private var didSyncDirectory = false
    private var didSyncPublicKeys = false
    private var latestPrivacySettings = PrivacySettings()
    private var latestProfilePhotoUrl: String? = null
    private var isForegrounded = false
    private var lastInteractionEpochMs = System.currentTimeMillis()
    private var heartbeatJob: Job? = null
    private var backupJob: Job? = null
    private val acknowledgedDeliveryKeys = mutableSetOf<String>()
    private val seenAlertKeys = mutableSetOf<String>()
    private val _refreshTrigger = MutableStateFlow(0)
    private var activeOpenConversationId: String? = null
    private var latestActivityTimestampMs: Long = 0L

    val profileState: StateFlow<UiState<UserProfile?>> =
        _refreshTrigger
            .flatMapLatest {
                repository.observeUserProfile(currentUserId)
                    .map<UserProfile?, UiState<UserProfile?>> { profile ->
                        if (profile != null) {
                            latestPrivacySettings = profile.resolvedPrivacySettings
                            latestProfilePhotoUrl = profile.profilePhotoURL
                            if (!didSyncDirectory) {
                                didSyncDirectory = true
                                viewModelScope.launch { repository.ensureDirectorySynced(profile) }
                            }
                        }
                        UiState.Success(profile)
                    }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val rootError = firestoreError ?: error
                        Log.w(TAG, "Error observing user profile", rootError)
                        emit(UiState.Error(SecurityValidator.toSafeUiErrorMessage(rootError, "Failed to load profile.")))
                    }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading,
            )

    val conversationsState: StateFlow<UiState<List<Conversation>>> =
        _refreshTrigger
            .flatMapLatest {
                repository.observeConversations(currentUserId)
                    .map<List<Conversation>, UiState<List<Conversation>>> { conversations ->
                        var maxActivity = latestActivityTimestampMs
                        for (conv in conversations) {
                            val act = conv.lastMessageAt?.toDate()?.time ?: conv.updatedAt?.toDate()?.time ?: 0L
                            if (act > maxActivity) maxActivity = act
                            val unread = conv.unreadCountFor(currentUserId)
                            if (unread > 0 && conv.lastMessageSenderId != currentUserId) {
                                val ackKey = "${conv.resolvedId}_${conv.lastMessageAt?.seconds ?: 0L}_$unread"
                                if (acknowledgedDeliveryKeys.add(ackKey)) {
                                    viewModelScope.launch {
                                        repository.acknowledgeDeliveredForConversation(conv.resolvedId, currentUserId)
                                    }
                                }
                            }
                        }
                        if (maxActivity > latestActivityTimestampMs) {
                            latestActivityTimestampMs = maxActivity
                        }
                        evaluateAutoBackupIfNeeded(latestActivityTimestampMs)
                        UiState.Success(conversations)
                    }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val rootError = firestoreError ?: error
                        Log.w(TAG, "Error observing private conversations", rootError)
                        emit(UiState.Error(SecurityValidator.toSafeUiErrorMessage(rootError, "Failed to load conversations.")))
                    }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading,
            )

    val lockedChatsState: StateFlow<Map<String, LockedChatRecord>> =
        _refreshTrigger
            .flatMapLatest {
                repository.observeLockedChats(currentUserId)
                    .catch { emit(emptyMap()) }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyMap(),
            )

    val activeSessionsState: StateFlow<List<DeviceSessionRecord>> =
        _refreshTrigger
            .flatMapLatest {
                repository.observeActiveSessions(currentUserId)
                    .catch { emit(emptyList()) }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyList(),
            )

    val currentSessionRevokedState: StateFlow<Boolean> =
        activeSessionsState
            .map { sessions ->
                val sid = _vaultConfig.value.deviceSessionId
                sessions.firstOrNull { it.resolvedSessionId == sid }?.revoked == true
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = false,
            )

    val ownActiveDeviceKeysState: StateFlow<List<com.example.crypto.PublicKeyBundle>> =
        _refreshTrigger
            .flatMapLatest {
                repository.observeActiveDeviceKeyBundles(currentUserId)
                    .catch { emit(emptyList()) }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyList(),
            )

    val cloudBackupConfigState: StateFlow<CloudBackupConfig?> =
        _refreshTrigger
            .flatMapLatest {
                resolvedBackupRepo.observeBackupConfig(currentUserId)
                    .catch { emit(null) }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = null,
            )

    val cloudBackupManifestsState: StateFlow<List<CloudBackupManifest>> =
        _refreshTrigger
            .flatMapLatest {
                resolvedBackupRepo.observeBackupManifests(currentUserId)
                    .catch { emit(emptyList()) }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyList(),
            )

    val peerProfilesState: StateFlow<Map<String, UserDirectoryEntry>> =
        conversationsState
            .map { state ->
                when (state) {
                    is UiState.Success -> state.data
                        .map { it.peerUidFor(currentUserId) }
                        .filter { it.isNotBlank() }
                        .distinct()
                        .sorted()
                    else -> emptyList()
                }
            }
            .distinctUntilChanged()
            .flatMapLatest { peerUids ->
                if (peerUids.isEmpty()) {
                    flowOf(emptyMap())
                } else {
                    repository.observePeerProfiles(peerUids)
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyMap(),
            )

    init {
        viewModelScope.launch {
            syncOwnPublicKeyBundle()
        }
        viewModelScope.launch {
            _searchQuery
                .map { it.trim() }
                .debounce(SEARCH_DEBOUNCE_MILLIS)
                .distinctUntilChanged()
                .collectLatest { query ->
                    if (query.isEmpty()) {
                        _searchResultsState.value = UiState.Success(emptyList())
                        return@collectLatest
                    }
                    _searchResultsState.value = UiState.Loading
                    val result = repository.searchUsers(query, currentUserId)
                    _searchResultsState.value = result.fold(
                        onSuccess = { UiState.Success(it) },
                        onFailure = {
                            UiState.Error(SecurityValidator.toSafeUiErrorMessage(it, "Search failed."))
                        },
                    )
                }
        }
        viewModelScope.launch {
            while (isActive) {
                delay(INACTIVITY_POLL_MS)
                val cfg = _vaultConfig.value
                if (cfg.appLockEnabled && _isAppUnlocked.value) {
                    if (PinHashHelper.isInactivityExpired(
                            appLockEnabled = true,
                            timeoutSeconds = cfg.inactivityTimeoutSeconds,
                            lastActiveEpochMs = lastInteractionEpochMs,
                            nowEpochMs = System.currentTimeMillis(),
                        )
                    ) {
                        lockVaultAndRelockChats()
                    }
                }
            }
        }
    }

    override fun onCleared() {
        heartbeatJob?.cancel()
        connectivityObserver.close()
        super.onCleared()
    }

    fun registerProfile(user: FirebaseUser, fullName: String, username: String) {
        viewModelScope.launch {
            _isRegistering.value = true
            _registrationError.value = null
            val result = repository.registerUserProfile(user, fullName, username)
            _isRegistering.value = false
            _registrationError.value = result.exceptionOrNull()?.let {
                SecurityValidator.toSafeUiErrorMessage(it, "Registration failed.")
            }
        }
    }

    fun onSearchQueryChanged(query: String) {
        _searchQuery.value = query
        _startChatError.value = null
        if (query.trim().isEmpty()) {
            _searchResultsState.value = UiState.Success(emptyList())
        }
    }

    fun startOrOpenConversation(peerUid: String) {
        if (_openingPeerUid.value != null) return
        viewModelScope.launch {
            _openingPeerUid.value = peerUid
            _startChatError.value = null
            val result = repository.getOrCreateConversation(
                currentUserId = currentUserId,
                peerUserId = peerUid,
            )
            _openingPeerUid.value = null
            result.fold(
                onSuccess = { conversation ->
                    _pendingOpenConversationId.value = conversation.resolvedId
                },
                onFailure = { error ->
                    _startChatError.value = SecurityValidator.toSafeUiErrorMessage(
                        error,
                        "Could not open conversation.",
                    )
                },
            )
        }
    }

    fun consumePendingConversation() {
        _pendingOpenConversationId.value = null
    }

    fun updateProfile(fullName: String, profilePhotoUrl: String?) {
        if (_isUpdatingProfile.value) return
        viewModelScope.launch {
            _isUpdatingProfile.value = true
            _profileUpdateError.value = null
            _profileUpdateSaved.value = false
            val result = repository.updateProfile(
                userId = currentUserId,
                fullName = fullName,
                profilePhotoUrl = profilePhotoUrl,
                profilePhotoVisibility = latestPrivacySettings.profilePhotoVisibility,
            )
            _isUpdatingProfile.value = false
            result.fold(
                onSuccess = { _profileUpdateSaved.value = true },
                onFailure = {
                    _profileUpdateError.value = SecurityValidator.toSafeUiErrorMessage(
                        it,
                        "Failed to update profile.",
                    )
                },
            )
        }
    }

    fun updatePrivacySettings(settings: PrivacySettings) {
        if (_isUpdatingPrivacy.value) return
        latestPrivacySettings = settings
        viewModelScope.launch {
            _isUpdatingPrivacy.value = true
            _privacyNotice.value = null
            _profileUpdateError.value = null
            val result = repository.updatePrivacySettings(
                userId = currentUserId,
                settings = settings,
                profilePhotoUrl = latestProfilePhotoUrl,
                currentlyOnline = isForegrounded,
            )
            _isUpdatingPrivacy.value = false
            result.fold(
                onSuccess = {
                    _privacyNotice.value = "Privacy settings updated"
                    if (isForegrounded) {
                        val anyVisible = settings.onlineStatusVisibility == PrivacyVisibility.EVERYONE ||
                            settings.lastSeenVisibility == PrivacyVisibility.EVERYONE
                        if (anyVisible) {
                            startPresenceHeartbeat()
                        } else {
                            heartbeatJob?.cancel()
                            heartbeatJob = null
                        }
                    }
                },
                onFailure = {
                    _profileUpdateError.value = SecurityValidator.toSafeUiErrorMessage(
                        it,
                        "Failed to update privacy settings.",
                    )
                },
            )
        }
    }

    fun retryLoad() {
        _refreshTrigger.value += 1
    }

    fun clearProfileUpdateStatus() {
        _profileUpdateError.value = null
        _profileUpdateSaved.value = false
        _privacyNotice.value = null
    }

    fun setActiveOpenConversation(conversationId: String?) {
        val previous = activeOpenConversationId
        activeOpenConversationId = conversationId
        if (previous != null && previous != conversationId && lockedChatsState.value.containsKey(previous)) {
            viewModelScope.launch {
                repository.relockTemporaryChatLeases(currentUserId, listOf(previous))
            }
        }
    }

    fun evaluateIncomingAlerts(conversations: List<Conversation>, peerMap: Map<String, UserDirectoryEntry>) {
        if (!_isAppUnlocked.value) return
        val mode = latestPrivacySettings.notificationPreviewMode
        val lockedIds = lockedChatsState.value.keys
        for (conv in conversations) {
            val unread = conv.unreadCountFor(currentUserId)
            if (unread > 0 &&
                conv.lastMessageSenderId != currentUserId &&
                conv.resolvedId != activeOpenConversationId
            ) {
                val alertKey = "${conv.resolvedId}_${conv.lastMessageAt?.seconds ?: 0L}_$unread"
                if (seenAlertKeys.add(alertKey)) {
                    val peer = peerMap[conv.peerUidFor(currentUserId)]
                    val senderLabel = peer?.fullName ?: "Private contact"
                    val formatted = NotificationPreviewFormatter.formatPreview(
                        mode = mode,
                        senderName = senderLabel,
                        messagePreview = conv.lastMessage.orEmpty(),
                        isLockedChat = conv.resolvedId in lockedIds,
                    )
                    if (!formatted.isNullOrBlank()) {
                        _inAppAlertBanner.value = formatted
                    }
                }
            }
        }
    }

    fun dismissInAppAlertBanner() {
        _inAppAlertBanner.value = null
    }

    fun recordUserInteraction() {
        lastInteractionEpochMs = System.currentTimeMillis()
    }

    fun lockVaultAndRelockChats() {
        if (_vaultConfig.value.appLockEnabled) {
            _isAppUnlocked.value = false
        }
        val lockedIds = lockedChatsState.value.keys.toList()
        if (lockedIds.isNotEmpty()) {
            viewModelScope.launch {
                repository.relockTemporaryChatLeases(currentUserId, lockedIds)
            }
        }
    }

    fun markAppVaultUnlocked() {
        lastInteractionEpochMs = System.currentTimeMillis()
        _isAppUnlocked.value = true
    }

    fun enableOrChangePin(pin: String, enableBiometric: Boolean): String? {
        val validationError = PinHashHelper.validatePinFormat(pin)
        if (validationError != null) return validationError
        val hashRecord = PinHashHelper.hashPin(pin)
        val updated = _vaultConfig.value.copy(
            appLockEnabled = true,
            pinHash = hashRecord,
            biometricEnabled = enableBiometric,
            failedAttemptCount = 0,
            lockoutUntilEpochMs = 0L,
        )
        AppLockVaultStorage.saveVault(appContext, currentUserId, updated)
        _vaultConfig.value = updated
        lastInteractionEpochMs = System.currentTimeMillis()
        _isAppUnlocked.value = true
        return null
    }

    fun disableAppLock() {
        val updated = _vaultConfig.value.copy(
            appLockEnabled = false,
            pinHash = null,
            biometricEnabled = false,
            failedAttemptCount = 0,
            lockoutUntilEpochMs = 0L,
        )
        AppLockVaultStorage.saveVault(appContext, currentUserId, updated)
        _vaultConfig.value = updated
        _isAppUnlocked.value = true
    }

    fun setBiometricUnlockEnabled(enabled: Boolean) {
        val current = _vaultConfig.value
        if (!current.appLockEnabled || current.pinHash == null) return
        val updated = current.copy(biometricEnabled = enabled)
        AppLockVaultStorage.saveVault(appContext, currentUserId, updated)
        _vaultConfig.value = updated
    }

    fun setInactivityTimeout(option: AppLockTimeoutOption) {
        val updated = _vaultConfig.value.copy(inactivityTimeoutSeconds = option.seconds)
        AppLockVaultStorage.saveVault(appContext, currentUserId, updated)
        _vaultConfig.value = updated
    }

    fun setScreenshotProtectionEnabled(enabled: Boolean) {
        val updated = _vaultConfig.value.copy(screenshotProtectionEnabled = enabled)
        AppLockVaultStorage.saveVault(appContext, currentUserId, updated)
        _vaultConfig.value = updated
    }

    fun verifyPinCandidate(candidatePin: String): PinVerifyOutcome {
        val now = System.currentTimeMillis()
        val current = _vaultConfig.value
        if (current.lockoutUntilEpochMs > now) {
            val remainingSec = ((current.lockoutUntilEpochMs - now + 999L) / 1000L).coerceAtLeast(1L)
            return PinVerifyOutcome.LockedOut(remainingSec)
        }
        val stored = current.pinHash ?: return PinVerifyOutcome.Success
        return if (PinHashHelper.verifyPin(candidatePin, stored)) {
            val reset = current.copy(failedAttemptCount = 0, lockoutUntilEpochMs = 0L)
            AppLockVaultStorage.saveVault(appContext, currentUserId, reset)
            _vaultConfig.value = reset
            lastInteractionEpochMs = now
            PinVerifyOutcome.Success
        } else {
            val nextFailures = current.failedAttemptCount + 1
            if (nextFailures >= PinHashHelper.MAX_FAILED_ATTEMPTS) {
                val until = now + PinHashHelper.LOCKOUT_COOLDOWN_MS
                val lockedOut = current.copy(failedAttemptCount = 0, lockoutUntilEpochMs = until)
                AppLockVaultStorage.saveVault(appContext, currentUserId, lockedOut)
                _vaultConfig.value = lockedOut
                PinVerifyOutcome.LockedOut(PinHashHelper.LOCKOUT_COOLDOWN_MS / 1000L)
            } else {
                val updated = current.copy(failedAttemptCount = nextFailures)
                AppLockVaultStorage.saveVault(appContext, currentUserId, updated)
                _vaultConfig.value = updated
                PinVerifyOutcome.WrongPin(PinHashHelper.MAX_FAILED_ATTEMPTS - nextFailures)
            }
        }
    }

    fun lockConversation(conversationId: String, onLocked: () -> Unit = {}) {
        viewModelScope.launch {
            val result = repository.lockConversation(currentUserId, conversationId)
            result.onSuccess { onLocked() }
        }
    }

    fun unlockPermanentConversation(conversationId: String) {
        viewModelScope.launch {
            repository.unlockAndRemoveChatLock(currentUserId, conversationId)
        }
    }

    fun prepareLockedConversationAccess(conversationId: String, onReady: () -> Unit) {
        viewModelScope.launch {
            val result = repository.grantTemporaryChatUnlock(currentUserId, conversationId)
            if (result.isSuccess) {
                onReady()
            } else {
                _sessionActionNotice.value = SecurityValidator.toSafeUiErrorMessage(
                    result.exceptionOrNull() ?: IllegalStateException("Unlock failed"),
                    "Unable to unlock protected conversation.",
                )
            }
        }
    }

    fun renameDevice(
        sessionId: String,
        deviceId: String?,
        newName: String,
    ) {
        viewModelScope.launch {
            val res = repository.renameDeviceSession(
                userId = currentUserId,
                sessionId = sessionId,
                deviceId = deviceId,
                newName = newName,
            )
            _sessionActionNotice.value = res.fold(
                onSuccess = { "Device renamed" },
                onFailure = { SecurityValidator.toSafeUiErrorMessage(it, "Could not rename device.") },
            )
        }
    }

    fun removeAuthorizedDevice(
        sessionId: String,
        deviceId: String?,
    ) {
        viewModelScope.launch {
            val res = repository.revokeDeviceAndKey(
                userId = currentUserId,
                targetSessionId = sessionId,
                targetDeviceId = deviceId,
            )
            if (res.isSuccess && !deviceId.isNullOrBlank()) {
                e2eeEngine.forgetDeviceSession(currentUserId, deviceId)
            }
            _sessionActionNotice.value = res.fold(
                onSuccess = { "Device removed and encryption keys revoked" },
                onFailure = { SecurityValidator.toSafeUiErrorMessage(it, "Could not remove device.") },
            )
        }
    }

    fun revokeRemoteSession(sessionId: String) {
        val targetDeviceId = activeSessionsState.value
            .firstOrNull { it.resolvedSessionId == sessionId }
            ?.deviceId
            ?.takeIf { it.isNotBlank() }
        removeAuthorizedDevice(sessionId = sessionId, deviceId = targetDeviceId)
    }

    fun revokeAllOtherSessions() {
        viewModelScope.launch {
            val currentSid = _vaultConfig.value.deviceSessionId
            val currentDid = e2eeEngine.ownDeviceId()
            val otherDeviceIds = activeSessionsState.value
                .filter { it.resolvedSessionId != currentSid && it.deviceId.isNotBlank() }
                .map { it.deviceId }
            val res = repository.revokeAllOtherSessions(
                userId = currentUserId,
                currentSessionId = currentSid,
                currentDeviceId = currentDid,
            )
            if (res.isSuccess) {
                otherDeviceIds.forEach { did ->
                    e2eeEngine.forgetDeviceSession(currentUserId, did)
                }
            }
            _sessionActionNotice.value = res.fold(
                onSuccess = { "Signed out and revoked keys for all other devices" },
                onFailure = { SecurityValidator.toSafeUiErrorMessage(it, "Could not revoke other devices.") },
            )
        }
    }

    fun clearSessionActionNotice() {
        _sessionActionNotice.value = null
    }

    fun rotateE2eeKeysNow() {
        if (_ownE2eeKeyInfo.value.isRotating) return
        viewModelScope.launch {
            _ownE2eeKeyInfo.value = _ownE2eeKeyInfo.value.copy(isRotating = true)
            val bundle = e2eeEngine.rotateKeysNow()
            val deviceType = detectDeviceType()
            val sid = _vaultConfig.value.deviceSessionId
            val customName = activeSessionsState.value
                .firstOrNull { it.resolvedSessionId == sid }
                ?.deviceLabel
                ?.takeIf { it.isNotBlank() }
            val res = if (customName != null) {
                repository.publishPublicKeyBundle(bundle, deviceName = customName, deviceType = deviceType)
            } else {
                repository.publishPublicKeyBundle(bundle, deviceType = deviceType)
            }
            val fingerprint = SafetyNumberHelper.shortKeyFingerprint(bundle.identityKey)
            _ownE2eeKeyInfo.value = OwnE2eeKeyInfo(
                deviceId = bundle.deviceId,
                fingerprint = fingerprint,
                keyVersion = bundle.keyVersion,
                signedPreKeyRotatedAtMillis = e2eeEngine.ownSignedPreKeyCreatedAtMillis(),
                isRotating = false,
            )
            if (sid.isNotBlank()) {
                repository.registerOrHeartbeatSession(
                    userId = currentUserId,
                    sessionId = sid,
                    deviceId = bundle.deviceId,
                    deviceType = deviceType,
                    keyFingerprint = fingerprint,
                    keyVersion = bundle.keyVersion,
                )
            }
            _sessionActionNotice.value = res.fold(
                onSuccess = { "Encryption keys rotated" },
                onFailure = { SecurityValidator.toSafeUiErrorMessage(it, "Could not publish rotated keys.") },
            )
        }
    }

    private suspend fun syncOwnPublicKeyBundle() {
        runCatching {
            val bundle = e2eeEngine.ensureInitialized(autoRotateIfStale = true)
            val fingerprint = SafetyNumberHelper.shortKeyFingerprint(bundle.identityKey)
            val deviceType = detectDeviceType()
            _ownE2eeKeyInfo.value = OwnE2eeKeyInfo(
                deviceId = bundle.deviceId,
                fingerprint = fingerprint,
                keyVersion = bundle.keyVersion,
                signedPreKeyRotatedAtMillis = e2eeEngine.ownSignedPreKeyCreatedAtMillis(),
                isRotating = false,
            )
            if (!didSyncPublicKeys) {
                didSyncPublicKeys = repository.publishPublicKeyBundle(
                    bundle = bundle,
                    deviceType = deviceType,
                ).isSuccess
            }
            val sid = _vaultConfig.value.deviceSessionId
            if (sid.isNotBlank()) {
                repository.registerOrHeartbeatSession(
                    userId = currentUserId,
                    sessionId = sid,
                    deviceId = bundle.deviceId,
                    deviceType = deviceType,
                    keyFingerprint = fingerprint,
                    keyVersion = bundle.keyVersion,
                )
            }
        }
    }

    private fun detectDeviceType(): DeviceType {
        val sw = appContext.resources.configuration.smallestScreenWidthDp
        return if (sw >= 600) DeviceType.ANDROID_TABLET else DeviceType.ANDROID_PHONE
    }

    fun deleteAccountPermanently(
        user: FirebaseUser,
        username: String,
        onDeleted: () -> Unit,
    ) {
        if (_isDeletingAccount.value) return
        viewModelScope.launch {
            _isDeletingAccount.value = true
            _deleteAccountError.value = null
            val res = repository.deleteUserAccount(user = user, username = username, appContext = appContext)
            _isDeletingAccount.value = false
            res.fold(
                onSuccess = { onDeleted() },
                onFailure = { err ->
                    _deleteAccountError.value = SecurityValidator.toSafeUiErrorMessage(
                        err,
                        "Account deletion failed. Please verify your identity and try again.",
                    )
                },
            )
        }
    }

    fun clearDeleteAccountError() {
        _deleteAccountError.value = null
    }

    suspend fun flushOfflinePresenceForSignOut() {
        isForegrounded = false
        heartbeatJob?.cancel()
        heartbeatJob = null
        val lockedIds = lockedChatsState.value.keys.toList()
        withTimeoutOrNull(1_500L) {
            repository.relockTemporaryChatLeases(currentUserId, lockedIds)
            repository.updatePresence(
                userId = currentUserId,
                isOnline = false,
                privacy = latestPrivacySettings,
            )
        }
    }

    fun setOnlineStatus(isOnline: Boolean) {
        isForegrounded = isOnline
        if (isOnline) {
            val cfg = _vaultConfig.value
            if (cfg.appLockEnabled && PinHashHelper.isInactivityExpired(
                    appLockEnabled = true,
                    timeoutSeconds = cfg.inactivityTimeoutSeconds,
                    lastActiveEpochMs = lastInteractionEpochMs,
                    nowEpochMs = System.currentTimeMillis(),
                )
            ) {
                lockVaultAndRelockChats()
            } else {
                lastInteractionEpochMs = System.currentTimeMillis()
            }
            viewModelScope.launch {
                val sid = _vaultConfig.value.deviceSessionId
                if (sid.isNotBlank()) {
                    val info = _ownE2eeKeyInfo.value
                    repository.registerOrHeartbeatSession(
                        userId = currentUserId,
                        sessionId = sid,
                        deviceId = info.deviceId.ifBlank { e2eeEngine.ownDeviceId() },
                        deviceType = detectDeviceType(),
                        keyFingerprint = info.fingerprint,
                        keyVersion = info.keyVersion.coerceAtLeast(1),
                    )
                }
            }
            startPresenceHeartbeat()
        } else {
            lastInteractionEpochMs = System.currentTimeMillis()
            heartbeatJob?.cancel()
            heartbeatJob = null
            if (_vaultConfig.value.appLockEnabled && _vaultConfig.value.inactivityTimeoutSeconds == 0L) {
                lockVaultAndRelockChats()
            }
            viewModelScope.launch {
                repository.updatePresence(
                    userId = currentUserId,
                    isOnline = false,
                    privacy = latestPrivacySettings,
                )
            }
        }
    }

    private fun startPresenceHeartbeat() {
        if (heartbeatJob?.isActive == true) return
        val anyVisible = latestPrivacySettings.onlineStatusVisibility == PrivacyVisibility.EVERYONE ||
            latestPrivacySettings.lastSeenVisibility == PrivacyVisibility.EVERYONE
        if (!anyVisible) {
            return
        }
        heartbeatJob = viewModelScope.launch {
            while (isActive && isForegrounded) {
                repository.updatePresence(
                    userId = currentUserId,
                    isOnline = true,
                    privacy = latestPrivacySettings,
                )
                delay(PRESENCE_HEARTBEAT_INTERVAL_MS)
            }
        }
    }

    // --- Phase 16: Encrypted Backup & Data Recovery ---

    fun setupOrChangeBackupPassphrase(
        passphrase: String,
        enableAutoBackup: Boolean? = null,
        onComplete: (Boolean) -> Unit = {},
    ) {
        viewModelScope.launch {
            _backupError.value = null
            _backupActionNotice.value = null
            val currentLocal = _localBackupVault.value
            val wrappedResult = kotlinx.coroutines.withContext(Dispatchers.Default) {
                BackupCryptoEngine.createOrRewrapMasterKey(
                    uid = currentUserId,
                    passphrase = passphrase,
                    existingMasterKeyBase64 = currentLocal.masterKeyBase64.takeIf { it.isNotBlank() },
                )
            }
            wrappedResult.fold(
                onSuccess = { mat ->
                    val nextAuto = enableAutoBackup ?: currentLocal.autoBackupEnabled
                    val nextVault = currentLocal.copy(
                        masterKeyBase64 = mat.masterKeyBase64,
                        wrappedMasterKeyBase64 = mat.wrappedMasterKeyBase64,
                        kdfSaltBase64 = mat.kdfSaltBase64,
                        kdfIterations = mat.kdfIterations,
                        autoBackupEnabled = nextAuto,
                    )
                    backupPersistence.saveKeyVault(currentUserId, nextVault)
                    _localBackupVault.value = nextVault
                    if (enableAutoBackup != null) {
                        resolvedBackupRepo.setAutoBackupEnabled(currentUserId, enableAutoBackup)
                    }
                    _backupActionNotice.value = if (currentLocal.masterKeyBase64.isBlank()) {
                        "Recovery passphrase saved. Your backups will be encrypted before upload."
                    } else {
                        "Recovery passphrase updated. Future backups will use the new passphrase."
                    }
                    onComplete(true)
                },
                onFailure = { err ->
                    _backupError.value = err.message ?: "Invalid recovery passphrase."
                    onComplete(false)
                },
            )
        }
    }

    fun setAutoBackupEnabled(enabled: Boolean) {
        viewModelScope.launch {
            _backupError.value = null
            _backupActionNotice.value = null
            val currentLocal = _localBackupVault.value
            if (enabled && currentLocal.toMasterKeyMaterial() == null) {
                _backupError.value = "Set up a recovery passphrase first to enable automatic encrypted backups."
                return@launch
            }
            val updated = currentLocal.copy(autoBackupEnabled = enabled)
            backupPersistence.saveKeyVault(currentUserId, updated)
            _localBackupVault.value = updated
            val res = resolvedBackupRepo.setAutoBackupEnabled(currentUserId, enabled)
            res.fold(
                onSuccess = {
                    _backupActionNotice.value = if (enabled) {
                        "Automatic encrypted backup enabled"
                    } else {
                        "Automatic cloud backup paused"
                    }
                    if (enabled) {
                        evaluateAutoBackupIfNeeded(latestActivityTimestampMs)
                    }
                },
                onFailure = { err ->
                    _backupError.value = SecurityValidator.toSafeUiErrorMessage(err, "Could not update backup setting.")
                },
            )
        }
    }

    fun startManualBackup() {
        runBackupInternal(isAutomatic = false)
    }

    fun evaluateAutoBackupIfNeeded(activityAtMillis: Long = latestActivityTimestampMs) {
        val local = _localBackupVault.value
        val cloudCfg = cloudBackupConfigState.value
        val autoEnabled = (cloudCfg?.autoBackupEnabled ?: local.autoBackupEnabled)
        val lastSuccess = maxOf(
            local.lastLocalBackupSuccessAtMillis,
            cloudCfg?.lastBackupAt?.toDate()?.time ?: 0L,
        )
        val shouldRun = AutoBackupPolicy.shouldRunAutoBackup(
            autoBackupEnabled = autoEnabled,
            hasLocalMasterKey = local.toMasterKeyMaterial() != null,
            isOnline = isOnlineState.value,
            isAppUnlocked = _isAppUnlocked.value,
            isCurrentlyRunning = _backupProgressState.value.isRunning || backupJob?.isActive == true,
            lastSuccessfulBackupAtMillis = lastSuccess,
            lastAttemptAtMillis = local.lastLocalAttemptAtMillis,
            latestActivityAtMillis = activityAtMillis,
            nowMillis = System.currentTimeMillis(),
        )
        if (shouldRun) {
            runBackupInternal(isAutomatic = true)
        }
    }

    private fun runBackupInternal(isAutomatic: Boolean) {
        if (_backupProgressState.value.isRunning || backupJob?.isActive == true) return
        val keyMaterial = _localBackupVault.value.toMasterKeyMaterial()
        if (keyMaterial == null) {
            if (!isAutomatic) {
                _backupError.value = "Set a recovery passphrase before creating an encrypted backup."
            }
            return
        }
        if (!isOnlineState.value) {
            if (!isAutomatic) {
                _backupError.value = "Connect to the internet to upload your encrypted backup."
            }
            return
        }

        val now = System.currentTimeMillis()
        val withAttempt = _localBackupVault.value.copy(lastLocalAttemptAtMillis = now)
        backupPersistence.saveKeyVault(currentUserId, withAttempt)
        _localBackupVault.value = withAttempt

        _backupError.value = null
        if (!isAutomatic) _backupActionNotice.value = null

        backupJob = viewModelScope.launch {
            try {
                val backupId = BackupRepository.newBackupId()
                val deviceId = _ownE2eeKeyInfo.value.deviceId.ifBlank { e2eeEngine.ownDeviceId() }
                val restoredFallback = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    backupPersistence.loadRestoredArchive(currentUserId)
                }

                val collectRes = resolvedBackupRepo.collectBackupArchive(
                    userId = currentUserId,
                    backupId = backupId,
                    deviceId = deviceId,
                    appLockConfig = _vaultConfig.value,
                    e2eeEngine = e2eeEngine,
                    restoredArchiveFallback = restoredFallback,
                    onProgress = { _backupProgressState.value = it },
                )
                val archive = collectRes.getOrElse { err ->
                    _backupError.value = SecurityValidator.toSafeUiErrorMessage(err, "Failed to collect backup data.")
                    return@launch
                }

                _backupProgressState.value = BackupProgressState(
                    isRunning = true,
                    isRestore = false,
                    phase = BackupProgressPhase.ENCRYPTING,
                    fraction = 0.45f,
                    detail = "Compressing and encrypting archive with AES-256-GCM…",
                )
                val bundleRes = kotlinx.coroutines.withContext(Dispatchers.Default) {
                    BackupCryptoEngine.encryptArchive(archive, keyMaterial)
                }
                val bundle = bundleRes.getOrElse { err ->
                    _backupError.value = SecurityValidator.toSafeUiErrorMessage(err, "Failed to encrypt backup archive.")
                    return@launch
                }

                val autoEnabled = cloudBackupConfigState.value?.autoBackupEnabled ?: _localBackupVault.value.autoBackupEnabled
                val uploadRes = resolvedBackupRepo.uploadEncryptedBackup(
                    userId = currentUserId,
                    archive = archive,
                    bundle = bundle,
                    autoBackupEnabled = autoEnabled,
                    onProgress = { _backupProgressState.value = it },
                )
                uploadRes.fold(
                    onSuccess = { manifest ->
                        val updated = _localBackupVault.value.copy(
                            lastLocalBackupSuccessAtMillis = System.currentTimeMillis(),
                            lastLocalAttemptAtMillis = System.currentTimeMillis(),
                        )
                        backupPersistence.saveKeyVault(currentUserId, updated)
                        _localBackupVault.value = updated
                        val sizeText = AutoBackupPolicy.formatBytes(manifest.totalSizeBytes)
                        _backupActionNotice.value = if (isAutomatic) {
                            "Automatic backup synced ($sizeText)"
                        } else {
                            "Encrypted backup completed (${manifest.messageCount} messages • $sizeText)"
                        }
                    },
                    onFailure = { err ->
                        _backupError.value = SecurityValidator.toSafeUiErrorMessage(
                            err,
                            "Backup interrupted before completion. Any previous verified backup remains intact.",
                        )
                    },
                )
            } finally {
                _backupProgressState.value = BackupProgressState()
            }
        }
    }

    fun prepareRestore(passphrase: String, targetManifest: CloudBackupManifest? = null) {
        if (_backupProgressState.value.isRunning || backupJob?.isActive == true) return
        if (passphrase.trim().isEmpty()) {
            _backupError.value = "Enter your recovery passphrase to decrypt the cloud backup."
            return
        }
        _backupError.value = null
        _backupActionNotice.value = null

        backupJob = viewModelScope.launch {
            try {
                _backupProgressState.value = BackupProgressState(
                    isRunning = true,
                    isRestore = true,
                    phase = BackupProgressPhase.PREPARING,
                    fraction = 0.08f,
                    detail = "Checking cloud backup manifest…",
                )
                val manifest = targetManifest
                    ?: resolvedBackupRepo.fetchLatestRestorableManifest(currentUserId).getOrElse { err ->
                        _backupError.value = SecurityValidator.toSafeUiErrorMessage(err, "Could not check cloud backups.")
                        return@launch
                    }
                if (manifest == null) {
                    _backupError.value = "No completed cloud backup was found for this account."
                    return@launch
                }

                val decryptedRes = resolvedBackupRepo.downloadAndDecryptBackup(
                    userId = currentUserId,
                    manifest = manifest,
                    passphrase = passphrase,
                    onProgress = { _backupProgressState.value = it },
                )
                decryptedRes.fold(
                    onSuccess = { (archive, keyMaterial) ->
                        _pendingRestorePreview.value = PendingRestorePreview(
                            manifest = manifest,
                            archive = archive,
                            keyMaterial = keyMaterial,
                        )
                    },
                    onFailure = { err ->
                        _backupError.value = SecurityValidator.toSafeUiErrorMessage(
                            err,
                            "Unable to decrypt backup. Check your recovery passphrase and try again.",
                        )
                    },
                )
            } finally {
                _backupProgressState.value = BackupProgressState()
            }
        }
    }

    fun cancelPendingRestorePreview() {
        _pendingRestorePreview.value = null
    }

    fun confirmAndApplyRestore() {
        val staged = _pendingRestorePreview.value ?: return
        if (_backupProgressState.value.isRunning || backupJob?.isActive == true) return
        _pendingRestorePreview.value = null
        _backupError.value = null
        _backupActionNotice.value = null

        backupJob = viewModelScope.launch {
            try {
                // Save recovered master key material into local AndroidKeyStore vault on this device
                val currentLocal = _localBackupVault.value
                val nextVault = currentLocal.copy(
                    masterKeyBase64 = staged.keyMaterial.masterKeyBase64,
                    wrappedMasterKeyBase64 = staged.keyMaterial.wrappedMasterKeyBase64,
                    kdfSaltBase64 = staged.keyMaterial.kdfSaltBase64,
                    kdfIterations = staged.keyMaterial.kdfIterations,
                )
                backupPersistence.saveKeyVault(currentUserId, nextVault)
                _localBackupVault.value = nextVault

                val res = resolvedBackupRepo.applyRestoredBackup(
                    userId = currentUserId,
                    archive = staged.archive,
                    e2eeEngine = e2eeEngine,
                    backupPersistence = backupPersistence,
                    existingVault = _vaultConfig.value,
                    onUpdateLocalVault = { updatedAppVault ->
                        AppLockVaultStorage.saveVault(appContext, currentUserId, updatedAppVault)
                        _vaultConfig.value = updatedAppVault
                    },
                    onProgress = { _backupProgressState.value = it },
                )
                res.fold(
                    onSuccess = { summary ->
                        _restoreCheckpointState.value = null
                        _lastRestoreSummary.value = summary
                        _backupActionNotice.value =
                            "Restored ${summary.messagesRestored} messages across ${summary.conversationsRestored} conversations" +
                            if (summary.duplicatesSkipped > 0) " (${summary.duplicatesSkipped} existing skipped)" else ""
                        retryLoad()
                    },
                    onFailure = { err ->
                        _restoreCheckpointState.value = backupPersistence.loadRestoreCheckpoint(currentUserId)
                        _backupError.value = SecurityValidator.toSafeUiErrorMessage(
                            err,
                            "Restore was interrupted. You can safely resume from the saved checkpoint.",
                        )
                    },
                )
            } finally {
                _backupProgressState.value = BackupProgressState()
            }
        }
    }

    fun discardRestoreCheckpoint() {
        viewModelScope.launch {
            backupPersistence.saveRestoreCheckpoint(currentUserId, null)
            _restoreCheckpointState.value = null
        }
    }

    fun deleteCloudBackups() {
        if (_backupProgressState.value.isRunning || backupJob?.isActive == true) return
        _backupError.value = null
        _backupActionNotice.value = null
        backupJob = viewModelScope.launch {
            _backupProgressState.value = BackupProgressState(
                isRunning = true,
                isRestore = false,
                phase = BackupProgressPhase.PREPARING,
                fraction = 0.4f,
                detail = "Deleting encrypted cloud backups…",
            )
            try {
                val res = resolvedBackupRepo.deleteAllCloudBackups(currentUserId)
                res.fold(
                    onSuccess = {
                        val clearedVault = LocalBackupKeyVaultState()
                        backupPersistence.saveKeyVault(currentUserId, clearedVault)
                        _localBackupVault.value = clearedVault
                        _backupActionNotice.value = "All cloud backups deleted"
                    },
                    onFailure = { err ->
                        _backupError.value = SecurityValidator.toSafeUiErrorMessage(err, "Failed to delete cloud backups.")
                    },
                )
            } finally {
                _backupProgressState.value = BackupProgressState()
            }
        }
    }

    fun clearBackupMessages() {
        _backupError.value = null
        _backupActionNotice.value = null
        _lastRestoreSummary.value = null
    }

    private companion object {
        const val TAG = "MessengerVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
        const val SEARCH_DEBOUNCE_MILLIS = 250L
        const val PRESENCE_HEARTBEAT_INTERVAL_MS = 45_000L
        const val INACTIVITY_POLL_MS = 10_000L
    }
}
