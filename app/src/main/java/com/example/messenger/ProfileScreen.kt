package com.example.messenger

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Shield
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.auth.AuthFormValidator
import com.example.data.DeviceSessionRecord
import com.example.data.NotificationPreviewFormatter
import com.example.data.NotificationPreviewMode
import com.example.data.PrivacySettings
import com.example.data.PrivacyVisibility
import com.example.data.SecurityValidator
import com.example.data.UserProfile
import com.example.security.AppLockTimeoutOption
import com.example.security.AppLockVaultConfig
import com.example.security.BiometricCapability
import com.example.security.FlagSecureEffect
import com.example.ui.components.UserAvatar
import com.example.ui.components.avatarPresetTokens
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
import com.google.firebase.Timestamp
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(
    profile: UserProfile,
    isUpdating: Boolean,
    serverError: String?,
    isSaved: Boolean,
    isUpdatingPrivacy: Boolean,
    privacyNotice: String?,
    sessionSignInTimestampMs: Long?,
    lastVerifiedAtMs: Long?,
    isReauthenticating: Boolean,
    reauthStatusMessage: String?,
    reauthErrorMessage: String?,
    vaultConfig: AppLockVaultConfig = AppLockVaultConfig(),
    biometricCapability: BiometricCapability = BiometricCapability.UNAVAILABLE,
    activeSessions: List<DeviceSessionRecord> = emptyList(),
    sessionActionNotice: String? = null,
    ownE2eeKeyInfo: OwnE2eeKeyInfo = OwnE2eeKeyInfo(),
    onRotateE2eeKeys: () -> Unit = {},
    isDeletingAccount: Boolean = false,
    deleteAccountError: String? = null,
    onRequestEnableOrChangePin: () -> Unit = {},
    onRequestDisableAppLock: () -> Unit = {},
    onToggleBiometricUnlock: (Boolean) -> Unit = {},
    onSelectInactivityTimeout: (AppLockTimeoutOption) -> Unit = {},
    onToggleScreenshotProtection: (Boolean) -> Unit = {},
    onRevokeSession: (String) -> Unit = {},
    onRevokeAllOtherSessions: () -> Unit = {},
    onClearSessionNotice: () -> Unit = {},
    onOpenDeviceManagement: () -> Unit = {},
    backupSubtitle: String? = null,
    onOpenBackupManagement: () -> Unit = {},
    onDeleteAccountConfirmed: () -> Unit = {},
    onClearDeleteAccountError: () -> Unit = {},
    onSaveProfile: (fullName: String, photoUrl: String?) -> Unit,
    onUpdatePrivacySettings: (PrivacySettings) -> Unit,
    onReauthenticate: (onVerified: () -> Unit) -> Unit,
    isSigningOut: Boolean = false,
    onSignOut: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    var fullName by rememberSaveable(profile.uid) { mutableStateOf(profile.fullName) }
    var photoUrlInput by rememberSaveable(profile.uid) { mutableStateOf(profile.profilePhotoURL.orEmpty()) }
    var localError by remember { mutableStateOf<String?>(null) }
    var pendingPrivacyChange by remember { mutableStateOf<PrivacySettings?>(null) }
    var showPasswordRecoveryDialog by remember { mutableStateOf(false) }
    var showDeleteAccountDialog by remember { mutableStateOf(false) }
    val presetTokens = remember { avatarPresetTokens() }
    val focusManager = LocalFocusManager.current
    val photoUrlFocusRequester = remember { FocusRequester() }
    val currentPrivacy = profile.resolvedPrivacySettings
    val effectiveVerifiedAtMs = maxOf(sessionSignInTimestampMs ?: 0L, lastVerifiedAtMs ?: 0L)

    val applyPrivacyWithReauthCheck: (PrivacySettings) -> Unit = { updatedSettings ->
        val ageMs = if (effectiveVerifiedAtMs > 0L) {
            System.currentTimeMillis() - effectiveVerifiedAtMs
        } else {
            Long.MAX_VALUE
        }
        if (ageMs > SENSITIVE_REAUTH_WINDOW_MS) {
            pendingPrivacyChange = updatedSettings
        } else {
            onUpdatePrivacySettings(updatedSettings)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = PureWhite,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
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
                            .testTag("profile_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.profile_back_cd),
                            tint = InkPrimary,
                        )
                    }
                },
                title = {
                    Text(
                        text = stringResource(R.string.profile_title),
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
            )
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
            Column(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = SoftAlabaster,
                    border = BorderStroke(1.dp, HairlineBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        UserAvatar(
                            fullName = fullName.ifBlank { profile.fullName },
                            photoUrl = photoUrlInput.takeIf { it.isNotBlank() },
                            size = 84.dp,
                            textStyle = MaterialTheme.typography.headlineMedium,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = fullName.ifBlank { profile.fullName },
                            style = MaterialTheme.typography.titleLarge,
                            color = InkPrimary,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "@${profile.username}",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                            ),
                            color = CobaltPrimary,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = PureWhite,
                    border = BorderStroke(1.dp, HairlineBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        ProfileInfoRow(
                            label = stringResource(R.string.profile_username_label),
                            value = "@${profile.username}",
                        )
                        HorizontalDivider(
                            color = SubtleDivider,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                        ProfileInfoRow(
                            label = stringResource(R.string.profile_email_label),
                            value = profile.email,
                        )
                        HorizontalDivider(
                            color = SubtleDivider,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                        ProfileInfoRow(
                            label = stringResource(R.string.profile_joined_label),
                            value = formatMemberSince(profile.createdAt),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                OutlinedTextField(
                    value = fullName,
                    onValueChange = {
                        fullName = it
                        localError = null
                    },
                    label = { Text(stringResource(R.string.profile_full_name_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next,
                    ),
                    keyboardActions = KeyboardActions(
                        onNext = { photoUrlFocusRequester.requestFocus() },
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
                        .testTag("profile_full_name_input"),
                )

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = stringResource(R.string.profile_avatar_presets_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = InkSecondary,
                )
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    presetTokens.forEach { (token, palette) ->
                        val selected = photoUrlInput.trim() == token
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(palette.container)
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) CobaltPrimary else HairlineBorder,
                                    shape = CircleShape,
                                )
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = palette.label,
                                ) {
                                    photoUrlInput = token
                                    localError = null
                                }
                                .testTag("avatar_preset_$token"),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Outlined.Check,
                                    contentDescription = palette.label,
                                    tint = palette.content,
                                    modifier = Modifier.size(20.dp),
                                )
                            } else {
                                Text(
                                    text = (fullName.firstOrNull() ?: profile.fullName.firstOrNull() ?: 'U')
                                        .uppercase(),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = palette.content,
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                OutlinedTextField(
                    value = photoUrlInput,
                    onValueChange = {
                        photoUrlInput = it
                        localError = null
                    },
                    label = { Text(stringResource(R.string.profile_photo_url_label)) },
                    supportingText = {
                        Text(
                            text = stringResource(R.string.profile_photo_url_hint),
                            color = InkMuted,
                        )
                    },
                    trailingIcon = {
                        if (photoUrlInput.isNotEmpty()) {
                            TextButton(
                                onClick = {
                                    photoUrlInput = ""
                                    localError = null
                                },
                                modifier = Modifier.minimumInteractiveComponentSize(),
                            ) {
                                Text(stringResource(R.string.profile_clear_photo))
                            }
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { focusManager.clearFocus() },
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
                        .focusRequester(photoUrlFocusRequester)
                        .testTag("profile_photo_url_input"),
                )

                val displayError = localError ?: serverError
                if (!displayError.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        color = ErrorContainer,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = displayError,
                            style = MaterialTheme.typography.bodyMedium,
                            color = ErrorRed,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                } else if (isSaved) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        color = SuccessContainer,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, SuccessGreen.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.profile_saved_message),
                            style = MaterialTheme.typography.bodyMedium,
                            color = SuccessGreen,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Button(
                    onClick = {
                        val nameErr = AuthFormValidator.validateFullName(fullName)
                        if (nameErr != null) {
                            localError = nameErr
                            return@Button
                        }
                        val trimmedUrl = photoUrlInput.trim()
                        if (trimmedUrl.isNotEmpty() && !SecurityValidator.isValidPhotoUrl(trimmedUrl)) {
                            localError = "Use an https:// image URL or choose an avatar color badge."
                            return@Button
                        }
                        onSaveProfile(fullName, trimmedUrl.ifEmpty { null })
                    },
                    enabled = !isUpdating,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CobaltPrimary,
                        contentColor = PureWhite,
                    ),
                    contentPadding = PaddingValues(vertical = 15.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("profile_save_button"),
                ) {
                    if (isUpdating) {
                        CircularProgressIndicator(
                            color = PureWhite,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(stringResource(R.string.profile_saving))
                    } else {
                        Text(
                            text = stringResource(R.string.profile_save_button),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(22.dp))

                PrivacySettingsCard(
                    privacy = currentPrivacy,
                    isUpdatingPrivacy = isUpdatingPrivacy,
                    privacyNotice = privacyNotice,
                    onVisibilityChanged = applyPrivacyWithReauthCheck,
                )

                Spacer(modifier = Modifier.height(16.dp))

                AppLockAndScreenPrivacyCard(
                    vaultConfig = vaultConfig,
                    biometricCapability = biometricCapability,
                    onRequestEnableOrChangePin = onRequestEnableOrChangePin,
                    onRequestDisableAppLock = onRequestDisableAppLock,
                    onToggleBiometricUnlock = onToggleBiometricUnlock,
                    onSelectInactivityTimeout = onSelectInactivityTimeout,
                    onToggleScreenshotProtection = onToggleScreenshotProtection,
                )

                Spacer(modifier = Modifier.height(16.dp))

                NotificationPrivacyCard(
                    selectedMode = currentPrivacy.notificationPreviewMode,
                    isUpdating = isUpdatingPrivacy,
                    onSelectMode = { chosenMode ->
                        if (chosenMode != currentPrivacy.notificationPreviewMode) {
                            onUpdatePrivacySettings(currentPrivacy.copy(notificationPreviewMode = chosenMode))
                        }
                    },
                )

                Spacer(modifier = Modifier.height(16.dp))

                AccountSecurityCard(
                    lastVerifiedAtMs = effectiveVerifiedAtMs.takeIf { it > 0L },
                    isReauthenticating = isReauthenticating,
                    reauthStatusMessage = reauthStatusMessage,
                    reauthErrorMessage = reauthErrorMessage,
                    activeSessions = activeSessions,
                    currentSessionId = vaultConfig.deviceSessionId,
                    sessionActionNotice = sessionActionNotice,
                    ownE2eeKeyInfo = ownE2eeKeyInfo,
                    onRotateE2eeKeys = onRotateE2eeKeys,
                    onReauthenticateNow = { onReauthenticate {} },
                    onOpenPasswordRecovery = { showPasswordRecoveryDialog = true },
                    onRevokeSession = onRevokeSession,
                    onRevokeAllOtherSessions = onRevokeAllOtherSessions,
                    onClearSessionNotice = onClearSessionNotice,
                    onOpenDeviceManagement = onOpenDeviceManagement,
                    backupSubtitle = backupSubtitle,
                    onOpenBackupManagement = onOpenBackupManagement,
                )

                Spacer(modifier = Modifier.height(18.dp))

                OutlinedButton(
                    onClick = onSignOut,
                    enabled = !isSigningOut && !isDeletingAccount,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.35f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = DestructiveSoftSurface.copy(alpha = 0.45f),
                        contentColor = ErrorRed,
                    ),
                    contentPadding = PaddingValues(vertical = 15.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("profile_logout_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Logout,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.profile_logout_button),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                TextButton(
                    onClick = {
                        onClearDeleteAccountError()
                        showDeleteAccountDialog = true
                    },
                    enabled = !isSigningOut && !isDeletingAccount,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("profile_delete_account_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = null,
                        tint = ErrorRed,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.delete_account_button),
                        style = MaterialTheme.typography.labelLarge,
                        color = ErrorRed,
                    )
                }

                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    pendingPrivacyChange?.let { queuedPrivacy ->
        AlertDialog(
            onDismissRequest = { pendingPrivacyChange = null },
            containerColor = PureWhite,
            titleContentColor = InkPrimary,
            textContentColor = InkSecondary,
            title = {
                FlagSecureEffect(enabled = vaultConfig.screenshotProtectionEnabled)
                Text(stringResource(R.string.security_reauth_gate_title))
            },
            text = { Text(stringResource(R.string.security_reauth_gate_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        val toApply = queuedPrivacy
                        pendingPrivacyChange = null
                        onReauthenticate {
                            onUpdatePrivacySettings(toApply)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CobaltPrimary,
                        contentColor = PureWhite,
                    ),
                    modifier = Modifier.testTag("security_reauth_confirm_button"),
                ) {
                    Text(stringResource(R.string.security_reauth_gate_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingPrivacyChange = null },
                    modifier = Modifier.testTag("security_reauth_cancel_button"),
                ) {
                    Text(stringResource(R.string.chat_delete_cancel))
                }
            },
        )
    }

    if (showPasswordRecoveryDialog) {
        AlertDialog(
            onDismissRequest = { showPasswordRecoveryDialog = false },
            containerColor = PureWhite,
            titleContentColor = InkPrimary,
            textContentColor = InkSecondary,
            title = {
                FlagSecureEffect(enabled = vaultConfig.screenshotProtectionEnabled)
                Text(stringResource(R.string.security_password_dialog_title))
            },
            text = { Text(stringResource(R.string.security_password_dialog_body)) },
            confirmButton = {
                TextButton(
                    onClick = { showPasswordRecoveryDialog = false },
                    modifier = Modifier.testTag("security_password_dialog_ok"),
                ) {
                    Text(stringResource(R.string.security_password_dialog_ok))
                }
            },
        )
    }

    if (showDeleteAccountDialog) {
        DeleteAccountConfirmationDialog(
            isDeleting = isDeletingAccount,
            isReauthenticating = isReauthenticating,
            errorMessage = deleteAccountError ?: reauthErrorMessage,
            screenshotProtectionEnabled = vaultConfig.screenshotProtectionEnabled,
            onConfirmDelete = {
                onReauthenticate {
                    onDeleteAccountConfirmed()
                }
            },
            onDismiss = {
                if (!isDeletingAccount && !isReauthenticating) {
                    onClearDeleteAccountError()
                    showDeleteAccountDialog = false
                }
            },
        )
    }
}

@Composable
private fun PrivacySettingsCard(
    privacy: PrivacySettings,
    isUpdatingPrivacy: Boolean,
    privacyNotice: String?,
    onVisibilityChanged: (PrivacySettings) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = PureWhite,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("privacy_settings_card"),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = CobaltPrimary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.privacy_section_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = InkPrimary,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.privacy_section_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary,
            )

            Spacer(modifier = Modifier.height(14.dp))

            VisibilitySettingRow(
                title = stringResource(R.string.privacy_last_seen_label),
                selected = privacy.lastSeenVisibility,
                enabled = !isUpdatingPrivacy,
                everyoneTag = "privacy_last_seen_everyone",
                nobodyTag = "privacy_last_seen_nobody",
                onSelect = { chosen ->
                    if (chosen != privacy.lastSeenVisibility) {
                        onVisibilityChanged(privacy.copy(lastSeenVisibility = chosen))
                    }
                },
            )

            HorizontalDivider(
                color = SubtleDivider,
                modifier = Modifier.padding(vertical = 12.dp),
            )

            VisibilitySettingRow(
                title = stringResource(R.string.privacy_online_status_label),
                selected = privacy.onlineStatusVisibility,
                enabled = !isUpdatingPrivacy,
                everyoneTag = "privacy_online_everyone",
                nobodyTag = "privacy_online_nobody",
                onSelect = { chosen ->
                    if (chosen != privacy.onlineStatusVisibility) {
                        onVisibilityChanged(privacy.copy(onlineStatusVisibility = chosen))
                    }
                },
            )

            HorizontalDivider(
                color = SubtleDivider,
                modifier = Modifier.padding(vertical = 12.dp),
            )

            VisibilitySettingRow(
                title = stringResource(R.string.privacy_profile_photo_label),
                selected = privacy.profilePhotoVisibility,
                enabled = !isUpdatingPrivacy,
                everyoneTag = "privacy_photo_everyone",
                nobodyTag = "privacy_photo_nobody",
                onSelect = { chosen ->
                    if (chosen != privacy.profilePhotoVisibility) {
                        onVisibilityChanged(privacy.copy(profilePhotoVisibility = chosen))
                    }
                },
            )

            HorizontalDivider(
                color = SubtleDivider,
                modifier = Modifier.padding(vertical = 12.dp),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.privacy_read_receipts_label),
                        style = MaterialTheme.typography.bodyLarge,
                        color = InkPrimary,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.privacy_read_receipts_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = InkSecondary,
                    )
                }
                Switch(
                    checked = privacy.readReceiptsEnabled,
                    enabled = !isUpdatingPrivacy,
                    onCheckedChange = { checked ->
                        onVisibilityChanged(privacy.copy(readReceiptsEnabled = checked))
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = PureWhite,
                        checkedTrackColor = CobaltPrimary,
                        uncheckedThumbColor = InkSecondary,
                        uncheckedTrackColor = SoftAlabaster,
                        uncheckedBorderColor = HairlineBorder,
                    ),
                    modifier = Modifier.testTag("privacy_read_receipts_switch"),
                )
            }

            if (isUpdatingPrivacy) {
                Spacer(modifier = Modifier.height(12.dp))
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
                        text = stringResource(R.string.privacy_saving),
                        style = MaterialTheme.typography.bodySmall,
                        color = InkSecondary,
                    )
                }
            } else if (!privacyNotice.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    color = SuccessContainer,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, SuccessGreen.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = privacyNotice,
                        style = MaterialTheme.typography.bodySmall,
                        color = SuccessGreen,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun VisibilitySettingRow(
    title: String,
    selected: PrivacyVisibility,
    enabled: Boolean,
    everyoneTag: String,
    nobodyTag: String,
    onSelect: (PrivacyVisibility) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = InkPrimary,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PrivacyChoicePill(
                label = stringResource(R.string.privacy_option_everyone),
                selected = selected == PrivacyVisibility.EVERYONE,
                enabled = enabled,
                onClick = { onSelect(PrivacyVisibility.EVERYONE) },
                modifier = Modifier
                    .weight(1f)
                    .testTag(everyoneTag),
            )
            PrivacyChoicePill(
                label = stringResource(R.string.privacy_option_nobody),
                selected = selected == PrivacyVisibility.NOBODY,
                enabled = enabled,
                onClick = { onSelect(PrivacyVisibility.NOBODY) },
                modifier = Modifier
                    .weight(1f)
                    .testTag(nobodyTag),
            )
        }
    }
}

@Composable
private fun PrivacyChoicePill(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) CobaltContainer else SoftAlabaster,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) CobaltPrimary else HairlineBorder,
        ),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                    tint = CobaltPrimary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) CobaltPrimary else InkSecondary,
            )
        }
    }
}

@Composable
private fun AccountSecurityCard(
    lastVerifiedAtMs: Long?,
    isReauthenticating: Boolean,
    reauthStatusMessage: String?,
    reauthErrorMessage: String?,
    activeSessions: List<DeviceSessionRecord>,
    currentSessionId: String,
    sessionActionNotice: String?,
    ownE2eeKeyInfo: OwnE2eeKeyInfo,
    onRotateE2eeKeys: () -> Unit,
    onReauthenticateNow: () -> Unit,
    onOpenPasswordRecovery: () -> Unit,
    onRevokeSession: (String) -> Unit,
    onRevokeAllOtherSessions: () -> Unit,
    onClearSessionNotice: () -> Unit,
    onOpenDeviceManagement: () -> Unit,
    backupSubtitle: String?,
    onOpenBackupManagement: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = PureWhite,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("account_security_card"),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Shield,
                    contentDescription = null,
                    tint = CobaltPrimary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.security_section_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = InkPrimary,
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            ProfileInfoRow(
                label = stringResource(R.string.security_auth_status_label),
                value = stringResource(R.string.security_auth_status_value),
            )
            HorizontalDivider(
                color = SubtleDivider,
                modifier = Modifier.padding(vertical = 12.dp),
            )
            ProfileInfoRow(
                label = stringResource(R.string.security_last_verified_label),
                value = formatSessionTimestamp(lastVerifiedAtMs),
            )

            Spacer(modifier = Modifier.height(12.dp))

            val activeDeviceCount = activeSessions.count { !it.revoked }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = SoftAlabaster,
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onOpenDeviceManagement)
                    .minimumInteractiveComponentSize()
                    .testTag("profile_manage_devices_button"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Devices,
                        contentDescription = null,
                        tint = CobaltPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.device_mgmt_open_button),
                            style = MaterialTheme.typography.titleSmall,
                            color = InkPrimary,
                        )
                        Text(
                            text = stringResource(R.string.device_mgmt_open_subtitle, activeDeviceCount),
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

            Spacer(modifier = Modifier.height(10.dp))

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = SoftAlabaster,
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onOpenBackupManagement)
                    .minimumInteractiveComponentSize()
                    .testTag("profile_backup_mgmt_button"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Backup,
                        contentDescription = null,
                        tint = CobaltPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.backup_mgmt_open_button),
                            style = MaterialTheme.typography.titleSmall,
                            color = InkPrimary,
                        )
                        Text(
                            text = backupSubtitle ?: stringResource(R.string.backup_mgmt_open_subtitle_never),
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

            if (activeSessions.isNotEmpty()) {
                HorizontalDivider(
                    color = SubtleDivider,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Devices,
                        contentDescription = null,
                        tint = CobaltPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.sessions_section_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = InkPrimary,
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))

                activeSessions.forEach { session ->
                    val isCurrent = session.resolvedSessionId == currentSessionId
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SoftAlabaster,
                        border = BorderStroke(1.dp, HairlineBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .testTag("session_row_${session.resolvedSessionId}"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = session.deviceLabel.ifBlank { "Android Device" },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = InkPrimary,
                                    )
                                    if (isCurrent) {
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = CobaltContainer,
                                        ) {
                                            Text(
                                                text = stringResource(R.string.sessions_this_device),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = CobaltPrimary,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            )
                                        }
                                    } else if (session.revoked) {
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = ErrorContainer,
                                        ) {
                                            Text(
                                                text = stringResource(R.string.sessions_revoked_status),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ErrorRed,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "${session.platform} • ${formatSessionTimestamp(session.lastActiveAt?.toDate()?.time)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = InkMuted,
                                )
                            }
                            if (!isCurrent && !session.revoked) {
                                TextButton(
                                    onClick = { onRevokeSession(session.resolvedSessionId) },
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Text(
                                        text = stringResource(R.string.sessions_revoke_button),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = ErrorRed,
                                    )
                                }
                            }
                        }
                    }
                }

                val otherActiveCount = activeSessions.count {
                    it.resolvedSessionId != currentSessionId && !it.revoked
                }
                if (otherActiveCount > 0) {
                    Spacer(modifier = Modifier.height(6.dp))
                    TextButton(
                        onClick = onRevokeAllOtherSessions,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("sessions_revoke_all_other_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.sessions_revoke_all_other),
                            style = MaterialTheme.typography.labelLarge,
                            color = ErrorRed,
                        )
                    }
                }
            }

            if (!sessionActionNotice.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    color = SuccessContainer,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, SuccessGreen.copy(alpha = 0.25f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onClearSessionNotice),
                ) {
                    Text(
                        text = sessionActionNotice,
                        style = MaterialTheme.typography.bodySmall,
                        color = SuccessGreen,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            if (!reauthErrorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    color = ErrorContainer,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = reauthErrorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = ErrorRed,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            } else if (!reauthStatusMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    color = SuccessContainer,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, SuccessGreen.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = reauthStatusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = SuccessGreen,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            OutlinedButton(
                onClick = onReauthenticateNow,
                enabled = !isReauthenticating,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, CobaltPrimary.copy(alpha = 0.45f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = SoftAlabaster,
                    contentColor = CobaltPrimary,
                ),
                contentPadding = PaddingValues(vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("security_reauth_button"),
            ) {
                if (isReauthenticating) {
                    CircularProgressIndicator(
                        color = CobaltPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.security_reauth_verifying))
                } else {
                    Text(
                        text = stringResource(R.string.security_reauth_button),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }

            HorizontalDivider(
                color = SubtleDivider,
                modifier = Modifier.padding(vertical = 14.dp),
            )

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
                    text = stringResource(R.string.e2ee_keys_section_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = InkPrimary,
                )
            }
            Spacer(modifier = Modifier.height(10.dp))

            if (ownE2eeKeyInfo.deviceId.isNotBlank()) {
                ProfileInfoRow(
                    label = stringResource(R.string.e2ee_keys_device_id),
                    value = ownE2eeKeyInfo.deviceId,
                    isMonospace = true,
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            if (ownE2eeKeyInfo.fingerprint.isNotBlank()) {
                ProfileInfoRow(
                    label = stringResource(R.string.e2ee_keys_fingerprint),
                    value = ownE2eeKeyInfo.fingerprint,
                    isMonospace = true,
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            ProfileInfoRow(
                label = stringResource(R.string.e2ee_keys_version),
                value = "v${ownE2eeKeyInfo.keyVersion}" + if (ownE2eeKeyInfo.signedPreKeyRotatedAtMillis > 0L) {
                    " • ${formatSessionTimestamp(ownE2eeKeyInfo.signedPreKeyRotatedAtMillis)}"
                } else {
                    ""
                },
            )
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = onRotateE2eeKeys,
                enabled = !ownE2eeKeyInfo.isRotating,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, CobaltPrimary.copy(alpha = 0.45f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = SoftAlabaster,
                    contentColor = CobaltPrimary,
                ),
                contentPadding = PaddingValues(vertical = 11.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("e2ee_rotate_keys_button"),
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
                    Text(
                        text = stringResource(R.string.e2ee_keys_rotate_button),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.e2ee_keys_clear_data_warning),
                style = MaterialTheme.typography.bodySmall,
                color = InkMuted,
            )

            Spacer(modifier = Modifier.height(14.dp))

            TextButton(
                onClick = onOpenPasswordRecovery,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("security_password_reset_button"),
            ) {
                Text(
                    text = stringResource(R.string.security_password_reset_button),
                    style = MaterialTheme.typography.labelLarge,
                    color = InkSecondary,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppLockAndScreenPrivacyCard(
    vaultConfig: AppLockVaultConfig,
    biometricCapability: BiometricCapability,
    onRequestEnableOrChangePin: () -> Unit,
    onRequestDisableAppLock: () -> Unit,
    onToggleBiometricUnlock: (Boolean) -> Unit,
    onSelectInactivityTimeout: (AppLockTimeoutOption) -> Unit,
    onToggleScreenshotProtection: (Boolean) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = PureWhite,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("app_lock_settings_card"),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Fingerprint,
                    contentDescription = null,
                    tint = CobaltPrimary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.app_lock_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = InkPrimary,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.app_lock_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary,
            )

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.app_lock_enable_label),
                        style = MaterialTheme.typography.bodyLarge,
                        color = InkPrimary,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.app_lock_enable_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = InkSecondary,
                    )
                }
                Switch(
                    checked = vaultConfig.appLockEnabled,
                    onCheckedChange = { wantEnable ->
                        if (wantEnable) onRequestEnableOrChangePin() else onRequestDisableAppLock()
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = PureWhite,
                        checkedTrackColor = CobaltPrimary,
                        uncheckedThumbColor = InkSecondary,
                        uncheckedTrackColor = SoftAlabaster,
                        uncheckedBorderColor = HairlineBorder,
                    ),
                    modifier = Modifier.testTag("app_lock_enable_switch"),
                )
            }

            if (vaultConfig.appLockEnabled) {
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onRequestEnableOrChangePin,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CobaltPrimary.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("app_lock_change_pin_button"),
                ) {
                    Text(
                        text = stringResource(R.string.app_lock_change_pin),
                        style = MaterialTheme.typography.labelLarge,
                        color = CobaltPrimary,
                    )
                }

                HorizontalDivider(color = SubtleDivider, modifier = Modifier.padding(vertical = 12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = stringResource(R.string.app_lock_biometric_label),
                            style = MaterialTheme.typography.bodyLarge,
                            color = InkPrimary,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        val bioDesc = when (biometricCapability) {
                            BiometricCapability.AVAILABLE -> stringResource(R.string.app_lock_biometric_desc)
                            BiometricCapability.NONE_ENROLLED -> stringResource(R.string.app_lock_biometric_none_enrolled)
                            BiometricCapability.UNAVAILABLE -> stringResource(R.string.app_lock_biometric_unavailable)
                        }
                        Text(
                            text = bioDesc,
                            style = MaterialTheme.typography.bodySmall,
                            color = InkSecondary,
                        )
                    }
                    Switch(
                        checked = vaultConfig.biometricEnabled && biometricCapability == BiometricCapability.AVAILABLE,
                        enabled = biometricCapability == BiometricCapability.AVAILABLE,
                        onCheckedChange = onToggleBiometricUnlock,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = PureWhite,
                            checkedTrackColor = CobaltPrimary,
                            uncheckedThumbColor = InkSecondary,
                            uncheckedTrackColor = SoftAlabaster,
                            uncheckedBorderColor = HairlineBorder,
                        ),
                        modifier = Modifier.testTag("app_lock_biometric_switch"),
                    )
                }

                HorizontalDivider(color = SubtleDivider, modifier = Modifier.padding(vertical = 12.dp))

                Text(
                    text = stringResource(R.string.app_lock_timeout_label),
                    style = MaterialTheme.typography.bodyLarge,
                    color = InkPrimary,
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppLockTimeoutOption.entries.forEach { option ->
                        val selected = vaultConfig.inactivityTimeoutSeconds == option.seconds
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) CobaltContainer else SoftAlabaster,
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) CobaltPrimary else HairlineBorder,
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.RadioButton) { onSelectInactivityTimeout(option) }
                                .testTag("app_lock_timeout_${option.seconds}"),
                        ) {
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) CobaltPrimary else InkSecondary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = SubtleDivider, modifier = Modifier.padding(vertical = 12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.screenshot_privacy_label),
                        style = MaterialTheme.typography.bodyLarge,
                        color = InkPrimary,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.screenshot_privacy_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = InkSecondary,
                    )
                }
                Switch(
                    checked = vaultConfig.screenshotProtectionEnabled,
                    onCheckedChange = onToggleScreenshotProtection,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = PureWhite,
                        checkedTrackColor = CobaltPrimary,
                        uncheckedThumbColor = InkSecondary,
                        uncheckedTrackColor = SoftAlabaster,
                        uncheckedBorderColor = HairlineBorder,
                    ),
                    modifier = Modifier.testTag("screenshot_privacy_switch"),
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.screenshot_privacy_limitation),
                style = MaterialTheme.typography.labelSmall,
                color = InkMuted,
            )
        }
    }
}

@Composable
private fun NotificationPrivacyCard(
    selectedMode: NotificationPreviewMode,
    isUpdating: Boolean,
    onSelectMode: (NotificationPreviewMode) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = PureWhite,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("notification_privacy_card"),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.NotificationsNone,
                    contentDescription = null,
                    tint = CobaltPrimary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.notification_privacy_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = InkPrimary,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.notification_privacy_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary,
            )
            Spacer(modifier = Modifier.height(12.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NotificationPreviewMode.entries.forEach { mode ->
                    val labelRes = when (mode) {
                        NotificationPreviewMode.SHOW_FULL -> R.string.notification_mode_full
                        NotificationPreviewMode.SENDER_ONLY -> R.string.notification_mode_sender_only
                        NotificationPreviewMode.HIDE_CONTENT -> R.string.notification_mode_hide_content
                        NotificationPreviewMode.DISABLED -> R.string.notification_mode_disabled
                    }
                    PrivacyChoicePill(
                        label = stringResource(labelRes),
                        selected = selectedMode == mode,
                        enabled = !isUpdating,
                        onClick = { onSelectMode(mode) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("notification_mode_${mode.wireValue}"),
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            val sample = NotificationPreviewFormatter.formatPreview(
                mode = selectedMode,
                senderName = "Alex Mercer",
                messagePreview = "Meet me at 5 PM",
                isLockedChat = false,
            ) ?: "Previews turned off"
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = SoftAlabaster,
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.notification_preview_sample_label, sample),
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
    }
}

@Composable
private fun DeleteAccountConfirmationDialog(
    isDeleting: Boolean,
    isReauthenticating: Boolean,
    errorMessage: String?,
    screenshotProtectionEnabled: Boolean,
    onConfirmDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var confirmText by remember { mutableStateOf("") }
    val busy = isDeleting || isReauthenticating
    val canConfirm = !busy && confirmText.trim() == "DELETE"

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PureWhite,
        titleContentColor = ErrorRed,
        textContentColor = InkSecondary,
        title = {
            FlagSecureEffect(enabled = screenshotProtectionEnabled)
            Text(stringResource(R.string.delete_account_dialog_title))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.delete_account_retention_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                )
                OutlinedTextField(
                    value = confirmText,
                    onValueChange = { confirmText = it },
                    label = { Text(stringResource(R.string.delete_account_confirm_label)) },
                    singleLine = true,
                    enabled = !busy,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("delete_account_confirm_input"),
                )
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = ErrorRed,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmDelete,
                enabled = canConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ErrorRed,
                    contentColor = PureWhite,
                ),
                modifier = Modifier.testTag("delete_account_confirm_button"),
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        color = PureWhite,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.delete_account_deleting))
                } else {
                    Text(stringResource(R.string.delete_account_confirm_button))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !busy,
                modifier = Modifier.testTag("delete_account_cancel_button"),
            ) {
                Text(stringResource(R.string.chat_delete_cancel))
            }
        },
    )
}

@Composable
private fun ProfileInfoRow(
    label: String,
    value: String,
    isMonospace: Boolean = false,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = InkMuted,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = value,
            style = if (isMonospace) {
                MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily)
            } else {
                MaterialTheme.typography.bodyLarge
            },
            color = InkPrimary,
        )
    }
}

private fun formatMemberSince(timestamp: Timestamp?): String {
    val date = timestamp?.toDate() ?: return "Just now"
    return DateFormat.getDateInstance(DateFormat.MEDIUM).format(date)
}

private fun formatSessionTimestamp(millis: Long?): String {
    if (millis == null || millis <= 0L) return "Active session"
    return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(millis))
}

internal const val SENSITIVE_REAUTH_WINDOW_MS = 15 * 60 * 1000L
