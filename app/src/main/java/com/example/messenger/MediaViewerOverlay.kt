package com.example.messenger

import android.net.Uri
import android.os.Build
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import java.io.File
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest
import com.example.R
import com.example.data.MessageType
import com.example.data.ReplyDraft
import com.example.data.SecurityValidator
import com.example.media.MediaAttachmentManager
import com.example.media.MediaValidator
import com.example.media.StagedMediaAttachment
import com.example.security.FlagSecureEffect
import com.example.ui.theme.CobaltContainer
import com.example.ui.theme.CobaltPrimary
import com.example.ui.theme.ErrorContainer
import com.example.ui.theme.ErrorRed
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SoftAlabaster
import com.example.ui.theme.SubtleDivider
import com.example.ui.theme.SuccessGreen
import kotlinx.coroutines.launch

@Composable
fun PreSendMediaPreviewDialog(
    staged: StagedMediaAttachment,
    canSend: Boolean,
    replyTarget: ReplyDraft? = null,
    screenshotProtectionEnabled: Boolean = true,
    onDismiss: () -> Unit,
    onSend: (caption: String) -> Unit,
) {
    var caption by rememberSaveable(staged.messageId) { mutableStateOf("") }
    val isVideo = staged.messageType == MessageType.VIDEO

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        FlagSecureEffect(enabled = screenshotProtectionEnabled)
        Surface(
            color = PureWhite,
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding()
                .testTag("media_preview_dialog"),
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    modifier = Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("media_preview_close"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.chat_preview_cancel),
                            tint = InkPrimary,
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(
                            if (isVideo) R.string.chat_preview_video_title else R.string.chat_preview_photo_title
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        color = InkPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Surface(
                        color = SoftAlabaster,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, HairlineBorder),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Icon(
                                imageVector = if (isVideo) Icons.Outlined.Videocam else Icons.Outlined.Photo,
                                contentDescription = null,
                                tint = CobaltPrimary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = buildString {
                                    append(MediaValidator.formatFileSize(staged.fileSize))
                                    if (isVideo && staged.durationMs > 0L) {
                                        append(" • ")
                                        append(MediaValidator.formatDurationMs(staged.durationMs))
                                    }
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = InkSecondary,
                            )
                        }
                    }
                }

                HorizontalDivider(color = SubtleDivider)

                Box(
                    modifier = Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = SoftAlabaster,
                        border = BorderStroke(1.dp, HairlineBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 220.dp, max = 420.dp),
                    ) {
                        if (isVideo) {
                            PreviewVideoPlayer(
                                fileUri = Uri.fromFile(staged.localMediaFile),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(20.dp)),
                            )
                        } else {
                            AsyncImage(
                                model = staged.localMediaFile,
                                contentDescription = staged.safeFileName,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(8.dp)
                                    .clip(RoundedCornerShape(14.dp)),
                            )
                        }
                    }
                }

                HorizontalDivider(color = SubtleDivider)

                if (replyTarget != null) {
                    ReplyComposerBanner(
                        replyTarget = replyTarget,
                        onCancelReply = null,
                    )
                }

                Column(
                    modifier = Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = staged.safeFileName,
                        style = MaterialTheme.typography.labelMedium,
                        color = InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    OutlinedTextField(
                        value = caption,
                        onValueChange = { if (it.length <= 4000) caption = it },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.chat_preview_caption_placeholder),
                                color = InkMuted,
                            )
                        },
                        maxLines = 3,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Send,
                        ),
                        keyboardActions = KeyboardActions(
                            onSend = { if (canSend) onSend(caption) },
                        ),
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = CobaltPrimary,
                            unfocusedBorderColor = HairlineBorder,
                            focusedContainerColor = SoftAlabaster,
                            unfocusedContainerColor = SoftAlabaster,
                            focusedTextColor = InkPrimary,
                            unfocusedTextColor = InkPrimary,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("media_preview_caption_input"),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, HairlineBorder),
                            contentPadding = PaddingValues(vertical = 14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("media_preview_cancel"),
                        ) {
                            Text(
                                text = stringResource(R.string.chat_preview_cancel),
                                style = MaterialTheme.typography.labelLarge,
                                color = InkPrimary,
                            )
                        }

                        Button(
                            onClick = { onSend(caption) },
                            enabled = canSend,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CobaltPrimary,
                                contentColor = PureWhite,
                            ),
                            contentPadding = PaddingValues(vertical = 14.dp),
                            modifier = Modifier
                                .weight(1.4f)
                                .minimumInteractiveComponentSize()
                                .testTag("media_preview_send"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.chat_preview_send),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewVideoPlayer(
    fileUri: Uri,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val exoPlayer = remember(fileUri) {
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        ExoPlayer.Builder(context)
            .setAudioAttributes(audioAttributes, true)
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(fileUri))
                playWhenReady = false
                prepare()
            }
    }

    DisposableEffect(exoPlayer, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            exoPlayer.release()
        }
    }

    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = true
                player = exoPlayer
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
        },
        update = { playerView ->
            if (playerView.player !== exoPlayer) {
                playerView.player = exoPlayer
            }
        },
        modifier = modifier.testTag("media_preview_video_player"),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaViewerOverlay(
    message: ChatDisplayMessage,
    screenshotProtectionEnabled: Boolean = true,
    onResolveMediaPath: (suspend (ChatDisplayMessage) -> Result<String>)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isVideo = message.messageType == MessageType.VIDEO
    val resolvedFileName = message.fileName?.takeIf { it.isNotBlank() }
        ?: if (isVideo) "video.mp4" else "photo.jpg"
    val resolvedMime = message.mimeType?.takeIf { it.isNotBlank() }
        ?: if (isVideo) "video/mp4" else "image/jpeg"

    var isSaving by remember { mutableStateOf(false) }
    var saveFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    var resolveRetryNonce by remember { mutableIntStateOf(0) }
    var isDecryptingMedia by remember(message.messageId) {
        mutableStateOf(message.isEndToEndEncrypted && message.localMediaPath.isNullOrBlank())
    }
    var resolvedLocalFile by remember(message.messageId) {
        mutableStateOf(
            message.localMediaPath?.takeIf { it.isNotBlank() && File(it).exists() }?.let(::File)
        )
    }
    var mediaResolveError by remember(message.messageId) { mutableStateOf<String?>(null) }

    LaunchedEffect(message.messageId, message.isEndToEndEncrypted, resolveRetryNonce) {
        if (!message.isEndToEndEncrypted) {
            isDecryptingMedia = false
            mediaResolveError = null
            return@LaunchedEffect
        }
        val existing = message.localMediaPath?.takeIf { it.isNotBlank() && File(it).exists() }?.let(::File)
        if (existing != null) {
            resolvedLocalFile = existing
            isDecryptingMedia = false
            mediaResolveError = null
            return@LaunchedEffect
        }
        if (onResolveMediaPath == null) {
            isDecryptingMedia = false
            mediaResolveError = context.getString(R.string.e2ee_media_decrypt_failed)
            return@LaunchedEffect
        }
        isDecryptingMedia = true
        mediaResolveError = null
        val res = onResolveMediaPath(message)
        isDecryptingMedia = false
        res.fold(
            onSuccess = { path ->
                val f = File(path)
                if (f.exists() && f.length() > 0L) {
                    resolvedLocalFile = f
                } else {
                    mediaResolveError = context.getString(R.string.e2ee_media_decrypt_failed)
                }
            },
            onFailure = { err ->
                mediaResolveError = SecurityValidator.toSafeUiErrorMessage(
                    err,
                    context.getString(R.string.e2ee_media_decrypt_failed),
                )
            },
        )
    }

    val mediaUrl = if (message.isEndToEndEncrypted) {
        resolvedLocalFile?.let { Uri.fromFile(it).toString() }
    } else {
        message.mediaURL
    }
    if (!message.isEndToEndEncrypted && mediaUrl.isNullOrBlank()) return

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(resolvedMime),
    ) { destUri ->
        if (destUri != null) {
            isSaving = true
            saveFeedback = null
            scope.launch {
                val localFile = resolvedLocalFile
                val result = if (message.isEndToEndEncrypted && localFile != null) {
                    MediaAttachmentManager.copyLocalFileToUri(
                        context = context,
                        sourceFile = localFile,
                        destinationUri = destUri,
                    )
                } else if (!message.isEndToEndEncrypted && mediaUrl != null) {
                    MediaAttachmentManager.writeRemoteUrlToUri(
                        context = context,
                        sourceUrl = mediaUrl,
                        destinationUri = destUri,
                    )
                } else {
                    Result.failure(IllegalStateException("Media is not decrypted yet."))
                }
                isSaving = false
                saveFeedback = result.fold(
                    onSuccess = { true to context.getString(R.string.viewer_saved_image) },
                    onFailure = { err ->
                        false to SecurityValidator.toSafeUiErrorMessage(err, "Download failed.")
                    },
                )
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        FlagSecureEffect(enabled = screenshotProtectionEnabled)
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .testTag("media_viewer_dialog"),
            containerColor = PureWhite,
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                Column(modifier = Modifier.background(PureWhite)) {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = PureWhite,
                            titleContentColor = InkPrimary,
                        ),
                        navigationIcon = {
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("media_viewer_close"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.viewer_close_cd),
                                    tint = InkPrimary,
                                )
                            }
                        },
                        title = {
                            Column {
                                Text(
                                    text = resolvedFileName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val subtitle = buildList {
                                    if (message.isEndToEndEncrypted) {
                                        add(stringResource(R.string.e2ee_badge_encrypted))
                                    } else {
                                        add(stringResource(R.string.e2ee_badge_legacy))
                                    }
                                    message.fileSize?.takeIf { it > 0L }?.let {
                                        add(MediaValidator.formatFileSize(it))
                                    }
                                    if (isVideo) {
                                        message.durationMs?.takeIf { it > 0L }?.let {
                                            add(MediaValidator.formatDurationMs(it))
                                        }
                                    }
                                }.joinToString(" • ")
                                if (subtitle.isNotEmpty()) {
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = InkSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        },
                        actions = {
                            val canSave = !isVideo &&
                                (!message.isEndToEndEncrypted || resolvedLocalFile != null)
                            if (canSave) {
                                OutlinedButton(
                                    onClick = {
                                        if (isSaving) return@OutlinedButton
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                            isSaving = true
                                            saveFeedback = null
                                            scope.launch {
                                                val localFile = resolvedLocalFile
                                                val res = if (message.isEndToEndEncrypted && localFile != null) {
                                                    MediaAttachmentManager.saveLocalFileToMediaStore(
                                                        context = context,
                                                        sourceFile = localFile,
                                                        fileName = resolvedFileName,
                                                        mimeType = resolvedMime,
                                                    )
                                                } else if (!message.isEndToEndEncrypted && mediaUrl != null) {
                                                    MediaAttachmentManager.saveImageToMediaStore(
                                                        context = context,
                                                        sourceUrl = mediaUrl,
                                                        fileName = resolvedFileName,
                                                        mimeType = resolvedMime,
                                                    )
                                                } else {
                                                    Result.failure(IllegalStateException("Decrypted file unavailable."))
                                                }
                                                isSaving = false
                                                saveFeedback = res.fold(
                                                    onSuccess = {
                                                        true to context.getString(R.string.viewer_saved_image)
                                                    },
                                                    onFailure = { err ->
                                                        false to SecurityValidator.toSafeUiErrorMessage(
                                                            err,
                                                            "Download failed.",
                                                        )
                                                    },
                                                )
                                            }
                                        } else {
                                            createDocumentLauncher.launch(resolvedFileName)
                                        }
                                    },
                                    enabled = !isSaving,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, HairlineBorder),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .padding(end = 8.dp)
                                        .minimumInteractiveComponentSize()
                                        .testTag("media_viewer_save_button"),
                                ) {
                                    if (isSaving) {
                                        CircularProgressIndicator(
                                            color = CobaltPrimary,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(R.string.viewer_saving_image),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = CobaltPrimary,
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Outlined.Download,
                                            contentDescription = null,
                                            tint = CobaltPrimary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(R.string.viewer_save_image),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = CobaltPrimary,
                                        )
                                    }
                                }
                            }
                        },
                    )
                    HorizontalDivider(color = SubtleDivider)
                }
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(PureWhite)
                    .padding(innerPadding),
            ) {
                saveFeedback?.let { (isSuccess, text) ->
                    Surface(
                        color = if (isSuccess) CobaltContainer else ErrorContainer,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            1.dp,
                            if (isSuccess) SuccessGreen.copy(alpha = 0.35f) else ErrorRed.copy(alpha = 0.25f),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .testTag("media_viewer_save_feedback"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(12.dp),
                        ) {
                            Icon(
                                imageVector = if (isSuccess) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                                contentDescription = null,
                                tint = if (isSuccess) SuccessGreen else ErrorRed,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (isSuccess) InkPrimary else ErrorRed,
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        isDecryptingMedia -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator(color = CobaltPrimary)
                                Text(
                                    text = stringResource(R.string.e2ee_decrypting_media),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = InkSecondary,
                                )
                            }
                        }
                        mediaResolveError != null || mediaUrl.isNullOrBlank() -> {
                            ViewerErrorCard(
                                message = mediaResolveError ?: stringResource(R.string.e2ee_media_decrypt_failed),
                                onRetry = { resolveRetryNonce += 1 },
                            )
                        }
                        isVideo -> {
                            FullScreenVideoViewer(
                                videoUrl = mediaUrl,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        else -> {
                            FullScreenZoomableImageViewer(
                                imageUrl = mediaUrl,
                                contentDescription = resolvedFileName,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }

                if (message.text.isNotBlank()) {
                    HorizontalDivider(color = SubtleDivider)
                    Surface(
                        color = SoftAlabaster,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = message.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = InkPrimary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FullScreenZoomableImageViewer(
    imageUrl: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var retryNonce by remember { mutableIntStateOf(0) }
    var imageState by remember { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    var scale by remember(imageUrl, retryNonce) { mutableFloatStateOf(1f) }
    var offset by remember(imageUrl, retryNonce) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    val request = remember(imageUrl, retryNonce) {
        ImageRequest.Builder(context)
            .data(imageUrl)
            .setParameter("retry", retryNonce, memoryCacheKey = null)
            .crossfade(true)
            .build()
    }

    Box(
        modifier = modifier
            .background(SoftAlabaster)
            .clipToBounds()
            .onSizeChanged { containerSize = it }
            .pointerInput(imageUrl, retryNonce) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.05f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.5f
                        }
                    },
                )
            }
            .pointerInput(imageUrl, retryNonce) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val nextScale = (scale * zoom).coerceIn(1f, 4f)
                    if (nextScale <= 1.01f) {
                        scale = 1f
                        offset = Offset.Zero
                    } else {
                        val maxX = ((containerSize.width * (nextScale - 1f)) / 2f).coerceAtLeast(0f)
                        val maxY = ((containerSize.height * (nextScale - 1f)) / 2f).coerceAtLeast(0f)
                        scale = nextScale
                        offset = Offset(
                            x = (offset.x + pan.x).coerceIn(-maxX, maxX),
                            y = (offset.y + pan.y).coerceIn(-maxY, maxY),
                        )
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = request,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            onState = { imageState = it },
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp)
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offset.x,
                    translationY = offset.y,
                )
                .testTag("media_viewer_image"),
        )

        when (imageState) {
            is AsyncImagePainter.State.Loading -> {
                CircularProgressIndicator(color = CobaltPrimary)
            }
            is AsyncImagePainter.State.Error -> {
                ViewerErrorCard(
                    message = stringResource(R.string.viewer_image_error),
                    onRetry = { retryNonce += 1 },
                )
            }
            else -> Unit
        }
    }
}

@Composable
private fun FullScreenVideoViewer(
    videoUrl: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var retryNonce by remember { mutableIntStateOf(0) }
    var isBuffering by remember(videoUrl, retryNonce) { mutableStateOf(true) }
    var playbackError by remember(videoUrl, retryNonce) { mutableStateOf<String?>(null) }

    val exoPlayer = remember(videoUrl, retryNonce) {
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        ExoPlayer.Builder(context)
            .setAudioAttributes(audioAttributes, true)
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(videoUrl))
                playWhenReady = false
                prepare()
            }
    }

    DisposableEffect(exoPlayer, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    playbackError = null
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                playbackError = SecurityValidator.toSafeUiErrorMessage(
                    error,
                    context.getString(R.string.viewer_video_error),
                )
            }
        }
        exoPlayer.addListener(listener)

        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    Box(
        modifier = modifier
            .background(SoftAlabaster)
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (playbackError != null) {
            ViewerErrorCard(
                message = playbackError!!,
                onRetry = { retryNonce += 1 },
            )
        } else {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = SoftAlabaster,
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                useController = true
                                player = exoPlayer
                                layoutParams = FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                            }
                        },
                        update = { playerView ->
                            if (playerView.player !== exoPlayer) {
                                playerView.player = exoPlayer
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(18.dp))
                            .testTag("media_viewer_video_player"),
                    )

                    if (isBuffering) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = PureWhite.copy(alpha = 0.92f),
                            border = BorderStroke(1.dp, HairlineBorder),
                        ) {
                            CircularProgressIndicator(
                                color = CobaltPrimary,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerErrorCard(
    message: String,
    onRetry: () -> Unit,
) {
    Surface(
        color = ErrorContainer,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.25f)),
        modifier = Modifier
            .widthIn(max = 360.dp)
            .padding(20.dp),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = ErrorRed,
                modifier = Modifier.size(28.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = ErrorRed,
            )
            OutlinedButton(
                onClick = onRetry,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.35f)),
                modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = null,
                    tint = ErrorRed,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.viewer_retry),
                    style = MaterialTheme.typography.labelLarge,
                    color = ErrorRed,
                )
            }
        }
    }
}
