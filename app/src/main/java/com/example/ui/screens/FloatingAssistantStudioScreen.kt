package com.example.ui.screens

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.CloudSyncStatus
import com.example.system.AssistantOverlayState
import com.example.system.FloatingCustomizationSettings
import com.example.system.SwiftFloatingPreferences
import com.example.ui.SwiftMainViewModel
import com.example.ui.theme.btnBounce
import com.example.ui.theme.syncPulse
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FloatingAssistantStudioScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val syncState by viewModel.syncState.collectAsState()

    val savedSettings = remember { SwiftFloatingPreferences.loadSettings(context) }
    val savedCustomBitmap = remember {
        SwiftFloatingPreferences.loadCustomFloatingIconBitmap(context, savedSettings.customImageUri)
    }

    var currentSettings by remember { mutableStateOf(savedSettings) }
    var draftCustomBitmap by remember { mutableStateOf<Bitmap?>(savedCustomBitmap) }
    var pendingClearCustomIcon by remember { mutableStateOf(false) }

    var selectedTab by remember { mutableIntStateOf(0) }
    var previewState by remember { mutableStateOf(AssistantOverlayState.IDLE) }
    var showPanelPreview by remember { mutableStateOf(false) }
    var previewSyncPulse by remember { mutableStateOf(false) }
    var showResetConfirmDialog by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }

    val iconPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val bmp = SwiftFloatingPreferences.decodeFloatingIconBitmapFromUri(context, uri)
            if (bmp != null) {
                draftCustomBitmap = bmp
                pendingClearCustomIcon = false
                currentSettings = currentSettings.copy(
                    iconMode = "CUSTOM_IMAGE",
                    useCustomImage = true,
                    presetName = "Custom"
                )
                Toast.makeText(context, "Icon staged! Tap Save & Apply to activate.", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Unable to decode selected image", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val discardAndExit: () -> Unit = {
        currentSettings = savedSettings
        draftCustomBitmap = savedCustomBitmap
        pendingClearCustomIcon = false
        onBack()
    }

    BackHandler(onBack = discardAndExit)

    val tabs = listOf(
        "Presets",
        "Bubble & Icon",
        "Background",
        "Outline",
        "States",
        "HUD Panel"
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            "Floating Assistant Studio",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            "Personalize Floating Bubble & Interaction Console",
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 11.sp,
                            color = Color.Gray
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = discardAndExit,
                        modifier = Modifier.testTag("floating_studio_back")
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
                        onClick = { showResetConfirmDialog = true },
                        modifier = Modifier.testTag("floating_studio_reset")
                    ) {
                        Icon(
                            Icons.Default.RestartAlt,
                            contentDescription = "Reset to Default",
                            tint = Color.Gray
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            // Action Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = discardAndExit,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("floating_studio_cancel")
                ) {
                    Text("Cancel")
                }

                Button(
                    enabled = !isSaving,
                    onClick = {
                        isSaving = true
                        scope.launch {
                            val success = viewModel.saveFloatingCustomization(
                                context = context,
                                settings = currentSettings,
                                stagedBitmap = if (currentSettings.iconMode == "CUSTOM_IMAGE") draftCustomBitmap else null,
                                clearCustomBitmap = pendingClearCustomIcon
                            )
                            isSaving = false
                            if (success) {
                                Toast.makeText(context, "Customization saved and synced!", Toast.LENGTH_SHORT).show()
                                viewModel.showNotification("Floating assistant updated")
                                onBack()
                            } else {
                                Toast.makeText(context, "Failed to save settings", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.Black
                    ),
                    modifier = Modifier
                        .weight(1.5f)
                        .btnBounce()
                        .testTag("floating_studio_save")
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (isSaving) "Saving..." else "Save & Apply", fontWeight = FontWeight.Bold)
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            // 1. LIVE STICKY PREVIEW CARD
            LiveAssistantPreviewCard(
                settings = currentSettings,
                customBitmap = draftCustomBitmap,
                isSyncPulsing = previewSyncPulse || syncState.status == CloudSyncStatus.SYNCING,
                previewSyncPulse = previewSyncPulse,
                onToggleSyncPulse = { previewSyncPulse = !previewSyncPulse },
                activeState = previewState,
                showPanel = showPanelPreview,
                onStateSelected = { previewState = it },
                onTogglePanel = { showPanelPreview = !showPanelPreview }
            )

            // 2. CATEGORY TABS
            ScrollableTabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary,
                edgePadding = 12.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                tabs.forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        text = {
                            Text(
                                title,
                                fontSize = 12.sp,
                                fontWeight = if (selectedTab == index) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    )
                }
            }

            // 3. TAB CONTENT
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                when (selectedTab) {
                    0 -> PresetsTab(currentSettings) { preset ->
                        currentSettings = preset
                        if (preset.iconMode != "CUSTOM_IMAGE") {
                            pendingClearCustomIcon = false
                        }
                    }
                    1 -> BubbleAndIconTab(
                        settings = currentSettings,
                        hasCustomBitmap = draftCustomBitmap != null,
                        onUploadIconClick = {
                            iconPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        onRemoveCustomBitmap = {
                            draftCustomBitmap = null
                            pendingClearCustomIcon = true
                            currentSettings = currentSettings.copy(
                                iconMode = "GLYPH",
                                useCustomImage = false,
                                customImageUri = null,
                                presetName = "Custom"
                            )
                        },
                        onUpdate = { currentSettings = it }
                    )
                    2 -> BackgroundTab(currentSettings) { currentSettings = it }
                    3 -> OutlineTab(currentSettings) { currentSettings = it }
                    4 -> StatesTab(currentSettings) { currentSettings = it }
                    5 -> HudPanelTab(currentSettings) { currentSettings = it }
                }
                Spacer(modifier = Modifier.height(30.dp))
            }
        }
    }

    if (showResetConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showResetConfirmDialog = false },
            title = { Text("Reset Preview to Defaults?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "This resets your current draft preview to Original SWIFT defaults. Your saved floating bubble won't change unless you tap Save & Apply — tap Cancel anytime to keep your previous look.",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        currentSettings = SwiftFloatingPreferences.defaultSettings()
                        draftCustomBitmap = null
                        pendingClearCustomIcon = true
                        showResetConfirmDialog = false
                        Toast.makeText(context, "Draft reset to defaults (tap Save to apply)", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.testTag("floating_studio_reset_confirm")
                ) {
                    Text("Reset Draft")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showResetConfirmDialog = false },
                    modifier = Modifier.testTag("floating_studio_reset_dismiss")
                ) {
                    Text("Keep Editing")
                }
            }
        )
    }
}

// ==========================================
// 1. LIVE PREVIEW CARD
// ==========================================
@Composable
private fun LiveAssistantPreviewCard(
    settings: FloatingCustomizationSettings,
    customBitmap: Bitmap?,
    isSyncPulsing: Boolean,
    previewSyncPulse: Boolean,
    onToggleSyncPulse: () -> Unit,
    activeState: AssistantOverlayState,
    showPanel: Boolean,
    onStateSelected: (AssistantOverlayState) -> Unit,
    onTogglePanel: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF0F1218)),
        shape = RoundedCornerShape(16.dp),
        border = CardDefaults.outlinedCardBorder().copy(brush = Brush.horizontalGradient(listOf(Color(0xFF1E293B), Color(0xFF334155))))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "LIVE PREVIEW",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color(0xFF38BDF8),
                    letterSpacing = 1.sp
                )

                Text(
                    if (showPanel) "Tap bubble to close panel" else "Tap bubble to test panel",
                    fontSize = 10.sp,
                    color = Color.Gray
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // PREVIEW STAGE
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (showPanel) 240.dp else 120.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF05070A))
                    .border(1.dp, Color(0xFF1E232E), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    // FLOATING BUBBLE PREVIEW
                    PreviewBubbleView(
                        settings = settings,
                        customBitmap = customBitmap,
                        isSyncPulsing = isSyncPulsing,
                        activeState = activeState,
                        onClick = onTogglePanel
                    )

                    // EXPANDED HUD PREVIEW
                    AnimatedVisibility(visible = showPanel) {
                        Spacer(modifier = Modifier.height(14.dp))
                        PreviewHudView(settings = settings)
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Test State Visuals:",
                    fontSize = 10.sp,
                    color = Color.Gray
                )
                FilterChip(
                    selected = previewSyncPulse,
                    onClick = onToggleSyncPulse,
                    label = { Text("Test Sync Pulse", fontSize = 10.sp) }
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AssistantOverlayState.values().forEach { state ->
                    val isSelected = activeState == state
                    FilterChip(
                        selected = isSelected,
                        onClick = { onStateSelected(state) },
                        label = { Text(state.name.replace("_", " "), fontSize = 10.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF38BDF8).copy(alpha = 0.2f),
                            selectedLabelColor = Color(0xFF38BDF8)
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewBubbleView(
    settings: FloatingCustomizationSettings,
    customBitmap: Bitmap?,
    isSyncPulsing: Boolean,
    activeState: AssistantOverlayState,
    onClick: () -> Unit
) {
    val bubbleShape: Shape = when (settings.bubbleShape.uppercase()) {
        "CIRCLE" -> CircleShape
        "ROUNDED_SQUARE", "SQUIRCLE" -> RoundedCornerShape(settings.bubbleCornerRadiusDp.dp)
        else -> RoundedCornerShape(0.dp)
    }

    val stateColorHex = when (activeState) {
        AssistantOverlayState.IDLE -> settings.idleOutlineColor
        AssistantOverlayState.WAKE_DETECTED -> settings.wakeDetectedOutlineColor
        AssistantOverlayState.LISTENING -> settings.listeningOutlineColor
        AssistantOverlayState.PROCESSING -> settings.processingOutlineColor
        AssistantOverlayState.SPEAKING -> settings.speakingOutlineColor
        AssistantOverlayState.ERROR -> settings.errorOutlineColor
    }

    val strokeColor by animateColorAsState(
        targetValue = try { Color(android.graphics.Color.parseColor(stateColorHex)) } catch (e: Exception) { Color(0xFF38BDF8) },
        animationSpec = tween(250),
        label = "stroke_color"
    )

    val bgColor = try {
        val base = Color(android.graphics.Color.parseColor(settings.bubbleBgColor))
        base.copy(alpha = settings.bubbleBgOpacity.coerceIn(0.1f, 1f))
    } catch (e: Exception) {
        Color(0xFF0F1115)
    }

    val brush = if (settings.useGradient) {
        val start = try { Color(android.graphics.Color.parseColor(settings.gradientStartColor)) } catch (e: Exception) { Color(0xFF0F1115) }
        val end = try { Color(android.graphics.Color.parseColor(settings.gradientEndColor)) } catch (e: Exception) { Color(0xFF1E2430) }
        when (settings.gradientDirection.uppercase()) {
            "HORIZONTAL" -> Brush.horizontalGradient(listOf(start, end))
            else -> Brush.verticalGradient(listOf(start, end))
        }
    } else {
        Brush.linearGradient(listOf(bgColor, bgColor))
    }

    val bubbleSize = settings.imageSizeDp.coerceIn(40, 90).dp

    Box(
        modifier = Modifier
            .size(bubbleSize)
            .syncPulse(isSyncPulsing)
            .shadow(
                elevation = (settings.panelShadowElevationDp / 2).dp,
                shape = bubbleShape,
                ambientColor = strokeColor,
                spotColor = strokeColor
            )
            .clip(bubbleShape)
            .background(brush)
            .then(
                if (settings.outlineEnabled) {
                    Modifier.border(settings.outlineThicknessDp.dp, strokeColor, bubbleShape)
                } else Modifier
            )
            .clickable { onClick() }
            .btnBounce(),
        contentAlignment = Alignment.Center
    ) {
        val mode = settings.iconMode.uppercase()
        if (mode == "CUSTOM_IMAGE" && customBitmap != null) {
            Image(
                bitmap = customBitmap.asImageBitmap(),
                contentDescription = "Custom Floating Icon",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(settings.imageOpacity)
                    .scale(settings.imageScale)
            )
        } else if (mode == "LOGO") {
            Image(
                painter = painterResource(id = R.drawable.swift_logo),
                contentDescription = "SWIFT Brand Logo",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(10.dp)
                    .alpha(settings.imageOpacity)
                    .scale(settings.imageScale)
            )
        } else {
            val textColor = try { Color(android.graphics.Color.parseColor(settings.textColor)) } catch (e: Exception) { Color.White }
            Text(
                text = settings.customIconName.ifBlank { "SW" },
                color = textColor,
                fontSize = (15f * settings.fontScale).sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier
                    .alpha(settings.imageOpacity)
                    .scale(settings.imageScale)
            )
        }
    }
}

@Composable
private fun PreviewHudView(settings: FloatingCustomizationSettings) {
    val panelBg = try {
        val base = Color(android.graphics.Color.parseColor(settings.panelBgColor))
        base.copy(alpha = settings.panelBgOpacity.coerceIn(0.2f, 1f))
    } catch (e: Exception) {
        Color(0xFF0D0F14).copy(alpha = 0.94f)
    }

    val panelStroke = try { Color(android.graphics.Color.parseColor(settings.panelOutlineColor)) } catch (e: Exception) { Color(0xFF263238) }
    val micColor = try { Color(android.graphics.Color.parseColor(settings.micButtonColor)) } catch (e: Exception) { Color(0xFF38BDF8) }
    val sendColor = try { Color(android.graphics.Color.parseColor(settings.sendButtonColor)) } catch (e: Exception) { Color(0xFF22C55E) }

    Card(
        modifier = Modifier
            .fillMaxWidth((settings.panelWidthPercent).coerceIn(0.7f, 0.96f))
            .shadow(settings.panelShadowElevationDp.dp, RoundedCornerShape(settings.panelCornerRadiusDp.dp)),
        shape = RoundedCornerShape(settings.panelCornerRadiusDp.dp),
        colors = CardDefaults.cardColors(containerColor = panelBg),
        border = if (settings.panelOutlineEnabled) CardDefaults.outlinedCardBorder().copy(
            width = settings.panelOutlineThicknessDp.dp,
            brush = Brush.linearGradient(listOf(panelStroke, panelStroke))
        ) else null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "⚡ SWIFT Assistant",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
                Text("✕", color = Color.Gray, fontSize = 12.sp)
            }

            Text(
                "Say \"Swift\" or type your command...",
                color = Color(0xFF94A3B8),
                fontSize = 11.sp,
                modifier = Modifier.padding(vertical = 6.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(32.dp)
                        .clip(RoundedCornerShape(settings.buttonCornerRadiusDp.dp))
                        .background(Color(0xFF151821))
                        .border(1.dp, Color(0xFF263238), RoundedCornerShape(settings.buttonCornerRadiusDp.dp))
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text("Ask anything...", color = Color.Gray, fontSize = 11.sp)
                }

                Spacer(modifier = Modifier.width(6.dp))

                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(settings.buttonCornerRadiusDp.dp))
                        .background(micColor),
                    contentAlignment = Alignment.Center
                ) {
                    Text("🎙️", fontSize = 12.sp)
                }

                Spacer(modifier = Modifier.width(4.dp))

                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(settings.buttonCornerRadiusDp.dp))
                        .background(sendColor),
                    contentAlignment = Alignment.Center
                ) {
                    Text("➤", fontSize = 12.sp, color = Color.Black)
                }
            }
        }
    }
}

// ==========================================
// 2. TAB 0: PRESETS
// ==========================================
@Composable
private fun PresetsTab(
    settings: FloatingCustomizationSettings,
    onUpdate: (FloatingCustomizationSettings) -> Unit
) {
    Text(
        "Ready-Made Customization Presets",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onBackground
    )
    Text(
        "Select a baseline style. You can freely edit and refine any attribute below.",
        style = MaterialTheme.typography.bodySmall,
        fontSize = 12.sp,
        color = Color.Gray
    )

    Spacer(modifier = Modifier.height(14.dp))

    val presets = listOf(
        "Original SWIFT" to "Classic dark slate, vibrant sky blue outline (#38BDF8), circular HUD.",
        "Minimal" to "Ultra-compact rounded square, sleek black, graphite accent (#334155).",
        "Transparent" to "Translucent acrylic squircle, cyan glow, frosted panel transparency.",
        "Dark" to "Matte midnight black, crisp white borders, high-contrast typography.",
        "Light" to "Crisp snow white, charcoal border, dark glyphs for bright wallpapers.",
        "Glass" to "Dual-tone frosted glass gradient with electric cyan state glow."
    )

    presets.forEach { (name, desc) ->
        val isSelected = settings.presetName.equals(name, ignoreCase = true)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 5.dp)
                .clickable {
                    val newPreset = SwiftFloatingPreferences.getPreset(name)
                    onUpdate(newPreset)
                }
                .btnBounce(),
            colors = CardDefaults.cardColors(
                containerColor = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface
            ),
            shape = RoundedCornerShape(12.dp),
            border = if (isSelected) CardDefaults.outlinedCardBorder().copy(
                width = 2.dp,
                brush = Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primary))
            ) else CardDefaults.outlinedCardBorder()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                    Text(desc, style = MaterialTheme.typography.bodySmall, fontSize = 11.sp, color = Color.Gray)
                }
                if (isSelected) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = "Selected",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

// ==========================================
// 3. TAB 1: BUBBLE & ICON
// ==========================================
@Composable
private fun BubbleAndIconTab(
    settings: FloatingCustomizationSettings,
    hasCustomBitmap: Boolean,
    onUploadIconClick: () -> Unit,
    onRemoveCustomBitmap: () -> Unit,
    onUpdate: (FloatingCustomizationSettings) -> Unit
) {
    SectionHeader("Bubble Shape")
    val shapes = listOf("CIRCLE", "ROUNDED_SQUARE", "SQUIRCLE", "SQUARE")
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        shapes.forEach { shape ->
            val isSelected = settings.bubbleShape.equals(shape, ignoreCase = true)
            FilterChip(
                selected = isSelected,
                onClick = { onUpdate(settings.copy(bubbleShape = shape, presetName = "Custom")) },
                label = { Text(shape.replace("_", " "), fontSize = 11.sp) },
                modifier = Modifier.weight(1f)
            )
        }
    }

    if (settings.bubbleShape != "CIRCLE" && settings.bubbleShape != "SQUARE") {
        Spacer(modifier = Modifier.height(12.dp))
        SliderSetting(
            title = "Corner Radius",
            value = settings.bubbleCornerRadiusDp.toFloat(),
            range = 4f..48f,
            unit = "dp",
            onValueChange = { onUpdate(settings.copy(bubbleCornerRadiusDp = it.roundToInt(), presetName = "Custom")) }
        )
    }

    Spacer(modifier = Modifier.height(16.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Spacer(modifier = Modifier.height(16.dp))

    SectionHeader("Floating App Icon Mode")
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = settings.iconMode == "GLYPH",
            onClick = { onUpdate(settings.copy(iconMode = "GLYPH", useCustomImage = false, presetName = "Custom")) },
            label = { Text("SW & Glyphs", fontSize = 11.sp) },
            modifier = Modifier.weight(1f).testTag("icon_mode_glyph")
        )
        FilterChip(
            selected = settings.iconMode == "LOGO",
            onClick = { onUpdate(settings.copy(iconMode = "LOGO", useCustomImage = false, presetName = "Custom")) },
            label = { Text("SWIFT Logo", fontSize = 11.sp) },
            modifier = Modifier.weight(1f).testTag("icon_mode_logo")
        )
        FilterChip(
            selected = settings.iconMode == "CUSTOM_IMAGE",
            onClick = {
                if (hasCustomBitmap) {
                    onUpdate(settings.copy(iconMode = "CUSTOM_IMAGE", useCustomImage = true, presetName = "Custom"))
                } else {
                    onUploadIconClick()
                }
            },
            label = { Text("Custom Photo", fontSize = 11.sp) },
            modifier = Modifier.weight(1f).testTag("icon_mode_custom")
        )
    }

    Spacer(modifier = Modifier.height(10.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Button(
            onClick = onUploadIconClick,
            modifier = Modifier.weight(1f).testTag("upload_floating_icon_button")
        ) {
            Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(if (hasCustomBitmap) "Change Uploaded Icon" else "Upload Floating Icon", fontSize = 12.sp)
        }
        if (hasCustomBitmap) {
            OutlinedButton(
                onClick = onRemoveCustomBitmap,
                border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.6f)),
                modifier = Modifier.testTag("remove_floating_icon_button")
            ) {
                Icon(Icons.Default.DeleteOutline, contentDescription = "Remove custom floating icon", tint = Color(0xFFEF4444), modifier = Modifier.size(18.dp))
            }
        }
    }

    Spacer(modifier = Modifier.height(14.dp))
    SectionHeader("Monogram & Glyph Badges")
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(SwiftFloatingPreferences.FLOATING_ICON_OPTIONS) { icon ->
            val isSelected = settings.iconMode == "GLYPH" && settings.customIconName == icon
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surface)
                    .border(
                        if (isSelected) 2.dp else 1.dp,
                        if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        CircleShape
                    )
                    .clickable {
                        onUpdate(
                            settings.copy(
                                iconMode = "GLYPH",
                                useCustomImage = false,
                                customIconName = icon,
                                presetName = "Custom"
                            )
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(icon, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }

    Spacer(modifier = Modifier.height(16.dp))

    SliderSetting(
        title = "Bubble Size",
        value = settings.imageSizeDp.toFloat(),
        range = 44f..90f,
        unit = "dp",
        onValueChange = { onUpdate(settings.copy(imageSizeDp = it.roundToInt(), presetName = "Custom")) }
    )

    SliderSetting(
        title = "Icon Opacity",
        value = settings.imageOpacity,
        range = 0.2f..1.0f,
        unit = "%",
        isPercentage = true,
        onValueChange = { onUpdate(settings.copy(imageOpacity = it, presetName = "Custom")) }
    )

    SliderSetting(
        title = "Icon Scale",
        value = settings.imageScale,
        range = 0.6f..1.6f,
        unit = "x",
        onValueChange = { onUpdate(settings.copy(imageScale = it, presetName = "Custom")) }
    )
}

// ==========================================
// 4. TAB 2: BACKGROUND & COLORS
// ==========================================
@Composable
private fun BackgroundTab(
    settings: FloatingCustomizationSettings,
    onUpdate: (FloatingCustomizationSettings) -> Unit
) {
    SectionHeader("Bubble Background Color")
    ColorPaletteGrid(
        selectedColor = settings.bubbleBgColor,
        onSelect = { onUpdate(settings.copy(bubbleBgColor = it, presetName = "Custom")) }
    )

    Spacer(modifier = Modifier.height(12.dp))
    SliderSetting(
        title = "Background Opacity",
        value = settings.bubbleBgOpacity,
        range = 0.1f..1.0f,
        unit = "%",
        isPercentage = true,
        onValueChange = { onUpdate(settings.copy(bubbleBgOpacity = it, presetName = "Custom")) }
    )

    Spacer(modifier = Modifier.height(16.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Spacer(modifier = Modifier.height(16.dp))

    ToggleSetting(
        title = "Enable Gradient Background",
        subtitle = "Smooth multi-color gradient transition across the bubble",
        checked = settings.useGradient,
        onCheckedChange = { onUpdate(settings.copy(useGradient = it, presetName = "Custom")) }
    )

    if (settings.useGradient) {
        Spacer(modifier = Modifier.height(12.dp))
        Text("Gradient Start Color:", fontSize = 11.sp, color = Color.Gray)
        ColorPaletteGrid(
            selectedColor = settings.gradientStartColor,
            onSelect = { onUpdate(settings.copy(gradientStartColor = it, presetName = "Custom")) }
        )

        Spacer(modifier = Modifier.height(12.dp))
        Text("Gradient End Color:", fontSize = 11.sp, color = Color.Gray)
        ColorPaletteGrid(
            selectedColor = settings.gradientEndColor,
            onSelect = { onUpdate(settings.copy(gradientEndColor = it, presetName = "Custom")) }
        )

        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("VERTICAL", "HORIZONTAL", "DIAGONAL").forEach { dir ->
                FilterChip(
                    selected = settings.gradientDirection.equals(dir, ignoreCase = true),
                    onClick = { onUpdate(settings.copy(gradientDirection = dir, presetName = "Custom")) },
                    label = { Text(dir, fontSize = 11.sp) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

// ==========================================
// 5. TAB 3: OUTLINE & STROKE
// ==========================================
@Composable
private fun OutlineTab(
    settings: FloatingCustomizationSettings,
    onUpdate: (FloatingCustomizationSettings) -> Unit
) {
    ToggleSetting(
        title = "Enable Bubble Outline",
        subtitle = "Draw a defined border around the assistant bubble",
        checked = settings.outlineEnabled,
        onCheckedChange = { onUpdate(settings.copy(outlineEnabled = it, presetName = "Custom")) }
    )

    if (settings.outlineEnabled) {
        Spacer(modifier = Modifier.height(14.dp))
        SectionHeader("Default Outline Color")
        ColorPaletteGrid(
            selectedColor = settings.outlineColor,
            onSelect = { onUpdate(settings.copy(outlineColor = it, presetName = "Custom")) }
        )

        Spacer(modifier = Modifier.height(12.dp))
        SliderSetting(
            title = "Stroke Thickness",
            value = settings.outlineThicknessDp.toFloat(),
            range = 1f..6f,
            unit = "dp",
            onValueChange = { onUpdate(settings.copy(outlineThicknessDp = it.roundToInt(), presetName = "Custom")) }
        )

        Spacer(modifier = Modifier.height(12.dp))
        ToggleSetting(
            title = "Dashed Outline",
            subtitle = "Stylized segmented border pattern",
            checked = settings.outlineDashed,
            onCheckedChange = { onUpdate(settings.copy(outlineDashed = it, presetName = "Custom")) }
        )
    }
}

// ==========================================
// 6. TAB 4: STATES COLORS
// ==========================================
@Composable
private fun StatesTab(
    settings: FloatingCustomizationSettings,
    onUpdate: (FloatingCustomizationSettings) -> Unit
) {
    Text(
        "Assistant State Outline Colors",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onBackground
    )
    Text(
        "Customize visual border indicators reflecting real microphone and assistant activity.",
        style = MaterialTheme.typography.bodySmall,
        fontSize = 12.sp,
        color = Color.Gray
    )

    Spacer(modifier = Modifier.height(16.dp))

    val stateConfigs = listOf(
        Triple("Idle State", settings.idleOutlineColor) { c: String -> settings.copy(idleOutlineColor = c) },
        Triple("Wake-Word Detected", settings.wakeDetectedOutlineColor) { c: String -> settings.copy(wakeDetectedOutlineColor = c) },
        Triple("Listening (Microphone Active)", settings.listeningOutlineColor) { c: String -> settings.copy(listeningOutlineColor = c) },
        Triple("Processing Speech", settings.processingOutlineColor) { c: String -> settings.copy(processingOutlineColor = c) },
        Triple("Speaking Response", settings.speakingOutlineColor) { c: String -> settings.copy(speakingOutlineColor = c) },
        Triple("Error / Timeout", settings.errorOutlineColor) { c: String -> settings.copy(errorOutlineColor = c) }
    )

    stateConfigs.forEach { (title, colorHex, updateFunc) ->
        SectionHeader(title)
        ColorPaletteGrid(
            selectedColor = colorHex,
            onSelect = { onUpdate(updateFunc(it).copy(presetName = "Custom")) }
        )
        Spacer(modifier = Modifier.height(12.dp))
    }
}

// ==========================================
// 7. TAB 5: HUD PANEL & CONTROLS
// ==========================================
@Composable
private fun HudPanelTab(
    settings: FloatingCustomizationSettings,
    onUpdate: (FloatingCustomizationSettings) -> Unit
) {
    SectionHeader("Interaction Console Panel Background")
    ColorPaletteGrid(
        selectedColor = settings.panelBgColor,
        onSelect = { onUpdate(settings.copy(panelBgColor = it, presetName = "Custom")) }
    )

    Spacer(modifier = Modifier.height(12.dp))
    SliderSetting(
        title = "Panel Opacity",
        value = settings.panelBgOpacity,
        range = 0.4f..1.0f,
        unit = "%",
        isPercentage = true,
        onValueChange = { onUpdate(settings.copy(panelBgOpacity = it, presetName = "Custom")) }
    )

    Spacer(modifier = Modifier.height(12.dp))
    SliderSetting(
        title = "Panel Width",
        value = settings.panelWidthPercent * 100f,
        range = 75f..96f,
        unit = "%",
        onValueChange = { onUpdate(settings.copy(panelWidthPercent = it / 100f, presetName = "Custom")) }
    )

    Spacer(modifier = Modifier.height(12.dp))
    SliderSetting(
        title = "Panel Corner Radius",
        value = settings.panelCornerRadiusDp.toFloat(),
        range = 8f..36f,
        unit = "dp",
        onValueChange = { onUpdate(settings.copy(panelCornerRadiusDp = it.roundToInt(), presetName = "Custom")) }
    )

    Spacer(modifier = Modifier.height(16.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Spacer(modifier = Modifier.height(16.dp))

    SectionHeader("Action Buttons Appearance")
    Text("Microphone Button Accent:", fontSize = 11.sp, color = Color.Gray)
    ColorPaletteGrid(
        selectedColor = settings.micButtonColor,
        onSelect = { onUpdate(settings.copy(micButtonColor = it, presetName = "Custom")) }
    )

    Spacer(modifier = Modifier.height(12.dp))
    Text("Send Button Accent:", fontSize = 11.sp, color = Color.Gray)
    ColorPaletteGrid(
        selectedColor = settings.sendButtonColor,
        onSelect = { onUpdate(settings.copy(sendButtonColor = it, presetName = "Custom")) }
    )

    Spacer(modifier = Modifier.height(12.dp))
    SliderSetting(
        title = "Drag Sensitivity",
        value = settings.dragSensitivity,
        range = 0.5f..2.0f,
        unit = "x",
        onValueChange = { onUpdate(settings.copy(dragSensitivity = it, presetName = "Custom")) }
    )

    Spacer(modifier = Modifier.height(12.dp))
    ToggleSetting(
        title = "Atmospheric Glow",
        subtitle = "Cast subtle neon radiance behind the floating bubble and panel",
        checked = settings.glowEnabled,
        onCheckedChange = { onUpdate(settings.copy(glowEnabled = it, presetName = "Custom")) }
    )
}

// ==========================================
// REUSABLE ATOMIC CONTROLS
// ==========================================

@Composable
private fun SectionHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(bottom = 6.dp)
    )
}

@Composable
private fun SliderSetting(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    unit: String,
    isPercentage: Boolean = false,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
            Text(
                if (isPercentage) "${(value * 100).roundToInt()}%" else "${String.format("%.1f", value)} $unit",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary
            )
        )
    }
}

@Composable
private fun ToggleSetting(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, fontSize = 11.sp, color = Color.Gray)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = MaterialTheme.colorScheme.primary)
        )
    }
}

@Composable
private fun ColorPaletteGrid(
    selectedColor: String,
    onSelect: (String) -> Unit
) {
    val palette = listOf(
        "#0F1115", "#000000", "#1E2430", "#38BDF8",
        "#22C55E", "#EAB308", "#F97316", "#EF4444",
        "#A855F7", "#EC4899", "#FFFFFF", "#64748B"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        palette.forEach { hex ->
            val color = try { Color(android.graphics.Color.parseColor(hex)) } catch (e: Exception) { Color.Gray }
            val isSelected = selectedColor.equals(hex, ignoreCase = true)
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(color)
                    .border(
                        if (isSelected) 3.dp else 1.dp,
                        if (isSelected) MaterialTheme.colorScheme.primary else Color.Gray.copy(alpha = 0.5f),
                        CircleShape
                    )
                    .clickable { onSelect(hex) },
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = "Selected",
                        tint = if (hex == "#FFFFFF") Color.Black else Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}
