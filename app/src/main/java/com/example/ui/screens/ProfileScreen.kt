package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.QueryStats
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.CloudSyncStatus
import com.example.data.model.SwiftProfileCatalog
import com.example.ui.ScreenDestination
import com.example.ui.SwiftMainViewModel
import com.example.ui.theme.animPopIn
import com.example.ui.theme.btnBounce
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profile by viewModel.swiftProfile.collectAsState()
    val stats by viewModel.accountStats.collectAsState()
    val privacy by viewModel.privacySettings.collectAsState()
    val syncState by viewModel.syncState.collectAsState()
    val localAvatarVersion by viewModel.localAvatarVersion.collectAsState()
    val isDarkTheme by viewModel.isDarkTheme.collectAsState()
    val voicePrefs by viewModel.voicePreferences.collectAsState()
    val changelogUnread by viewModel.updateManager.unreadCount.collectAsState()

    var showUsernameDialog by remember { mutableStateOf(false) }
    var newUsernameInput by remember { mutableStateOf("") }
    var usernameError by remember { mutableStateOf<String?>(null) }
    var isChangingUsername by remember { mutableStateOf(false) }

    val activeProf = profile
    val cooldownDays = activeProf?.let { viewModel.cloudSyncManager.getUsernameChangeRemainingDays(it) } ?: 0
    val themeSpec = SwiftProfileCatalog.PROFILE_THEMES.firstOrNull { it.name == activeProf?.profileTheme }
        ?: SwiftProfileCatalog.PROFILE_THEMES.first()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Account & Profile",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("profile_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onBackground)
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
                .testTag("profile_screen")
        ) {
            // Section 1: Profile Overview Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(android.graphics.Color.parseColor(themeSpec.cardBgHex)))
                    .border(1.dp, Color(android.graphics.Color.parseColor(themeSpec.accentHex)).copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                    .padding(20.dp)
                    .animPopIn()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SwiftAvatarBadge(
                        profile = activeProf,
                        localAvatarVersion = localAvatarVersion,
                        sizeDp = 68
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeProf?.displayName?.ifBlank { activeProf.username } ?: "Not signed in",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        if (!activeProf?.username.isNullOrBlank()) {
                            Text(
                                text = "@${activeProf?.username}",
                                color = Color(android.graphics.Color.parseColor(themeSpec.accentHex)),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = activeProf?.email ?: "",
                                color = Color(0xFF94A3B8),
                                fontSize = 12.sp
                            )
                            if (activeProf?.emailVerified == true) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(Icons.Default.VerifiedUser, contentDescription = "Verified Email", tint = Color(0xFF22C55E), modifier = Modifier.size(14.dp))
                            }
                        }
                        if (privacy.showBio && !activeProf?.bio.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = activeProf?.bio.orEmpty(),
                                color = Color(0xFFE2E8F0),
                                fontSize = 12.sp
                            )
                        }
                    }
                    IconButton(
                        onClick = { viewModel.navigateTo(ScreenDestination.PROFILE_CUSTOMIZATION) },
                        modifier = Modifier.testTag("edit_profile_button")
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = "Customize Profile", tint = Color.White)
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Section 4: Real Statistics (All start at 0)
            if (privacy.showStats) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatCard("Commands", "${stats.commandsCount}", Modifier.weight(1f))
                    StatCard("Chats", "${stats.conversationCount}", Modifier.weight(1f))
                    StatCard("Messages", "${stats.messageCount}", Modifier.weight(1f))
                    StatCard("Days Active", "${stats.daysActive}", Modifier.weight(1f))
                }

                Spacer(modifier = Modifier.height(10.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                        .padding(14.dp)
                ) {
                    Column {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Daily Commands", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                            Text("${stats.dailyCommands} / 50", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { (stats.dailyCommands.toFloat() / 50f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = Color.DarkGray
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }

            // Section 10: Cloud Backup & Sync Status Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    .padding(14.dp)
                    .testTag("sync_status_card")
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    val syncIcon = when (syncState.status) {
                        CloudSyncStatus.SYNCED -> Icons.Default.CloudDone
                        CloudSyncStatus.SYNCING -> Icons.Default.CloudSync
                        else -> Icons.Default.CloudOff
                    }
                    val syncColor = when (syncState.status) {
                        CloudSyncStatus.SYNCED -> Color(0xFF22C55E)
                        CloudSyncStatus.SYNCING -> Color(0xFF38BDF8)
                        CloudSyncStatus.OFFLINE_CHANGES_PENDING, CloudSyncStatus.WAITING_FOR_CONNECTION -> Color(0xFFF59E0B)
                        else -> Color(0xFFEF4444)
                    }
                    Icon(syncIcon, contentDescription = null, tint = syncColor, modifier = Modifier.size(22.dp))
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Cloud Sync: ${syncState.status.label}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                        val detail = buildString {
                            if (syncState.pendingCount > 0) append("${syncState.pendingCount} pending offline change(s)")
                            else if (syncState.errorMessage != null) append(syncState.errorMessage)
                            else append("Chats, profile, voice & settings synced")
                        }
                        Text(detail, fontSize = 11.sp, color = Color.Gray)
                    }
                    IconButton(onClick = { viewModel.syncAccountNow() }, modifier = Modifier.testTag("sync_now_button")) {
                        Icon(Icons.Default.Refresh, contentDescription = "Sync Now", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                "Account Sections",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.height(8.dp))

            // Section 1B: Dedicated User Profile Screen (Display name, email & joined date)
            ProfileMenuItem(
                icon = Icons.Default.VerifiedUser,
                title = "User Profile & Joined Date",
                subtitle = "View Auth + Firestore display name, verified email & membership date",
                onClick = { viewModel.navigateTo(ScreenDestination.USER_PROFILE) }
            )

            // Section 2: Profile Customization & Avatar Studio
            ProfileMenuItem(
                icon = Icons.Default.Edit,
                title = "Edit Profile & Avatar Studio",
                subtitle = "Photo Picker cropper, built-in avatars, bio, colors, frame & theme",
                onClick = { viewModel.navigateTo(ScreenDestination.PROFILE_CUSTOMIZATION) }
            )

            // Section 3: Username Change (30-day rule)
            ProfileMenuItem(
                icon = Icons.Default.AlternateEmail,
                title = "Change Username (@${activeProf?.username ?: "username"})",
                subtitle = if (cooldownDays > 0) {
                    "Locked for $cooldownDays more day(s) (30-day limit)"
                } else {
                    "Available now · Resets account statistics to 0"
                },
                onClick = {
                    newUsernameInput = ""
                    usernameError = null
                    showUsernameDialog = true
                }
            )

            // Section 5: Voice & Language Personalization
            ProfileMenuItem(
                icon = Icons.Default.RecordVoiceOver,
                title = "Voice & Language Studio",
                subtitle = "${com.example.data.model.SwiftLanguageCatalog.findByCode(voicePrefs.languageCode).label} · ${voicePrefs.voiceName} · ElevenLabs",
                onClick = { viewModel.navigateTo(ScreenDestination.VOICE_SETTINGS) }
            )

            // Section 6: Dedicated AI Providers & Validated Model Setup
            ProfileMenuItem(
                icon = Icons.Default.Key,
                title = "AI Providers & API Key Setup",
                subtitle = "Choose ChatGPT, Gemini, Claude, Groq, OpenCode & encrypted key vault",
                onClick = { viewModel.navigateTo(ScreenDestination.AI_PROVIDER_SETUP) }
            )

            // Section 6B: Connected Accounts
            ProfileMenuItem(
                icon = Icons.Default.Link,
                title = "Connected Accounts & APIs",
                subtitle = "Google Firebase identity & ElevenLabs Voice API key",
                onClick = { viewModel.navigateTo(ScreenDestination.CONNECTED_ACCOUNTS) }
            )

            // Section 7, 8 & 11: Privacy, Security & Account Deletion
            ProfileMenuItem(
                icon = Icons.Default.Security,
                title = "Privacy, Security & Account Data",
                subtitle = "Privacy toggles, export JSON & delete account",
                onClick = { viewModel.navigateTo(ScreenDestination.PRIVACY_SECURITY) }
            )

            // Section 9: Preferences & Storage
            ProfileMenuItem(
                icon = Icons.Default.Storage,
                title = "Chat History Cloud Backup & Memory",
                subtitle = "Long-term memories, synced conversations & device storage",
                onClick = { viewModel.navigateTo(ScreenDestination.STORAGE_MEMORY) }
            )

            ProfileMenuItem(
                icon = Icons.Default.Palette,
                title = "Floating Assistant Studio",
                subtitle = "Personalize bubble, colors, outline, shape & HUD panel",
                onClick = { viewModel.navigateTo(ScreenDestination.FLOATING_STUDIO) }
            )

            ProfileMenuItem(
                icon = Icons.Default.QueryStats,
                title = "AI & Developer Diagnostics",
                subtitle = "Gemini status, latency, quotas, model switcher & mic health",
                onClick = { viewModel.navigateTo(ScreenDestination.TOOLS) }
            )

            ProfileMenuItem(
                icon = Icons.Default.SystemUpdate,
                title = "Update Center (v${com.example.BuildConfig.VERSION_NAME})",
                subtitle = "Check verified GitHub Releases & install updates",
                onClick = { viewModel.navigateTo(ScreenDestination.UPDATES) }
            )

            ProfileMenuItem(
                icon = Icons.Default.NewReleases,
                title = if (changelogUnread > 0) "Changelog Center · $changelogUnread Unread" else "Changelog Center",
                subtitle = "Full version timeline, highlights, bug fixes & release timestamps",
                onClick = { viewModel.navigateTo(ScreenDestination.CHANGELOG) }
            )

            ProfileMenuItem(
                icon = if (isDarkTheme) Icons.Default.DarkMode else Icons.Default.LightMode,
                title = "Appearance",
                subtitle = if (isDarkTheme) "Dark theme enabled" else "Light theme enabled",
                onClick = { viewModel.toggleTheme() }
            )

            ProfileMenuItem(
                icon = Icons.AutoMirrored.Filled.Logout,
                title = "Sign Out",
                subtitle = "Log out cleanly from this device",
                titleColor = Color(0xFFEF4444),
                onClick = { viewModel.logout(context) }
            )
        }
    }

    // Username Change 30-Day Rule & Stats Reset Confirmation Dialog
    if (showUsernameDialog) {
        AlertDialog(
            onDismissRequest = { showUsernameDialog = false },
            title = { Text("Change Username", fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    if (cooldownDays > 0) {
                        Text(
                            "Your username was changed recently. You can change your username once every 30 days ($cooldownDays day(s) remaining).",
                            color = Color(0xFFF59E0B),
                            fontSize = 13.sp
                        )
                    } else {
                        Text(
                            "Warning: Changing your username can only be done once every 30 days and will permanently reset all account statistics (commands, counts, activity & days active) to 0.\n\nYour chat threads, messages, long-term memories, and files will NOT be deleted.",
                            fontSize = 12.sp,
                            color = Color(0xFF94A3B8)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedTextField(
                            value = newUsernameInput,
                            onValueChange = { newUsernameInput = it; usernameError = null },
                            label = { Text("New Username (3-24 chars)") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("change_username_input")
                        )
                        if (usernameError != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(usernameError.orEmpty(), color = Color(0xFFEF4444), fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = {
                if (cooldownDays == 0) {
                    Button(
                        enabled = !isChangingUsername,
                        onClick = {
                            isChangingUsername = true
                            scope.launch {
                                val res = viewModel.cloudSyncManager.changeUsernameWithStatsReset(newUsernameInput)
                                isChangingUsername = false
                                res.onSuccess { (updated, _) ->
                                    showUsernameDialog = false
                                    viewModel.showNotification("Username updated to @${updated.username}. Stats reset to 0.")
                                }.onFailure { err ->
                                    usernameError = err.message
                                }
                            }
                        },
                        modifier = Modifier.testTag("confirm_username_change_button")
                    ) {
                        Text(if (isChangingUsername) "Updating..." else "Confirm & Reset Stats")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showUsernameDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun StatCard(title: String, value: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .padding(vertical = 12.dp, horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.height(2.dp))
            Text(title, style = MaterialTheme.typography.bodySmall, color = Color.Gray, fontSize = 10.sp)
        }
    }
}

@Composable
private fun ProfileMenuItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    titleColor: Color = Color.Unspecified,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(14.dp)
            .btnBounce()
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (titleColor != Color.Unspecified) titleColor else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (titleColor != Color.Unspecified) titleColor else MaterialTheme.colorScheme.onSurface
                )
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Color.Gray, fontSize = 11.sp)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Color.Gray)
        }
    }
}
