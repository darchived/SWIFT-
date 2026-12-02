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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ai.AiBillingTier
import com.example.data.ai.AiEngineProvider
import com.example.data.ai.AiProviderCategory
import com.example.data.ai.SwiftAiDiagnostics
import com.example.data.security.SecureScreenGuard
import com.example.data.security.SwiftKeyConfigProvider
import com.example.data.security.SwiftSecureStore
import com.example.ui.SwiftMainViewModel
import com.example.ui.theme.SwiftBlack
import com.example.ui.theme.SwiftDarkBorder
import com.example.ui.theme.SwiftDarkSurface
import com.example.ui.theme.SwiftLightBg
import com.example.ui.theme.SwiftLightBorder
import com.example.ui.theme.SwiftLightSurface
import com.example.ui.theme.SwiftTextGrey
import com.example.ui.theme.animPopIn
import com.example.ui.theme.btnBounce
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiProviderSetupScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    // Block screenshots & task-switcher snapshots while viewing or entering secret API keys
    SecureScreenGuard(enabled = true)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark by viewModel.isDarkTheme.collectAsState()
    val aiDiag by viewModel.aiDiagnostics.collectAsState()
    val isTestingAi by viewModel.isTestingConnection.collectAsState()
    val aiTestSummary by viewModel.connectionTestSummary.collectAsState()

    val secureStore = remember(context) { SwiftSecureStore(context) }
    val isEncryptedVaultActive = remember(secureStore) { secureStore.isEncryptedSharedPreferencesActive }

    val activeEngine = SwiftAiDiagnostics.resolveEffectiveEngine(
        preferred = aiDiag.preferredEngine,
        configuredProviders = aiDiag.configuredProviders
    )

    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(AiProviderCategory.ALL) }
    var selectedProvider by remember { mutableStateOf(activeEngine) }
    var apiKeyInput by remember(selectedProvider) { mutableStateOf("") }
    var revealApiKey by remember { mutableStateOf(false) }
    var customBaseUrlInput by remember(selectedProvider) {
        mutableStateOf(
            if (selectedProvider == AiEngineProvider.CUSTOM) {
                viewModel.getCustomRouterSettings().first
            } else {
                selectedProvider.baseUrl
            }
        )
    }
    var customModelInput by remember(selectedProvider) { mutableStateOf("") }
    var isValidatingKey by remember { mutableStateOf(false) }
    var validationFeedback by remember(selectedProvider) { mutableStateOf<String?>(null) }
    var validationSucceeded by remember(selectedProvider) { mutableStateOf(false) }
    var modelDropdownExpanded by remember { mutableStateOf(false) }

    val bgColor = if (isDark) SwiftBlack else SwiftLightBg
    val cardBg = if (isDark) SwiftDarkSurface else SwiftLightSurface
    val cardBorder = if (isDark) SwiftDarkBorder else SwiftLightBorder
    val textPrimary = if (isDark) Color.White else Color(0xFF0F172A)
    val textSecondary = if (isDark) SwiftTextGrey else Color(0xFF64748B)

    val savedKeyPresentOnDevice = remember(selectedProvider, aiDiag.configuredProviders) {
        if (selectedProvider == AiEngineProvider.GEMINI) {
            SwiftKeyConfigProvider.hasGeminiByokKey(secureStore)
        } else {
            SwiftKeyConfigProvider.getProviderApiKey(secureStore, selectedProvider.id).isNotBlank()
        }
    }

    val isProviderValidated = selectedProvider == AiEngineProvider.GEMINI ||
        selectedProvider.id in aiDiag.configuredProviders

    val currentModelForSelected = remember(
        selectedProvider,
        aiDiag.selectedModel,
        aiDiag.preferredEngine,
        aiDiag.configuredProviders,
        aiDiag.discoveredModelsByProvider
    ) {
        if (activeEngine == selectedProvider) {
            aiDiag.selectedModel
        } else {
            viewModel.getSavedModelForProvider(selectedProvider)
        }
    }

    val discoveredCount = aiDiag.discoveredModelsByProvider[selectedProvider.id]?.size ?: 0
    val dropdownModels = remember(selectedProvider, currentModelForSelected, aiDiag.discoveredModelsByProvider) {
        aiDiag.modelsFor(selectedProvider, currentModelForSelected)
    }

    val filteredProviders = remember(selectedCategory, searchQuery) {
        val q = searchQuery.trim().lowercase()
        AiEngineProvider.selectableProviders.filter { provider ->
            val matchesCat = when (selectedCategory) {
                AiProviderCategory.ALL -> true
                AiProviderCategory.FREE_TIER -> provider.billingTier.isFreeFriendly
                else -> provider.category == selectedCategory
            }
            val matchesQuery = q.isBlank() ||
                provider.label.lowercase().contains(q) ||
                provider.roleSummary.lowercase().contains(q) ||
                provider.billingTier.badge.lowercase().contains(q) ||
                provider.category.label.lowercase().contains(q)
            matchesCat && matchesQuery
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "AI Providers & API Keys",
                        fontWeight = FontWeight.Bold,
                        color = textPrimary
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("ai_provider_setup_back_button")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = textPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = bgColor)
            )
        },
        containerColor = bgColor
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 620.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 10.dp)
                    .testTag("ai_provider_setup_screen")
            ) {
                // Active 1-AI Banner + Hardware Encryption + Anti-Screen-Capture Shield
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(cardBg)
                        .border(
                            BorderStroke(
                                1.2.dp,
                                if (activeEngine == AiEngineProvider.GEMINI || activeEngine.id in aiDiag.configuredProviders) {
                                    Color(0xFF22C55E).copy(alpha = 0.65f)
                                } else {
                                    Color(0xFFF59E0B)
                                }
                            ),
                            RoundedCornerShape(18.dp)
                        )
                        .padding(16.dp)
                        .animPopIn()
                ) {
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
                                "Active AI: ${activeEngine.label}",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF0284C7).copy(alpha = 0.18f))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                "1 Active",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF38BDF8)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "Current Model: ${aiDiag.selectedModel}",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF38BDF8)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Shield,
                            contentDescription = "Encrypted Key Storage & Screen Shield",
                            tint = Color(0xFF22C55E),
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            if (isEncryptedVaultActive) {
                                "EncryptedSharedPreferences (AES-256-GCM) · FLAG_SECURE Active"
                            } else {
                                "Keystore-backed Vault · FLAG_SECURE Active"
                            },
                            fontSize = 11.sp,
                            color = Color(0xFF22C55E),
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Step 1: Choose AI Provider (with Free Key vs Credits auto-badges + Search + Categories)
                Text(
                    "1. Choose AI Provider (${AiEngineProvider.selectableProviders.size} Supported)",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = textPrimary
                )
                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search Groq, Gemini, OpenRouter, Cerebras, Claude...", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = textPrimary,
                        unfocusedTextColor = textPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("setup_provider_search_input")
                )

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AiProviderCategory.entries.forEach { category ->
                        val catSelected = selectedCategory == category
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(if (catSelected) Color(0xFF0284C7).copy(alpha = 0.25f) else cardBg)
                                .border(
                                    1.dp,
                                    if (catSelected) Color(0xFF38BDF8) else cardBorder,
                                    RoundedCornerShape(20.dp)
                                )
                                .clickable { selectedCategory = category }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                                .testTag("setup_category_${category.name.lowercase()}")
                        ) {
                            Text(
                                category.label,
                                fontSize = 12.sp,
                                fontWeight = if (catSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (catSelected) Color(0xFF38BDF8) else textPrimary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    filteredProviders.forEach { provider ->
                        val isChosen = selectedProvider == provider
                        val isConnected = provider == AiEngineProvider.GEMINI ||
                            provider.id in aiDiag.configuredProviders
                        val isCurrentlyRunning = activeEngine == provider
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

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (isChosen) Color(0xFF0284C7).copy(alpha = 0.14f) else cardBg
                                )
                                .border(
                                    width = if (isChosen) 1.5.dp else 1.dp,
                                    color = if (isChosen) Color(0xFF38BDF8) else cardBorder,
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .clickable {
                                    selectedProvider = provider
                                    modelDropdownExpanded = false
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                                .testTag("setup_provider_${provider.id}"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    provider.label,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = textPrimary
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.horizontalScroll(rememberScrollState())
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(billingColor.copy(alpha = 0.16f))
                                            .border(0.8.dp, billingColor.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            provider.billingTier.badge,
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = billingColor
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(catColor.copy(alpha = 0.16f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            provider.category.label,
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = catColor
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    provider.roleSummary,
                                    fontSize = 11.sp,
                                    color = textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            val badgeColor = when {
                                isCurrentlyRunning && isConnected -> Color(0xFF22C55E)
                                isConnected -> Color(0xFF38BDF8)
                                else -> Color(0xFFF59E0B)
                            }
                            val badgeText = when {
                                isCurrentlyRunning && isConnected -> "ACTIVE"
                                isConnected -> "Validated"
                                else -> "Key Needed"
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(badgeColor.copy(alpha = 0.16f))
                                    .border(1.dp, badgeColor, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(badgeText, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = badgeColor)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Step 2: Secure API Key Input & Live Validation
                Text(
                    "2. Connect ${selectedProvider.shortBadge} Securely",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = textPrimary
                )
                Spacer(modifier = Modifier.height(8.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(cardBg)
                        .border(1.dp, cardBorder, RoundedCornerShape(16.dp))
                        .padding(16.dp)
                ) {
                    val tierColor = when (selectedProvider.billingTier) {
                        AiBillingTier.FREE_KEY -> Color(0xFF22C55E)
                        AiBillingTier.FREE_MODELS_ROUTER -> Color(0xFF14B8A6)
                        AiBillingTier.CREDITS_REQUIRED -> Color(0xFFF59E0B)
                        AiBillingTier.CUSTOM_ENDPOINT -> Color(0xFF94A3B8)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(tierColor.copy(alpha = 0.10f))
                            .border(0.8.dp, tierColor.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.VerifiedUser,
                            contentDescription = null,
                            tint = tierColor,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            "${selectedProvider.billingTier.badge}: ${selectedProvider.billingTier.detail}",
                            fontSize = 11.sp,
                            color = tierColor,
                            fontWeight = FontWeight.Medium,
                            lineHeight = 14.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    if (selectedProvider == AiEngineProvider.GEMINI) {
                        Text(
                            text = if (savedKeyPresentOnDevice) {
                                "Google AI Studio Key Saved (Direct HTTPS mode — works on sideloaded devices without App Check)."
                            } else {
                                "Firebase AI Logic is built in. For sideloaded APKs hitting App Check 401, enter a free Google AI Studio key (AIza...) below."
                            },
                            fontSize = 11.5.sp,
                            color = if (savedKeyPresentOnDevice) Color(0xFF22C55E) else textSecondary,
                            lineHeight = 15.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${selectedProvider.label} Credentials",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = textPrimary
                            )
                            if (savedKeyPresentOnDevice) {
                                Text(
                                    "Key stored in EncryptedSharedPreferences",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF22C55E)
                                )
                            }
                        }
                    }

                    if (selectedProvider == AiEngineProvider.CUSTOM) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = customBaseUrlInput,
                            onValueChange = {
                                customBaseUrlInput = it
                                validationFeedback = null
                            },
                            label = { Text("Router Base URL (https://.../v1)") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = textPrimary,
                                unfocusedTextColor = textPrimary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("setup_custom_base_url_input")
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = {
                            apiKeyInput = it
                            validationFeedback = null
                        },
                        label = {
                            Text(
                                when {
                                    selectedProvider == AiEngineProvider.GEMINI && savedKeyPresentOnDevice ->
                                        "Replace Gemini AI Studio Key (Optional)"
                                    selectedProvider == AiEngineProvider.GEMINI ->
                                        "Optional Google AI Studio Key (AIza...)"
                                    savedKeyPresentOnDevice ->
                                        "Enter new key to replace (${selectedProvider.keyHint})"
                                    else ->
                                        "${selectedProvider.shortBadge} API Key (${selectedProvider.keyHint})"
                                }
                            )
                        },
                        singleLine = true,
                        visualTransformation = if (revealApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(
                                onClick = { revealApiKey = !revealApiKey },
                                modifier = Modifier.testTag("toggle_api_key_visibility")
                            ) {
                                Icon(
                                    imageVector = if (revealApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (revealApiKey) "Hide API Key" else "Show API Key",
                                    tint = textSecondary
                                )
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = textPrimary,
                            unfocusedTextColor = textPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("setup_api_key_input")
                    )

                    if (!validationFeedback.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            validationFeedback.orEmpty(),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (validationSucceeded) Color(0xFF22C55E) else Color(0xFFEF4444),
                            modifier = Modifier.testTag("validation_feedback_text")
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    if (selectedProvider == AiEngineProvider.GEMINI) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                enabled = !isValidatingKey && apiKeyInput.isNotBlank(),
                                onClick = {
                                    val uid = viewModel.authManager.getActiveSession()?.userId
                                    val targetModel = currentModelForSelected.ifBlank { "gemini-2.5-flash" }
                                    isValidatingKey = true
                                    validationFeedback = null
                                    scope.launch {
                                        val res = viewModel.connectionsManager.connectAiProviderKey(
                                            userId = uid,
                                            provider = AiEngineProvider.GEMINI,
                                            rawApiKey = apiKeyInput,
                                            selectedModel = targetModel
                                        )
                                        isValidatingKey = false
                                        res.onSuccess { msg ->
                                            apiKeyInput = ""
                                            validationSucceeded = true
                                            validationFeedback = "$msg Choose any discovered Gemini model below."
                                            viewModel.aiService.refreshEngineConfiguration()
                                            viewModel.showNotification(msg)
                                        }.onFailure { err ->
                                            validationSucceeded = false
                                            validationFeedback = err.message ?: "Validation failed."
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("validate_save_key_button")
                                    .btnBounce()
                            ) {
                                Text(
                                    if (isValidatingKey) "Verifying..." else "Validate AI Studio Key",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            OutlinedButton(
                                enabled = !isValidatingKey,
                                onClick = {
                                    val chosenModel = currentModelForSelected.ifBlank { selectedProvider.defaultModel }
                                    viewModel.selectSingleAiProviderAndModel(AiEngineProvider.GEMINI, chosenModel)
                                    validationSucceeded = true
                                    validationFeedback = "Gemini activated with model $chosenModel"
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("activate_gemini_button")
                            ) {
                                Text("Use Gemini", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (savedKeyPresentOnDevice) {
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                enabled = !isValidatingKey,
                                onClick = {
                                    val uid = viewModel.authManager.getActiveSession()?.userId
                                    scope.launch {
                                        viewModel.connectionsManager.disconnectProvider(uid, "gemini")
                                        validationSucceeded = false
                                        validationFeedback = "Gemini BYOK key cleared — reverted to Firebase AI default."
                                        viewModel.showNotification("Gemini BYOK key cleared")
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(42.dp)
                                    .testTag("clear_provider_key_button")
                            ) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Clear Gemini BYOK Key", modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Clear Saved AI Studio Key", fontSize = 11.5.sp)
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                enabled = !isValidatingKey,
                                onClick = {
                                    val uid = viewModel.authManager.getActiveSession()?.userId
                                    val targetModel = currentModelForSelected.ifBlank { selectedProvider.defaultModel }
                                    isValidatingKey = true
                                    validationFeedback = null
                                    scope.launch {
                                        val res = viewModel.connectionsManager.connectAiProviderKey(
                                            userId = uid,
                                            provider = selectedProvider,
                                            rawApiKey = apiKeyInput,
                                            selectedModel = targetModel,
                                            customBaseUrl = customBaseUrlInput
                                        )
                                        isValidatingKey = false
                                        res.onSuccess { msg ->
                                            apiKeyInput = ""
                                            validationSucceeded = true
                                            validationFeedback = "$msg Choose a verified model from the dropdown below."
                                            viewModel.aiService.refreshEngineConfiguration()
                                            viewModel.showNotification(msg)
                                        }.onFailure { err ->
                                            validationSucceeded = false
                                            validationFeedback = err.message ?: "Validation failed."
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("validate_save_key_button")
                                    .btnBounce()
                            ) {
                                if (isValidatingKey) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Verifying Live...", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                } else {
                                    Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Validate & Save Key", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }

                            if (savedKeyPresentOnDevice) {
                                OutlinedButton(
                                    enabled = !isValidatingKey,
                                    onClick = {
                                        val uid = viewModel.authManager.getActiveSession()?.userId
                                        scope.launch {
                                            viewModel.connectionsManager.disconnectProvider(uid, selectedProvider.id)
                                            validationSucceeded = false
                                            validationFeedback = "${selectedProvider.shortBadge} key removed from device."
                                            viewModel.showNotification("${selectedProvider.shortBadge} key cleared")
                                        }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("clear_provider_key_button")
                                ) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Clear Key", modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Clear", fontSize = 12.sp)
                                }
                            }
                        }

                        if (!validationSucceeded && !validationFeedback.isNullOrBlank() && apiKeyInput.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                enabled = !isValidatingKey,
                                onClick = {
                                    val uid = viewModel.authManager.getActiveSession()?.userId
                                    val targetModel = currentModelForSelected.ifBlank { selectedProvider.defaultModel }
                                    isValidatingKey = true
                                    scope.launch {
                                        val res = viewModel.connectionsManager.connectAiProviderKey(
                                            userId = uid,
                                            provider = selectedProvider,
                                            rawApiKey = apiKeyInput,
                                            selectedModel = targetModel,
                                            customBaseUrl = customBaseUrlInput,
                                            skipLiveTest = true
                                        )
                                        isValidatingKey = false
                                        res.onSuccess { msg ->
                                            apiKeyInput = ""
                                            validationSucceeded = true
                                            validationFeedback = msg
                                            viewModel.aiService.refreshEngineConfiguration()
                                            viewModel.showNotification(msg)
                                        }.onFailure { err ->
                                            validationSucceeded = false
                                            validationFeedback = err.message ?: "Failed to save key."
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(42.dp)
                                    .testTag("skip_ping_save_key_button")
                            ) {
                                Text(
                                    "Save Key Anyway (Skip Ping)",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Step 3: Validated Model Dropdown Menu Component
                Text(
                    "3. Select ${selectedProvider.shortBadge} Model",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = textPrimary
                )
                Spacer(modifier = Modifier.height(8.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(cardBg)
                        .border(
                            1.dp,
                            if (isProviderValidated) Color(0xFF38BDF8).copy(alpha = 0.55f) else cardBorder,
                            RoundedCornerShape(16.dp)
                        )
                        .padding(16.dp)
                ) {
                    Text(
                        text = if (isProviderValidated) {
                            val liveHint = if (discoveredCount > 0) " ($discoveredCount live models synced)" else ""
                            "${selectedProvider.shortBadge} validated$liveHint. Pick the exact model SWIFT should run:"
                        } else {
                            "Validate your ${selectedProvider.shortBadge} API key in Step 2 above to unlock the model dropdown."
                        },
                        fontSize = 12.sp,
                        color = if (isProviderValidated) textSecondary else Color(0xFFF59E0B)
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Box(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (isProviderValidated) Color(0xFF0F172A) else Color(0xFF111827).copy(alpha = 0.55f)
                                )
                                .border(
                                    1.dp,
                                    if (isProviderValidated) Color(0xFF38BDF8) else cardBorder,
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable(enabled = isProviderValidated) {
                                    modelDropdownExpanded = true
                                }
                                .padding(horizontal = 14.dp)
                                .testTag("validated_model_dropdown_anchor"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (isProviderValidated) Icons.Default.CheckCircle else Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = if (isProviderValidated) Color(0xFF22C55E) else Color(0xFFF59E0B),
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (isProviderValidated) {
                                        currentModelForSelected.ifBlank { selectedProvider.defaultModel }
                                    } else {
                                        "Locked · Validate API Key First"
                                    },
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isProviderValidated) Color.White else textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                Icons.Default.ArrowDropDown,
                                contentDescription = "Choose Model",
                                tint = if (isProviderValidated) Color(0xFF38BDF8) else textSecondary
                            )
                        }

                        DropdownMenu(
                            expanded = modelDropdownExpanded && isProviderValidated,
                            onDismissRequest = { modelDropdownExpanded = false },
                            modifier = Modifier.testTag("validated_model_dropdown_menu")
                        ) {
                            dropdownModels.forEachIndexed { idx, modelId ->
                                val isCurrentModel = activeEngine == selectedProvider && aiDiag.selectedModel == modelId
                                DropdownMenuItem(
                                    text = {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = modelId,
                                                fontWeight = if (isCurrentModel) FontWeight.Bold else FontWeight.Medium,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (isCurrentModel) {
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Icon(
                                                    Icons.Default.Check,
                                                    contentDescription = "Active Model",
                                                    tint = Color(0xFF22C55E),
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    },
                                    onClick = {
                                        modelDropdownExpanded = false
                                        viewModel.selectSingleAiProviderAndModel(selectedProvider, modelId)
                                        validationSucceeded = true
                                        validationFeedback = "Active AI set to ${selectedProvider.shortBadge} · $modelId"
                                    },
                                    modifier = Modifier.testTag("dropdown_model_$modelId")
                                )
                                if (idx < dropdownModels.lastIndex) {
                                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                                }
                            }
                        }
                    }

                    if (isProviderValidated && (selectedProvider != AiEngineProvider.GEMINI || savedKeyPresentOnDevice)) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = customModelInput,
                                onValueChange = { customModelInput = it },
                                label = { Text("Custom ${selectedProvider.shortBadge} Model ID", fontSize = 11.sp) },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = textPrimary,
                                    unfocusedTextColor = textPrimary
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("setup_custom_model_input")
                            )
                            Button(
                                enabled = customModelInput.isNotBlank(),
                                onClick = {
                                    val chosen = customModelInput.trim()
                                    viewModel.selectSingleAiProviderAndModel(selectedProvider, chosen)
                                    customModelInput = ""
                                    validationSucceeded = true
                                    validationFeedback = "Active AI set to ${selectedProvider.shortBadge} · $chosen"
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .height(50.dp)
                                    .testTag("apply_custom_model_button")
                            ) {
                                Text("Use", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        enabled = !isTestingAi,
                        onClick = { viewModel.runAiConnectionTest() },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .testTag("setup_test_active_ai_button")
                    ) {
                        Icon(Icons.Default.NetworkCheck, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            if (isTestingAi) "Testing ${activeEngine.shortBadge}..." else "Test Active AI (${activeEngine.shortBadge})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (!aiTestSummary.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        val ok = aiTestSummary.orEmpty().startsWith("Connected", ignoreCase = true)
                        Text(
                            aiTestSummary.orEmpty(),
                            fontSize = 11.5.sp,
                            color = if (ok) Color(0xFF22C55E) else Color(0xFFFCA5A5),
                            lineHeight = 15.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = { viewModel.navigateTo(com.example.ui.ScreenDestination.ASSISTANT) },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .testTag("setup_open_chat_button")
                            .btnBounce()
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            "Open Chat (${activeEngine.shortBadge})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(28.dp))
            }
        }
    }
}
