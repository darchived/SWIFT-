package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.system.SwiftPermissionItem
import com.example.system.SwiftPermissionManager
import com.example.ui.SwiftMainViewModel
import com.example.ui.theme.btnBounce

/**
 * Native-style Android Permission Manager for SWIFT.
 * Modeled after Android 13/14 Material 3 system permission management:
 * Categorized lists ("Allowed" vs "Not allowed"), detail bottom sheets,
 * and direct runtime permission requests.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermissionsSetupScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val permissionManager = remember { SwiftPermissionManager(context) }
    val permissions by permissionManager.permissions.collectAsState()
    var selectedItem by remember { mutableStateOf<SwiftPermissionItem?>(null) }

    LaunchedEffect(Unit) {
        permissionManager.refreshAll()
    }

    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        permissionManager.refreshAll()
        onPauseOrDispose { }
    }

    // Permission request launcher for single permissions
    val singleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        permissionManager.refreshAll()
        selectedItem = null
        val msg = if (isGranted) "Permission allowed" else "Permission not granted"
        viewModel.showNotification(msg)
    }

    // Permission request launcher for batch permissions
    val multipleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        permissionManager.refreshAll()
        val grantedCount = results.count { it.value }
        viewModel.showNotification("$grantedCount permissions granted")
    }

    val allowedPermissions = permissions.filter { it.isGranted }
    val notAllowedPermissions = permissions.filter { !it.isGranted }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Permission manager",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("permissions_back_button")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { permissionManager.openAppSettings() },
                        modifier = Modifier.testTag("permissions_app_settings")
                    ) {
                        Icon(
                            Icons.Default.Settings,
                            contentDescription = "System App Settings",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .testTag("permissions_screen")
        ) {
            // Description header
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 12.dp)
                ) {
                    Text(
                        "SWIFT Permissions",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "Permissions requested by SWIFT to assist, speak, automate, and process tasks on your phone.",
                        fontSize = 13.sp,
                        color = Color.Gray,
                        lineHeight = 18.sp
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    // ONE-TAP GRANT ALL PERMISSIONS CARD
                    androidx.compose.material3.Card(
                        colors = androidx.compose.material3.CardDefaults.cardColors(
                            containerColor = if (notAllowedPermissions.isEmpty()) Color(0xFF0F2E1E) else Color(0xFF1E222D)
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (notAllowedPermissions.isEmpty()) "All Permissions Granted" else "${allowedPermissions.size} of ${permissions.size} Allowed",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = if (notAllowedPermissions.isEmpty()) Color(0xFF4ADE80) else Color.White
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                if (notAllowedPermissions.isEmpty())
                                    "SWIFT has full access to voice, camera, location, and assistant features."
                                else
                                    "Tap below to trigger Android system permission dialogs for Microphone, Camera, Location, and Notifications.",
                                fontSize = 12.sp,
                                color = Color(0xFF94A3B8),
                                lineHeight = 16.sp
                            )
                            if (notAllowedPermissions.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(14.dp))
                                Button(
                                    onClick = {
                                        val needed = permissionManager.getCoreUngrantedPermissions()
                                        if (needed.isNotEmpty()) {
                                            multipleLauncher.launch(needed.toTypedArray())
                                        } else {
                                            permissionManager.openAppSettings()
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth().height(44.dp).btnBounce()
                                ) {
                                    Text("Grant Essential Permissions", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // FLOATING ASSISTANT OVER APPS CONTROLLER CARD
                    val isOverlayGranted = permissionManager.isOverlayGranted()
                    val isOverlayRunning by viewModel.isOverlayRunning.collectAsState()

                    androidx.compose.material3.Card(
                        colors = androidx.compose.material3.CardDefaults.cardColors(
                            containerColor = if (isOverlayGranted) Color(0xFF132338) else Color(0xFF281C10)
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    Icon(
                                        imageVector = Icons.Default.Layers,
                                        contentDescription = null,
                                        tint = if (isOverlayGranted) Color(0xFF38BDF8) else Color(0xFFF59E0B),
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column {
                                        Text(
                                            "Display Over Other Apps",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp,
                                            color = Color.White
                                        )
                                        Text(
                                            if (isOverlayGranted) "Allowed in Android Settings" else "Not Allowed · Toggle needed",
                                            fontSize = 12.sp,
                                            color = if (isOverlayGranted) Color(0xFF38BDF8) else Color(0xFFF59E0B)
                                        )
                                    }
                                }
                                androidx.compose.material3.Switch(
                                    checked = isOverlayGranted && isOverlayRunning,
                                    onCheckedChange = {
                                        viewModel.toggleFloatingOverlay(context)
                                        permissionManager.refreshAll()
                                    },
                                    colors = androidx.compose.material3.SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = Color(0xFF0284C7)
                                    )
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Text(
                                if (isOverlayGranted)
                                    "Permission is granted. The toggle above turns the floating assistant bubble ON or OFF on your screen."
                                else
                                    "Tap 'Open Appear on Top Settings' below to toggle the switch ON for SWIFT in Android Settings.",
                                fontSize = 12.sp,
                                color = Color(0xFF94A3B8),
                                lineHeight = 16.sp
                            )

                            Spacer(modifier = Modifier.height(12.dp))

                            Button(
                                onClick = {
                                    permissionManager.openOverlaySettings()
                                },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isOverlayGranted) Color(0xFF1E293B) else MaterialTheme.colorScheme.primary
                                ),
                                modifier = Modifier.fillMaxWidth().height(40.dp).btnBounce()
                            ) {
                                Text(
                                    if (isOverlayGranted) "Manage in Android Settings" else "Open 'Appear on top' Settings",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // ALL FILES ACCESS CONTROLLER CARD (Android 11+ MANAGE_EXTERNAL_STORAGE)
                    val isAllFilesGranted = permissions.find { it.id == SwiftPermissionManager.ID_FILES_DOCS }?.isGranted
                        ?: permissionManager.hasAllFilesAccess()

                    androidx.compose.material3.Card(
                        colors = androidx.compose.material3.CardDefaults.cardColors(
                            containerColor = if (isAllFilesGranted) Color(0xFF132338) else Color(0xFF281C10)
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Folder,
                                    contentDescription = null,
                                    tint = if (isAllFilesGranted) Color(0xFF22C55E) else Color(0xFFF59E0B),
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "All Files & Documents Access",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        color = Color.White
                                    )
                                    Text(
                                        if (isAllFilesGranted) "Allowed in Android Settings" else "Not Allowed · Toggle needed",
                                        fontSize = 12.sp,
                                        color = if (isAllFilesGranted) Color(0xFF22C55E) else Color(0xFFF59E0B)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Text(
                                if (isAllFilesGranted)
                                    "All files access is granted. SWIFT can read, organize, and manage documents across storage."
                                else
                                    "Tap below to open Android's 'All files access' screen and turn the toggle ON for SWIFT.",
                                fontSize = 12.sp,
                                color = Color(0xFF94A3B8),
                                lineHeight = 16.sp
                            )

                            Spacer(modifier = Modifier.height(12.dp))

                            Button(
                                onClick = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                        permissionManager.openAllFilesAccessSettings()
                                    } else {
                                        singleLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isAllFilesGranted) Color(0xFF1E293B) else MaterialTheme.colorScheme.primary
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(40.dp)
                                    .testTag("all_files_access_button")
                                    .btnBounce()
                            ) {
                                Text(
                                    if (isAllFilesGranted) "Manage All Files Access" else "Allow Management of All Files",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // NOTIFICATION & MEDIA SESSION ACCESS CARD
                    val isNotifListenerGranted = permissions.find { it.id == SwiftPermissionManager.ID_NOTIFICATION_LISTENER }?.isGranted == true
                    androidx.compose.material3.Card(
                        colors = androidx.compose.material3.CardDefaults.cardColors(
                            containerColor = if (isNotifListenerGranted) Color(0xFF132338) else Color(0xFF281C10)
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Notifications,
                                    contentDescription = null,
                                    tint = if (isNotifListenerGranted) Color(0xFF22C55E) else Color(0xFFF59E0B),
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "Notification & Media Session Access",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        color = Color.White
                                    )
                                    Text(
                                        if (isNotifListenerGranted) "Allowed in Android Settings" else "Off · Toggle needed for alerts & track metadata",
                                        fontSize = 12.sp,
                                        color = if (isNotifListenerGranted) Color(0xFF22C55E) else Color(0xFFF59E0B)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Text(
                                if (isNotifListenerGranted)
                                    "Enabled. SWIFT can read/dismiss notifications and inspect & control playing MediaSessions."
                                else
                                    "Tap below -> choose SWIFT -> turn ON Notification access so SWIFT can read/dismiss notifications and see playing tracks.",
                                fontSize = 12.sp,
                                color = Color(0xFF94A3B8),
                                lineHeight = 16.sp
                            )

                            Spacer(modifier = Modifier.height(12.dp))

                            Button(
                                onClick = { permissionManager.openNotificationListenerSettings() },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isNotifListenerGranted) Color(0xFF1E293B) else MaterialTheme.colorScheme.primary
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(40.dp)
                                    .testTag("notification_access_button")
                                    .btnBounce()
                            ) {
                                Text(
                                    if (isNotifListenerGranted) "Manage Notification Access" else "Enable Notification & Media Access",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // ACCESSIBILITY UI CONTROL CARD
                    val isAccessibilityGranted = permissions.find { it.id == SwiftPermissionManager.ID_ACCESSIBILITY }?.isGranted == true
                    androidx.compose.material3.Card(
                        colors = androidx.compose.material3.CardDefaults.cardColors(
                            containerColor = if (isAccessibilityGranted) Color(0xFF132338) else Color(0xFF281C10)
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Settings,
                                    contentDescription = null,
                                    tint = if (isAccessibilityGranted) Color(0xFF22C55E) else Color(0xFFF59E0B),
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "Accessibility UI Control",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        color = Color.White
                                    )
                                    Text(
                                        if (isAccessibilityGranted) "Active · Hands-free UI & Uninstall" else "Off · Required for tap, type & auto-uninstall",
                                        fontSize = 12.sp,
                                        color = if (isAccessibilityGranted) Color(0xFF22C55E) else Color(0xFFF59E0B)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Text(
                                if (isAccessibilityGranted)
                                    "Enabled. SWIFT can read visible screens, tap controls, type into apps, and confirm tasks autonomously."
                                else
                                    "Tap below -> Installed apps -> SWIFT -> turn ON so SWIFT can tap, type, scroll, and automate multi-step tasks.",
                                fontSize = 12.sp,
                                color = Color(0xFF94A3B8),
                                lineHeight = 16.sp
                            )

                            Spacer(modifier = Modifier.height(12.dp))

                            Button(
                                onClick = { permissionManager.openAccessibilitySettings() },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isAccessibilityGranted) Color(0xFF1E293B) else MaterialTheme.colorScheme.primary
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(40.dp)
                                    .testTag("accessibility_access_button")
                                    .btnBounce()
                            ) {
                                Text(
                                    if (isAccessibilityGranted) "Manage Accessibility Control" else "Enable Accessibility UI Control",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            // ALLOWED SECTION
            if (allowedPermissions.isNotEmpty()) {
                item {
                    Text(
                        "ALLOWED",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 24.dp, top = 16.dp, bottom = 8.dp)
                    )
                }
                items(allowedPermissions.size) { index ->
                    val item = allowedPermissions[index]
                    PermissionListRow(
                        item = item,
                        onClick = { selectedItem = item }
                    )
                }
            }

            // NOT ALLOWED SECTION
            if (notAllowedPermissions.isNotEmpty()) {
                item {
                    Text(
                        "NOT ALLOWED",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.Gray,
                        modifier = Modifier.padding(start = 24.dp, top = 20.dp, bottom = 8.dp)
                    )
                }
                items(notAllowedPermissions.size) { index ->
                    val item = notAllowedPermissions[index]
                    PermissionListRow(
                        item = item,
                        onClick = { selectedItem = item }
                    )
                }
            }

            // Bottom informational disclaimer
            item {
                Spacer(modifier = Modifier.height(24.dp))
                HorizontalDivider(modifier = Modifier.padding(horizontal = 24.dp), color = Color(0xFF262626))
                Spacer(modifier = Modifier.height(16.dp))
                Column(modifier = Modifier.padding(horizontal = 24.dp)) {
                    Text(
                        "To protect your data, SWIFT only requests permissions when individual features are activated. You can change permissions anytime in Android Settings.",
                        fontSize = 12.sp,
                        color = Color.Gray,
                        lineHeight = 16.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { permissionManager.openAppSettings() },
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth().height(42.dp).btnBounce()
                    ) {
                        Text("Open Android System Settings", fontSize = 13.sp)
                    }
                }
                Spacer(modifier = Modifier.height(40.dp))
            }
        }
    }

    // Detail Bottom Sheet (Matching Screenshot 1 & 4)
    selectedItem?.let { item ->
        ModalBottomSheet(
            onDismissRequest = { selectedItem = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color(0xFF1E2129),
            tonalElevation = 8.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 16.dp)
            ) {
                // Permission header
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF2D333F))
                    ) {
                        Icon(
                            imageVector = getPermissionIcon(item.id),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Column {
                        Text(
                            item.name,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            "SWIFT: ${item.swiftModule}",
                            fontSize = 12.sp,
                            color = Color(0xFF94A3B8)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    item.description,
                    fontSize = 13.sp,
                    color = Color(0xFFE2E8F0),
                    lineHeight = 18.sp
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    "Why needed: ${item.whyNeeded}",
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8),
                    lineHeight = 16.sp
                )

                Spacer(modifier = Modifier.height(20.dp))

                Text(
                    "PERMISSION OPTIONS",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.Gray,
                    letterSpacing = 1.sp
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Radio Options (Modeled directly after Android system dialogs)
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (item.id == SwiftPermissionManager.ID_OVERLAY) {
                                    permissionManager.openOverlaySettings()
                                    selectedItem = null
                                } else if (item.id == SwiftPermissionManager.ID_ACCESSIBILITY) {
                                    permissionManager.openAccessibilitySettings()
                                    selectedItem = null
                                } else if (item.id == SwiftPermissionManager.ID_NOTIFICATION_LISTENER) {
                                    permissionManager.openNotificationListenerSettings()
                                    selectedItem = null
                                } else if (item.id == SwiftPermissionManager.ID_FILES_DOCS) {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                        permissionManager.openAllFilesAccessSettings()
                                        selectedItem = null
                                    } else if (item.manifestPermission != null) {
                                        singleLauncher.launch(item.manifestPermission)
                                    }
                                } else if (item.id == SwiftPermissionManager.ID_PHOTOS_VIDEOS) {
                                    selectedItem = null
                                } else if (item.id == SwiftPermissionManager.ID_NEARBY_DEVICES) {
                                    val nearby = permissionManager.getNearbyScanPermissions()
                                    if (nearby.isNotEmpty()) {
                                        multipleLauncher.launch(nearby.toTypedArray())
                                    }
                                    selectedItem = null
                                } else if (item.manifestPermission != null) {
                                    singleLauncher.launch(item.manifestPermission)
                                } else {
                                    permissionManager.openAppSettings()
                                    selectedItem = null
                                }
                            }
                            .padding(vertical = 8.dp)
                    ) {
                        RadioButton(
                            selected = item.isGranted,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.primary)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text("Allowed while in use", fontSize = 14.sp, color = Color.White)
                            Text("Grants access when using SWIFT features", fontSize = 11.sp, color = Color.Gray)
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                permissionManager.openAppSettings()
                                selectedItem = null
                            }
                            .padding(vertical = 8.dp)
                    ) {
                        RadioButton(
                            selected = !item.isGranted,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.primary)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text("Don't allow", fontSize = 14.sp, color = Color.White)
                            Text("Revokes access in Android Settings", fontSize = 11.sp, color = Color.Gray)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { selectedItem = null },
                        modifier = Modifier.weight(1f).height(46.dp)
                    ) {
                        Text("Cancel")
                    }

                    Button(
                        onClick = {
                            if (item.id == SwiftPermissionManager.ID_OVERLAY) {
                                permissionManager.openOverlaySettings()
                                selectedItem = null
                            } else if (item.id == SwiftPermissionManager.ID_ACCESSIBILITY) {
                                permissionManager.openAccessibilitySettings()
                                selectedItem = null
                            } else if (item.id == SwiftPermissionManager.ID_NOTIFICATION_LISTENER) {
                                permissionManager.openNotificationListenerSettings()
                                selectedItem = null
                            } else if (item.id == SwiftPermissionManager.ID_FILES_DOCS) {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    permissionManager.openAllFilesAccessSettings()
                                    selectedItem = null
                                } else if (item.manifestPermission != null) {
                                    singleLauncher.launch(item.manifestPermission)
                                }
                            } else if (item.id == SwiftPermissionManager.ID_PHOTOS_VIDEOS) {
                                selectedItem = null
                            } else if (item.id == SwiftPermissionManager.ID_NEARBY_DEVICES) {
                                val nearby = permissionManager.getNearbyScanPermissions()
                                if (nearby.isNotEmpty()) {
                                    multipleLauncher.launch(nearby.toTypedArray())
                                }
                                selectedItem = null
                            } else if (item.manifestPermission != null) {
                                singleLauncher.launch(item.manifestPermission)
                            } else {
                                permissionManager.openAppSettings()
                                selectedItem = null
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.weight(1f).height(46.dp).btnBounce()
                    ) {
                        Text(if (item.isGranted) "Manage" else "Request")
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun PermissionListRow(
    item: SwiftPermissionItem,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 24.dp, vertical = 14.dp)
    ) {
        Icon(
            imageVector = getPermissionIcon(item.id),
            contentDescription = null,
            tint = if (item.isGranted) Color.White else Color(0xFF64748B),
            modifier = Modifier.size(24.dp)
        )

        Spacer(modifier = Modifier.width(20.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                item.name,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                item.statusText,
                fontSize = 12.sp,
                color = if (item.isGranted) Color(0xFF38BDF8) else Color(0xFF94A3B8)
            )
        }

        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            tint = Color(0xFF475569),
            modifier = Modifier.size(20.dp)
        )
    }
}

private fun getPermissionIcon(id: String): ImageVector {
    return when (id) {
        SwiftPermissionManager.ID_MICROPHONE -> Icons.Default.Mic
        SwiftPermissionManager.ID_CAMERA -> Icons.Default.CameraAlt
        SwiftPermissionManager.ID_LOCATION -> Icons.Default.LocationOn
        SwiftPermissionManager.ID_PHOTOS_VIDEOS -> Icons.Default.PhotoLibrary
        SwiftPermissionManager.ID_FILES_DOCS -> Icons.Default.Folder
        SwiftPermissionManager.ID_NOTIFICATIONS -> Icons.Default.Notifications
        SwiftPermissionManager.ID_NEARBY_DEVICES -> Icons.Default.Bluetooth
        SwiftPermissionManager.ID_OVERLAY -> Icons.Default.Layers
        SwiftPermissionManager.ID_ACCESSIBILITY -> Icons.Default.Settings
        SwiftPermissionManager.ID_NOTIFICATION_LISTENER -> Icons.Default.Notifications
        else -> Icons.Default.Settings
    }
}
