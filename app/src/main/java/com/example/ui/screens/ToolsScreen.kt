package com.example.ui.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import com.example.BuildConfig
import com.example.ui.SwiftMainViewModel
import com.example.ui.theme.animPopIn
import com.example.ui.theme.btnBounce
import com.example.util.getAppCheckModeOverride
import com.example.util.getCustomRecaptchaSiteKey
import com.example.util.isIntentDebugTokenInjected

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val isVoiceTesting by viewModel.isVoiceTesting.collectAsState()
    var backgroundSandboxActive by remember { mutableStateOf(true) }
    var keymapperTestStatus by remember { mutableStateOf("Press Vol Up + Vol Down together to simulate trigger") }
    var pendingMicTestAction by remember { mutableStateOf<String?>(null) }

    val toolsMicPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingMicTestAction
        pendingMicTestAction = null
        if (granted) {
            when (action) {
                "wake" -> {
                    viewModel.micManager.startWakeWordListening("ManualTest") { _, w ->
                        viewModel.showNotification("Wake word: $w")
                    }
                    viewModel.showNotification("Listening for wake word 'Swift'...")
                }
                "test" -> viewModel.startVoiceTest()
            }
        } else {
            viewModel.showNotification("Microphone permission is required to use voice tools.")
        }
    }

    val macroPhrases = listOf(
        "\"Swift, open notes and write who are you\"" to "Opens note app & saves creator details",
        "\"Swift, re-edit this video with CapCut\"" to "Intelligently dispatches video to CapCut timeline",
        "\"Swift, inspect what's on my screen\"" to "Uses Gemini Vision to analyze screen elements",
        "\"Swift, take a screenshot and analyze\"" to "Captures screen and sends to Gemini Vision",
        "\"Swift, turn on flashlight\"" to "Engages device torch hardware",
        "\"Swift, unlock my phone\"" to "Initiates secret question prompt"
    )

    val transition = rememberInfiniteTransition(label = "audio_bars")
    val meter1 by transition.animateFloat(
        initialValue = 0.2f, targetValue = 0.9f,
        animationSpec = infiniteRepeatable(tween(350, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "m1"
    )
    val meter2 by transition.animateFloat(
        initialValue = 0.4f, targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(420, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "m2"
    )
    val meter3 by transition.animateFloat(
        initialValue = 0.1f, targetValue = 0.75f,
        animationSpec = infiniteRepeatable(tween(290, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "m3"
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Developer & Audio Tools",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("tools_back_button")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            // Floating Assistant Studio Quick Banner
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF0F172A))
                    .border(1.dp, Color(0xFF38BDF8), RoundedCornerShape(18.dp))
                    .clickable { viewModel.navigateTo(com.example.ui.ScreenDestination.FLOATING_STUDIO) }
                    .padding(16.dp)
                    .btnBounce()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF38BDF8).copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("🎨", fontSize = 22.sp)
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Floating Assistant Studio",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            "Customize floating bubble, shape, background, outline & state colors",
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 11.sp,
                            color = Color(0xFF94A3B8)
                        )
                    }
                    Button(
                        onClick = { viewModel.navigateTo(com.example.ui.ScreenDestination.FLOATING_STUDIO) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF38BDF8),
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.height(36.dp)
                    ) {
                        Text("Open", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Real-Time AI Connection Diagnostics Card (Developer Settings)
            val aiDiag by viewModel.aiDiagnostics.collectAsState()
            val isTestingAi by viewModel.isTestingConnection.collectAsState()
            val aiTestSummary by viewModel.connectionTestSummary.collectAsState()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, Color(0xFF263238), RoundedCornerShape(20.dp))
                    .padding(18.dp)
                    .animPopIn()
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "AI Connection Diagnostics",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "Single-active BYOK & Gemini AI telemetry (no keys or prompts shown)",
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 11.sp,
                                color = Color.Gray
                            )
                        }

                        val aiBadgeColor = when (aiDiag.connectionStatus) {
                            com.example.data.ai.AiConnectionStatus.ONLINE -> Color(0xFF22C55E)
                            com.example.data.ai.AiConnectionStatus.CONNECTING -> Color(0xFF38BDF8)
                            com.example.data.ai.AiConnectionStatus.READY -> Color(0xFF94A3B8)
                            com.example.data.ai.AiConnectionStatus.OFFLINE -> Color(0xFFF59E0B)
                            com.example.data.ai.AiConnectionStatus.RATE_LIMITED -> Color(0xFFF97316)
                            com.example.data.ai.AiConnectionStatus.MISCONFIGURED,
                            com.example.data.ai.AiConnectionStatus.ERROR -> Color(0xFFEF4444)
                        }

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(aiBadgeColor.copy(alpha = 0.2f))
                                .border(1.dp, aiBadgeColor, RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                aiDiag.connectionStatus.label,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = aiBadgeColor
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    val formattedLastSuccess = aiDiag.lastSuccessTimestamp?.let { ts ->
                        java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(ts))
                    } ?: "Never"
                    val formattedDuration = aiDiag.lastRequestDurationMs?.let { "${it}ms" } ?: "—"
                    val formattedHttpCodes = if (aiDiag.recentHttpStatusCodes.isEmpty()) {
                        "None"
                    } else {
                        aiDiag.recentHttpStatusCodes.takeLast(5).joinToString(", ")
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0F1115))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        val activeEngine = com.example.data.ai.SwiftAiDiagnostics.resolveEffectiveEngine()
                        val usingByok = activeEngine != com.example.data.ai.AiEngineProvider.GEMINI ||
                            activeEngine.id in aiDiag.configuredProviders
                        val attestationColor = when {
                            usingByok -> Color(0xFF22C55E)
                            aiDiag.appCheckAttestationVerified == true -> Color(0xFF22C55E)
                            aiDiag.appCheckAttestationVerified == false -> Color(0xFFEF4444)
                            else -> Color(0xFFF59E0B)
                        }
                        val attestationLabel = when {
                            usingByok -> "Not Needed (${activeEngine.shortBadge} Active)"
                            aiDiag.appCheckAttestationVerified == true -> "Verified (${aiDiag.appCheckProvider})"
                            aiDiag.appCheckAttestationVerified == false -> "Failed (${aiDiag.appCheckProvider})"
                            else -> "Checking (${aiDiag.appCheckProvider})"
                        }
                        AiDiagMetricRow(
                            "Active AI Engine:",
                            "${activeEngine.label} (${activeEngine.billingTier.badge})",
                            Color(0xFF38BDF8)
                        )
                        val connectedSummary = if (aiDiag.configuredProviders.isEmpty()) {
                            "None (Using Firebase Gemini)"
                        } else {
                            "${aiDiag.configuredProviders.size} (${aiDiag.configuredProviders.joinToString(", ")})"
                        }
                        AiDiagMetricRow(
                            "Connected API Keys:",
                            connectedSummary,
                            if (aiDiag.configuredProviders.isNotEmpty()) Color(0xFF22C55E) else Color(0xFFF59E0B)
                        )
                        AiDiagMetricRow("AI Connection Status:", aiDiag.connectionStatus.label)
                        AiDiagMetricRow("Selected Model:", aiDiag.selectedModel, Color(0xFF38BDF8))
                        AiDiagMetricRow("API Config Status:", "${aiDiag.apiConfigStatus.label} (${aiDiag.apiConfigDetail})")
                        AiDiagMetricRow("App Check Attestation:", attestationLabel, attestationColor)
                        AiDiagMetricRow("Last Successful Request:", formattedLastSuccess)
                        AiDiagMetricRow("Last Request Duration:", formattedDuration)
                        AiDiagMetricRow("Request Timeout Count:", "${aiDiag.timeoutCount}", if (aiDiag.timeoutCount > 0) Color(0xFFF59E0B) else Color.White)
                        AiDiagMetricRow("HTTP Status Codes:", formattedHttpCodes)
                        AiDiagMetricRow("API Quota Errors:", "${aiDiag.quotaErrorCount}", if (aiDiag.quotaErrorCount > 0) Color(0xFFF97316) else Color.White)
                        AiDiagMetricRow("Network Errors:", "${aiDiag.networkErrorCount}", if (aiDiag.networkErrorCount > 0) Color(0xFFEF4444) else Color.White)
                        AiDiagMetricRow("Response Parsing Errors:", "${aiDiag.parsingErrorCount}")
                        AiDiagMetricRow("Retry Count:", "${aiDiag.retryCount}")
                        AiDiagMetricRow(
                            "Online / Offline State:",
                            if (aiDiag.isOnline) "Online (${aiDiag.networkType})" else "Offline",
                            if (aiDiag.isOnline) Color(0xFF22C55E) else Color(0xFFF59E0B)
                        )
                        if (!usingByok && aiDiag.appCheckAttestationVerified == false && aiDiag.appCheckAttestationDetail.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                "App Check Detail: ${aiDiag.appCheckAttestationDetail}",
                                fontSize = 10.sp,
                                color = Color(0xFFFBBF24),
                                lineHeight = 14.sp
                            )
                        }
                        if (!aiDiag.lastErrorMessage.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                "Last Error (${aiDiag.lastErrorCategory ?: "Error"}): ${aiDiag.lastErrorMessage}",
                                fontSize = 10.sp,
                                color = Color(0xFFFCA5A5),
                                lineHeight = 14.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Single-Active Engine Switcher (Auto / Gemini / Groq / OpenRouter / Cerebras / Mistral / Cohere / ...)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val allEngines = listOf(com.example.data.ai.AiEngineProvider.AUTO) +
                            com.example.data.ai.AiEngineProvider.selectableProviders
                        allEngines.forEach { engine ->
                            val selected = aiDiag.preferredEngine == engine
                            val isKeyReady = engine == com.example.data.ai.AiEngineProvider.AUTO ||
                                engine == com.example.data.ai.AiEngineProvider.GEMINI ||
                                engine.id in aiDiag.configuredProviders
                            OutlinedButton(
                                onClick = {
                                    if (!isKeyReady) {
                                        viewModel.showNotification("${engine.shortBadge} needs an API key — opening AI Provider Setup")
                                        viewModel.navigateTo(com.example.ui.ScreenDestination.AI_PROVIDER_SETUP)
                                    } else {
                                        viewModel.setPreferredAiEngine(engine.id)
                                    }
                                },
                                modifier = Modifier.testTag("engine_chip_${engine.id}"),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (selected) Color(0xFF0284C7).copy(alpha = 0.24f) else Color.Transparent
                                )
                            ) {
                                Text(
                                    text = if (selected) "✓ ${engine.shortBadge}" else engine.shortBadge,
                                    fontSize = 10.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isKeyReady) Color.White else Color(0xFFFBBF24)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Dynamic Model selector row for active engine (includes live discovered models)
                    val activeEngineForModels = com.example.data.ai.SwiftAiDiagnostics.resolveEffectiveEngine(
                        preferred = aiDiag.preferredEngine,
                        configuredProviders = aiDiag.configuredProviders
                    )
                    val engineModels = aiDiag.modelsFor(activeEngineForModels, aiDiag.selectedModel)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        engineModels.forEach { modelId ->
                            val selected = aiDiag.selectedModel == modelId
                            OutlinedButton(
                                onClick = {
                                    val switched = viewModel.selectSingleAiProviderAndModel(activeEngineForModels, modelId)
                                    if (!switched) {
                                        viewModel.navigateTo(com.example.ui.ScreenDestination.AI_PROVIDER_SETUP)
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent
                                )
                            ) {
                                Text(
                                    if (selected) "✓ $modelId" else modelId,
                                    fontSize = 10.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedButton(
                        onClick = { viewModel.navigateTo(com.example.ui.ScreenDestination.AI_PROVIDER_SETUP) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                            .testTag("open_connected_accounts_ai_button")
                    ) {
                        Text(
                            "Choose AI & Enter API Key (16 Providers · Free & Paid)",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Button(
                        onClick = { viewModel.runAiConnectionTest() },
                        enabled = !isTestingAi,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("test_ai_connection_button")
                            .btnBounce()
                    ) {
                        Text(
                            if (isTestingAi) "Testing AI Connection..." else "Test AI Connection",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (!aiTestSummary.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            aiTestSummary ?: "",
                            fontSize = 11.sp,
                            color = Color(0xFFCBD5E1),
                            lineHeight = 15.sp
                        )
                    }

                    // Expandable Developer App Check Setup & Physical Device Debug Token helper
                    val usingByokInTools = activeEngineForModels != com.example.data.ai.AiEngineProvider.GEMINI ||
                        activeEngineForModels.id in aiDiag.configuredProviders
                    val attestationNeedsAttention = !usingByokInTools && (
                        aiDiag.appCheckAttestationVerified == false ||
                            aiDiag.lastHttpStatusCode == 401 ||
                            aiDiag.lastHttpStatusCode == 403
                        )
                    var showAppCheckSetup by remember(attestationNeedsAttention) {
                        mutableStateOf(attestationNeedsAttention)
                    }
                    val clipboardManager = LocalClipboardManager.current
                    val localDebugUuid = remember(aiDiag.appCheckProvider, aiDiag.appCheckAttestationVerified) {
                        viewModel.getLocalDeviceDebugUuid()
                    }
                    var customDebugTokenInput by remember { mutableStateOf("") }
                    var customSiteKeyInput by remember { mutableStateOf(getCustomRecaptchaSiteKey(context)) }
                    var selectedMode by remember { mutableStateOf(getAppCheckModeOverride(context)) }

                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { showAppCheckSetup = !showAppCheckSetup },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .testTag("toggle_app_check_setup_button")
                    ) {
                        Text(
                            if (showAppCheckSetup) "Hide App Check Device Setup" else "App Check Device Setup (Dev)",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (showAppCheckSetup) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF0B1220))
                                .border(1.dp, Color(0xFF1E3A8A), RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Firebase App Check — Physical Device Setup",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF93C5FD)
                            )
                            Text(
                                "Sideloaded debug APKs on phones do not receive the emulator debug token intent. Register this phone's Debug UUID in Firebase Console -> App Check -> Apps -> SWIFT -> Manage debug tokens, or switch provider.",
                                fontSize = 10.sp,
                                color = Color(0xFFCBD5E1),
                                lineHeight = 14.sp
                            )
                            Text(
                                "Package: ${BuildConfig.APPLICATION_ID}\nFirebase App ID: 1:207530468302:android:da15a1eef423333015019f",
                                fontSize = 10.sp,
                                color = Color(0xFF94A3B8),
                                fontFamily = FontFamily.Monospace
                            )

                            if (BuildConfig.DEBUG && !isIntentDebugTokenInjected() && !localDebugUuid.isNullOrBlank()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFF0F172A))
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        "This Device's Debug Token UUID:",
                                        fontSize = 10.sp,
                                        color = Color(0xFF94A3B8)
                                    )
                                    Text(
                                        localDebugUuid,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF38BDF8)
                                    )
                                    OutlinedButton(
                                        onClick = {
                                            clipboardManager.setText(AnnotatedString(localDebugUuid))
                                            viewModel.showNotification("Debug UUID copied. Add it in Firebase Console -> App Check -> Manage debug tokens.")
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(42.dp)
                                            .testTag("copy_debug_uuid_button")
                                    ) {
                                        Text("Copy Device Debug UUID", fontSize = 11.sp)
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = customDebugTokenInput,
                                onValueChange = { customDebugTokenInput = it },
                                label = { Text("Registered Debug Token UUID (Optional)", fontSize = 11.sp) },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("custom_debug_token_input")
                            )

                            Button(
                                onClick = { viewModel.applyDebugTokenAndTest(customDebugTokenInput) },
                                enabled = !isTestingAi && customDebugTokenInput.isNotBlank(),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(44.dp)
                                    .testTag("apply_debug_token_button")
                            ) {
                                Text("Apply Debug Token & Retest", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        selectedMode = "debug"
                                        viewModel.switchAppCheckProviderAndTest("debug", customSiteKeyInput)
                                    },
                                    enabled = !isTestingAi,
                                    modifier = Modifier.weight(1f).height(42.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = if (selectedMode != "recaptcha") Color(0xFF1D4ED8).copy(alpha = 0.25f) else Color.Transparent
                                    )
                                ) {
                                    Text("Use Debug Provider", fontSize = 10.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        selectedMode = "recaptcha"
                                        viewModel.switchAppCheckProviderAndTest("recaptcha", customSiteKeyInput)
                                    },
                                    enabled = !isTestingAi,
                                    modifier = Modifier.weight(1f).height(42.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = if (selectedMode == "recaptcha") Color(0xFF1D4ED8).copy(alpha = 0.25f) else Color.Transparent
                                    )
                                ) {
                                    Text("Use reCAPTCHA", fontSize = 10.sp)
                                }
                            }

                            OutlinedTextField(
                                value = customSiteKeyInput,
                                onValueChange = { customSiteKeyInput = it },
                                label = { Text("Custom Android reCAPTCHA Site Key (Optional)", fontSize = 11.sp) },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("custom_recaptcha_site_key_input")
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Real-Time Developer Auth & Firebase Diagnostics Card
            val authDiag by viewModel.authDiagnostics.collectAsState()
            val sbHealth by viewModel.backendHealth.collectAsState()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, Color(0xFF263238), RoundedCornerShape(20.dp))
                    .padding(18.dp)
                    .animPopIn()
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Auth & Firebase Diagnostics",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "Firebase Auth, Firestore & App Check telemetry (tokens redacted)",
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 11.sp,
                                color = Color.Gray
                            )
                        }
                        val sbBadgeColor = when (sbHealth) {
                            is com.example.data.auth.BackendHealthState.Ready -> Color(0xFF22C55E)
                            is com.example.data.auth.BackendHealthState.Checking -> Color(0xFF38BDF8)
                            is com.example.data.auth.BackendHealthState.Unreachable -> Color(0xFFF59E0B)
                            is com.example.data.auth.BackendHealthState.Misconfigured -> Color(0xFFEF4444)
                        }
                        val sbLabel = when (sbHealth) {
                            is com.example.data.auth.BackendHealthState.Ready -> "Connected"
                            is com.example.data.auth.BackendHealthState.Checking -> "Checking"
                            is com.example.data.auth.BackendHealthState.Unreachable -> "Unreachable"
                            is com.example.data.auth.BackendHealthState.Misconfigured -> "Misconfigured"
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(sbBadgeColor.copy(alpha = 0.2f))
                                .border(1.dp, sbBadgeColor, RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(sbLabel, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = sbBadgeColor)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0F1115))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        AiDiagMetricRow("Firebase Project:", authDiag.firebaseProjectId.ifBlank { "Unset" }, Color(0xFF38BDF8))
                        AiDiagMetricRow("Firestore DB:", authDiag.firestoreDatabaseId.ifBlank { "Unset" })
                        AiDiagMetricRow("App Check:", authDiag.appCheckSummary.ifBlank { "Unchecked" })
                        AiDiagMetricRow("Google Web Client:", if (authDiag.googleWebClientConfigured) "Configured" else "Missing")
                        AiDiagMetricRow("Last Auth Stage:", authDiag.lastStage?.label ?: "None")
                        if (!authDiag.lastErrorSummary.isNullOrBlank()) {
                            Text(
                                "Last Error (${authDiag.lastErrorCategory ?: "Auth"}): ${authDiag.lastErrorSummary}",
                                fontSize = 10.sp,
                                color = Color(0xFFFCA5A5),
                                lineHeight = 14.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedButton(
                        onClick = { viewModel.retryBackendInitialization() },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                    ) {
                        Text("Check Firebase Health", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Real-Time Centralized Microphone Diagnostics Card
            val micDiag by viewModel.micManager.diagnostics.collectAsState()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, Color(0xFF263238), RoundedCornerShape(20.dp))
                    .padding(18.dp)
                    .animPopIn()
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                "Microphone Diagnostics & Session State",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "Single-owner session lifecycle monitor",
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 11.sp,
                                color = Color.Gray
                            )
                        }

                        val badgeColor = when (micDiag.state) {
                            com.example.system.MicrophoneState.IDLE -> Color.Gray
                            com.example.system.MicrophoneState.WAKE_WORD_LISTENING -> Color(0xFF0284C7)
                            com.example.system.MicrophoneState.STARTING_RECOGNITION -> Color(0xFFEAB308)
                            com.example.system.MicrophoneState.LISTENING_TO_USER -> Color(0xFF22C55E)
                            com.example.system.MicrophoneState.PROCESSING_SPEECH -> Color(0xFFA855F7)
                            com.example.system.MicrophoneState.SPEAKING_RESPONSE -> Color(0xFF3B82F6)
                            com.example.system.MicrophoneState.PAUSED -> Color(0xFF64748B)
                            com.example.system.MicrophoneState.STOPPING -> Color(0xFFF97316)
                            com.example.system.MicrophoneState.ERROR -> Color(0xFFEF4444)
                        }

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(badgeColor.copy(alpha = 0.2f))
                                .border(1.dp, badgeColor, RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                micDiag.state.name,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = badgeColor
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Metrics Grid
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0F1115))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Active Owner:", fontSize = 11.sp, color = Color.Gray)
                            Text(micDiag.owner, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Active Session ID:", fontSize = 11.sp, color = Color.Gray)
                            Text("#${micDiag.activeSessionId}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF38BDF8))
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Wake-Word Listening:", fontSize = 11.sp, color = Color.Gray)
                            Text(if (micDiag.isWakeWordActive) "Active" else "Inactive", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (micDiag.isWakeWordActive) Color(0xFF22C55E) else Color.Gray)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("User Voice Command:", fontSize = 11.sp, color = Color.Gray)
                            Text(if (micDiag.isUserListeningActive) "Capturing" else "Idle", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (micDiag.isUserListeningActive) Color(0xFF22C55E) else Color.Gray)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Clean Session Restarts:", fontSize = 11.sp, color = Color.Gray)
                            Text("${micDiag.restartCount}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Total Handled Errors:", fontSize = 11.sp, color = Color.Gray)
                            Text("${micDiag.errorCount} (${micDiag.lastError})", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (micDiag.errorCount > 0) Color(0xFFF59E0B) else Color.Gray)
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val hasAudio = androidx.core.content.ContextCompat.checkSelfPermission(
                                    context,
                                    android.Manifest.permission.RECORD_AUDIO
                                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                                if (!hasAudio) {
                                    pendingMicTestAction = "wake"
                                    toolsMicPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                                } else {
                                    viewModel.micManager.startWakeWordListening("ManualTest") { _, w ->
                                        viewModel.showNotification("Wake word: $w")
                                    }
                                    viewModel.showNotification("Listening for wake word 'Swift'...")
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Test Wake Word", fontSize = 10.sp)
                        }

                        Button(
                            onClick = {
                                viewModel.micManager.stopListening()
                                viewModel.showNotification("Microphone hardware completely released")
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF1E2430),
                                contentColor = Color(0xFFEF4444)
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Release Mic", fontSize = 10.sp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Voice Audio Meter & Masculine Voice Customizer Card
            val voicePitch by viewModel.voiceEngine.currentPitch.collectAsState()
            val voiceRate by viewModel.voiceEngine.currentSpeechRate.collectAsState()
            val selectedVoiceName by viewModel.voiceEngine.selectedVoiceName.collectAsState()

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                    .padding(20.dp)
                    .animPopIn()
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Male Voice Engine (Boy / Baritone)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "Profile: ${selectedVoiceName ?: "Deep Male"} · Pitch: ${(voicePitch * 100).toInt()}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF38BDF8)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Audio Meter Graphic
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF0F1115))
                            .border(1.dp, Color(0xFF23262D), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf(meter1, meter2, meter3, meter1 * 0.8f, meter2 * 0.9f, meter3 * 1.1f).forEach { m ->
                                val heightDp = if (isVoiceTesting) (50.dp * m).coerceIn(8.dp, 50.dp) else 8.dp
                                Box(
                                    modifier = Modifier
                                        .width(8.dp)
                                        .height(heightDp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(
                                            if (isVoiceTesting) MaterialTheme.colorScheme.primary
                                             else Color.DarkGray
                                        )
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Pitch Customization Slider
                    Text(
                        "Voice Pitch (${if (voicePitch < 0.55f) "Deep Bass" else if (voicePitch < 0.68f) "Deep Male Baritone" else "Natural Male"})",
                        fontSize = 12.sp,
                        color = Color.LightGray,
                        fontWeight = FontWeight.Medium
                    )
                    androidx.compose.material3.Slider(
                        value = voicePitch,
                        onValueChange = { newPitch ->
                            viewModel.voiceEngine.setPitch(newPitch)
                        },
                        valueRange = 0.45f..0.85f,
                        steps = 8,
                        colors = androidx.compose.material3.SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary
                        )
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { viewModel.voiceEngine.previewMaleVoice() },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier.weight(1f).height(44.dp).btnBounce()
                        ) {
                            Icon(Icons.Default.VolumeUp, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Hear Boy Voice", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }

                        OutlinedButton(
                            onClick = {
                                val hasAudio = androidx.core.content.ContextCompat.checkSelfPermission(
                                    context,
                                    android.Manifest.permission.RECORD_AUDIO
                                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                                if (!hasAudio) {
                                    pendingMicTestAction = "test"
                                    toolsMicPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                                } else {
                                    viewModel.startVoiceTest()
                                }
                            },
                            enabled = !isVoiceTesting,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).height(44.dp).btnBounce()
                        ) {
                            Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (isVoiceTesting) "Listening..." else "Test Mic", fontSize = 12.sp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Macro Phrases Section
            Text(
                "Trained Macro Phrases",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )

            Spacer(modifier = Modifier.height(10.dp))

            macroPhrases.forEach { (phrase, desc) ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                        .clickable { viewModel.sendUserMessage(phrase.replace("\"", "").replace("Swift, ", "")) }
                        .padding(14.dp)
                        .btnBounce()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = "Run",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                phrase,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 13.sp
                            )
                            Text(
                                desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.Gray,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Keymapper Hardware Simulation
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                    .padding(16.dp)
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.TouchApp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            "Keymapper Hardware Test",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        keymapperTestStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray,
                        fontSize = 11.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            keymapperTestStatus = "Key sequence detected: Triggering Swift wake word"
                            viewModel.voiceEngine.speak("Swift keymapper activated.")
                            viewModel.showNotification("Swift triggered via Keymapper")
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .btnBounce()
                    ) {
                        Text("Simulate Keymapper Hardware Trigger")
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Proactive Capability Audit Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                    .padding(16.dp)
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Security,
                            contentDescription = null,
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            "Proactive System & Capability Audit",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "SWIFT inspects active permissions, missing modules, and background services to recommend system optimizations.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray,
                        fontSize = 11.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            val recs = com.example.data.tools.SwiftToolRegistry.discoverCapabilities(context)
                            val message = if (recs.isEmpty()) "All SWIFT system capabilities are fully operational!" else recs.joinToString("\n")
                            viewModel.showNotification(message.take(80))
                            viewModel.voiceEngine.speak("Capability audit complete. " + if (recs.isEmpty()) "All modules active." else recs.first())
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF0284C7),
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .btnBounce()
                    ) {
                        Text("Run Capability & System Audit")
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Play Protect & Installation Guidance
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF0F172A))
                    .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(16.dp))
                    .padding(16.dp)
            ) {
                Column {
                    Text(
                        "🛡️ Google Play Protect Installation Info",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "When sideloading debug APKs on Android 14, Play Protect scans system permissions.\n\n• Target SDK is set to API 34 (Android 14 standard) for maximum compatibility.\n• Sideloaded debug builds can be installed with confidence.\n• Once published on Play Store, Play Protect approval is automatic.",
                        fontSize = 11.sp,
                        color = Color(0xFF94A3B8),
                        lineHeight = 16.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun AiDiagMetricRow(
    label: String,
    value: String,
    valueColor: Color = Color.White
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = Color.Gray,
            modifier = Modifier.padding(end = 8.dp)
        )
        Text(
            text = value,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = valueColor
        )
    }
}

