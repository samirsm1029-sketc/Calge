package com.example.messenger

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MicNone
import androidx.compose.material.icons.outlined.PersonSearch
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.auth.ProfileRegistrationScreen
import com.example.auth.reauthenticateWithGoogle
import com.example.auth.signOut
import com.example.backup.AutoBackupPolicy
import com.example.backup.BackupRepository
import com.example.data.Conversation
import com.example.data.ConversationIdHelper
import com.example.data.MessageManagementHelper
import com.example.data.MessageType
import com.example.data.MessengerRepository
import com.example.data.NotificationPreviewFormatter
import com.example.data.NotificationPreviewMode
import com.example.data.UiState
import com.example.data.UserDirectoryEntry
import com.example.data.UserProfile
import com.example.media.MediaAttachmentManager
import com.example.navigation.AccessRouteGuard
import com.example.security.BiometricAuthHelper
import com.example.security.BiometricCapability
import com.example.security.FlagSecureEffect
import com.example.ui.components.UserAvatar
import com.example.ui.theme.CobaltContainer
import com.example.ui.theme.CobaltPrimary
import com.example.ui.theme.ErrorContainer
import com.example.ui.theme.ErrorRed
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SoftAlabaster
import com.example.ui.theme.SubtleDivider
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

private sealed interface MessengerSubRoute {
    data object Inbox : MessengerSubRoute
    data object LockedChats : MessengerSubRoute
    data object FindPeople : MessengerSubRoute
    data object Profile : MessengerSubRoute
    data object DeviceManagement : MessengerSubRoute
    data object BackupManagement : MessengerSubRoute
    data class ConversationThread(
        val conversationId: String,
        val initialPeer: UserDirectoryEntry?,
    ) : MessengerSubRoute
}

private sealed interface PendingVaultAction {
    data object OpenLockedChats : PendingVaultAction
    data object DisableAppLock : PendingVaultAction
    data class UnlockAndOpenThread(
        val conversationId: String,
        val peer: UserDirectoryEntry?,
    ) : PendingVaultAction
    data class RemoveChatLock(val conversationId: String) : PendingVaultAction
}

@Composable
fun MessengerHomeScreen(
    currentUser: FirebaseUser,
    onLockToCalculator: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: MessengerViewModel = viewModel(
        key = currentUser.uid,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                MessengerViewModel(
                    appContext = app.applicationContext,
                    repository = MessengerRepository(db),
                    currentUserId = currentUser.uid,
                    backupRepository = BackupRepository(db),
                )
            }
        },
    )

    val profileState by viewModel.profileState.collectAsStateWithLifecycle()
    val isRegistering by viewModel.isRegistering.collectAsStateWithLifecycle()
    val registrationError by viewModel.registrationError.collectAsStateWithLifecycle()
    val conversationsState by viewModel.conversationsState.collectAsStateWithLifecycle()
    val peerProfiles by viewModel.peerProfilesState.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val searchResultsState by viewModel.searchResultsState.collectAsStateWithLifecycle()
    val openingPeerUid by viewModel.openingPeerUid.collectAsStateWithLifecycle()
    val startChatError by viewModel.startChatError.collectAsStateWithLifecycle()
    val pendingOpenConversationId by viewModel.pendingOpenConversationId.collectAsStateWithLifecycle()
    val isUpdatingProfile by viewModel.isUpdatingProfile.collectAsStateWithLifecycle()
    val profileUpdateError by viewModel.profileUpdateError.collectAsStateWithLifecycle()
    val profileUpdateSaved by viewModel.profileUpdateSaved.collectAsStateWithLifecycle()
    val isUpdatingPrivacy by viewModel.isUpdatingPrivacy.collectAsStateWithLifecycle()
    val privacyNotice by viewModel.privacyNotice.collectAsStateWithLifecycle()
    val vaultConfig by viewModel.vaultConfig.collectAsStateWithLifecycle()
    val isAppUnlocked by viewModel.isAppUnlocked.collectAsStateWithLifecycle()
    val lockedChats by viewModel.lockedChatsState.collectAsStateWithLifecycle()
    val activeSessions by viewModel.activeSessionsState.collectAsStateWithLifecycle()
    val currentSessionRevoked by viewModel.currentSessionRevokedState.collectAsStateWithLifecycle()
    val inAppAlertBanner by viewModel.inAppAlertBanner.collectAsStateWithLifecycle()
    val isDeletingAccount by viewModel.isDeletingAccount.collectAsStateWithLifecycle()
    val deleteAccountError by viewModel.deleteAccountError.collectAsStateWithLifecycle()
    val sessionActionNotice by viewModel.sessionActionNotice.collectAsStateWithLifecycle()
    val ownE2eeKeyInfo by viewModel.ownE2eeKeyInfo.collectAsStateWithLifecycle()
    val ownActiveDeviceKeys by viewModel.ownActiveDeviceKeysState.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnlineState.collectAsStateWithLifecycle()
    val localBackupVault by viewModel.localBackupVault.collectAsStateWithLifecycle()
    val cloudBackupConfig by viewModel.cloudBackupConfigState.collectAsStateWithLifecycle()
    val cloudBackupManifests by viewModel.cloudBackupManifestsState.collectAsStateWithLifecycle()
    val backupProgress by viewModel.backupProgressState.collectAsStateWithLifecycle()
    val restoreCheckpoint by viewModel.restoreCheckpointState.collectAsStateWithLifecycle()
    val pendingRestorePreview by viewModel.pendingRestorePreview.collectAsStateWithLifecycle()
    val lastRestoreSummary by viewModel.lastRestoreSummary.collectAsStateWithLifecycle()
    val backupActionNotice by viewModel.backupActionNotice.collectAsStateWithLifecycle()
    val backupError by viewModel.backupError.collectAsStateWithLifecycle()

    FlagSecureEffect(enabled = vaultConfig.screenshotProtectionEnabled)

    var biometricCapability by remember(context) {
        mutableStateOf(BiometricAuthHelper.checkCapability(context))
    }

    var lastVerifiedAtMs by remember(currentUser.uid) {
        mutableStateOf(currentUser.metadata?.lastSignInTimestamp)
    }
    var isReauthenticating by remember(currentUser.uid) { mutableStateOf(false) }
    var reauthStatusMessage by remember(currentUser.uid) { mutableStateOf<String?>(null) }
    var reauthErrorMessage by remember(currentUser.uid) { mutableStateOf<String?>(null) }

    var isSigningOut by remember(currentUser.uid) { mutableStateOf(false) }
    var showPinSetupDialog by remember(currentUser.uid) { mutableStateOf(false) }
    var afterPinSetupAction by remember(currentUser.uid) { mutableStateOf<(() -> Unit)?>(null) }
    var pendingVaultAction by remember(currentUser.uid) { mutableStateOf<PendingVaultAction?>(null) }

    var subRoute by remember(currentUser.uid) {
        mutableStateOf<MessengerSubRoute>(MessengerSubRoute.Inbox)
    }

    LaunchedEffect(currentUser.uid) {
        MediaAttachmentManager.pruneStaleCaches(context.applicationContext)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, currentUser.uid) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    biometricCapability = BiometricAuthHelper.checkCapability(context)
                    viewModel.setOnlineStatus(true)
                }
                Lifecycle.Event.ON_STOP -> viewModel.setOnlineStatus(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val handleLockToCalculator: () -> Unit = {
        viewModel.lockVaultAndRelockChats()
        viewModel.setOnlineStatus(false)
        onLockToCalculator()
    }
    val handleSignOut: () -> Unit = {
        if (!isSigningOut) {
            isSigningOut = true
            signOut(
                credentialManager = credentialManager,
                scope = scope,
                appContext = context.applicationContext,
                beforeFirebaseSignOut = viewModel::flushOfflinePresenceForSignOut,
                onSignOutComplete = { isSigningOut = false },
            )
        }
    }
    val handleReauthenticate: (() -> Unit) -> Unit = { onVerified ->
        if (!isReauthenticating) {
            isReauthenticating = true
            reauthStatusMessage = null
            reauthErrorMessage = null
            reauthenticateWithGoogle(
                context = context,
                credentialManager = credentialManager,
                onReauthSuccess = { verifiedAt ->
                    isReauthenticating = false
                    lastVerifiedAtMs = verifiedAt
                    reauthStatusMessage = context.getString(R.string.security_reauth_success)
                    onVerified()
                },
                onReauthError = { msg ->
                    isReauthenticating = false
                    reauthErrorMessage = msg
                },
                onReauthCancelled = {
                    isReauthenticating = false
                },
                scope = scope,
            )
        }
    }

    LaunchedEffect(currentSessionRevoked) {
        if (currentSessionRevoked) {
            handleSignOut()
        }
    }

    LaunchedEffect(conversationsState, peerProfiles, isAppUnlocked) {
        val list = (conversationsState as? UiState.Success)?.data ?: return@LaunchedEffect
        if (isAppUnlocked) {
            viewModel.evaluateIncomingAlerts(list, peerProfiles)
        }
    }

    LaunchedEffect(inAppAlertBanner) {
        if (inAppAlertBanner != null) {
            delay(4000L)
            viewModel.dismissInAppAlertBanner()
        }
    }

    LaunchedEffect(isAppUnlocked, lockedChats) {
        if (!isAppUnlocked) {
            val activeThreadId = (subRoute as? MessengerSubRoute.ConversationThread)?.conversationId
            if (subRoute is MessengerSubRoute.LockedChats ||
                (activeThreadId != null && activeThreadId in lockedChats.keys)
            ) {
                subRoute = MessengerSubRoute.Inbox
            }
        }
    }

    LaunchedEffect(pendingOpenConversationId) {
        val convId = pendingOpenConversationId ?: return@LaunchedEffect
        val matchedFromSearch = (searchResultsState as? UiState.Success)?.data
            ?.firstOrNull { entry ->
                entry.uid != currentUser.uid &&
                    ConversationIdHelper.deterministicId(currentUser.uid, entry.uid) == convId
            }
        viewModel.consumePendingConversation()
        if (AccessRouteGuard.canOpenConversationThread(
                unlockedBySecretExpression = true,
                authenticatedUid = currentUser.uid,
                conversationId = convId,
            )
        ) {
            if (convId in lockedChats.keys) {
                pendingVaultAction = PendingVaultAction.UnlockAndOpenThread(
                    conversationId = convId,
                    peer = matchedFromSearch,
                )
            } else {
                subRoute = MessengerSubRoute.ConversationThread(
                    conversationId = convId,
                    initialPeer = matchedFromSearch,
                )
            }
        }
    }

    when (val profState = profileState) {
        UiState.Loading -> {
            BackHandler(onBack = onLockToCalculator)
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .background(PureWhite)
                    .windowInsetsPadding(WindowInsets.safeDrawing),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(color = CobaltPrimary)
            }
            return
        }
        is UiState.Error -> {
            BackHandler(onBack = onLockToCalculator)
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .background(PureWhite)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ErrorBanner(
                        message = profState.message,
                        onRetry = viewModel::retryLoad,
                    )
                    OutlinedButton(
                        onClick = onLockToCalculator,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, HairlineBorder),
                    ) {
                        Text(stringResource(R.string.messenger_back_to_calc))
                    }
                }
            }
            return
        }
        is UiState.Success -> {
            val profile = profState.data
            if (profile == null) {
                ProfileRegistrationScreen(
                    currentUser = currentUser,
                    isSubmitting = isRegistering,
                    serverError = registrationError,
                    onRegister = { fullName, username ->
                        viewModel.registerProfile(currentUser, fullName, username)
                    },
                    onSignOut = {
                        signOut(
                            credentialManager = credentialManager,
                            scope = scope,
                            appContext = context.applicationContext,
                        )
                    },
                    onBackToCalculator = onLockToCalculator,
                    modifier = modifier,
                )
                return
            }

            Box(
                modifier = modifier
                    .fillMaxSize()
                    .pointerInput(currentUser.uid) {
                        awaitEachGesture {
                            awaitPointerEvent(pass = PointerEventPass.Initial)
                            viewModel.recordUserInteraction()
                        }
                    },
            ) {
                AnimatedContent(
                    targetState = subRoute,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "MessengerSubNavigation",
                ) { activeRoute ->
                    when (activeRoute) {
                        MessengerSubRoute.Inbox -> {
                            AuthenticatedMessengerInbox(
                                profile = profile,
                                conversationsState = conversationsState,
                                lockedChatIds = lockedChats.keys,
                                peerProfiles = peerProfiles,
                                isOnline = isOnline,
                                onOpenFindPeople = {
                                    subRoute = MessengerSubRoute.FindPeople
                                },
                                onOpenLockedChats = {
                                    if (vaultConfig.appLockEnabled) {
                                        pendingVaultAction = PendingVaultAction.OpenLockedChats
                                    } else {
                                        subRoute = MessengerSubRoute.LockedChats
                                    }
                                },
                                onOpenProfile = {
                                    viewModel.clearProfileUpdateStatus()
                                    reauthStatusMessage = null
                                    reauthErrorMessage = null
                                    subRoute = MessengerSubRoute.Profile
                                },
                                onOpenConversation = { conversation, peer ->
                                    if (AccessRouteGuard.canOpenConversationThread(
                                            unlockedBySecretExpression = true,
                                            authenticatedUid = profile.uid,
                                            conversationId = conversation.resolvedId,
                                        )
                                    ) {
                                        subRoute = MessengerSubRoute.ConversationThread(
                                            conversationId = conversation.resolvedId,
                                            initialPeer = peer,
                                        )
                                    }
                                },
                                onRetryConversations = viewModel::retryLoad,
                                onLockToCalculator = handleLockToCalculator,
                            )
                        }
                        MessengerSubRoute.LockedChats -> {
                            val allConvs = (conversationsState as? UiState.Success)?.data.orEmpty()
                            val lockedList = remember(allConvs, lockedChats) {
                                allConvs.filter { it.resolvedId in lockedChats.keys }
                            }
                            LockedChatsScreen(
                                currentUserId = profile.uid,
                                lockedConversations = lockedList,
                                peerProfiles = peerProfiles,
                                screenshotProtectionEnabled = vaultConfig.screenshotProtectionEnabled,
                                onOpenLockedConversation = { conversation, peer ->
                                    if (AccessRouteGuard.canOpenConversationThread(
                                            unlockedBySecretExpression = true,
                                            authenticatedUid = profile.uid,
                                            conversationId = conversation.resolvedId,
                                        )
                                    ) {
                                        viewModel.prepareLockedConversationAccess(conversation.resolvedId) {
                                            subRoute = MessengerSubRoute.ConversationThread(
                                                conversationId = conversation.resolvedId,
                                                initialPeer = peer,
                                            )
                                        }
                                    }
                                },
                                onUnlockConversation = { conversationId ->
                                    viewModel.unlockPermanentConversation(conversationId)
                                },
                                onBack = { subRoute = MessengerSubRoute.Inbox },
                            )
                        }
                        MessengerSubRoute.FindPeople -> {
                            FindPeopleScreen(
                                query = searchQuery,
                                searchResultsState = searchResultsState,
                                openingPeerUid = openingPeerUid,
                                startChatError = startChatError,
                                onQueryChange = viewModel::onSearchQueryChanged,
                                onStartChat = viewModel::startOrOpenConversation,
                                onBack = { subRoute = MessengerSubRoute.Inbox },
                            )
                        }
                        MessengerSubRoute.Profile -> {
                            ProfileScreen(
                                profile = profile,
                                isUpdating = isUpdatingProfile,
                                serverError = profileUpdateError,
                                isSaved = profileUpdateSaved,
                                isUpdatingPrivacy = isUpdatingPrivacy,
                                privacyNotice = privacyNotice,
                                sessionSignInTimestampMs = currentUser.metadata?.lastSignInTimestamp,
                                lastVerifiedAtMs = lastVerifiedAtMs,
                                isReauthenticating = isReauthenticating,
                                reauthStatusMessage = reauthStatusMessage,
                                reauthErrorMessage = reauthErrorMessage,
                                vaultConfig = vaultConfig,
                                biometricCapability = biometricCapability,
                                activeSessions = activeSessions,
                                sessionActionNotice = sessionActionNotice,
                                ownE2eeKeyInfo = ownE2eeKeyInfo,
                                onRotateE2eeKeys = viewModel::rotateE2eeKeysNow,
                                isDeletingAccount = isDeletingAccount,
                                deleteAccountError = deleteAccountError,
                                onRequestEnableOrChangePin = {
                                    afterPinSetupAction = null
                                    showPinSetupDialog = true
                                },
                                onRequestDisableAppLock = {
                                    pendingVaultAction = PendingVaultAction.DisableAppLock
                                },
                                onToggleBiometricUnlock = viewModel::setBiometricUnlockEnabled,
                                onSelectInactivityTimeout = viewModel::setInactivityTimeout,
                                onToggleScreenshotProtection = viewModel::setScreenshotProtectionEnabled,
                                onRevokeSession = viewModel::revokeRemoteSession,
                                onRevokeAllOtherSessions = viewModel::revokeAllOtherSessions,
                                onClearSessionNotice = viewModel::clearSessionActionNotice,
                                onOpenDeviceManagement = {
                                    viewModel.clearSessionActionNotice()
                                    subRoute = MessengerSubRoute.DeviceManagement
                                },
                                backupSubtitle = run {
                                    val lastMs = maxOf(
                                        cloudBackupConfig?.lastBackupAt?.toDate()?.time ?: 0L,
                                        localBackupVault.lastLocalBackupSuccessAtMillis,
                                    )
                                    val sizeBytes = cloudBackupConfig?.lastBackupSizeBytes ?: 0L
                                    if (lastMs > 0L) {
                                        val timeStr = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                            .format(Date(lastMs))
                                        stringResource(
                                            R.string.backup_mgmt_open_subtitle_last,
                                            timeStr,
                                            AutoBackupPolicy.formatBytes(sizeBytes),
                                        )
                                    } else {
                                        null
                                    }
                                },
                                onOpenBackupManagement = {
                                    viewModel.clearBackupMessages()
                                    subRoute = MessengerSubRoute.BackupManagement
                                },
                                onDeleteAccountConfirmed = {
                                    viewModel.deleteAccountPermanently(
                                        user = currentUser,
                                        username = profile.username,
                                        onDeleted = {
                                            signOut(
                                                credentialManager = credentialManager,
                                                scope = scope,
                                                appContext = context.applicationContext,
                                                onSignOutComplete = { onLockToCalculator() },
                                            )
                                        },
                                    )
                                },
                                onClearDeleteAccountError = viewModel::clearDeleteAccountError,
                                onSaveProfile = viewModel::updateProfile,
                                onUpdatePrivacySettings = viewModel::updatePrivacySettings,
                                onReauthenticate = handleReauthenticate,
                                isSigningOut = isSigningOut,
                                onSignOut = handleSignOut,
                                onBack = {
                                    viewModel.clearProfileUpdateStatus()
                                    viewModel.clearSessionActionNotice()
                                    reauthStatusMessage = null
                                    reauthErrorMessage = null
                                    subRoute = MessengerSubRoute.Inbox
                                },
                            )
                        }
                        MessengerSubRoute.DeviceManagement -> {
                            val effectiveVerifiedAtMs = maxOf(
                                currentUser.metadata?.lastSignInTimestamp ?: 0L,
                                lastVerifiedAtMs ?: 0L,
                            ).takeIf { it > 0L }
                            DeviceManagementScreen(
                                sessions = activeSessions,
                                activeDeviceKeys = ownActiveDeviceKeys,
                                currentSessionId = vaultConfig.deviceSessionId,
                                currentDeviceId = ownE2eeKeyInfo.deviceId,
                                isOnline = isOnline,
                                ownE2eeKeyInfo = ownE2eeKeyInfo,
                                sessionActionNotice = sessionActionNotice,
                                lastVerifiedAtMs = effectiveVerifiedAtMs,
                                screenshotProtectionEnabled = vaultConfig.screenshotProtectionEnabled,
                                onRenameDevice = viewModel::renameDevice,
                                onRemoveDevice = viewModel::removeAuthorizedDevice,
                                onRevokeAllOtherDevices = viewModel::revokeAllOtherSessions,
                                onRotateE2eeKeys = viewModel::rotateE2eeKeysNow,
                                onReauthenticate = handleReauthenticate,
                                onClearNotice = viewModel::clearSessionActionNotice,
                                onBack = {
                                    viewModel.clearSessionActionNotice()
                                    subRoute = MessengerSubRoute.Profile
                                },
                            )
                        }
                        MessengerSubRoute.BackupManagement -> {
                            val effectiveVerifiedAtMs = maxOf(
                                currentUser.metadata?.lastSignInTimestamp ?: 0L,
                                lastVerifiedAtMs ?: 0L,
                            ).takeIf { it > 0L }
                            BackupManagementScreen(
                                localBackupVault = localBackupVault,
                                cloudConfig = cloudBackupConfig,
                                manifests = cloudBackupManifests,
                                progressState = backupProgress,
                                restoreCheckpoint = restoreCheckpoint,
                                pendingRestorePreview = pendingRestorePreview,
                                lastRestoreSummary = lastRestoreSummary,
                                actionNotice = backupActionNotice,
                                errorMessage = backupError,
                                isOnline = isOnline,
                                lastVerifiedAtMs = effectiveVerifiedAtMs,
                                screenshotProtectionEnabled = vaultConfig.screenshotProtectionEnabled,
                                onSetAutoBackupEnabled = viewModel::setAutoBackupEnabled,
                                onSetupOrChangePassphrase = viewModel::setupOrChangeBackupPassphrase,
                                onStartManualBackup = viewModel::startManualBackup,
                                onPrepareRestore = viewModel::prepareRestore,
                                onConfirmRestore = viewModel::confirmAndApplyRestore,
                                onCancelRestorePreview = viewModel::cancelPendingRestorePreview,
                                onDiscardCheckpoint = viewModel::discardRestoreCheckpoint,
                                onDeleteCloudBackups = viewModel::deleteCloudBackups,
                                onReauthenticate = handleReauthenticate,
                                onClearMessages = viewModel::clearBackupMessages,
                                onBack = {
                                    viewModel.clearBackupMessages()
                                    subRoute = MessengerSubRoute.Profile
                                },
                            )
                        }
                        is MessengerSubRoute.ConversationThread -> {
                            if (!AccessRouteGuard.canOpenConversationThread(
                                    unlockedBySecretExpression = true,
                                    authenticatedUid = profile.uid,
                                    conversationId = activeRoute.conversationId,
                                )
                            ) {
                                LaunchedEffect(activeRoute.conversationId) {
                                    subRoute = MessengerSubRoute.Inbox
                                }
                            } else {
                                val fallbackPeer = activeRoute.initialPeer
                                    ?: peerProfiles.values.firstOrNull { entry ->
                                        entry.uid != profile.uid &&
                                            ConversationIdHelper.deterministicId(profile.uid, entry.uid) ==
                                            activeRoute.conversationId
                                    }
                                val isCurrentlyLocked = activeRoute.conversationId in lockedChats
                                ConversationScreen(
                                    currentUserId = profile.uid,
                                    conversationId = activeRoute.conversationId,
                                    initialPeerProfile = fallbackPeer,
                                    readReceiptsEnabled = profile.resolvedPrivacySettings.readReceiptsEnabled,
                                    isLockedChat = isCurrentlyLocked,
                                    screenshotProtectionEnabled = vaultConfig.screenshotProtectionEnabled,
                                    onToggleChatLock = {
                                        if (isCurrentlyLocked) {
                                            if (vaultConfig.appLockEnabled) {
                                                pendingVaultAction = PendingVaultAction.RemoveChatLock(
                                                    activeRoute.conversationId,
                                                )
                                            } else {
                                                viewModel.unlockPermanentConversation(activeRoute.conversationId)
                                            }
                                        } else if (!vaultConfig.appLockEnabled) {
                                            afterPinSetupAction = {
                                                viewModel.lockConversation(activeRoute.conversationId) {
                                                    subRoute = MessengerSubRoute.Inbox
                                                }
                                            }
                                            showPinSetupDialog = true
                                        } else {
                                            viewModel.lockConversation(activeRoute.conversationId) {
                                                subRoute = MessengerSubRoute.Inbox
                                            }
                                        }
                                    },
                                    onThreadActiveChanged = { isActive ->
                                        viewModel.setActiveOpenConversation(
                                            if (isActive) activeRoute.conversationId else null,
                                        )
                                    },
                                    onBack = {
                                        subRoute = if (isCurrentlyLocked) {
                                            MessengerSubRoute.LockedChats
                                        } else {
                                            MessengerSubRoute.Inbox
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                if (isAppUnlocked) {
                    InAppNotificationBanner(
                        bannerText = inAppAlertBanner,
                        onDismiss = viewModel::dismissInAppAlertBanner,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }

                if (vaultConfig.appLockEnabled && !isAppUnlocked) {
                    AppLockGateScreen(
                        biometricEnabled = vaultConfig.biometricEnabled,
                        biometricCapability = biometricCapability,
                        lockoutUntilEpochMs = vaultConfig.lockoutUntilEpochMs,
                        screenshotProtectionEnabled = vaultConfig.screenshotProtectionEnabled,
                        onVerifyPin = viewModel::verifyPinCandidate,
                        onUnlockSuccess = viewModel::markAppVaultUnlocked,
                        onReturnToCalculator = handleLockToCalculator,
                    )
                }
            }

            if (showPinSetupDialog) {
                PinSetupDialog(
                    isChangingExisting = vaultConfig.appLockEnabled && vaultConfig.pinHash != null,
                    biometricAvailable = biometricCapability == BiometricCapability.AVAILABLE,
                    initialBiometricEnabled = vaultConfig.biometricEnabled,
                    screenshotProtectionEnabled = vaultConfig.screenshotProtectionEnabled,
                    onSavePin = { newPin, enableBio ->
                        val err = viewModel.enableOrChangePin(newPin, enableBio)
                        if (err == null) {
                            afterPinSetupAction?.invoke()
                            afterPinSetupAction = null
                        }
                        err
                    },
                    onDismiss = {
                        showPinSetupDialog = false
                        afterPinSetupAction = null
                    },
                )
            }

            pendingVaultAction?.let { action ->
                val promptBody = when (action) {
                    PendingVaultAction.OpenLockedChats ->
                        stringResource(R.string.pin_verify_locked_chats_body)
                    PendingVaultAction.DisableAppLock ->
                        stringResource(R.string.pin_verify_disable_lock_body)
                    is PendingVaultAction.UnlockAndOpenThread,
                    is PendingVaultAction.RemoveChatLock,
                    -> stringResource(R.string.pin_verify_chat_lock_body)
                }
                VaultVerifyDialog(
                    promptBody = promptBody,
                    biometricEnabled = vaultConfig.biometricEnabled,
                    biometricCapability = biometricCapability,
                    lockoutUntilEpochMs = vaultConfig.lockoutUntilEpochMs,
                    screenshotProtectionEnabled = vaultConfig.screenshotProtectionEnabled,
                    onVerifyPin = viewModel::verifyPinCandidate,
                    onVerified = {
                        pendingVaultAction = null
                        when (action) {
                            PendingVaultAction.OpenLockedChats -> {
                                subRoute = MessengerSubRoute.LockedChats
                            }
                            PendingVaultAction.DisableAppLock -> {
                                viewModel.disableAppLock()
                            }
                            is PendingVaultAction.UnlockAndOpenThread -> {
                                viewModel.prepareLockedConversationAccess(action.conversationId) {
                                    subRoute = MessengerSubRoute.ConversationThread(
                                        conversationId = action.conversationId,
                                        initialPeer = action.peer,
                                    )
                                }
                            }
                            is PendingVaultAction.RemoveChatLock -> {
                                viewModel.unlockPermanentConversation(action.conversationId)
                            }
                        }
                    },
                    onDismiss = { pendingVaultAction = null },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AuthenticatedMessengerInbox(
    profile: UserProfile,
    conversationsState: UiState<List<Conversation>>,
    lockedChatIds: Set<String>,
    peerProfiles: Map<String, UserDirectoryEntry>,
    isOnline: Boolean,
    onOpenFindPeople: () -> Unit,
    onOpenLockedChats: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenConversation: (Conversation, UserDirectoryEntry?) -> Unit,
    onRetryConversations: () -> Unit,
    onLockToCalculator: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onLockToCalculator)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = PureWhite,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            Column(modifier = Modifier.background(PureWhite)) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = PureWhite,
                        titleContentColor = InkPrimary,
                    ),
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(onClick = onOpenProfile)
                                .padding(vertical = 4.dp, horizontal = 2.dp)
                                .testTag("messenger_header_profile"),
                        ) {
                            UserAvatar(
                                fullName = profile.fullName,
                                photoUrl = profile.profilePhotoURL,
                                size = 38.dp,
                                textStyle = MaterialTheme.typography.labelLarge,
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = stringResource(R.string.messenger_title),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "@${profile.username}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                    ),
                                    color = CobaltPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = onOpenFindPeople,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("messenger_find_people_action"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PersonSearch,
                                contentDescription = stringResource(R.string.messenger_find_people),
                                tint = InkPrimary,
                            )
                        }
                        IconButton(
                            onClick = onOpenProfile,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("messenger_settings_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Settings,
                                contentDescription = stringResource(R.string.messenger_profile_settings),
                                tint = InkSecondary,
                            )
                        }
                        IconButton(
                            onClick = onLockToCalculator,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("messenger_lock_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = stringResource(R.string.messenger_lock_vault),
                                tint = CobaltPrimary,
                            )
                        }
                    },
                )
                HorizontalDivider(color = SubtleDivider)
                if (!isOnline) {
                    Surface(
                        color = ErrorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("inbox_offline_banner"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CloudOff,
                                contentDescription = null,
                                tint = ErrorRed,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(R.string.offline_banner_inbox),
                                style = MaterialTheme.typography.labelMedium,
                                color = ErrorRed,
                            )
                        }
                    }
                }
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onOpenFindPeople,
                containerColor = CobaltPrimary,
                contentColor = PureWhite,
                shape = RoundedCornerShape(18.dp),
                elevation = FloatingActionButtonDefaults.elevation(
                    defaultElevation = 2.dp,
                    pressedElevation = 4.dp,
                ),
                modifier = Modifier.testTag("messenger_find_people_fab"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.PersonSearch,
                    contentDescription = stringResource(R.string.messenger_find_people),
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(PureWhite)
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            when (val state = conversationsState) {
                UiState.Loading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = CobaltPrimary)
                    }
                }
                is UiState.Error -> {
                    Box(
                        modifier = Modifier
                            .widthIn(max = 600.dp)
                            .fillMaxSize()
                            .padding(20.dp),
                    ) {
                        ErrorBanner(
                            message = state.message,
                            onRetry = onRetryConversations,
                        )
                    }
                }
                is UiState.Success -> {
                    val visibleConversations = remember(state.data, lockedChatIds) {
                        state.data.filter { it.resolvedId !in lockedChatIds }
                    }
                    val lockedCount = lockedChatIds.size
                    val previewMode = profile.resolvedPrivacySettings.notificationPreviewMode

                    if (visibleConversations.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .widthIn(max = 600.dp)
                                .fillMaxSize()
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            if (lockedCount > 0) {
                                LockedChatsVaultBanner(
                                    lockedCount = lockedCount,
                                    onClick = onOpenLockedChats,
                                )
                            }
                            EmptyMessengerCard(onOpenFindPeople = onOpenFindPeople)
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .widthIn(max = 600.dp)
                                .fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 12.dp,
                                bottom = 92.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            if (lockedCount > 0) {
                                item(key = "locked_chats_vault_banner") {
                                    Column {
                                        LockedChatsVaultBanner(
                                            lockedCount = lockedCount,
                                            onClick = onOpenLockedChats,
                                        )
                                        Spacer(modifier = Modifier.height(10.dp))
                                    }
                                }
                            }
                            itemsIndexed(
                                items = visibleConversations,
                                key = { _, item -> item.resolvedId },
                            ) { index, conversation ->
                                val peerUid = conversation.peerUidFor(profile.uid)
                                val peer = peerProfiles[peerUid]
                                Column(modifier = Modifier.animateItem()) {
                                    ConversationListItem(
                                        conversation = conversation,
                                        peer = peer,
                                        currentUserId = profile.uid,
                                        previewMode = previewMode,
                                        onClick = { onOpenConversation(conversation, peer) },
                                    )
                                    if (index < visibleConversations.lastIndex) {
                                        HorizontalDivider(
                                            color = SubtleDivider,
                                            modifier = Modifier.padding(start = 74.dp, end = 8.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LockedChatsVaultBanner(
    lockedCount: Int,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = SoftAlabaster,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .minimumInteractiveComponentSize()
            .testTag("locked_chats_vault_banner"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = CobaltContainer,
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = null,
                        tint = CobaltPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.locked_chats_banner_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = InkPrimary,
                )
                Text(
                    text = stringResource(R.string.locked_chats_banner_count, lockedCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                )
            }
            Icon(
                imageVector = Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = InkMuted,
            )
        }
    }
}

@Composable
private fun EmptyMessengerCard(
    onOpenFindPeople: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = SoftAlabaster,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("messenger_empty_state_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CobaltContainer,
                modifier = Modifier.size(52.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.PersonSearch,
                        contentDescription = null,
                        tint = CobaltPrimary,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = stringResource(R.string.messenger_conversations_empty_title),
                style = MaterialTheme.typography.titleLarge,
                color = InkPrimary,
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.messenger_conversations_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = InkSecondary,
            )

            Spacer(modifier = Modifier.height(18.dp))

            Button(
                onClick = onOpenFindPeople,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CobaltPrimary,
                    contentColor = PureWhite,
                ),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("messenger_empty_find_people_button"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.PersonSearch,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.messenger_find_people),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun ConversationListItem(
    conversation: Conversation,
    peer: UserDirectoryEntry?,
    currentUserId: String,
    previewMode: NotificationPreviewMode,
    onClick: () -> Unit,
) {
    val displayName = peer?.fullName?.takeIf { it.isNotBlank() } ?: "Private Contact"
    val usernameLabel = peer?.username?.takeIf { it.isNotBlank() }?.let { "@$it" }
    val unreadCount = conversation.unreadCountFor(currentUserId)
    val timeLabel = formatActivityTimestamp(
        conversation.lastMessageAt ?: conversation.updatedAt ?: conversation.createdAt,
    )
    val formattedSubtitle = NotificationPreviewFormatter.formatInboxSubtitle(
        mode = previewMode,
        rawLastMessage = conversation.lastMessage,
        isLockedChat = false,
    )
    val previewText = when {
        conversation.lastMessage.isNullOrBlank() || formattedSubtitle.isNullOrBlank() ->
            stringResource(R.string.messenger_no_messages_yet)
        previewMode == NotificationPreviewMode.SHOW_FULL &&
            conversation.lastMessageSenderId == currentUserId ->
            stringResource(R.string.messenger_you_prefix, formattedSubtitle)
        else -> formattedSubtitle
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = PureWhite,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag("conversation_card_${conversation.resolvedId}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UserAvatar(
                fullName = displayName,
                photoUrl = peer?.visiblePhotoUrl,
                size = 50.dp,
            )

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = if (unreadCount > 0) FontWeight.Bold else FontWeight.SemiBold,
                        ),
                        color = InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (usernameLabel != null) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = usernameLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                            ),
                            color = InkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                val lastType = conversation.resolvedLastMessageType
                val isDeletedPreview = conversation.lastMessage == MessageManagementHelper.DELETED_MESSAGE_PLACEHOLDER
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (previewMode == NotificationPreviewMode.SHOW_FULL &&
                        !isDeletedPreview &&
                        (lastType == MessageType.IMAGE || lastType == MessageType.VIDEO || lastType == MessageType.VOICE)
                    ) {
                        Icon(
                            imageVector = when (lastType) {
                                MessageType.VIDEO -> Icons.Outlined.Videocam
                                MessageType.VOICE -> Icons.Outlined.MicNone
                                else -> Icons.Outlined.Photo
                            },
                            contentDescription = null,
                            tint = if (unreadCount > 0) CobaltPrimary else InkSecondary,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                    }
                    Text(
                        text = previewText,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = if (unreadCount > 0) FontWeight.Medium else FontWeight.Normal,
                            fontStyle = if (isDeletedPreview) FontStyle.Italic else FontStyle.Normal,
                        ),
                        color = when {
                            isDeletedPreview -> InkMuted
                            unreadCount > 0 -> InkPrimary
                            else -> InkSecondary
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.Center,
            ) {
                if (timeLabel.isNotEmpty()) {
                    Text(
                        text = timeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (unreadCount > 0) CobaltPrimary else InkMuted,
                    )
                }
                if (unreadCount > 0) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        shape = CircleShape,
                        color = CobaltPrimary,
                        modifier = Modifier.testTag("unread_badge_${conversation.resolvedId}"),
                    ) {
                        Text(
                            text = if (unreadCount > 99) "99+" else unreadCount.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = PureWhite,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ErrorBanner(
    message: String,
    onRetry: (() -> Unit)? = null,
) {
    Surface(
        color = ErrorContainer,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = ErrorRed,
                modifier = Modifier.weight(1f),
            )
            if (onRetry != null) {
                OutlinedButton(
                    onClick = onRetry,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.35f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("messenger_error_retry_button"),
                ) {
                    Text(
                        text = stringResource(R.string.messenger_retry),
                        style = MaterialTheme.typography.labelMedium,
                        color = ErrorRed,
                    )
                }
            }
        }
    }
}

private fun formatActivityTimestamp(timestamp: Timestamp?): String {
    val date: Date = timestamp?.toDate() ?: return ""
    return if (DateUtils.isToday(date.time)) {
        DateFormat.getTimeInstance(DateFormat.SHORT).format(date)
    } else {
        DateFormat.getDateInstance(DateFormat.SHORT).format(date)
    }
}
