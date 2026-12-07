package com.example.auth

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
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
import com.google.firebase.auth.FirebaseUser

@Composable
fun ProfileRegistrationScreen(
    currentUser: FirebaseUser,
    isSubmitting: Boolean,
    serverError: String?,
    onRegister: (fullName: String, username: String) -> Unit,
    onSignOut: () -> Unit,
    onBackToCalculator: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var fullName by rememberSaveable(currentUser.uid) {
        mutableStateOf(currentUser.displayName?.trim().orEmpty())
    }
    var username by rememberSaveable(currentUser.uid) { mutableStateOf("") }
    var fullNameError by rememberSaveable { mutableStateOf<String?>(null) }
    var usernameError by rememberSaveable { mutableStateOf<String?>(null) }
    val focusManager = LocalFocusManager.current
    val usernameFocusRequester = remember { FocusRequester() }

    val submitRegistration = {
        focusManager.clearFocus()
        val nameErr = AuthFormValidator.validateFullName(fullName)
        val userErr = AuthFormValidator.validateUsername(username)
        fullNameError = nameErr
        usernameError = userErr
        if (nameErr == null && userErr == null) {
            onRegister(fullName.trim(), username)
        }
    }

    BackHandler(onBack = onBackToCalculator)

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = CobaltPrimary,
        unfocusedBorderColor = HairlineBorder,
        focusedContainerColor = PureWhite,
        unfocusedContainerColor = SoftAlabaster,
        disabledContainerColor = SoftAlabaster,
        disabledBorderColor = HairlineBorder,
        disabledTextColor = InkSecondary,
        focusedTextColor = InkPrimary,
        unfocusedTextColor = InkPrimary,
        focusedLabelColor = CobaltPrimary,
        unfocusedLabelColor = InkSecondary,
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(PureWhite)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onBackToCalculator,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, HairlineBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = SoftAlabaster,
                        contentColor = InkPrimary,
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("register_back_to_calc"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = stringResource(R.string.messenger_back_to_calc),
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.messenger_back_to_calc),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }

                IconButton(
                    onClick = onSignOut,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("register_sign_out"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Logout,
                        contentDescription = stringResource(R.string.messenger_sign_out),
                        tint = InkSecondary,
                    )
                }
            }

            Column {
                Text(
                    text = stringResource(R.string.register_headline),
                    style = MaterialTheme.typography.headlineMedium,
                    color = InkPrimary,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.register_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkSecondary,
                )
            }

            Surface(
                shape = RoundedCornerShape(22.dp),
                color = PureWhite,
                border = BorderStroke(1.dp, HairlineBorder),
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    OutlinedTextField(
                        value = fullName,
                        onValueChange = {
                            fullName = it
                            fullNameError = null
                        },
                        label = { Text(stringResource(R.string.register_full_name_label)) },
                        leadingIcon = {
                            Icon(Icons.Outlined.Badge, contentDescription = null, tint = InkSecondary)
                        },
                        isError = fullNameError != null,
                        supportingText = fullNameError?.let { err ->
                            { Text(err, color = ErrorRed) }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Next,
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { usernameFocusRequester.requestFocus() },
                        ),
                        shape = RoundedCornerShape(14.dp),
                        colors = fieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("register_full_name_input"),
                    )

                    OutlinedTextField(
                        value = username,
                        onValueChange = { raw ->
                            username = raw.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }
                            usernameError = null
                        },
                        label = { Text(stringResource(R.string.register_username_label)) },
                        leadingIcon = {
                            Icon(
                                Icons.Outlined.AlternateEmail,
                                contentDescription = null,
                                tint = InkSecondary,
                            )
                        },
                        isError = usernameError != null,
                        supportingText = {
                            if (usernameError != null) {
                                Text(usernameError ?: "", color = ErrorRed)
                            } else {
                                Text(
                                    text = stringResource(R.string.register_username_hint),
                                    color = InkMuted,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                        ),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (!isSubmitting) submitRegistration()
                            },
                        ),
                        shape = RoundedCornerShape(14.dp),
                        colors = fieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(usernameFocusRequester)
                            .testTag("register_username_input"),
                    )

                    OutlinedTextField(
                        value = currentUser.email.orEmpty(),
                        onValueChange = {},
                        enabled = false,
                        readOnly = true,
                        label = { Text(stringResource(R.string.register_email_label)) },
                        leadingIcon = {
                            Icon(Icons.Outlined.Email, contentDescription = null, tint = InkMuted)
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (serverError != null) {
                        Surface(
                            color = ErrorContainer,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.25f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = serverError,
                                style = MaterialTheme.typography.bodyMedium,
                                color = ErrorRed,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }

                    Button(
                        onClick = submitRegistration,
                        enabled = !isSubmitting,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CobaltPrimary,
                            contentColor = PureWhite,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("register_submit_button"),
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = PureWhite,
                                strokeWidth = 2.dp,
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.register_submitting),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.register_submit_button),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
        }
    }
}
