package com.example.messenger

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.MessageActionEligibility
import com.example.data.MessageManagementHelper
import com.example.data.MessageStatus
import com.example.data.MessageType
import com.example.data.ReplyDraft
import com.example.media.MediaValidator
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
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatSelectionTopAppBar(
    selectedCount: Int,
    eligibility: MessageActionEligibility,
    onClearSelection: () -> Unit,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onViewDetails: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(modifier = Modifier.background(PureWhite)) {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = CobaltContainer.copy(alpha = 0.45f),
                titleContentColor = InkPrimary,
            ),
            navigationIcon = {
                IconButton(
                    onClick = onClearSelection,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("chat_selection_close"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.chat_selection_close_cd),
                        tint = InkPrimary,
                    )
                }
            },
            title = {
                Text(
                    text = stringResource(R.string.chat_selection_count, selectedCount),
                    style = MaterialTheme.typography.titleMedium,
                    color = InkPrimary,
                    modifier = Modifier.testTag("chat_selection_count_text"),
                )
            },
            actions = {
                if (eligibility.canReply) {
                    IconButton(
                        onClick = onReply,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("selection_action_reply"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.Reply,
                            contentDescription = stringResource(R.string.chat_action_reply),
                            tint = CobaltPrimary,
                        )
                    }
                }
                if (eligibility.canCopy) {
                    IconButton(
                        onClick = onCopy,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("selection_action_copy"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(R.string.chat_action_copy),
                            tint = InkPrimary,
                        )
                    }
                }
                if (eligibility.canViewDetails) {
                    IconButton(
                        onClick = onViewDetails,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("selection_action_details"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = stringResource(R.string.chat_action_details),
                            tint = InkPrimary,
                        )
                    }
                }
                if (eligibility.canDeleteForMe) {
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("selection_action_delete"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = stringResource(R.string.chat_action_delete),
                            tint = ErrorRed,
                        )
                    }
                }
            },
        )
        HorizontalDivider(color = SubtleDivider)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageContextMenuSheet(
    message: ChatDisplayMessage,
    eligibility: MessageActionEligibility,
    onDismiss: () -> Unit,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onViewDetails: () -> Unit,
    onSelectMultiple: () -> Unit,
    onDelete: () -> Unit,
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
                .padding(bottom = 28.dp)
                .testTag("message_context_menu_sheet"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Subtle preview header of the selected message
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = SoftAlabaster,
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = when {
                        message.deletedForEveryone -> stringResource(R.string.chat_message_deleted_placeholder)
                        message.decryptionError != null -> stringResource(R.string.e2ee_message_decrypt_failed)
                        else -> MessageManagementHelper.buildSafeReplyPreview(
                            messageType = message.messageType,
                            text = message.text,
                            deletedForEveryone = false,
                        )
                    },
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontStyle = if (message.deletedForEveryone) FontStyle.Italic else FontStyle.Normal,
                    ),
                    color = InkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            if (eligibility.canReply) {
                ContextMenuActionRow(
                    icon = Icons.AutoMirrored.Outlined.Reply,
                    label = stringResource(R.string.chat_action_reply),
                    tint = CobaltPrimary,
                    testTag = "context_action_reply",
                    onClick = onReply,
                )
            }
            if (eligibility.canCopy) {
                ContextMenuActionRow(
                    icon = Icons.Outlined.ContentCopy,
                    label = stringResource(R.string.chat_action_copy),
                    tint = InkPrimary,
                    testTag = "context_action_copy",
                    onClick = onCopy,
                )
            }
            if (eligibility.canViewDetails) {
                ContextMenuActionRow(
                    icon = Icons.Outlined.Info,
                    label = stringResource(R.string.chat_action_details),
                    tint = InkPrimary,
                    testTag = "context_action_details",
                    onClick = onViewDetails,
                )
            }
            ContextMenuActionRow(
                icon = Icons.Outlined.CheckBox,
                label = stringResource(R.string.chat_action_select_more),
                tint = InkSecondary,
                testTag = "context_action_select_multiple",
                onClick = onSelectMultiple,
            )
            if (eligibility.canDeleteForMe) {
                HorizontalDivider(color = SubtleDivider, modifier = Modifier.padding(vertical = 2.dp))
                ContextMenuActionRow(
                    icon = Icons.Outlined.DeleteOutline,
                    label = stringResource(R.string.chat_action_delete),
                    tint = ErrorRed,
                    testTag = "context_action_delete",
                    onClick = onDelete,
                )
            }
        }
    }
}

@Composable
private fun ContextMenuActionRow(
    icon: ImageVector,
    label: String,
    tint: Color,
    testTag: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = PureWhite,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .minimumInteractiveComponentSize()
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = if (tint == ErrorRed) ErrorRed else InkPrimary,
            )
        }
    }
}

@Composable
fun ReplyComposerBanner(
    replyTarget: ReplyDraft,
    onCancelReply: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = SoftAlabaster,
        border = BorderStroke(1.dp, SubtleDivider),
        modifier = modifier
            .fillMaxWidth()
            .testTag("reply_composer_banner"),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(999.dp))
                        .background(CobaltPrimary),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.chat_replying_to, replyTarget.senderDisplayName),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = CobaltPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        MessageTypeMiniIcon(
                            type = replyTarget.messageType,
                            tint = InkSecondary,
                        )
                        Text(
                            text = replyTarget.preview,
                            style = MaterialTheme.typography.bodySmall,
                            color = InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (onCancelReply != null) {
                    IconButton(
                        onClick = onCancelReply,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("reply_composer_cancel"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.chat_reply_cancel_cd),
                            tint = InkSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun QuotedReplyInsideBubble(
    replySenderLabel: String,
    replyType: MessageType,
    replyPreview: String,
    originalDeleted: Boolean,
    isOutgoingBubble: Boolean,
    onJumpToOriginal: () -> Unit,
) {
    val containerColor = if (isOutgoingBubble) {
        PureWhite.copy(alpha = 0.16f)
    } else {
        SoftAlabaster
    }
    val barColor = if (isOutgoingBubble) PureWhite else CobaltPrimary
    val titleColor = if (isOutgoingBubble) PureWhite else CobaltPrimary
    val bodyColor = if (isOutgoingBubble) PureWhite.copy(alpha = 0.88f) else InkSecondary
    val jumpCd = stringResource(R.string.chat_reply_jump_cd)

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = if (isOutgoingBubble) null else BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onJumpToOriginal)
            .semantics { contentDescription = jumpCd }
            .testTag("bubble_quoted_reply"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(999.dp))
                    .background(barColor),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = replySenderLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(1.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (originalDeleted) {
                        Icon(
                            imageVector = Icons.Outlined.Block,
                            contentDescription = null,
                            tint = bodyColor,
                            modifier = Modifier.size(12.dp),
                        )
                    } else {
                        MessageTypeMiniIcon(type = replyType, tint = bodyColor)
                    }
                    Text(
                        text = if (originalDeleted) {
                            stringResource(R.string.chat_reply_original_deleted)
                        } else {
                            replyPreview
                        },
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontStyle = if (originalDeleted) FontStyle.Italic else FontStyle.Normal,
                        ),
                        color = bodyColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun DeletedTombstoneBubbleContent(
    isOutgoing: Boolean,
    timeLabel: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.Block,
            contentDescription = null,
            tint = if (isOutgoing) PureWhite.copy(alpha = 0.8f) else InkMuted,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = stringResource(R.string.chat_message_deleted_placeholder),
            style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
            color = if (isOutgoing) PureWhite.copy(alpha = 0.9f) else InkSecondary,
        )
    }
    Spacer(modifier = Modifier.height(3.dp))
    Text(
        text = timeLabel,
        style = MaterialTheme.typography.labelSmall,
        color = if (isOutgoing) PureWhite.copy(alpha = 0.72f) else InkMuted,
    )
}

@Composable
fun DeleteMessagesConfirmationDialog(
    selectedCount: Int,
    canDeleteForEveryone: Boolean,
    onDeleteForMe: () -> Unit,
    onDeleteForEveryone: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PureWhite,
        titleContentColor = InkPrimary,
        textContentColor = InkSecondary,
        title = {
            Text(
                text = if (selectedCount <= 1) {
                    stringResource(R.string.chat_delete_dialog_title)
                } else {
                    stringResource(R.string.chat_delete_dialog_multi_title, selectedCount)
                },
                style = MaterialTheme.typography.titleMedium,
                color = InkPrimary,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (canDeleteForEveryone) {
                        stringResource(R.string.chat_delete_for_everyone_desc)
                    } else {
                        stringResource(R.string.chat_delete_for_me_desc)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkSecondary,
                )
                if (canDeleteForEveryone) {
                    Button(
                        onClick = onDeleteForEveryone,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ErrorRed,
                            contentColor = PureWhite,
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("confirm_delete_for_everyone"),
                    ) {
                        Text(text = stringResource(R.string.chat_delete_for_everyone))
                    }
                    OutlinedButton(
                        onClick = onDeleteForMe,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, HairlineBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("confirm_delete_for_me"),
                    ) {
                        Text(
                            text = stringResource(R.string.chat_delete_for_me),
                            color = InkPrimary,
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (!canDeleteForEveryone) {
                Button(
                    onClick = onDeleteForMe,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ErrorRed,
                        contentColor = PureWhite,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("confirm_delete_for_me"),
                ) {
                    Text(text = stringResource(R.string.chat_delete_for_me))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("cancel_delete_dialog"),
            ) {
                Text(
                    text = stringResource(R.string.chat_delete_cancel),
                    color = InkSecondary,
                )
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageDetailsBottomSheet(
    message: ChatDisplayMessage,
    senderDisplayName: String,
    onDismiss: () -> Unit,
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
                .padding(bottom = 28.dp)
                .testTag("message_details_sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Surface(
                    shape = CircleShape,
                    color = CobaltContainer,
                    modifier = Modifier.size(38.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = null,
                            tint = CobaltPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = stringResource(R.string.chat_details_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = InkPrimary,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("message_details_close"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.chat_details_close_cd),
                        tint = InkSecondary,
                    )
                }
            }

            HorizontalDivider(color = SubtleDivider)

            DetailRow(
                label = stringResource(R.string.chat_details_type),
                value = when (message.messageType) {
                    MessageType.TEXT -> "Text"
                    MessageType.IMAGE -> stringResource(R.string.chat_media_photo_label)
                    MessageType.VIDEO -> stringResource(R.string.chat_media_video_label)
                    MessageType.VOICE -> stringResource(R.string.voice_message_label)
                },
            )
            DetailRow(
                label = stringResource(R.string.chat_details_encryption),
                value = if (message.isEndToEndEncrypted) {
                    stringResource(R.string.chat_details_encryption_e2ee)
                } else {
                    stringResource(R.string.chat_details_encryption_legacy)
                },
            )
            DetailRow(
                label = stringResource(R.string.chat_details_sender),
                value = senderDisplayName,
            )
            DetailRow(
                label = stringResource(R.string.chat_details_status),
                value = when (message.status) {
                    MessageStatus.PENDING -> stringResource(R.string.chat_status_sending)
                    MessageStatus.FAILED -> stringResource(R.string.chat_failed_tap_retry)
                    MessageStatus.SENT -> stringResource(R.string.chat_status_sent_cd)
                    MessageStatus.DELIVERED -> stringResource(R.string.chat_status_delivered_cd)
                    MessageStatus.SEEN -> stringResource(R.string.chat_status_seen_cd)
                },
            )

            DetailRow(
                label = stringResource(R.string.chat_details_sent_at),
                value = formatDetailedTimestamp(message.serverTimestamp?.toDate()?.time ?: message.createdAtMillis),
                isMonospace = true,
            )

            message.deliveredAtMillis?.let { deliveredMs ->
                DetailRow(
                    label = stringResource(R.string.chat_details_delivered_at),
                    value = formatDetailedTimestamp(deliveredMs),
                    isMonospace = true,
                )
            }

            message.seenAtMillis?.let { seenMs ->
                DetailRow(
                    label = stringResource(R.string.chat_details_seen_at),
                    value = formatDetailedTimestamp(seenMs),
                    isMonospace = true,
                )
            }

            message.durationMs?.takeIf { it > 0L }?.let { dur ->
                DetailRow(
                    label = stringResource(R.string.chat_details_duration),
                    value = MediaValidator.formatDurationMs(dur),
                    isMonospace = true,
                )
            }

            message.fileSize?.takeIf { it > 0L }?.let { sizeBytes ->
                DetailRow(
                    label = stringResource(R.string.chat_details_size),
                    value = MediaValidator.formatFileSize(sizeBytes),
                    isMonospace = true,
                )
            }
        }
    }
}

@Composable
private fun DetailRow(
    label: String,
    value: String,
    isMonospace: Boolean = false,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = SoftAlabaster,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = value,
                style = if (isMonospace) {
                    MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily)
                } else {
                    MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium)
                },
                color = InkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MessageTypeMiniIcon(
    type: MessageType,
    tint: Color,
) {
    val icon = when (type) {
        MessageType.IMAGE -> Icons.Outlined.Photo
        MessageType.VIDEO -> Icons.Outlined.Videocam
        MessageType.VOICE -> Icons.Outlined.Mic
        MessageType.TEXT -> null
    }
    if (icon != null) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(13.dp),
        )
    }
}

private fun formatDetailedTimestamp(millis: Long): String {
    return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))
}
