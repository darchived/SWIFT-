package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pending
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.ChatMessage
import com.example.system.AppIntegrationManager
import com.example.ui.SwiftMainViewModel
import com.example.ui.components.ChatHistorySheet
import com.example.ui.theme.animPopIn
import com.example.ui.theme.btnBounce
import com.example.util.AssistantVoiceState

import androidx.compose.ui.text.style.TextOverflow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val messages by viewModel.messages.collectAsState()
    val chatThreads by viewModel.chatThreads.collectAsState()
    val deletedChatThreads by viewModel.deletedChatThreads.collectAsState()
    val activeThread by viewModel.activeThread.collectAsState()
    val activeThreadId by viewModel.activeThreadId.collectAsState()
    val openHistoryRequest by viewModel.openHistorySheetRequest.collectAsState()
    val voiceState by viewModel.voiceEngine.voiceState.collectAsState()
    val isAiLoading by viewModel.isAiLoading.collectAsState()
    val aiDiag by viewModel.aiDiagnostics.collectAsState()
    val networkStatus by viewModel.networkStatus.collectAsState()
    var inputText by remember { mutableStateOf("") }
    var attachedUri by remember { mutableStateOf<Uri?>(null) }
    var attachedName by remember { mutableStateOf<String?>(null) }
    var showAttachSheet by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var historySearchQuery by remember { mutableStateOf("") }

    val listState = rememberLazyListState()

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

    // Microphone runtime permission launcher
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            viewModel.showNotification("Microphone permission granted")
            viewModel.voiceEngine.setListening()
            viewModel.startVoiceTest()
        } else {
            viewModel.showNotification("Microphone permission required for voice assistant")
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
                            Text(
                                when {
                                    isAiLoading -> "⚡ Streaming · ${aiDiag.selectedModel}..."
                                    voiceState == AssistantVoiceState.LISTENING -> "🎙️ Listening hands-free..."
                                    voiceState == AssistantVoiceState.PROCESSING -> "⚡ Analyzing & planning task..."
                                    voiceState == AssistantVoiceState.SPEAKING -> "🔊 Speaking (Male Baritone)..."
                                    !networkStatus.isOnline -> "Offline · Local Tools Only"
                                    else -> "Online (${networkStatus.networkType}) · ${aiDiag.selectedModel}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = when {
                                    !networkStatus.isOnline -> Color(0xFFF59E0B)
                                    isAiLoading || voiceState != AssistantVoiceState.IDLE -> MaterialTheme.colorScheme.primary
                                    else -> Color.Gray
                                },
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                navigationIcon = {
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
                },
                actions = {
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
                        "What's the capital of Japan?",
                        "Can you explain photosynthesis?",
                        "Is Roblox fun?",
                        "I'm bored"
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
                        "Offline mode — Cloud Gemini AI unavailable. Local math, time, notes & app launching work.",
                        fontSize = 11.sp,
                        color = Color(0xFFFEF3C7),
                        lineHeight = 15.sp
                    )
                }
            }

            // Message Conversation List
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(messages, key = { it.id }) { msg ->
                    AssistantMessageItem(
                        msg = msg,
                        onRetry = { retryPrompt ->
                            viewModel.retryLastFailedPrompt(retryPrompt)
                        }
                    )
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
                            "Ask Swift or assign a task...",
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
                                viewModel.voiceEngine.setListening()
                                viewModel.micManager.startListeningToUser(
                                    owner = "AssistantScreen",
                                    onResult = { result ->
                                        viewModel.voiceEngine.setIdle()
                                        if (result.isNotBlank()) {
                                            viewModel.sendUserMessage(result, fromVoice = true)
                                        } else {
                                            viewModel.ensureInAppWakeWordIfAllowed()
                                        }
                                    },
                                    onError = {
                                        viewModel.voiceEngine.setIdle()
                                        viewModel.ensureInAppWakeWordIfAllowed()
                                    }
                                )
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
                        Text("Analyze screen or pictures with Gemini Vision", fontSize = 11.sp, color = Color.Gray)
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
                        AppIntegrationManager.launchCamera(context)
                        showAttachSheet = false
                    }.padding(vertical = 12.dp)
                ) {
                    Icon(Icons.Default.PhotoCamera, contentDescription = null, tint = Color(0xFFF59E0B), modifier = Modifier.size(24.dp))
                    Spacer(modifier = Modifier.width(16.dp))
                    Column {
                        Text("Open Camera", fontSize = 14.sp, color = Color.White)
                        Text("Take real-time photo to analyze", fontSize = 11.sp, color = Color.Gray)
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
}

@Composable
private fun AssistantMessageItem(
    msg: ChatMessage,
    onRetry: (String) -> Unit = {}
) {
    val isUser = msg.sender == "user"
    val errorBorderColor = Color(0xFFEF4444)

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
            modifier = Modifier.fillMaxWidth(0.85f),
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
        ) {
            // Optional source / status badge distinguishing Gemini Cloud vs Local Offline vs Error
            if (!isUser && !msg.sourceLabel.isNullOrBlank()) {
                val labelColor = when {
                    msg.isError -> Color(0xFFFCA5A5)
                    msg.isLocalFallback -> Color(0xFFFBBF24)
                    else -> Color(0xFF38BDF8)
                }
                Text(
                    text = msg.sourceLabel,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = labelColor,
                    modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                )
            }

            // Optional attachment badge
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

            // Structured Multi-Step Task Execution Card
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

            // Main message text bubble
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
                    .padding(12.dp)
            ) {
                Column {
                    Text(
                        text = msg.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        fontSize = 14.sp
                    )
                    if (!isUser && msg.isError && !msg.retryPrompt.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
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
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Retry", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
