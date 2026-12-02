package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.auth.AuthFlowOutcome
import com.example.data.auth.BackendHealthState
import com.example.ui.SwiftMainViewModel
import com.example.ui.components.GoogleSignInButton
import com.example.ui.theme.SwiftBlack
import com.example.ui.theme.SwiftDarkBorder
import com.example.ui.theme.SwiftDarkSurface
import com.example.ui.theme.SwiftTextGrey
import com.example.ui.theme.animPopIn

@Composable
fun AuthScreen(
    viewModel: SwiftMainViewModel
) {
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showDiagnosticsDetail by remember { mutableStateOf(false) }
    var showEmailSyncInfoDialog by remember { mutableStateOf(false) }

    val backendHealth by viewModel.backendHealth.collectAsState()
    val authDiagnostics by viewModel.authDiagnostics.collectAsState()
    val externalAuthError by viewModel.authErrorBanner.collectAsState()
    val displayedError = errorMessage ?: externalAuthError

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SwiftBlack)
            .padding(horizontal = 24.dp)
            .testTag("auth_screen")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 44.dp)
        ) {
            Spacer(modifier = Modifier.height(16.dp))

            Image(
                painter = painterResource(id = R.drawable.swift_logo),
                contentDescription = "SWIFT Logo",
                modifier = Modifier
                    .size(92.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .animPopIn()
            )

            Spacer(modifier = Modifier.height(22.dp))

            Text(
                text = "Welcome to SWIFT",
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Sign in with Google to unlock real-time Cloud Firestore sync, custom @username identity, and cross-device memory.",
                fontSize = 13.sp,
                color = SwiftTextGrey,
                textAlign = TextAlign.Center,
                lineHeight = 19.sp
            )

            if (backendHealth is BackendHealthState.Unreachable || backendHealth is BackendHealthState.Misconfigured) {
                Spacer(modifier = Modifier.height(18.dp))
                val healthMsg = when (val h = backendHealth) {
                    is BackendHealthState.Unreachable -> h.message
                    is BackendHealthState.Misconfigured -> h.message
                    else -> ""
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x33F59E0B))
                        .border(1.dp, Color(0xFFF59E0B), RoundedCornerShape(12.dp))
                        .padding(12.dp)
                        .testTag("backend_health_banner")
                ) {
                    Text(
                        text = if (backendHealth is BackendHealthState.Misconfigured) {
                            "Developer Diagnostic: Firebase Configuration Missing"
                        } else {
                            "Cloud Firestore Offline"
                        },
                        color = Color(0xFFFDE68A),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = healthMsg,
                        color = Color.White,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.retryBackendInitialization() },
                            border = BorderStroke(1.dp, Color(0xFFF59E0B)),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.testTag("backend_retry_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Retry", tint = Color(0xFFFDE68A), modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Retry", color = Color(0xFFFDE68A), fontSize = 12.sp)
                        }
                        TextButton(onClick = { showDiagnosticsDetail = !showDiagnosticsDetail }) {
                            Text(
                                if (showDiagnosticsDetail) "Hide Details" else "Diagnostics",
                                color = Color(0xFF38BDF8),
                                fontSize = 12.sp
                            )
                        }
                    }
                    if (showDiagnosticsDetail) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Project: ${authDiagnostics.firebaseProjectId.ifBlank { "none" }} · DB: ${authDiagnostics.firestoreDatabaseId.ifBlank { "none" }} · Stage: ${authDiagnostics.lastStage?.label ?: "Init"}",
                            color = SwiftTextGrey,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            AnimatedVisibility(visible = displayedError != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x33EF4444))
                        .border(BorderStroke(1.dp, Color(0xFFEF4444)), RoundedCornerShape(12.dp))
                        .padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = Color(0xFFF87171),
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = displayedError.orEmpty(),
                            color = Color.White,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            // Feature highlights card
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(SwiftDarkSurface)
                    .border(BorderStroke(1.dp, SwiftDarkBorder), RoundedCornerShape(16.dp))
                    .padding(16.dp)
            ) {
                AuthHighlightRow(
                    icon = Icons.Default.CloudDone,
                    title = "Firebase Cloud Sync",
                    subtitle = "Conversations, custom avatars, voice tuning & preferences synced cleanly"
                )
                AuthHighlightRow(
                    icon = Icons.Default.AlternateEmail,
                    title = "Unique @Username & Profile",
                    subtitle = "Reserve your SWIFT handle on first sign-in with atomic conflict protection"
                )
                AuthHighlightRow(
                    icon = Icons.Default.Psychology,
                    title = "Persistent Long-Term Memory",
                    subtitle = "Your private memories stay isolated and secured under your Google UID"
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            GoogleSignInButton(
                authManager = viewModel.authManager,
                onFlowOutcome = { outcome ->
                    errorMessage = null
                    viewModel.clearAuthErrorBanner()
                    when (outcome) {
                        is AuthFlowOutcome.Error -> errorMessage = outcome.message
                        else -> viewModel.handleAuthFlowOutcome(outcome)
                    }
                }
            )

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedButton(
                onClick = { showEmailSyncInfoDialog = true },
                border = BorderStroke(1.dp, SwiftDarkBorder),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("other_email_info_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Email,
                    contentDescription = "Email login & cloud sync info",
                    tint = Color(0xFF38BDF8),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Continue with Email · Cloud Update Sync",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.VerifiedUser,
                    contentDescription = null,
                    tint = Color(0xFF22C55E),
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Cross-Update Persistence · Firebase Auth & Firestore",
                    fontSize = 11.sp,
                    color = SwiftTextGrey
                )
            }
        }
    }

    if (showEmailSyncInfoDialog) {
        AlertDialog(
            onDismissRequest = { showEmailSyncInfoDialog = false },
            title = { Text("Email Login & Cross-Update Cloud Sync", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "1. Instant Email Sign-In:\n" +
                        "Tap \"Continue with Google Email\" to choose or add any Gmail or Workspace email on your phone — zero password needed.\n\n" +
                        "2. Saved Across Every APK Update:\n" +
                        "Every SWIFT release keeps the same application ID & signing key. Your chats, last 10 voice queries, floating studio icons, and profile automatically restore from Cloud Firestore after updating.\n\n" +
                        "3. Non-Google Email Providers:\n" +
                        "Password-based Email Auth requires enabling the Email/Password provider inside Firebase Console -> Authentication -> Sign-in method.",
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                TextButton(onClick = { showEmailSyncInfoDialog = false }) {
                    Text("Got It")
                }
            }
        )
    }
}

@Composable
private fun AuthHighlightRow(
    icon: ImageVector,
    title: String,
    subtitle: String
) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color(0xFF38BDF8),
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            Text(subtitle, fontSize = 11.sp, color = SwiftTextGrey, lineHeight = 15.sp)
        }
    }
}
