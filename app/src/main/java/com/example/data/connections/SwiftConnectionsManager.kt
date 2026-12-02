package com.example.data.connections

import android.content.Context
import com.example.data.ai.AiEngineProvider
import com.example.data.ai.SwiftAiDiagnostics
import com.example.data.auth.SwiftAuthManager
import com.example.data.local.CachedConnectionEntity
import com.example.data.local.SwiftRoomDatabase
import com.example.data.model.ConnectionStatus
import com.example.data.model.SwiftConnectedAccount
import com.example.data.security.SwiftKeyConfigProvider
import com.example.data.security.SwiftSecureStore
import com.example.util.OkHttpSwiftTransport
import com.example.util.OperationType
import com.example.util.SwiftHttpTransport
import com.example.util.handleFirestoreError
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import java.util.Date

/**
 * Manages real connected external accounts stored in Cloud Firestore and Android Keystore.
 * Third-party passwords are never requested; API keys stay exclusively in hardware-backed Android Keystore
 * and are NEVER written to Firestore or logs.
 */
class SwiftConnectionsManager(
    private val context: Context,
    private val authManager: SwiftAuthManager,
    private val roomDb: SwiftRoomDatabase = SwiftRoomDatabase.getInstance(context),
    private val secureStore: SwiftSecureStore = SwiftSecureStore(context),
    private val transport: SwiftHttpTransport = OkHttpSwiftTransport()
) {
    private val _connections = MutableStateFlow<List<SwiftConnectedAccount>>(defaultCatalog())
    val connections: StateFlow<List<SwiftConnectedAccount>> = _connections.asStateFlow()

    companion object {
        private val BYOK_ENGINE_CATALOG: List<AiEngineProvider> =
            AiEngineProvider.selectableProviders.filter { it != AiEngineProvider.GEMINI }

        fun defaultCatalog(): List<SwiftConnectedAccount> {
            val aiAccounts = BYOK_ENGINE_CATALOG.map { provider ->
                val connectedByBuild = provider == AiEngineProvider.OPENAI && buildOpenAiKeyPresent()
                SwiftConnectedAccount(
                    id = provider.id,
                    provider = provider.id,
                    title = provider.label,
                    description = "${provider.roleSummary} (${provider.keyHint}).",
                    status = if (connectedByBuild) ConnectionStatus.CONNECTED else ConnectionStatus.DISCONNECTED,
                    scopes = listOf("chat.completions", "models"),
                    supportsOAuth = false,
                    oauthProviderKey = null
                )
            }
            return aiAccounts + listOf(
                SwiftConnectedAccount(
                    id = "google",
                    provider = "google",
                    title = "Google Account",
                    description = "Verified Google identity authenticated via Firebase Auth & Credential Manager.",
                    status = ConnectionStatus.DISCONNECTED,
                    scopes = listOf("email", "profile"),
                    supportsOAuth = true,
                    oauthProviderKey = "google"
                ),
                SwiftConnectedAccount(
                    id = "elevenlabs",
                    provider = "elevenlabs",
                    title = "ElevenLabs Voice API",
                    description = "Verify your encrypted ElevenLabs API key against ElevenLabs servers for neural TTS.",
                    status = if (buildConfigKeyPresent()) ConnectionStatus.CONNECTED else ConnectionStatus.DISCONNECTED,
                    scopes = listOf("text_to_speech", "voices_read"),
                    supportsOAuth = false,
                    oauthProviderKey = null
                )
            )
        }

        private fun buildConfigKeyPresent(): Boolean {
            return try {
                val key = com.example.BuildConfig.ELEVENLABS_API_KEY.trim()
                key.isNotBlank() && !key.startsWith("YOUR_")
            } catch (_: Exception) {
                false
            }
        }

        private fun buildOpenAiKeyPresent(): Boolean {
            return SwiftKeyConfigProvider.getBuildOpenAiKey().isNotBlank()
        }

        fun parseConnectionStatus(raw: String): ConnectionStatus = when (raw.lowercase()) {
            "connected" -> ConnectionStatus.CONNECTED
            "reauth_required" -> ConnectionStatus.REAUTH_REQUIRED
            "not_configured" -> ConnectionStatus.NOT_CONFIGURED
            else -> ConnectionStatus.DISCONNECTED
        }
    }

    private fun configuredByokSet(): Set<String> {
        return SwiftKeyConfigProvider.getConfiguredByokProviders(secureStore)
    }

    private fun savedModelFor(provider: AiEngineProvider): String {
        return if (provider == AiEngineProvider.CUSTOM) {
            SwiftKeyConfigProvider.getCustomModelId(secureStore).ifBlank { provider.defaultModel }
        } else {
            SwiftKeyConfigProvider.getPreferredModelForProvider(secureStore, provider.id).ifBlank { provider.defaultModel }
        }
    }

    fun refreshLocalOnlyConnections() {
        val configuredProviders = configuredByokSet()
        val discovered = SwiftKeyConfigProvider.getAllDiscoveredModels(secureStore)
        val hasEleven = SwiftKeyConfigProvider.getElevenLabsKey(secureStore).isNotBlank()
        val preferredEngine = SwiftKeyConfigProvider.getPreferredAiEngine(secureStore)
        val effective = SwiftAiDiagnostics.resolveEffectiveEngine(
            preferred = AiEngineProvider.fromId(preferredEngine),
            configuredProviders = configuredProviders
        )
        val selectedModel = savedModelFor(effective)
        SwiftAiDiagnostics.updateProviderState(
            configuredProviders = configuredProviders,
            preferredEngineId = preferredEngine,
            selectedModelOverride = selectedModel,
            discoveredModelsOverride = discovered
        )

        _connections.value = _connections.value.map { item ->
            val aiProvider = BYOK_ENGINE_CATALOG.firstOrNull { it.id == item.provider }
            when {
                aiProvider != null -> {
                    val isConfigured = aiProvider.id in configuredProviders
                    val modelLabel = savedModelFor(aiProvider)
                    item.copy(
                        status = if (isConfigured) ConnectionStatus.CONNECTED else ConnectionStatus.DISCONNECTED,
                        accountName = if (isConfigured) (item.accountName ?: "${aiProvider.shortBadge} ($modelLabel)") else null,
                        syncStatus = if (isConfigured) "Encrypted on device" else "API key not set"
                    )
                }
                item.provider == "elevenlabs" -> item.copy(
                    status = if (hasEleven) ConnectionStatus.CONNECTED else ConnectionStatus.DISCONNECTED,
                    accountName = if (hasEleven) (item.accountName ?: "API Key Verified") else null,
                    syncStatus = if (hasEleven) "Encrypted on device" else "API key not set"
                )
                else -> item
            }
        }
    }

    suspend fun refreshConnections(userId: String) {
        val dao = roomDb.connectionDao()
        val cached = dao.getConnectionsForUser(userId)
        _connections.value = mergeWithDefaults(cached)

        val session = authManager.getActiveSession() ?: return
        if (session.userId != userId) return

        val colRef = authManager.firestore.collection("users").document(userId).collection("connections")
        val remoteMap = mutableMapOf<String, Map<String, Any?>>()
        try {
            val snap = colRef.get().await()
            for (doc in snap.documents) {
                remoteMap[doc.id] = doc.data.orEmpty()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, colRef.path)
        }

        val firebaseUser = authManager.firebaseAuth.currentUser
        val configuredProviders = configuredByokSet()
        val discovered = SwiftKeyConfigProvider.getAllDiscoveredModels(secureStore)
        val hasElevenLabsKey = SwiftKeyConfigProvider.getElevenLabsKey(secureStore).isNotBlank()
        val preferredEngine = SwiftKeyConfigProvider.getPreferredAiEngine(secureStore)
        val effective = SwiftAiDiagnostics.resolveEffectiveEngine(
            preferred = AiEngineProvider.fromId(preferredEngine),
            configuredProviders = configuredProviders
        )
        SwiftAiDiagnostics.updateProviderState(
            configuredProviders = configuredProviders,
            preferredEngineId = preferredEngine,
            selectedModelOverride = savedModelFor(effective),
            discoveredModelsOverride = discovered
        )

        val now = System.currentTimeMillis()
        val updatedList = defaultCatalog().map { base ->
            val remote = remoteMap[base.provider]
            val aiProvider = BYOK_ENGINE_CATALOG.firstOrNull { it.id == base.provider }
            when {
                aiProvider != null -> {
                    val isConfigured = aiProvider.id in configuredProviders
                    val accountLabel = (remote?.get("accountName") as? String)?.ifBlank { null }
                    val modelLabel = savedModelFor(aiProvider)
                    base.copy(
                        id = "${userId}_${aiProvider.id}",
                        status = if (isConfigured) ConnectionStatus.CONNECTED else ConnectionStatus.DISCONNECTED,
                        accountName = if (isConfigured) (accountLabel ?: "${aiProvider.shortBadge} ($modelLabel)") else null,
                        syncStatus = if (isConfigured) "Encrypted on device" else "API key not set",
                        lastSyncedAt = (remote?.get("lastSyncedAt") as? Timestamp)?.toDate()?.time
                    )
                }
                base.provider == "google" -> {
                    val connected = firebaseUser != null
                    base.copy(
                        id = "${userId}_google",
                        status = if (connected) ConnectionStatus.CONNECTED else ConnectionStatus.DISCONNECTED,
                        accountName = firebaseUser?.displayName ?: session.name,
                        accountEmail = firebaseUser?.email ?: session.email,
                        syncStatus = if (connected) "Verified by Firebase Auth" else "Not signed in",
                        lastSyncedAt = now
                    )
                }
                base.provider == "elevenlabs" -> {
                    val accountLabel = (remote?.get("accountName") as? String)?.ifBlank { null }
                    base.copy(
                        id = "${userId}_elevenlabs",
                        status = if (hasElevenLabsKey) ConnectionStatus.CONNECTED else ConnectionStatus.DISCONNECTED,
                        accountName = accountLabel ?: if (hasElevenLabsKey) "API Key Verified" else null,
                        syncStatus = if (hasElevenLabsKey) "Encrypted on device" else "API key not set",
                        lastSyncedAt = (remote?.get("lastSyncedAt") as? Timestamp)?.toDate()?.time
                    )
                }
                else -> base.copy(id = "${userId}_${base.provider}")
            }
        }

        dao.upsertConnections(updatedList.map { toEntity(userId, it, now) })
        _connections.value = updatedList
    }

    /**
     * Verifies any supported BYOK AI provider key live against its provider API:
     * 1. Enforces HTTPS URLs (anti-snatch transport security)
     * 2. Discovers live accessible models via GET /models and filters non-chat entries
     * 3. Runs a lightweight 1-turn inference check to catch $0-credit / billing-blocked keys & dead 404 models up front
     * 4. Saves key + discovered models encrypted in Android Keystore and activates this 1 AI engine & working model
     */
    suspend fun connectAiProviderKey(
        userId: String?,
        provider: AiEngineProvider,
        rawApiKey: String,
        selectedModel: String = provider.defaultModel,
        customBaseUrl: String = "",
        skipLiveTest: Boolean = false
    ): Result<String> {
        val cleanKey = rawApiKey.trim()

        if (provider == AiEngineProvider.AUTO) {
            SwiftKeyConfigProvider.savePreferredAiEngine(secureStore, provider.id)
            val chosenModel = selectedModel.trim().ifBlank { provider.defaultModel }
            SwiftAiDiagnostics.updateProviderState(
                configuredProviders = configuredByokSet(),
                preferredEngineId = provider.id,
                selectedModelOverride = chosenModel
            )
            return Result.success("Switched active AI to Auto.")
        }

        // Gemini supports Firebase AI Logic by default (blank key) OR optional Google AI Studio BYOK key
        if (provider == AiEngineProvider.GEMINI && cleanKey.isBlank()) {
            SwiftKeyConfigProvider.savePreferredAiEngine(secureStore, provider.id)
            val chosenModel = selectedModel.trim().ifBlank { provider.defaultModel }
            SwiftKeyConfigProvider.savePreferredModelForProvider(secureStore, provider.id, chosenModel)
            SwiftAiDiagnostics.updateProviderState(
                configuredProviders = configuredByokSet(),
                preferredEngineId = provider.id,
                selectedModelOverride = chosenModel
            )
            return Result.success("Switched active AI to Gemini ($chosenModel).")
        }

        val resolvedBaseUrl = if (provider == AiEngineProvider.CUSTOM) {
            customBaseUrl.trim().trimEnd('/')
                .ifBlank { SwiftKeyConfigProvider.getCustomEndpointUrl(secureStore).ifBlank { provider.baseUrl } }
        } else {
            provider.baseUrl
        }

        if (!com.example.data.security.SwiftRuntimeIntegrity.isAllowedAiEndpointUrl(resolvedBaseUrl)) {
            return Result.failure(
                IllegalArgumentException("Only secure https:// endpoints are allowed to protect your API key (localhost allowed for local hosts).")
            )
        }
        if (provider != AiEngineProvider.CUSTOM && cleanKey.isBlank()) {
            return Result.failure(IllegalArgumentException("Enter a valid ${provider.label} API key (${provider.keyHint})."))
        }

        val cleanModel = selectedModel.trim().ifBlank {
            if (provider == AiEngineProvider.CUSTOM) {
                SwiftKeyConfigProvider.getCustomModelId(secureStore).ifBlank { provider.defaultModel }
            } else {
                provider.defaultModel
            }
        }

        val verification = if (skipLiveTest) {
            ProviderVerificationOutcome(
                success = true,
                workingModel = cleanModel,
                discoveredModels = emptyList()
            )
        } else {
            verifyProviderLive(provider, resolvedBaseUrl, cleanKey, cleanModel)
        }
        if (!verification.success) {
            return Result.failure(IllegalStateException(verification.errorMessage ?: "Verification failed."))
        }

        val finalModel = verification.workingModel.ifBlank { cleanModel }
        val discovered = verification.discoveredModels

        SwiftKeyConfigProvider.saveProviderApiKey(secureStore, provider.id, cleanKey)
        SwiftKeyConfigProvider.saveDiscoveredModelsForProvider(secureStore, provider.id, discovered)
        if (provider == AiEngineProvider.CUSTOM) {
            SwiftKeyConfigProvider.saveCustomEndpointUrl(secureStore, resolvedBaseUrl)
            SwiftKeyConfigProvider.saveCustomModelId(secureStore, finalModel)
        }
        SwiftKeyConfigProvider.savePreferredModelForProvider(secureStore, provider.id, finalModel)
        SwiftKeyConfigProvider.savePreferredAiEngine(secureStore, provider.id)

        val updatedConfigured = configuredByokSet()
        val allDiscovered = SwiftKeyConfigProvider.getAllDiscoveredModels(secureStore)
        SwiftAiDiagnostics.updateProviderState(
            configuredProviders = updatedConfigured,
            preferredEngineId = provider.id,
            selectedModelOverride = finalModel,
            discoveredModelsOverride = allDiscovered
        )

        val modelCount = discovered.size
        val effectiveUid = userId ?: "local_device"
        val now = System.currentTimeMillis()
        val label = if (modelCount > 0) {
            "${provider.shortBadge} ($finalModel · $modelCount models)"
        } else {
            "${provider.shortBadge} ($finalModel)"
        }
        if (provider != AiEngineProvider.GEMINI) {
            persistConnectionState(
                userId = effectiveUid,
                provider = provider.id,
                status = ConnectionStatus.CONNECTED,
                accountName = label,
                accountEmail = null,
                scopes = listOf("chat.completions", "models"),
                syncStatus = "Key verified via ${provider.shortBadge} API",
                lastSyncedAt = now
            )
        }
        return Result.success(
            if (modelCount > 0) {
                "${provider.shortBadge} verified & active ($finalModel · $modelCount models found)!"
            } else {
                "${provider.shortBadge} connected and activated ($finalModel)!"
            }
        )
    }

    private data class ProviderVerificationOutcome(
        val success: Boolean,
        val workingModel: String,
        val discoveredModels: List<String> = emptyList(),
        val errorMessage: String? = null
    )

    private suspend fun verifyProviderLive(
        provider: AiEngineProvider,
        baseUrl: String,
        apiKey: String,
        requestedModel: String
    ): ProviderVerificationOutcome {
        val headers = mutableMapOf("Accept" to "application/json")
        if (provider == AiEngineProvider.CLAUDE) {
            headers["x-api-key"] = apiKey
            headers["anthropic-version"] = "2023-06-01"
        } else {
            if (apiKey.isNotBlank()) {
                headers["Authorization"] = "Bearer $apiKey"
            }
            if (provider == AiEngineProvider.OPENROUTER) {
                headers["HTTP-Referer"] = "https://swift-assistant.app"
                headers["X-Title"] = "SWIFT Android Assistant"
            }
        }

        // Step 1: Fetch live accessible /models catalog when supported
        val modelsRes = transport.execute(
            method = "GET",
            url = "$baseUrl/models",
            headers = headers
        )
        if (modelsRes.isNetworkError) {
            return ProviderVerificationOutcome(
                success = false,
                workingModel = requestedModel,
                errorMessage = "Network unavailable while verifying ${provider.label} API key."
            )
        }
        if (modelsRes.code == 401 || modelsRes.code == 403) {
            return ProviderVerificationOutcome(
                success = false,
                workingModel = requestedModel,
                errorMessage = formatHttpFailure(provider, modelsRes.code, modelsRes.body)
            )
        }

        val discovered = if (modelsRes.isSuccessful) {
            parseDiscoveredModels(provider, modelsRes.body)
        } else {
            emptyList()
        }

        val prioritizedCandidates = buildList {
            val cleanReq = if (provider == AiEngineProvider.GEMINI && requestedModel.startsWith("gemini-3.") && requestedModel !in discovered) {
                discovered.firstOrNull { it.startsWith("gemini-") } ?: "gemini-2.5-flash"
            } else {
                requestedModel
            }
            if (discovered.isNotEmpty()) {
                if (cleanReq in discovered) add(cleanReq)
                provider.curatedModels.filter { it in discovered }.forEach { add(it) }
                discovered.take(6).forEach { add(it) }
            } else {
                add(cleanReq)
                addAll(provider.curatedModels)
            }
        }.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(6)

        val candidateList = prioritizedCandidates.ifEmpty { listOf(provider.defaultModel) }

        // Step 2: Run lightweight inference probe across top candidates to catch $0-credit keys & dead models
        var lastError: com.example.util.SwiftHttpResponse? = null
        var sawTransientRateLimitOrServer = false
        for (candidateModel in candidateList) {
            val chatRes = executeVerificationPing(provider, baseUrl, headers, candidateModel)
            if (chatRes.isNetworkError) {
                return ProviderVerificationOutcome(
                    success = false,
                    workingModel = candidateModel,
                    discoveredModels = discovered,
                    errorMessage = "Network unavailable while testing ${provider.label} chat completion."
                )
            }
            if (chatRes.isSuccessful) {
                return ProviderVerificationOutcome(
                    success = true,
                    workingModel = candidateModel,
                    discoveredModels = if (candidateModel in discovered || discovered.isEmpty()) discovered else listOf(candidateModel) + discovered
                )
            }
            val detailLower = extractProviderErrorDetail(chatRes.body).lowercase()
            // Transient per-minute rate limit after GET /models already passed HTTP 200 (not billing/quota exhaustion)
            val isBillingOrCreditsFailure = chatRes.code == 402 ||
                detailLower.contains("insufficient_quota") ||
                detailLower.contains("credit") ||
                detailLower.contains("billing") ||
                detailLower.contains("balance") ||
                detailLower.contains("exceeded your current quota")
            if (chatRes.code == 429 && !isBillingOrCreditsFailure && modelsRes.isSuccessful) {
                return ProviderVerificationOutcome(
                    success = true,
                    workingModel = candidateModel,
                    discoveredModels = discovered
                )
            }
            if (chatRes.code == 401 || chatRes.code == 403 || chatRes.code == 402 || isBillingOrCreditsFailure) {
                return ProviderVerificationOutcome(
                    success = false,
                    workingModel = candidateModel,
                    discoveredModels = discovered,
                    errorMessage = formatHttpFailure(provider, chatRes.code, chatRes.body)
                )
            }
            if (chatRes.code == 429 || chatRes.code in 500..599 || chatRes.code == 408) {
                sawTransientRateLimitOrServer = true
            }
            lastError = chatRes
        }

        if (modelsRes.isSuccessful && discovered.isNotEmpty() && sawTransientRateLimitOrServer) {
            return ProviderVerificationOutcome(
                success = true,
                workingModel = discovered.first(),
                discoveredModels = discovered
            )
        }

        val finalErr = lastError ?: modelsRes
        return ProviderVerificationOutcome(
            success = false,
            workingModel = candidateList.first(),
            discoveredModels = discovered,
            errorMessage = formatHttpFailure(provider, finalErr.code, finalErr.body)
        )
    }

    private suspend fun executeVerificationPing(
        provider: AiEngineProvider,
        baseUrl: String,
        headers: Map<String, String>,
        modelId: String
    ): com.example.util.SwiftHttpResponse {
        val url = if (provider == AiEngineProvider.CLAUDE) "$baseUrl/messages" else "$baseUrl/chat/completions"
        val messagesArr = JSONArray().put(
            JSONObject().apply {
                put("role", "user")
                put("content", "OK")
            }
        )
        val firstPayload = JSONObject().apply {
            put("model", modelId)
            put("max_tokens", if (provider == AiEngineProvider.CLAUDE) 16 else 32)
            put("messages", messagesArr)
        }.toString().toByteArray(Charsets.UTF_8)

        val firstRes = transport.execute(
            method = "POST",
            url = url,
            headers = headers,
            bodyBytes = firstPayload,
            contentType = "application/json"
        )
        if (firstRes.code == 400 && provider != AiEngineProvider.CLAUDE) {
            val bodyLower = firstRes.body.lowercase()
            if (bodyLower.contains("max_tokens") ||
                bodyLower.contains("max_completion_tokens") ||
                bodyLower.contains("unsupported_parameter") ||
                bodyLower.contains("unsupported value") ||
                bodyLower.contains("minimum")
            ) {
                val fallbackPayload = JSONObject().apply {
                    put("model", modelId)
                    put("messages", messagesArr)
                }.toString().toByteArray(Charsets.UTF_8)
                return transport.execute(
                    method = "POST",
                    url = url,
                    headers = headers,
                    bodyBytes = fallbackPayload,
                    contentType = "application/json"
                )
            }
        }
        return firstRes
    }

    private fun parseDiscoveredModels(provider: AiEngineProvider, rawBody: String): List<String> {
        val rawIds = mutableListOf<String>()
        try {
            val trimmed = rawBody.trim()
            val array: JSONArray? = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val obj = JSONObject(trimmed)
                    obj.optJSONArray("data") ?: obj.optJSONArray("models")
                }
                else -> null
            }
            if (array != null) {
                for (i in 0 until array.length()) {
                    val elem = array.opt(i)
                    val rawId = when (elem) {
                        is JSONObject -> elem.optString("id").ifBlank { elem.optString("name") }
                        is String -> elem
                        else -> ""
                    }.trim()
                    if (rawId.isNotBlank()) {
                        rawIds.add(rawId.removePrefix("models/"))
                    }
                }
            }
        } catch (_: Exception) {
        }
        val filtered = rawIds.distinct().filter { id ->
            val l = id.lowercase()
            !l.contains("whisper") &&
                !l.contains("tts") &&
                !l.contains("embedding") &&
                !l.contains("moderation") &&
                !l.contains("dall-e") &&
                !l.contains("imagen") &&
                !l.contains("aqa") &&
                !l.contains("guard")
        }
        // Rank curated/preferred models first, then remaining live models alphabetically
        val curatedOrder = provider.curatedModels.filter { it in filtered }
        val others = filtered.filter { it !in curatedOrder }
        return (curatedOrder + others).distinct().take(60)
    }

    private fun formatHttpFailure(provider: AiEngineProvider, code: Int, rawBody: String): String {
        val detail = extractProviderErrorDetail(rawBody)
        val suffix = if (detail.isNotBlank()) ": ${SwiftAiDiagnostics.sanitizeForDisplay(detail)}" else ""
        val lower = detail.lowercase()
        return if (code == 402 || lower.contains("credit") || lower.contains("quota") || lower.contains("billing")) {
            "${provider.label} needs API credits or billing top-up (HTTP $code)$suffix"
        } else if (code == 404) {
            "${provider.label} reported model unavailable (HTTP 404)$suffix"
        } else {
            "${provider.label} rejected that API key (HTTP $code)$suffix"
        }
    }

    private fun extractProviderErrorDetail(rawBody: String): String {
        return try {
            val root = JSONObject(rawBody)
            root.optJSONObject("error")?.optString("message")
                ?.ifBlank { root.optString("message") }
                ?: root.optString("message")
        } catch (_: Exception) {
            ""
        }.orEmpty()
    }

    /**
     * Backwards-compatible wrapper verifying & activating an OpenAI / ChatGPT API key.
     */
    suspend fun connectOpenAiKey(userId: String?, rawApiKey: String): Result<String> {
        return connectAiProviderKey(
            userId = userId,
            provider = AiEngineProvider.OPENAI,
            rawApiKey = rawApiKey,
            selectedModel = SwiftAiDiagnostics.DEFAULT_OPENAI_MODEL
        )
    }

    /**
     * Verifies an ElevenLabs API key against the real ElevenLabs /v1/user endpoint
     * and discovers available user/library neural voices from /v1/voices.
     */
    suspend fun connectElevenLabsKey(userId: String?, rawApiKey: String): Result<String> {
        val cleanKey = rawApiKey.trim()
        if (cleanKey.isBlank()) {
            return Result.failure(IllegalArgumentException("Enter a valid ElevenLabs API key."))
        }
        val res = transport.execute(
            method = "GET",
            url = "https://api.elevenlabs.io/v1/user",
            headers = mapOf(
                "xi-api-key" to cleanKey,
                "Accept" to "application/json"
            )
        )
        if (res.isNetworkError) {
            return Result.failure(IllegalStateException("Network unavailable while verifying ElevenLabs API key."))
        }
        if (!res.isSuccessful) {
            return Result.failure(IllegalStateException("ElevenLabs rejected that API key (HTTP ${res.code})."))
        }

        val json = try { JSONObject(res.body) } catch (_: Exception) { JSONObject() }
        val tier = json.optJSONObject("subscription")?.optString("tier", "Verified").orEmpty().ifBlank { "Verified" }
        SwiftKeyConfigProvider.saveUserElevenLabsKey(secureStore, cleanKey)

        val voicesCount = fetchElevenLabsVoices(userId, cleanKey).getOrNull()?.size ?: 0

        val effectiveUid = userId ?: "local_device"
        val now = System.currentTimeMillis()
        persistConnectionState(
            userId = effectiveUid,
            provider = "elevenlabs",
            status = ConnectionStatus.CONNECTED,
            accountName = "ElevenLabs ($tier)",
            accountEmail = null,
            scopes = listOf("text_to_speech", "voices_read"),
            syncStatus = if (voicesCount > 0) "Verified · $voicesCount voices ready" else "Key verified via ElevenLabs API",
            lastSyncedAt = now
        )
        return Result.success(
            if (voicesCount > 0) "ElevenLabs connected ($tier tier · $voicesCount voices loaded)."
            else "ElevenLabs connected ($tier tier)."
        )
    }

    /**
     * Fetches real voices (prebuilt, cloned, and saved library voices) from ElevenLabs /v1/voices.
     */
    suspend fun fetchElevenLabsVoices(
        userId: String? = null,
        apiKeyOverride: String? = null
    ): Result<List<com.example.util.ElevenLabsVoicePreset>> {
        val cleanKey = (apiKeyOverride ?: SwiftKeyConfigProvider.getElevenLabsKey(secureStore)).trim()
        if (cleanKey.isBlank()) {
            return Result.failure(IllegalStateException("Connect an ElevenLabs API key first."))
        }
        val res = transport.execute(
            method = "GET",
            url = "https://api.elevenlabs.io/v1/voices",
            headers = mapOf(
                "xi-api-key" to cleanKey,
                "Accept" to "application/json"
            )
        )
        if (res.isNetworkError) {
            return Result.failure(IllegalStateException("Network unavailable while loading ElevenLabs voices."))
        }
        if (!res.isSuccessful) {
            return Result.failure(IllegalStateException("ElevenLabs voices request failed (HTTP ${res.code})."))
        }
        val parsed = parseElevenLabsVoicesJson(res.body)
        if (parsed.isNotEmpty()) {
            com.example.util.SwiftVoicePrefsStore.saveFetchedElevenLabsVoices(context, parsed)
        }
        val effectiveUid = userId ?: authManager.getActiveSession()?.userId
        if (effectiveUid != null) {
            persistConnectionState(
                userId = effectiveUid,
                provider = "elevenlabs",
                status = ConnectionStatus.CONNECTED,
                accountName = "ElevenLabs (${parsed.size} voices)",
                accountEmail = null,
                scopes = listOf("text_to_speech", "voices_read"),
                syncStatus = "${parsed.size} voices synced",
                lastSyncedAt = System.currentTimeMillis()
            )
        }
        return Result.success(com.example.util.SwiftVoicePrefsStore.availableElevenLabsCatalog())
    }

    internal fun parseElevenLabsVoicesJson(rawBody: String): List<com.example.util.ElevenLabsVoicePreset> {
        return try {
            val root = JSONObject(rawBody)
            val arr = root.optJSONArray("voices") ?: return emptyList()
            val list = mutableListOf<com.example.util.ElevenLabsVoicePreset>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val voiceId = item.optString("voice_id", "").trim()
                val name = item.optString("name", "").trim()
                if (voiceId.isBlank() || name.isBlank()) continue
                val labels = item.optJSONObject("labels")
                val gender = labels?.optString("gender", "").orEmpty().ifBlank { "neutral" }
                val accent = labels?.optString("accent", "").orEmpty().ifBlank {
                    item.optString("category", "Neural").ifBlank { "Neural" }
                }
                val style = labels?.optString("use_case", "").orEmpty()
                    .ifBlank { labels?.optString("description", "").orEmpty() }
                    .ifBlank { "Natural" }
                    .replace('_', ' ')
                    .replaceFirstChar { it.uppercase() }
                list.add(
                    com.example.util.ElevenLabsVoicePreset(
                        voiceId = voiceId,
                        name = name,
                        gender = gender.lowercase(),
                        accent = accent.replaceFirstChar { it.uppercase() },
                        style = style
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun disconnectProvider(userId: String?, provider: String) {
        val cleanId = provider.trim().lowercase()
        if (cleanId == "elevenlabs") {
            SwiftKeyConfigProvider.saveUserElevenLabsKey(secureStore, "")
            com.example.util.SwiftVoicePrefsStore.clearFetchedElevenLabsVoices(context)
            val curr = com.example.util.SwiftVoicePrefsStore.getCurrent(context)
            if (curr.provider == "elevenlabs") {
                com.example.util.SwiftVoicePrefsStore.save(context, curr.copy(provider = "android_tts"))
            }
        } else if (cleanId in SwiftKeyConfigProvider.BYOK_PROVIDER_IDS) {
            SwiftKeyConfigProvider.saveProviderApiKey(secureStore, cleanId, "")
            if (cleanId == "custom") {
                SwiftKeyConfigProvider.saveCustomEndpointUrl(secureStore, "")
                SwiftKeyConfigProvider.saveCustomModelId(secureStore, "")
            }
            val currentPreferred = SwiftKeyConfigProvider.getPreferredAiEngine(secureStore)
            val nextPreferred = if (currentPreferred == cleanId) "auto" else currentPreferred
            SwiftKeyConfigProvider.savePreferredAiEngine(secureStore, nextPreferred)

            val configured = configuredByokSet()
            val discovered = SwiftKeyConfigProvider.getAllDiscoveredModels(secureStore)
            val effective = SwiftAiDiagnostics.resolveEffectiveEngine(
                preferred = AiEngineProvider.fromId(nextPreferred),
                configuredProviders = configured
            )
            SwiftAiDiagnostics.updateProviderState(
                configuredProviders = configured,
                preferredEngineId = nextPreferred,
                selectedModelOverride = savedModelFor(effective),
                discoveredModelsOverride = discovered
            )
            if (cleanId == "gemini") return
        }
        val effectiveUid = userId ?: "local_device"
        persistConnectionState(
            userId = effectiveUid,
            provider = cleanId,
            status = ConnectionStatus.DISCONNECTED,
            accountName = null,
            accountEmail = null,
            scopes = emptyList(),
            syncStatus = "Disconnected",
            lastSyncedAt = null
        )
    }

    private suspend fun persistConnectionState(
        userId: String,
        provider: String,
        status: ConnectionStatus,
        accountName: String?,
        accountEmail: String?,
        scopes: List<String>,
        syncStatus: String,
        lastSyncedAt: Long?
    ) {
        val now = System.currentTimeMillis()
        val existing = _connections.value.firstOrNull { it.provider == provider }
            ?: defaultCatalog().first { it.provider == provider }
        val updatedItem = existing.copy(
            id = "${userId}_$provider",
            status = status,
            accountName = accountName,
            accountEmail = accountEmail,
            scopes = if (scopes.isNotEmpty()) scopes else existing.scopes,
            syncStatus = syncStatus,
            lastSyncedAt = lastSyncedAt
        )
        roomDb.connectionDao().upsertConnection(toEntity(userId, updatedItem, now))
        _connections.value = _connections.value.map { if (it.provider == provider) updatedItem else it }

        if (authManager.getActiveSession()?.userId != userId) return
        val statusDb = when (status) {
            ConnectionStatus.CONNECTED -> "connected"
            ConnectionStatus.REAUTH_REQUIRED -> "reauth_required"
            ConnectionStatus.NOT_CONFIGURED -> "not_configured"
            ConnectionStatus.DISCONNECTED -> "disconnected"
        }
        val docRef = authManager.firestore.collection("users").document(userId)
            .collection("connections").document(provider)
        val payload = mutableMapOf<String, Any?>(
            "userId" to userId,
            "provider" to provider,
            "accountName" to accountName,
            "accountEmail" to accountEmail,
            "status" to statusDb,
            "scopes" to updatedItem.scopes,
            "syncStatus" to syncStatus,
            "lastSyncedAt" to lastSyncedAt?.let { Timestamp(Date(minOf(it, System.currentTimeMillis() - 1000L))) },
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null }
        try {
            docRef.set(payload).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
        }
    }

    private fun mergeWithDefaults(cached: List<CachedConnectionEntity>): List<SwiftConnectedAccount> {
        val map = cached.associateBy { it.provider }
        val hasEleven = SwiftKeyConfigProvider.getElevenLabsKey(secureStore).isNotBlank()
        val configuredProviders = configuredByokSet()
        return defaultCatalog().map { base ->
            val entity = map[base.provider]
            val aiProvider = BYOK_ENGINE_CATALOG.firstOrNull { it.id == base.provider }
            if (aiProvider != null) {
                val isConfigured = aiProvider.id in configuredProviders
                val modelLabel = savedModelFor(aiProvider)
                if (entity != null) {
                    base.copy(
                        id = entity.id,
                        status = if (isConfigured) ConnectionStatus.CONNECTED else ConnectionStatus.DISCONNECTED,
                        accountName = if (isConfigured) (entity.accountName ?: "${aiProvider.shortBadge} ($modelLabel)") else null,
                        accountEmail = entity.accountEmail,
                        scopes = entity.scopesCsv.split(",").filter { it.isNotBlank() }.ifEmpty { base.scopes },
                        syncStatus = if (isConfigured) entity.syncStatus else "API key not set",
                        lastSyncedAt = entity.lastSyncedAt
                    )
                } else if (isConfigured) {
                    base.copy(
                        status = ConnectionStatus.CONNECTED,
                        accountName = "${aiProvider.shortBadge} ($modelLabel)",
                        syncStatus = "Encrypted on device"
                    )
                } else {
                    base
                }
            } else if (entity != null) {
                base.copy(
                    id = entity.id,
                    status = parseConnectionStatus(entity.status),
                    accountName = entity.accountName,
                    accountEmail = entity.accountEmail,
                    scopes = entity.scopesCsv.split(",").filter { it.isNotBlank() }.ifEmpty { base.scopes },
                    syncStatus = entity.syncStatus,
                    lastSyncedAt = entity.lastSyncedAt
                )
            } else if (base.provider == "elevenlabs" && hasEleven) {
                base.copy(status = ConnectionStatus.CONNECTED, accountName = "API Key Saved", syncStatus = "Ready")
            } else {
                base
            }
        }
    }

    private fun toEntity(userId: String, item: SwiftConnectedAccount, updatedAt: Long): CachedConnectionEntity {
        val statusDb = when (item.status) {
            ConnectionStatus.CONNECTED -> "connected"
            ConnectionStatus.REAUTH_REQUIRED -> "reauth_required"
            ConnectionStatus.NOT_CONFIGURED -> "not_configured"
            ConnectionStatus.DISCONNECTED -> "disconnected"
        }
        return CachedConnectionEntity(
            id = "${userId}_${item.provider}",
            userId = userId,
            provider = item.provider,
            title = item.title,
            description = item.description,
            status = statusDb,
            accountName = item.accountName,
            accountEmail = item.accountEmail,
            scopesCsv = item.scopes.joinToString(","),
            syncStatus = item.syncStatus,
            lastSyncedAt = item.lastSyncedAt,
            updatedAt = updatedAt
        )
    }
}
