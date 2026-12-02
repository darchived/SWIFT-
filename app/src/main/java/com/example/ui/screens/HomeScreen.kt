package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material.icons.filled.Widgets
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.filled.Shield
import com.example.system.AppIntegrationManager
import androidx.compose.ui.platform.LocalContext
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
import com.example.ui.ScreenDestination
import com.example.ui.SwiftMainViewModel
import com.example.ui.theme.SwiftBlack
import com.example.ui.theme.SwiftDarkBorder
import com.example.ui.theme.SwiftDarkSurface
import com.example.ui.theme.SwiftDarkSurfaceVariant
import com.example.ui.theme.SwiftGreen
import com.example.ui.theme.SwiftLightBg
import com.example.ui.theme.SwiftLightBorder
import com.example.ui.theme.SwiftLightSurface
import com.example.ui.theme.SwiftLightText
import com.example.ui.theme.SwiftLightTextGrey
import com.example.ui.theme.SwiftTextGrey
import com.example.data.model.CloudSyncStatus
import com.example.ui.components.RecentVoiceQueriesCard
import com.example.ui.theme.animPopIn
import com.example.ui.theme.btnBounce
import com.example.ui.theme.syncPulse

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: SwiftMainViewModel,
    onOpenDrawer: () -> Unit
) {
    val context = LocalContext.current
    val isDark by viewModel.isDarkTheme.collectAsState()
    val swiftProfile by viewModel.swiftProfile.collectAsState()
    val localAvatarVersion by viewModel.localAvatarVersion.collectAsState()
    val isOverlayOn by viewModel.isOverlayRunning.collectAsState()
    val isSwiftPowerOn by viewModel.isSwiftPowerOn.collectAsState()
    val syncState by viewModel.syncState.collectAsState()
    val voiceQueriesState by viewModel.voiceQueriesState.collectAsState()
    val isCloudSyncing = syncState.status == CloudSyncStatus.SYNCING
    val statusGreen = Color(0xFF22C55E)
    val statusRed = Color(0xFFEF4444)
    val powerIndicatorColor by animateColorAsState(
        targetValue = if (isSwiftPowerOn) statusGreen else statusRed,
        animationSpec = tween(durationMillis = 250),
        label = "swiftPowerColor"
    )
    var hasOverlayPermission by remember { mutableStateOf(android.provider.Settings.canDrawOverlays(context)) }
    var hasAllFilesAccess by remember { mutableStateOf(viewModel.hasAllFilesAccess(context)) }
    var hasNotifAccess by remember { mutableStateOf(com.example.system.SwiftNotificationListenerService.isEnabled(context)) }
    var hasA11yAccess by remember { mutableStateOf(com.example.system.SwiftAccessibilityService.isEnabled(context)) }

    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        hasOverlayPermission = android.provider.Settings.canDrawOverlays(context)
        hasAllFilesAccess = viewModel.hasAllFilesAccess(context)
        hasNotifAccess = com.example.system.SwiftNotificationListenerService.isEnabled(context)
        hasA11yAccess = com.example.system.SwiftAccessibilityService.isEnabled(context)
        onPauseOrDispose { }
    }

    val scrollState = rememberScrollState()
    var consoleInput by remember { mutableStateOf("") }
    var attachedUri by remember { mutableStateOf<Uri?>(null) }
    var attachedName by remember { mutableStateOf<String?>(null) }
    var showAttachmentMenu by remember { mutableStateOf(false) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            attachedUri = uri
            attachedName = "image_${System.currentTimeMillis() % 10000}.jpg"
            viewModel.showNotification("Image attached: $attachedName")
        }
        showAttachmentMenu = false
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            attachedUri = uri
            attachedName = uri.lastPathSegment ?: "document.pdf"
            viewModel.showNotification("Document attached: $attachedName")
        }
        showAttachmentMenu = false
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results.count { it.value }
        viewModel.showNotification("$granted permissions updated")
        if (results[android.Manifest.permission.RECORD_AUDIO] == true) {
            viewModel.ensureInAppWakeWordIfAllowed()
        }
    }

    val hasMic = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
    val hasCam = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED

    val wallpaperPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val bitmap = com.example.system.SwiftFileManager.loadBitmapFromUri(context, uri)
            if (bitmap != null) {
                viewModel.applyWallpaper(bitmap)
            } else {
                viewModel.showNotification("Unable to load wallpaper image")
            }
        }
    }

    val bgColor = if (isDark) SwiftBlack else SwiftLightBg
    val cardBg = if (isDark) SwiftDarkSurface else SwiftLightSurface
    val cardBorder = if (isDark) SwiftDarkBorder else SwiftLightBorder
    val textPrimary = if (isDark) Color.White else SwiftLightText
    val textSecondary = if (isDark) SwiftTextGrey else SwiftLightTextGrey

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .testTag("home_screen")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            // Permission Prompt Banner if mic or camera missing
            if (!hasMic || !hasCam) {
                androidx.compose.material3.Card(
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = Color(0xFF1E293B)
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Permissions required",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = Color.White
                            )
                            Text(
                                "Enable Microphone & Camera for voice and vision AI",
                                fontSize = 11.sp,
                                color = Color(0xFF94A3B8)
                            )
                        }
                        Button(
                            onClick = {
                                val perms = mutableListOf(
                                    android.Manifest.permission.RECORD_AUDIO,
                                    android.Manifest.permission.CAMERA,
                                    android.Manifest.permission.ACCESS_FINE_LOCATION
                                )
                                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                                    perms.add(android.Manifest.permission.POST_NOTIFICATIONS)
                                }
                                permissionLauncher.launch(perms.toTypedArray())
                            },
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            modifier = Modifier.btnBounce()
                        ) {
                            Text("Grant", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Top Navigation Bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp)
            ) {
                // Hamburger menu
                IconButton(
                    onClick = onOpenDrawer,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .btnBounce()
                        .testTag("home_hamburger_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Menu,
                        contentDescription = "Menu",
                        tint = textPrimary
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Voice search capsule
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(cardBg)
                        .border(BorderStroke(1.dp, cardBorder), RoundedCornerShape(22.dp))
                        .clickable { viewModel.navigateTo(ScreenDestination.ASSISTANT) }
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Default.Mic,
                            contentDescription = "Voice search",
                            tint = textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isSwiftPowerOn) "Say \"Swift\" or \"Swifty\"..." else "SWIFT is Off · Tap logo to turn On",
                            fontSize = 13.sp,
                            color = textSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        // Green/Red power indicator dot
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(powerIndicatorColor)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Profile avatar shortcut
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable { viewModel.navigateTo(ScreenDestination.PROFILE) }
                        .btnBounce()
                        .testTag("home_profile_avatar_button")
                ) {
                    SwiftAvatarBadge(
                        profile = swiftProfile,
                        localAvatarVersion = localAvatarVersion,
                        sizeDp = 36
                    )
                }

                // Settings icon
                IconButton(
                    onClick = { viewModel.navigateTo(ScreenDestination.SETTINGS) },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .btnBounce()
                        .testTag("home_settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = "Settings",
                        tint = textPrimary
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Main Branding Section — Tap Logo to Turn SWIFT On / Off
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .animPopIn()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(110.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(102.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(powerIndicatorColor.copy(alpha = 0.14f))
                            .border(BorderStroke(3.dp, powerIndicatorColor), RoundedCornerShape(24.dp))
                            .clickable { viewModel.toggleSwiftPower(context) }
                            .padding(6.dp)
                            .testTag("swift_logo_power_toggle")
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.swift_logo),
                            contentDescription = if (isSwiftPowerOn) "SWIFT is ON. Tap logo to turn OFF" else "SWIFT is OFF. Tap logo to turn ON",
                            modifier = Modifier
                                .size(86.dp)
                                .clip(RoundedCornerShape(18.dp))
                        )
                    }

                    // Crisp Green (ON) / Red (OFF) Mark Badge
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 2.dp, y = (-2).dp)
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(bgColor)
                            .padding(2.5.dp)
                            .clip(CircleShape)
                            .background(powerIndicatorColor)
                            .testTag("swift_logo_power_mark")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PowerSettingsNew,
                            contentDescription = if (isSwiftPowerOn) "On" else "Off",
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "SWIFT",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 4.sp,
                    color = textPrimary
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "SMARTER. FASTER. ALWAYS WITH YOU.",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp,
                    color = textSecondary,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Active Status Pill
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(powerIndicatorColor.copy(alpha = 0.14f))
                        .border(BorderStroke(1.dp, powerIndicatorColor.copy(alpha = 0.7f)), RoundedCornerShape(50))
                        .clickable { viewModel.toggleSwiftPower(context) }
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                        .testTag("swift_power_status_pill")
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(powerIndicatorColor)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isSwiftPowerOn) "SWIFT IS ON · LISTENING" else "SWIFT IS OFF · PAUSED",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = powerIndicatorColor
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Clear Visual Color Guide for User
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(cardBg)
                        .border(BorderStroke(1.dp, cardBorder), RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("swift_power_guide")
                ) {
                    Text(
                        text = "Tap the SWIFT logo above anytime to turn On or Off",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = textPrimary,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(statusGreen)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Green = On (Active)",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = textSecondary
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(statusRed)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Red = Off (Muted)",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = textSecondary
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // "Swift is ready" Assistant Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardBg)
                    .border(BorderStroke(1.dp, cardBorder), RoundedCornerShape(16.dp))
                    .btnBounce { viewModel.navigateTo(ScreenDestination.ASSISTANT) }
                    .padding(16.dp)
                    .animPopIn(delayMillis = 60)
                    .testTag("swift_is_ready_card")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    com.example.ui.theme.LivingAssistantAvatar(
                        state = "IDLE",
                        size = 38.dp
                    )

                    Spacer(modifier = Modifier.width(14.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Swift is ready",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = textPrimary
                        )
                        Text(
                            text = "Tap to start the assistant",
                            fontSize = 13.sp,
                            color = textSecondary
                        )
                    }

                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Start",
                        tint = textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Floating Assistant Everywhere & Files Controls Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardBg)
                    .border(BorderStroke(1.dp, cardBorder), RoundedCornerShape(16.dp))
                    .padding(16.dp)
                    .animPopIn(delayMillis = 80)
                    .testTag("system_assistant_hub_card")
            ) {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(42.dp)
                                    .syncPulse(isCloudSyncing)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (hasOverlayPermission && isOverlayOn) statusGreen else statusRed.copy(alpha = 0.22f))
                            ) {
                                Icon(
                                    imageVector = Icons.Default.TouchApp,
                                    contentDescription = "Floating Assistant",
                                    tint = if (hasOverlayPermission && isOverlayOn) Color.White else statusRed,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "Floating Assistant (Over Any App)",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = textPrimary
                                )
                                Text(
                                    text = if (isCloudSyncing)
                                        "↻ Syncing cloud data..."
                                    else if (!hasOverlayPermission)
                                        "⚠️ Permission needed: Turn ON 'Display over other apps'"
                                    else if (isOverlayOn)
                                        "● Green (ON) · Bubble active over all apps"
                                    else
                                        "● Red (OFF) · Tap logo or switch to show bubble",
                                    fontSize = 12.sp,
                                    color = if (isCloudSyncing) Color(0xFF38BDF8) else if (!hasOverlayPermission) Color(0xFFFBBF24) else if (isOverlayOn) statusGreen else statusRed
                                )
                            }
                        }
                        Switch(
                            checked = hasOverlayPermission && isOverlayOn,
                            onCheckedChange = { viewModel.toggleFloatingOverlay(context) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = statusGreen,
                                uncheckedThumbColor = Color.White,
                                uncheckedTrackColor = statusRed.copy(alpha = 0.55f)
                            )
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Action buttons row: Display Over Apps | All Files Access
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = { viewModel.openOverlaySettings(context) },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (hasOverlayPermission) Color(0xFF14532D) else Color(0xFF1E2430),
                                contentColor = if (hasOverlayPermission) Color(0xFF4ADE80) else Color.White
                            ),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .testTag("home_on_top_button")
                                .btnBounce()
                        ) {
                            Text(
                                text = if (hasOverlayPermission) "✓ On Top" else "⚙ On Top",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }

                        Button(
                            onClick = { viewModel.openAllFilesAccessSettings(context) },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (hasAllFilesAccess) Color(0xFF14532D) else Color(0xFF1E2430),
                                contentColor = if (hasAllFilesAccess) Color(0xFF4ADE80) else Color.White
                            ),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .testTag("home_all_files_button")
                                .btnBounce()
                        ) {
                            Text(
                                text = if (hasAllFilesAccess) "✓ All Files" else "📁 Files",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Action buttons row 2: Notification & Media Session Access | Accessibility UI Control
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = { com.example.system.SwiftNotificationListenerService.openNotificationListenerSettings(context) },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (hasNotifAccess) Color(0xFF14532D) else Color(0xFF1E2430),
                                contentColor = if (hasNotifAccess) Color(0xFF4ADE80) else Color.White
                            ),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .testTag("home_notif_access_button")
                                .btnBounce()
                        ) {
                            Text(
                                text = if (hasNotifAccess) "✓ Notif & Media" else "🔔 Notif Access",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }

                        Button(
                            onClick = { AppIntegrationManager.openAccessibilitySettings(context) },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (hasA11yAccess) Color(0xFF14532D) else Color(0xFF1E2430),
                                contentColor = if (hasA11yAccess) Color(0xFF4ADE80) else Color.White
                            ),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .testTag("home_a11y_access_button")
                                .btnBounce()
                        ) {
                            Text(
                                text = if (hasA11yAccess) "✓ Accessibility" else "🤖 A11y Control",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // SWIFT 3.0 Ecosystem Quick Grid
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                DashboardActionCard(
                    title = "Library",
                    subtitle = "Files, PDF & images",
                    icon = Icons.Default.PhotoLibrary,
                    isDark = isDark,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.navigateTo(ScreenDestination.LIBRARY) }
                )
                DashboardActionCard(
                    title = "Coding Studio",
                    subtitle = "19 langs & sandbox",
                    icon = Icons.Default.Code,
                    isDark = isDark,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.navigateTo(ScreenDestination.CODING_STUDIO) }
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                DashboardActionCard(
                    title = "SWIFT Connect",
                    subtitle = "Windows PC & Stream",
                    icon = Icons.Default.Computer,
                    isDark = isDark,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.navigateTo(ScreenDestination.CONNECT_HUB) }
                )
                DashboardActionCard(
                    title = "Web Research",
                    subtitle = "Live cited answers",
                    icon = Icons.Default.Public,
                    isDark = isDark,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.navigateTo(ScreenDestination.RESEARCH) }
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 2x2 Grid Cards
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                // AI Editor
                DashboardActionCard(
                    title = "AI Editor",
                    subtitle = "Edit & improve",
                    icon = Icons.Default.DeveloperBoard,
                    isDark = isDark,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.navigateTo(ScreenDestination.AI_EDITOR) }
                )

                // Modules
                DashboardActionCard(
                    title = "Modules",
                    subtitle = "Customize Swift",
                    icon = Icons.Default.Widgets,
                    isDark = isDark,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.navigateTo(ScreenDestination.MODULES) }
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                // Quick Actions
                DashboardActionCard(
                    title = "Quick Actions",
                    subtitle = "Run instantly",
                    icon = Icons.Default.FlashOn,
                    isDark = isDark,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.navigateTo(ScreenDestination.QUICK_ACTIONS) }
                )

                // Permissions Manager
                DashboardActionCard(
                    title = "Permissions",
                    subtitle = "System access",
                    icon = Icons.Default.Security,
                    isDark = isDark,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.navigateTo(ScreenDestination.PERMISSIONS) }
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                // Wallpapers
                DashboardActionCard(
                    title = "Wallpapers",
                    subtitle = "Set phone background",
                    icon = Icons.Default.Wallpaper,
                    isDark = isDark,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        wallpaperPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                )

                // Settings
                DashboardActionCard(
                    title = "Settings",
                    subtitle = "Preferences & AI",
                    icon = Icons.Default.Settings,
                    isDark = isDark,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.navigateTo(ScreenDestination.SETTINGS) }
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                // Integrations Center (Twitch, Discord, Telegram, YouTube, OBS)
                DashboardActionCard(
                    title = "Integrations",
                    subtitle = "Twitch, Discord, OBS",
                    icon = Icons.Default.DeveloperBoard,
                    isDark = isDark,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.navigateTo(ScreenDestination.CONNECTED_ACCOUNTS) }
                )

                // Tools & Voice Pitch
                DashboardActionCard(
                    title = "Tools & Voice",
                    subtitle = "Engine & Automation",
                    icon = Icons.Default.Terminal,
                    isDark = isDark,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.navigateTo(ScreenDestination.TOOLS) }
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                // SWIFT Animation Lab
                DashboardActionCard(
                    title = "Animation Lab",
                    subtitle = "Motion & Waveforms",
                    icon = Icons.Default.Animation,
                    isDark = isDark,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.navigateTo(ScreenDestination.ANIMATION_LAB) }
                )

                // Memory & 2TB Storage
                DashboardActionCard(
                    title = "Memory & 2TB",
                    subtitle = "Long-Term Knowledge",
                    icon = Icons.Default.Psychology,
                    isDark = isDark,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.navigateTo(ScreenDestination.STORAGE_MEMORY) }
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Floating Assistant Studio
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardBg)
                    .border(BorderStroke(1.dp, cardBorder), RoundedCornerShape(16.dp))
                    .clickable { viewModel.navigateTo(ScreenDestination.FLOATING_STUDIO) }
                    .padding(14.dp)
                    .btnBounce()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .syncPulse(isCloudSyncing)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF38BDF8).copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("🎨", fontSize = 18.sp)
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Floating Assistant Studio",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = textPrimary
                        )
                        Text(
                            if (isCloudSyncing) "Syncing custom bubble look & icon..." else "Customize bubble logo, custom icon upload, colors, shape & HUD",
                            fontSize = 11.sp,
                            color = if (isCloudSyncing) Color(0xFF38BDF8) else textSecondary
                        )
                    }
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Open Studio",
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Last 10 Cloud-Synced Voice Queries
            RecentVoiceQueriesCard(
                state = voiceQueriesState,
                cardBg = cardBg,
                cardBorder = cardBorder,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                onRetry = { viewModel.retryLoadVoiceQueries() },
                onSelectQuery = { query ->
                    viewModel.sendUserMessage(query.queryText, fromVoice = false)
                    viewModel.navigateTo(ScreenDestination.ASSISTANT)
                },
                onDeleteQuery = { queryId -> viewModel.deleteVoiceQuery(queryId) }
            )

            Spacer(modifier = Modifier.height(18.dp))

            // Interaction Console Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardBg)
                    .border(BorderStroke(1.dp, cardBorder), RoundedCornerShape(16.dp))
                    .padding(16.dp)
                    .animPopIn(delayMillis = 180)
                    .testTag("interaction_console_card")
            ) {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Default.Terminal,
                            contentDescription = "Console",
                            tint = textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Interaction Console",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = textPrimary
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Icon(
                            imageVector = Icons.Default.Folder,
                            contentDescription = "Browse Files via SAF",
                            tint = textSecondary,
                            modifier = Modifier
                                .size(18.dp)
                                .clickable {
                                    documentPickerLauncher.launch(arrayOf("*/*"))
                                }
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Icon(
                            imageVector = Icons.Default.Image,
                            contentDescription = "Photos via Photo Picker",
                            tint = textSecondary,
                            modifier = Modifier
                                .size(18.dp)
                                .clickable {
                                    photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                }
                        )
                    }

                    // Render Attachment Preview Chip
                    if (attachedUri != null) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isDark) Color(0xFF1E293B) else Color(0xFFE2E8F0))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.AttachFile, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(attachedName ?: "Selected File", fontSize = 12.sp, color = textPrimary)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    "✕",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.Red,
                                    modifier = Modifier.clickable {
                                        attachedUri = null
                                        attachedName = null
                                    }
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isDark) SwiftDarkSurfaceVariant else Color(0xFFF3F4F6))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        // [+] Attachment Button
                        IconButton(
                            onClick = { showAttachmentMenu = true },
                            modifier = Modifier.btnBounce()
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Attach",
                                tint = textPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        OutlinedTextField(
                            value = consoleInput,
                            onValueChange = { consoleInput = it },
                            placeholder = {
                                Text(
                                    "Type prompt or attach files...",
                                    fontSize = 13.sp,
                                    color = textSecondary
                                )
                            },
                            singleLine = false,
                            maxLines = 4,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedBorderColor = Color.Transparent,
                                unfocusedBorderColor = Color.Transparent,
                                focusedTextColor = textPrimary,
                                unfocusedTextColor = textPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("console_text_input")
                        )

                        IconButton(
                            onClick = {
                                if (consoleInput.isNotBlank() || attachedUri != null) {
                                    val text = consoleInput
                                    val uri = attachedUri
                                    val name = attachedName
                                    consoleInput = ""
                                    attachedUri = null
                                    attachedName = null
                                    viewModel.sendUserMessage(text, uri, name)
                                    viewModel.navigateTo(ScreenDestination.ASSISTANT)
                                }
                            },
                            modifier = Modifier.btnBounce()
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send",
                                tint = textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // Attachment Modal Bottom Sheet
            if (showAttachmentMenu) {
                ModalBottomSheet(
                    onDismissRequest = { showAttachmentMenu = false },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    containerColor = Color(0xFF1E2129)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 16.dp)
                    ) {
                        Text("Add Attachment", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                }
                                .padding(vertical = 12.dp)
                        ) {
                            Icon(Icons.Default.Image, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(24.dp))
                            Spacer(modifier = Modifier.width(16.dp))
                            Column {
                                Text("Photo Picker", fontSize = 14.sp, color = Color.White)
                                Text("Choose photo or screenshot without storage permissions", fontSize = 11.sp, color = Color.Gray)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    documentPickerLauncher.launch(arrayOf("*/*"))
                                }
                                .padding(vertical = 12.dp)
                        ) {
                            Icon(Icons.Default.AttachFile, contentDescription = null, tint = Color(0xFF4ADE80), modifier = Modifier.size(24.dp))
                            Spacer(modifier = Modifier.width(16.dp))
                            Column {
                                Text("Browse Documents & Code", fontSize = 14.sp, color = Color.White)
                                Text("PDFs, text, Python, Kotlin files via SAF", fontSize = 11.sp, color = Color.Gray)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showAttachmentMenu = false
                                    AppIntegrationManager.launchCamera(context)
                                }
                                .padding(vertical = 12.dp)
                        ) {
                            Icon(Icons.Default.PhotoCamera, contentDescription = null, tint = Color(0xFFF59E0B), modifier = Modifier.size(24.dp))
                            Spacer(modifier = Modifier.width(16.dp))
                            Column {
                                Text("Camera Viewfinder", fontSize = 14.sp, color = Color.White)
                                Text("Snap a new photo for SWIFT visual reasoning", fontSize = 11.sp, color = Color.Gray)
                            }
                        }

                        Spacer(modifier = Modifier.height(20.dp))
                    }
                }
            }

            // Bottom padding for bottom navigation bar
            Spacer(modifier = Modifier.height(90.dp))
        }

        // Floating Action Button (+)
        FloatingActionButton(
            onClick = { viewModel.navigateTo(ScreenDestination.ASSISTANT) },
            containerColor = textPrimary,
            contentColor = if (isDark) Color.Black else Color.White,
            shape = CircleShape,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 24.dp, bottom = 80.dp)
                .btnBounce()
                .testTag("home_fab")
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = "New action",
                modifier = Modifier.size(26.dp)
            )
        }
    }
}

@Composable
fun DashboardActionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val cardBg = if (isDark) SwiftDarkSurface else SwiftLightSurface
    val cardBorder = if (isDark) SwiftDarkBorder else SwiftLightBorder
    val textPrimary = if (isDark) Color.White else SwiftLightText
    val textSecondary = if (isDark) SwiftTextGrey else SwiftLightTextGrey

    Box(
        modifier = modifier
            .height(115.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .border(BorderStroke(1.dp, cardBorder), RoundedCornerShape(16.dp))
            .btnBounce { onClick() }
            .padding(14.dp)
            .animPopIn()
            .testTag("dashboard_card_${title.lowercase().replace(" ", "_")}")
    ) {
        Column(
            verticalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxSize()
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = textPrimary,
                modifier = Modifier.size(24.dp)
            )

            Column {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = textPrimary
                )
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = textSecondary
                )
            }
        }
    }
}
