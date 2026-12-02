package com.example.ui.screens

import android.app.Activity
import android.content.Context
import android.media.projection.MediaProjectionManager
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.StopScreenShare
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.SwiftConnectionTransportMode
import com.example.data.model.SwiftPairedDevice
import com.example.data.model.SwiftTransferStatus
import com.example.system.SwiftConnectManager
import com.example.system.SwiftPhoneLanAgent
import com.example.system.SwiftScreenStreamService
import com.example.ui.SwiftMainViewModel
import com.example.ui.theme.SwiftBlack
import com.example.ui.theme.SwiftDarkBorder
import com.example.ui.theme.SwiftDarkSurface
import com.example.ui.theme.SwiftLightBg
import com.example.ui.theme.SwiftLightBorder
import com.example.ui.theme.SwiftLightSurface
import com.example.ui.theme.SwiftLightText
import com.example.ui.theme.SwiftLightTextGrey
import com.example.ui.theme.SwiftTextGrey
import com.example.ui.theme.staggeredEntry
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwiftConnectScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark by viewModel.isDarkTheme.collectAsState()
    val devices by viewModel.connectManager.devices.collectAsState()
    val thisDevice by viewModel.connectManager.thisDevice.collectAsState()
    val isCurrentDeviceRevoked by viewModel.connectManager.isCurrentDeviceRevoked.collectAsState()
    val cloudSyncStatus by viewModel.connectManager.cloudSyncStatus.collectAsState()
    val transfers by viewModel.connectManager.transfers.collectAsState()
    val pairing by viewModel.connectManager.activePairing.collectAsState()
    val steamStatus by viewModel.connectManager.steamStatus.collectAsState()
    val lastMultiReport by viewModel.connectManager.lastMultiDeviceReport.collectAsState()
    val lockState by viewModel.lockState.collectAsState()
    val phoneAgent by viewModel.phoneAgentStatus.collectAsState()
    val streamStatus by SwiftScreenStreamService.streamStatus.collectAsState()
    val hubState by viewModel.hubConnectionState.collectAsState()
    val pendingHandoffs by viewModel.pendingHubHandoffs.collectAsState()

    var showPairDialog by remember { mutableStateOf(false) }
    var showAdvancedManualPairing by remember { mutableStateOf(false) }
    var hubRelayInput by remember { mutableStateOf(viewModel.getSavedHubRelayUrl()) }
    var pairTargetAndroid by remember { mutableStateOf(false) }
    var lanIpInput by remember { mutableStateOf("") }
    var lanPortInput by remember { mutableStateOf(SwiftConnectManager.DEFAULT_LAN_PORT.toString()) }
    var pairingCodeInput by remember { mutableStateOf("") }
    var aliasInput by remember { mutableStateOf("") }

    var showRenameDialogForDevice by remember { mutableStateOf<SwiftPairedDevice?>(null) }
    var showDetailsDialogForDevice by remember { mutableStateOf<SwiftPairedDevice?>(null) }
    var renameLocalPhoneOpen by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }

    var multiTargetFilter by remember { mutableStateOf("all phones") }
    var multiAppToOpen by remember { mutableStateOf("YouTube") }
    var openUrlInput by remember { mutableStateOf("https://store.steampowered.com") }
    var broadcastFileAfterPick by remember { mutableStateOf(false) }

    val androidPhones = devices.filter { it.platform.equals("android", ignoreCase = true) }
    val windowsPcs = devices.filter { !it.platform.equals("android", ignoreCase = true) }
    val primaryOnlinePc = windowsPcs.firstOrNull { it.isOnline && !it.isRevoked } ?: windowsPcs.firstOrNull { !it.isRevoked }
    val localEndpointIp = remember(phoneAgent.boundPort) {
        viewModel.connectManager.resolveLocalIpv4().ifBlank { "127.0.0.1" }
    }

    val bgColor = if (isDark) SwiftBlack else SwiftLightBg
    val surfaceColor = if (isDark) SwiftDarkSurface else SwiftLightSurface
    val borderColor = if (isDark) SwiftDarkBorder else SwiftLightBorder
    val primaryText = if (isDark) Color.White else SwiftLightText
    val secondaryText = if (isDark) SwiftTextGrey else SwiftLightTextGrey

    val fileSendPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) {
            broadcastFileAfterPick = false
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val res = viewModel.libraryManager.importFromUri(uri)
            res.onSuccess { item ->
                val path = item.localPath ?: return@onSuccess
                val f = File(path)
                if (broadcastFileAfterPick && androidPhones.isNotEmpty()) {
                    broadcastFileAfterPick = false
                    val targets = viewModel.connectManager.resolveTargetDevices(
                        multiTargetFilter,
                        platformFilter = "android",
                        candidatePool = androidPhones
                    ).ifEmpty { androidPhones }
                    val summary = viewModel.connectManager.sendFileToMultipleDevices(targets, f)
                    viewModel.showNotification(summary.toReadableReport().lineSequence().firstOrNull() ?: "Broadcast sent")
                } else {
                    broadcastFileAfterPick = false
                    val target = primaryOnlinePc ?: devices.firstOrNull { !it.isRevoked }
                    if (target == null) {
                        viewModel.showNotification("Connect a Windows PC or peer phone first to transfer files.")
                        return@onSuccess
                    }
                    val transferRes = viewModel.connectManager.sendFileToDevice(target, f)
                    transferRes.onSuccess {
                        viewModel.showNotification("Transferred ${item.fileName} to ${target.displayLabel()} (SHA-256 verified)")
                    }.onFailure { err ->
                        viewModel.showNotification(err.message ?: "File transfer failed")
                    }
                }
            }
        }
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val data = res.data
        if (res.resultCode == Activity.RESULT_OK && data != null) {
            SwiftScreenStreamService.start(
                context = context,
                resultCode = res.resultCode,
                data = data,
                targetDeviceName = primaryOnlinePc?.displayLabel() ?: "Windows Companion"
            )
            viewModel.showNotification("Screen stream started (MediaProjection active)")
        } else {
            viewModel.showNotification("Screen share permission declined")
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("My SWIFT Devices", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = primaryText)
                        Text(
                            "${androidPhones.size} Phone(s) · ${windowsPcs.size} PC(s) · $cloudSyncStatus",
                            fontSize = 11.sp,
                            color = Color(0xFF38BDF8)
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("connect_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = primaryText)
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.refreshPairedFleet() },
                        modifier = Modifier.testTag("connect_refresh_fleet_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh All Paired Devices", tint = Color(0xFF38BDF8))
                    }
                    IconButton(
                        onClick = {
                            scope.launch { viewModel.connectManager.createPairingCode() }
                            pairTargetAndroid = false
                            lanPortInput = SwiftConnectManager.DEFAULT_LAN_PORT.toString()
                            aliasInput = ""
                            showPairDialog = true
                        },
                        modifier = Modifier.testTag("connect_pair_pc_button")
                    ) {
                        Icon(Icons.Default.AddLink, contentDescription = "Manual LAN Pair", tint = Color(0xFF22C55E))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = bgColor)
            )
        },
        containerColor = bgColor
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
                .testTag("swift_connect_screen"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Revoked Notice for Current Device
            if (isCurrentDeviceRevoked) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF2E1215))
                        .border(1.dp, Color(0xFFEF4444), RoundedCornerShape(16.dp))
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Remote Access Revoked", fontWeight = FontWeight.Bold, color = Color(0xFFFCA5A5), fontSize = 13.5.sp)
                            Text(
                                "This phone was revoked from another SWIFT device and is ignoring incoming remote commands.",
                                fontSize = 11.5.sp,
                                color = Color(0xFFFECACA)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                val myId = SwiftPhoneLanAgent.getOrCreateDeviceId(context)
                                viewModel.restorePairedDeviceAccess(myId)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444)),
                            modifier = Modifier.testTag("restore_current_device_button")
                        ) {
                            Text("Restore", fontSize = 11.5.sp)
                        }
                    }
                }
            }

            // Local Android Device Identity & Live Account Sync Banner
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .staggeredEntry(0)
                    .clip(RoundedCornerShape(16.dp))
                    .background(surfaceColor)
                    .border(
                        1.dp,
                        when {
                            isCurrentDeviceRevoked -> Color(0xFFEF4444)
                            phoneAgent.isRunning -> Color(0xFF22C55E).copy(alpha = 0.6f)
                            else -> borderColor
                        },
                        RoundedCornerShape(16.dp)
                    )
                    .padding(14.dp)
                    .testTag("local_phone_agent_card")
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Smartphone, contentDescription = null, tint = Color(0xFF22C55E), modifier = Modifier.size(24.dp))
                            Column {
                                Text(
                                    phoneAgent.aliasName.ifBlank { "This Android Phone" },
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.5.sp,
                                    color = primaryText
                                )
                                Text(
                                    if (isCurrentDeviceRevoked) "Revoked · Tap Restore above"
                                    else "Connected to Account · LAN $localEndpointIp:${phoneAgent.boundPort}",
                                    fontSize = 11.sp,
                                    color = Color(0xFF38BDF8)
                                )
                                val permText = thisDevice?.permissionsSummary.orEmpty()
                                if (permText.isNotBlank()) {
                                    Text(permText, fontSize = 10.sp, color = secondaryText)
                                }
                            }
                        }
                        IconButton(
                            onClick = {
                                renameText = phoneAgent.aliasName
                                renameLocalPhoneOpen = true
                            },
                            modifier = Modifier.testTag("rename_local_phone_button")
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = "Rename This Phone", tint = secondaryText)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatusChip(
                            label = "Synced via Google",
                            tint = Color(0xFF38BDF8),
                            icon = Icons.Default.CloudDone
                        )
                        StatusChip(
                            label = "Battery ${lockState.batteryPercent}%",
                            tint = Color(0xFF4ADE80),
                            icon = Icons.Default.BatteryChargingFull
                        )
                        StatusChip(
                            label = if (lockState.isDeviceLocked) "Locked" else "Unlocked",
                            tint = if (lockState.isDeviceLocked) Color(0xFFF59E0B) else Color(0xFF38BDF8),
                            icon = if (lockState.isDeviceLocked) Icons.Default.Lock else Icons.Default.LockOpen
                        )
                        if (lockState.pendingUnlockTaskCount > 0) {
                            StatusChip(
                                label = "${lockState.pendingUnlockTaskCount} queued until unlock",
                                tint = Color(0xFFFBBF24),
                                icon = Icons.Default.Lock
                            )
                        }
                        StatusChip(
                            label = hubState.label,
                            tint = if (hubState == com.example.core.foundation.HubConnectionState.CONNECTED) Color(0xFF4ADE80) else Color(0xFF94A3B8),
                            icon = Icons.Default.VerifiedUser
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.wakeLocalScreen() },
                            modifier = Modifier.weight(1f).testTag("wake_local_screen_button")
                        ) {
                            Icon(Icons.Default.WbSunny, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Test Wake Screen", fontSize = 11.5.sp)
                        }
                        Button(
                            onClick = { viewModel.refreshPairedFleet() },
                            modifier = Modifier.weight(1f).testTag("sync_devices_now_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Sync Account", fontSize = 11.5.sp)
                        }
                    }
                }
            }

            if (pendingHandoffs.isNotEmpty()) {
                Text("Cross-Device Approval Queue (${pendingHandoffs.size})", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFBBF24))
                pendingHandoffs.forEach { req ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF1E1A0E))
                            .border(1.dp, Color(0xFFF59E0B), RoundedCornerShape(14.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "${req.fromDeviceName} -> ${req.targetDeviceId}: ${req.action}",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = primaryText
                        )
                        if (req.arg.isNotBlank()) {
                            Text(req.arg, fontSize = 11.5.sp, color = secondaryText)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { viewModel.resolveHubHandoff(req.id, true) },
                                modifier = Modifier.weight(1f).testTag("approve_handoff_button")
                            ) {
                                Text("Approve", fontSize = 11.5.sp)
                            }
                            OutlinedButton(
                                onClick = { viewModel.resolveHubHandoff(req.id, false) },
                                modifier = Modifier.weight(1f).testTag("decline_handoff_button")
                            ) {
                                Text("Decline", fontSize = 11.5.sp)
                            }
                        }
                    }
                }
            }

            // Account-Synced Devices Fleet (Windows PCs + 3+ Android Phones)
            Text("Account-Synced Devices (${devices.size})", fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = primaryText)
            if (devices.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(surfaceColor)
                        .border(1.dp, borderColor, RoundedCornerShape(14.dp))
                        .padding(16.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("No other SWIFT devices signed in yet", fontWeight = FontWeight.Bold, color = primaryText, fontSize = 13.5.sp)
                        Text(
                            "Sign in with the same Google account in SWIFT Windows Companion or another Android phone to see and control all your devices automatically.",
                            fontSize = 11.5.sp,
                            color = secondaryText
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { viewModel.refreshPairedFleet() },
                                modifier = Modifier.testTag("connect_empty_sync_button")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Refresh Devices")
                            }
                            OutlinedButton(
                                onClick = { showAdvancedManualPairing = true },
                                modifier = Modifier.testTag("connect_empty_pair_button")
                            ) {
                                Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Manual LAN")
                            }
                        }
                    }
                }
            } else {
                devices.forEachIndexed { idx, dev ->
                    val isPhone = dev.platform.equals("android", ignoreCase = true)
                    val lastActiveText = remember(dev.lastSeenAt) {
                        if (dev.lastSeenAt > 0L) {
                            DateUtils.getRelativeTimeSpanString(
                                dev.lastSeenAt,
                                System.currentTimeMillis(),
                                DateUtils.MINUTE_IN_MILLIS
                            ).toString()
                        } else "Recently"
                    }
                    val badgeColor = when {
                        dev.isRevoked -> Color(0xFFEF4444)
                        dev.connectionStatusLabel.equals("Disconnected", ignoreCase = true) -> Color(0xFF64748B)
                        dev.isDeviceLocked -> Color(0xFFF59E0B)
                        dev.isOnline -> Color(0xFF22C55E)
                        else -> Color(0xFF64748B)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .staggeredEntry(idx.coerceAtMost(6))
                            .clip(RoundedCornerShape(14.dp))
                            .background(surfaceColor)
                            .border(1.dp, badgeColor.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (isPhone) Icons.Default.Smartphone else Icons.Default.Computer,
                                contentDescription = null,
                                tint = badgeColor,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    dev.displayLabel(),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = primaryText
                                )
                                Text(
                                    buildString {
                                        append(if (isPhone) "Android" else "Windows PC")
                                        if (dev.osVersion.isNotBlank()) append(" · ${dev.osVersion}")
                                        append(" · ${dev.connectionStatusLabel.ifBlank { if (dev.isOnline) "Connected" else "Offline" }}")
                                    },
                                    fontSize = 11.sp,
                                    color = if (dev.isRevoked) Color(0xFFFCA5A5) else Color(0xFF38BDF8)
                                )
                                Text(
                                    buildString {
                                        append("Active: $lastActiveText")
                                        if (isPhone && dev.batteryPercent >= 0) append(" · Battery ${dev.batteryPercent}%")
                                        if (isPhone) append(if (dev.isDeviceLocked) " · Locked" else " · Unlocked")
                                        if (dev.localIp.isNotBlank()) append(" · ${dev.localIp}:${dev.lanPort}")
                                    },
                                    fontSize = 10.sp,
                                    color = secondaryText
                                )
                            }
                            IconButton(onClick = { showDetailsDialogForDevice = dev }) {
                                Icon(Icons.Default.Info, contentDescription = "Device Details", tint = Color(0xFF38BDF8))
                            }
                            IconButton(onClick = {
                                renameText = dev.aliasName.ifBlank { dev.deviceName }
                                showRenameDialogForDevice = dev
                            }) {
                                Icon(Icons.Default.Edit, contentDescription = "Rename Device", tint = secondaryText)
                            }
                            IconButton(onClick = { viewModel.unpairPairedDevice(dev.deviceId) }) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Remove Device", tint = Color(0xFFEF4444))
                            }
                        }

                        // Connection Lifecycle Actions: Connect / Disconnect / Revoke / Restore
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (dev.isRevoked) {
                                SmallDeviceActionChip("Restore Access", tint = Color(0xFF22C55E), icon = Icons.Default.VerifiedUser) {
                                    viewModel.restorePairedDeviceAccess(dev.deviceId)
                                }
                            } else if (dev.isOnline) {
                                SmallDeviceActionChip("Disconnect", tint = Color(0xFFF59E0B), icon = Icons.Default.LinkOff) {
                                    viewModel.disconnectPairedDevice(dev.deviceId)
                                }
                            } else {
                                SmallDeviceActionChip("Connect", tint = Color(0xFF38BDF8), icon = Icons.Default.Link) {
                                    viewModel.connectPairedDevice(dev.deviceId)
                                }
                            }
                            if (!dev.isRevoked) {
                                SmallDeviceActionChip("Revoke", tint = Color(0xFFEF4444), icon = Icons.Default.Block) {
                                    viewModel.revokePairedDevice(dev.deviceId)
                                }
                            }
                            if (isPhone && !dev.isRevoked) {
                                SmallDeviceActionChip("Wake") {
                                    scope.launch {
                                        viewModel.showNotification(
                                            viewModel.connectManager.sendRemoteCommand(dev, "wake_screen").getOrElse { it.message ?: "Failed" }
                                        )
                                    }
                                }
                                SmallDeviceActionChip("Screenshot") {
                                    scope.launch {
                                        viewModel.showNotification(
                                            viewModel.connectManager.sendRemoteCommand(dev, "take_screenshot").getOrElse { it.message ?: "Failed" }
                                        )
                                    }
                                }
                                SmallDeviceActionChip("Battery") {
                                    scope.launch {
                                        viewModel.showNotification(
                                            viewModel.connectManager.sendRemoteCommand(dev, "battery_status").getOrElse { it.message ?: "Failed" }
                                        )
                                    }
                                }
                                SmallDeviceActionChip("Open ${multiAppToOpen.ifBlank { "Settings" }}") {
                                    scope.launch {
                                        viewModel.showNotification(
                                            viewModel.connectManager.sendRemoteCommand(dev, "open_app", multiAppToOpen.ifBlank { "Settings" }).getOrElse { it.message ?: "Failed" }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Multi-Phone Broadcast & Parallel Control Deck (3+ Phones)
            Text("3+ Phone Simultaneous Control", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = primaryText)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(surfaceColor)
                    .border(1.dp, borderColor, RoundedCornerShape(14.dp))
                    .padding(12.dp)
                    .testTag("multi_phone_broadcast_card")
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        listOf("all phones", "phone 1", "phone 2", "phone 3").forEach { preset ->
                            FilterChip(
                                selected = multiTargetFilter.equals(preset, ignoreCase = true),
                                onClick = { multiTargetFilter = preset },
                                label = { Text(preset.replaceFirstChar { it.uppercase() }, fontSize = 11.sp) }
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = multiTargetFilter,
                            onValueChange = { multiTargetFilter = it },
                            label = { Text("Target Phones (e.g. all three phones, gaming phone)", fontSize = 10.5.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = multiAppToOpen,
                            onValueChange = { multiAppToOpen = it },
                            label = { Text("Broadcast Open App", fontSize = 10.5.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { viewModel.dispatchMultiPhoneAction(multiTargetFilter, "open_app", multiAppToOpen) },
                            modifier = Modifier.testTag("broadcast_open_app_button")
                        ) {
                            Text("Open All", fontSize = 11.5.sp)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RemoteActionBtn(Icons.Default.WbSunny, "Wake All") {
                            viewModel.dispatchMultiPhoneAction(multiTargetFilter, "wake_screen")
                        }
                        RemoteActionBtn(Icons.Default.CameraAlt, "Screenshot All") {
                            viewModel.dispatchMultiPhoneAction(multiTargetFilter, "take_screenshot")
                        }
                        RemoteActionBtn(Icons.Default.BatteryChargingFull, "Battery All") {
                            viewModel.dispatchMultiPhoneAction(multiTargetFilter, "battery_status")
                        }
                        RemoteActionBtn(Icons.Default.UploadFile, "Broadcast File") {
                            broadcastFileAfterPick = true
                            fileSendPicker.launch(arrayOf("*/*"))
                        }
                    }

                    lastMultiReport?.let { summary ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF0C121B))
                                .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(10.dp))
                                .padding(10.dp)
                        ) {
                            Text(
                                summary.toReadableReport(),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFFCBD5E1)
                            )
                        }
                    }
                }
            }

            // PC Remote Control Deck
            Text("Windows PC Remote Control", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = primaryText)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RemoteActionBtn(Icons.AutoMirrored.Filled.VolumeDown, "Vol -") {
                    primaryOnlinePc?.let { pc ->
                        scope.launch { viewModel.showNotification(viewModel.connectManager.sendRemoteCommand(pc, "volume_down").getOrElse { it.message ?: "Error" }) }
                    } ?: viewModel.showNotification("No connected PC available")
                }
                RemoteActionBtn(Icons.AutoMirrored.Filled.VolumeOff, "Mute") {
                    primaryOnlinePc?.let { pc ->
                        scope.launch { viewModel.showNotification(viewModel.connectManager.sendRemoteCommand(pc, "mute").getOrElse { it.message ?: "Error" }) }
                    } ?: viewModel.showNotification("No connected PC available")
                }
                RemoteActionBtn(Icons.AutoMirrored.Filled.VolumeUp, "Vol +") {
                    primaryOnlinePc?.let { pc ->
                        scope.launch { viewModel.showNotification(viewModel.connectManager.sendRemoteCommand(pc, "volume_up").getOrElse { it.message ?: "Error" }) }
                    } ?: viewModel.showNotification("No connected PC available")
                }
                RemoteActionBtn(Icons.Default.PlayArrow, "Play/Pause") {
                    primaryOnlinePc?.let { pc ->
                        scope.launch { viewModel.showNotification(viewModel.connectManager.sendRemoteCommand(pc, "media_play_pause").getOrElse { it.message ?: "Error" }) }
                    } ?: viewModel.showNotification("No connected PC available")
                }
                RemoteActionBtn(Icons.Default.Lock, "Lock PC") {
                    primaryOnlinePc?.let { pc ->
                        scope.launch { viewModel.showNotification(viewModel.connectManager.sendRemoteCommand(pc, "lock_pc").getOrElse { it.message ?: "Error" }) }
                    } ?: viewModel.showNotification("No connected PC available")
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = openUrlInput,
                    onValueChange = { openUrlInput = it },
                    label = { Text("Open URL on PC", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = {
                    primaryOnlinePc?.let { pc ->
                        scope.launch {
                            viewModel.showNotification(
                                viewModel.connectManager.sendRemoteCommand(pc, "open_url", openUrlInput).getOrElse { it.message ?: "Failed" }
                            )
                        }
                    } ?: viewModel.showNotification("Connect a Windows PC first")
                }) {
                    Text("Open", fontSize = 12.sp)
                }
            }

            // Screen Streaming (MediaProjection Foreground Service)
            Text("Live Screen Stream (Phone -> PC)", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = primaryText)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(surfaceColor)
                    .border(1.dp, if (streamStatus.isStreaming) Color(0xFF22C55E) else borderColor, RoundedCornerShape(14.dp))
                    .padding(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (streamStatus.isStreaming) "LIVE · ${streamStatus.statusMessage} (${streamStatus.framesCaptured} frames)"
                        else "Status: ${streamStatus.statusMessage}",
                        fontSize = 12.sp,
                        color = if (streamStatus.isStreaming) Color(0xFF4ADE80) else secondaryText
                    )
                    if (streamStatus.isStreaming) {
                        Button(
                            onClick = { SwiftScreenStreamService.stop(context) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                            modifier = Modifier.fillMaxWidth().testTag("stop_screen_stream_button")
                        ) {
                            Icon(Icons.Default.StopScreenShare, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Stop Screen Share")
                        }
                    } else {
                        Button(
                            onClick = {
                                val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                projectionLauncher.launch(mpm.createScreenCaptureIntent())
                            },
                            modifier = Modifier.fillMaxWidth().testTag("start_screen_stream_button")
                        ) {
                            Icon(Icons.Default.Cast, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Start Screen Share (OS Consent)")
                        }
                    }
                }
            }

            // Chunked File Transfer
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Chunked File Transfer (SHA-256)", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = primaryText)
                OutlinedButton(onClick = {
                    broadcastFileAfterPick = false
                    fileSendPicker.launch(arrayOf("*/*"))
                }) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Send File", fontSize = 11.5.sp)
                }
            }
            transfers.take(4).forEach { rec ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(surfaceColor)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${rec.fileName} -> ${rec.targetDeviceName}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
                        Text(rec.status.label, fontSize = 11.sp, color = if (rec.status == SwiftTransferStatus.COMPLETED) Color(0xFF4ADE80) else Color(0xFF38BDF8))
                    }
                    LinearProgressIndicator(
                        progress = { (rec.transferredBytes.toFloat() / rec.totalBytes.coerceAtLeast(1L)).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "${rec.transferredBytes / 1024} KB / ${rec.totalBytes / 1024} KB · ${rec.speedBytesPerSec / 1024} KB/s · SHA-256 ${if (rec.sha256Verified) "Verified" else "Pending"}",
                        fontSize = 10.sp,
                        color = secondaryText
                    )
                }
            }

            // Steam Companion Card
            Text("Steam & Remote Play Companion", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = primaryText)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(surfaceColor)
                    .border(1.dp, borderColor, RoundedCornerShape(14.dp))
                    .padding(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Android Steam Link: ${if (steamStatus.steamLinkInstalled) "Installed" else "Not Installed"} · PC Steam: ${if (steamStatus.pairedPcSteamDetected) "Detected" else "Standby"}",
                        fontSize = 12.sp,
                        color = secondaryText
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val res = viewModel.connectManager.launchSteamLinkOrPlayStore()
                                if (res.isFailure) viewModel.showNotification(res.exceptionOrNull()?.message ?: "Install Steam Link from Google Play")
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.SportsEsports, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open Steam Link", fontSize = 11.5.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                primaryOnlinePc?.let { pc ->
                                    scope.launch {
                                        viewModel.showNotification(
                                            viewModel.connectManager.sendRemoteCommand(pc, "steam_big_picture").getOrElse { it.message ?: "PC unreachable" }
                                        )
                                    }
                                } ?: viewModel.showNotification("Connect a Windows PC first")
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("PC Big Picture", fontSize = 11.5.sp)
                        }
                    }
                }
            }

            // Collapsed Advanced Manual LAN / Pairing Code Section (Secondary Fallback)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(surfaceColor)
                    .border(1.dp, borderColor, RoundedCornerShape(14.dp))
                    .padding(12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAdvancedManualPairing = !showAdvancedManualPairing }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Advanced: Manual Wi-Fi Pairing (Optional)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
                        Text("Only needed if offline without cloud relay sync", fontSize = 10.5.sp, color = secondaryText)
                    }
                    Icon(
                        imageVector = if (showAdvancedManualPairing) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = "Toggle manual pairing",
                        tint = secondaryText
                    )
                }

                AnimatedVisibility(visible = showAdvancedManualPairing) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 10.dp)) {
                        pairing?.let { session ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF131924))
                                    .border(1.dp, Color(0xFF38BDF8), RoundedCornerShape(12.dp))
                                    .padding(10.dp)
                            ) {
                                DeterministicQrMatrix(payload = session.qrPayload, modifier = Modifier.size(64.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Local Pairing Code (5m)", fontSize = 11.sp, color = Color(0xFF94A3B8))
                                    Text(
                                        session.sixDigitCode.chunked(3).joinToString(" "),
                                        fontSize = 22.sp,
                                        fontWeight = FontWeight.Black,
                                        fontFamily = FontFamily.Monospace,
                                        color = Color(0xFF38BDF8)
                                    )
                                    Text("LAN Hint: ${session.localEndpointHint}", fontSize = 10.sp, color = Color(0xFFCBD5E1))
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch { viewModel.connectManager.createPairingCode() }
                                    pairTargetAndroid = false
                                    lanPortInput = SwiftConnectManager.DEFAULT_LAN_PORT.toString()
                                    aliasInput = ""
                                    showPairDialog = true
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Pair PC by IP", fontSize = 11.5.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    pairTargetAndroid = true
                                    lanPortInput = SwiftPhoneLanAgent.DEFAULT_PHONE_AGENT_PORT.toString()
                                    aliasInput = "Phone ${androidPhones.size + 2}"
                                    showPairDialog = true
                                },
                                modifier = Modifier.weight(1f).testTag("pair_peer_phone_button")
                            ) {
                                Text("Pair Peer Phone", fontSize = 11.5.sp)
                            }
                        }

                        OutlinedTextField(
                            value = hubRelayInput,
                            onValueChange = { hubRelayInput = it },
                            label = { Text("SWIFT Relay WebSocket (wss://.../v1/hub)", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("hub_relay_url_input")
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { viewModel.connectHubRelay(hubRelayInput) },
                                modifier = Modifier.weight(1f).testTag("connect_hub_relay_button")
                            ) {
                                Text("Connect Relay", fontSize = 11.5.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    hubRelayInput = ""
                                    viewModel.disconnectHubRelay()
                                },
                                modifier = Modifier.weight(1f).testTag("disconnect_hub_relay_button")
                            ) {
                                Text("Disconnect", fontSize = 11.5.sp)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPairDialog) {
        AlertDialog(
            onDismissRequest = { showPairDialog = false },
            title = { Text(if (pairTargetAndroid) "Pair Peer Android Phone" else "Pair Windows PC Companion") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !pairTargetAndroid,
                            onClick = {
                                pairTargetAndroid = false
                                lanPortInput = SwiftConnectManager.DEFAULT_LAN_PORT.toString()
                            },
                            label = { Text("Windows PC (:57420)") }
                        )
                        FilterChip(
                            selected = pairTargetAndroid,
                            onClick = {
                                pairTargetAndroid = true
                                lanPortInput = SwiftPhoneLanAgent.DEFAULT_PHONE_AGENT_PORT.toString()
                            },
                            label = { Text("Android Phone (:57421)") }
                        )
                    }
                    OutlinedTextField(
                        value = lanIpInput,
                        onValueChange = { raw ->
                            if (raw.contains(":")) {
                                val fallback = if (pairTargetAndroid) SwiftPhoneLanAgent.DEFAULT_PHONE_AGENT_PORT else SwiftConnectManager.DEFAULT_LAN_PORT
                                val (parsedIp, parsedPort) = SwiftConnectManager.parseHostAndPort(raw, lanPortInput.toIntOrNull() ?: fallback)
                                lanIpInput = parsedIp
                                lanPortInput = parsedPort.toString()
                            } else {
                                lanIpInput = raw.trim()
                            }
                        },
                        label = { Text("Device Local IP (e.g. 192.168.1.42)") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = lanPortInput,
                        onValueChange = { lanPortInput = it.filter(Char::isDigit).take(5) },
                        label = { Text(if (pairTargetAndroid) "Port (57421)" else "Port (57420)") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = aliasInput,
                        onValueChange = { aliasInput = it },
                        label = { Text("Custom Alias (e.g. Phone 2, Gaming Phone)") },
                        singleLine = true
                    )
                    if (!pairTargetAndroid) {
                        OutlinedTextField(
                            value = pairingCodeInput,
                            onValueChange = { pairingCodeInput = it.filter(Char::isDigit).take(6) },
                            label = { Text("6-Digit Code from PC") },
                            singleLine = true
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val code = if (pairTargetAndroid) "" else pairingCodeInput.ifBlank { pairing?.sixDigitCode.orEmpty() }
                    val defaultPort = if (pairTargetAndroid) SwiftPhoneLanAgent.DEFAULT_PHONE_AGENT_PORT else SwiftConnectManager.DEFAULT_LAN_PORT
                    val (cleanIp, cleanPort) = SwiftConnectManager.parseHostAndPort(
                        lanIpInput,
                        lanPortInput.toIntOrNull() ?: defaultPort
                    )
                    scope.launch {
                        val res = viewModel.connectManager.pairByLanEndpoint(
                            hostIp = cleanIp,
                            port = cleanPort,
                            sixDigitCode = code,
                            aliasName = aliasInput
                        )
                        res.onSuccess {
                            viewModel.showNotification("Paired with ${it.displayLabel()}")
                            showPairDialog = false
                        }.onFailure { err ->
                            viewModel.showNotification(err.message ?: "Pairing failed")
                        }
                    }
                }) { Text("Pair Now") }
            },
            dismissButton = {
                TextButton(onClick = { showPairDialog = false }) { Text("Close") }
            }
        )
    }

    if (renameLocalPhoneOpen) {
        AlertDialog(
            onDismissRequest = { renameLocalPhoneOpen = false },
            title = { Text("Set This Phone's Alias") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("e.g. Phone 1, Primary, Work Phone") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.renameLocalPhoneAlias(renameText)
                    viewModel.refreshPairedFleet()
                    renameLocalPhoneOpen = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renameLocalPhoneOpen = false }) { Text("Cancel") }
            }
        )
    }

    showRenameDialogForDevice?.let { targetDev ->
        AlertDialog(
            onDismissRequest = { showRenameDialogForDevice = null },
            title = { Text("Rename ${targetDev.deviceName}") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("Alias (e.g. Phone 2, Gaming Phone)") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.renamePairedDeviceAlias(targetDev.deviceId, renameText)
                    showRenameDialogForDevice = null
                }) { Text("Save Alias") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialogForDevice = null }) { Text("Cancel") }
            }
        )
    }

    showDetailsDialogForDevice?.let { dev ->
        AlertDialog(
            onDismissRequest = { showDetailsDialogForDevice = null },
            title = { Text(dev.displayLabel()) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Device Model: ${dev.deviceName}", fontSize = 12.5.sp)
                    Text("Platform / OS: ${dev.platform.uppercase()} ${dev.osVersion}", fontSize = 12.5.sp)
                    Text("App Version: ${dev.appVersion}", fontSize = 12.5.sp)
                    Text("Status: ${dev.connectionStatusLabel.ifBlank { dev.transportMode.label }}", fontSize = 12.5.sp)
                    Text("LAN Endpoint: ${dev.localIp.ifBlank { "Cloud Relay Only" }}:${dev.lanPort}", fontSize = 12.5.sp)
                    if (dev.permissionsSummary.isNotBlank()) {
                        Text("Permissions: ${dev.permissionsSummary}", fontSize = 12.sp)
                    }
                    if (dev.capabilitiesCsv.isNotBlank()) {
                        Text("Capabilities: ${dev.capabilitiesCsv}", fontSize = 11.5.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDetailsDialogForDevice = null }) { Text("Done") }
            }
        )
    }
}

@Composable
private fun StatusChip(
    label: String,
    tint: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(tint.copy(alpha = 0.14f))
            .border(1.dp, tint.copy(alpha = 0.45f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(13.dp))
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = tint)
    }
}

@Composable
private fun SmallDeviceActionChip(
    label: String,
    tint: Color = Color(0xFFE2E8F0),
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF1F2736))
            .border(1.dp, tint.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(13.dp))
        }
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = tint)
    }
}

@Composable
private fun RemoteActionBtn(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    OutlinedButton(onClick = onClick, shape = RoundedCornerShape(12.dp)) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(label, fontSize = 11.5.sp)
    }
}

@Composable
private fun DeterministicQrMatrix(payload: String, modifier: Modifier = Modifier) {
    val cells = 11
    val bits = remember(payload) {
        val hash = payload.fold(17L) { acc, c -> acc * 31L + c.code }
        BooleanArray(cells * cells) { idx ->
            val r = idx / cells
            val c = idx % cells
            val finder = (r < 3 && c < 3) || (r < 3 && c >= cells - 3) || (r >= cells - 3 && c < 3)
            finder || (((hash shr (idx % 32)) xor idx.toLong()) and 1L) == 1L
        }
    }
    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White)
            .padding(4.dp)
    ) {
        val cellSize = size.width / cells
        for (r in 0 until cells) {
            for (c in 0 until cells) {
                if (bits[r * cells + c]) {
                    drawRect(
                        color = Color(0xFF0A0D12),
                        topLeft = Offset(c * cellSize, r * cellSize),
                        size = Size(cellSize, cellSize)
                    )
                }
            }
        }
    }
}
