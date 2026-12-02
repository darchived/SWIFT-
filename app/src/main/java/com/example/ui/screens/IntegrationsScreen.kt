package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ai.AiBillingTier
import com.example.data.ai.AiEngineProvider
import com.example.data.ai.AiProviderCategory
import com.example.data.ai.SwiftAiDiagnostics
import com.example.data.model.ConnectionStatus
import com.example.data.model.SwiftConnectedAccount
import com.example.data.security.SecureScreenGuard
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
    onBack: () -> Unit,
    onOpenProviderSetup: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val isDark by viewModel.isDarkTheme.collectAsState()
    val connections by viewModel.connectedAccounts.collectAsState()
    val aiDiag by viewModel.aiDiagnostics.collectAsState()

    val bgColor = if (isDark) SwiftBlack else SwiftLightBg
    val cardBg = if (isDark) SwiftDarkSurface else SwiftLightSurface
    val cardBorder = if (isDark) SwiftDarkBorder else SwiftLightBorder
    val textPrimary = if (isDark) Color.White else Color(0xFF0F172A)
    val textSecondary = if (isDark) SwiftTextGrey else Color(0xFF64748B)

    var selectedCategory by remember { mutableStateOf(AiProviderCategory.ALL) }

    var pendingProvider by remember { mutableStateOf<AiEngineProvider?>(null) }
    var pendingModelInput by remember { mutableStateOf("") }
    var apiKeyInput by remember { mutableStateOf("") }
    var customBaseUrlInput by remember { mutableStateOf("") }
    var providerErrorMsg by remember { mutableStateOf<String?>(null) }

    var showElevenLabsDialog by remember { mutableStateOf(false) }
    var elevenLabsKeyInput by remember { mutableStateOf("") }
    var elevenLabsStatusMsg by remember { mutableStateOf<String?>(null) }
    var isVerifyingKey by remember { mutableStateOf(false) }

    SecureScreenGuard(enabled = pendingProvider != null || showElevenLabsDialog)

    val activeEngine = SwiftAiDiagnostics.resolveEffectiveEngine(
        preferred = aiDiag.preferredEngine,
        configuredProviders = aiDiag.configuredProviders
    )

    val filteredAiProviders = remember(selectedCategory) {
        AiEngineProvider.selectableProviders.filter { provider ->
            when (selectedCategory) {
                AiProviderCategory.ALL -> true
                AiProviderCategory.FREE_TIER -> provider.billingTier.isFreeFriendly
                else -> provider.category == selectedCategory
            }
        }
    }

    val utilityAccounts = remember(connections) {
        connections.filter { it.provider == "google" || it.provider == "elevenlabs" }
    }

    fun openConnectDialog(provider: AiEngineProvider, desiredModel: String) {
        pendingProvider = provider
        pendingModelInput = desiredModel.ifBlank { viewModel.getSavedModelForProvider(provider) }
        apiKeyInput = ""
        customBaseUrlInput = if (provider == AiEngineProvider.CUSTOM) {
            viewModel.getCustomRouterSettings().first
        } else {
            provider.baseUrl
        }
        providerErrorMsg = null
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("AI Selection & Accounts", fontWeight = FontWeight.Bold, color = textPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("integrations_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = textPrimary)
                    }
                },
                actions = {
                    IconButton(onClick = {
                        val uid = viewModel.authManager.getActiveSession()?.userId
                        scope.launch {
                            if (uid != null) {
                                viewModel.connectionsManager.refreshConnections(uid)
                            } else {
                                viewModel.connectionsManager.refreshLocalOnlyConnections()
                            }
                            viewModel.showNotification("AI connections refreshed")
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
            // Active Single-AI Banner
            item {
                val isCurrentReady = activeEngine == AiEngineProvider.GEMINI ||
                    activeEngine.id in aiDiag.configuredProviders
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(cardBg)
                        .border(
                            BorderStroke(
                                1.dp,
                                if (isCurrentReady) Color(0xFF22C55E).copy(alpha = 0.65f) else Color(0xFFF59E0B)
                            ),
                            RoundedCornerShape(16.dp)
                        )
                        .padding(16.dp)
                ) {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(
                                    Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    tint = Color(0xFF38BDF8),
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    "Active AI: ${activeEngine.shortBadge}",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = textPrimary
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        (if (isCurrentReady) Color(0xFF22C55E) else Color(0xFFF59E0B))
                                            .copy(alpha = 0.16f)
                                    )
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    if (isCurrentReady) "1 Active" else "Key Needed",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isCurrentReady) Color(0xFF22C55E) else Color(0xFFF59E0B)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "Model: ${aiDiag.selectedModel} (${activeEngine.category.label})",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF38BDF8)
                        )
                        Spacer(modifier = Modifier.height(6.dp))

                        var bannerModelDropdownExpanded by remember { mutableStateOf(false) }
                        val activeDropdownModels = aiDiag.modelsFor(activeEngine, aiDiag.selectedModel)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                OutlinedButton(
                                    enabled = isCurrentReady,
                                    onClick = { bannerModelDropdownExpanded = true },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(40.dp)
                                        .testTag("integrations_model_dropdown_anchor")
                                ) {
                                    Text(
                                        text = if (isCurrentReady) aiDiag.selectedModel else "Validate Key First",
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(Icons.Default.ArrowDropDown, contentDescription = "Select Model", modifier = Modifier.size(18.dp))
                                }

                                DropdownMenu(
                                    expanded = bannerModelDropdownExpanded && isCurrentReady,
                                    onDismissRequest = { bannerModelDropdownExpanded = false }
                                ) {
                                    activeDropdownModels.forEach { modelId ->
                                        val isChosen = aiDiag.selectedModel == modelId
                                        DropdownMenuItem(
                                            text = { Text(modelId, fontWeight = if (isChosen) FontWeight.Bold else FontWeight.Normal) },
                                            trailingIcon = if (isChosen) {
                                                { Icon(Icons.Default.Check, contentDescription = "Active", tint = Color(0xFF22C55E), modifier = Modifier.size(16.dp)) }
                                            } else null,
                                            onClick = {
                                                bannerModelDropdownExpanded = false
                                                viewModel.selectSingleAiProviderAndModel(activeEngine, modelId)
                                            }
                                        )
                                    }
                                }
                            }

                            Button(
                                onClick = onOpenProviderSetup,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .height(40.dp)
                                    .testTag("open_dedicated_ai_setup_button")
                            ) {
                                Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Key Setup", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "SWIFT runs 1 AI + 1 model at a time. API keys are encrypted on-device with Jetpack EncryptedSharedPreferences.",
                            fontSize = 11.sp,
                            color = textSecondary,
                            lineHeight = 15.sp
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            // Category Filter Bar (All / Everyday Chat / Coding & Complex)
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AiProviderCategory.entries.forEach { category ->
                        val selected = selectedCategory == category
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(
                                    if (selected) Color(0xFF0284C7).copy(alpha = 0.25f) else cardBg
                                )
                                .border(
                                    1.dp,
                                    if (selected) Color(0xFF38BDF8) else cardBorder,
                                    RoundedCornerShape(20.dp)
                                )
                                .clickable { selectedCategory = category }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                                .testTag("category_filter_${category.name.lowercase()}")
                        ) {
                            Text(
                                text = category.label,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) Color(0xFF38BDF8) else textPrimary
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            // Selectable Single-Active AI Provider Cards
            items(filteredAiProviders, key = { it.id }) { provider ->
                val isConnected = provider == AiEngineProvider.GEMINI || provider.id in aiDiag.configuredProviders
                val isActive = activeEngine == provider
                val savedModel = viewModel.getSavedModelForProvider(provider)
                val activeDisplayModel = if (isActive) aiDiag.selectedModel else savedModel
                val modelsList = aiDiag.modelsFor(provider, activeDisplayModel)

                AiProviderSelectionCard(
                    provider = provider,
                    isActive = isActive,
                    isConnected = isConnected,
                    activeModel = activeDisplayModel,
                    models = modelsList,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    onModelSelected = { modelId ->
                        val switched = viewModel.selectSingleAiProviderAndModel(provider, modelId)
                        if (!switched) {
                            openConnectDialog(provider, modelId)
                        }
                    },
                    onPrimaryAction = {
                        when {
                            provider == AiEngineProvider.GEMINI -> {
                                viewModel.selectSingleAiProviderAndModel(provider, activeDisplayModel)
                            }
                            !isConnected -> openConnectDialog(provider, activeDisplayModel)
                            !isActive -> viewModel.selectSingleAiProviderAndModel(provider, activeDisplayModel)
                            else -> openConnectDialog(provider, activeDisplayModel)
                        }
                    },
                    onDisconnect = {
                        val uid = viewModel.authManager.getActiveSession()?.userId
                        scope.launch {
                            viewModel.connectionsManager.disconnectProvider(uid, provider.id)
                            viewModel.showNotification("${provider.shortBadge} API key removed")
                        }
                    }
                )
            }

            item {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Identity & Voice Integrations",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = textPrimary,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }

            items(utilityAccounts, key = { it.provider }) { conn ->
                ConnectionCard(
                    conn = conn,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    onPrimaryActionClick = {
                        if (conn.provider == "elevenlabs") {
                            elevenLabsKeyInput = ""
                            elevenLabsStatusMsg = null
                            showElevenLabsDialog = true
                        } else {
                            val uid = viewModel.authManager.getActiveSession()?.userId
                            if (uid == null) {
                                viewModel.showNotification("Sign in with Google first.")
                                return@ConnectionCard
                            }
                            scope.launch {
                                viewModel.connectionsManager.refreshConnections(uid)
                                viewModel.showNotification("Google account status refreshed via Firebase Auth")
                            }
                        }
                    },
                    onDisconnectClick = {
                        val uid = viewModel.authManager.getActiveSession()?.userId
                        if (conn.provider == "elevenlabs") {
                            scope.launch {
                                viewModel.connectionsManager.disconnectProvider(uid, conn.provider)
                                viewModel.showNotification("${conn.title} disconnected")
                            }
                        }
                    }
                )
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }

    // Unified Live Verification & Activation Dialog for Any BYOK Provider
    pendingProvider?.let { provider ->
        AlertDialog(
            onDismissRequest = { if (!isVerifyingKey) pendingProvider = null },
            title = { Text("Connect ${provider.label}") },
            text = {
                Column {
                    Text(
                        "${provider.roleSummary}. Your key is verified live against ${provider.shortBadge} servers, encrypted in Android Keystore, and set as your 1 active AI.",
                        fontSize = 12.sp,
                        color = Color.Gray
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    if (provider == AiEngineProvider.CUSTOM) {
                        OutlinedTextField(
                            value = customBaseUrlInput,
                            onValueChange = { customBaseUrlInput = it; providerErrorMsg = null },
                            label = { Text("Router Base URL (e.g. https://api.deepseek.com/v1)") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("custom_router_url_input")
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    OutlinedTextField(
                        value = pendingModelInput,
                        onValueChange = { pendingModelInput = it; providerErrorMsg = null },
                        label = { Text("Model ID") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("provider_model_id_input")
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it; providerErrorMsg = null },
                        label = {
                            Text(
                                if (provider == AiEngineProvider.CUSTOM) "API Key (${provider.keyHint})"
                                else "${provider.shortBadge} API Key (${provider.keyHint})"
                            )
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("provider_api_key_input")
                    )

                    if (providerErrorMsg != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(providerErrorMsg.orEmpty(), fontSize = 12.sp, color = Color(0xFFEF4444))
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !isVerifyingKey,
                    modifier = Modifier.testTag("verify_provider_button"),
                    onClick = {
                        val uid = viewModel.authManager.getActiveSession()?.userId
                        isVerifyingKey = true
                        scope.launch {
                            val res = viewModel.connectionsManager.connectAiProviderKey(
                                userId = uid,
                                provider = provider,
                                rawApiKey = apiKeyInput,
                                selectedModel = pendingModelInput,
                                customBaseUrl = customBaseUrlInput
                            )
                            isVerifyingKey = false
                            res.onSuccess { msg ->
                                pendingProvider = null
                                viewModel.aiService.refreshEngineConfiguration()
                                viewModel.showNotification(msg)
                            }.onFailure { err ->
                                providerErrorMsg = err.message
                            }
                        }
                    }
                ) { Text(if (isVerifyingKey) "Verifying..." else "Verify & Use AI") }
            },
            dismissButton = {
                TextButton(enabled = !isVerifyingKey, onClick = { pendingProvider = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showElevenLabsDialog) {
        AlertDialog(
            onDismissRequest = { if (!isVerifyingKey) showElevenLabsDialog = false },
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
                        val uid = viewModel.authManager.getActiveSession()?.userId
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
            dismissButton = { TextButton(enabled = !isVerifyingKey, onClick = { showElevenLabsDialog = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun AiProviderSelectionCard(
    provider: AiEngineProvider,
    isActive: Boolean,
    isConnected: Boolean,
    activeModel: String,
    models: List<String>,
    cardBg: Color,
    cardBorder: Color,
    textPrimary: Color,
    textSecondary: Color,
    onModelSelected: (String) -> Unit,
    onPrimaryAction: () -> Unit,
    onDisconnect: () -> Unit
) {
    val borderStrokeColor = if (isActive) Color(0xFF38BDF8) else cardBorder
    val statusColor = when {
        isActive && isConnected -> Color(0xFF22C55E)
        isConnected -> Color(0xFF38BDF8)
        else -> Color(0xFFF59E0B)
    }
    val statusLabel = when {
        isActive && isConnected -> "ACTIVE"
        isConnected -> "Connected"
        else -> "Key Needed"
    }
    val catColor = when (provider.category) {
        AiProviderCategory.DIRECT -> Color(0xFF38BDF8)
        AiProviderCategory.EVERYDAY -> Color(0xFF10B981)
        AiProviderCategory.ROUTER -> Color(0xFF8B5CF6)
        AiProviderCategory.CODING -> Color(0xFFF472B6)
        else -> Color(0xFF0EA5E9)
    }
    val billingColor = when (provider.billingTier) {
        AiBillingTier.FREE_KEY -> Color(0xFF22C55E)
        AiBillingTier.FREE_MODELS_ROUTER -> Color(0xFF14B8A6)
        AiBillingTier.CREDITS_REQUIRED -> Color(0xFFF59E0B)
        AiBillingTier.CUSTOM_ENDPOINT -> Color(0xFF94A3B8)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .border(BorderStroke(if (isActive) 1.5.dp else 1.dp, borderStrokeColor), RoundedCornerShape(16.dp))
            .padding(16.dp)
            .testTag("ai_provider_card_${provider.id}")
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(provider.label, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = textPrimary)
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(billingColor.copy(alpha = 0.16f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(provider.billingTier.badge, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = billingColor)
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(catColor.copy(alpha = 0.16f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(provider.category.label, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = catColor)
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(statusColor.copy(alpha = 0.18f))
                        .border(1.dp, statusColor, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(statusLabel, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = statusColor)
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(provider.roleSummary, fontSize = 12.sp, color = textSecondary)

            Spacer(modifier = Modifier.height(10.dp))
            Text("Choose Model:", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = textSecondary)
            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                models.forEach { modelId ->
                    val chipSelected = isActive && activeModel == modelId
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (chipSelected) Color(0xFF0284C7).copy(alpha = 0.25f)
                                else Color.Transparent
                            )
                            .border(
                                1.dp,
                                if (chipSelected) Color(0xFF38BDF8) else cardBorder,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable { onModelSelected(modelId) }
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                            .testTag("model_chip_${provider.id}_$modelId")
                    ) {
                        Text(
                            text = if (chipSelected) "✓ $modelId" else modelId,
                            fontSize = 11.sp,
                            fontWeight = if (chipSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (chipSelected) Color(0xFF38BDF8) else textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onPrimaryAction,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isActive && isConnected) Color(0xFF1E293B) else MaterialTheme.colorScheme.primary,
                        contentColor = if (isActive && isConnected) Color.White else MaterialTheme.colorScheme.onPrimary
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .testTag("connect_action_${provider.id}")
                        .btnBounce()
                ) {
                    Icon(
                        if (isConnected) Icons.Default.CheckCircle else Icons.Default.Key,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    val btnLabel = when {
                        provider == AiEngineProvider.GEMINI && isActive -> "Active (Firebase AI)"
                        provider == AiEngineProvider.GEMINI -> "Use Gemini"
                        !isConnected -> "Connect API Key"
                        !isActive -> "Use ${provider.shortBadge}"
                        else -> "Update Key / Model"
                    }
                    Text(btnLabel, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }

                if (isConnected && provider != AiEngineProvider.GEMINI) {
                    OutlinedButton(
                        onClick = onDisconnect,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .height(42.dp)
                            .testTag("disconnect_action_${provider.id}")
                    ) {
                        Icon(Icons.Default.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Remove Key", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionCard(
    conn: SwiftConnectedAccount,
    cardBg: Color,
    cardBorder: Color,
    textPrimary: Color,
    textSecondary: Color,
    onPrimaryActionClick: () -> Unit,
    onDisconnectClick: () -> Unit
) {
    val isConnected = conn.status == ConnectionStatus.CONNECTED
    val isKeyProvider = conn.provider == "elevenlabs"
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
            .testTag("connection_card_${conn.provider}")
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
                    onClick = onPrimaryActionClick,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .testTag("connect_action_${conn.provider}")
                        .btnBounce()
                ) {
                    Icon(
                        if (isKeyProvider) Icons.Default.Key else Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    val label = when {
                        isKeyProvider && isConnected -> "Update API Key"
                        isKeyProvider -> "Verify API Key"
                        else -> "Sync Identity"
                    }
                    Text(label, fontSize = 12.sp)
                }
                if (isConnected && isKeyProvider) {
                    OutlinedButton(
                        onClick = onDisconnectClick,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .height(40.dp)
                            .testTag("disconnect_action_${conn.provider}")
                    ) {
                        Icon(Icons.Default.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Remove Key", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

