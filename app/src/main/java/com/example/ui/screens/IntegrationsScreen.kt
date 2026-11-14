package com.example.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.ConnectionStatus
import com.example.data.model.SwiftConnectedAccount
import com.example.ui.SwiftMainViewModel
import com.example.ui.theme.SwiftBlack
import com.example.ui.theme.SwiftDarkBorder
import com.example.ui.theme.SwiftDarkSurface
import com.example.ui.theme.SwiftLightBg
import com.example.ui.theme.SwiftLightBorder
import com.example.ui.theme.SwiftLightSurface
import com.example.ui.theme.SwiftTextGrey
import com.example.ui.theme.btnBounce
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IntegrationsScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark by viewModel.isDarkTheme.collectAsState()
    val connections by viewModel.connectedAccounts.collectAsState()

    val bgColor = if (isDark) SwiftBlack else SwiftLightBg
    val cardBg = if (isDark) SwiftDarkSurface else SwiftLightSurface
    val cardBorder = if (isDark) SwiftDarkBorder else SwiftLightBorder
    val textPrimary = if (isDark) Color.White else Color(0xFF0F172A)
    val textSecondary = if (isDark) SwiftTextGrey else Color(0xFF64748B)

    var showElevenLabsDialog by remember { mutableStateOf(false) }
    var elevenLabsKeyInput by remember { mutableStateOf("") }
    var elevenLabsStatusMsg by remember { mutableStateOf<String?>(null) }
    var isVerifyingKey by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Connected Accounts", fontWeight = FontWeight.Bold, color = textPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("integrations_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = textPrimary)
                    }
                },
                actions = {
                    IconButton(onClick = {
                        val uid = viewModel.authManager.getActiveSession()?.userId ?: return@IconButton
                        scope.launch {
                            viewModel.connectionsManager.refreshConnections(uid)
                            viewModel.showNotification("Connections refreshed")
                        }
                    }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh connections", tint = textPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = bgColor)
            )
        },
        containerColor = bgColor
    ) { padding ->
        LazyColumn(
            contentPadding = padding,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp, vertical = 8.dp)
                .testTag("connected_accounts_screen")
        ) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(cardBg)
                        .border(BorderStroke(1.dp, cardBorder), RoundedCornerShape(16.dp))
                        .padding(16.dp)
                ) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CloudDone, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(22.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Official OAuth & Verified API Links", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = textPrimary)
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "SWIFT only connects external services via official provider OAuth flows or verified API tokens. Third-party passwords are never requested.",
                            fontSize = 12.sp,
                            color = textSecondary
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }

            items(connections, key = { it.provider }) { conn ->
                ConnectionCard(
                    conn = conn,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    onConnectClick = {
                        val uid = viewModel.authManager.getActiveSession()?.userId
                        if (uid == null) {
                            viewModel.showNotification("Sign in to connect external accounts.")
                            return@ConnectionCard
                        }
                        if (conn.provider == "elevenlabs") {
                            elevenLabsKeyInput = ""
                            elevenLabsStatusMsg = null
                            showElevenLabsDialog = true
                        } else if (!viewModel.authManager.isBackendConfigured()) {
                            viewModel.showNotification("Configure Supabase URL & Anon Key first for OAuth.")
                        } else {
                            val oauthKey = conn.oauthProviderKey ?: conn.provider
                            val url = viewModel.authManager.buildConnectedProviderOAuthUrl(
                                provider = oauthKey,
                                scopes = conn.scopes.joinToString(" ").ifBlank { null }
                            )
                            if (url != null) {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                )
                            } else {
                                viewModel.showNotification("${conn.title} OAuth provider needs dashboard setup in Supabase.")
                            }
                        }
                    },
                    onDisconnectClick = {
                        val uid = viewModel.authManager.getActiveSession()?.userId ?: return@ConnectionCard
                        scope.launch {
                            viewModel.connectionsManager.disconnectProvider(uid, conn.provider)
                            viewModel.showNotification("${conn.title} disconnected")
                        }
                    }
                )
            }
        }
    }

    if (showElevenLabsDialog) {
        AlertDialog(
            onDismissRequest = { showElevenLabsDialog = false },
            title = { Text("Verify ElevenLabs API Key") },
            text = {
                Column {
                    Text("Your key is verified live against ElevenLabs and encrypted in Android Keystore.", fontSize = 12.sp, color = Color.Gray)
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = elevenLabsKeyInput,
                        onValueChange = { elevenLabsKeyInput = it; elevenLabsStatusMsg = null },
                        label = { Text("xi-api-key") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (elevenLabsStatusMsg != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(elevenLabsStatusMsg.orEmpty(), fontSize = 12.sp, color = Color(0xFFEF4444))
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !isVerifyingKey,
                    onClick = {
                        val uid = viewModel.authManager.getActiveSession()?.userId ?: return@Button
                        isVerifyingKey = true
                        scope.launch {
                            val res = viewModel.connectionsManager.connectElevenLabsKey(uid, elevenLabsKeyInput)
                            isVerifyingKey = false
                            res.onSuccess { msg ->
                                showElevenLabsDialog = false
                                viewModel.showNotification(msg)
                            }.onFailure { err ->
                                elevenLabsStatusMsg = err.message
                            }
                        }
                    }
                ) { Text(if (isVerifyingKey) "Verifying..." else "Verify & Connect") }
            },
            dismissButton = { TextButton(onClick = { showElevenLabsDialog = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ConnectionCard(
    conn: SwiftConnectedAccount,
    cardBg: Color,
    cardBorder: Color,
    textPrimary: Color,
    textSecondary: Color,
    onConnectClick: () -> Unit,
    onDisconnectClick: () -> Unit
) {
    val isConnected = conn.status == ConnectionStatus.CONNECTED
    val badgeColor = when (conn.status) {
        ConnectionStatus.CONNECTED -> Color(0xFF22C55E)
        ConnectionStatus.REAUTH_REQUIRED -> Color(0xFFF59E0B)
        else -> Color(0xFF64748B)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(cardBg)
            .border(BorderStroke(1.dp, cardBorder), RoundedCornerShape(14.dp))
            .padding(16.dp)
    ) {
        Column {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(conn.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = textPrimary)
                    if (!conn.accountName.isNullOrBlank()) {
                        Text(conn.accountName + (conn.accountEmail?.let { " ($it)" } ?: ""), fontSize = 12.sp, color = Color(0xFF38BDF8))
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(badgeColor.copy(alpha = 0.18f))
                        .border(1.dp, badgeColor, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(conn.status.label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = badgeColor)
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(conn.description, fontSize = 12.sp, color = textSecondary)
            if (conn.scopes.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text("Scopes: ${conn.scopes.joinToString(", ")}", fontSize = 11.sp, color = textSecondary)
            }
            Spacer(modifier = Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onConnectClick,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f).height(40.dp).btnBounce()
                ) {
                    Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isConnected) "Re-authorize" else "Connect via OAuth", fontSize = 12.sp)
                }
                if (isConnected) {
                    OutlinedButton(
                        onClick = onDisconnectClick,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.height(40.dp)
                    ) {
                        Icon(Icons.Default.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Disconnect", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
