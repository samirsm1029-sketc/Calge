package com.example.messenger

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest
import com.example.R
import com.example.crypto.E2eeVerificationState
import com.example.data.MessageManagementHelper
import com.example.data.MessageStatus
import com.example.data.MessageType
import com.example.data.MessengerRepository
import com.example.data.PrivacyVisibility
import com.example.data.UiState
import com.example.data.UserDirectoryEntry
import com.example.media.MediaValidator
import com.example.media.VoicePlaybackState
import com.example.media.VoiceRecordingState
import com.example.security.FlagSecureEffect
import com.example.ui.components.UserAvatar
import com.example.ui.theme.CobaltContainer
import com.example.ui.theme.CobaltPrimary
import com.example.ui.theme.CoolMistSurface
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
import com.example.ui.theme.SuccessGreen
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationScreen(
    currentUserId: String,
    conversationId: String,
    initialPeerProfile: UserDirectoryEntry?,
    readReceiptsEnabled: Boolean = true,
    isLockedChat: Boolean = false,
    screenshotProtectionEnabled: Boolean = true,
    onToggleChatLock: () -> Unit = {},
    onThreadActiveChanged: (Boolean) -> Unit = {},
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    FlagSecureEffect(enabled = screenshotProtectionEnabled)

    DisposableEffect(conversationId) {
        onThreadActiveChanged(true)
        onDispose {
            onThreadActiveChanged(false)
        }
    }

    val viewModel: ConversationViewModel = viewModel(
        key = "${currentUserId}_$conversationId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                ConversationViewModel(
                    application = app,
                    repository = MessengerRepository(db),
                    currentUserId = currentUserId,
                    conversationId = conversationId,
                )
            }
        },
    )

    LaunchedEffect(viewModel, readReceiptsEnabled) {
        viewModel.updateReadReceiptsEnabled(readReceiptsEnabled)
    }



    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                viewModel.onLifecycleStop()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val conversationState by viewModel.conversationState.collectAsStateWithLifecycle()
    val observedPeer by viewModel.peerProfileState.collectAsStateWithLifecycle()
    val messagesState by viewModel.messagesUiState.collectAsStateWithLifecycle()
    val hasMoreOlder by viewModel.hasMoreOlder.collectAsStateWithLifecycle()
    val isLoadingOlder by viewModel.isLoadingOlder.collectAsStateWithLifecycle()
    val composerError by viewModel.composerError.collectAsStateWithLifecycle()
    val voiceNotice by viewModel.voiceNotice.collectAsStateWithLifecycle()
    val pendingPreviewAttachment by viewModel.pendingPreviewAttachment.collectAsStateWithLifecycle()
    val isStagingAttachment by viewModel.isStagingAttachment.collectAsStateWithLifecycle()
    val voiceRecordingState by viewModel.voiceRecordingState.collectAsStateWithLifecycle()
    val pendingVoicePreview by viewModel.pendingVoicePreview.collectAsStateWithLifecycle()
    val voicePlaybackState by viewModel.voicePlaybackState.collectAsStateWithLifecycle()
    val replyTarget by viewModel.replyTarget.collectAsStateWithLifecycle()
    val selectedMessageIds by viewModel.selectedMessageIds.collectAsStateWithLifecycle()
    val transientNotice by viewModel.transientNotice.collectAsStateWithLifecycle()
    val e2eeVerificationState by viewModel.e2eeVerificationState.collectAsStateWithLifecycle()
    val isNetworkOnline by viewModel.isOnlineState.collectAsStateWithLifecycle()
    val pendingOutboxCount by viewModel.pendingOutboxCount.collectAsStateWithLifecycle()

    BackHandler(onBack = {
        if (selectedMessageIds.isNotEmpty()) {
            viewModel.clearSelection()
        } else {
            viewModel.onLifecycleStop()
            onBack()
        }
    })

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var hasRequestedMicOnce by rememberSaveable { mutableStateOf(false) }
    var showMicPermissionDialog by remember { mutableStateOf(false) }
    var micPermanentlyDenied by remember { mutableStateOf(false) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasMicPermission = granted
        hasRequestedMicOnce = true
        if (!granted) {
            val activity = context as? Activity
            val canShowRationale = activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
            micPermanentlyDenied = !canShowRationale
            showMicPermissionDialog = true
        } else {
            micPermanentlyDenied = false
            showMicPermissionDialog = false
        }
    }

    val refreshMicPermissionState = {
        hasMicPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
    }

    DisposableEffect(lifecycleOwner) {
        val permObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshMicPermissionState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(permObserver)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(permObserver)
        }
    }

    val requestMicPermissionWithRationale = {
        val activity = context as? Activity
        val shouldShowRationale = activity != null &&
            ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
        if (!hasRequestedMicOnce && !shouldShowRationale) {
            showMicPermissionDialog = true
            micPermanentlyDenied = false
        } else if (shouldShowRationale) {
            showMicPermissionDialog = true
            micPermanentlyDenied = false
        } else {
            micPermanentlyDenied = true
            showMicPermissionDialog = true
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            viewModel.stageSelectedMedia(context = context, kind = MessageType.IMAGE, uri = uri)
        }
    }

    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            viewModel.stageSelectedMedia(context = context, kind = MessageType.VIDEO, uri = uri)
        }
    }

    var showAttachmentSheet by remember { mutableStateOf(false) }
    var showSafetyNumberDialog by remember { mutableStateOf(false) }
    var activeViewerMessage by remember { mutableStateOf<ChatDisplayMessage?>(null) }
    var contextMenuMessage by remember { mutableStateOf<ChatDisplayMessage?>(null) }
    var detailsSheetMessage by remember { mutableStateOf<ChatDisplayMessage?>(null) }
    var pendingDeleteMessages by remember { mutableStateOf<List<ChatDisplayMessage>>(emptyList()) }
    var highlightedMessageId by remember { mutableStateOf<String?>(null) }
    val coroutineScope = rememberCoroutineScope()

    val peer = observedPeer ?: initialPeerProfile
    val peerDisplayName = peer?.fullName?.takeIf { it.isNotBlank() } ?: "Private Contact"
    val peerUsername = peer?.username?.takeIf { it.isNotBlank() }?.let { "@$it" }
    val isOnline = peer?.isCurrentlyOnline() == true
    val showOnlineStatus = peer?.resolvedOnlineVisibility == PrivacyVisibility.EVERYONE
    val lastSeenLabel = remember(peer?.lastSeen, peer?.lastSeenVisibility) {
        peer?.visibleLastSeenDate()?.let { formatLastSeen(it) }
    }

    var draftText by rememberSaveable(conversationId) { mutableStateOf("") }
    val listState = rememberLazyListState()
    var lastNewestMessageId by remember(conversationId) { mutableStateOf<String?>(null) }

    val messageList = (messagesState as? UiState.Success)?.data.orEmpty()
    val messageListById = remember(messageList) { messageList.associateBy { it.messageId } }
    val newestMessageId = messageList.lastOrNull()?.messageId

    val selectedMessages = remember(messageList, selectedMessageIds) {
        messageList.filter { it.messageId in selectedMessageIds }
    }
    val selectionEligibility = remember(selectedMessages, currentUserId) {
        MessageManagementHelper.computeActionEligibility(
            selectedMessages = selectedMessages.map { it.toActionSummary() },
            currentUserId = currentUserId,
        )
    }

    val copyMessagesToClipboard: (List<ChatDisplayMessage>) -> Unit = { targets ->
        val plainText = MessageManagementHelper.copyablePlainText(
            targets.map { it.toActionSummary() },
        )
        if (plainText != null) {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("Message", plainText))
            viewModel.showTransientNotice(context.getString(R.string.chat_copied_clipboard))
            viewModel.clearSelection()
        }
    }

    LaunchedEffect(highlightedMessageId) {
        if (highlightedMessageId != null) {
            delay(1600L)
            highlightedMessageId = null
        }
    }

    LaunchedEffect(transientNotice) {
        if (transientNotice != null) {
            delay(2200L)
            viewModel.clearTransientNotice()
        }
    }

    LaunchedEffect(newestMessageId) {
        if (newestMessageId != null && newestMessageId != lastNewestMessageId) {
            val isFirstLoad = lastNewestMessageId == null
            lastNewestMessageId = newestMessageId
            if (messageList.isNotEmpty()) {
                if (isFirstLoad) {
                    listState.scrollToItem(messageList.lastIndex)
                } else {
                    listState.animateScrollToItem(messageList.lastIndex)
                }
            }
        }
    }

    val shouldTriggerPagination by remember(hasMoreOlder, isLoadingOlder) {
        derivedStateOf {
            hasMoreOlder &&
                !isLoadingOlder &&
                listState.layoutInfo.totalItemsCount > 0 &&
                listState.firstVisibleItemIndex <= 1 &&
                listState.isScrollInProgress
        }
    }
    LaunchedEffect(shouldTriggerPagination) {
        if (shouldTriggerPagination) {
            viewModel.loadOlderMessages()
        }
    }

    val participants = (conversationState as? UiState.Success)?.data?.participants
        ?: peer?.uid?.takeIf { it.isNotBlank() }?.let { listOf(currentUserId, it) }.orEmpty()

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        containerColor = PureWhite,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            if (selectedMessageIds.isNotEmpty()) {
                ChatSelectionTopAppBar(
                    selectedCount = selectedMessages.size,
                    eligibility = selectionEligibility,
                    onClearSelection = viewModel::clearSelection,
                    onReply = {
                        selectedMessages.singleOrNull()?.let { target ->
                            viewModel.startReplyToMessage(target, peerDisplayName)
                        }
                    },
                    onCopy = { copyMessagesToClipboard(selectedMessages) },
                    onViewDetails = {
                        selectedMessages.singleOrNull()?.let { target ->
                            detailsSheetMessage = target
                            viewModel.clearSelection()
                        }
                    },
                    onDelete = {
                        if (selectedMessages.isNotEmpty()) {
                            pendingDeleteMessages = selectedMessages
                        }
                    },
                )
            } else {
                Column(modifier = Modifier.background(PureWhite)) {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = PureWhite,
                            titleContentColor = InkPrimary,
                        ),
                        navigationIcon = {
                            IconButton(
                                onClick = {
                                    viewModel.onLifecycleStop()
                                    onBack()
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("chat_back_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                    contentDescription = stringResource(R.string.chat_back_cd),
                                    tint = InkPrimary,
                                )
                            }
                        },
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Box {
                                    UserAvatar(
                                        fullName = peerDisplayName,
                                        photoUrl = peer?.visiblePhotoUrl,
                                        size = 40.dp,
                                        textStyle = MaterialTheme.typography.labelLarge,
                                    )
                                    if (isOnline) {
                                        Box(
                                            modifier = Modifier
                                                .size(11.dp)
                                                .align(Alignment.BottomEnd)
                                                .clip(CircleShape)
                                                .background(PureWhite)
                                                .padding(1.5.dp)
                                                .clip(CircleShape)
                                                .background(SuccessGreen)
                                                .testTag("chat_peer_online_dot"),
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = peerDisplayName,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = InkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val statusText = when {
                                        isOnline -> stringResource(R.string.chat_status_online)
                                        showOnlineStatus && lastSeenLabel != null ->
                                            stringResource(R.string.chat_status_offline_last_seen, lastSeenLabel)
                                        lastSeenLabel != null ->
                                            stringResource(R.string.chat_status_last_seen, lastSeenLabel)
                                        showOnlineStatus ->
                                            stringResource(R.string.chat_status_offline)
                                        else -> null
                                    }
                                    val presenceText = when {
                                        statusText != null && peerUsername != null ->
                                            "$peerUsername • $statusText"
                                        statusText != null -> statusText
                                        peerUsername != null -> peerUsername
                                        else -> stringResource(R.string.chat_1on1_badge)
                                    }
                                    Text(
                                        text = presenceText,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = if (isOnline || peerUsername == null) {
                                                MaterialTheme.typography.labelSmall.fontFamily
                                            } else {
                                                JetBrainsMonoFontFamily
                                            },
                                        ),
                                        color = if (isOnline) SuccessGreen else InkSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("chat_peer_presence"),
                                    )
                                }
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = { showSafetyNumberDialog = true },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("chat_e2ee_verify_button"),
                            ) {
                                Icon(
                                    imageVector = when {
                                        e2eeVerificationState.keyChangedWarning -> Icons.Outlined.WarningAmber
                                        e2eeVerificationState.isVerified -> Icons.Outlined.VerifiedUser
                                        else -> Icons.Outlined.Shield
                                    },
                                    contentDescription = stringResource(R.string.e2ee_verify_cd),
                                    tint = when {
                                        e2eeVerificationState.keyChangedWarning -> ErrorRed
                                        e2eeVerificationState.isVerified -> SuccessGreen
                                        else -> CobaltPrimary
                                    },
                                )
                            }
                            IconButton(
                                onClick = onToggleChatLock,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("chat_toggle_lock_button"),
                            ) {
                                Icon(
                                    imageVector = if (isLockedChat) Icons.Outlined.LockOpen else Icons.Outlined.Lock,
                                    contentDescription = stringResource(
                                        if (isLockedChat) R.string.locked_chats_unlock_cd else R.string.locked_chats_lock_cd
                                    ),
                                    tint = if (isLockedChat) CobaltPrimary else InkSecondary,
                                )
                            }
                        },
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(SubtleDivider),
                    )
                }
            }
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                AnimatedVisibility(
                    visible = replyTarget != null,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    replyTarget?.let { target ->
                        ReplyComposerBanner(
                            replyTarget = target,
                            onCancelReply = viewModel::clearReplyTarget,
                        )
                    }
                }

                val activePreview = pendingVoicePreview
                val activeRecording = voiceRecordingState
                when {
                    activePreview != null -> {
                        VoiceRecordingPreviewBar(
                            recorded = activePreview,
                            playbackState = voicePlaybackState,
                            canSend = participants.size == 2,
                            onTogglePlay = {
                                viewModel.toggleVoicePlayback(
                                    audioId = ConversationViewModel.previewAudioId(activePreview.messageId),
                                    sourceUri = Uri.fromFile(activePreview.localAudioFile).toString(),
                                    fallbackDurationMs = activePreview.durationMs,
                                )
                            },
                            onSeek = { frac ->
                                viewModel.seekVoicePlayback(
                                    audioId = ConversationViewModel.previewAudioId(activePreview.messageId),
                                    fraction = frac,
                                    sourceUri = Uri.fromFile(activePreview.localAudioFile).toString(),
                                    fallbackDurationMs = activePreview.durationMs,
                                )
                            },
                            onDelete = viewModel::discardVoicePreview,
                            onSend = {
                                viewModel.sendVoicePreview(participants = participants)
                            },
                        )
                    }
                    activeRecording is VoiceRecordingState.Recording && activeRecording.isLocked -> {
                        VoiceLockedRecordingBar(
                            recording = activeRecording,
                            onCancel = viewModel::cancelVoiceRecording,
                            onStop = viewModel::stopVoiceRecording,
                        )
                    }
                    else -> {
                        MessageComposerBar(
                            text = draftText,
                            canSendText = draftText.trim().isNotEmpty() && participants.size == 2,
                            canAttach = participants.size == 2 && !isStagingAttachment && activeRecording is VoiceRecordingState.Idle,
                            canRecordVoice = participants.size == 2 && !isStagingAttachment,
                            hasMicPermission = hasMicPermission,
                            recordingState = activeRecording as? VoiceRecordingState.Recording,
                            onAttachClick = { showAttachmentSheet = true },
                            onRequestMicPermission = requestMicPermissionWithRationale,
                            onStartVoiceRecording = { locked -> viewModel.startVoiceRecording(initiallyLocked = locked) },
                            onLockVoiceRecording = viewModel::lockVoiceRecording,
                            onStopVoiceRecording = viewModel::stopVoiceRecording,
                            onCancelVoiceRecording = viewModel::cancelVoiceRecording,
                            onTextChanged = {
                                draftText = it
                                if (composerError != null) viewModel.clearComposerError()
                            },
                            onSendText = {
                                if (viewModel.sendMessage(participants = participants, rawText = draftText)) {
                                    draftText = ""
                                }
                            },
                        )
                    }
                }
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
            Column(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxSize(),
            ) {
                AnimatedVisibility(
                    visible = !isNetworkOnline || pendingOutboxCount > 0,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    val bannerText = when {
                        !isNetworkOnline && pendingOutboxCount > 0 -> stringResource(
                            R.string.offline_banner_chat_offline,
                            pendingOutboxCount,
                        )
                        !isNetworkOnline -> stringResource(R.string.offline_banner_chat_offline_empty)
                        else -> stringResource(R.string.offline_banner_chat_syncing, pendingOutboxCount)
                    }
                    Surface(
                        color = if (!isNetworkOnline) ErrorContainer else CobaltContainer,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            1.dp,
                            if (!isNetworkOnline) ErrorRed.copy(alpha = 0.25f) else CobaltPrimary.copy(alpha = 0.25f),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .testTag("chat_offline_outbox_banner"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Icon(
                                imageVector = if (!isNetworkOnline) Icons.Outlined.CloudOff else Icons.Outlined.CloudSync,
                                contentDescription = null,
                                tint = if (!isNetworkOnline) ErrorRed else CobaltPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = bannerText,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (!isNetworkOnline) ErrorRed else InkPrimary,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                AnimatedVisibility(
                    visible = e2eeVerificationState.keyChangedWarning,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Surface(
                        color = ErrorContainer,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .clickable { showSafetyNumberDialog = true }
                            .testTag("chat_e2ee_key_changed_banner"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.WarningAmber,
                                contentDescription = null,
                                tint = ErrorRed,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(
                                    R.string.e2ee_key_changed_banner,
                                    peerDisplayName,
                                    e2eeVerificationState.peerKeyVersion,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = ErrorRed,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = viewModel::acknowledgePeerKeyChange,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.e2ee_key_changed_dismiss),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ErrorRed,
                                )
                            }
                        }
                    }
                }

                if (isStagingAttachment) {
                    Surface(
                        color = CobaltContainer,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, CobaltPrimary.copy(alpha = 0.25f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(12.dp),
                        ) {
                            CircularProgressIndicator(
                                color = CobaltPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(R.string.chat_media_staging),
                                style = MaterialTheme.typography.bodyMedium,
                                color = InkPrimary,
                            )
                        }
                    }
                }

                if (!voiceNotice.isNullOrBlank()) {
                    Surface(
                        color = CobaltContainer,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, CobaltPrimary.copy(alpha = 0.25f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .clickable(onClick = viewModel::clearVoiceNotice),
                    ) {
                        Text(
                            text = voiceNotice!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = InkPrimary,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }

                AnimatedVisibility(
                    visible = !transientNotice.isNullOrBlank(),
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    if (!transientNotice.isNullOrBlank()) {
                        Surface(
                            color = CobaltContainer,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, CobaltPrimary.copy(alpha = 0.25f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                                .clickable(onClick = viewModel::clearTransientNotice)
                                .testTag("chat_transient_notice"),
                        ) {
                            Text(
                                text = transientNotice!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = InkPrimary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            )
                        }
                    }
                }

                    if (!composerError.isNullOrBlank()) {
                    Surface(
                        color = ErrorContainer,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.25f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .clickable(onClick = viewModel::clearComposerError)
                            .testTag("chat_composer_error"),
                    ) {
                        Text(
                            text = composerError!!,
                            style = MaterialTheme.typography.bodyMedium,
                            color = ErrorRed,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }

                when (val msgState = messagesState) {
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
                                .fillMaxSize()
                                .padding(20.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Surface(
                                color = ErrorContainer,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.25f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        text = msgState.message,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = ErrorRed,
                                    )
                                    OutlinedButton(
                                        onClick = viewModel::retryMessagesLoad,
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.35f)),
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("chat_error_retry_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Refresh,
                                            contentDescription = null,
                                            tint = ErrorRed,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(R.string.messenger_retry),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = ErrorRed,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    is UiState.Success -> {
                        if (msgState.data.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = SoftAlabaster,
                                    border = BorderStroke(1.dp, HairlineBorder),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(22.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = CobaltContainer,
                                            modifier = Modifier.size(44.dp),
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
                                        Spacer(modifier = Modifier.height(12.dp))
                                        Text(
                                            text = stringResource(R.string.chat_empty_title),
                                            style = MaterialTheme.typography.titleMedium,
                                            color = InkPrimary,
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = stringResource(R.string.chat_empty_body, peerDisplayName),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = InkSecondary,
                                        )
                                    }
                                }
                            }
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (hasMoreOlder || isLoadingOlder) {
                                    item(key = "load_older_header") {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 6.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (isLoadingOlder) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                ) {
                                                    CircularProgressIndicator(
                                                        color = CobaltPrimary,
                                                        strokeWidth = 2.dp,
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                    Text(
                                                        text = stringResource(R.string.chat_loading_older),
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = InkSecondary,
                                                    )
                                                }
                                            } else {
                                                OutlinedButton(
                                                    onClick = viewModel::loadOlderMessages,
                                                    shape = RoundedCornerShape(999.dp),
                                                    border = BorderStroke(1.dp, HairlineBorder),
                                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                                    modifier = Modifier
                                                        .minimumInteractiveComponentSize()
                                                        .testTag("chat_load_older_button"),
                                                ) {
                                                    Text(
                                                        text = stringResource(R.string.chat_load_older),
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = CobaltPrimary,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                itemsIndexed(
                                    items = msgState.data,
                                    key = { _, item -> item.messageId },
                                ) { index, msg ->
                                    val prevMsg = msgState.data.getOrNull(index - 1)
                                    val showDateHeader = prevMsg == null ||
                                        !isSameCalendarDay(prevMsg.createdAtMillis, msg.createdAtMillis)
                                    val referencedOriginal = msg.replyToMessageId?.let { messageListById[it] }
                                    val headerOffset = if (hasMoreOlder || isLoadingOlder) 1 else 0

                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        if (showDateHeader) {
                                            DateSeparatorChip(millis = msg.createdAtMillis)
                                            Spacer(modifier = Modifier.height(8.dp))
                                        }
                                        PrivateMessageBubble(
                                            message = msg,
                                            currentUserId = currentUserId,
                                            peerDisplayName = peerDisplayName,
                                            isOutgoing = msg.senderId == currentUserId,
                                            isSelected = msg.messageId in selectedMessageIds,
                                            isHighlighted = msg.messageId == highlightedMessageId,
                                            inSelectionMode = selectedMessageIds.isNotEmpty(),
                                            originalReplyDeleted = referencedOriginal?.deletedForEveryone == true,
                                            voicePlaybackState = voicePlaybackState,
                                            onOpenMedia = { selected ->
                                                if (!selected.mediaURL.isNullOrBlank()) {
                                                    activeViewerMessage = selected
                                                }
                                            },
                                            onLongPress = {
                                                if (selectedMessageIds.isNotEmpty()) {
                                                    viewModel.toggleMessageSelection(msg.messageId)
                                                } else {
                                                    contextMenuMessage = msg
                                                }
                                            },
                                            onToggleSelect = {
                                                viewModel.toggleMessageSelection(msg.messageId)
                                            },
                                            onJumpToReplyTarget = { targetId ->
                                                val targetIdx = msgState.data.indexOfFirst { it.messageId == targetId }
                                                if (targetIdx >= 0) {
                                                    val targetItem = msgState.data[targetIdx]
                                                    coroutineScope.launch {
                                                        listState.animateScrollToItem(targetIdx + headerOffset)
                                                        highlightedMessageId = targetId
                                                    }
                                                    if (targetItem.deletedForEveryone) {
                                                        viewModel.showTransientNotice(
                                                            context.getString(R.string.chat_reply_original_deleted)
                                                        )
                                                    }
                                                } else {
                                                    viewModel.showTransientNotice(
                                                        context.getString(R.string.chat_reply_original_unavailable)
                                                    )
                                                }
                                            },
                                            onToggleVoicePlay = { sourceUri, durationMs ->
                                                if (selectedMessageIds.isNotEmpty()) {
                                                    viewModel.toggleMessageSelection(msg.messageId)
                                                } else {
                                                    viewModel.toggleVoicePlayback(
                                                        audioId = msg.messageId,
                                                        sourceUri = sourceUri,
                                                        fallbackDurationMs = durationMs,
                                                    )
                                                }
                                            },
                                            onSeekVoice = { frac, sourceUri, durationMs ->
                                                if (selectedMessageIds.isNotEmpty()) {
                                                    viewModel.toggleMessageSelection(msg.messageId)
                                                } else {
                                                    viewModel.seekVoicePlayback(
                                                        audioId = msg.messageId,
                                                        fraction = frac,
                                                        sourceUri = sourceUri,
                                                        fallbackDurationMs = durationMs,
                                                    )
                                                }
                                            },
                                            onRetry = {
                                                viewModel.retryMessage(
                                                    participants = participants,
                                                    messageId = msg.messageId,
                                                )
                                            },
                                            onRetryDecryptMedia = {
                                                coroutineScope.launch {
                                                    viewModel.ensureEncryptedMediaDecrypted(msg)
                                                }
                                            },
                                            onResetSessionAndRetry = viewModel::resetE2eeSessionAndRetry,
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

    if (showAttachmentSheet) {
        MediaAttachmentBottomSheet(
            onDismiss = { showAttachmentSheet = false },
            onPickPhoto = {
                showAttachmentSheet = false
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onPickVideo = {
                showAttachmentSheet = false
                videoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                )
            },
        )
    }

    if (showMicPermissionDialog) {
        RecordAudioPermissionDialog(
            permanentlyDenied = micPermanentlyDenied,
            onAllowClick = {
                showMicPermissionDialog = false
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
            onOpenSettingsClick = {
                showMicPermissionDialog = false
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null),
                )
                context.startActivity(intent)
            },
            onDismiss = { showMicPermissionDialog = false },
        )
    }

    pendingPreviewAttachment?.let { staged ->
        PreSendMediaPreviewDialog(
            staged = staged,
            canSend = participants.size == 2,
            replyTarget = replyTarget,
            screenshotProtectionEnabled = screenshotProtectionEnabled,
            onDismiss = viewModel::dismissPreview,
            onSend = { caption ->
                viewModel.confirmSendMedia(participants = participants, rawCaption = caption)
            },
        )
    }

    activeViewerMessage?.let { viewerMessage ->
        MediaViewerOverlay(
            message = viewerMessage,
            screenshotProtectionEnabled = screenshotProtectionEnabled,
            onResolveMediaPath = viewModel::ensureEncryptedMediaDecrypted,
            onDismiss = { activeViewerMessage = null },
        )
    }

    if (showSafetyNumberDialog) {
        SafetyNumberVerificationDialog(
            peerDisplayName = peerDisplayName,
            verificationState = e2eeVerificationState,
            onMarkVerified = { verified -> viewModel.markPeerVerified(verified) },
            onAcknowledgeKeyChange = viewModel::acknowledgePeerKeyChange,
            onResetSession = viewModel::resetE2eeSessionAndRetry,
            onDismiss = { showSafetyNumberDialog = false },
        )
    }

    contextMenuMessage?.let { targetMsg ->
        val eligibility = remember(targetMsg, currentUserId) {
            MessageManagementHelper.computeActionEligibility(
                selectedMessages = listOf(targetMsg.toActionSummary()),
                currentUserId = currentUserId,
            )
        }
        MessageContextMenuSheet(
            message = targetMsg,
            eligibility = eligibility,
            onDismiss = { contextMenuMessage = null },
            onReply = {
                contextMenuMessage = null
                viewModel.startReplyToMessage(targetMsg, peerDisplayName)
            },
            onCopy = {
                contextMenuMessage = null
                copyMessagesToClipboard(listOf(targetMsg))
            },
            onViewDetails = {
                contextMenuMessage = null
                detailsSheetMessage = targetMsg
            },
            onSelectMultiple = {
                contextMenuMessage = null
                viewModel.selectSingleMessage(targetMsg.messageId)
            },
            onDelete = {
                contextMenuMessage = null
                pendingDeleteMessages = listOf(targetMsg)
            },
        )
    }

    detailsSheetMessage?.let { detailsMsg ->
        val senderLabel = if (detailsMsg.senderId == currentUserId) {
            "You"
        } else if (peerUsername != null) {
            "$peerDisplayName ($peerUsername)"
        } else {
            peerDisplayName
        }
        MessageDetailsBottomSheet(
            message = detailsMsg,
            senderDisplayName = senderLabel,
            onDismiss = { detailsSheetMessage = null },
        )
    }

    if (pendingDeleteMessages.isNotEmpty()) {
        val deleteEligibility = remember(pendingDeleteMessages, currentUserId) {
            MessageManagementHelper.computeActionEligibility(
                selectedMessages = pendingDeleteMessages.map { it.toActionSummary() },
                currentUserId = currentUserId,
            )
        }
        DeleteMessagesConfirmationDialog(
            selectedCount = pendingDeleteMessages.size,
            canDeleteForEveryone = deleteEligibility.canDeleteForEveryone,
            onDeleteForMe = {
                val ids = pendingDeleteMessages.map { it.messageId }
                pendingDeleteMessages = emptyList()
                viewModel.deleteMessagesForMe(ids)
            },
            onDeleteForEveryone = {
                val target = pendingDeleteMessages.singleOrNull()
                pendingDeleteMessages = emptyList()
                if (target != null) {
                    viewModel.deleteMessageForEveryone(target.messageId)
                }
            },
            onDismiss = { pendingDeleteMessages = emptyList() },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MediaAttachmentBottomSheet(
    onDismiss: () -> Unit,
    onPickPhoto: () -> Unit,
    onPickVideo: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PureWhite,
        contentColor = InkPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.chat_attach_sheet_title),
                style = MaterialTheme.typography.titleMedium,
                color = InkPrimary,
                modifier = Modifier.padding(bottom = 4.dp),
            )

            AttachmentPickerOption(
                icon = Icons.Outlined.PhotoLibrary,
                title = stringResource(R.string.chat_attach_photos_title),
                subtitle = stringResource(R.string.chat_attach_photos_subtitle),
                testTag = "attach_photos_option",
                onClick = onPickPhoto,
            )

            HorizontalDivider(color = SubtleDivider)

            AttachmentPickerOption(
                icon = Icons.Outlined.VideoLibrary,
                title = stringResource(R.string.chat_attach_videos_title),
                subtitle = stringResource(R.string.chat_attach_videos_subtitle),
                testTag = "attach_videos_option",
                onClick = onPickVideo,
            )
        }
    }
}

@Composable
private fun AttachmentPickerOption(
    icon: ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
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
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = CobaltContainer,
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = CobaltPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = InkPrimary,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                )
            }
        }
    }
}

@Composable
private fun DateSeparatorChip(millis: Long) {
    val label = formatDateSeparator(millis)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = SoftAlabaster,
            border = BorderStroke(1.dp, HairlineBorder),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = InkSecondary,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PrivateMessageBubble(
    message: ChatDisplayMessage,
    currentUserId: String,
    peerDisplayName: String,
    isOutgoing: Boolean,
    isSelected: Boolean,
    isHighlighted: Boolean,
    inSelectionMode: Boolean,
    originalReplyDeleted: Boolean,
    voicePlaybackState: VoicePlaybackState,
    onOpenMedia: (ChatDisplayMessage) -> Unit,
    onLongPress: () -> Unit,
    onToggleSelect: () -> Unit,
    onJumpToReplyTarget: (String) -> Unit,
    onToggleVoicePlay: (sourceUri: String, durationMs: Long) -> Unit,
    onSeekVoice: (fraction: Float, sourceUri: String, durationMs: Long) -> Unit,
    onRetry: () -> Unit,
    onRetryDecryptMedia: () -> Unit = {},
    onResetSessionAndRetry: () -> Unit = {},
) {
    val timeLabel = formatMessageTime(message.createdAtMillis)
    val bubbleShape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = if (isOutgoing) 18.dp else 4.dp,
        bottomEnd = if (isOutgoing) 4.dp else 18.dp,
    )
    val isTombstone = message.deletedForEveryone
    val isFailed = !isTombstone && isOutgoing && message.status == MessageStatus.FAILED
    val isVisualMedia = !isTombstone &&
        (message.messageType == MessageType.IMAGE || message.messageType == MessageType.VIDEO)
    val isVoice = !isTombstone && message.messageType == MessageType.VOICE

    val animatedRowTint by animateColorAsState(
        targetValue = when {
            isHighlighted -> CobaltContainer.copy(alpha = 0.72f)
            isSelected -> CobaltContainer.copy(alpha = 0.5f)
            else -> Color.Transparent
        },
        label = "message_row_highlight",
    )

    val rowModifier = Modifier
        .fillMaxWidth()
        .then(
            if (isSelected || isHighlighted || animatedRowTint != Color.Transparent) {
                Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(animatedRowTint)
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            } else {
                Modifier
            }
        )
        .testTag("chat_message_${message.messageId}")

    Column(
        modifier = rowModifier,
        horizontalAlignment = if (isOutgoing) Alignment.End else Alignment.Start,
    ) {
        Surface(
            shape = bubbleShape,
            color = when {
                isTombstone && isOutgoing -> CobaltPrimary.copy(alpha = 0.78f)
                isTombstone -> SoftAlabaster
                isFailed -> ErrorContainer
                isOutgoing -> CobaltPrimary
                else -> CoolMistSurface
            },
            border = when {
                isSelected || isHighlighted -> BorderStroke(1.5.dp, CobaltPrimary)
                isFailed -> BorderStroke(1.dp, ErrorRed.copy(alpha = 0.4f))
                !isOutgoing -> BorderStroke(1.dp, HairlineBorder)
                else -> null
            },
            modifier = Modifier
                .widthIn(max = 310.dp)
                .clip(bubbleShape)
                .combinedClickable(
                    onClick = {
                        if (inSelectionMode) {
                            onToggleSelect()
                        }
                    },
                    onLongClick = onLongPress,
                ),
        ) {
            Column(
                modifier = Modifier.padding(
                    start = if (isVisualMedia) 8.dp else 14.dp,
                    end = if (isVisualMedia) 8.dp else 14.dp,
                    top = if (isVisualMedia) 8.dp else 10.dp,
                    bottom = 10.dp,
                ),
            ) {
                if (isTombstone) {
                    DeletedTombstoneBubbleContent(
                        isOutgoing = isOutgoing,
                        timeLabel = timeLabel,
                    )
                } else if (message.decryptionError != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ErrorOutline,
                                contentDescription = null,
                                tint = if (isOutgoing) PureWhite else ErrorRed,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(R.string.e2ee_message_decrypt_failed),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (isOutgoing) PureWhite else InkPrimary,
                            )
                        }
                        TextButton(
                            onClick = onResetSessionAndRetry,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            modifier = Modifier.testTag("e2ee_reset_session_msg_${message.messageId}"),
                        ) {
                            Text(
                                text = stringResource(R.string.e2ee_reset_session_retry),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isOutgoing) PureWhite else CobaltPrimary,
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = timeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isOutgoing) PureWhite.copy(alpha = 0.8f) else InkMuted,
                            )
                        }
                    }
                } else {
                    if (!message.replyToMessageId.isNullOrBlank()) {
                        val replySenderLabel = if (message.replyToSenderId == currentUserId) {
                            "You"
                        } else {
                            peerDisplayName
                        }
                        val replyType = message.replyToMessageType ?: MessageType.TEXT
                        val safeReplyPreview = MessageManagementHelper.sanitizeReplyPreview(
                            messageType = replyType,
                            rawPreview = message.replyToPreview,
                            deletedForEveryone = originalReplyDeleted,
                        )
                        QuotedReplyInsideBubble(
                            replySenderLabel = replySenderLabel,
                            replyType = replyType,
                            replyPreview = safeReplyPreview,
                            originalDeleted = originalReplyDeleted,
                            isOutgoingBubble = isOutgoing && !isFailed,
                            onJumpToOriginal = {
                                if (inSelectionMode) {
                                    onToggleSelect()
                                } else {
                                    onJumpToReplyTarget(message.replyToMessageId)
                                }
                            },
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                    }

                    if (isVisualMedia) {
                        MediaBubbleAttachment(
                            message = message,
                            isFailed = isFailed,
                            inSelectionMode = inSelectionMode,
                            onOpen = { onOpenMedia(message) },
                            onRetryDecrypt = onRetryDecryptMedia,
                            onToggleSelect = onToggleSelect,
                            onLongPress = onLongPress,
                        )
                        if (message.text.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    } else if (isVoice) {
                        VoiceMessageBubbleContent(
                            message = message,
                            isOutgoing = isOutgoing,
                            isFailed = isFailed,
                            playbackState = voicePlaybackState,
                            onTogglePlay = onToggleVoicePlay,
                            onSeek = onSeekVoice,
                            onLongPress = onLongPress,
                            onRetryDecryptAudio = onRetryDecryptMedia,
                        )
                    }

                    if (message.text.isNotBlank()) {
                        Text(
                            text = message.text,
                            style = MaterialTheme.typography.bodyLarge,
                            color = when {
                                isFailed -> InkPrimary
                                isOutgoing -> PureWhite
                                else -> InkPrimary
                            },
                            modifier = if (isVisualMedia) {
                                Modifier.padding(horizontal = 6.dp)
                            } else {
                                Modifier
                            },
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = if (isVisualMedia) {
                            Modifier.padding(horizontal = 6.dp)
                        } else {
                            Modifier
                        },
                    ) {
                        if (message.isEndToEndEncrypted) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = stringResource(R.string.e2ee_badge_encrypted),
                                tint = when {
                                    isFailed -> InkMuted
                                    isOutgoing -> PureWhite.copy(alpha = 0.72f)
                                    else -> CobaltPrimary.copy(alpha = 0.8f)
                                },
                                modifier = Modifier.size(11.dp),
                            )
                        } else if (message.isLegacyUnencrypted) {
                            Text(
                                text = "Legacy",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isOutgoing) PureWhite.copy(alpha = 0.7f) else InkMuted,
                            )
                        }
                        Text(
                            text = if (message.status == MessageStatus.PENDING) {
                                val pct = ((message.uploadProgress ?: 0f) * 100f).roundToInt()
                                if ((isVisualMedia || isVoice) && pct > 0) {
                                    stringResource(R.string.chat_media_uploading, pct)
                                } else {
                                    stringResource(R.string.chat_status_sending)
                                }
                            } else {
                                timeLabel
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = when {
                                isFailed -> ErrorRed
                                isOutgoing -> PureWhite.copy(alpha = 0.8f)
                                else -> InkMuted
                            },
                        )
                        if (isOutgoing) {
                            MessageStatusIcon(status = message.status)
                        }
                    }
                }
            }
        }

        if (isFailed) {
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onRetry)
                    .padding(horizontal = 6.dp, vertical = 4.dp)
                    .testTag("retry_message_${message.messageId}"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = null,
                    tint = ErrorRed,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (isVisualMedia || isVoice) {
                        stringResource(R.string.chat_media_upload_failed) + " • Tap to retry"
                    } else {
                        stringResource(R.string.chat_failed_tap_retry)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = ErrorRed,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaBubbleAttachment(
    message: ChatDisplayMessage,
    isFailed: Boolean,
    inSelectionMode: Boolean,
    onOpen: () -> Unit,
    onRetryDecrypt: () -> Unit,
    onToggleSelect: () -> Unit,
    onLongPress: () -> Unit,
) {
    val context = LocalContext.current
    val isVideo = message.messageType == MessageType.VIDEO
    // E2EE attachments are encrypted blobs (.enc) remotely; render strictly from local decrypted paths.
    val imageModel: Any? = remember(
        message.isEndToEndEncrypted,
        message.thumbnailURL,
        message.localThumbnailPath,
        message.mediaURL,
        message.localMediaPath,
    ) {
        if (message.isEndToEndEncrypted) {
            message.localThumbnailPath?.takeIf { it.isNotBlank() && File(it).exists() }?.let(::File)
                ?: message.localMediaPath?.takeIf { it.isNotBlank() && File(it).exists() }?.let(::File)
        } else {
            message.thumbnailURL
                ?: message.localThumbnailPath?.let(::File)
                ?: message.mediaURL
                ?: message.localMediaPath?.let(::File)
        }
    }
    var thumbState by remember(imageModel) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }
    val thumbRequest = remember(imageModel, context) {
        imageModel?.let { model ->
            ImageRequest.Builder(context)
                .data(model)
                .crossfade(true)
                .build()
        }
    }
    val isPending = message.status == MessageStatus.PENDING
    val isDecryptingThumb = message.isEndToEndEncrypted &&
        !isPending &&
        !isFailed &&
        imageModel == null &&
        !message.mediaDecryptFailed &&
        message.decryptionError == null
    val canOpen = (!message.mediaURL.isNullOrBlank() || !message.localMediaPath.isNullOrBlank()) &&
        !isPending &&
        !isFailed

    Box(
        modifier = Modifier
            .widthIn(min = 200.dp, max = 260.dp)
            .height(190.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(SoftAlabaster)
            .combinedClickable(
                onClickLabel = if (canOpen && !inSelectionMode) {
                    stringResource(
                        if (isVideo) R.string.chat_media_play_video_cd
                        else R.string.chat_media_open_photo_cd
                    )
                } else {
                    null
                },
                onClick = {
                    when {
                        inSelectionMode -> onToggleSelect()
                        message.mediaDecryptFailed -> onRetryDecrypt()
                        canOpen -> onOpen()
                    }
                },
                onLongClick = onLongPress,
            )
            .testTag("media_bubble_${message.messageId}"),
        contentAlignment = Alignment.Center,
    ) {
        if (thumbRequest != null) {
            AsyncImage(
                model = thumbRequest,
                contentDescription = message.fileName
                    ?: stringResource(
                        if (isVideo) R.string.chat_media_video_label
                        else R.string.chat_media_photo_label
                    ),
                contentScale = ContentScale.Crop,
                onState = { thumbState = it },
                modifier = Modifier.fillMaxSize(),
            )
            if (thumbState is AsyncImagePainter.State.Loading && !isPending) {
                CircularProgressIndicator(
                    color = CobaltPrimary,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(26.dp),
                )
            } else if (thumbState is AsyncImagePainter.State.Error && !isPending && !isFailed) {
                Icon(
                    imageVector = if (isVideo) Icons.Outlined.VideoLibrary else Icons.Outlined.BrokenImage,
                    contentDescription = null,
                    tint = InkMuted,
                    modifier = Modifier.size(34.dp),
                )
            }
        } else if (isDecryptingThumb) {
            CircularProgressIndicator(
                color = CobaltPrimary,
                strokeWidth = 2.dp,
                modifier = Modifier.size(26.dp),
            )
        } else {
            Icon(
                imageVector = if (isVideo) Icons.Outlined.VideoLibrary else Icons.Outlined.PhotoLibrary,
                contentDescription = null,
                tint = InkMuted,
                modifier = Modifier.size(36.dp),
            )
        }

        if (isVideo && !isPending && !isFailed) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.58f),
                modifier = Modifier.size(52.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(R.string.chat_media_play_video_cd),
                        tint = PureWhite,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
        }

        if (isVideo && (message.durationMs ?: 0L) > 0L) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color.Black.copy(alpha = 0.65f),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp),
            ) {
                Text(
                    text = MediaValidator.formatDurationMs(message.durationMs ?: 0L),
                    style = MaterialTheme.typography.labelSmall,
                    color = PureWhite,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }

        if (isPending) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f)),
                contentAlignment = Alignment.Center,
            ) {
                val progress = (message.uploadProgress ?: 0f).coerceIn(0f, 1f)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 24.dp),
                ) {
                    CircularProgressIndicator(
                        progress = { progress },
                        color = PureWhite,
                        trackColor = PureWhite.copy(alpha = 0.3f),
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(38.dp),
                    )
                    LinearProgressIndicator(
                        progress = { progress },
                        color = PureWhite,
                        trackColor = PureWhite.copy(alpha = 0.3f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(999.dp)),
                    )
                }
            }
        }

        if (isFailed) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ErrorRed.copy(alpha = 0.25f)),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = CircleShape,
                    color = PureWhite,
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.ErrorOutline,
                            contentDescription = stringResource(R.string.chat_media_upload_failed),
                            tint = ErrorRed,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageStatusIcon(status: MessageStatus) {
    when (status) {
        MessageStatus.PENDING -> Icon(
            imageVector = Icons.Outlined.Schedule,
            contentDescription = stringResource(R.string.chat_status_sending),
            tint = PureWhite.copy(alpha = 0.8f),
            modifier = Modifier.size(13.dp),
        )
        MessageStatus.FAILED -> Icon(
            imageVector = Icons.Outlined.ErrorOutline,
            contentDescription = stringResource(R.string.chat_failed_tap_retry),
            tint = ErrorRed,
            modifier = Modifier.size(14.dp),
        )
        MessageStatus.SENT -> Icon(
            imageVector = Icons.Outlined.Done,
            contentDescription = stringResource(R.string.chat_status_sent_cd),
            tint = PureWhite.copy(alpha = 0.78f),
            modifier = Modifier.size(14.dp),
        )
        MessageStatus.DELIVERED -> Icon(
            imageVector = Icons.Outlined.DoneAll,
            contentDescription = stringResource(R.string.chat_status_delivered_cd),
            tint = PureWhite.copy(alpha = 0.78f),
            modifier = Modifier.size(15.dp),
        )
        MessageStatus.SEEN -> Icon(
            imageVector = Icons.Outlined.DoneAll,
            contentDescription = stringResource(R.string.chat_status_seen_cd),
            tint = Color(0xFF86EFAC),
            modifier = Modifier.size(15.dp),
        )
    }
}

@Composable
private fun MessageComposerBar(
    text: String,
    canSendText: Boolean,
    canAttach: Boolean,
    canRecordVoice: Boolean,
    hasMicPermission: Boolean,
    recordingState: VoiceRecordingState.Recording?,
    onAttachClick: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onStartVoiceRecording: (locked: Boolean) -> Unit,
    onLockVoiceRecording: () -> Unit,
    onStopVoiceRecording: () -> Unit,
    onCancelVoiceRecording: () -> Unit,
    onTextChanged: (String) -> Unit,
    onSendText: () -> Unit,
) {
    val isHoldingRecording = recordingState != null && !recordingState.isLocked
    val showSendButton = !isHoldingRecording && text.trim().isNotEmpty()
    val slideCancelThresholdPx = with(LocalDensity.current) { 88.dp.toPx() }

    val latestCanRecord by rememberUpdatedState(canRecordVoice)
    val latestHasPermission by rememberUpdatedState(hasMicPermission)
    val latestRequestPermission by rememberUpdatedState(onRequestMicPermission)
    val latestStartRecording by rememberUpdatedState(onStartVoiceRecording)
    val latestLockRecording by rememberUpdatedState(onLockVoiceRecording)
    val latestStopRecording by rememberUpdatedState(onStopVoiceRecording)
    val latestCancelRecording by rememberUpdatedState(onCancelVoiceRecording)
    val micAccessibilityLabel = stringResource(R.string.chat_voice_note_cd)

    Surface(
        color = PureWhite,
        border = BorderStroke(1.dp, SubtleDivider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!isHoldingRecording && text.length > 3500) {
                Text(
                    text = "${text.length} / 4,000",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (text.length > 4000) ErrorRed else InkSecondary,
                    modifier = Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            Row(
                modifier = Modifier.widthIn(max = 600.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (recordingState != null) {
                    VoiceLiveRecordingStatusStrip(
                        recording = recordingState,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    IconButton(
                        onClick = onAttachClick,
                        enabled = canAttach,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("chat_attach_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AddPhotoAlternate,
                            contentDescription = stringResource(R.string.chat_attach_cd),
                            tint = if (canAttach) CobaltPrimary else InkMuted.copy(alpha = 0.55f),
                        )
                    }

                    OutlinedTextField(
                        value = text,
                        onValueChange = onTextChanged,
                        placeholder = {
                            Text(
                                text = stringResource(R.string.chat_message_placeholder),
                                color = InkMuted,
                            )
                        },
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                        ),
                        shape = RoundedCornerShape(24.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = CobaltPrimary,
                            unfocusedBorderColor = HairlineBorder,
                            focusedContainerColor = SoftAlabaster,
                            unfocusedContainerColor = SoftAlabaster,
                            focusedTextColor = InkPrimary,
                            unfocusedTextColor = InkPrimary,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("chat_message_input"),
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                if (showSendButton) {
                    Surface(
                        shape = CircleShape,
                        color = if (canSendText) CobaltPrimary else CoolMistSurface,
                        modifier = Modifier.size(48.dp),
                    ) {
                        IconButton(
                            onClick = onSendText,
                            enabled = canSendText,
                            modifier = Modifier
                                .fillMaxSize()
                                .minimumInteractiveComponentSize()
                                .testTag("chat_send_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = stringResource(R.string.chat_send_cd),
                                tint = if (canSendText) PureWhite else InkMuted,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                } else {
                    Surface(
                        shape = CircleShape,
                        color = when {
                            isHoldingRecording -> ErrorRed
                            canRecordVoice -> CobaltPrimary
                            else -> CoolMistSurface
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .semantics {
                                role = Role.Button
                                contentDescription = micAccessibilityLabel
                                onClick(label = micAccessibilityLabel) {
                                    if (!latestCanRecord) return@onClick false
                                    if (!latestHasPermission) {
                                        latestRequestPermission()
                                    } else {
                                        latestStartRecording(true)
                                    }
                                    true
                                }
                            }
                            .pointerInput(slideCancelThresholdPx) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    if (!latestCanRecord) return@awaitEachGesture
                                    if (!latestHasPermission) {
                                        // Wait for release so permission prompt triggers cleanly on tap
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            if (event.changes.all { !it.pressed }) break
                                        }
                                        latestRequestPermission()
                                        return@awaitEachGesture
                                    }

                                    val downTime = SystemClock.uptimeMillis()
                                    val downX = down.position.x
                                    latestStartRecording(false)

                                    var cancelled = false
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                            ?: event.changes.firstOrNull()
                                            ?: break

                                        if (!change.pressed) {
                                            break
                                        }

                                        val dragLeftPx = downX - change.position.x
                                        if (dragLeftPx >= slideCancelThresholdPx) {
                                            cancelled = true
                                            latestCancelRecording()
                                            break
                                        }
                                    }

                                    if (!cancelled) {
                                        val heldMs = SystemClock.uptimeMillis() - downTime
                                        if (heldMs < TAP_VS_HOLD_THRESHOLD_MS) {
                                            // Short tap enters accessible locked recording mode with Stop/Cancel buttons
                                            latestLockRecording()
                                        } else {
                                            latestStopRecording()
                                        }
                                    }
                                }
                            }
                            .testTag("chat_mic_button"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.Mic,
                                contentDescription = micAccessibilityLabel,
                                tint = when {
                                    isHoldingRecording -> PureWhite
                                    canRecordVoice -> PureWhite
                                    else -> InkMuted
                                },
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val TAP_VS_HOLD_THRESHOLD_MS = 350L

private fun isSameCalendarDay(aMillis: Long, bMillis: Long): Boolean {
    val calA = Calendar.getInstance().apply { timeInMillis = aMillis }
    val calB = Calendar.getInstance().apply { timeInMillis = bMillis }
    return calA.get(Calendar.YEAR) == calB.get(Calendar.YEAR) &&
        calA.get(Calendar.DAY_OF_YEAR) == calB.get(Calendar.DAY_OF_YEAR)
}

@Composable
private fun formatDateSeparator(millis: Long): String {
    return when {
        DateUtils.isToday(millis) -> stringResource(R.string.chat_date_today)
        DateUtils.isToday(millis + DateUtils.DAY_IN_MILLIS) -> stringResource(R.string.chat_date_yesterday)
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(millis))
    }
}

private fun formatMessageTime(millis: Long): String {
    return DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(millis))
}

private fun formatLastSeen(date: Date): String {
    return if (DateUtils.isToday(date.time)) {
        DateFormat.getTimeInstance(DateFormat.SHORT).format(date)
    } else {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(date)
    }
}

@Composable
private fun SafetyNumberVerificationDialog(
    peerDisplayName: String,
    verificationState: E2eeVerificationState,
    onMarkVerified: (Boolean) -> Unit,
    onAcknowledgeKeyChange: () -> Unit,
    onResetSession: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PureWhite,
        titleContentColor = InkPrimary,
        textContentColor = InkSecondary,
        icon = {
            Surface(
                shape = CircleShape,
                color = if (verificationState.keyChangedWarning) ErrorContainer else CobaltContainer,
                modifier = Modifier.size(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = when {
                            verificationState.keyChangedWarning -> Icons.Outlined.WarningAmber
                            verificationState.isVerified -> Icons.Outlined.VerifiedUser
                            else -> Icons.Outlined.Shield
                        },
                        contentDescription = null,
                        tint = when {
                            verificationState.keyChangedWarning -> ErrorRed
                            verificationState.isVerified -> SuccessGreen
                            else -> CobaltPrimary
                        },
                    )
                }
            }
        },
        title = {
            Text(
                text = stringResource(R.string.e2ee_dialog_title),
                style = MaterialTheme.typography.titleMedium,
                color = InkPrimary,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = when {
                        verificationState.keyChangedWarning -> ErrorContainer
                        verificationState.isVerified -> Color(0xFFDCFCE7)
                        else -> SoftAlabaster
                    },
                    border = BorderStroke(1.dp, HairlineBorder),
                ) {
                    Text(
                        text = when {
                            verificationState.keyChangedWarning -> stringResource(
                                R.string.e2ee_key_changed_banner,
                                peerDisplayName,
                                verificationState.peerKeyVersion,
                            )
                            verificationState.isVerified -> stringResource(R.string.e2ee_dialog_verified_badge)
                            else -> stringResource(R.string.e2ee_dialog_unverified_badge)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            verificationState.keyChangedWarning -> ErrorRed
                            verificationState.isVerified -> SuccessGreen
                            else -> InkSecondary
                        },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }

                Text(
                    text = stringResource(R.string.e2ee_dialog_body, peerDisplayName),
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                )

                val code = verificationState.safetyNumberFormatted
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = SoftAlabaster,
                    border = BorderStroke(1.dp, HairlineBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("e2ee_safety_number_box"),
                ) {
                    Text(
                        text = if (code.isNotBlank()) code else stringResource(R.string.e2ee_dialog_unavailable),
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                        ),
                        color = if (code.isNotBlank()) InkPrimary else InkMuted,
                        modifier = Modifier.padding(14.dp),
                    )
                }

                if (verificationState.ownActiveDevices.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(
                                R.string.e2ee_dialog_own_devices_header,
                                verificationState.ownActiveDevices.size,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
                        )
                        verificationState.ownActiveDevices.forEach { dev ->
                            val label = dev.deviceName.ifBlank { dev.deviceId }
                            Text(
                                text = "$label • ${dev.fingerprint} (v${dev.keyVersion})",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = InkPrimary,
                            )
                        }
                    }
                } else if (verificationState.ownFingerprint.isNotBlank()) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.e2ee_dialog_own_fingerprint),
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
                        )
                        Text(
                            text = verificationState.ownFingerprint,
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = InkPrimary,
                        )
                    }
                }

                if (verificationState.peerDevices.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(
                                R.string.e2ee_dialog_peer_devices_header,
                                verificationState.peerDevices.size,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
                        )
                        verificationState.peerDevices.forEach { dev ->
                            val label = dev.deviceName.ifBlank { dev.deviceId }
                            Text(
                                text = "$label • ${dev.fingerprint} (v${dev.keyVersion})",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = InkPrimary,
                            )
                        }
                    }
                } else if (verificationState.peerFingerprint.isNotBlank()) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.e2ee_dialog_peer_fingerprint),
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
                        )
                        Text(
                            text = "${verificationState.peerFingerprint} (v${verificationState.peerKeyVersion})",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = InkPrimary,
                        )
                    }
                }

                if (verificationState.keyChangedWarning) {
                    TextButton(
                        onClick = onAcknowledgeKeyChange,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.e2ee_key_changed_dismiss),
                            style = MaterialTheme.typography.labelMedium,
                            color = ErrorRed,
                        )
                    }
                }

                OutlinedButton(
                    onClick = {
                        onResetSession()
                        onDismiss()
                    },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, HairlineBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("e2ee_reset_session_button"),
                ) {
                    Text(
                        text = stringResource(R.string.e2ee_dialog_reset_session),
                        style = MaterialTheme.typography.labelLarge,
                        color = InkSecondary,
                    )
                }
            }
        },
        confirmButton = {
            if (verificationState.safetyNumberFormatted.isNotBlank()) {
                Button(
                    onClick = { onMarkVerified(!verificationState.isVerified) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (verificationState.isVerified) InkSecondary else CobaltPrimary,
                        contentColor = PureWhite,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("e2ee_toggle_verified_button"),
                ) {
                    Text(
                        text = stringResource(
                            if (verificationState.isVerified) {
                                R.string.e2ee_dialog_unmark_verified
                            } else {
                                R.string.e2ee_dialog_mark_verified
                            }
                        )
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("e2ee_dialog_close_button"),
            ) {
                Text(
                    text = stringResource(R.string.e2ee_dialog_close),
                    color = InkSecondary,
                )
            }
        },
    )
}
