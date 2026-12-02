package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.auth.AuthFlowOutcome
import com.example.data.security.SecureScreenGuard
import com.example.data.security.SwiftRuntimeIntegrity
import com.example.ui.SwiftMainViewModel
import com.example.ui.components.clearGoogleCredentialState
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountPrivacySecurityScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    SecureScreenGuard(enabled = true)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val privacy by viewModel.privacySettings.collectAsState()
    val profile by viewModel.swiftProfile.collectAsState()
    val credentialManager = remember { androidx.credentials.CredentialManager.create(context) }
    val securityPosture = remember(context) { SwiftRuntimeIntegrity.inspect(context) }

    var showDeleteDialog by remember { mutableStateOf(false) }
    var deleteConfirmText by remember { mutableStateOf("") }
    var deleteError by remember { mutableStateOf<String?>(null) }
    var isDeleting by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Privacy, Security & Data", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
                .testTag("privacy_security_screen")
        ) {
            Text("Profile Visibility", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("private", "friends", "public").forEach { vis ->
                    FilterChip(
                        selected = privacy.profileVisibility == vis,
                        onClick = {
                            scope.launch {
                                viewModel.cloudSyncManager.savePrivacyAndVoicePreferences(
                                    privacy = privacy.copy(profileVisibility = vis)
                                )
                            }
                        },
                        label = { Text(vis.replaceFirstChar { it.uppercase() }) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            PrivacyToggleRow(
                title = "Show Account Statistics",
                subtitle = "Display usage counts and daily progress on profile",
                checked = privacy.showStats,
                onCheckedChange = { v ->
                    scope.launch { viewModel.cloudSyncManager.savePrivacyAndVoicePreferences(privacy = privacy.copy(showStats = v)) }
                }
            )
            PrivacyToggleRow(
                title = "Show Bio",
                subtitle = "Display personal bio on profile overview",
                checked = privacy.showBio,
                onCheckedChange = { v ->
                    scope.launch { viewModel.cloudSyncManager.savePrivacyAndVoicePreferences(privacy = privacy.copy(showBio = v)) }
                }
            )
            PrivacyToggleRow(
                title = "Cloud Chat History Backup",
                subtitle = "Back up assistant threads across devices (turn off to keep chats device-only)",
                checked = privacy.chatHistoryCloudSync,
                onCheckedChange = { v ->
                    scope.launch { viewModel.cloudSyncManager.savePrivacyAndVoicePreferences(privacy = privacy.copy(chatHistoryCloudSync = v)) }
                }
            )
            PrivacyToggleRow(
                title = "Long-Term Memory Sync",
                subtitle = "Save learned facts and user preferences",
                checked = privacy.saveLongTermMemory,
                onCheckedChange = { v ->
                    scope.launch { viewModel.cloudSyncManager.savePrivacyAndVoicePreferences(privacy = privacy.copy(saveLongTermMemory = v)) }
                }
            )
            PrivacyToggleRow(
                title = "Diagnostics Telemetry",
                subtitle = "Allow opt-in performance diagnostics logs",
                checked = privacy.allowDiagnostics,
                onCheckedChange = { v ->
                    scope.launch { viewModel.cloudSyncManager.savePrivacyAndVoicePreferences(privacy = privacy.copy(allowDiagnostics = v)) }
                }
            )

            Spacer(modifier = Modifier.height(20.dp))
            Text("Account Security", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(modifier = Modifier.height(10.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(14.dp))
                    .padding(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Icon(
                        imageVector = Icons.Default.VerifiedUser,
                        contentDescription = "Google Verified Identity",
                        tint = Color(0xFF22C55E),
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Google Sign-In Protected",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = profile?.email?.takeIf { it.isNotBlank() }?.let { "Verified email: $it" }
                                ?: "Authenticated via Firebase Auth & Credential Manager",
                            fontSize = 11.sp,
                            color = Color.Gray
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(BorderStroke(1.dp, Color(0xFF22C55E).copy(alpha = 0.45f)), RoundedCornerShape(14.dp))
                    .padding(14.dp)
                    .testTag("device_security_posture_card")
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Device & Database Hardening",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.5.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            securityPosture.summaryScoreLabel,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF22C55E)
                        )
                    }
                    SecurityCheckLine(
                        "Encrypted Key Vault (AES-256-GCM)",
                        securityPosture.encryptedKeyVaultActive
                    )
                    SecurityCheckLine(
                        "Cloud Auto-Backup Disabled (Anti-Extract)",
                        securityPosture.backupDisabled
                    )
                    SecurityCheckLine(
                        "HTTPS-Only Network Security Config",
                        securityPosture.cleartextBlocked
                    )
                    SecurityCheckLine(
                        "Screen Capture Shield (FLAG_SECURE Active)",
                        true
                    )
                    SecurityCheckLine(
                        if (securityPosture.releaseHardeningActive) "R8 Obfuscation Active" else "Release R8 Ready (Debug Build)",
                        securityPosture.releaseHardeningActive
                    )
                    Text(
                        "Signing SHA-256: ${securityPosture.apkSigningDigestPrefix} · Firestore UID-Scoped Rules",
                        fontSize = 10.sp,
                        color = Color.Gray
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
            Text("Account Data & Deletion", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(modifier = Modifier.height(10.dp))

            OutlinedButton(
                onClick = {
                    val uid = viewModel.authManager.getActiveSession()?.userId ?: return@OutlinedButton
                    scope.launch {
                        val json = viewModel.cloudSyncManager.exportUserDataJson(uid)
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("SWIFT Account Export", json))
                        viewModel.showNotification("Account JSON export copied to clipboard")
                    }
                },
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("export_account_data_button")
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Export Account Data (JSON)")
            }

            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = { deleteConfirmText = ""; deleteError = null; showDeleteDialog = true },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626), contentColor = Color.White),
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("delete_account_button")
            ) {
                Icon(Icons.Default.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Delete Account Permanently", fontWeight = FontWeight.Bold)
            }
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { if (!isDeleting) showDeleteDialog = false },
            title = { Text("Delete Account Permanently", color = Color(0xFFEF4444), fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(
                        "This permanently erases your Firebase Auth user, Cloud Firestore profile, @username claim, stats, conversations, memories, connected accounts, avatars, and local cache. Type DELETE to confirm.",
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = deleteConfirmText,
                        onValueChange = { deleteConfirmText = it; deleteError = null },
                        label = { Text("Type DELETE") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("confirm_delete_input")
                    )
                    if (deleteError != null) Text(deleteError.orEmpty(), color = Color(0xFFEF4444), fontSize = 12.sp)
                }
            },
            confirmButton = {
                Button(
                    enabled = !isDeleting && deleteConfirmText.trim() == "DELETE",
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                    onClick = {
                        isDeleting = true
                        scope.launch {
                            when (val res = viewModel.authManager.permanentlyDeleteAccount()) {
                                is AuthFlowOutcome.MessageSuccess -> {
                                    clearGoogleCredentialState(credentialManager, scope) {
                                        isDeleting = false
                                        showDeleteDialog = false
                                        viewModel.completeAccountDeletionCleanup()
                                        viewModel.showNotification(res.message)
                                    }
                                }
                                is AuthFlowOutcome.Error -> {
                                    isDeleting = false
                                    deleteError = res.message
                                }
                                else -> isDeleting = false
                            }
                        }
                    }
                ) { Text(if (isDeleting) "Deleting..." else "Delete Forever") }
            },
            dismissButton = { TextButton(enabled = !isDeleting, onClick = { showDeleteDialog = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun PrivacyToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(14.dp))
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                Text(subtitle, fontSize = 11.sp, color = Color.Gray)
            }
            Spacer(modifier = Modifier.width(8.dp))
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

@Composable
private fun SecurityCheckLine(label: String, passed: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = if (passed) "ACTIVE" else "DEBUG BUILD",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = if (passed) Color(0xFF22C55E) else Color(0xFFF59E0B)
        )
    }
}
