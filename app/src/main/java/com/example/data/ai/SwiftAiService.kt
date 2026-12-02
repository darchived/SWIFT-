package com.example.data.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.example.core.foundation.HoldSurface
import com.example.core.foundation.HubActionRequest
import com.example.core.foundation.SwiftContextFitter
import com.example.core.foundation.SwiftFoundationFences
import com.example.core.foundation.SwiftHoldCoordinator
import com.example.core.foundation.SwiftHubProtocol
import com.example.data.model.ChatImageItem
import com.example.data.tools.DeviceToolCallOutcome
import com.example.data.tools.DeviceToolUiBridge
import com.example.data.tools.SwiftAiToolBridge
import com.example.system.SwiftDeviceCapabilities
import com.example.util.SwiftNetworkMonitor
import com.example.util.inspectAppCheckConfiguration
import com.example.util.verifyAppCheckTokenNow
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.APINotConfiguredException
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FirebaseAIException
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.InvalidAPIKeyException
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestOptions
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.SerializationException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ServiceConnectionHandshakeFailedException
import com.google.firebase.ai.type.ServiceDisabledException
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "SwiftAiService"

data class TaskPlanStep(
    val stepNumber: Int,
    val description: String,
    val toolId: String?,
    var status: String = "PENDING",
    var result: String? = null
)

data class ExecutionPlan(
    val goal: String,
    val steps: List<TaskPlanStep>,
    var summaryResult: String = ""
)

enum class ResponseSource(val badge: String) {
    GEMINI_CLOUD("Gemini AI"),
    CHATGPT_CLOUD("ChatGPT"),
    CLAUDE_CLOUD("Claude"),
    GROQ_CLOUD("Groq"),
    CEREBRAS_CLOUD("Cerebras"),
    MISTRAL_CLOUD("Mistral"),
    COHERE_CLOUD("Cohere"),
    NVIDIA_CLOUD("NVIDIA"),
    GITHUB_CLOUD("GitHub Models"),
    DEEPSEEK_CLOUD("DeepSeek"),
    TOGETHER_CLOUD("Together"),
    GROK_CLOUD("Grok"),
    OPENCODE_CLOUD("OpenCode"),
    OPENROUTER_CLOUD("OpenRouter"),
    GLM_CLOUD("GLM"),
    CUSTOM_CLOUD("Custom AI"),
    LOCAL_MEMORY("Memory"),
    LOCAL_OFFLINE("Local Offline");

    val isCloud: Boolean
        get() = this != LOCAL_MEMORY && this != LOCAL_OFFLINE

    companion object {
        fun fromEngine(engine: AiEngineProvider): ResponseSource = when (engine) {
            AiEngineProvider.OPENAI -> CHATGPT_CLOUD
            AiEngineProvider.CLAUDE -> CLAUDE_CLOUD
            AiEngineProvider.GROQ -> GROQ_CLOUD
            AiEngineProvider.CEREBRAS -> CEREBRAS_CLOUD
            AiEngineProvider.MISTRAL -> MISTRAL_CLOUD
            AiEngineProvider.COHERE -> COHERE_CLOUD
            AiEngineProvider.NVIDIA -> NVIDIA_CLOUD
            AiEngineProvider.GITHUB_MODELS -> GITHUB_CLOUD
            AiEngineProvider.DEEPSEEK -> DEEPSEEK_CLOUD
            AiEngineProvider.TOGETHER -> TOGETHER_CLOUD
            AiEngineProvider.GROK -> GROK_CLOUD
            AiEngineProvider.OPENCODE -> OPENCODE_CLOUD
            AiEngineProvider.OPENROUTER -> OPENROUTER_CLOUD
            AiEngineProvider.GLM -> GLM_CLOUD
            AiEngineProvider.CUSTOM -> CUSTOM_CLOUD
            AiEngineProvider.GEMINI, AiEngineProvider.AUTO -> GEMINI_CLOUD
        }
    }
}

enum class AiErrorType(val label: String, val isRetryable: Boolean) {
    OFFLINE("Offline", false),
    INVALID_CONFIG("Invalid Config / App Check", false),
    QUOTA_EXCEEDED("Quota Exceeded", false),
    MODEL_UNAVAILABLE("Unsupported Model", false),
    SERVER_UNAVAILABLE("Server Unavailable", true),
    TIMEOUT("Timeout", true),
    PARSING_ERROR("Response Parse Error", false),
    UNKNOWN("Connection Error", true)
}

sealed class AiResponseResult {
    data class Success(
        val text: String,
        val source: ResponseSource,
        val modelUsed: String,
        val durationMs: Long,
        val producedImages: List<ChatImageItem> = emptyList(),
        val executedTools: List<String> = emptyList()
    ) : AiResponseResult()

    data class Error(
        val errorType: AiErrorType,
        val userMessage: String,
        val technicalSummary: String,
        val canRetry: Boolean = true,
        val httpStatusCode: Int? = null,
        val durationMs: Long = 0L
    ) : AiResponseResult()
}

data class AiConnectionTestResult(
    val success: Boolean,
    val summary: String,
    val modelUsed: String,
    val durationMs: Long,
    val httpStatusCode: Int? = null,
    val errorType: AiErrorType? = null
)

class AiResponseParsingException(
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause)

/**
 * Abstraction over Firebase AI Logic SDK model calls so production uses cached
 * `Firebase.ai.generativeModel(...)` with `RequestOptions` and streaming while JVM/Robolectric
 * tests can deterministically exercise timeouts, retries, HTTP codes, and offline recovery.
 */
data class ToolCapableCloudResult(
    val text: String,
    val producedImages: List<ChatImageItem> = emptyList(),
    val executedTools: List<String> = emptyList()
)

interface AiCloudTransport {
    fun streamText(modelName: String, prompt: String): Flow<String>
    suspend fun generateText(modelName: String, prompt: String): String
    suspend fun generateMultimodal(modelName: String, inputContent: Content): String
    suspend fun generateWithDeviceTools(
        modelName: String,
        systemInstructionText: String,
        conversationPrompt: String,
        tools: List<Tool>,
        toolExecutor: suspend (FunctionCallPart) -> DeviceToolCallOutcome
    ): ToolCapableCloudResult? = null
}

class FirebaseAiCloudTransport : AiCloudTransport {
    private val modelCache = ConcurrentHashMap<String, GenerativeModel>()

    private fun getModel(modelName: String): GenerativeModel {
        return modelCache.getOrPut(modelName) {
            Firebase.ai.generativeModel(
                modelName = modelName,
                requestOptions = RequestOptions(timeoutInMillis = 30_000L)
            )
        }
    }

    override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
        val model = getModel(modelName)
        model.generateContentStream(prompt).collect { chunk ->
            val part = chunk.text
            if (!part.isNullOrEmpty()) {
                emit(part)
            }
        }
    }

    override suspend fun generateText(modelName: String, prompt: String): String {
        val response = getModel(modelName).generateContent(prompt)
        return response.text ?: throw AiResponseParsingException("Gemini returned an empty response payload.")
    }

    override suspend fun generateMultimodal(modelName: String, inputContent: Content): String {
        val response = getModel(modelName).generateContent(inputContent)
        return response.text ?: throw AiResponseParsingException("Gemini returned an empty image analysis payload.")
    }

    override suspend fun generateWithDeviceTools(
        modelName: String,
        systemInstructionText: String,
        conversationPrompt: String,
        tools: List<Tool>,
        toolExecutor: suspend (FunctionCallPart) -> DeviceToolCallOutcome
    ): ToolCapableCloudResult {
        val toolModel = Firebase.ai.generativeModel(
            modelName = modelName,
            tools = tools,
            systemInstruction = content { text(systemInstructionText) },
            requestOptions = RequestOptions(timeoutInMillis = 30_000L)
        )
        val contents = mutableListOf<Content>(content(role = "user") { text(conversationPrompt) })
        val producedImages = mutableListOf<ChatImageItem>()
        val executedTools = mutableListOf<String>()

        repeat(4) {
            val response = toolModel.generateContent(contents)
            val calls = response.functionCalls
            if (calls.isEmpty()) {
                val finalText = response.text?.trim().orEmpty()
                if (finalText.isBlank()) {
                    throw AiResponseParsingException("Gemini returned an empty response payload.")
                }
                return ToolCapableCloudResult(
                    text = finalText,
                    producedImages = producedImages,
                    executedTools = executedTools
                )
            }

            val modelContent = response.candidates.firstOrNull()?.content ?: Content(role = "model", parts = calls)
            contents.add(modelContent)

            val responseParts = mutableListOf<FunctionResponsePart>()
            for (call in calls) {
                val outcome = toolExecutor(call)
                executedTools.add(call.name)
                outcome.producedImage?.let { producedImages.add(it) }
                responseParts.add(FunctionResponsePart(call.name, outcome.responseJson, call.id))
            }
            contents.add(Content(role = "function", parts = responseParts))
        }

        val finalFollowUp = toolModel.generateContent(contents)
        val finalText = finalFollowUp.text?.trim()
            ?: if (executedTools.isNotEmpty()) "Executed device action(s): ${executedTools.joinToString(", ")}."
            else throw AiResponseParsingException("Gemini tool execution completed without text output.")
        return ToolCapableCloudResult(
            text = finalText,
            producedImages = producedImages,
            executedTools = executedTools
        )
    }
}

/**
 * SWIFT AI Brain & Conversational Intelligence Engine.
 * Powered by Google Gemini via Firebase AI Logic with real streaming, off-main-thread IO,
 * connectivity short-circuiting, typed error diagnostics, and honest recovery.
 */
class SwiftAiService(
    private val context: Context? = null,
    private val transport: AiCloudTransport = defaultTransport,
    private val connectivityChecker: (() -> Boolean)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val backoffDelaysMs: List<Long> = listOf(800L, 1800L),
    private val firstChunkTimeoutMs: Long = 20_000L,
    private val overallRequestTimeoutMs: Long = 35_000L,
    private val connectionTestTimeoutMs: Long = 12_000L,
    private val sleeper: suspend (Long) -> Unit = { delay(it) }
) {

    private val memoryManager by lazy {
        context?.let { com.example.data.memory.SwiftMemoryManager.getInstance(it) }
    }

    private val networkMonitor by lazy {
        context?.let { SwiftNetworkMonitor.getInstance(it) }
    }

    private val secureStore by lazy {
        context?.let { com.example.data.security.SwiftSecureStore(it) }
    }

    private val openAiTransport: AiCloudTransport by lazy {
        OpenAiCloudTransport(
            context = context,
            engineProvider = { SwiftAiDiagnostics.resolveEffectiveEngine() }
        )
    }

    private val claudeTransport: AiCloudTransport by lazy {
        AnthropicClaudeTransport(context)
    }

    init {
        refreshEngineConfiguration()
    }

    fun refreshEngineConfiguration() {
        val store = secureStore ?: return
        val configured = com.example.data.security.SwiftKeyConfigProvider.getConfiguredByokProviders(store)
        val discovered = com.example.data.security.SwiftKeyConfigProvider.getAllDiscoveredModels(store)
        val preferredEngine = com.example.data.security.SwiftKeyConfigProvider.getPreferredAiEngine(store)
        val effective = SwiftAiDiagnostics.resolveEffectiveEngine(
            preferred = AiEngineProvider.fromId(preferredEngine),
            configuredProviders = configured
        )
        val savedModel = if (effective == AiEngineProvider.CUSTOM) {
            com.example.data.security.SwiftKeyConfigProvider.getCustomModelId(store)
        } else {
            com.example.data.security.SwiftKeyConfigProvider.getPreferredModelForProvider(store, effective.id)
        }
        SwiftAiDiagnostics.updateProviderState(
            configuredProviders = configured,
            preferredEngineId = preferredEngine,
            selectedModelOverride = savedModel.ifBlank { null },
            discoveredModelsOverride = discovered
        )
    }

    companion object {
        private val defaultTransport: AiCloudTransport by lazy { FirebaseAiCloudTransport() }
        private val conversationHistory: MutableList<Pair<String, String>> =
            Collections.synchronizedList(mutableListOf())

        fun clearConversationHistory() {
            synchronized(conversationHistory) {
                conversationHistory.clear()
            }
        }

        fun replaceConversationHistory(turns: List<Pair<String, String>>) {
            synchronized(conversationHistory) {
                conversationHistory.clear()
                conversationHistory.addAll(turns.takeLast(10))
            }
        }

        fun getConversationHistorySnapshot(): List<Pair<String, String>> {
            synchronized(conversationHistory) {
                return conversationHistory.toList()
            }
        }
    }

    private val systemInstructions: String
        get() {
            val allToolNames = com.example.data.tools.SwiftAiToolBridge.allToolSpecs().joinToString(", ") { it.name }
            return """
                You are SWIFT — The Universal Android AI & Device Action Assistant.
                Version: SWIFT ${com.example.BuildConfig.VERSION_NAME} (Build ${com.example.BuildConfig.VERSION_CODE}). Never report an older version like 3.1 or 3.0.
                Tagline: Smarter. Faster. Always with you.
                Creator: St3rLight · Developers: Akalali Devs · Contributors: Bash Group.

                DEVICE INTEGRATION & TOOL-EXECUTION RULES:
                1. You are running inside a real Android app (SWIFT ${com.example.BuildConfig.VERSION_NAME}, Build ${com.example.BuildConfig.VERSION_CODE}) wired to ${com.example.data.tools.SwiftAiToolBridge.allToolSpecs().size} real callable device tools: ($allToolNames).
                2. In SWIFT ${com.example.BuildConfig.VERSION_NAME}, you CAN directly fetch live webpages (`fetch_webpage`), browse folders (`list_directory`), scan Wi-Fi & Bluetooth (`scan_wifi_networks`, `scan_bluetooth_devices`), check clipboard & GPS location history (`get_clipboard_history`, `get_location_history`), inspect full UI & app state (`inspect_ui_tree`, `capture_app_state_snapshot`), tap/scroll/type/navigate & uninstall apps autonomously (`click_element`, `type_text`, `navigate_system`, `uninstall_app`, `run_autonomous_ui_task`), run sandboxed SQL/expression scripts & saved macros (`run_sandbox_script`, `save_macro`, `run_macro`), and draft calls/SMS via system intents (`dial_phone`, `compose_sms`).
                3. NEVER say false disclaimers like "I am a text-only assistant", "I cannot access your phone", "I cannot browse the web", "I cannot take screenshots", "I cannot open apps", or "I cannot interact with your device".
                4. Whenever the user requests a device action, webpage fetch, scan, or live device telemetry, CALL THE CORRESPONDING REGISTERED FUNCTION TOOL directly and base your answer strictly on the tool's real return result.
                5. Never fabricate or pretend a device action succeeded if its tool returned ok=false or requested user consent/permission — state the exact OS permission or MediaProjection/Accessibility/Notification Access toggle needed.
                6. Answer general questions directly, clearly, and naturally. NEVER use robotic boilerplate such as "Task registered" or "Processing request".
                7. Do NOT execute destructive actions or trigger actions when the user asks a hypothetical question (e.g., "How do I open TikTok?", "What does delete mean?").
                8. Structured Silent Protocol Fences (auto-stripped before display): you may emit ```swift-memory {"key":"...","value":"...","category":"PREFERENCE"}``` to save lasting user facts, ```swift-hold {"surface":"phone_ui|browser|desktop","reason":"..."}``` when pausing for user login/2FA/verification, or call `hand_over_to_user`.
            """.trimIndent()
        }

    private fun isDeviceOnline(): Boolean {
        connectivityChecker?.let { return it.invoke() }
        val monitor = networkMonitor
        if (monitor != null) {
            val snap = monitor.refresh()
            SwiftAiDiagnostics.updateConnectivity(snap.isOnline, snap.networkType)
            return snap.isOnline
        }
        return true
    }

    private fun activeEngine(): AiEngineProvider {
        return if (transport !== defaultTransport) {
            AiEngineProvider.GEMINI
        } else {
            refreshEngineConfiguration()
            SwiftAiDiagnostics.resolveEffectiveEngine()
        }
    }

    private fun activeTransportFor(engine: AiEngineProvider): AiCloudTransport {
        return if (transport !== defaultTransport) {
            transport
        } else {
            when (engine) {
                AiEngineProvider.CLAUDE -> claudeTransport
                AiEngineProvider.GEMINI -> {
                    if (com.example.data.security.SwiftKeyConfigProvider.hasGeminiByokKey(secureStore)) {
                        openAiTransport
                    } else {
                        defaultTransport
                    }
                }
                AiEngineProvider.AUTO -> defaultTransport
                else -> openAiTransport
            }
        }
    }

    private fun currentModelNameFor(engine: AiEngineProvider): String {
        val snap = SwiftAiDiagnostics.snapshot.value
        val selected = snap.selectedModel.trim()
        val discovered = snap.discoveredModelsByProvider[engine.id].orEmpty()
        val allowed = (discovered + engine.curatedModels).distinct()

        if (engine == AiEngineProvider.GEMINI &&
            com.example.data.security.SwiftKeyConfigProvider.hasGeminiByokKey(secureStore)
        ) {
            if (selected.isNotBlank() && !selected.startsWith("gemini-3.") && selected in allowed) {
                return selected
            }
            return discovered.firstOrNull { !it.startsWith("gemini-3.") } ?: "gemini-2.5-flash"
        }

        return when {
            engine == AiEngineProvider.CUSTOM -> selected.ifBlank { engine.defaultModel }
            engine == AiEngineProvider.OPENROUTER || engine == AiEngineProvider.OPENCODE || engine == AiEngineProvider.TOGETHER -> {
                if (selected.isNotBlank() && (selected in allowed || selected.contains("/"))) {
                    selected
                } else {
                    discovered.firstOrNull() ?: engine.defaultModel
                }
            }
            selected in allowed -> selected
            else -> discovered.firstOrNull() ?: engine.defaultModel
        }
    }

    private fun nextFallbackModelFor(engine: AiEngineProvider, triedModels: Set<String>): String? {
        val snap = SwiftAiDiagnostics.snapshot.value
        val discovered = snap.discoveredModelsByProvider[engine.id].orEmpty()
        val candidates = buildList {
            addAll(discovered)
            addAll(engine.curatedModels)
            if (engine == AiEngineProvider.GEMINI && !com.example.data.security.SwiftKeyConfigProvider.hasGeminiByokKey(secureStore)) {
                add(SwiftAiDiagnostics.FAST_FALLBACK_MODEL)
            }
            add(engine.defaultModel)
        }.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        return candidates.firstOrNull { it !in triedModels }
    }

    private fun persistRecoveredModelIfNeeded(engine: AiEngineProvider, initialModel: String, usedModel: String) {
        if (usedModel != initialModel && usedModel.isNotBlank()) {
            SwiftAiDiagnostics.setSelectedModel(usedModel)
            val store = secureStore
            if (store != null && transport === defaultTransport) {
                if (engine == AiEngineProvider.CUSTOM) {
                    com.example.data.security.SwiftKeyConfigProvider.saveCustomModelId(store, usedModel)
                } else {
                    com.example.data.security.SwiftKeyConfigProvider.savePreferredModelForProvider(store, engine.id, usedModel)
                }
            }
        }
    }

    /**
     * Legacy convenience wrapper returning display text for callers that expect a String.
     */
    suspend fun sendMessage(prompt: String): String {
        return when (val result = sendMessageDetailed(prompt)) {
            is AiResponseResult.Success -> result.text
            is AiResponseResult.Error -> result.userMessage
        }
    }

    /**
     * Sends a prompt cleanly off the main thread, short-circuiting immediately when offline,
     * streaming partial chunks from Gemini AI, classifying errors without masking them,
     * and applying bounded exponential backoff ONLY for transient failures.
     */
    suspend fun sendMessageDetailed(
        prompt: String,
        toolBridge: DeviceToolUiBridge? = null,
        enableDeviceTools: Boolean = true,
        onPartialText: (String) -> Unit = {}
    ): AiResponseResult = withContext(ioDispatcher) {
        val cleanPrompt = prompt.trim()
            .replace(Regex("\\b(\\w+)\\s+\\1\\b", RegexOption.IGNORE_CASE), "$1")

        // 1. Long-Term Memory Commands (handled locally without wasting cloud quota)
        val memoryReply = handleMemoryCommandIfApplicable(cleanPrompt)
        if (memoryReply != null) {
            appendHistory(cleanPrompt, memoryReply)
            return@withContext AiResponseResult.Success(
                text = memoryReply,
                source = ResponseSource.LOCAL_MEMORY,
                modelUsed = "Local Memory",
                durationMs = 1L
            )
        }

        // 2. Standalone wake word safeguard (never submit bare "swift"/"swifty" to Gemini)
        if (Regex("^(?:hey|hi|ok|okay|yo)?[\\s,]*(swift|swifty|swiftie)[\\s,!?.]*$", RegexOption.IGNORE_CASE).matches(cleanPrompt)) {
            return@withContext AiResponseResult.Success(
                text = "I'm here! Ask me anything or tell me what to do.",
                source = ResponseSource.LOCAL_OFFLINE,
                modelUsed = "Local Wake Engine",
                durationMs = 1L
            )
        }

        // 3. Offline detection BEFORE making any cloud call -> 0ms fail-fast, 0 retries
        if (!isDeviceOnline()) {
            SwiftAiDiagnostics.updateConnectivity(false, "Offline")
            // Check genuine offline utility answers (math, clock, date, simple greetings)
            val offlineLocal = tryOfflineLocalCapability(cleanPrompt)
            if (offlineLocal != null) {
                appendHistory(cleanPrompt, offlineLocal)
                return@withContext AiResponseResult.Success(
                    text = "$offlineLocal\n(Local Offline Mode — Cloud Gemini unavailable)",
                    source = ResponseSource.LOCAL_OFFLINE,
                    modelUsed = "Local Offline",
                    durationMs = 1L
                )
            }

            val offlineMsg = "You're currently offline, so Gemini AI isn't reachable right now. " +
                "Check your Wi-Fi or mobile data and tap Retry. Local tools like math, clock, and launching apps still work offline."
            SwiftAiDiagnostics.recordFailure(
                category = AiErrorType.OFFLINE.label,
                sanitizedMessage = "Device offline (no validated network).",
                durationMs = 0L,
                isOffline = true
            )
            return@withContext AiResponseResult.Error(
                errorType = AiErrorType.OFFLINE,
                userMessage = offlineMsg,
                technicalSummary = "Offline (no active internet connection)",
                canRetry = true,
                durationMs = 0L
            )
        }

        // 4. Refresh local configuration status safely if Android Context is present
        val engine = activeEngine()
        val activeTransport = activeTransportFor(engine)
        val cloudLabel = engine.shortBadge

        if (context != null) {
            if (engine == AiEngineProvider.GEMINI &&
                !com.example.data.security.SwiftKeyConfigProvider.hasGeminiByokKey(secureStore)
            ) {
                val configCheck = inspectAppCheckConfiguration(context)
                SwiftAiDiagnostics.updateConfigStatus(
                    status = when {
                        !configCheck.hasFirebaseApp -> AiConfigStatus.INVALID_MISSING_FIREBASE
                        !configCheck.isValid -> AiConfigStatus.INVALID_MISSING_APPCHECK
                        configCheck.providerName.contains("Debug") -> AiConfigStatus.FALLBACK_DEBUG
                        else -> AiConfigStatus.VALID
                    },
                    detail = configCheck.summary
                )
            } else {
                refreshEngineConfiguration()
            }
        }

        // 5. Build prompt with memory & recent conversation history
        val fullPrompt = buildCloudPrompt(cleanPrompt)
        val initialModel = currentModelNameFor(engine)
        var modelToUse = initialModel
        val triedModels = mutableSetOf(modelToUse)
        val startMs = System.currentTimeMillis()
        SwiftAiDiagnostics.recordRequestStart(modelToUse)

        var attempt = 0
        var modelFallbackCount = 0
        val maxModelFallbacks = 3
        val maxTransientRetries = backoffDelaysMs.size

        while (true) {
            val attemptStart = System.currentTimeMillis()
            try {
                val toolOutcome = if (enableDeviceTools && context != null) {
                    val toolSysPrompt = buildToolSystemInstruction(cleanPrompt)
                    val toolConvPrompt = buildToolConversationPrompt(cleanPrompt)
                    withTimeout(overallRequestTimeoutMs) {
                        activeTransport.generateWithDeviceTools(
                            modelName = modelToUse,
                            systemInstructionText = toolSysPrompt,
                            conversationPrompt = toolConvPrompt,
                            tools = listOf(SwiftAiToolBridge.geminiTool())
                        ) { call ->
                            SwiftAiToolBridge.executeFunctionCall(context, call.name, call.args, toolBridge)
                        }
                    }
                } else null

                if (toolOutcome != null) {
                    val visibleToolText = applyFoundationFences(toolOutcome.text)
                    onPartialText(visibleToolText)
                    val totalDuration = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    appendHistory(cleanPrompt, visibleToolText)
                    persistRecoveredModelIfNeeded(engine, initialModel, modelToUse)
                    SwiftAiDiagnostics.recordSuccess(
                        modelUsed = modelToUse,
                        durationMs = totalDuration,
                        httpStatusCode = 200
                    )
                    return@withContext AiResponseResult.Success(
                        text = visibleToolText,
                        source = ResponseSource.fromEngine(engine),
                        modelUsed = modelToUse,
                        durationMs = totalDuration,
                        producedImages = toolOutcome.producedImages,
                        executedTools = toolOutcome.executedTools
                    )
                }

                val rawReply = streamWithChunkAndOverallTimeout(
                    cloudTransport = activeTransport,
                    modelName = modelToUse,
                    fullPrompt = fullPrompt,
                    onPartialText = { partial ->
                        onPartialText(SwiftFoundationFences.stripPartialOrCompleteFences(partial))
                    }
                )
                val visibleReply = applyFoundationFences(rawReply)
                val totalDuration = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                appendHistory(cleanPrompt, visibleReply)
                persistRecoveredModelIfNeeded(engine, initialModel, modelToUse)
                SwiftAiDiagnostics.recordSuccess(
                    modelUsed = modelToUse,
                    durationMs = totalDuration,
                    httpStatusCode = 200
                )
                return@withContext AiResponseResult.Success(
                    text = visibleReply,
                    source = ResponseSource.fromEngine(engine),
                    modelUsed = modelToUse,
                    durationMs = totalDuration
                )
            } catch (e: TimeoutCancellationException) {
                val classified = ClassifiedFailure(
                    type = AiErrorType.TIMEOUT,
                    httpCode = 504,
                    userMessage = "$cloudLabel request timed out (${(overallRequestTimeoutMs / 1000L)}s limit). Tap Retry to try again.",
                    sanitizedReason = "Timeout waiting for $cloudLabel response chunk/stream."
                )
                if (attempt < maxTransientRetries && isDeviceOnline()) {
                    val delayMs = backoffDelaysMs[attempt]
                    attempt++
                    SwiftAiDiagnostics.recordRetry(attempt, classified.httpCode)
                    Log.w(TAG, "$cloudLabel timeout on attempt $attempt; retrying in ${delayMs}ms")
                    sleeper(delayMs)
                    continue
                }
                val totalDuration = System.currentTimeMillis() - attemptStart
                SwiftAiDiagnostics.recordFailure(
                    category = classified.type.label,
                    sanitizedMessage = classified.sanitizedReason,
                    durationMs = totalDuration,
                    httpStatusCode = classified.httpCode,
                    isTimeout = true
                )
                evaluateDeterministicUtility(cleanPrompt)?.let { deterministicReply ->
                    appendHistory(cleanPrompt, deterministicReply)
                    return@withContext AiResponseResult.Success(
                        text = "$deterministicReply\n(Answered via Local Calculator / Clock)",
                        source = ResponseSource.LOCAL_OFFLINE,
                        modelUsed = "Local Calculator / Clock",
                        durationMs = totalDuration.coerceAtLeast(1L)
                    )
                }
                return@withContext AiResponseResult.Error(
                    errorType = classified.type,
                    userMessage = classified.userMessage,
                    technicalSummary = classified.sanitizedReason,
                    canRetry = true,
                    httpStatusCode = classified.httpCode,
                    durationMs = totalDuration
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                var classified = classifyException(e, engine)
                if (engine == AiEngineProvider.GEMINI &&
                    classified.type == AiErrorType.INVALID_CONFIG &&
                    context != null &&
                    !com.example.data.security.SwiftKeyConfigProvider.hasGeminiByokKey(secureStore) &&
                    e !is OpenAiHttpException &&
                    e !is OpenAiKeyMissingException
                ) {
                    val probe = try {
                        verifyAppCheckTokenNow(context, forceRefresh = false)
                    } catch (_: Exception) {
                        null
                    }
                    if (probe != null && !probe.isSuccess && probe.detail.isNotBlank()) {
                        classified = classified.copy(
                            sanitizedReason = "${classified.sanitizedReason} | App Check: ${probe.detail}",
                            userMessage = "App Check verification failed (${probe.providerName}): ${probe.detail} Tap Switch AI / Key below to use Groq, OpenCode, Claude, OpenRouter, or GLM."
                        )
                    }
                }
                Log.e(TAG, "$cloudLabel failure [${classified.type}] HTTP=${classified.httpCode}: ${classified.sanitizedReason}")

                // Multi-candidate fallback to live-discovered or verified models when 404 / MODEL_UNAVAILABLE occurs
                val nextFallback = if (classified.type == AiErrorType.MODEL_UNAVAILABLE && modelFallbackCount < maxModelFallbacks) {
                    nextFallbackModelFor(engine, triedModels)
                } else null
                if (nextFallback != null) {
                    modelFallbackCount++
                    triedModels.add(nextFallback)
                    modelToUse = nextFallback
                    SwiftAiDiagnostics.recordRetry(attempt + modelFallbackCount, classified.httpCode)
                    continue
                }

                // Limited exponential backoff ONLY for transient failures while still online
                if (classified.type.isRetryable && attempt < maxTransientRetries && isDeviceOnline()) {
                    val delayMs = backoffDelaysMs[attempt]
                    attempt++
                    SwiftAiDiagnostics.recordRetry(attempt, classified.httpCode)
                    sleeper(delayMs)
                    continue
                }

                val totalDuration = System.currentTimeMillis() - startMs
                SwiftAiDiagnostics.recordFailure(
                    category = classified.type.label,
                    sanitizedMessage = classified.sanitizedReason,
                    durationMs = totalDuration,
                    httpStatusCode = classified.httpCode,
                    isTimeout = classified.type == AiErrorType.TIMEOUT,
                    isQuota = classified.type == AiErrorType.QUOTA_EXCEEDED,
                    isNetwork = classified.type == AiErrorType.SERVER_UNAVAILABLE || classified.type == AiErrorType.UNKNOWN,
                    isParsing = classified.type == AiErrorType.PARSING_ERROR,
                    isMisconfigured = classified.type == AiErrorType.INVALID_CONFIG,
                    isOffline = classified.type == AiErrorType.OFFLINE
                )

                if (classified.type == AiErrorType.INVALID_CONFIG ||
                    classified.type == AiErrorType.SERVER_UNAVAILABLE ||
                    classified.type == AiErrorType.TIMEOUT
                ) {
                    evaluateDeterministicUtility(cleanPrompt)?.let { deterministicReply ->
                        appendHistory(cleanPrompt, deterministicReply)
                        return@withContext AiResponseResult.Success(
                            text = "$deterministicReply\n(Answered via Local Calculator / Clock)",
                            source = ResponseSource.LOCAL_OFFLINE,
                            modelUsed = "Local Calculator / Clock",
                            durationMs = totalDuration.coerceAtLeast(1L)
                        )
                    }
                }

                return@withContext AiResponseResult.Error(
                    errorType = classified.type,
                    userMessage = classified.userMessage,
                    technicalSummary = classified.sanitizedReason,
                    canRetry = classified.type != AiErrorType.INVALID_CONFIG,
                    httpStatusCode = classified.httpCode,
                    durationMs = totalDuration
                )
            }
        }
        @Suppress("UNREACHABLE_CODE")
        AiResponseResult.Error(
            errorType = AiErrorType.UNKNOWN,
            userMessage = "Unexpected AI execution state.",
            technicalSummary = "Unreachable"
        )
    }

    private suspend fun streamWithChunkAndOverallTimeout(
        cloudTransport: AiCloudTransport,
        modelName: String,
        fullPrompt: String,
        onPartialText: (String) -> Unit
    ): String = withTimeout(overallRequestTimeoutMs) {
        coroutineScope {
            val sb = StringBuilder()
            val receivedFirstChunk = AtomicBoolean(false)
            val timedOutOnFirstChunk = AtomicBoolean(false)
            var streamFailure: Throwable? = null

            var watchdog: kotlinx.coroutines.Job? = null
            val streamJob = launch {
                try {
                    cloudTransport.streamText(modelName, fullPrompt).collect { chunk ->
                        if (chunk.isNotEmpty()) {
                            if (receivedFirstChunk.compareAndSet(false, true)) {
                                watchdog?.cancel()
                            }
                            sb.append(chunk)
                            onPartialText(sb.toString())
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    streamFailure = t
                } finally {
                    watchdog?.cancel()
                }
            }

            watchdog = launch {
                delay(firstChunkTimeoutMs)
                if (!receivedFirstChunk.get()) {
                    timedOutOnFirstChunk.set(true)
                    streamJob.cancel()
                }
            }

            streamJob.join()
            watchdog.cancel()

            if (timedOutOnFirstChunk.get()) {
                throw SocketTimeoutException(
                    "Timed out waiting for AI first response chunk after ${firstChunkTimeoutMs / 1000L}s."
                )
            }

            val failure = streamFailure
            if (failure != null) {
                val shouldTryUnaryFallback = !receivedFirstChunk.get() && (
                    (failure is java.io.IOException && failure !is OpenAiHttpException) ||
                        failure is AiResponseParsingException ||
                        (failure is OpenAiHttpException && failure.httpCode !in setOf(400, 401, 402, 403, 404, 429))
                    )
                if (shouldTryUnaryFallback) {
                    val unaryRecovered = runCatching {
                        cloudTransport.generateText(modelName, fullPrompt).trim()
                    }.getOrNull()
                    if (!unaryRecovered.isNullOrBlank()) {
                        onPartialText(unaryRecovered)
                        return@coroutineScope unaryRecovered
                    }
                }
                throw failure
            }

            val result = sb.toString().trim()
            if (result.isBlank()) {
                val unaryFallback = runCatching {
                    cloudTransport.generateText(modelName, fullPrompt).trim()
                }.getOrElse { "" }
                if (unaryFallback.isNotBlank()) {
                    onPartialText(unaryFallback)
                    return@coroutineScope unaryFallback
                }
                throw AiResponseParsingException("AI stream completed with empty content.")
            }
            result
        }
    }

    /**
     * Real connection health probe used by Developer Settings -> "Test AI Connection".
     */
    suspend fun testConnection(): AiConnectionTestResult = withContext(ioDispatcher) {
        val engine = activeEngine()
        val activeTransport = activeTransportFor(engine)
        val initialModel = currentModelNameFor(engine)
        var model = initialModel
        val triedModels = mutableSetOf(model)
        val cloudLabel = engine.shortBadge

        if (!isDeviceOnline()) {
            SwiftAiDiagnostics.updateConnectivity(false, "Offline")
            return@withContext AiConnectionTestResult(
                success = false,
                summary = "Offline: No active internet connection detected.",
                modelUsed = model,
                durationMs = 0L,
                errorType = AiErrorType.OFFLINE
            )
        }

        val startMs = System.currentTimeMillis()
        SwiftAiDiagnostics.recordRequestStart(model)
        var modelFallbackCount = 0
        while (true) {
            try {
                val response = withTimeout(connectionTestTimeoutMs) {
                    activeTransport.generateText(model, "Reply with OK.")
                }
                val duration = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                if (response.isBlank()) {
                    throw AiResponseParsingException("Empty response from $cloudLabel health probe.")
                }
                persistRecoveredModelIfNeeded(engine, initialModel, model)
                SwiftAiDiagnostics.recordSuccess(model, duration, 200)
                return@withContext AiConnectionTestResult(
                    success = true,
                    summary = "Connected to $cloudLabel ($model) in ${duration}ms (HTTP 200).",
                    modelUsed = model,
                    durationMs = duration,
                    httpStatusCode = 200
                )
            } catch (e: TimeoutCancellationException) {
                val duration = System.currentTimeMillis() - startMs
                SwiftAiDiagnostics.recordFailure(
                    category = AiErrorType.TIMEOUT.label,
                    sanitizedMessage = "Connection test timed out after ${connectionTestTimeoutMs / 1000L}s.",
                    durationMs = duration,
                    httpStatusCode = 504,
                    isTimeout = true
                )
                return@withContext AiConnectionTestResult(
                    success = false,
                    summary = "Timed out after ${duration}ms while contacting $model.",
                    modelUsed = model,
                    durationMs = duration,
                    httpStatusCode = 504,
                    errorType = AiErrorType.TIMEOUT
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                var classified = classifyException(e, engine)
                val nextFallback = if (classified.type == AiErrorType.MODEL_UNAVAILABLE && modelFallbackCount < 3) {
                    nextFallbackModelFor(engine, triedModels)
                } else null
                if (nextFallback != null) {
                    modelFallbackCount++
                    triedModels.add(nextFallback)
                    model = nextFallback
                    SwiftAiDiagnostics.recordRetry(modelFallbackCount, classified.httpCode)
                    continue
                }
                val duration = System.currentTimeMillis() - startMs
                if (engine == AiEngineProvider.GEMINI &&
                    classified.type == AiErrorType.INVALID_CONFIG &&
                    context != null &&
                    !com.example.data.security.SwiftKeyConfigProvider.hasGeminiByokKey(secureStore)
                ) {
                    val probe = try {
                        verifyAppCheckTokenNow(context, forceRefresh = false)
                    } catch (_: Exception) {
                        null
                    }
                    if (probe != null && !probe.isSuccess && probe.detail.isNotBlank()) {
                        classified = classified.copy(
                            sanitizedReason = "${classified.sanitizedReason} | App Check (${probe.providerName}): ${probe.detail}"
                        )
                    }
                }
                SwiftAiDiagnostics.recordFailure(
                    category = classified.type.label,
                    sanitizedMessage = classified.sanitizedReason,
                    durationMs = duration,
                    httpStatusCode = classified.httpCode,
                    isTimeout = classified.type == AiErrorType.TIMEOUT,
                    isQuota = classified.type == AiErrorType.QUOTA_EXCEEDED,
                    isNetwork = classified.type == AiErrorType.SERVER_UNAVAILABLE || classified.type == AiErrorType.UNKNOWN,
                    isParsing = classified.type == AiErrorType.PARSING_ERROR,
                    isMisconfigured = classified.type == AiErrorType.INVALID_CONFIG
                )
                return@withContext AiConnectionTestResult(
                    success = false,
                    summary = "${classified.type.label}${classified.httpCode?.let { " (HTTP $it)" } ?: ""}: ${classified.sanitizedReason}",
                    modelUsed = model,
                    durationMs = duration,
                    httpStatusCode = classified.httpCode,
                    errorType = classified.type
                )
            }
        }
        @Suppress("UNREACHABLE_CODE")
        AiConnectionTestResult(
            success = false,
            summary = "Unexpected AI probe state.",
            modelUsed = model,
            durationMs = 0L,
            errorType = AiErrorType.UNKNOWN
        )
    }

    private fun languageDirective(): String {
        val ctx = context ?: return ""
        val langCode = com.example.util.SwiftVoicePrefsStore.getCurrent(ctx).languageCode
        val spec = com.example.data.model.SwiftLanguageCatalog.findByCode(langCode)
        return "ACTIVE LANGUAGE: Respond strictly in ${spec.label} (${spec.nativeName}, BCP-47: ${spec.code}), natural for both reading and voice speech, unless the user explicitly asks for a translation or another language."
    }

    private fun applyFoundationFences(rawReply: String): String {
        val extracted = SwiftFoundationFences.extractAndStrip(rawReply)
        extracted.memoryDirectives.forEach { m ->
            memoryManager?.remember(m.key, m.value, m.category)
        }
        extracted.holdDirectives.forEach { h ->
            SwiftHoldCoordinator.requestAgentHold("default", h.surface, h.reason)
        }
        extracted.handoffDirectives.forEach { f ->
            SwiftHubProtocol.enqueueHandoffApproval(
                HubActionRequest(
                    fromDeviceId = "local",
                    fromDeviceName = "SWIFT Assistant",
                    targetDeviceId = f.targetDevice,
                    action = "handoff_task",
                    arg = f.task
                )
            )
        }
        return extracted.visibleText.ifBlank { rawReply }
    }

    private fun buildToolSystemInstruction(queryHint: String? = null): String {
        val memoryBlock = memoryManager?.formatMemoriesForPrompt(queryHint = queryHint).orEmpty()
        val capBlock = context?.let { runCatching { SwiftDeviceCapabilities.buildAiCapabilityContextBlock(it) }.getOrNull() }.orEmpty()
        val langDirective = languageDirective()
        return buildString {
            appendLine(systemInstructions)
            if (langDirective.isNotBlank()) appendLine(langDirective)
            if (capBlock.isNotBlank()) {
                appendLine()
                appendLine(capBlock)
            }
            if (memoryBlock.isNotBlank()) {
                appendLine()
                appendLine(memoryBlock)
            }
        }.trim()
    }

    private fun buildToolConversationPrompt(cleanPrompt: String): String {
        val compactHistory = SwiftContextFitter.compactHistoryTurns(getConversationHistorySnapshot())
        val historyBlock = if (compactHistory.isNotBlank()) {
            "=== RECENT CONVERSATION CONTEXT ===\n$compactHistory\n===================================\n"
        } else ""
        return "${historyBlock}User: $cleanPrompt"
    }

    private fun buildCloudPrompt(cleanPrompt: String): String {
        val memoryBlock = memoryManager?.formatMemoriesForPrompt(queryHint = cleanPrompt) ?: ""
        val capBlock = context?.let { runCatching { SwiftDeviceCapabilities.buildAiCapabilityContextBlock(it) }.getOrNull() }.orEmpty()
        val compactHistory = SwiftContextFitter.compactHistoryTurns(getConversationHistorySnapshot())
        val historyBlock = if (compactHistory.isNotBlank()) {
            "=== RECENT CONVERSATION CONTEXT ===\n$compactHistory\n===================================\n"
        } else ""
        val langDirective = languageDirective()

        return "$systemInstructions\n$langDirective\n$capBlock\n\n$memoryBlock\n$historyBlock\nUser: $cleanPrompt"
    }

    private fun appendHistory(userPrompt: String, assistantReply: String) {
        synchronized(conversationHistory) {
            conversationHistory.add(Pair(userPrompt, assistantReply))
            while (conversationHistory.size > 10) {
                conversationHistory.removeAt(0)
            }
        }
    }

    private fun handleMemoryCommandIfApplicable(cleanPrompt: String): String? {
        val lower = cleanPrompt.lowercase(Locale.ROOT).trim()
        if (lower.startsWith("remember that ") || lower.startsWith("remember ") || lower.contains("remember this")) {
            val toRemember = cleanPrompt
                .replace(Regex("^(swift|swifty|hey swift|hey swifty)[,\\s]+", RegexOption.IGNORE_CASE), "")
                .replace(Regex("^(please\\s+)?remember(\\s+that)?\\s+", RegexOption.IGNORE_CASE), "")
                .trim()
            val category = if (toRemember.contains("prefer", ignoreCase = true) || toRemember.contains("like", ignoreCase = true)) "PREFERENCE" else "FACT"
            val key = if (toRemember.contains("design", ignoreCase = true)) "Design Style" else if (toRemember.contains("name", ignoreCase = true)) "User Name" else "Note"
            memoryManager?.remember(key, toRemember, category)
            return "Got it! I've saved that to my memory: \"$toRemember\"."
        }

        if (lower.contains("what do you remember") || lower.contains("recall memory") || lower.contains("my preferences")) {
            val memories = memoryManager?.memories?.value ?: emptyList()
            return if (memories.isNotEmpty()) {
                val sb = StringBuilder("Here is what I remember about you:\n")
                memories.forEach { mem -> sb.append("• ${mem.key}: ${mem.value}\n") }
                sb.toString().trim()
            } else {
                "I don't have any specific preferences saved yet. You can tell me: \"Remember that I prefer simple black-and-white designs\" anytime!"
            }
        }
        return null
    }

    /**
     * Strictly deterministic utilities (math, device time, device date) allowed even when cloud AI
     * returns an error, so queries like "1+1?" resolve cleanly without faking open-ended AI answers.
     */
    private fun evaluateDeterministicUtility(prompt: String): String? {
        val clean = prompt.trim()
            .replace(Regex("^(hey\\s+swifty|hey\\s+swift|hi\\s+swift|ok\\s+swift|okay\\s+swift|swifty|swift)[,\\s]+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\b(\\w+)\\s+\\1\\b", RegexOption.IGNORE_CASE), "$1")
            .trim(' ', '?', '!', '.')
        val lower = clean.lowercase(Locale.ROOT)

        evaluateSimpleMath(lower)?.let { return it }

        if (lower == "time" || lower.contains("what time") || lower.contains("what's the time") || lower.contains("current time")) {
            val formatted = java.text.SimpleDateFormat("h:mm a", Locale.getDefault()).format(java.util.Date())
            return "It's $formatted."
        }
        if (lower == "date" || lower.contains("what day") || lower.contains("what's the date") || lower.contains("today's date") || lower.contains("what is the date")) {
            val formatted = java.text.SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault()).format(java.util.Date())
            return "Today is $formatted."
        }
        return null
    }

    /**
     * Genuine local utilities allowed when offline: math solver, system time/date, creator info,
     * and offline casual greetings — never pretending to answer arbitrary open-ended knowledge offline.
     */
    private fun tryOfflineLocalCapability(prompt: String): String? {
        evaluateDeterministicUtility(prompt)?.let { return it }
        val clean = prompt.trim()
            .replace(Regex("^(hey\\s+swifty|hey\\s+swift|hi\\s+swift|ok\\s+swift|okay\\s+swift|swifty|swift)[,\\s]+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\b(\\w+)\\s+\\1\\b", RegexOption.IGNORE_CASE), "$1")
            .trim(' ', '?', '!', '.')
        val lower = clean.lowercase(Locale.ROOT)
        if (lower == "yo" || lower == "yoo" || lower == "sup" || lower == "hello" || lower == "hi" || lower == "hey") {
            return "Hey! You're offline right now, so I can still do math, check the time, save notes, or open apps."
        }
        return null
    }

    private data class ClassifiedFailure(
        val type: AiErrorType,
        val httpCode: Int?,
        val userMessage: String,
        val sanitizedReason: String
    )

    private fun classifyException(e: Throwable, engine: AiEngineProvider = AiEngineProvider.GEMINI): ClassifiedFailure {
        val activeProvider = (e as? OpenAiHttpException)?.provider
            ?: (e as? OpenAiKeyMissingException)?.provider
            ?: engine
        val cloudLabel = if (activeProvider == AiEngineProvider.GEMINI || activeProvider == AiEngineProvider.AUTO) {
            "Gemini AI"
        } else {
            activeProvider.label
        }
        val rawMsg = buildString {
            append(e.message.orEmpty())
            var c = e.cause
            var depth = 0
            while (c != null && depth < 4) {
                append(" | ").append(c.javaClass.simpleName).append(": ").append(c.message.orEmpty())
                c = c.cause
                depth++
            }
        }
        val lower = rawMsg.lowercase(Locale.ROOT)
        val directHttp = (e as? OpenAiHttpException)?.httpCode
        val extractedCode = directHttp ?: Regex("\\b(400|401|402|403|404|408|429|500|502|503|504)\\b")
            .find(rawMsg)?.groupValues?.get(1)?.toIntOrNull()
        val sanitized = SwiftAiDiagnostics.sanitizeForDisplay(rawMsg.ifBlank { e.javaClass.simpleName })

        if (e is OpenAiKeyMissingException) {
            return ClassifiedFailure(
                type = AiErrorType.INVALID_CONFIG,
                httpCode = 401,
                userMessage = "${activeProvider.label} API key is not configured yet. Tap Switch AI / Key below (Connect ChatGPT, Groq, OpenCode, Claude, OpenRouter, GLM, or Grok) to connect.",
                sanitizedReason = sanitized
            )
        }

        return when {
            extractedCode == 402 ||
                lower.contains("insufficient_quota") ||
                lower.contains("credit balance") ||
                lower.contains("billing") -> {
                ClassifiedFailure(
                    type = AiErrorType.QUOTA_EXCEEDED,
                    httpCode = extractedCode ?: 402,
                    userMessage = "$cloudLabel needs API credits or billing (HTTP ${extractedCode ?: 402}). Switch to a free/other provider like Groq, OpenCode Zen, OpenRouter, or GLM in AI Selection!",
                    sanitizedReason = sanitized
                )
            }

            e is InvalidAPIKeyException ||
                e is ServiceDisabledException ||
                e is APINotConfiguredException ||
                extractedCode == 401 ||
                extractedCode == 403 ||
                lower.contains("app check") ||
                lower.contains("appcheck") ||
                lower.contains("api key") ||
                lower.contains("invalid_api_key") ||
                lower.contains("permission_denied") ||
                lower.contains("unauthorized") -> {
                val usingGeminiByok = com.example.data.security.SwiftKeyConfigProvider.hasGeminiByokKey(secureStore)
                if ((activeProvider != AiEngineProvider.GEMINI && activeProvider != AiEngineProvider.AUTO) ||
                    usingGeminiByok ||
                    e is OpenAiHttpException ||
                    e is OpenAiKeyMissingException
                ) {
                    ClassifiedFailure(
                        type = AiErrorType.INVALID_CONFIG,
                        httpCode = extractedCode ?: 401,
                        userMessage = "$cloudLabel API key was rejected (HTTP ${extractedCode ?: 401}). Tap Switch AI / Key to enter a valid key or pick another AI provider.",
                        sanitizedReason = sanitized
                    )
                } else {
                    val diagSnapshot = SwiftAiDiagnostics.snapshot.value
                    val knownAppCheckDetail = if (diagSnapshot.appCheckAttestationVerified == false &&
                        diagSnapshot.appCheckAttestationDetail.isNotBlank()
                    ) {
                        diagSnapshot.appCheckAttestationDetail
                    } else null
                    val mergedReason = if (knownAppCheckDetail != null && !sanitized.contains(knownAppCheckDetail)) {
                        "$sanitized | $knownAppCheckDetail"
                    } else {
                        sanitized
                    }
                    val message = if (knownAppCheckDetail != null) {
                        "App Check verification failed (HTTP ${extractedCode ?: 401}): $knownAppCheckDetail Tap Switch AI / Key to use Groq, OpenCode, Claude, OpenRouter, GLM, or Grok — or check AI Connection Diagnostics."
                    } else {
                        "Gemini AI configuration or App Check verification failed (HTTP ${extractedCode ?: 401}). Tap Switch AI / Key to choose another AI or check AI Connection Diagnostics."
                    }
                    ClassifiedFailure(
                        type = AiErrorType.INVALID_CONFIG,
                        httpCode = extractedCode ?: 401,
                        userMessage = message,
                        sanitizedReason = mergedReason
                    )
                }
            }

            e is QuotaExceededException ||
                extractedCode == 429 ||
                lower.contains("quota") ||
                lower.contains("rate limit") ||
                lower.contains("resource_exhausted") -> {
                ClassifiedFailure(
                    type = AiErrorType.QUOTA_EXCEEDED,
                    httpCode = 429,
                    userMessage = "$cloudLabel rate limit or quota was exceeded (HTTP 429). Wait a moment, switch models, or pick another AI in Connected Accounts.",
                    sanitizedReason = sanitized
                )
            }

            extractedCode == 404 ||
                (lower.contains("model") && (lower.contains("not found") || lower.contains("not supported") || lower.contains("unsupported"))) -> {
                ClassifiedFailure(
                    type = AiErrorType.MODEL_UNAVAILABLE,
                    httpCode = 404,
                    userMessage = "The selected $cloudLabel model is unavailable or unsupported (HTTP 404). Switch models in AI Diagnostics and retry.",
                    sanitizedReason = sanitized
                )
            }

            e is RequestTimeoutException ||
                e is SocketTimeoutException ||
                extractedCode == 408 ||
                extractedCode == 504 ||
                lower.contains("timed out") ||
                lower.contains("timeout") -> {
                ClassifiedFailure(
                    type = AiErrorType.TIMEOUT,
                    httpCode = extractedCode ?: 504,
                    userMessage = "$cloudLabel timed out while connecting or streaming. Check signal strength and tap Retry.",
                    sanitizedReason = sanitized
                )
            }

            e is SerializationException ||
                e is AiResponseParsingException ||
                lower.contains("serializ") ||
                lower.contains("json") ||
                lower.contains("parse") -> {
                ClassifiedFailure(
                    type = AiErrorType.PARSING_ERROR,
                    httpCode = extractedCode,
                    userMessage = "Received a malformed response from $cloudLabel. Tap Retry to try again.",
                    sanitizedReason = sanitized
                )
            }

            e is ServerException ||
                e is ServiceConnectionHandshakeFailedException ||
                e is UnknownHostException ||
                e is ConnectException ||
                e is IOException ||
                (extractedCode != null && extractedCode >= 500) ||
                lower.contains("unavailable") ||
                lower.contains("connection reset") ||
                lower.contains("failed to connect") -> {
                val briefReason = sanitized
                    .lineSequence()
                    .firstOrNull()
                    ?.trim()
                    ?.take(120)
                    .orEmpty()
                val reasonSuffix = if (briefReason.isNotBlank()) " ($briefReason)" else ""
                ClassifiedFailure(
                    type = AiErrorType.SERVER_UNAVAILABLE,
                    httpCode = extractedCode ?: 503,
                    userMessage = "$cloudLabel service is temporarily unreachable$reasonSuffix. Tap Retry or Switch AI / Key.",
                    sanitizedReason = sanitized
                )
            }

            else -> {
                val safeFallback = if (e is FirebaseAIException) {
                    "Gemini AI error: ${SwiftAiDiagnostics.sanitizeForDisplay(e.localizedMessage ?: "Request failed")}. Tap Retry or Connect ChatGPT."
                } else {
                    "Couldn't complete your $cloudLabel request right now. Tap Retry to try again."
                }
                ClassifiedFailure(
                    type = AiErrorType.UNKNOWN,
                    httpCode = extractedCode,
                    userMessage = safeFallback,
                    sanitizedReason = sanitized
                )
            }
        }
    }

    /**
     * Local conversational & utility engine for unit-tested offline utilities (math, clock/date,
     * core science/trivia, greetings) without EVER emitting generic action-advertising fallback spam.
     */
    fun synthesizeLocalAssistantResponse(prompt: String, cloudError: String? = null): String {
        val clean = prompt.trim()
            .replace(Regex("^(hey\\s+swifty|hey\\s+swift|hi\\s+swift|ok\\s+swift|okay\\s+swift|swifty|swift)[,\\s]+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\b(\\w+)\\s+\\1\\b", RegexOption.IGNORE_CASE), "$1")
            .trim(' ', '?', '!', '.')

        val lower = clean.lowercase(Locale.ROOT)

        // 1. Math Evaluator
        evaluateSimpleMath(lower)?.let { return it }

        // 2. Real Device Time & Date
        if (lower == "time" || lower.contains("what time") || lower.contains("what's the time") || lower.contains("current time")) {
            val formatted = java.text.SimpleDateFormat("h:mm a", Locale.getDefault()).format(java.util.Date())
            return "It's $formatted."
        }
        if (lower == "date" || lower.contains("what day") || lower.contains("what's the date") || lower.contains("today's date") || lower.contains("what is the date")) {
            val formatted = java.text.SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault()).format(java.util.Date())
            return "Today is $formatted."
        }

        // 3. Geography & Capitals
        if (lower.contains("capital of japan")) return "The capital of Japan is Tokyo."
        if (lower.contains("capital of france")) return "The capital of France is Paris."
        if (lower.contains("capital of the united states") || lower.contains("capital of usa") || lower.contains("capital of us")) return "The capital of the United States is Washington, D.C."
        if (lower.contains("capital of the united kingdom") || lower.contains("capital of uk") || lower.contains("capital of england")) return "The capital of the United Kingdom is London."
        if (lower.contains("capital of germany")) return "The capital of Germany is Berlin."
        if (lower.contains("capital of the philippines")) return "The capital of the Philippines is Manila."
        if (lower.contains("capital of canada")) return "The capital of Canada is Ottawa."
        if (lower.contains("capital of australia")) return "The capital of Australia is Canberra."
        if (lower.contains("capital of italy")) return "The capital of Italy is Rome."
        if (lower.contains("capital of china")) return "The capital of China is Beijing."

        // 4. Science & Schoolwork
        if (lower.contains("photosynthesis")) {
            return "Photosynthesis is the biological process by which green plants, algae, and some bacteria use sunlight, carbon dioxide, and water to produce glucose (energy) and release oxygen into the atmosphere."
        }
        if (lower.contains("gravity")) {
            return "Gravity is the fundamental natural force that pulls objects with mass toward one another. On Earth, it pulls everything downward toward the planet's center, giving objects weight."
        }
        if (lower.contains("mitochondria")) {
            return "The mitochondrion is known as the powerhouse of the cell because it generates most of the chemical energy (ATP) needed for the cell's biochemical reactions."
        }
        if (lower.contains("speed of light")) {
            return "The speed of light in a vacuum is approximately 299,792 kilometers per second (about 186,282 miles per second)."
        }

        // 5. Questions About Apps & Games (DO NOT OPEN APPS)
        if (lower.contains("what is roblox") || lower.contains("what's roblox")) {
            return "Roblox is an online gaming platform and game creation system that allows users to design their own games and play millions of games created by other players worldwide."
        }
        if (lower.contains("is roblox fun")) {
            return "Roblox is very fun and popular! Because it hosts millions of games made by creators—ranging from adventures and roleplay to competitive minigames—there is always something exciting to play with friends."
        }
        if (lower.contains("how do i open tiktok") || lower.contains("how to open tiktok")) {
            return "To open TikTok, swipe up on your home screen to browse your apps and tap the TikTok icon, or you can simply tell me: \"Open TikTok\"!"
        }
        if (lower.contains("how do i record my screen") || lower.contains("how to record screen") || lower.contains("how do i record")) {
            return "To record your screen, swipe down from the top edge of your screen to open Quick Settings and tap 'Screen Recorder', or say 'SWIFT RECORD THIS' to launch recording!"
        }
        if (lower.contains("what is minecraft") || lower.contains("what's minecraft")) {
            return "Minecraft is a sandbox video game developed by Mojang where players explore a blocky, procedurally generated 3D world, extract raw materials, craft tools, and build structures."
        }

        // 6. Identity & Creator
        if (lower.contains("who are you") || lower.contains("who made you") || lower.contains("creator") || lower.contains("who created you")) {
            return "I am SWIFT, created by St3rLight, developed by Akalali Devs, and contributed by Bash Group. I'm your universal Android assistant."
        }
        if (lower.contains("what can you do")) {
            return "I can chat with you, answer questions, solve math, check the time, open any installed app, toggle your flashlight, save notes, and remember your preferences—hands-free whenever you say Swift."
        }

        // 7. Casual Chit-Chat, Slang & Greetings
        if (lower == "yo" || lower == "yoo" || lower == "yooo" || lower == "sup" || lower == "wassup" ||
            lower == "what's up" || lower == "whats up" || lower == "what up" || lower == "wyd"
        ) {
            return "Yo! What's up? I'm right here—what do you need?"
        }
        if (lower == "i'm bored" || lower == "im bored" || lower.startsWith("i'm bored") || lower.startsWith("im bored")) {
            return "We could play a game like Roblox or Minecraft, explore cool trivia, brainstorm video editing ideas, or just chat! What are you in the mood for?"
        }
        if (lower.contains("how are you") || lower.contains("how're you") || lower.contains("hru")) {
            return "I'm doing great and ready to assist you! What's on your mind today?"
        }
        if (lower.contains("tell me a joke") || lower == "joke") {
            return "Why don't scientists trust atoms? Because they make up everything!"
        }
        if (lower == "hello" || lower == "hi" || lower == "hey" || lower == "heyy" ||
            lower.startsWith("hello ") || lower.startsWith("hi ") || lower.startsWith("hey ")
        ) {
            return "Hey! How can I help you today?"
        }
        if (lower.contains("good morning")) return "Good morning! Hope you have a productive and great day ahead."
        if (lower.contains("good afternoon")) return "Good afternoon! What are we working on today?"
        if (lower.contains("good evening")) return "Good evening! How can I help?"
        if (lower.contains("good night")) return "Good night! Rest well and reach out whenever you need anything tomorrow."
        if (lower.contains("thank you") || lower.contains("thanks") || lower == "ty") {
            return "You're very welcome! Let me know if you need anything else."
        }

        // 8. Honest Failure-Specific Message (Never emits misleading action-list fallback)
        return if (!cloudError.isNullOrBlank()) {
            "Gemini AI failed: ${SwiftAiDiagnostics.sanitizeForDisplay(cloudError)}. Tap Retry to try again."
        } else {
            "You're offline right now, so Gemini AI couldn't answer \"$clean\". Reconnect and tap Retry."
        }
    }

    private fun evaluateSimpleMath(query: String): String? {
        val clean = query
            .replace("what is", "")
            .replace("what's", "")
            .replace("how much is", "")
            .replace("calculate", "")
            .replace("solve", "")
            .replace("equals", "")
            .replace("equal to", "")
            .replace("?", "")
            .trim()

        val mathPattern = Regex("^(-?[0-9]+(?:\\.[0-9]+)?)\\s*([+\\-*/x×÷]|plus|minus|times|multiplied by|divided by|over)\\s*(-?[0-9]+(?:\\.[0-9]+)?)$", RegexOption.IGNORE_CASE)
        val match = mathPattern.find(clean) ?: return null

        val a = match.groupValues[1].toDoubleOrNull() ?: return null
        val opStr = match.groupValues[2].lowercase(Locale.ROOT)
        val b = match.groupValues[3].toDoubleOrNull() ?: return null

        val result = when (opStr) {
            "+", "plus" -> a + b
            "-", "minus" -> a - b
            "*", "x", "×", "times", "multiplied by" -> a * b
            "/", "÷", "divided by", "over" -> if (b != 0.0) a / b else null
            else -> null
        } ?: return "Division by zero is undefined."

        val formattedResult = if (result == result.toLong().toDouble()) {
            result.toLong().toString()
        } else {
            "%.2f".format(result)
        }

        val formattedA = if (a == a.toLong().toDouble()) a.toLong().toString() else a.toString()
        val formattedB = if (b == b.toLong().toDouble()) b.toLong().toString() else b.toString()
        val symbol = when (opStr) {
            "+", "plus" -> "+"
            "-", "minus" -> "-"
            "*", "x", "×", "times", "multiplied by" -> "×"
            else -> "÷"
        }

        return "$formattedA $symbol $formattedB = $formattedResult!"
    }

    suspend fun analyzeImage(bitmap: Bitmap, prompt: String = "Explain what is in this image."): String =
        withContext(ioDispatcher) {
            if (!isDeviceOnline()) {
                return@withContext "You're offline right now. Connect to the internet to analyze images with AI."
            }
            val engine = activeEngine()
            val activeTransport = activeTransportFor(engine)
            val modelName = currentModelNameFor(engine)
            val startMs = System.currentTimeMillis()
            SwiftAiDiagnostics.recordRequestStart(modelName)
            try {
                withTimeout(overallRequestTimeoutMs) {
                    val inputContent = content {
                        image(bitmap)
                        text("$systemInstructions\n\nAnalyze this visual screen/image:\n$prompt")
                    }
                    val text = activeTransport.generateMultimodal(modelName, inputContent)
                    val duration = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    SwiftAiDiagnostics.recordSuccess(modelName, duration, 200)
                    text
                }
            } catch (e: TimeoutCancellationException) {
                val duration = System.currentTimeMillis() - startMs
                SwiftAiDiagnostics.recordFailure(
                    category = AiErrorType.TIMEOUT.label,
                    sanitizedMessage = "Image analysis timed out.",
                    durationMs = duration,
                    httpStatusCode = 504,
                    isTimeout = true
                )
                "Image analysis timed out. Tap Retry when your connection is ready."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val duration = System.currentTimeMillis() - startMs
                val classified = classifyException(e, engine)
                SwiftAiDiagnostics.recordFailure(
                    category = classified.type.label,
                    sanitizedMessage = classified.sanitizedReason,
                    durationMs = duration,
                    httpStatusCode = classified.httpCode,
                    isMisconfigured = classified.type == AiErrorType.INVALID_CONFIG
                )
                classified.userMessage
            }
        }

    fun sendMessageStream(prompt: String): Flow<String> = flow {
        if (!isDeviceOnline()) {
            emit("You're currently offline. Connect to Wi-Fi or mobile data to use cloud AI.")
            return@flow
        }
        val engine = activeEngine()
        val activeTransport = activeTransportFor(engine)
        val modelName = currentModelNameFor(engine)
        try {
            withTimeout(overallRequestTimeoutMs) {
                activeTransport.streamText(modelName, "$systemInstructions\n${languageDirective()}\n\nUser: $prompt").collect { chunk ->
                    emit(chunk)
                }
            }
        } catch (e: TimeoutCancellationException) {
            emit("AI request timed out. Tap Retry to try again.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(classifyException(e, engine).userMessage)
        }
    }.flowOn(ioDispatcher)

    suspend fun editContent(textToEdit: String, action: String): String {
        val prompt = when (action) {
            "Fix grammar" -> "Fix all grammar, punctuation, and phrasing issues while maintaining original meaning:\n$textToEdit"
            "Make shorter" -> "Make this text concise and punchy without losing key facts:\n$textToEdit"
            "Improve code" -> "Review, optimize, fix bugs, and improve this code snippet. Provide the clean improved code:\n$textToEdit"
            "Translate" -> "Translate this text into clear, fluent Spanish and French:\n$textToEdit"
            "Summarize" -> "Summarize the key takeaways into bullet points:\n$textToEdit"
            else -> "$action:\n$textToEdit"
        }
        return sendMessage(prompt)
    }
}
