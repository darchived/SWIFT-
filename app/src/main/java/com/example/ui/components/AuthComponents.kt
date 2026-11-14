package com.example.ui.components

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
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
import androidx.credentials.exceptions.NoCredentialException
import com.example.data.auth.AuthFlowOutcome
import com.example.data.auth.SwiftAuthManager
import com.example.data.supabase.SupabaseConfigProvider
import com.example.ui.theme.btnBounce
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.UUID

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
            startRealGoogleSignIn(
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
                    text = "Continue with Google",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.Black
                )
            }
        }
    }
}

private fun startRealGoogleSignIn(
    context: Context,
    credentialManager: CredentialManager,
    authManager: SwiftAuthManager,
    scope: CoroutineScope,
    onComplete: (AuthFlowOutcome?) -> Unit
) {
    if (!authManager.isBackendConfigured()) {
        onComplete(
            AuthFlowOutcome.Error(
                "Supabase is not configured. Add SUPABASE_URL and SUPABASE_ANON_KEY first."
            )
        )
        return
    }

    val cfg = SupabaseConfigProvider.load(context)
    val webClientId = cfg.googleWebClientId
    if (webClientId.isBlank()) {
        // Fall back to official browser PKCE Google OAuth through Supabase if Google Web Client ID isn't bundled
        launchBrowserGoogleOAuth(context, authManager, onComplete)
        return
    }

    val rawNonce = UUID.randomUUID().toString()
    val hashedNonce = MessageDigest.getInstance("SHA-256")
        .digest(rawNonce.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = webClientId)
        .setNonce(hashedNonce)
        .build()
    val request = GetCredentialRequest.Builder().addCredentialOption(signInOption).build()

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
                val outcome = authManager.completeGoogleIdTokenSignIn(
                    idToken = googleCred.idToken,
                    rawNonce = rawNonce,
                    displayNameHint = googleCred.displayName ?: googleCred.id.substringBefore("@")
                )
                onComplete(outcome)
            } else {
                onComplete(AuthFlowOutcome.Error("Unexpected credential type returned by Google."))
            }
        } catch (_: GetCredentialCancellationException) {
            onComplete(null)
        } catch (_: NoCredentialException) {
            launchBrowserGoogleOAuth(context, authManager, onComplete)
        } catch (e: Exception) {
            Log.w("AuthComponents", "CredentialManager fallback to Supabase Google OAuth PKCE: ${e.message}")
            launchBrowserGoogleOAuth(context, authManager, onComplete)
        }
    }
}

private fun launchBrowserGoogleOAuth(
    context: Context,
    authManager: SwiftAuthManager,
    onComplete: (AuthFlowOutcome?) -> Unit
) {
    val oauthUrl = authManager.buildGoogleOAuthPkceUrl()
    if (oauthUrl.isNullOrBlank()) {
        onComplete(AuthFlowOutcome.Error("Supabase OAuth URL could not be constructed."))
        return
    }
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(oauthUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        onComplete(null)
    } catch (e: Exception) {
        onComplete(AuthFlowOutcome.Error("Unable to open browser for Google OAuth: ${e.message}"))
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
