package com.example.auth

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.example.R
import com.example.data.SecurityValidator
import com.example.media.MediaAttachmentManager
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

sealed interface SessionValidationOutcome {
    data object Valid : SessionValidationOutcome
    data object Unauthenticated : SessionValidationOutcome
    data class ExpiredOrRevoked(val message: String) : SessionValidationOutcome
}

internal fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        trySend(firebaseAuth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}

suspend fun validateActiveSession(
    auth: FirebaseAuth,
    credentialManager: CredentialManager,
    appContext: Context? = null,
): SessionValidationOutcome {
    val user = auth.currentUser
    if (user == null || user.uid.isBlank()) {
        return SessionValidationOutcome.Unauthenticated
    }
    return try {
        user.getIdToken(false).await()
        user.reload().await()
        if (auth.currentUser == null || auth.currentUser?.uid.isNullOrBlank()) {
            SessionValidationOutcome.ExpiredOrRevoked("Your session expired. Please sign in again.")
        } else {
            SessionValidationOutcome.Valid
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: FirebaseAuthInvalidUserException) {
        Log.w("Auth", "Session user invalid/disabled: ${e.errorCode}")
        forceClearSession(auth, credentialManager, appContext)
        SessionValidationOutcome.ExpiredOrRevoked("Your session is no longer active. Please sign in again.")
    } catch (e: FirebaseAuthInvalidCredentialsException) {
        Log.w("Auth", "Session credentials expired/revoked: ${e.errorCode}")
        forceClearSession(auth, credentialManager, appContext)
        SessionValidationOutcome.ExpiredOrRevoked("Your session expired or was revoked. Please sign in again.")
    } catch (_: FirebaseNetworkException) {
        // Offline tolerance: keep signed-in state when device temporarily lacks network
        SessionValidationOutcome.Valid
    } catch (e: Exception) {
        Log.w("Auth", "Non-fatal session check notice: ${e.javaClass.simpleName}")
        SessionValidationOutcome.Valid
    }
}

@OptIn(ExperimentalCoilApi::class)
private fun purgeAppCaches(appContext: Context) {
    MediaAttachmentManager.clearTemporaryMediaCaches(appContext)
    runCatching {
        val loader = appContext.imageLoader
        loader.memoryCache?.clear()
        loader.diskCache?.clear()
    }
}

private suspend fun forceClearSession(
    auth: FirebaseAuth,
    credentialManager: CredentialManager,
    appContext: Context?,
) {
    withContext(NonCancellable) {
        try {
            credentialManager.clearCredentialState(ClearCredentialStateRequest())
        } catch (_: Exception) {
        }
        if (appContext != null) {
            withContext(Dispatchers.IO) { purgeAppCaches(appContext) }
        }
        auth.signOut()
    }
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope,
) {
    if (Firebase.auth.currentUser != null) {
        onAuthSuccess()
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onUnauthenticated()
        return
    }
    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()
    scope.launch {
        try {
            val cred = credentialManager.getCredential(context, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                onAuthSuccess()
            } else {
                onUnauthenticated()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: NoCredentialException) {
            onUnauthenticated()
        } catch (_: Exception) {
            onUnauthenticated()
        }
    }
}

fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: () -> Unit = {},
) {
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onAuthError("Google Sign-In configuration missing.")
        return
    }
    val activity = context as? Activity
    if (activity == null) {
        onAuthError("Unable to open Google Sign-In on this screen.")
        return
    }
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()
    scope.launch {
        try {
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                onAuthSuccess()
            } else {
                onAuthError("Unexpected sign-in credential returned.")
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w("Auth", "Google Sign-In flow cancelled or dismissed: ${e.message}")
            onAuthCancelled()
        } catch (_: NoCredentialException) {
            Log.w("Auth", "No Google account credential available on device.")
            onAuthError("No Google account found on this device. Add a Google account in Android Settings and try again.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Google Sign-In failed: ${e.javaClass.simpleName}")
            onAuthError(SecurityValidator.toSafeUiErrorMessage(e, "Sign in failed. Please try again."))
        }
    }
}

fun reauthenticateWithGoogle(
    context: Context,
    credentialManager: CredentialManager,
    onReauthSuccess: (verifiedAtMillis: Long) -> Unit,
    onReauthError: (String) -> Unit,
    scope: CoroutineScope,
    onReauthCancelled: () -> Unit = {},
) {
    val currentUser = Firebase.auth.currentUser
    if (currentUser == null) {
        onReauthError("No active session found. Please sign in again.")
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onReauthError("Authentication configuration unavailable.")
        return
    }
    val activity = context as? Activity
    if (activity == null) {
        onReauthError("Unable to verify identity on this screen.")
        return
    }
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()
    scope.launch {
        try {
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleCred = GoogleIdTokenCredential.createFrom(cred.data)
                val expectedEmail = currentUser.email
                if (!expectedEmail.isNullOrBlank() &&
                    !googleCred.id.equals(expectedEmail, ignoreCase = true)
                ) {
                    onReauthError("Please confirm using the same signed-in Google account.")
                    return@launch
                }
                val firebaseCred = GoogleAuthProvider.getCredential(googleCred.idToken, null)
                currentUser.reauthenticate(firebaseCred).await()
                currentUser.getIdToken(true).await()
                onReauthSuccess(System.currentTimeMillis())
            } else {
                onReauthError("Unexpected verification credential returned.")
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w("Auth", "Google re-authentication cancelled.")
            onReauthCancelled()
        } catch (_: NoCredentialException) {
            Log.w("Auth", "No Google account credential available for re-authentication.")
            onReauthError("No Google account credential found on this device.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Google re-authentication failed: ${e.javaClass.simpleName}")
            onReauthError(
                SecurityValidator.toSafeUiErrorMessage(
                    e,
                    "Identity verification failed. Please confirm with your Google account.",
                )
            )
        }
    }
}

fun signOut(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    appContext: Context? = null,
    beforeFirebaseSignOut: (suspend () -> Unit)? = null,
    onSignOutComplete: () -> Unit = {},
) {
    scope.launch {
        withContext(NonCancellable) {
            try {
                beforeFirebaseSignOut?.invoke()
            } catch (_: Exception) {
            }
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w("Auth", "Failed to clear credential state: ${e.message}")
            } finally {
                if (appContext != null) {
                    withContext(Dispatchers.IO) { purgeAppCaches(appContext) }
                }
                Firebase.auth.signOut()
                onSignOutComplete()
            }
        }
    }
}
