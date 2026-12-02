package com.example.ui.screens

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import com.example.BuildConfig
import com.example.data.security.SwiftKeyConfigProvider
import com.example.data.security.SwiftSecureStore
import com.example.ui.ScreenDestination
import com.example.ui.SwiftMainViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateCenterScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updateState by viewModel.updateManager.updateState.collectAsState()
    val downloadProgress by viewModel.updateManager.downloadProgress.collectAsState()
    val secureStore = remember(context) { SwiftSecureStore(context) }

    var repoSlug by remember { mutableStateOf(SwiftKeyConfigProvider.getGitHubReleasesRepo(secureStore)) }
    var isChecking by remember { mutableStateOf(false) }
    var showUpdateModal by remember { mutableStateOf(false) }
    var showOutdatedWarning by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SWIFT Update Center", fontWeight = FontWeight.Bold, fontSize = 18.sp) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("updates_back_button")) {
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
                .testTag("update_center_screen"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF141821))
                    .border(1.dp, Color(0xFF2B3548), RoundedCornerShape(18.dp))
                    .padding(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(28.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("Installed Build", fontSize = 11.sp, color = Color(0xFF94A3B8))
                            Text(
                                "SWIFT v${BuildConfig.VERSION_NAME} (Code ${BuildConfig.VERSION_CODE})",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }

                    val rel = updateState.latestRelease
                    Text(
                        when {
                            updateState.updateAvailable && rel != null -> "A NEW SWIFT UPDATE IS AVAILABLE! (${rel.versionName} · ${rel.releaseDisplayDate})"
                            !updateState.errorMessage.isNullOrBlank() -> updateState.errorMessage.orEmpty()
                            else -> "Tap 'Check for Updates' to query verified GitHub Releases metadata."
                        },
                        fontSize = 12.5.sp,
                        color = if (updateState.updateAvailable) Color(0xFF4ADE80) else Color(0xFFCBD5E1)
                    )

                    if (downloadProgress != null) {
                        LinearProgressIndicator(
                            progress = { (downloadProgress ?: 0) / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !isChecking,
                            onClick = {
                                isChecking = true
                                scope.launch {
                                    val res = viewModel.updateManager.checkForUpdates()
                                    isChecking = false
                                    if (res.updateAvailable) {
                                        showUpdateModal = true
                                    } else {
                                        viewModel.showNotification(res.errorMessage ?: "Up to date on v${res.currentVersion}")
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("check_updates_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (isChecking) "Checking..." else "Check for Updates", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = { viewModel.navigateTo(ScreenDestination.CHANGELOG) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Changelog Center", fontSize = 12.sp)
                        }
                    }
                }
            }

            OutlinedTextField(
                value = repoSlug,
                onValueChange = { repoSlug = it },
                label = { Text("GitHub Releases Repo (owner/repo)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(
                onClick = {
                    SwiftKeyConfigProvider.saveGitHubReleasesRepo(secureStore, repoSlug)
                    viewModel.showNotification("Saved release feed repository")
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Save Release Channel Repository")
            }
        }
    }

    val latest = updateState.latestRelease
    if (showUpdateModal && updateState.updateAvailable && latest != null) {
        AlertDialog(
            onDismissRequest = {
                showUpdateModal = false
                showOutdatedWarning = true
            },
            title = {
                Text(
                    "A NEW SWIFT UPDATE IS AVAILABLE!",
                    fontWeight = FontWeight.Black,
                    fontSize = 15.sp,
                    color = Color(0xFF38BDF8)
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${latest.title} (${latest.versionName})", fontWeight = FontWeight.Bold, color = Color.White)
                    Text(latest.releaseDisplayDate, fontSize = 11.sp, color = Color(0xFF94A3B8))
                    Spacer(modifier = Modifier.height(4.dp))
                    latest.summaryBullets.forEach { bullet ->
                        Text("• $bullet", fontSize = 12.sp, color = Color(0xFFE2E8F0))
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showUpdateModal = false
                        scope.launch {
                            val res = viewModel.updateManager.downloadAndLaunchApkInstall(latest)
                            res.onFailure { err ->
                                viewModel.showNotification(err.message ?: "Unable to download update APK")
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                    modifier = Modifier.testTag("update_now_button")
                ) {
                    Text("Update Now", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showUpdateModal = false
                        showOutdatedWarning = true
                    },
                    modifier = Modifier.testTag("close_update_modal_button")
                ) {
                    Text("Close")
                }
            }
        )
    }

    if (showOutdatedWarning) {
        AlertDialog(
            onDismissRequest = { showOutdatedWarning = false },
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFF59E0B)) },
            title = { Text("Staying on Outdated Version") },
            text = {
                Text(
                    "You are continuing on SWIFT v${BuildConfig.VERSION_NAME}. Some cross-device security patches, fixes, and features in newer releases may not be active until you update.",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(onClick = { showOutdatedWarning = false }) { Text("Understood") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangelogCenterScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val entries by viewModel.updateManager.changelog.collectAsState()
    val unreadCount by viewModel.updateManager.unreadCount.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Changelog Center", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("$unreadCount unread release(s)", fontSize = 11.sp, color = Color(0xFF38BDF8))
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("changelog_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (unreadCount > 0) {
                        TextButton(onClick = {
                            scope.launch {
                                entries.filter { it.isUnread }.forEach { viewModel.updateManager.markVersionRead(it.version) }
                            }
                        }) {
                            Text("Mark All Read", fontSize = 12.sp, color = Color(0xFF38BDF8))
                        }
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
                .testTag("changelog_center_screen"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            entries.forEach { entry ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF151821))
                        .border(
                            1.dp,
                            if (entry.isUnread) Color(0xFF38BDF8) else Color(0xFF283040),
                            RoundedCornerShape(16.dp)
                        )
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.NewReleases, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text("v${entry.version} · ${entry.title}", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color.White)
                                Text(entry.releaseTimestampLabel, fontSize = 11.sp, color = Color(0xFF94A3B8))
                            }
                        }
                        if (entry.isUnread) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF38BDF8))
                            )
                        }
                    }

                    Text("What's New", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF4ADE80))
                    entry.highlights.forEach { h ->
                        Text("• $h", fontSize = 12.sp, color = Color(0xFFE2E8F0))
                    }

                    if (entry.fixes.isNotEmpty()) {
                        Text("Fixes & Improvements", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF59E0B))
                        entry.fixes.forEach { f ->
                            Text("• $f", fontSize = 12.sp, color = Color(0xFFCBD5E1))
                        }
                    }

                    if (entry.isUnread) {
                        OutlinedButton(
                            onClick = { scope.launch { viewModel.updateManager.markVersionRead(entry.version) } },
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Mark v${entry.version} as Read", fontSize = 11.5.sp)
                        }
                    }
                }
            }
        }
    }
}
