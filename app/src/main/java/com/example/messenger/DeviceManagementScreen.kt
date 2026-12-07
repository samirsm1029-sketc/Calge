package com.example.messenger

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.TabletAndroid
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.crypto.PublicKeyBundle
import com.example.crypto.SafetyNumberHelper
import com.example.data.DeviceSessionRecord
import com.example.data.DeviceType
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

private sealed interface PendingDeviceSecurityAction {
    data class RemoveDevice(val session: DeviceSessionRecord) : PendingDeviceSecurityAction
    data object RevokeAllOtherDevices : PendingDeviceSecurityAction
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceManagementScreen(
    sessions: List<DeviceSessionRecord>,
    activeDeviceKeys: List<PublicKeyBundle>,
    currentSessionId: String,
    currentDeviceId: String,
    isOnline: Boolean,
    ownE2eeKeyInfo: OwnE2eeKeyInfo,
    sessionActionNotice: String?,
    lastVerifiedAtMs: Long?,
    screenshotProtectionEnabled: Boolean,
    onRenameDevice: (sessionId: String, deviceId: String?, newName: String) -> Unit,
    onRemoveDevice: (sessionId: String, deviceId: String?) -> Unit,
    onRevokeAllOtherDevices: () -> Unit,
    onRotateE2eeKeys: () -> Unit,
    onReauthenticate: (onVerified: () -> Unit) -> Unit,
    onClearNotice: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    FlagSecureEffect(enabled = screenshotProtectionEnabled)

    var renameTarget by remember { mutableStateOf<DeviceSessionRecord?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var renameError by remember { mutableStateOf<String?>(null) }
    var pendingConfirmAction by remember { mutableStateOf<PendingDeviceSecurityAction?>(null) }
    var pendingReauthAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val keyByDeviceId = remember(activeDeviceKeys) {
        activeDeviceKeys.associateBy { it.deviceId }
    }
    val activeCount = remember(sessions) { sessions.count { !it.revoked } }
    val otherActiveCount = remember(sessions, currentSessionId) {
        sessions.count { it.resolvedSessionId != currentSessionId && !it.revoked }
    }

    val runWithFreshReauth: (() -> Unit) -> Unit = { action ->
        val ageMs = if ((lastVerifiedAtMs ?: 0L) > 0L) {
            System.currentTimeMillis() - (lastVerifiedAtMs ?: 0L)
        } else {
            Long.MAX_VALUE
        }
        if (ageMs > SENSITIVE_REAUTH_WINDOW_MS) {
            pendingReauthAction = action
        } else {
            action()
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("device_management_screen"),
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
                                .testTag("device_mgmt_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = stringResource(R.string.device_mgmt_back_cd),
                                tint = InkPrimary,
                            )
                        }
                    },
                    title = {
                        Text(
                            text = stringResource(R.string.device_mgmt_title),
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
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "sync_summary_card") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = SoftAlabaster,
                        border = BorderStroke(1.dp, HairlineBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = if (isOnline) SuccessContainer else ErrorContainer,
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = if (isOnline) Icons.Outlined.CloudDone else Icons.Outlined.CloudOff,
                                            contentDescription = null,
                                            tint = if (isOnline) SuccessGreen else ErrorRed,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.device_mgmt_summary_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = InkPrimary,
                                    )
                                    Text(
                                        text = stringResource(R.string.device_mgmt_active_count, activeCount),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = InkSecondary,
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isOnline) SuccessContainer else ErrorContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = stringResource(
                                        if (isOnline) {
                                            R.string.device_mgmt_sync_online
                                        } else {
                                            R.string.device_mgmt_sync_offline
                                        }
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isOnline) SuccessGreen else ErrorRed,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }

                            OutlinedButton(
                                onClick = onRotateE2eeKeys,
                                enabled = !ownE2eeKeyInfo.isRotating,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, CobaltPrimary.copy(alpha = 0.45f)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = PureWhite,
                                    contentColor = CobaltPrimary,
                                ),
                                contentPadding = PaddingValues(vertical = 11.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .testTag("device_rotate_keys_button"),
                            ) {
                                if (ownE2eeKeyInfo.isRotating) {
                                    CircularProgressIndicator(
                                        color = CobaltPrimary,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(stringResource(R.string.e2ee_keys_rotating))
                                } else {
                                    Icon(
                                        imageVector = Icons.Outlined.Key,
                                        contentDescription = null,
                                        modifier = Modifier.size(17.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.e2ee_keys_rotate_button),
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                }
                            }

                            if (otherActiveCount > 0) {
                                OutlinedButton(
                                    onClick = {
                                        pendingConfirmAction = PendingDeviceSecurityAction.RevokeAllOtherDevices
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.35f)),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = DestructiveSoftSurface.copy(alpha = 0.45f),
                                        contentColor = ErrorRed,
                                    ),
                                    contentPadding = PaddingValues(vertical = 11.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .testTag("device_revoke_others_button"),
                                ) {
                                    Text(
                                        text = stringResource(R.string.sessions_revoke_all_other),
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                }
                            }

                            Text(
                                text = stringResource(R.string.device_mgmt_limitation_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = InkMuted,
                            )
                        }
                    }
                }

                if (!sessionActionNotice.isNullOrBlank()) {
                    item(key = "device_action_notice") {
                        Surface(
                            color = SuccessContainer,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, SuccessGreen.copy(alpha = 0.25f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onClearNotice)
                                .testTag("device_action_notice"),
                        ) {
                            Text(
                                text = sessionActionNotice,
                                style = MaterialTheme.typography.bodySmall,
                                color = SuccessGreen,
                                modifier = Modifier.padding(14.dp),
                            )
                        }
                    }
                }

                if (sessions.isEmpty()) {
                    item(key = "device_empty") {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = SoftAlabaster,
                            border = BorderStroke(1.dp, HairlineBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = stringResource(R.string.device_mgmt_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = InkSecondary,
                                modifier = Modifier.padding(20.dp),
                            )
                        }
                    }
                } else {
                    items(
                        items = sessions,
                        key = { it.resolvedSessionId },
                    ) { session ->
                        val isCurrent = session.resolvedSessionId == currentSessionId ||
                            (currentDeviceId.isNotBlank() && session.deviceId == currentDeviceId)
                        val keyBundle = session.deviceId.takeIf { it.isNotBlank() }?.let { keyByDeviceId[it] }
                        val resolvedFingerprint = session.keyFingerprint.takeIf { it.isNotBlank() }
                            ?: keyBundle?.let { SafetyNumberHelper.shortKeyFingerprint(it.identityKey) }
                            ?: if (isCurrent) ownE2eeKeyInfo.fingerprint else ""
                        val resolvedVersion = when {
                            keyBundle != null -> keyBundle.keyVersion
                            session.keyVersion > 0 -> session.keyVersion
                            isCurrent -> ownE2eeKeyInfo.keyVersion
                            else -> 1
                        }
                        DeviceSessionCard(
                            session = session,
                            isCurrentDevice = isCurrent,
                            fingerprint = resolvedFingerprint,
                            keyVersion = resolvedVersion,
                            onRename = {
                                renameTarget = session
                                renameInput = session.deviceLabel.ifBlank { "Android Device" }
                                renameError = null
                            },
                            onRemove = {
                                pendingConfirmAction = PendingDeviceSecurityAction.RemoveDevice(session)
                            },
                        )
                    }
                }

                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = PureWhite,
            titleContentColor = InkPrimary,
            textContentColor = InkSecondary,
            title = { Text(stringResource(R.string.device_mgmt_rename_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = renameInput,
                        onValueChange = {
                            if (it.length <= 50) {
                                renameInput = it
                                renameError = null
                            }
                        },
                        label = { Text(stringResource(R.string.device_mgmt_rename_label)) },
                        supportingText = {
                            Text(
                                text = renameError ?: stringResource(R.string.device_mgmt_rename_hint),
                                color = if (renameError != null) ErrorRed else InkMuted,
                            )
                        },
                        isError = renameError != null,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                val cleaned = renameInput.trim()
                                if (cleaned.length < 2 || cleaned.length > 50) {
                                    renameError = "Enter between 2 and 50 characters."
                                } else {
                                    onRenameDevice(
                                        target.resolvedSessionId,
                                        target.deviceId.takeIf { it.isNotBlank() },
                                        cleaned,
                                    )
                                    renameTarget = null
                                }
                            },
                        ),
                        shape = RoundedCornerShape(14.dp),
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
                            .testTag("device_rename_input"),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleaned = renameInput.trim()
                        if (cleaned.length < 2 || cleaned.length > 50) {
                            renameError = "Enter between 2 and 50 characters."
                        } else {
                            onRenameDevice(
                                target.resolvedSessionId,
                                target.deviceId.takeIf { it.isNotBlank() },
                                cleaned,
                            )
                            renameTarget = null
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CobaltPrimary,
                        contentColor = PureWhite,
                    ),
                    modifier = Modifier.testTag("device_rename_confirm"),
                ) {
                    Text(stringResource(R.string.device_mgmt_rename_save))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { renameTarget = null },
                    modifier = Modifier.testTag("device_rename_cancel"),
                ) {
                    Text(stringResource(R.string.chat_delete_cancel))
                }
            },
        )
    }

    pendingConfirmAction?.let { action ->
        val isSingleRemoval = action is PendingDeviceSecurityAction.RemoveDevice
        val targetLabel = (action as? PendingDeviceSecurityAction.RemoveDevice)
            ?.session?.deviceLabel?.ifBlank { "Device" }.orEmpty()
        AlertDialog(
            onDismissRequest = { pendingConfirmAction = null },
            containerColor = PureWhite,
            titleContentColor = InkPrimary,
            textContentColor = InkSecondary,
            title = {
                Text(
                    text = stringResource(
                        if (isSingleRemoval) {
                            R.string.device_mgmt_remove_title
                        } else {
                            R.string.device_mgmt_revoke_others_title
                        }
                    ),
                )
            },
            text = {
                Text(
                    text = if (isSingleRemoval) {
                        stringResource(R.string.device_mgmt_remove_body, targetLabel)
                    } else {
                        stringResource(R.string.device_mgmt_revoke_others_body)
                    },
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingConfirmAction = null
                        runWithFreshReauth {
                            when (action) {
                                is PendingDeviceSecurityAction.RemoveDevice -> onRemoveDevice(
                                    action.session.resolvedSessionId,
                                    action.session.deviceId.takeIf { it.isNotBlank() },
                                )
                                PendingDeviceSecurityAction.RevokeAllOtherDevices ->
                                    onRevokeAllOtherDevices()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ErrorRed,
                        contentColor = PureWhite,
                    ),
                    modifier = Modifier.testTag("device_remove_confirm_button"),
                ) {
                    Text(
                        text = stringResource(
                            if (isSingleRemoval) {
                                R.string.device_mgmt_remove_confirm
                            } else {
                                R.string.device_mgmt_revoke_others_confirm
                            }
                        ),
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingConfirmAction = null },
                    modifier = Modifier.testTag("device_remove_cancel_button"),
                ) {
                    Text(stringResource(R.string.chat_delete_cancel))
                }
            },
        )
    }

    pendingReauthAction?.let { queued ->
        AlertDialog(
            onDismissRequest = { pendingReauthAction = null },
            containerColor = PureWhite,
            titleContentColor = InkPrimary,
            textContentColor = InkSecondary,
            title = { Text(stringResource(R.string.security_reauth_gate_title)) },
            text = { Text(stringResource(R.string.device_mgmt_reauth_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        val callback = queued
                        pendingReauthAction = null
                        onReauthenticate(callback)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CobaltPrimary,
                        contentColor = PureWhite,
                    ),
                    modifier = Modifier.testTag("device_reauth_confirm_button"),
                ) {
                    Text(stringResource(R.string.security_reauth_gate_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingReauthAction = null },
                    modifier = Modifier.testTag("device_reauth_cancel_button"),
                ) {
                    Text(stringResource(R.string.chat_delete_cancel))
                }
            },
        )
    }
}

@Composable
private fun DeviceSessionCard(
    session: DeviceSessionRecord,
    isCurrentDevice: Boolean,
    fingerprint: String,
    keyVersion: Int,
    onRename: () -> Unit,
    onRemove: () -> Unit,
) {
    val deviceType = session.resolvedDeviceType
    val deviceTypeIcon = when (deviceType) {
        DeviceType.ANDROID_PHONE -> Icons.Outlined.PhoneAndroid
        DeviceType.ANDROID_TABLET -> Icons.Outlined.TabletAndroid
        DeviceType.WEB_APP -> Icons.Outlined.Language
        DeviceType.OTHER -> Icons.Outlined.Devices
    }
    val deviceTypeLabel = stringResource(
        when (deviceType) {
            DeviceType.ANDROID_PHONE -> R.string.device_mgmt_type_phone
            DeviceType.ANDROID_TABLET -> R.string.device_mgmt_type_tablet
            DeviceType.WEB_APP -> R.string.device_mgmt_type_web
            DeviceType.OTHER -> R.string.device_mgmt_type_other
        }
    )

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = PureWhite,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("device_card_${session.resolvedSessionId}"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (session.revoked) ErrorContainer else CobaltContainer,
                    modifier = Modifier.size(42.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = deviceTypeIcon,
                            contentDescription = deviceTypeLabel,
                            tint = if (session.revoked) ErrorRed else CobaltPrimary,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = session.deviceLabel.ifBlank { deviceTypeLabel },
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        when {
                            session.revoked -> {
                                StatusPill(
                                    label = stringResource(R.string.sessions_revoked_status),
                                    containerColor = ErrorContainer,
                                    contentColor = ErrorRed,
                                )
                            }
                            isCurrentDevice -> {
                                StatusPill(
                                    label = stringResource(R.string.sessions_this_device),
                                    containerColor = CobaltContainer,
                                    contentColor = CobaltPrimary,
                                )
                            }
                            else -> {
                                StatusPill(
                                    label = stringResource(R.string.device_mgmt_status_active),
                                    containerColor = SuccessContainer,
                                    contentColor = SuccessGreen,
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "$deviceTypeLabel • ${session.platform}",
                        style = MaterialTheme.typography.labelMedium,
                        color = InkSecondary,
                    )
                }
            }

            HorizontalDivider(color = SubtleDivider)

            Text(
                text = stringResource(
                    R.string.device_mgmt_registered_at,
                    formatDeviceTimestamp(session.createdAt?.toDate()?.time),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary,
            )
            Text(
                text = stringResource(
                    R.string.device_mgmt_last_active_at,
                    formatDeviceTimestamp(session.lastActiveAt?.toDate()?.time),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary,
            )
            if (session.deviceId.isNotBlank()) {
                Text(
                    text = stringResource(R.string.device_mgmt_device_id, session.deviceId),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = InkMuted,
                )
            }
            if (fingerprint.isNotBlank()) {
                Text(
                    text = stringResource(R.string.device_mgmt_e2ee_key, fingerprint, keyVersion),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = InkMuted,
                )
            }

            if (!session.revoked) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = onRename,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("rename_device_${session.resolvedSessionId}"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = null,
                            tint = CobaltPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.device_mgmt_rename_button),
                            style = MaterialTheme.typography.labelLarge,
                            color = CobaltPrimary,
                        )
                    }
                    if (!isCurrentDevice) {
                        Spacer(modifier = Modifier.width(8.dp))
                        TextButton(
                            onClick = onRemove,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("remove_device_${session.resolvedSessionId}"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = null,
                                tint = ErrorRed,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.device_mgmt_remove_button),
                                style = MaterialTheme.typography.labelLarge,
                                color = ErrorRed,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(
    label: String,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

private fun formatDeviceTimestamp(epochMs: Long?): String {
    if (epochMs == null || epochMs <= 0L) return "Unknown"
    return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        .format(Date(epochMs))
}
