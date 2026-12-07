package com.example.messenger

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.security.BiometricAuthHelper
import com.example.security.BiometricCapability
import com.example.security.FlagSecureEffect
import com.example.security.PinHashHelper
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
import kotlinx.coroutines.delay

@Composable
fun AppLockGateScreen(
    biometricEnabled: Boolean,
    biometricCapability: BiometricCapability,
    lockoutUntilEpochMs: Long,
    screenshotProtectionEnabled: Boolean,
    onVerifyPin: (String) -> PinVerifyOutcome,
    onUnlockSuccess: () -> Unit,
    onReturnToCalculator: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onReturnToCalculator)
    FlagSecureEffect(enabled = screenshotProtectionEnabled)

    val context = LocalContext.current
    var pinInput by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val lockoutRemainingSec = ((lockoutUntilEpochMs - nowMs + 999L) / 1000L).coerceAtLeast(0L)
    val isLockedOut = lockoutRemainingSec > 0L

    LaunchedEffect(lockoutUntilEpochMs) {
        while (System.currentTimeMillis() < lockoutUntilEpochMs) {
            nowMs = System.currentTimeMillis()
            delay(500L)
        }
        nowMs = System.currentTimeMillis()
    }

    val launchBiometric: () -> Unit = {
        BiometricAuthHelper.authenticate(
            context = context,
            title = context.getString(R.string.app_lock_gate_title),
            subtitle = context.getString(R.string.app_lock_gate_subtitle),
            negativeButtonText = context.getString(R.string.app_lock_pin_label),
            onSuccess = {
                pinInput = ""
                errorMessage = null
                onUnlockSuccess()
            },
            onFallbackPin = {},
            onError = { err ->
                errorMessage = err
            },
        )
    }

    LaunchedEffect(biometricEnabled, biometricCapability) {
        if (biometricEnabled && biometricCapability == BiometricCapability.AVAILABLE && !isLockedOut) {
            launchBiometric()
        }
    }

    val attemptVerify = {
        if (!isLockedOut) {
            val formatError = PinHashHelper.validatePinFormat(pinInput)
            if (formatError != null) {
                errorMessage = formatError
            } else {
                when (val outcome = onVerifyPin(pinInput)) {
                    PinVerifyOutcome.Success -> {
                        pinInput = ""
                        errorMessage = null
                        onUnlockSuccess()
                    }
                    is PinVerifyOutcome.WrongPin -> {
                        pinInput = ""
                        errorMessage = context.getString(R.string.app_lock_wrong_pin, outcome.remainingAttempts)
                    }
                    is PinVerifyOutcome.LockedOut -> {
                        pinInput = ""
                        nowMs = System.currentTimeMillis()
                        errorMessage = context.getString(R.string.app_lock_locked_out, outcome.remainingSeconds)
                    }
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(PureWhite)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = SoftAlabaster,
            border = BorderStroke(1.dp, HairlineBorder),
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .testTag("app_lock_gate_card"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Surface(
                    shape = CircleShape,
                    color = CobaltContainer,
                    modifier = Modifier.size(60.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            tint = CobaltPrimary,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = stringResource(R.string.app_lock_gate_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = InkPrimary,
                    textAlign = TextAlign.Center,
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = stringResource(R.string.app_lock_gate_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkSecondary,
                    textAlign = TextAlign.Center,
                )

                Spacer(modifier = Modifier.height(20.dp))

                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { raw ->
                        val digits = raw.filter { it in '0'..'9' }.take(PinHashHelper.MAX_PIN_LENGTH)
                        pinInput = digits
                        errorMessage = null
                    },
                    label = { Text(stringResource(R.string.app_lock_pin_label)) },
                    singleLine = true,
                    enabled = !isLockedOut,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { attemptVerify() }),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CobaltPrimary,
                        unfocusedBorderColor = HairlineBorder,
                        focusedContainerColor = PureWhite,
                        unfocusedContainerColor = PureWhite,
                        focusedTextColor = InkPrimary,
                        unfocusedTextColor = InkPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("app_lock_pin_input"),
                )

                val displayError = when {
                    isLockedOut -> stringResource(R.string.app_lock_locked_out, lockoutRemainingSec)
                    else -> errorMessage
                }
                if (!displayError.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        color = ErrorContainer,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = displayError,
                            style = MaterialTheme.typography.bodySmall,
                            color = ErrorRed,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Button(
                    onClick = attemptVerify,
                    enabled = !isLockedOut && pinInput.length >= PinHashHelper.MIN_PIN_LENGTH,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CobaltPrimary,
                        contentColor = PureWhite,
                    ),
                    contentPadding = PaddingValues(vertical = 14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("app_lock_unlock_button"),
                ) {
                    Text(
                        text = stringResource(R.string.app_lock_verify_pin),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }

                if (biometricEnabled && biometricCapability == BiometricCapability.AVAILABLE) {
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = launchBiometric,
                        enabled = !isLockedOut,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, CobaltPrimary.copy(alpha = 0.4f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = PureWhite,
                            contentColor = CobaltPrimary,
                        ),
                        contentPadding = PaddingValues(vertical = 12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("app_lock_biometric_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Fingerprint,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.app_lock_use_biometric),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                TextButton(
                    onClick = onReturnToCalculator,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("app_lock_return_calc_button"),
                ) {
                    Text(
                        text = stringResource(R.string.app_lock_return_calc),
                        style = MaterialTheme.typography.labelLarge,
                        color = InkSecondary,
                    )
                }
            }
        }
    }
}

@Composable
fun PinSetupDialog(
    isChangingExisting: Boolean,
    biometricAvailable: Boolean,
    initialBiometricEnabled: Boolean,
    screenshotProtectionEnabled: Boolean,
    onSavePin: (pin: String, enableBiometric: Boolean) -> String?,
    onDismiss: () -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var enableBiometric by remember { mutableStateOf(biometricAvailable && initialBiometricEnabled) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val mismatchLabel = stringResource(R.string.pin_setup_mismatch)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PureWhite,
        titleContentColor = InkPrimary,
        textContentColor = InkSecondary,
        title = {
            FlagSecureEffect(enabled = screenshotProtectionEnabled)
            Text(
                text = stringResource(
                    if (isChangingExisting) R.string.pin_change_title else R.string.pin_setup_title
                ),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.pin_setup_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                )
                OutlinedTextField(
                    value = pin,
                    onValueChange = { raw ->
                        pin = raw.filter { it in '0'..'9' }.take(PinHashHelper.MAX_PIN_LENGTH)
                        errorMsg = null
                    },
                    label = { Text(stringResource(R.string.pin_setup_new_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Next,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pin_setup_new_input"),
                )
                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = { raw ->
                        confirmPin = raw.filter { it in '0'..'9' }.take(PinHashHelper.MAX_PIN_LENGTH)
                        errorMsg = null
                    },
                    label = { Text(stringResource(R.string.pin_setup_confirm_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Done,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pin_setup_confirm_input"),
                )
                if (biometricAvailable) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.pin_setup_biometric_toggle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = InkPrimary,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        Switch(
                            checked = enableBiometric,
                            onCheckedChange = { enableBiometric = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = PureWhite,
                                checkedTrackColor = CobaltPrimary,
                                uncheckedThumbColor = InkSecondary,
                                uncheckedTrackColor = SoftAlabaster,
                                uncheckedBorderColor = HairlineBorder,
                            ),
                            modifier = Modifier.testTag("pin_setup_biometric_switch"),
                        )
                    }
                }
                if (!errorMsg.isNullOrBlank()) {
                    Text(
                        text = errorMsg!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = ErrorRed,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val formatError = PinHashHelper.validatePinFormat(pin)
                    if (formatError != null) {
                        errorMsg = formatError
                        return@Button
                    }
                    if (pin != confirmPin) {
                        errorMsg = mismatchLabel
                        return@Button
                    }
                    val saveErr = onSavePin(pin, biometricAvailable && enableBiometric)
                    if (saveErr != null) {
                        errorMsg = saveErr
                    } else {
                        onDismiss()
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = CobaltPrimary,
                    contentColor = PureWhite,
                ),
                modifier = Modifier.testTag("pin_setup_save_button"),
            ) {
                Text(stringResource(R.string.pin_setup_save))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("pin_setup_cancel_button"),
            ) {
                Text(stringResource(R.string.chat_delete_cancel))
            }
        },
    )
}

@Composable
fun VaultVerifyDialog(
    promptBody: String,
    biometricEnabled: Boolean,
    biometricCapability: BiometricCapability,
    lockoutUntilEpochMs: Long,
    screenshotProtectionEnabled: Boolean,
    onVerifyPin: (String) -> PinVerifyOutcome,
    onVerified: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var pinInput by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val lockoutRemainingSec = ((lockoutUntilEpochMs - nowMs + 999L) / 1000L).coerceAtLeast(0L)
    val isLockedOut = lockoutRemainingSec > 0L

    LaunchedEffect(lockoutUntilEpochMs) {
        while (System.currentTimeMillis() < lockoutUntilEpochMs) {
            nowMs = System.currentTimeMillis()
            delay(500L)
        }
        nowMs = System.currentTimeMillis()
    }

    val launchBiometric = {
        BiometricAuthHelper.authenticate(
            context = context,
            title = context.getString(R.string.pin_verify_title),
            subtitle = promptBody,
            negativeButtonText = context.getString(R.string.app_lock_pin_label),
            onSuccess = { onVerified() },
            onFallbackPin = {},
            onError = { err -> errorMsg = err },
        )
    }

    LaunchedEffect(biometricEnabled, biometricCapability) {
        if (biometricEnabled && biometricCapability == BiometricCapability.AVAILABLE && !isLockedOut) {
            launchBiometric()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PureWhite,
        titleContentColor = InkPrimary,
        textContentColor = InkSecondary,
        title = {
            FlagSecureEffect(enabled = screenshotProtectionEnabled)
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
                Text(stringResource(R.string.pin_verify_title))
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = promptBody,
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                )
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { raw ->
                        pinInput = raw.filter { it in '0'..'9' }.take(PinHashHelper.MAX_PIN_LENGTH)
                        errorMsg = null
                    },
                    label = { Text(stringResource(R.string.app_lock_pin_label)) },
                    singleLine = true,
                    enabled = !isLockedOut,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Done,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_verify_pin_input"),
                )
                val displayError = when {
                    isLockedOut -> stringResource(R.string.app_lock_locked_out, lockoutRemainingSec)
                    else -> errorMsg
                }
                if (!displayError.isNullOrBlank()) {
                    Text(
                        text = displayError,
                        style = MaterialTheme.typography.bodySmall,
                        color = ErrorRed,
                    )
                }
                if (biometricEnabled && biometricCapability == BiometricCapability.AVAILABLE) {
                    OutlinedButton(
                        onClick = launchBiometric,
                        enabled = !isLockedOut,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, CobaltPrimary.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("vault_verify_biometric_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Fingerprint,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.app_lock_use_biometric))
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val formatErr = PinHashHelper.validatePinFormat(pinInput)
                    if (formatErr != null) {
                        errorMsg = formatErr
                        return@Button
                    }
                    when (val outcome = onVerifyPin(pinInput)) {
                        PinVerifyOutcome.Success -> onVerified()
                        is PinVerifyOutcome.WrongPin -> {
                            pinInput = ""
                            errorMsg = context.getString(R.string.app_lock_wrong_pin, outcome.remainingAttempts)
                        }
                        is PinVerifyOutcome.LockedOut -> {
                            pinInput = ""
                            nowMs = System.currentTimeMillis()
                            errorMsg = context.getString(R.string.app_lock_locked_out, outcome.remainingSeconds)
                        }
                    }
                },
                enabled = !isLockedOut && pinInput.length >= PinHashHelper.MIN_PIN_LENGTH,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CobaltPrimary,
                    contentColor = PureWhite,
                ),
                modifier = Modifier.testTag("vault_verify_confirm_button"),
            ) {
                Text(stringResource(R.string.app_lock_verify_pin))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("vault_verify_cancel_button"),
            ) {
                Text(stringResource(R.string.chat_delete_cancel))
            }
        },
    )
}

@Composable
fun InAppNotificationBanner(
    bannerText: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = !bannerText.isNullOrBlank(),
        enter = fadeIn() + slideInVertically(initialOffsetY = { -it }),
        exit = fadeOut() + slideOutVertically(targetOffsetY = { -it }),
        modifier = modifier,
    ) {
        if (!bannerText.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = PureWhite,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, CobaltPrimary.copy(alpha = 0.25f)),
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                        .clickable(onClick = onDismiss)
                        .testTag("in_app_notification_banner"),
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
                            modifier = Modifier.size(34.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Outlined.NotificationsNone,
                                    contentDescription = null,
                                    tint = CobaltPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = bannerText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = InkPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.minimumInteractiveComponentSize(),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.notification_banner_dismiss_cd),
                                tint = InkMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
