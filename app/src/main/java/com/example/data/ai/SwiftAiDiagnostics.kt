package com.example.data.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class AiBillingTier(
    val badge: String,
    val detail: String,
    val isFreeFriendly: Boolean
) {
    FREE_KEY(
        badge = "Free Key (No Card)",
        detail = "Provider gives free developer API access without mandatory credit card top-up.",
        isFreeFriendly = true
    ),
    FREE_MODELS_ROUTER(
        badge = "Free & Paid Models",
        detail = "Offers free-tier models alongside optional paid models on your provider account.",
        isFreeFriendly = true
    ),
    CREDITS_REQUIRED(
        badge = "Credits / Paid API",
        detail = "Requires pre-paid API credits or active billing on the third-party provider.",
        isFreeFriendly = false
    ),
    CUSTOM_ENDPOINT(
        badge = "Depends on Host",
        detail = "Billing depends on the custom OpenAI-compatible router or self-hosted endpoint.",
        isFreeFriendly = false
    )
}

enum class AiProviderCategory(val label: String) {
    ALL("All"),
    FREE_TIER("Free Keys"),
    DIRECT("Direct Answers"),
    EVERYDAY("Everyday Use"),
    ROUTER("All-in-One Hub"),
    CODING("Coding & Complex")
}

enum class AiEngineProvider(
    val id: String,
    val label: String,
    val shortBadge: String,
    val category: AiProviderCategory,
    val billingTier: AiBillingTier,
    val roleSummary: String,
    val baseUrl: String,
    val keyHint: String,
    val defaultModel: String,
    val curatedModels: List<String>,
    val modelsEndpoint: String
) {
    AUTO(
        id = "auto",
        label = "Auto (Connected AI)",
        shortBadge = "Auto",
        category = AiProviderCategory.ALL,
        billingTier = AiBillingTier.FREE_KEY,
        roleSummary = "Uses your active connected AI key automatically",
        baseUrl = "",
        keyHint = "",
        defaultModel = SwiftAiDiagnostics.DEFAULT_MODEL,
        curatedModels = emptyList(),
        modelsEndpoint = ""
    ),
    GROQ(
        id = "groq",
        label = "Groq",
        shortBadge = "Groq",
        category = AiProviderCategory.EVERYDAY,
        billingTier = AiBillingTier.FREE_KEY,
        roleSummary = "Ultra-fast everyday use, voice chat & quick answers",
        baseUrl = "https://api.groq.com/openai/v1",
        keyHint = "gsk_...",
        defaultModel = "llama-3.3-70b-versatile",
        curatedModels = listOf(
            "llama-3.3-70b-versatile",
            "llama-3.1-8b-instant",
            "meta-llama/llama-4-scout-17b-16e-instruct",
            "gemma2-9b-it"
        ),
        modelsEndpoint = "https://api.groq.com/openai/v1/models"
    ),
    GEMINI(
        id = "gemini",
        label = "Gemini (Direct Answers)",
        shortBadge = "Gemini AI",
        category = AiProviderCategory.DIRECT,
        billingTier = AiBillingTier.FREE_KEY,
        roleSummary = "Dedicated to direct answers (Firebase AI or optional free Google AI Studio key)",
        baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        keyHint = "Optional AIza... key (aistudio.google.com)",
        defaultModel = SwiftAiDiagnostics.DEFAULT_MODEL,
        curatedModels = listOf(
            SwiftAiDiagnostics.DEFAULT_MODEL,
            SwiftAiDiagnostics.FAST_FALLBACK_MODEL,
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite"
        ),
        modelsEndpoint = "https://generativelanguage.googleapis.com/v1beta/openai/models"
    ),
    OPENROUTER(
        id = "openrouter",
        label = "OpenRouter (All-in-One)",
        shortBadge = "OpenRouter",
        category = AiProviderCategory.ROUTER,
        billingTier = AiBillingTier.FREE_MODELS_ROUTER,
        roleSummary = "All-in-one hub: 1 key for Claude, GPT, Gemini, DeepSeek, Qwen & :free models",
        baseUrl = "https://openrouter.ai/api/v1",
        keyHint = "sk-or-v1-...",
        defaultModel = "openrouter/free",
        curatedModels = listOf(
            "openrouter/free",
            "meta-llama/llama-3.3-70b-instruct:free",
            "deepseek/deepseek-r1-0528:free",
            "qwen/qwen3-coder:free",
            "anthropic/claude-sonnet-4"
        ),
        modelsEndpoint = "https://openrouter.ai/api/v1/models"
    ),
    CEREBRAS(
        id = "cerebras",
        label = "Cerebras",
        shortBadge = "Cerebras",
        category = AiProviderCategory.EVERYDAY,
        billingTier = AiBillingTier.FREE_KEY,
        roleSummary = "Blazing wafer-scale speeds for everyday use & instant replies",
        baseUrl = "https://api.cerebras.ai/v1",
        keyHint = "csk-...",
        defaultModel = "llama-3.3-70b",
        curatedModels = listOf(
            "llama-3.3-70b",
            "llama3.1-8b",
            "qwen-3-32b"
        ),
        modelsEndpoint = "https://api.cerebras.ai/v1/models"
    ),
    MISTRAL(
        id = "mistral",
        label = "Mistral AI",
        shortBadge = "Mistral",
        category = AiProviderCategory.CODING,
        billingTier = AiBillingTier.FREE_KEY,
        roleSummary = "Everyday reasoning & Codestral coding on Mistral La Plateforme",
        baseUrl = "https://api.mistral.ai/v1",
        keyHint = "Mistral API key",
        defaultModel = "mistral-small-latest",
        curatedModels = listOf(
            "mistral-small-latest",
            "codestral-latest",
            "open-mistral-nemo"
        ),
        modelsEndpoint = "https://api.mistral.ai/v1/models"
    ),
    COHERE(
        id = "cohere",
        label = "Cohere (Command A)",
        shortBadge = "Cohere",
        category = AiProviderCategory.DIRECT,
        billingTier = AiBillingTier.FREE_KEY,
        roleSummary = "Clear direct answers & summarization with free developer trial keys",
        baseUrl = "https://api.cohere.com/compatibility/v1",
        keyHint = "Cohere Trial / Prod key",
        defaultModel = "command-a-03-2025",
        curatedModels = listOf(
            "command-a-03-2025",
            "command-r-plus-08-2024",
            "command-r7b-12-2024"
        ),
        modelsEndpoint = "https://api.cohere.com/compatibility/v1/models"
    ),
    NVIDIA(
        id = "nvidia",
        label = "NVIDIA NIM",
        shortBadge = "NVIDIA",
        category = AiProviderCategory.DIRECT,
        billingTier = AiBillingTier.FREE_KEY,
        roleSummary = "Free developer credits on Llama 3.3, DeepSeek R1 & Qwen Coder",
        baseUrl = "https://integrate.api.nvidia.com/v1",
        keyHint = "nvapi-...",
        defaultModel = "meta/llama-3.3-70b-instruct",
        curatedModels = listOf(
            "meta/llama-3.3-70b-instruct",
            "deepseek-ai/deepseek-r1",
            "qwen/qwen2.5-coder-32b-instruct"
        ),
        modelsEndpoint = "https://integrate.api.nvidia.com/v1/models"
    ),
    GITHUB_MODELS(
        id = "github_models",
        label = "GitHub Models",
        shortBadge = "GitHub",
        category = AiProviderCategory.CODING,
        billingTier = AiBillingTier.FREE_KEY,
        roleSummary = "Free GPT-4o mini, DeepSeek R1 & Llama models via GitHub PAT",
        baseUrl = "https://models.inference.ai.azure.com",
        keyHint = "github_pat_... / ghp_...",
        defaultModel = "gpt-4o-mini",
        curatedModels = listOf(
            "gpt-4o-mini",
            "gpt-4o",
            "DeepSeek-R1",
            "Llama-3.3-70B-Instruct"
        ),
        modelsEndpoint = "https://models.inference.ai.azure.com/models"
    ),
    GLM(
        id = "glm",
        label = "GLM (Zhipu AI)",
        shortBadge = "GLM",
        category = AiProviderCategory.CODING,
        billingTier = AiBillingTier.FREE_MODELS_ROUTER,
        roleSummary = "Coding & agentic tasks with free glm-4-flash model",
        baseUrl = "https://open.bigmodel.cn/api/paas/v4",
        keyHint = "Zhipu GLM API key",
        defaultModel = "glm-4-flash",
        curatedModels = listOf(
            "glm-4-flash",
            "glm-4-plus",
            "glm-4-air"
        ),
        modelsEndpoint = "https://open.bigmodel.cn/api/paas/v4/models"
    ),
    OPENCODE(
        id = "opencode",
        label = "OpenCode Zen",
        shortBadge = "OpenCode",
        category = AiProviderCategory.ROUTER,
        billingTier = AiBillingTier.CREDITS_REQUIRED,
        roleSummary = "Multi-model coding & everyday Zen router (credits/Zen balance)",
        baseUrl = "https://opencode.ai/zen/v1",
        keyHint = "OpenCode Zen API key",
        defaultModel = "opencode/big-pickle",
        curatedModels = listOf(
            "opencode/big-pickle",
            "opencode/grok-code",
            "opencode/glm-4.7-free",
            "opencode/qwen3-coder"
        ),
        modelsEndpoint = "https://opencode.ai/zen/v1/models"
    ),
    OPENAI(
        id = "openai",
        label = "ChatGPT (OpenAI)",
        shortBadge = "ChatGPT",
        category = AiProviderCategory.DIRECT,
        billingTier = AiBillingTier.CREDITS_REQUIRED,
        roleSummary = "OpenAI GPT-4o & o4-mini (requires OpenAI platform billing credits)",
        baseUrl = "https://api.openai.com/v1",
        keyHint = "sk-...",
        defaultModel = SwiftAiDiagnostics.DEFAULT_OPENAI_MODEL,
        curatedModels = listOf(
            SwiftAiDiagnostics.DEFAULT_OPENAI_MODEL,
            SwiftAiDiagnostics.PRO_OPENAI_MODEL,
            "o4-mini"
        ),
        modelsEndpoint = "https://api.openai.com/v1/models"
    ),
    CLAUDE(
        id = "claude",
        label = "Claude (Anthropic)",
        shortBadge = "Claude",
        category = AiProviderCategory.CODING,
        billingTier = AiBillingTier.CREDITS_REQUIRED,
        roleSummary = "Deep coding, software architecture & reasoning (requires Anthropic credits)",
        baseUrl = "https://api.anthropic.com/v1",
        keyHint = "sk-ant-...",
        defaultModel = "claude-sonnet-4-20250514",
        curatedModels = listOf(
            "claude-sonnet-4-20250514",
            "claude-3-7-sonnet-20250219",
            "claude-3-5-haiku-20241022"
        ),
        modelsEndpoint = "https://api.anthropic.com/v1/models"
    ),
    GROK(
        id = "grok",
        label = "Grok (xAI)",
        shortBadge = "Grok",
        category = AiProviderCategory.EVERYDAY,
        billingTier = AiBillingTier.CREDITS_REQUIRED,
        roleSummary = "xAI conversational chat & reasoning (requires xAI API credits)",
        baseUrl = "https://api.x.ai/v1",
        keyHint = "xai-...",
        defaultModel = "grok-3-mini",
        curatedModels = listOf(
            "grok-3-mini",
            "grok-3",
            "grok-2-vision-1212"
        ),
        modelsEndpoint = "https://api.x.ai/v1/models"
    ),
    DEEPSEEK(
        id = "deepseek",
        label = "DeepSeek",
        shortBadge = "DeepSeek",
        category = AiProviderCategory.CODING,
        billingTier = AiBillingTier.CREDITS_REQUIRED,
        roleSummary = "Coding & DeepSeek-R1 reasoning (requires DeepSeek API balance)",
        baseUrl = "https://api.deepseek.com/v1",
        keyHint = "sk-...",
        defaultModel = "deepseek-chat",
        curatedModels = listOf(
            "deepseek-chat",
            "deepseek-reasoner"
        ),
        modelsEndpoint = "https://api.deepseek.com/v1/models"
    ),
    TOGETHER(
        id = "together",
        label = "Together AI",
        shortBadge = "Together",
        category = AiProviderCategory.ROUTER,
        billingTier = AiBillingTier.CREDITS_REQUIRED,
        roleSummary = "Multi-provider open weights host (Llama, Qwen, DeepSeek)",
        baseUrl = "https://api.together.xyz/v1",
        keyHint = "Together API key",
        defaultModel = "meta-llama/Llama-3.3-70B-Instruct-Turbo",
        curatedModels = listOf(
            "meta-llama/Llama-3.3-70B-Instruct-Turbo",
            "Qwen/Qwen2.5-Coder-32B-Instruct",
            "deepseek-ai/DeepSeek-V3"
        ),
        modelsEndpoint = "https://api.together.xyz/v1/models"
    ),
    CUSTOM(
        id = "custom",
        label = "Custom Router / Endpoint",
        shortBadge = "Custom AI",
        category = AiProviderCategory.ROUTER,
        billingTier = AiBillingTier.CUSTOM_ENDPOINT,
        roleSummary = "Any HTTPS OpenAI-compatible router (LiteLLM, Fireworks, vLLM, self-hosted)",
        baseUrl = "https://api.deepseek.com/v1",
        keyHint = "API key + https:// Base URL",
        defaultModel = "deepseek-chat",
        curatedModels = listOf(
            "deepseek-chat",
            "deepseek-reasoner"
        ),
        modelsEndpoint = ""
    );

    companion object {
        val selectableProviders: List<AiEngineProvider> = listOf(
            GEMINI,
            GROQ,
            OPENROUTER,
            CEREBRAS,
            MISTRAL,
            COHERE,
            NVIDIA,
            GITHUB_MODELS,
            GLM,
            OPENCODE,
            OPENAI,
            CLAUDE,
            GROK,
            DEEPSEEK,
            TOGETHER,
            CUSTOM
        )

        fun fromId(rawId: String?): AiEngineProvider {
            val clean = rawId?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == clean } ?: AUTO
        }

        fun ownerForModel(modelName: String): AiEngineProvider? {
            return selectableProviders.firstOrNull { modelName in it.curatedModels }
        }
    }
}

enum class AiConnectionStatus(val label: String) {
    READY("Ready"),
    CONNECTING("Connecting..."),
    ONLINE("Connected"),
    OFFLINE("Offline"),
    RATE_LIMITED("Quota / Credits Needed"),
    MISCONFIGURED("API Key / Config Required"),
    ERROR("Connection Error")
}

enum class AiConfigStatus(val label: String) {
    VALID("Valid (Firebase + App Check)"),
    OPENAI_READY("Valid (ChatGPT / OpenAI)"),
    PROVIDER_READY("Valid (BYOK API Active)"),
    FALLBACK_DEBUG("Valid (Debug Provider)"),
    ATTESTATION_FAILED("App Check Attestation Failed"),
    INVALID_MISSING_FIREBASE("Invalid (Firebase Not Initialized)"),
    INVALID_MISSING_APPCHECK("Invalid (Missing App Check Config)"),
    UNKNOWN("Checking...")
}

data class AiDiagnosticsSnapshot(
    val connectionStatus: AiConnectionStatus = AiConnectionStatus.READY,
    val preferredEngine: AiEngineProvider = AiEngineProvider.AUTO,
    val openAiConfigured: Boolean = false,
    val configuredProviders: Set<String> = emptySet(),
    val discoveredModelsByProvider: Map<String, List<String>> = emptyMap(),
    val selectedModel: String = SwiftAiDiagnostics.DEFAULT_MODEL,
    val apiConfigStatus: AiConfigStatus = AiConfigStatus.UNKNOWN,
    val apiConfigDetail: String = "Inspecting configuration...",
    val appCheckProvider: String = "Checking...",
    val appCheckAttestationVerified: Boolean? = null,
    val appCheckAttestationDetail: String = "Pending attestation check...",
    val lastSuccessTimestamp: Long? = null,
    val lastRequestDurationMs: Long? = null,
    val timeoutCount: Int = 0,
    val lastHttpStatusCode: Int? = null,
    val recentHttpStatusCodes: List<Int> = emptyList(),
    val quotaErrorCount: Int = 0,
    val networkErrorCount: Int = 0,
    val parsingErrorCount: Int = 0,
    val retryCount: Int = 0,
    val isOnline: Boolean = true,
    val networkType: String = "Unknown",
    val lastErrorCategory: String? = null,
    val lastErrorMessage: String? = null,
    val totalRequests: Int = 0,
    val totalSuccesses: Int = 0
) {
    fun modelsFor(provider: AiEngineProvider, currentModel: String = ""): List<String> {
        val discovered = discoveredModelsByProvider[provider.id].orEmpty()
        return buildList {
            if (currentModel.isNotBlank()) add(currentModel)
            addAll(discovered)
            addAll(provider.curatedModels)
        }.map { it.trim() }.filter { it.isNotBlank() }.distinct()
    }
}

/**
 * Thread-safe diagnostics state store for single-active multi-provider AI routing.
 * Never stores or exposes API keys, debug tokens, or private user prompt text.
 */
object SwiftAiDiagnostics {

    const val DEFAULT_MODEL = "gemini-3.8-flash"
    const val FAST_FALLBACK_MODEL = "gemini-3.5-flash-lite"
    const val DEFAULT_OPENAI_MODEL = "gpt-4o-mini"
    const val PRO_OPENAI_MODEL = "gpt-4o"

    val GEMINI_MODELS = listOf(DEFAULT_MODEL, FAST_FALLBACK_MODEL)
    val OPENAI_MODELS = listOf(DEFAULT_OPENAI_MODEL, PRO_OPENAI_MODEL)
    val SUPPORTED_MODELS = GEMINI_MODELS + OPENAI_MODELS

    private val AUTO_PRIORITY = listOf(
        AiEngineProvider.GROQ,
        AiEngineProvider.OPENROUTER,
        AiEngineProvider.CEREBRAS,
        AiEngineProvider.MISTRAL,
        AiEngineProvider.COHERE,
        AiEngineProvider.NVIDIA,
        AiEngineProvider.GITHUB_MODELS,
        AiEngineProvider.GEMINI,
        AiEngineProvider.GLM,
        AiEngineProvider.OPENCODE,
        AiEngineProvider.CLAUDE,
        AiEngineProvider.GROK,
        AiEngineProvider.OPENAI,
        AiEngineProvider.DEEPSEEK,
        AiEngineProvider.TOGETHER,
        AiEngineProvider.CUSTOM
    )

    private val _snapshot = MutableStateFlow(AiDiagnosticsSnapshot())
    val snapshot: StateFlow<AiDiagnosticsSnapshot> = _snapshot.asStateFlow()

    fun setSelectedModel(modelName: String) {
        if (modelName.isBlank()) return
        val clean = modelName.trim()
        _snapshot.update { it.copy(selectedModel = clean) }
    }

    fun updateDiscoveredModels(
        providerId: String,
        models: List<String>
    ) {
        val cleanId = providerId.trim().lowercase()
        val cleanList = models.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(60)
        _snapshot.update { current ->
            val updated = current.discoveredModelsByProvider.toMutableMap()
            if (cleanList.isEmpty()) {
                updated.remove(cleanId)
            } else {
                updated[cleanId] = cleanList
            }
            current.copy(discoveredModelsByProvider = updated)
        }
    }

    fun updateProviderState(
        configuredProviders: Set<String>,
        preferredEngineId: String? = null,
        selectedModelOverride: String? = null,
        discoveredModelsOverride: Map<String, List<String>>? = null
    ) {
        _snapshot.update { current ->
            val engine = if (preferredEngineId != null) {
                AiEngineProvider.fromId(preferredEngineId)
            } else {
                current.preferredEngine
            }
            val effective = resolveEffectiveEngine(engine, configuredProviders)
            val openAiConfigured = "openai" in configuredProviders
            val discoveredMap = discoveredModelsOverride ?: current.discoveredModelsByProvider
            val effectiveDiscovered = discoveredMap[effective.id].orEmpty()
            val allowedForEffective = effectiveDiscovered + effective.curatedModels

            val nextModel = when {
                !selectedModelOverride.isNullOrBlank() -> selectedModelOverride.trim()
                effective == AiEngineProvider.CUSTOM -> current.selectedModel.ifBlank { effective.defaultModel }
                current.selectedModel in allowedForEffective -> current.selectedModel
                effectiveDiscovered.isNotEmpty() -> effectiveDiscovered.first()
                else -> effective.defaultModel
            }

            val hasGeminiByok = "gemini" in configuredProviders
            val nextConfigStatus = when {
                effective == AiEngineProvider.OPENAI && openAiConfigured -> AiConfigStatus.OPENAI_READY
                effective == AiEngineProvider.GEMINI && hasGeminiByok -> AiConfigStatus.PROVIDER_READY
                effective != AiEngineProvider.GEMINI && effective.id in configuredProviders -> AiConfigStatus.PROVIDER_READY
                effective == AiEngineProvider.GEMINI &&
                    (current.apiConfigStatus == AiConfigStatus.OPENAI_READY ||
                        current.apiConfigStatus == AiConfigStatus.PROVIDER_READY) -> AiConfigStatus.UNKNOWN
                else -> current.apiConfigStatus
            }

            val nextDetail = when {
                effective == AiEngineProvider.OPENAI && openAiConfigured -> "OpenAI / ChatGPT API Key Active"
                effective == AiEngineProvider.GEMINI && hasGeminiByok -> "Gemini AI Studio BYOK Key Active"
                effective != AiEngineProvider.GEMINI && effective.id in configuredProviders ->
                    "${effective.label} API Key Active"
                effective != AiEngineProvider.GEMINI ->
                    "${effective.label} selected — API key not connected yet"
                else -> current.apiConfigDetail
            }

            current.copy(
                preferredEngine = engine,
                openAiConfigured = openAiConfigured,
                configuredProviders = configuredProviders,
                discoveredModelsByProvider = discoveredMap,
                selectedModel = nextModel,
                apiConfigStatus = nextConfigStatus,
                apiConfigDetail = nextDetail
            )
        }
    }

    /**
     * Preserved helper for backwards compatibility with existing callers/tests.
     */
    fun updateOpenAiAvailability(configured: Boolean, preferredEngineId: String? = null) {
        _snapshot.update { current ->
            val nextSet = if (configured) {
                current.configuredProviders + "openai"
            } else {
                current.configuredProviders - "openai"
            }
            val engine = if (preferredEngineId != null) {
                AiEngineProvider.fromId(preferredEngineId)
            } else {
                current.preferredEngine
            }
            val effective = resolveEffectiveEngine(engine, nextSet)
            val nextModel = when {
                effective == AiEngineProvider.OPENAI && current.selectedModel in GEMINI_MODELS -> DEFAULT_OPENAI_MODEL
                effective == AiEngineProvider.GEMINI && current.selectedModel in OPENAI_MODELS -> DEFAULT_MODEL
                current.selectedModel in effective.curatedModels -> current.selectedModel
                effective != AiEngineProvider.CUSTOM -> effective.defaultModel
                else -> current.selectedModel
            }
            val nextConfigStatus = when {
                effective == AiEngineProvider.OPENAI && configured -> AiConfigStatus.OPENAI_READY
                effective != AiEngineProvider.GEMINI && effective.id in nextSet -> AiConfigStatus.PROVIDER_READY
                effective == AiEngineProvider.GEMINI &&
                    (current.apiConfigStatus == AiConfigStatus.OPENAI_READY ||
                        current.apiConfigStatus == AiConfigStatus.PROVIDER_READY) -> AiConfigStatus.UNKNOWN
                else -> current.apiConfigStatus
            }
            val nextDetail = when {
                effective == AiEngineProvider.OPENAI && configured -> "OpenAI / ChatGPT API Key Active"
                effective != AiEngineProvider.GEMINI && effective.id in nextSet -> "${effective.label} API Key Active"
                else -> current.apiConfigDetail
            }
            current.copy(
                preferredEngine = engine,
                openAiConfigured = configured,
                configuredProviders = nextSet,
                selectedModel = nextModel,
                apiConfigStatus = nextConfigStatus,
                apiConfigDetail = nextDetail
            )
        }
    }

    fun resolveEffectiveEngine(
        preferred: AiEngineProvider = _snapshot.value.preferredEngine,
        configuredProviders: Set<String> = _snapshot.value.configuredProviders
    ): AiEngineProvider {
        if (preferred != AiEngineProvider.AUTO) return preferred
        return AUTO_PRIORITY.firstOrNull { it.id in configuredProviders } ?: AiEngineProvider.GEMINI
    }

    fun updateConnectivity(isOnline: Boolean, networkType: String) {
        _snapshot.update { current ->
            val nextConnectionStatus = when {
                !isOnline -> AiConnectionStatus.OFFLINE
                current.connectionStatus == AiConnectionStatus.OFFLINE -> AiConnectionStatus.READY
                else -> current.connectionStatus
            }
            current.copy(
                isOnline = isOnline,
                networkType = networkType,
                connectionStatus = nextConnectionStatus
            )
        }
    }

    fun updateConfigStatus(status: AiConfigStatus, detail: String) {
        _snapshot.update { current ->
            val effective = resolveEffectiveEngine(current.preferredEngine, current.configuredProviders)
            if (effective == AiEngineProvider.OPENAI && current.openAiConfigured) {
                return@update current.copy(
                    apiConfigStatus = AiConfigStatus.OPENAI_READY,
                    apiConfigDetail = "OpenAI / ChatGPT API Key Active"
                )
            }
            if (effective == AiEngineProvider.GEMINI && "gemini" in current.configuredProviders) {
                return@update current.copy(
                    apiConfigStatus = AiConfigStatus.PROVIDER_READY,
                    apiConfigDetail = "Gemini AI Studio BYOK Key Active"
                )
            }
            if (effective != AiEngineProvider.GEMINI && effective.id in current.configuredProviders) {
                return@update current.copy(
                    apiConfigStatus = AiConfigStatus.PROVIDER_READY,
                    apiConfigDetail = "${effective.label} API Key Active"
                )
            }
            val effectiveStatus = if (
                current.appCheckAttestationVerified == false &&
                (status == AiConfigStatus.VALID || status == AiConfigStatus.FALLBACK_DEBUG)
            ) {
                AiConfigStatus.ATTESTATION_FAILED
            } else {
                status
            }
            current.copy(
                apiConfigStatus = effectiveStatus,
                apiConfigDetail = sanitizeForDisplay(detail)
            )
        }
    }

    fun updateAppCheckAttestation(
        providerName: String,
        verified: Boolean?,
        detail: String
    ) {
        val cleanDetail = sanitizeForDisplay(detail)
        _snapshot.update { current ->
            val hasActiveByok = current.configuredProviders.isNotEmpty()
            val nextConfigStatus = when {
                hasActiveByok -> current.apiConfigStatus
                verified == true -> if (providerName.contains("Debug", ignoreCase = true)) {
                    AiConfigStatus.FALLBACK_DEBUG
                } else {
                    AiConfigStatus.VALID
                }
                verified == false -> AiConfigStatus.ATTESTATION_FAILED
                else -> current.apiConfigStatus
            }
            val nextConfigDetail = when {
                hasActiveByok -> current.apiConfigDetail
                verified == true -> "Firebase OK · App Check: $providerName (Token Verified)"
                verified == false -> "$providerName failed: $cleanDetail"
                else -> current.apiConfigDetail
            }
            current.copy(
                appCheckProvider = providerName,
                appCheckAttestationVerified = verified,
                appCheckAttestationDetail = cleanDetail,
                apiConfigStatus = nextConfigStatus,
                apiConfigDetail = nextConfigDetail
            )
        }
    }

    fun recordRequestStart(modelName: String) {
        _snapshot.update {
            it.copy(
                selectedModel = modelName,
                connectionStatus = if (it.isOnline) AiConnectionStatus.CONNECTING else AiConnectionStatus.OFFLINE,
                totalRequests = it.totalRequests + 1
            )
        }
    }

    fun recordRetry(attemptNumber: Int, httpStatusCode: Int? = null) {
        _snapshot.update { current ->
            val codes = if (httpStatusCode != null) {
                (current.recentHttpStatusCodes + httpStatusCode).takeLast(10)
            } else {
                current.recentHttpStatusCodes
            }
            current.copy(
                retryCount = current.retryCount + 1,
                lastHttpStatusCode = httpStatusCode ?: current.lastHttpStatusCode,
                recentHttpStatusCodes = codes
            )
        }
    }

    fun recordSuccess(modelUsed: String, durationMs: Long, httpStatusCode: Int = 200) {
        val now = System.currentTimeMillis()
        _snapshot.update { current ->
            current.copy(
                connectionStatus = AiConnectionStatus.ONLINE,
                selectedModel = modelUsed,
                lastSuccessTimestamp = now,
                lastRequestDurationMs = durationMs,
                lastHttpStatusCode = httpStatusCode,
                recentHttpStatusCodes = (current.recentHttpStatusCodes + httpStatusCode).takeLast(10),
                lastErrorCategory = null,
                lastErrorMessage = null,
                totalSuccesses = current.totalSuccesses + 1
            )
        }
    }

    fun recordFailure(
        category: String,
        sanitizedMessage: String,
        durationMs: Long,
        httpStatusCode: Int? = null,
        isTimeout: Boolean = false,
        isQuota: Boolean = false,
        isNetwork: Boolean = false,
        isParsing: Boolean = false,
        isMisconfigured: Boolean = false,
        isOffline: Boolean = false
    ) {
        _snapshot.update { current ->
            val nextStatus = when {
                isOffline -> AiConnectionStatus.OFFLINE
                isMisconfigured -> AiConnectionStatus.MISCONFIGURED
                isQuota -> AiConnectionStatus.RATE_LIMITED
                else -> AiConnectionStatus.ERROR
            }
            val codes = if (httpStatusCode != null) {
                (current.recentHttpStatusCodes + httpStatusCode).takeLast(10)
            } else {
                current.recentHttpStatusCodes
            }
            current.copy(
                connectionStatus = nextStatus,
                lastRequestDurationMs = durationMs,
                timeoutCount = current.timeoutCount + if (isTimeout) 1 else 0,
                quotaErrorCount = current.quotaErrorCount + if (isQuota) 1 else 0,
                networkErrorCount = current.networkErrorCount + if (isNetwork) 1 else 0,
                parsingErrorCount = current.parsingErrorCount + if (isParsing) 1 else 0,
                lastHttpStatusCode = httpStatusCode ?: current.lastHttpStatusCode,
                recentHttpStatusCodes = codes,
                lastErrorCategory = category,
                lastErrorMessage = sanitizeForDisplay(sanitizedMessage)
            )
        }
    }

    /**
     * Redacts API keys (Google, OpenAI, Anthropic, Groq, Cerebras, NVIDIA, GitHub, xAI, OpenRouter),
     * Bearer/JWT tokens, and query secret params before storing, logging, or rendering in UI.
     */
    fun sanitizeForDisplay(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw
            .replace(Regex("AIza[0-9A-Za-z\\-_]{16,}"), "[REDACTED_KEY]")
            .replace(Regex("(?:sk|gsk|xai|oc|csk|nvapi|tgp)[-_][A-Za-z0-9\\-_]{8,}"), "[REDACTED_KEY]")
            .replace(Regex("(?:github_pat_|ghp_)[A-Za-z0-9_]{8,}"), "[REDACTED_KEY]")
            .replace(Regex("(?i)(x-api-key|key|token|secret|authorization)[=:]\\s*[^\\s&\"']+"), "$1=[REDACTED]")
            .replace(Regex("Bearer\\s+[A-Za-z0-9\\-._~+/]+=*", RegexOption.IGNORE_CASE), "Bearer [REDACTED]")
            .replace(Regex("eyJ[A-Za-z0-9\\-_]+\\.[A-Za-z0-9\\-_]+\\.[A-Za-z0-9\\-_]+"), "[REDACTED_JWT]")
            .take(220)
    }

    fun resetForTesting() {
        _snapshot.value = AiDiagnosticsSnapshot()
    }
}
