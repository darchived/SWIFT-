package com.example.ui.components

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.example.data.auth.AuthDiagStage
import com.example.data.auth.AuthFlowOutcome
import com.example.data.auth.SwiftAuthDiagnostics
import com.example.data.auth.SwiftAuthManager
import com.example.data.security.SwiftKeyConfigProvider
import com.example.ui.theme.btnBounce
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun GoogleSignInButton(
    authManager: SwiftAuthManager,
    modifier: Modifier = Modifier,
    onFlowOutcome: (AuthFlowOutcome) -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val credentialManager = remember { CredentialManager.create(context) }
    var isLoading by remember { mutableStateOf(false) }

    Button(
        onClick = {
            isLoading = true
            startFirebaseGoogleSignIn(
                context = context,
                credentialManager = credentialManager,
                authManager = authManager,
                scope = coroutineScope,
                onComplete = { outcome ->
                    isLoading = false
                    if (outcome != null) onFlowOutcome(outcome)
                }
            )
        },
        enabled = !isLoading,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.White,
            contentColor = Color.Black
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .btnBounce()
            .testTag("google_sign_in_button")
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                color = Color.Black,
                strokeWidth = 2.dp
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.AccountCircle,
                    contentDescription = "Google account",
                    modifier = Modifier.size(20.dp),
                    tint = Color.Black
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Continue with Google Email",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.Black
                )
            }
        }
    }
}

private fun startFirebaseGoogleSignIn(
    context: Context,
    credentialManager: CredentialManager,
    authManager: SwiftAuthManager,
    scope: CoroutineScope,
    onComplete: (AuthFlowOutcome?) -> Unit
) {
    if (!authManager.isBackendConfigured()) {
        SwiftAuthDiagnostics.record(
            stage = AuthDiagStage.GOOGLE_CREDENTIAL,
            success = false,
            errorCategory = "MISCONFIGURED",
            detail = "Google sign-in blocked: Firebase build configuration missing"
        )
        onComplete(
            AuthFlowOutcome.Error(
                "Firebase Auth & Firestore configuration is missing in this build."
            )
        )
        return
    }

    val webClientId = SwiftKeyConfigProvider.getGoogleWebClientId(context)
    if (webClientId.isBlank()) {
        SwiftAuthDiagnostics.record(
            stage = AuthDiagStage.GOOGLE_CREDENTIAL,
            success = false,
            errorCategory = "NO_WEB_CLIENT_ID",
            detail = "Missing default_web_client_id string resource"
        )
        onComplete(
            AuthFlowOutcome.Error(
                "Google Sign-In client ID (default_web_client_id) is missing in this build."
            )
        )
        return
    }

    val signInOption = GetSignInWithGoogleOption.Builder(webClientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()

    scope.launch {
        try {
            val activity = context as? Activity
            if (activity == null) {
                onComplete(AuthFlowOutcome.Error("Unable to open Google account selector from non-Activity context."))
                return@launch
            }
            val result = credentialManager.getCredential(activity, request)
            val credential = result.credential
            if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleCred = GoogleIdTokenCredential.createFrom(credential.data)
                SwiftAuthDiagnostics.record(
                    stage = AuthDiagStage.GOOGLE_CREDENTIAL,
                    success = true,
                    detail = "CredentialManager returned Google ID token; authenticating with Firebase Auth"
                )
                val outcome = authManager.completeGoogleIdTokenSignIn(
                    idToken = googleCred.idToken,
                    displayNameHint = googleCred.displayName ?: googleCred.id.substringBefore("@")
                )
                onComplete(outcome)
            } else {
                SwiftAuthDiagnostics.record(
                    stage = AuthDiagStage.GOOGLE_CREDENTIAL,
                    success = false,
                    errorCategory = "UNEXPECTED_CREDENTIAL",
                    detail = "Credential type=${credential.type}"
                )
                onComplete(AuthFlowOutcome.Error("Unexpected credential type returned by Google."))
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w("AuthComponents", "Google Sign-In cancelled by user", e)
            SwiftAuthDiagnostics.record(
                stage = AuthDiagStage.GOOGLE_CREDENTIAL,
                success = false,
                errorCategory = "USER_CANCELLED",
                detail = "User cancelled Google CredentialManager sheet"
            )
            onComplete(null)
        } catch (e: NoCredentialException) {
            Log.w("AuthComponents", "No Google credentials found on device", e)
            SwiftAuthDiagnostics.record(
                stage = AuthDiagStage.GOOGLE_CREDENTIAL,
                success = false,
                errorCategory = "NO_CREDENTIAL",
                detail = e.message ?: "No Google account available"
            )
            onComplete(
                AuthFlowOutcome.Error(
                    "No Google account is signed in on this device. Add a Google account in Android Settings and try again."
                )
            )
        } catch (e: GetCredentialException) {
            Log.e("AuthComponents", "Google CredentialManager failed", e)
            SwiftAuthDiagnostics.record(
                stage = AuthDiagStage.GOOGLE_CREDENTIAL,
                success = false,
                errorCategory = e.javaClass.simpleName,
                detail = e.message ?: "Google credential request failed"
            )
            onComplete(
                AuthFlowOutcome.Error(
                    "Google Sign-In failed: ${e.message ?: "Try again in a moment."}"
                )
            )
        } catch (e: Exception) {
            Log.e("AuthComponents", "Unexpected error during Google Sign-In", e)
            SwiftAuthDiagnostics.record(
                stage = AuthDiagStage.GOOGLE_CREDENTIAL,
                success = false,
                errorCategory = e.javaClass.simpleName,
                detail = e.message ?: "Unexpected Google Sign-In failure"
            )
            onComplete(
                AuthFlowOutcome.Error(
                    "Google Sign-In error: ${e.message ?: "Please try again."}"
                )
            )
        }
    }
}

fun clearGoogleCredentialState(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    onComplete: () -> Unit = {}
) {
    scope.launch {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (_: Exception) {
            } finally {
                onComplete()
            }
        }
    }
}
