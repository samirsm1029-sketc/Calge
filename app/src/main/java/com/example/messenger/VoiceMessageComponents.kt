package com.example.messenger

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.net.Uri
import java.io.File
import com.example.R
import com.example.data.MessageStatus
import com.example.media.MediaValidator
import com.example.media.RecordedVoiceAttachment
import com.example.media.VoicePlaybackState
import com.example.media.VoiceRecordingState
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
import kotlin.math.roundToInt

@Composable
fun VoiceWaveformView(
    bars: List<Float>,
    progress: Float,
    activeColor: Color,
    inactiveColor: Color,
    interactive: Boolean,
    onSeek: ((Float) -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val safeBars = if (bars.isEmpty()) List(32) { 0.25f } else bars
    val clampedProgress = progress.coerceIn(0f, 1f)

    Canvas(
        modifier = modifier
            .height(28.dp)
            .then(
                if (interactive && onSeek != null) {
                    Modifier
                        .pointerInput(onSeek, onLongPress) {
                            detectTapGestures(
                                onLongPress = onLongPress?.let { cb -> { cb() } },
                                onTap = { tapOffset ->
                                    if (size.width > 0) {
                                        onSeek((tapOffset.x / size.width.toFloat()).coerceIn(0f, 1f))
                                    }
                                },
                            )
                        }
                        .pointerInput(onSeek) {
                            detectHorizontalDragGestures { change, _ ->
                                change.consume()
                                if (size.width > 0) {
                                    onSeek((change.position.x / size.width.toFloat()).coerceIn(0f, 1f))
                                }
                            }
                        }
                } else {
                    Modifier
                }
            ),
    ) {
        val count = safeBars.size
        val slotWidth = size.width / count.toFloat()
        val barWidth = (slotWidth * 0.56f).coerceIn(2.dp.toPx(), 4.dp.toPx())
        val corner = barWidth / 2f
        val minBarHeight = 4.dp.toPx()

        for (i in 0 until count) {
            val amplitude = safeBars[i].coerceIn(0.1f, 1f)
            val barHeight = (size.height * amplitude).coerceAtLeast(minBarHeight)
            val left = i * slotWidth + (slotWidth - barWidth) / 2f
            val top = (size.height - barHeight) / 2f
            val barCenterFraction = (i + 0.5f) / count.toFloat()
            val color = if (barCenterFraction <= clampedProgress) activeColor else inactiveColor

            drawRoundRect(
                color = color,
                topLeft = Offset(left, top),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(corner, corner),
            )
        }
    }
}

@Composable
fun VoiceLiveRecordingStatusStrip(
    recording: VoiceRecordingState.Recording,
    modifier: Modifier = Modifier,
) {
    val dotColor by animateColorAsState(
        targetValue = if ((recording.elapsedMs / 450L) % 2L == 0L) ErrorRed else ErrorRed.copy(alpha = 0.35f),
        label = "recording_dot_pulse",
    )

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = SoftAlabaster,
        border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.25f)),
        modifier = modifier
            .height(52.dp)
            .testTag("voice_recording_indicator"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = MediaValidator.formatDurationMs(recording.elapsedMs),
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                ),
                color = InkPrimary,
                modifier = Modifier.testTag("voice_recording_duration"),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                VoiceWaveformView(
                    bars = recording.liveAmplitudes.ifEmpty { List(24) { 0.14f } },
                    progress = 1f,
                    activeColor = CobaltPrimary,
                    inactiveColor = HairlineBorder,
                    interactive = false,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!recording.isLocked) {
                    Text(
                        text = stringResource(R.string.voice_slide_cancel_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = InkSecondary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
fun VoiceLockedRecordingBar(
    recording: VoiceRecordingState.Recording,
    onCancel: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = PureWhite,
        border = BorderStroke(1.dp, SubtleDivider),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = ErrorContainer,
                modifier = Modifier.size(48.dp),
            ) {
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .fillMaxSize()
                        .minimumInteractiveComponentSize()
                        .testTag("voice_record_cancel_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = stringResource(R.string.voice_cancel_cd),
                        tint = ErrorRed,
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            VoiceLiveRecordingStatusStrip(
                recording = recording,
                modifier = Modifier.weight(1f),
            )

            Spacer(modifier = Modifier.width(10.dp))

            Surface(
                shape = CircleShape,
                color = CobaltPrimary,
                modifier = Modifier.size(48.dp),
            ) {
                IconButton(
                    onClick = onStop,
                    modifier = Modifier
                        .fillMaxSize()
                        .minimumInteractiveComponentSize()
                        .testTag("voice_record_stop_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = stringResource(R.string.voice_stop_cd),
                        tint = PureWhite,
                    )
                }
            }
        }
    }
}

@Composable
fun VoiceRecordingPreviewBar(
    recorded: RecordedVoiceAttachment,
    playbackState: VoicePlaybackState,
    canSend: Boolean,
    onTogglePlay: () -> Unit,
    onSeek: (Float) -> Unit,
    onDelete: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val previewId = ConversationViewModel.previewAudioId(recorded.messageId)
    val isActive = playbackState.activeId == previewId
    val isPlaying = isActive && playbackState.isPlaying
    val isBuffering = isActive && playbackState.isBuffering
    val totalMs = if (isActive && playbackState.durationMs > 0L) playbackState.durationMs else recorded.durationMs
    val positionMs = if (isActive) playbackState.positionMs.coerceIn(0L, totalMs) else 0L
    val progress = if (totalMs > 0L && isActive) (positionMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f) else 0f

    Surface(
        color = PureWhite,
        border = BorderStroke(1.dp, SubtleDivider),
        modifier = modifier
            .fillMaxWidth()
            .testTag("voice_preview_bar"),
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Surface(
                    shape = CircleShape,
                    color = ErrorContainer,
                    modifier = Modifier.size(48.dp),
                ) {
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier
                            .fillMaxSize()
                            .minimumInteractiveComponentSize()
                            .testTag("voice_preview_delete"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = stringResource(R.string.voice_preview_delete_cd),
                            tint = ErrorRed,
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = SoftAlabaster,
                    border = BorderStroke(1.dp, HairlineBorder),
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = CobaltPrimary,
                            modifier = Modifier.size(40.dp),
                        ) {
                            IconButton(
                                onClick = onTogglePlay,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .minimumInteractiveComponentSize()
                                    .testTag("voice_preview_play_pause"),
                            ) {
                                when {
                                    isBuffering -> CircularProgressIndicator(
                                        color = PureWhite,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    isPlaying -> Icon(
                                        imageVector = Icons.Rounded.Pause,
                                        contentDescription = stringResource(R.string.voice_pause_cd),
                                        tint = PureWhite,
                                    )
                                    else -> Icon(
                                        imageVector = Icons.Rounded.PlayArrow,
                                        contentDescription = stringResource(R.string.voice_play_cd),
                                        tint = PureWhite,
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.width(10.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            VoiceWaveformView(
                                bars = recorded.waveformBars,
                                progress = progress,
                                activeColor = CobaltPrimary,
                                inactiveColor = InkMuted.copy(alpha = 0.35f),
                                interactive = true,
                                onSeek = onSeek,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = if (isActive && positionMs > 0L) {
                                        "${MediaValidator.formatDurationMs(positionMs)} / ${MediaValidator.formatDurationMs(totalMs)}"
                                    } else {
                                        MediaValidator.formatDurationMs(totalMs)
                                    },
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                    ),
                                    color = InkSecondary,
                                )
                                Text(
                                    text = stringResource(R.string.voice_preview_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CobaltPrimary,
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    shape = CircleShape,
                    color = if (canSend) CobaltPrimary else CoolMistSurface,
                    modifier = Modifier.size(48.dp),
                ) {
                    IconButton(
                        onClick = onSend,
                        enabled = canSend,
                        modifier = Modifier
                            .fillMaxSize()
                            .minimumInteractiveComponentSize()
                            .testTag("voice_preview_send"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = stringResource(R.string.voice_preview_send_cd),
                            tint = if (canSend) PureWhite else InkMuted,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            if (isActive && playbackState.errorMessage != null) {
                Text(
                    text = playbackState.errorMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = ErrorRed,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
    }
}

@Composable
fun VoiceMessageBubbleContent(
    message: ChatDisplayMessage,
    isOutgoing: Boolean,
    isFailed: Boolean,
    playbackState: VoicePlaybackState,
    onTogglePlay: (sourceUri: String, durationMs: Long) -> Unit,
    onSeek: (fraction: Float, sourceUri: String, durationMs: Long) -> Unit,
    onLongPress: (() -> Unit)? = null,
    onRetryDecryptAudio: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    // E2EE voice blobs stored remotely are encrypted (.enc) and MUST only play after local decryption.
    val sourceUri = if (message.isEndToEndEncrypted) {
        message.localAudioPath?.takeIf { it.isNotBlank() && File(it).exists() }?.let {
            Uri.fromFile(File(it)).toString()
        }
    } else {
        message.audioURL?.takeIf { it.isNotBlank() }
            ?: message.localAudioPath?.let { "file://$it" }
    }
    val isPending = message.status == MessageStatus.PENDING
    val isDecryptingAudio = message.isEndToEndEncrypted &&
        !isPending &&
        !isFailed &&
        message.decryptionError == null &&
        !message.mediaDecryptFailed &&
        sourceUri == null
    val isAudioDecryptError = message.isEndToEndEncrypted &&
        !isPending &&
        !isFailed &&
        (message.decryptionError != null || message.mediaDecryptFailed) &&
        sourceUri == null
    val isThisActive = playbackState.activeId == message.messageId
    val isPlaying = isThisActive && playbackState.isPlaying
    val isBuffering = isThisActive && playbackState.isBuffering
    val hasPlaybackError = (isThisActive && playbackState.errorAudioId == message.messageId) || isAudioDecryptError

    val totalDurationMs = if (isThisActive && playbackState.durationMs > 0L) {
        playbackState.durationMs
    } else {
        (message.durationMs ?: 0L).coerceAtLeast(0L)
    }
    val currentPosMs = if (isThisActive) {
        playbackState.positionMs.coerceIn(0L, totalDurationMs.coerceAtLeast(playbackState.positionMs))
    } else {
        0L
    }
    val progress = if (isThisActive && totalDurationMs > 0L) {
        (currentPosMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    val bars = message.waveformBars.ifEmpty {
        MediaValidator.deterministicWaveform(message.messageId)
    }

    val buttonContainerColor = when {
        isFailed || isAudioDecryptError -> ErrorRed
        isOutgoing -> PureWhite
        else -> CobaltPrimary
    }
    val buttonIconColor = when {
        isFailed || isAudioDecryptError -> PureWhite
        isOutgoing -> CobaltPrimary
        else -> PureWhite
    }
    val activeWaveColor = when {
        isFailed || isAudioDecryptError -> ErrorRed
        isOutgoing -> PureWhite
        else -> CobaltPrimary
    }
    val inactiveWaveColor = when {
        isFailed || isAudioDecryptError -> ErrorRed.copy(alpha = 0.25f)
        isOutgoing -> PureWhite.copy(alpha = 0.35f)
        else -> InkMuted.copy(alpha = 0.32f)
    }

    Column(
        modifier = modifier
            .widthIn(min = 215.dp, max = 275.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Surface(
                shape = CircleShape,
                color = buttonContainerColor,
                modifier = Modifier.size(44.dp),
            ) {
                IconButton(
                    onClick = {
                        when {
                            isAudioDecryptError -> onRetryDecryptAudio?.invoke()
                            !isPending && !isFailed && sourceUri != null -> onTogglePlay(sourceUri, totalDurationMs)
                        }
                    },
                    enabled = (!isPending && !isFailed && sourceUri != null) ||
                        (isAudioDecryptError && onRetryDecryptAudio != null),
                    modifier = Modifier
                        .fillMaxSize()
                        .minimumInteractiveComponentSize()
                        .testTag("voice_play_button_${message.messageId}"),
                ) {
                    when {
                        isPending -> CircularProgressIndicator(
                            progress = { (message.uploadProgress ?: 0.05f).coerceIn(0f, 1f) },
                            color = buttonIconColor,
                            trackColor = buttonIconColor.copy(alpha = 0.25f),
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(20.dp),
                        )
                        isBuffering || isDecryptingAudio -> CircularProgressIndicator(
                            color = buttonIconColor,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(20.dp),
                        )
                        hasPlaybackError -> Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.voice_retry_play_cd),
                            tint = buttonIconColor,
                        )
                        isPlaying -> Icon(
                            imageVector = Icons.Rounded.Pause,
                            contentDescription = stringResource(R.string.voice_pause_cd),
                            tint = buttonIconColor,
                        )
                        else -> Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.voice_play_cd),
                            tint = buttonIconColor,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                VoiceWaveformView(
                    bars = bars,
                    progress = progress,
                    activeColor = activeWaveColor,
                    inactiveColor = inactiveWaveColor,
                    interactive = !isPending && !isFailed && sourceUri != null,
                    onSeek = { frac ->
                        if (sourceUri != null) {
                            onSeek(frac, sourceUri, totalDurationMs)
                        }
                    },
                    onLongPress = onLongPress,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("voice_waveform_${message.messageId}"),
                )
                Spacer(modifier = Modifier.height(3.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val timeDisplay = when {
                        isPending -> {
                            val pct = ((message.uploadProgress ?: 0f) * 100f).roundToInt()
                            stringResource(R.string.chat_media_uploading, pct.coerceAtLeast(1))
                        }
                        isDecryptingAudio -> stringResource(R.string.e2ee_decrypting_media)
                        isAudioDecryptError -> stringResource(R.string.e2ee_media_decrypt_failed)
                        isThisActive -> "${MediaValidator.formatDurationMs(currentPosMs)} / ${MediaValidator.formatDurationMs(totalDurationMs)}"
                        else -> MediaValidator.formatDurationMs(totalDurationMs)
                    }
                    Text(
                        text = timeDisplay,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                        ),
                        color = when {
                            isFailed || isAudioDecryptError -> if (isOutgoing) PureWhite else ErrorRed
                            isOutgoing -> PureWhite.copy(alpha = 0.85f)
                            else -> InkSecondary
                        },
                    )
                }
            }
        }

        if (isPending) {
            LinearProgressIndicator(
                progress = { (message.uploadProgress ?: 0.05f).coerceIn(0f, 1f) },
                color = PureWhite,
                trackColor = PureWhite.copy(alpha = 0.25f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(999.dp)),
            )
        }

        if (isThisActive && playbackState.errorAudioId == message.messageId && !playbackState.errorMessage.isNullOrBlank()) {
            Text(
                text = playbackState.errorMessage,
                style = MaterialTheme.typography.labelSmall,
                color = if (isOutgoing) PureWhite else ErrorRed,
            )
        }
    }
}

@Composable
fun RecordAudioPermissionDialog(
    permanentlyDenied: Boolean,
    onAllowClick: () -> Unit,
    onOpenSettingsClick: () -> Unit,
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
                color = CobaltContainer,
                modifier = Modifier.size(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.Mic,
                        contentDescription = null,
                        tint = CobaltPrimary,
                    )
                }
            }
        },
        title = {
            Text(
                text = stringResource(R.string.voice_permission_title),
                style = MaterialTheme.typography.titleMedium,
                color = InkPrimary,
            )
        },
        text = {
            Text(
                text = stringResource(
                    if (permanentlyDenied) R.string.voice_permission_denied_note
                    else R.string.voice_permission_rationale
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = InkSecondary,
            )
        },
        confirmButton = {
            Button(
                onClick = if (permanentlyDenied) onOpenSettingsClick else onAllowClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CobaltPrimary,
                    contentColor = PureWhite,
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("voice_permission_confirm_button"),
            ) {
                Text(
                    text = stringResource(
                        if (permanentlyDenied) R.string.voice_permission_settings
                        else R.string.voice_permission_allow
                    )
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("voice_permission_dismiss_button"),
            ) {
                Text(
                    text = stringResource(R.string.voice_permission_not_now),
                    color = InkSecondary,
                )
            }
        },
    )
}
