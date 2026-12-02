package com.example.ui.screens

import android.app.Activity
import android.content.Context
import android.media.projection.MediaProjectionManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pending
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.ai.AiEngineProvider
import com.example.data.ai.AiProviderCategory
import com.example.data.ai.SwiftAiDiagnostics
import com.example.data.model.ChatImageItem
import com.example.data.model.ChatMessage
import com.example.data.model.SwiftLanguageCatalog
import com.example.system.AppIntegrationManager
import com.example.system.SwiftResearchEngine
import com.example.ui.ScreenDestination
import com.example.ui.SwiftMainViewModel
import com.example.ui.components.AttributedWebImageCard
import com.example.ui.components.ChatHistorySheet
import com.example.ui.components.MessageContextActionSheet
import com.example.ui.components.SwiftFullscreenCanvasDialog
import com.example.ui.components.SwiftImageEditorSheet
import com.example.ui.components.SwiftMarkdownRenderer
import com.example.ui.theme.animPopIn
import com.example.ui.theme.btnBounce
import com.example.util.AssistantVoiceState
import com.example.util.SwiftVoiceEngine
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit,
    onOpenDrawer: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messages by viewModel.messages.collectAsState()
    val chatThreads by viewModel.chatThreads.collectAsState()
    val deletedChatThreads by viewModel.deletedChatThreads.collectAsState()
    val activeThread by viewModel.activeThread.collectAsState()
    val activeThreadId by viewModel.activeThreadId.collectAsState()
    val openHistoryRequest by viewModel.openHistorySheetRequest.collectAsState()
    val voiceState by viewModel.voiceEngine.voiceState.collectAsState()
    val voicePrefs by viewModel.voicePreferences.collectAsState()
    val autoSpeak by viewModel.autoSpeakResponses.collectAsState()
    val elevenLabsVoices by viewModel.elevenLabsVoices.collectAsState()
    val isAiLoading by viewModel.isAiLoading.collectAsState()
    val aiDiag by viewModel.aiDiagnostics.collectAsState()
    val networkStatus by viewModel.networkStatus.collectAsState()
    val libraryItems by viewModel.libraryManager.items.collectAsState()
    val pendingAutomation by viewModel.pendingAutomationPlan.collectAsState()
    val pendingActionConfirm by viewModel.pendingActionConfirmation.collectAsState()
    val pendingDeviceConsent by viewModel.pendingDeviceConsent.collectAsState()
    val activeHolds by viewModel.activeHolds.collectAsState()
    val activeEditImage by viewModel.activeEditImage.collectAsState()
    val fullscreenCanvas by viewModel.fullscreenWritingCanvas.collectAsState()
    var pendingCameraPhotoFile by remember { mutableStateOf<File?>(null) }
    var activeProjectionConsent by remember { mutableStateOf<com.example.ui.PendingDeviceConsent?>(null) }
    var activeRuntimePermConsent by remember { mutableStateOf<com.example.ui.PendingDeviceConsent.RuntimePermission?>(null) }
    val bookmarkedKeys = remember(libraryItems) {
        libraryItems.flatMap { listOfNotNull(it.remoteUrl, it.sourcePageUrl, it.localPath, it.title) }.toSet()
    }
    var contextMenuMsg by remember { mutableStateOf<ChatMessage?>(null) }
    var inputText by remember { mutableStateOf("") }
    var attachedUri by remember { mutableStateOf<Uri?>(null) }
    var attachedName by remember { mutableStateOf<String?>(null) }
    var showAttachSheet by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showAiSwitcherSheet by remember { mutableStateOf(false) }
    var showLangVoiceSheet by remember { mutableStateOf(false) }
    var langSearchQuery by remember { mutableStateOf("") }
    var fullscreenImageItem by remember { mutableStateOf<ChatImageItem?>(null) }
    var albumSaveTargetItem by remember { mutableStateOf<ChatImageItem?>(null) }
    var albumNameInput by remember { mutableStateOf("SWIFT") }
    var pendingExportImage by remember { mutableStateOf<ChatImageItem?>(null) }
    var switcherCategory by remember { mutableStateOf(AiProviderCategory.ALL) }
    var historySearchQuery by remember { mutableStateOf("") }
    val activeEngine = SwiftAiDiagnostics.resolveEffectiveEngine(
        preferred = aiDiag.preferredEngine,
        configuredProviders = aiDiag.configuredProviders
    )
    val currentLanguageSpec = SwiftLanguageCatalog.findByCode(voicePrefs.languageCode)

    val listState = rememberLazyListState()
    val showScrollToLatest by remember {
        derivedStateOf { listState.canScrollForward }
    }

    val exportImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/png")
    ) { destUri ->
        val img = pendingExportImage
        pendingExportImage = null
        if (destUri != null && img != null) {
            viewModel.exportImageToUri(img, destUri)
        }
    }

    LaunchedEffect(openHistoryRequest) {
        if (openHistoryRequest) {
            showHistorySheet = true
            viewModel.consumeOpenChatHistoryRequest()
        }
    }

    LaunchedEffect(activeThreadId, messages.size, messages.lastOrNull()?.text?.length) {
        if (messages.isNotEmpty()) {
            val targetIdx = (messages.size - 1).coerceAtLeast(0)
            try {
                listState.animateScrollToItem(targetIdx)
            } catch (_: Exception) {
            }
        }
    }

    // Real Photo Picker launcher
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            attachedUri = uri
            attachedName = "photo_${System.currentTimeMillis() % 1000}.jpg"
            viewModel.showNotification("Photo attached: $attachedName")
        }
        showAttachSheet = false
    }

    // Real SAF Document picker launcher
    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            attachedUri = uri
            attachedName = uri.lastPathSegment ?: "document.pdf"
            viewModel.showNotification("File attached: $attachedName")
        }
        showAttachSheet = false
    }

    val systemSpeechPopupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        viewModel.voiceEngine.setIdle()
        val matches = result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
        val spoken = matches?.firstOrNull()?.trim().orEmpty()
        if (result.resultCode == android.app.Activity.RESULT_OK && spoken.isNotBlank()) {
            viewModel.sendUserMessage(spoken, fromVoice = true)
        } else {
            viewModel.ensureInAppWakeWordIfAllowed()
        }
    }

    val launchSystemSpeechPopup: () -> Unit = {
        try {
            val langTag = SwiftLanguageCatalog.findByCode(voicePrefs.languageCode).code
            val intent = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, langTag)
                putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, langTag)
                putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Speak to SWIFT (${currentLanguageSpec.label})...")
            }
            systemSpeechPopupLauncher.launch(intent)
        } catch (_: Exception) {
            viewModel.showNotification("Speech recognition service unavailable on this device.")
        }
    }

    // Microphone runtime permission launcher
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            viewModel.showNotification("Microphone permission granted")
            viewModel.startInAppUserListen(onFallbackPromptRequired = launchSystemSpeechPopup)
        } else {
            viewModel.showNotification("Microphone permission required for voice assistant")
        }
    }

    val mediaProjectionConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val consent = activeProjectionConsent
        activeProjectionConsent = null
        viewModel.onMediaProjectionConsentResult(
            granted = result.resultCode == Activity.RESULT_OK,
            resultCode = result.resultCode,
            data = result.data,
            consent = consent
        )
    }

    val cameraTakePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { saved ->
        val capturedFile = pendingCameraPhotoFile
        pendingCameraPhotoFile = null
        if (saved && capturedFile != null && capturedFile.exists()) {
            viewModel.onCameraPhotoCaptured(capturedFile)
        } else {
            viewModel.onCameraPhotoCaptured(null)
        }
    }

    val deviceRuntimePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val req = activeRuntimePermConsent
        activeRuntimePermConsent = null
        if (req != null) {
            viewModel.onRuntimePermissionResult(req.permission, granted, req.resumePrompt)
        }
    }

    LaunchedEffect(pendingDeviceConsent) {
        when (val consent = pendingDeviceConsent) {
            is com.example.ui.PendingDeviceConsent.CameraPhotoCapture -> {
                viewModel.dismissPendingConsent()
                runCatching {
                    val photoDir = File(context.cacheDir, "camera_photos").apply { mkdirs() }
                    val targetFile = File(photoDir, "swift_cam_${System.currentTimeMillis()}.jpg")
                    pendingCameraPhotoFile = targetFile
                    val contentUri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        targetFile
                    )
                    cameraTakePictureLauncher.launch(contentUri)
                }.onFailure {
                    pendingCameraPhotoFile = null
                    AppIntegrationManager.launchCamera(context)
                }
            }
            is com.example.ui.PendingDeviceConsent.RuntimePermission -> {
                activeRuntimePermConsent = consent
                viewModel.dismissPendingConsent()
                deviceRuntimePermissionLauncher.launch(consent.permission)
            }
            else -> Unit
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "wave")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(id = R.drawable.swift_logo),
                            contentDescription = "Swift Logo",
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(8.dp))
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f, fill = false)) {
                            Text(
                                text = if (activeThread.title == "New Chat") "SWIFT Brain" else activeThread.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { showAiSwitcherSheet = true }
                                    .padding(vertical = 2.dp)
                                    .testTag("assistant_ai_switcher_pill")
                            ) {
                                Text(
                                    when {
                                        isAiLoading -> "⚡ Streaming · ${activeEngine.shortBadge} · ${aiDiag.selectedModel}"
                                        voiceState == AssistantVoiceState.LISTENING -> "🎙️ Listening (${currentLanguageSpec.label})..."
                                        voiceState == AssistantVoiceState.PROCESSING -> "⚡ Analyzing & planning task..."
                                        voiceState == AssistantVoiceState.SPEAKING -> "🔊 Speaking (${voicePrefs.voiceName})..."
                                        !networkStatus.isOnline -> "Offline · Local Tools Only"
                                        else -> "${activeEngine.shortBadge} · ${currentLanguageSpec.label}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = when {
                                        !networkStatus.isOnline -> Color(0xFFF59E0B)
                                        isAiLoading || voiceState != AssistantVoiceState.IDLE -> MaterialTheme.colorScheme.primary
                                        else -> Color(0xFF38BDF8)
                                    },
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(
                                    Icons.Default.KeyboardArrowDown,
                                    contentDescription = "Switch AI Engine",
                                    tint = Color(0xFF38BDF8),
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                },
                navigationIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onOpenDrawer,
                            modifier = Modifier.testTag("assistant_drawer_button")
                        ) {
                            Icon(
                                Icons.Default.Menu,
                                contentDescription = "Open SWIFT Drawer",
                                tint = Color(0xFF38BDF8)
                            )
                        }
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("assistant_back_button")
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onBackground
                            )
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showLangVoiceSheet = true },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("assistant_language_voice_button")
                    ) {
                        Icon(
                            Icons.Default.Language,
                            contentDescription = "Language and Voice Switcher",
                            tint = Color(0xFF38BDF8)
                        )
                    }
                    IconButton(
                        onClick = { showHistorySheet = true },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("assistant_history_button")
                    ) {
                        Icon(
                            Icons.Default.History,
                            contentDescription = "Chat History",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    IconButton(
                        onClick = { viewModel.startNewChatThread() },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("assistant_new_chat_button")
                    ) {
                        Icon(
                            Icons.Default.AddComment,
                            contentDescription = "New Chat Thread",
                            tint = MaterialTheme.colorScheme.primary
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
        ) {
            // Animated Voice Visualizer Panel
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    .padding(12.dp),
                contentAlignment = Alignment.Center
            ) {
                com.example.ui.theme.AssistantVoiceWaveform(
                    isListening = voiceState == AssistantVoiceState.LISTENING,
                    isSpeaking = voiceState == AssistantVoiceState.SPEAKING,
                    height = 36.dp
                )
            }

            // Quick Suggestion Chips (only on empty start to keep interface clean)
            if (messages.size <= 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        "What is 1 + 1?",
                        "Find candlestick chart image",
                        "Research quantum computing",
                        "Build a Python CLI tool",
                        "Create cyberpunk neon skyline"
                    ).forEach { suggestion ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                                .clickable {
                                    viewModel.sendUserMessage(suggestion)
                                }
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                                .btnBounce()
                        ) {
                            Text(
                                suggestion,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            // Offline Notice Banner (non-blocking, preserves full conversation & local controls)
            if (!networkStatus.isOnline) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF451A03))
                        .border(1.dp, Color(0xFFF59E0B), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.CloudOff,
                        contentDescription = "Offline",
                        tint = Color(0xFFFBBF24),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        "Offline mode — Cloud AI unavailable. Local math, time, notes & app launching work.",
                        fontSize = 11.sp,
                        color = Color(0xFFFEF3C7),
                        lineHeight = 15.sp
                    )
                }
            }

            // Active Human-in-the-Loop Hold Banner (Takeover / Agent Handover)
            activeHolds.firstOrNull { it.isOpen }?.let { hold ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF0E1D2F))
                        .border(1.dp, Color(0xFF38BDF8), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("active_hold_banner"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (hold.by == com.example.core.foundation.HoldActor.USER) {
                                "Manual Control Active · ${hold.surface.label}"
                            } else {
                                "SWIFT Waiting for You · ${hold.surface.label}"
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF38BDF8)
                        )
                        Text(
                            text = hold.reason,
                            fontSize = 11.sp,
                            color = Color(0xFFE2E8F0),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = { viewModel.releaseHold(hold.id) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8)),
                        modifier = Modifier.testTag("resume_hold_button")
                    ) {
                        Text("Done · Resume", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                    }
                }
            }

            // Multi-Step Automation Plan Preview Card (Safety Confirmation Gate)
            pendingAutomation?.let { plan ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF0E1726))
                        .border(1.dp, Color(0xFF38BDF8), RoundedCornerShape(14.dp))
                        .padding(12.dp)
                        .testTag("automation_plan_banner")
                ) {
                    Text(
                        "Autonomous Workflow (${plan.steps.size} steps)",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF38BDF8)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    plan.steps.forEachIndexed { idx, step ->
                        Text(
                            "${idx + 1}. ${step.title} — ${step.detail}${if (step.requiresConfirmation) " [Confirm]" else ""}",
                            fontSize = 11.5.sp,
                            color = Color(0xFFE2E8F0)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.executeAutomationPlan(confirmedDestructive = true) },
                            modifier = Modifier.weight(1f).testTag("execute_automation_button")
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                if (plan.steps.any { it.requiresConfirmation }) "Confirm & Run" else "Run Workflow",
                                fontSize = 12.sp
                            )
                        }
                        OutlinedButton(
                            onClick = { viewModel.cancelAutomationPlan() },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Cancel", fontSize = 12.sp)
                        }
                    }
                }
            }

            // Universal Action Engine Confirmation / Fuzzy Disambiguation Banner
            pendingActionConfirm?.let { pending ->
                val accentColor = if (pending.isDestructive) Color(0xFFEF4444) else Color(0xFF38BDF8)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (pending.isDestructive) Color(0xFF280D12) else Color(0xFF0E1726))
                        .border(1.dp, accentColor, RoundedCornerShape(14.dp))
                        .padding(12.dp)
                        .testTag("action_confirmation_banner")
                ) {
                    Text(
                        pending.title,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = accentColor
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        pending.message,
                        fontSize = 12.sp,
                        color = Color(0xFFE2E8F0)
                    )
                    if (pending.choices.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            pending.choices.forEach { candidate ->
                                FilterChip(
                                    selected = false,
                                    onClick = { viewModel.confirmPendingAction(candidate) },
                                    label = { Text(candidate.displayName, fontSize = 12.sp) },
                                    modifier = Modifier.testTag("action_choice_${candidate.identifier}")
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (pending.choices.isEmpty()) {
                            Button(
                                onClick = { viewModel.confirmPendingAction() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (pending.isDestructive) Color(0xFFDC2626) else MaterialTheme.colorScheme.primary
                                ),
                                modifier = Modifier.weight(1f).testTag("confirm_action_button")
                            ) {
                                Text(if (pending.isDestructive) "Confirm Action" else "Proceed", fontSize = 12.sp)
                            }
                        }
                        OutlinedButton(
                            onClick = { viewModel.cancelPendingAction() },
                            modifier = Modifier.weight(1f).testTag("cancel_action_button")
                        ) {
                            Text("Cancel", fontSize = 12.sp)
                        }
                    }
                }
            }

            // Message Conversation List + Floating Scroll-to-Latest Arrow (matching reference screenshot)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(messages, key = { it.id }) { msg ->
                        AssistantMessageItem(
                            msg = msg,
                            bookmarkedKeys = bookmarkedKeys,
                            onRetry = { retryPrompt ->
                                viewModel.retryLastFailedPrompt(retryPrompt)
                            },
                            onConnectChatGpt = {
                                viewModel.navigateTo(ScreenDestination.AI_PROVIDER_SETUP)
                            },
                            onOpenDiagnostics = {
                                viewModel.navigateTo(ScreenDestination.TOOLS)
                            },
                            onPreviewImage = { item -> fullscreenImageItem = item },
                            onBookmarkImage = { item -> viewModel.saveChatImageToLibrary(item) },
                            onSaveToAlbum = { item ->
                                albumNameInput = "SWIFT"
                                albumSaveTargetItem = item
                            },
                            onMoveAnywhere = { item ->
                                pendingExportImage = item
                                val suggested = item.title.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(24).ifBlank { "swift_image" }
                                exportImageLauncher.launch("${suggested}.png")
                            },
                            onEditImage = { item -> viewModel.openImageEditor(item) },
                            onOpenCodeProject = { projectId ->
                                viewModel.selectCodeProject(projectId)
                                viewModel.navigateTo(ScreenDestination.CODING_STUDIO)
                            },
                            onOpenContextMenu = { contextMenuMsg = msg }
                        )
                    }
                }

                if (showScrollToLatest && messages.isNotEmpty()) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 10.dp)
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF1F222A))
                            .border(1.dp, Color(0xFF334155), CircleShape)
                            .clickable {
                                scope.launch {
                                    listState.animateScrollToItem((messages.size - 1).coerceAtLeast(0))
                                }
                            }
                            .testTag("scroll_to_latest_button")
                    ) {
                        Icon(
                            Icons.Default.ArrowDownward,
                            contentDescription = "Jump to latest message",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Attachment Preview Strip (if file attached)
            if (attachedUri != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF1E293B))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.AttachFile, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(attachedName ?: "Attached File", fontSize = 12.sp, color = Color.White, modifier = Modifier.weight(1f))
                    Text("✕", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.Red, modifier = Modifier.clickable {
                        attachedUri = null
                        attachedName = null
                    })
                }
            }

            // Bottom Input Bar with [+], Text Input, Mic, and Send
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // [+] Attachment Button
                IconButton(
                    onClick = { showAttachSheet = true },
                    modifier = Modifier.size(44.dp).btnBounce()
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Add Attachment", tint = MaterialTheme.colorScheme.onBackground)
                }

                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = {
                        Text(
                            currentLanguageSpec.inputHint,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.Gray,
                            fontSize = 13.sp
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("assistant_text_input"),
                    shape = RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                    ),
                    maxLines = 4
                )

                Spacer(modifier = Modifier.width(6.dp))

                // Mic / Voice Button
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(
                            if (voiceState == AssistantVoiceState.LISTENING) Color.Red
                            else Color(0xFF1E293B)
                        )
                        .clickable {
                            val hasAudio = androidx.core.content.ContextCompat.checkSelfPermission(
                                context,
                                android.Manifest.permission.RECORD_AUDIO
                            ) == android.content.pm.PackageManager.PERMISSION_GRANTED

                            if (!hasAudio) {
                                micPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                            } else if (voiceState == AssistantVoiceState.LISTENING) {
                                viewModel.micManager.stopListening()
                                viewModel.voiceEngine.setIdle()
                                viewModel.ensureInAppWakeWordIfAllowed()
                            } else {
                                viewModel.startInAppUserListen(onFallbackPromptRequired = launchSystemSpeechPopup)
                            }
                        }
                        .testTag("assistant_mic_button")
                        .btnBounce(),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (voiceState == AssistantVoiceState.LISTENING) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = "Voice input",
                        tint = if (voiceState == AssistantVoiceState.LISTENING) Color.White else Color(0xFF38BDF8),
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))

                // Send OR Stop/Cancel Button (prevents duplicate submissions while streaming)
                if (isAiLoading) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFDC2626))
                            .clickable { viewModel.cancelActiveAiRequest() }
                            .testTag("assistant_cancel_button")
                            .btnBounce(),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Stop,
                            contentDescription = "Cancel AI Request",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .clickable {
                                if (inputText.isNotBlank() || attachedUri != null) {
                                    val text = inputText
                                    val uri = attachedUri
                                    val name = attachedName
                                    inputText = ""
                                    attachedUri = null
                                    attachedName = null
                                    viewModel.sendUserMessage(text, uri, name)
                                }
                            }
                            .testTag("assistant_send_button")
                            .btnBounce(),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }

    // Attachment Options Bottom Sheet
    if (showAttachSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAttachSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color(0xFF1E2129)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp)) {
                Text("Select Attachment", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable {
                        photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }.padding(vertical = 12.dp)
                ) {
                    Icon(Icons.Default.Image, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(24.dp))
                    Spacer(modifier = Modifier.width(16.dp))
                    Column {
                        Text("Photos & Screenshots", fontSize = 14.sp, color = Color.White)
                        Text("Analyze screen or pictures with Vision AI", fontSize = 11.sp, color = Color.Gray)
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable {
                        documentPickerLauncher.launch(arrayOf("*/*"))
                    }.padding(vertical = 12.dp)
                ) {
                    Icon(Icons.Default.AttachFile, contentDescription = null, tint = Color(0xFF4ADE80), modifier = Modifier.size(24.dp))
                    Spacer(modifier = Modifier.width(16.dp))
                    Column {
                        Text("Documents & Code Files", fontSize = 14.sp, color = Color.White)
                        Text("PDFs, Python, Kotlin, and text files via SAF", fontSize = 11.sp, color = Color.Gray)
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable {
                        showAttachSheet = false
                        viewModel.requestCameraPhotoCapture()
                    }.padding(vertical = 12.dp)
                ) {
                    Icon(Icons.Default.PhotoCamera, contentDescription = null, tint = Color(0xFFF59E0B), modifier = Modifier.size(24.dp))
                    Spacer(modifier = Modifier.width(16.dp))
                    Column {
                        Text("Take Camera Photo", fontSize = 14.sp, color = Color.White)
                        Text("Capture real photo via FileProvider & analyze", fontSize = 11.sp, color = Color.Gray)
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable {
                        showAttachSheet = false
                        viewModel.performSystemScreenshot(analyzeAfter = true)
                    }.padding(vertical = 12.dp)
                ) {
                    Icon(Icons.Default.Image, contentDescription = null, tint = Color(0xFFA78BFA), modifier = Modifier.size(24.dp))
                    Spacer(modifier = Modifier.width(16.dp))
                    Column {
                        Text("Capture Screen & Analyze", fontSize = 14.sp, color = Color.White)
                        Text("Take PNG screenshot via MediaProjection or Accessibility", fontSize = 11.sp, color = Color.Gray)
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }

    // Gemini-Style Chat History, Search, Rename & Recently Deleted Bottom Sheet
    if (showHistorySheet) {
        ChatHistorySheet(
            chatThreads = chatThreads,
            deletedThreads = deletedChatThreads,
            activeThreadId = activeThreadId,
            searchQuery = historySearchQuery,
            onSearchQueryChange = { historySearchQuery = it },
            onDismiss = { showHistorySheet = false },
            onNewChat = {
                viewModel.startNewChatThread()
                showHistorySheet = false
            },
            onSelectThread = { tid ->
                viewModel.selectChatThread(tid)
                showHistorySheet = false
            },
            onRenameThread = { tid, newTitle ->
                viewModel.renameChatThread(tid, newTitle)
            },
            onDeleteThread = { tid ->
                viewModel.deleteChatThread(tid)
            },
            onRestoreThread = { tid ->
                viewModel.restoreChatThread(tid)
            }
        )
    }

    // Quick 1-Active AI & Model Switcher Bottom Sheet
    if (showAiSwitcherSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAiSwitcherSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color(0xFF141821)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Switch Active AI & Model", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Text("Active: ${activeEngine.shortBadge} · ${aiDiag.selectedModel}", fontSize = 11.sp, color = Color(0xFF38BDF8))
                    }
                    OutlinedButton(
                        onClick = {
                            showAiSwitcherSheet = false
                            viewModel.navigateTo(com.example.ui.ScreenDestination.AI_PROVIDER_SETUP)
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("switcher_manage_keys_button")
                    ) {
                        Text("Enter / Edit Keys", fontSize = 11.sp, color = Color(0xFF38BDF8))
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AiProviderCategory.entries.forEach { category ->
                        val selected = switcherCategory == category
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(if (selected) Color(0xFF0284C7).copy(alpha = 0.28f) else Color(0xFF1E2430))
                                .border(1.dp, if (selected) Color(0xFF38BDF8) else Color(0xFF334155), RoundedCornerShape(18.dp))
                                .clickable { switcherCategory = category }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(category.label, fontSize = 11.sp, color = if (selected) Color(0xFF38BDF8) else Color.White)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val providers = AiEngineProvider.selectableProviders.filter {
                        when (switcherCategory) {
                            AiProviderCategory.ALL -> true
                            AiProviderCategory.FREE_TIER -> it.billingTier.isFreeFriendly
                            else -> it.category == switcherCategory
                        }
                    }
                    items(providers, key = { it.id }) { provider ->
                        val connected = provider == AiEngineProvider.GEMINI || provider.id in aiDiag.configuredProviders
                        val selectedProvider = activeEngine == provider
                        val savedModel = viewModel.getSavedModelForProvider(provider)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF1B212E))
                                .border(
                                    1.dp,
                                    if (selectedProvider) Color(0xFF38BDF8) else Color(0xFF2B3445),
                                    RoundedCornerShape(12.dp)
                                )
                                .padding(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "${provider.label} · ${provider.billingTier.badge}",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    when {
                                        selectedProvider && connected -> "ACTIVE"
                                        connected -> "Connected"
                                        else -> "Key Needed"
                                    },
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = when {
                                        selectedProvider && connected -> Color(0xFF22C55E)
                                        connected -> Color(0xFF38BDF8)
                                        else -> Color(0xFFF59E0B)
                                    }
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                val models = aiDiag.modelsFor(provider, savedModel)
                                models.forEach { modelId ->
                                    val isCurrentModel = selectedProvider && aiDiag.selectedModel == modelId
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (isCurrentModel) Color(0xFF0284C7).copy(alpha = 0.25f) else Color(0xFF111620))
                                            .border(
                                                1.dp,
                                                if (isCurrentModel) Color(0xFF38BDF8) else Color(0xFF334155),
                                                RoundedCornerShape(8.dp)
                                            )
                                            .clickable {
                                                val ok = viewModel.selectSingleAiProviderAndModel(provider, modelId)
                                                showAiSwitcherSheet = false
                                                if (!ok) {
                                                    viewModel.showNotification("${provider.shortBadge} needs an API key — connect it here")
                                                    viewModel.navigateTo(com.example.ui.ScreenDestination.AI_PROVIDER_SETUP)
                                                }
                                            }
                                            .padding(horizontal = 9.dp, vertical = 5.dp)
                                    ) {
                                        Text(
                                            if (isCurrentModel) "✓ $modelId" else modelId,
                                            fontSize = 10.sp,
                                            color = if (isCurrentModel) Color(0xFF38BDF8) else Color(0xFFE2E8F0)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }
        }
    }

    // Quick Language & Voice Switcher Sheet
    if (showLangVoiceSheet) {
        val voiceCatalog = elevenLabsVoices.ifEmpty { SwiftVoiceEngine.ELEVENLABS_PRESETS }
        val filteredLanguages = SwiftLanguageCatalog.search(langSearchQuery)
        ModalBottomSheet(
            onDismissRequest = { showLangVoiceSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color(0xFF141821)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Text("SWIFT Language & Voice", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(
                    "Default: English (US) & English (UK) · Switch any speaking & listening language",
                    fontSize = 11.sp,
                    color = Color(0xFF94A3B8)
                )
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SwiftLanguageCatalog.PRIMARY_DEFAULTS.forEach { defCode ->
                        val spec = SwiftLanguageCatalog.findByCode(defCode)
                        FilterChip(
                            selected = voicePrefs.languageCode.equals(spec.code, ignoreCase = true),
                            onClick = { viewModel.setAssistantLanguage(spec.code) },
                            label = { Text(spec.label, fontSize = 12.sp) }
                        )
                    }
                }

                OutlinedTextField(
                    value = langSearchQuery,
                    onValueChange = { langSearchQuery = it },
                    placeholder = { Text("Search 40+ languages (Tagalog, Japanese, Spanish...)", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                        .testTag("language_search_input")
                )

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filteredLanguages, key = { it.code }) { spec ->
                        val selected = voicePrefs.languageCode.equals(spec.code, ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) Color(0xFF0284C7).copy(alpha = 0.25f) else Color(0xFF1B212E))
                                .border(
                                    1.dp,
                                    if (selected) Color(0xFF38BDF8) else Color(0xFF2B3445),
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable { viewModel.setAssistantLanguage(spec.code) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(spec.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                                Text("${spec.nativeName} · \"${spec.wakeGreeting}\"", fontSize = 10.sp, color = Color(0xFF94A3B8), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (selected) {
                                Text("ACTIVE", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF22C55E))
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-Speak Replies", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        Text("Speak replies aloud even when typing", fontSize = 11.sp, color = Color(0xFF94A3B8))
                    }
                    Switch(
                        checked = autoSpeak,
                        onCheckedChange = { viewModel.setAutoSpeakResponses(it) }
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "Voice (${if (viewModel.isElevenLabsConnected()) "ElevenLabs Connected" else "Device / Presets"})",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF38BDF8)
                    )
                    TextButton(onClick = {
                        showLangVoiceSheet = false
                        viewModel.navigateTo(ScreenDestination.VOICE_SETTINGS)
                    }) {
                        Text("ElevenLabs & Pitch ->", fontSize = 11.sp, color = Color(0xFF38BDF8))
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    voiceCatalog.take(10).forEach { preset ->
                        FilterChip(
                            selected = voicePrefs.elevenLabsVoiceId == preset.voiceId,
                            onClick = { viewModel.selectElevenLabsVoice(preset) },
                            label = { Text(preset.name, fontSize = 11.sp) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    // Fullscreen Image Preview Dialog
    fullscreenImageItem?.let { img ->
        Dialog(onDismissRequest = { fullscreenImageItem = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF0F172A))
                    .border(1.dp, Color(0xFF334155), RoundedCornerShape(18.dp))
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        img.title.ifBlank { "Image Preview" },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { fullscreenImageItem = null }) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
                    }
                }
                val modelSource: Any? = img.localCachePath?.let { File(it) }
                    ?: img.localUri?.let { Uri.parse(it) }
                    ?: img.remoteUrl
                    ?: img.thumbnailUrl
                AsyncImage(
                    model = ImageRequest.Builder(context).data(modelSource).crossfade(true).build(),
                    contentDescription = img.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            albumNameInput = "SWIFT"
                            albumSaveTargetItem = img
                            fullscreenImageItem = null
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save to Album", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            pendingExportImage = img
                            fullscreenImageItem = null
                            exportImageLauncher.launch("swift_${System.currentTimeMillis() % 10_000}.png")
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.DriveFileMove, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Move Anywhere", fontSize = 12.sp)
                    }
                }
            }
        }
    }

    // Save to Gallery Album Picker Dialog
    albumSaveTargetItem?.let { img ->
        AlertDialog(
            onDismissRequest = { albumSaveTargetItem = null },
            title = { Text("Save Image to Album", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Choose a Gallery album (Pictures/<Album>) without needing extra storage permissions:",
                        fontSize = 12.sp,
                        color = Color(0xFF94A3B8)
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("SWIFT", "Pictures", "Wallpapers", "Favorites").forEach { quick ->
                            FilterChip(
                                selected = albumNameInput.equals(quick, ignoreCase = true),
                                onClick = { albumNameInput = quick },
                                label = { Text(quick, fontSize = 11.sp) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = albumNameInput,
                        onValueChange = { albumNameInput = it },
                        label = { Text("Album Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("album_name_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.saveImageToAlbum(img, albumNameInput.ifBlank { "SWIFT" })
                        albumSaveTargetItem = null
                    },
                    modifier = Modifier.testTag("confirm_save_album_button")
                ) {
                    Text("Save to Album")
                }
            },
            dismissButton = {
                TextButton(onClick = { albumSaveTargetItem = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Long-press Message Context Action Sheet (Branch in new chat, Retry, Edit, Copy, Read Aloud, Share, Feedback)
    contextMenuMsg?.let { msg ->
        MessageContextActionSheet(
            message = msg,
            onDismiss = { contextMenuMsg = null },
            onBranchChat = { viewModel.branchThreadFromMessage(msg.id) },
            onRetry = { viewModel.retryAssistantMessage(msg.id) },
            onEditUserMessage = { updatedText -> viewModel.editUserMessageAndResend(msg.id, updatedText) },
            onReadAloud = {
                val speakable = SwiftVoiceEngine.toSpeakableText(msg.text)
                if (speakable.isNotBlank()) {
                    viewModel.voiceEngine.speak(speakable)
                }
            },
            onFeedback = { fb -> viewModel.setMessageFeedback(msg.id, fb) }
        )
    }

    // Non-destructive Image Studio Sheet
    activeEditImage?.let { img ->
        SwiftImageEditorSheet(
            source = img,
            onDismiss = { viewModel.dismissImageEditor() },
            onApply = { filter, crop, caption ->
                viewModel.applyNonDestructiveImageEdit(img, filter, crop, caption)
            }
        )
    }

    // Fullscreen Canvas View Dialog
    fullscreenCanvas?.let { (label, body) ->
        SwiftFullscreenCanvasDialog(
            label = label,
            content = body,
            onDismiss = { viewModel.closeFullscreenWritingCanvas() }
        )
    }

    when (val consent = pendingDeviceConsent) {
        is com.example.ui.PendingDeviceConsent.MediaProjectionScreenshot,
        is com.example.ui.PendingDeviceConsent.MediaProjectionRecording -> {
            val isRecording = consent is com.example.ui.PendingDeviceConsent.MediaProjectionRecording
            AlertDialog(
                onDismissRequest = { viewModel.dismissPendingConsent() },
                title = { Text(if (isRecording) "Screen Recording Consent" else "Screenshot Capture Consent") },
                text = {
                    Text(
                        if (isRecording) {
                            "Android requires system screen capture consent before recording your screen to Movies/SWIFT Recordings."
                        } else {
                            "Android requires system screen capture consent before saving a screenshot to Pictures/SWIFT Screenshots."
                        }
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            activeProjectionConsent = consent
                            viewModel.dismissPendingConsent()
                            val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                            mediaProjectionConsentLauncher.launch(mpm.createScreenCaptureIntent())
                        },
                        modifier = Modifier.testTag("grant_screen_capture_button")
                    ) {
                        Text("Grant Screen Access")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { viewModel.dismissPendingConsent() }) {
                        Text("Cancel")
                    }
                }
            )
        }
        is com.example.ui.PendingDeviceConsent.SpecialSetting -> {
            AlertDialog(
                onDismissRequest = { viewModel.dismissPendingConsent() },
                title = { Text(consent.title) },
                text = {
                    Text(
                        when {
                            consent.kind.contains("NOTIF", true) ->
                                "Enable Notification & Media Session Access for SWIFT in Android Settings (Settings -> Notification access -> SWIFT) to read/dismiss notifications and inspect/control active media sessions."
                            consent.kind.contains("OVERLAY", true) ->
                                "Grant Display Over Other Apps permission in Android Settings for the floating HUD."
                            else ->
                                "Enable SWIFT Accessibility Control in Android Settings to allow taps, scrolling, typing, and background screenshots."
                        }
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val kind = consent.kind
                            viewModel.dismissPendingConsent()
                            when {
                                kind.contains("NOTIF", true) -> com.example.system.SwiftNotificationListenerService.openNotificationListenerSettings(context)
                                kind.contains("OVERLAY", true) -> AppIntegrationManager.openOverlaySettings(context)
                                else -> AppIntegrationManager.openAccessibilitySettings(context)
                            }
                        },
                        modifier = Modifier.testTag("open_special_setting_button")
                    ) {
                        Text("Open Android Settings")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { viewModel.dismissPendingConsent() }) {
                        Text("Not Now")
                    }
                }
            )
        }
        else -> Unit
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AssistantMessageItem(
    msg: ChatMessage,
    bookmarkedKeys: Set<String> = emptySet(),
    onRetry: (String) -> Unit = {},
    onConnectChatGpt: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onPreviewImage: (ChatImageItem) -> Unit = {},
    onBookmarkImage: (ChatImageItem) -> Unit = {},
    onSaveToAlbum: (ChatImageItem) -> Unit = {},
    onMoveAnywhere: (ChatImageItem) -> Unit = {},
    onEditImage: (ChatImageItem) -> Unit = {},
    onOpenCodeProject: (String) -> Unit = {},
    onOpenContextMenu: () -> Unit = {}
) {
    val uriHandler = LocalUriHandler.current
    val isUser = msg.sender == "user"
    val errorBorderColor = Color(0xFFEF4444)
    val parsedSources = remember(msg.sourcesJson) {
        SwiftResearchEngine.parseSourcesFromJson(msg.sourcesJson)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .animPopIn(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        if (!isUser) {
            Image(
                painter = painterResource(id = R.drawable.swift_logo),
                contentDescription = "Swift",
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .padding(top = 4.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
        }

        Column(
            modifier = Modifier.fillMaxWidth(0.88f),
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
        ) {
            if (!isUser && !msg.sourceLabel.isNullOrBlank()) {
                val labelColor = when {
                    msg.isError -> Color(0xFFFCA5A5)
                    msg.isLocalFallback -> Color(0xFFFBBF24)
                    else -> Color(0xFF38BDF8)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                ) {
                    Text(
                        text = msg.sourceLabel,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = labelColor
                    )
                    Icon(
                        Icons.Default.MoreHoriz,
                        contentDescription = "Message Options",
                        tint = Color(0xFF64748B),
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { onOpenContextMenu() }
                            .testTag("message_options_button")
                    )
                }
            }

            if (!msg.attachedFileName.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .padding(bottom = 4.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF1E293B))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.AttachFile, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(12.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(msg.attachedFileName, fontSize = 10.sp, color = Color.White)
                    }
                }
            }

            if (msg.isTaskPlan && msg.taskSteps.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF0F172A))
                        .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(14.dp))
                        .padding(12.dp)
                ) {
                    Column {
                        Text("⚡ SWIFT Autonomous Execution Plan", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF38BDF8))
                        Spacer(modifier = Modifier.height(8.dp))
                        msg.taskSteps.forEach { stepText ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)) {
                                val isDone = stepText.contains("[COMPLETED]")
                                val isFail = stepText.contains("[FAILED]")
                                Icon(
                                    imageVector = if (isDone) Icons.Default.CheckCircle else Icons.Default.Pending,
                                    contentDescription = null,
                                    tint = if (isDone) Color(0xFF22C55E) else if (isFail) Color(0xFFEF4444) else Color(0xFFF59E0B),
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    stepText.replace("[COMPLETED]", "✓").replace("[FAILED]", "✕").replace("[RUNNING]", "⏳"),
                                    fontSize = 11.sp,
                                    color = Color(0xFFCBD5E1)
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
            }

            Box(
                modifier = Modifier
                    .clip(
                        RoundedCornerShape(
                            topStart = 16.dp,
                            topEnd = 16.dp,
                            bottomStart = if (isUser) 16.dp else 4.dp,
                            bottomEnd = if (isUser) 4.dp else 16.dp
                        )
                    )
                    .background(
                        when {
                            isUser -> MaterialTheme.colorScheme.primary
                            msg.isError -> Color(0xFF1F1215)
                            else -> MaterialTheme.colorScheme.surface
                        }
                    )
                    .border(
                        1.dp,
                        when {
                            isUser -> Color.Transparent
                            msg.isError -> errorBorderColor
                            else -> MaterialTheme.colorScheme.outlineVariant
                        },
                        RoundedCornerShape(16.dp)
                    )
                    .combinedClickable(
                        onClick = {},
                        onLongClick = { onOpenContextMenu() }
                    )
                    .padding(12.dp)
            ) {
                Column {
                    SwiftMarkdownRenderer(
                        markdown = msg.text,
                        textColor = if (isUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        isUserBubble = isUser
                    )

                    if (!isUser && msg.images.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            msg.images.forEach { img ->
                                val isSaved = img.remoteUrl in bookmarkedKeys ||
                                    img.localCachePath in bookmarkedKeys ||
                                    img.title in bookmarkedKeys
                                AttributedWebImageCard(
                                    item = img,
                                    isBookmarked = isSaved,
                                    onPreview = { onPreviewImage(img) },
                                    onBookmarkLibrary = { onBookmarkImage(img) },
                                    onSaveToAlbum = { onSaveToAlbum(img) },
                                    onMoveAnywhere = { onMoveAnywhere(img) },
                                    onEditImage = { onEditImage(img) },
                                    cardWidthDp = if (msg.images.size == 1) 265 else 210
                                )
                            }
                        }
                    }

                    if (!isUser && parsedSources.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            parsedSources.forEach { src ->
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(Color(0xFF172030))
                                        .border(1.dp, Color(0xFF284260), RoundedCornerShape(50))
                                        .clickable { runCatching { uriHandler.openUri(src.url) } }
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = "${src.domain} ↗",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Color(0xFF38BDF8)
                                    )
                                }
                            }
                        }
                    }

                    if (!isUser && !msg.codeProjectId.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { onOpenCodeProject(msg.codeProjectId) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("open_in_coding_studio_button")
                        ) {
                            Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color(0xFF38BDF8))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open in Coding Studio ->", fontSize = 12.sp, color = Color(0xFF38BDF8))
                        }
                    }

                    if (!isUser && msg.isError) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (!msg.retryPrompt.isNullOrBlank()) {
                                OutlinedButton(
                                    onClick = { onRetry(msg.retryPrompt) },
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFCA5A5)),
                                    modifier = Modifier
                                        .height(34.dp)
                                        .testTag("retry_ai_button")
                                ) {
                                    Icon(
                                        Icons.Default.Refresh,
                                        contentDescription = "Retry",
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Retry", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            OutlinedButton(
                                onClick = onConnectChatGpt,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF38BDF8)),
                                modifier = Modifier
                                    .height(34.dp)
                                    .testTag("connect_chatgpt_error_button")
                            ) {
                                Text("Switch AI / Key", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = onOpenDiagnostics,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFCBD5E1)),
                                modifier = Modifier
                                    .height(34.dp)
                                    .testTag("open_ai_diagnostics_error_button")
                            ) {
                                Text("Diag", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
