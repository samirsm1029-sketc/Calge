package com.example.navigation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.auth.MessengerAuthScreen
import com.example.auth.SessionValidationOutcome
import com.example.auth.authStateFlow
import com.example.auth.validateActiveSession
import com.example.calculator.CalculatorScreen
import com.example.calculator.CalculatorViewModel
import com.example.data.SecurityValidator
import com.example.messenger.MessengerHomeScreen
import com.example.security.FlagSecureEffect
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

enum class AppSurface {
    CALCULATOR,
    MESSENGER,
}

object AccessRouteGuard {
    fun resolveSurface(
        requestedSurface: AppSurface,
        unlockedBySecretExpression: Boolean,
    ): AppSurface {
        return if (requestedSurface == AppSurface.MESSENGER && unlockedBySecretExpression) {
            AppSurface.MESSENGER
        } else {
            AppSurface.CALCULATOR
        }
    }

    fun canEnterAuthenticatedMessenger(
        unlockedBySecretExpression: Boolean,
        authenticatedUid: String?,
        sessionRevoked: Boolean,
    ): Boolean {
        return unlockedBySecretExpression &&
            !authenticatedUid.isNullOrBlank() &&
            !sessionRevoked
    }

    fun canOpenConversationThread(
        unlockedBySecretExpression: Boolean,
        authenticatedUid: String?,
        conversationId: String?,
    ): Boolean {
        return unlockedBySecretExpression &&
            !authenticatedUid.isNullOrBlank() &&
            SecurityValidator.isValidConversationIdForUser(conversationId, authenticatedUid)
    }
}

@Composable
fun CalculatorMessengerApp(modifier: Modifier = Modifier) {
    var unlockedBySecretExpression by rememberSaveable { mutableStateOf(false) }
    var requestedSurface by rememberSaveable { mutableStateOf(AppSurface.CALCULATOR) }
    var sessionNotice by remember { mutableStateOf<String?>(null) }

    val activeSurface = AccessRouteGuard.resolveSurface(
        requestedSurface = requestedSurface,
        unlockedBySecretExpression = unlockedBySecretExpression,
    )
    val calculatorViewModel: CalculatorViewModel = viewModel()

    AnimatedContent(
        targetState = activeSurface,
        transitionSpec = {
            fadeIn(animationSpec = tween(durationMillis = 220)) togetherWith
                fadeOut(animationSpec = tween(durationMillis = 180))
        },
        label = "calculator_messenger_transition",
        modifier = modifier,
    ) { surface ->
        when (surface) {
            AppSurface.CALCULATOR -> {
                FlagSecureEffect(enabled = false)
                CalculatorScreen(
                    viewModel = calculatorViewModel,
                    onUnlockTriggered = {
                        sessionNotice = null
                        unlockedBySecretExpression = true
                        requestedSurface = AppSurface.MESSENGER
                    },
                )
            }
            AppSurface.MESSENGER -> {
                val context = LocalContext.current
                val lifecycleOwner = LocalLifecycleOwner.current
                val scope = rememberCoroutineScope()
                val credentialManager = remember(context) { CredentialManager.create(context) }
                val auth = Firebase.auth
                val currentUser by auth.authStateFlow()
                    .collectAsStateWithLifecycle(initialValue = auth.currentUser)

                val runSessionValidation: () -> Unit = {
                    if (auth.currentUser != null) {
                        scope.launch {
                            when (
                                val outcome = validateActiveSession(
                                    auth = auth,
                                    credentialManager = credentialManager,
                                    appContext = context.applicationContext,
                                )
                            ) {
                                SessionValidationOutcome.Valid -> Unit
                                SessionValidationOutcome.Unauthenticated -> Unit
                                is SessionValidationOutcome.ExpiredOrRevoked -> {
                                    sessionNotice = outcome.message
                                }
                            }
                        }
                    }
                }

                LaunchedEffect(currentUser?.uid) {
                    if (currentUser != null) {
                        sessionNotice = null
                        runSessionValidation()
                    }
                }

                DisposableEffect(lifecycleOwner, activeSurface) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_START) {
                            runSessionValidation()
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                    }
                }

                val user = currentUser
                if (!AccessRouteGuard.canEnterAuthenticatedMessenger(
                        unlockedBySecretExpression = unlockedBySecretExpression,
                        authenticatedUid = user?.uid,
                        sessionRevoked = false,
                    ) || user == null
                ) {
                    MessengerAuthScreen(
                        sessionNotice = sessionNotice,
                        onAuthSuccess = {
                            sessionNotice = null
                        },
                        onBackToCalculator = {
                            unlockedBySecretExpression = false
                            requestedSurface = AppSurface.CALCULATOR
                        },
                    )
                } else {
                    key(user.uid) {
                        MessengerHomeScreen(
                            currentUser = user,
                            onLockToCalculator = {
                                unlockedBySecretExpression = false
                                requestedSurface = AppSurface.CALCULATOR
                            },
                        )
                    }
                }
            }
        }
    }
}
