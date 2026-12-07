package com.example.messenger

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.backup.AutoBackupPolicy
import com.example.backup.BackupConstants
import com.example.backup.BackupCryptoEngine
import com.example.backup.BackupOperationStatus
import com.example.backup.BackupProgressState
import com.example.backup.CloudBackupConfig
import com.example.backup.CloudBackupManifest
import com.example.backup.LocalBackupKeyVaultState
import com.example.backup.RestoreCheckpoint
import com.example.backup.RestoreSummary
import com.example.security.FlagSecureEffect
import com.example.ui.theme.CobaltContainer
import com.example.ui.theme.CobaltPrimary
import com.example.ui.theme.DestructiveSoftSurface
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
import com.example.ui.theme.SuccessContainer
import com.example.ui.theme.SuccessGreen
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupManagementScreen(
    localBackupVault: LocalBackupKeyVaultState,
    cloudConfig: CloudBackupConfig?,
    manifests: List<CloudBackupManifest>,
    progressState: BackupProgressState,
    restoreCheckpoint: RestoreCheckpoint?,
    pendingRestorePreview: PendingRestorePreview?,
    lastRestoreSummary: RestoreSummary?,
    actionNotice: String?,
    errorMessage: String?,
    isOnline: Boolean,
    lastVerifiedAtMs: Long?,
    screenshotProtectionEnabled: Boolean,
    onSetAutoBackupEnabled: (Boolean) -> Unit,
    onSetupOrChangePassphrase: (passphrase: String, enableAuto: Boolean?, onComplete: (Boolean) -> Unit) -> Unit,
    onStartManualBackup: () -> Unit,
    onPrepareRestore: (passphrase: String, targetManifest: CloudBackupManifest?) -> Unit,
    onConfirmRestore: () -> Unit,
    onCancelRestorePreview: () -> Unit,
    onDiscardCheckpoint: () -> Unit,
    onDeleteCloudBackups: () -> Unit,
    onReauthenticate: (onVerified: () -> Unit) -> Unit,
    onClearMessages: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    FlagSecureEffect(enabled = screenshotProtectionEnabled)

    val context = LocalContext.current
    var showPassphraseDialog by remember { mutableStateOf(false) }
    var pendingEnableAutoAfterPassphrase by remember { mutableStateOf(false) }
    var showRestorePassphraseDialog by remember { mutableStateOf(false) }
    var restoreTargetManifest by remember { mutableStateOf<CloudBackupManifest?>(null) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var pendingReauthDelete by remember { mutableStateOf(false) }
    var copyFeedback by remember { mutableStateOf<String?>(null) }

    val latestCompletedManifest = remember(manifests) {
        manifests.firstOrNull { it.isCompleteAndValid() }
    }
    val hasLocalKey = localBackupVault.toMasterKeyMaterial() != null
    val autoBackupEnabled = cloudConfig?.autoBackupEnabled ?: localBackupVault.autoBackupEnabled
    val lastSuccessMs = maxOf(
        cloudConfig?.lastBackupAt?.toDate()?.time ?: 0L,
        latestCompletedManifest?.completedAt?.toDate()?.time ?: 0L,
        localBackupVault.lastLocalBackupSuccessAtMillis,
    )
    val effectiveSizeBytes = latestCompletedManifest?.totalSizeBytes
        ?: cloudConfig?.lastBackupSizeBytes
        ?: 0L
    val effectiveMessages = latestCompletedManifest?.messageCount
        ?: cloudConfig?.lastBackupMessageCount
        ?: 0
    val effectiveConvs = latestCompletedManifest?.conversationCount
        ?: cloudConfig?.lastBackupConversationCount
        ?: 0
    val effectiveMediaRefs = latestCompletedManifest?.mediaRefCount
        ?: cloudConfig?.lastBackupMediaRefCount
        ?: 0
    val effectiveDeviceName = latestCompletedManifest?.sourceDeviceName?.takeIf { it.isNotBlank() } ?: "This account"
    val resolvedStatus = when {
        progressState.isRunning -> BackupOperationStatus.IN_PROGRESS
        cloudConfig != null -> cloudConfig.resolvedStatus
        latestCompletedManifest != null -> BackupOperationStatus.COMPLETED
        else -> BackupOperationStatus.IDLE
    }
    val hasCloudData = latestCompletedManifest != null || manifests.isNotEmpty() || cloudConfig != null

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("backup_management_screen"),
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
                            onClick = onBack,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("backup_mgmt_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = stringResource(R.string.backup_mgmt_back_cd),
                                tint = InkPrimary,
                            )
                        }
                    },
                    title = {
                        Text(
                            text = stringResource(R.string.backup_mgmt_title),
                            style = MaterialTheme.typography.titleLarge,
                        )
                    },
                )
                HorizontalDivider(color = SubtleDivider)
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(PureWhite)
                .padding(innerPadding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (progressState.isRunning) {
                    item(key = "backup_progress_card") {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = CobaltContainer,
                            border = BorderStroke(1.dp, CobaltPrimary.copy(alpha = 0.25f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("backup_progress_card"),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = progressState.detail.ifBlank {
                                        if (progressState.isRestore) "Restoring encrypted backup…" else "Creating encrypted backup…"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = CobaltPrimary,
                                )
                                LinearProgressIndicator(
                                    progress = { progressState.fraction.coerceIn(0f, 1f) },
                                    color = CobaltPrimary,
                                    trackColor = PureWhite,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    item(key = "backup_error_banner") {
                        Surface(
                            color = ErrorContainer,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.25f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onClearMessages)
                                .testTag("backup_error_banner"),
                        ) {
                            Text(
                                text = errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = ErrorRed,
                                modifier = Modifier.padding(14.dp),
                            )
                        }
                    }
                }

                val activeNotice = copyFeedback ?: actionNotice
                if (!activeNotice.isNullOrBlank()) {
                    item(key = "backup_notice_banner") {
                        Surface(
                            color = SuccessContainer,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, SuccessGreen.copy(alpha = 0.25f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    copyFeedback = null
                                    onClearMessages()
                                }
                                .testTag("backup_notice_banner"),
                        ) {
                            Text(
                                text = activeNotice,
                                style = MaterialTheme.typography.bodySmall,
                                color = SuccessGreen,
                                modifier = Modifier.padding(14.dp),
                            )
                        }
                    }
                }

                if (lastRestoreSummary != null) {
                    item(key = "restore_summary_card") {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = SuccessContainer,
                            border = BorderStroke(1.dp, SuccessGreen.copy(alpha = 0.25f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("restore_summary_card"),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CheckCircle,
                                    contentDescription = null,
                                    tint = SuccessGreen,
                                    modifier = Modifier.size(20.dp),
                                )
                                Text(
                                    text = "Restoration verified (schema v${lastRestoreSummary.schemaVersion}): " +
                                        "${lastRestoreSummary.messagesRestored} message(s), " +
                                        "${lastRestoreSummary.conversationsRestored} conversation(s), " +
                                        "${lastRestoreSummary.mediaReferencesRestored} media reference(s)" +
                                        if (lastRestoreSummary.duplicatesSkipped > 0) {
                                            " • ${lastRestoreSummary.duplicatesSkipped} existing skipped without duplicates."
                                        } else {
                                            "."
                                        },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SuccessGreen,
                                )
                            }
                        }
                    }
                }

                if (restoreCheckpoint != null && !restoreCheckpoint.isComplete()) {
                    item(key = "restore_checkpoint_card") {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = DestructiveSoftSurface,
                            border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.28f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("restore_checkpoint_card"),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.WarningAmber,
                                        contentDescription = null,
                                        tint = ErrorRed,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.backup_checkpoint_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = ErrorRed,
                                    )
                                }
                                Text(
                                    text = stringResource(
                                        R.string.backup_checkpoint_body,
                                        restoreCheckpoint.backupId,
                                        restoreCheckpoint.restoredMessageIds.size,
                                        restoreCheckpoint.totalMessages,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = InkPrimary,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Button(
                                        onClick = {
                                            restoreTargetManifest = manifests.firstOrNull {
                                                it.resolvedBackupId == restoreCheckpoint.backupId
                                            }
                                            showRestorePassphraseDialog = true
                                        },
                                        enabled = !progressState.isRunning && isOnline,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = CobaltPrimary,
                                            contentColor = PureWhite,
                                        ),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .minimumInteractiveComponentSize()
                                            .testTag("backup_resume_checkpoint_button"),
                                    ) {
                                        Text(stringResource(R.string.backup_checkpoint_resume))
                                    }
                                    OutlinedButton(
                                        onClick = onDiscardCheckpoint,
                                        enabled = !progressState.isRunning,
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, HairlineBorder),
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("backup_discard_checkpoint_button"),
                                    ) {
                                        Text(stringResource(R.string.backup_checkpoint_discard))
                                    }
                                }
                            }
                        }
                    }
                }

                // Cloud Backup Status Summary Card
                item(key = "backup_status_summary") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = SoftAlabaster,
                        border = BorderStroke(1.dp, HairlineBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backup_status_card"),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = when {
                                        !isOnline -> ErrorContainer
                                        resolvedStatus == BackupOperationStatus.COMPLETED -> SuccessContainer
                                        resolvedStatus == BackupOperationStatus.INTERRUPTED ||
                                            resolvedStatus == BackupOperationStatus.FAILED -> ErrorContainer
                                        else -> CobaltContainer
                                    },
                                    modifier = Modifier.size(44.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = when {
                                                !isOnline -> Icons.Outlined.CloudOff
                                                resolvedStatus == BackupOperationStatus.COMPLETED -> Icons.Outlined.CloudDone
                                                else -> Icons.Outlined.Backup
                                            },
                                            contentDescription = null,
                                            tint = when {
                                                !isOnline -> ErrorRed
                                                resolvedStatus == BackupOperationStatus.COMPLETED -> SuccessGreen
                                                resolvedStatus == BackupOperationStatus.INTERRUPTED ||
                                                    resolvedStatus == BackupOperationStatus.FAILED -> ErrorRed
                                                else -> CobaltPrimary
                                            },
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.backup_status_card_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = InkPrimary,
                                    )
                                    Text(
                                        text = when (resolvedStatus) {
                                            BackupOperationStatus.IN_PROGRESS -> stringResource(R.string.backup_status_in_progress)
                                            BackupOperationStatus.COMPLETED -> stringResource(R.string.backup_status_completed)
                                            BackupOperationStatus.INTERRUPTED -> stringResource(R.string.backup_status_interrupted)
                                            BackupOperationStatus.FAILED -> stringResource(R.string.backup_status_failed)
                                            BackupOperationStatus.IDLE -> stringResource(R.string.backup_status_idle)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = when (resolvedStatus) {
                                            BackupOperationStatus.COMPLETED -> SuccessGreen
                                            BackupOperationStatus.INTERRUPTED, BackupOperationStatus.FAILED -> ErrorRed
                                            else -> InkSecondary
                                        },
                                    )
                                }
                            }

                            HorizontalDivider(color = SubtleDivider)

                            BackupMetricRow(
                                label = stringResource(R.string.backup_last_success_label),
                                value = if (lastSuccessMs > 0L) {
                                    formatBackupTimestamp(lastSuccessMs)
                                } else {
                                    stringResource(R.string.backup_last_success_never)
                                },
                            )
                            BackupMetricRow(
                                label = stringResource(R.string.backup_size_label),
                                value = if (effectiveSizeBytes > 0L) AutoBackupPolicy.formatBytes(effectiveSizeBytes) else "—",
                            )
                            BackupMetricRow(
                                label = stringResource(R.string.backup_counts_label),
                                value = if (lastSuccessMs > 0L || effectiveMessages > 0 || effectiveConvs > 0) {
                                    stringResource(
                                        R.string.backup_counts_value,
                                        effectiveConvs,
                                        effectiveMessages,
                                        effectiveMediaRefs,
                                    )
                                } else {
                                    "—"
                                },
                            )
                            if (lastSuccessMs > 0L) {
                                BackupMetricRow(
                                    label = stringResource(R.string.backup_device_label),
                                    value = effectiveDeviceName,
                                )
                            }
                            BackupMetricRow(
                                label = stringResource(R.string.backup_schema_label),
                                value = "v${cloudConfig?.schemaVersion ?: BackupConstants.CURRENT_BACKUP_SCHEMA_VERSION} • ${BackupConstants.ENCRYPTION_ALGORITHM}",
                                monospace = true,
                            )
                        }
                    }
                }

                // Controls & Key Protection Card
                item(key = "backup_controls_card") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = PureWhite,
                        border = BorderStroke(1.dp, HairlineBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 12.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.backup_auto_toggle_label),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = InkPrimary,
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = stringResource(R.string.backup_auto_toggle_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = InkSecondary,
                                    )
                                }
                                Switch(
                                    checked = autoBackupEnabled,
                                    enabled = !progressState.isRunning,
                                    onCheckedChange = { wantAuto ->
                                        if (wantAuto && !hasLocalKey) {
                                            pendingEnableAutoAfterPassphrase = true
                                            showPassphraseDialog = true
                                        } else {
                                            onSetAutoBackupEnabled(wantAuto)
                                        }
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = PureWhite,
                                        checkedTrackColor = CobaltPrimary,
                                        uncheckedThumbColor = InkSecondary,
                                        uncheckedTrackColor = SoftAlabaster,
                                        uncheckedBorderColor = HairlineBorder,
                                    ),
                                    modifier = Modifier.testTag("backup_auto_switch"),
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (hasLocalKey) SuccessContainer else CobaltContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Key,
                                        contentDescription = null,
                                        tint = if (hasLocalKey) SuccessGreen else CobaltPrimary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = stringResource(
                                            if (hasLocalKey) {
                                                R.string.backup_passphrase_configured_badge
                                            } else {
                                                R.string.backup_passphrase_missing_badge
                                            },
                                        ),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (hasLocalKey) SuccessGreen else CobaltPrimary,
                                    )
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    pendingEnableAutoAfterPassphrase = false
                                    showPassphraseDialog = true
                                },
                                enabled = !progressState.isRunning,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, CobaltPrimary.copy(alpha = 0.45f)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = SoftAlabaster,
                                    contentColor = CobaltPrimary,
                                ),
                                contentPadding = PaddingValues(vertical = 13.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .testTag("backup_passphrase_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Lock,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(
                                        if (hasLocalKey) {
                                            R.string.backup_passphrase_change_button
                                        } else {
                                            R.string.backup_passphrase_setup_button
                                        },
                                    ),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }

                            Button(
                                onClick = {
                                    if (!hasLocalKey) {
                                        pendingEnableAutoAfterPassphrase = false
                                        showPassphraseDialog = true
                                    } else {
                                        onStartManualBackup()
                                    }
                                },
                                enabled = !progressState.isRunning && isOnline,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CobaltPrimary,
                                    contentColor = PureWhite,
                                ),
                                contentPadding = PaddingValues(vertical = 14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .testTag("backup_now_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Backup,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.backup_now_button),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    restoreTargetManifest = latestCompletedManifest
                                    showRestorePassphraseDialog = true
                                },
                                enabled = !progressState.isRunning && isOnline,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, HairlineBorder),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = PureWhite,
                                    contentColor = InkPrimary,
                                ),
                                contentPadding = PaddingValues(vertical = 14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .testTag("backup_restore_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CloudDownload,
                                    contentDescription = null,
                                    tint = CobaltPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.backup_restore_button),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                            }

                            if (hasCloudData) {
                                TextButton(
                                    onClick = { showDeleteDialog = true },
                                    enabled = !progressState.isRunning,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .testTag("backup_delete_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = null,
                                        tint = ErrorRed,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.backup_delete_button),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = ErrorRed,
                                    )
                                }
                            }
                        }
                    }
                }

                // Encryption Disclosure & Honest Limitations Card
                item(key = "backup_disclosure_card") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = SoftAlabaster,
                        border = BorderStroke(1.dp, HairlineBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backup_disclosure_card"),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Lock,
                                    contentDescription = null,
                                    tint = CobaltPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = stringResource(R.string.backup_disclosure_title),
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = InkPrimary,
                                )
                            }
                            Text(
                                text = stringResource(R.string.backup_disclosure_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = InkSecondary,
                            )
                        }
                    }
                }

                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }

    if (showPassphraseDialog) {
        SetupPassphraseDialog(
            isChangingExisting = hasLocalKey,
            screenshotProtectionEnabled = screenshotProtectionEnabled,
            onCopyGenerated = { generated ->
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("Backup Recovery Key", generated))
                copyFeedback = context.getString(R.string.backup_passphrase_copied)
            },
            onSave = { passphrase ->
                onSetupOrChangePassphrase(
                    passphrase,
                    if (pendingEnableAutoAfterPassphrase) true else null,
                ) { ok ->
                    if (ok) {
                        showPassphraseDialog = false
                        pendingEnableAutoAfterPassphrase = false
                    }
                }
            },
            onDismiss = {
                showPassphraseDialog = false
                pendingEnableAutoAfterPassphrase = false
            },
        )
    }

    if (showRestorePassphraseDialog) {
        RestorePassphraseDialog(
            screenshotProtectionEnabled = screenshotProtectionEnabled,
            onVerifyAndPreview = { passphrase ->
                showRestorePassphraseDialog = false
                onPrepareRestore(passphrase, restoreTargetManifest)
            },
            onDismiss = { showRestorePassphraseDialog = false },
        )
    }

    pendingRestorePreview?.let { preview ->
        val arch = preview.archive
        val mediaRefs = remember(arch.messages) { arch.messages.count { it.hasMediaReference() } }
        AlertDialog(
            onDismissRequest = onCancelRestorePreview,
            containerColor = PureWhite,
            titleContentColor = InkPrimary,
            textContentColor = InkSecondary,
            icon = {
                Icon(
                    imageVector = Icons.Outlined.Restore,
                    contentDescription = null,
                    tint = CobaltPrimary,
                )
            },
            title = {
                FlagSecureEffect(enabled = screenshotProtectionEnabled)
                Text(stringResource(R.string.backup_confirm_restore_title))
            },
            text = {
                Text(
                    text = stringResource(
                        R.string.backup_confirm_restore_body,
                        formatBackupTimestamp(arch.createdAtMillis),
                        arch.sourceDeviceName.ifBlank { "Device" },
                        arch.conversations.size,
                        arch.messages.size,
                        mediaRefs,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                )
            },
            confirmButton = {
                Button(
                    onClick = onConfirmRestore,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CobaltPrimary,
                        contentColor = PureWhite,
                    ),
                    modifier = Modifier.testTag("backup_confirm_restore_button"),
                ) {
                    Text(stringResource(R.string.backup_confirm_restore_proceed))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = onCancelRestorePreview,
                    modifier = Modifier.testTag("backup_cancel_restore_button"),
                ) {
                    Text(stringResource(R.string.chat_delete_cancel))
                }
            },
        )
    }

    if (showDeleteDialog) {
        DeleteBackupsDialog(
            screenshotProtectionEnabled = screenshotProtectionEnabled,
            onConfirmDelete = {
                showDeleteDialog = false
                val ageMs = if ((lastVerifiedAtMs ?: 0L) > 0L) {
                    System.currentTimeMillis() - (lastVerifiedAtMs ?: 0L)
                } else {
                    Long.MAX_VALUE
                }
                if (ageMs > SENSITIVE_REAUTH_WINDOW_MS) {
                    pendingReauthDelete = true
                } else {
                    onDeleteCloudBackups()
                }
            },
            onDismiss = { showDeleteDialog = false },
        )
    }

    if (pendingReauthDelete) {
        AlertDialog(
            onDismissRequest = { pendingReauthDelete = false },
            containerColor = PureWhite,
            titleContentColor = InkPrimary,
            textContentColor = InkSecondary,
            title = { Text(stringResource(R.string.security_reauth_gate_title)) },
            text = { Text(stringResource(R.string.security_reauth_gate_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        pendingReauthDelete = false
                        onReauthenticate { onDeleteCloudBackups() }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CobaltPrimary,
                        contentColor = PureWhite,
                    ),
                    modifier = Modifier.testTag("backup_reauth_confirm_button"),
                ) {
                    Text(stringResource(R.string.security_reauth_gate_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingReauthDelete = false }) {
                    Text(stringResource(R.string.chat_delete_cancel))
                }
            },
        )
    }
}

@Composable
private fun BackupMetricRow(
    label: String,
    value: String,
    monospace: Boolean = false,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = InkMuted,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = if (monospace) {
                MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily)
            } else {
                MaterialTheme.typography.bodyMedium
            },
            color = InkPrimary,
        )
    }
}

@Composable
private fun SetupPassphraseDialog(
    isChangingExisting: Boolean,
    screenshotProtectionEnabled: Boolean,
    onCopyGenerated: (String) -> Unit,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var passphrase by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var showSecret by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PureWhite,
        titleContentColor = InkPrimary,
        textContentColor = InkSecondary,
        title = {
            FlagSecureEffect(enabled = screenshotProtectionEnabled)
            Text(
                stringResource(
                    if (isChangingExisting) {
                        R.string.backup_passphrase_dialog_change_title
                    } else {
                        R.string.backup_passphrase_dialog_title
                    },
                ),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.backup_passphrase_dialog_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            val generated = BackupCryptoEngine.generateRecoveryPassphrase()
                            passphrase = generated
                            confirm = generated
                            showSecret = true
                            validationError = null
                        },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, CobaltPrimary.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("backup_generate_passphrase_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.backup_passphrase_generate_button),
                            style = MaterialTheme.typography.labelMedium,
                            color = CobaltPrimary,
                        )
                    }
                    if (passphrase.isNotBlank()) {
                        IconButton(
                            onClick = { onCopyGenerated(passphrase) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("backup_copy_passphrase_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = stringResource(R.string.backup_passphrase_copy_button),
                                tint = CobaltPrimary,
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = {
                        passphrase = it
                        validationError = null
                    },
                    label = { Text(stringResource(R.string.backup_passphrase_input_label)) },
                    singleLine = true,
                    visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showSecret = !showSecret }) {
                            Icon(
                                imageVector = if (showSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = null,
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Next,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CobaltPrimary,
                        unfocusedBorderColor = HairlineBorder,
                        focusedContainerColor = SoftAlabaster,
                        unfocusedContainerColor = SoftAlabaster,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("backup_passphrase_input"),
                )
                OutlinedTextField(
                    value = confirm,
                    onValueChange = {
                        confirm = it
                        validationError = null
                    },
                    label = { Text(stringResource(R.string.backup_passphrase_confirm_label)) },
                    singleLine = true,
                    visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CobaltPrimary,
                        unfocusedBorderColor = HairlineBorder,
                        focusedContainerColor = SoftAlabaster,
                        unfocusedContainerColor = SoftAlabaster,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("backup_passphrase_confirm_input"),
                )
                if (!validationError.isNullOrBlank()) {
                    Text(
                        text = validationError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = ErrorRed,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val formatErr = BackupCryptoEngine.validatePassphrase(passphrase)
                    if (formatErr != null) {
                        validationError = formatErr
                        return@Button
                    }
                    if (passphrase.trim() != confirm.trim()) {
                        validationError = "Passphrases do not match."
                        return@Button
                    }
                    onSave(passphrase.trim())
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = CobaltPrimary,
                    contentColor = PureWhite,
                ),
                modifier = Modifier.testTag("backup_passphrase_save_button"),
            ) {
                Text(stringResource(R.string.backup_passphrase_save_button))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.chat_delete_cancel))
            }
        },
    )
}

@Composable
private fun RestorePassphraseDialog(
    screenshotProtectionEnabled: Boolean,
    onVerifyAndPreview: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var passphrase by remember { mutableStateOf("") }
    var showSecret by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PureWhite,
        titleContentColor = InkPrimary,
        textContentColor = InkSecondary,
        title = {
            FlagSecureEffect(enabled = screenshotProtectionEnabled)
            Text(stringResource(R.string.backup_restore_dialog_title))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.backup_restore_dialog_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text(stringResource(R.string.backup_restore_passphrase_label)) },
                    singleLine = true,
                    visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showSecret = !showSecret }) {
                            Icon(
                                imageVector = if (showSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = null,
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CobaltPrimary,
                        unfocusedBorderColor = HairlineBorder,
                        focusedContainerColor = SoftAlabaster,
                        unfocusedContainerColor = SoftAlabaster,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("backup_restore_passphrase_input"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onVerifyAndPreview(passphrase.trim()) },
                enabled = passphrase.trim().isNotEmpty(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CobaltPrimary,
                    contentColor = PureWhite,
                ),
                modifier = Modifier.testTag("backup_restore_decrypt_button"),
            ) {
                Text(stringResource(R.string.backup_restore_decrypt_button))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.chat_delete_cancel))
            }
        },
    )
}

@Composable
private fun DeleteBackupsDialog(
    screenshotProtectionEnabled: Boolean,
    onConfirmDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var confirmText by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PureWhite,
        titleContentColor = ErrorRed,
        textContentColor = InkSecondary,
        title = {
            FlagSecureEffect(enabled = screenshotProtectionEnabled)
            Text(stringResource(R.string.backup_delete_dialog_title))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.backup_delete_dialog_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                )
                OutlinedTextField(
                    value = confirmText,
                    onValueChange = { confirmText = it },
                    label = { Text(stringResource(R.string.backup_delete_confirm_input_label)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("backup_delete_confirm_input"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmDelete,
                enabled = confirmText.trim() == "DELETE",
                colors = ButtonDefaults.buttonColors(
                    containerColor = ErrorRed,
                    contentColor = PureWhite,
                ),
                modifier = Modifier.testTag("backup_delete_confirm_button"),
            ) {
                Text(stringResource(R.string.backup_delete_confirm_button))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.chat_delete_cancel))
            }
        },
    )
}

private fun formatBackupTimestamp(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(epochMs))
}
