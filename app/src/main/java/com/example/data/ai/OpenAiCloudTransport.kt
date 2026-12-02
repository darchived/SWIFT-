package com.example.data.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import com.example.data.security.SwiftKeyConfigProvider
import com.example.data.security.SwiftSecureStore
import com.example.data.tools.DeviceToolCallOutcome
import com.example.data.tools.SwiftAiToolBridge
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.TextPart
import com.google.firebase.ai.type.Tool
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

class OpenAiHttpException(
    val httpCode: Int,
    message: String,
    val provider: AiEngineProvider = AiEngineProvider.OPENAI
) : IOException(message)

class OpenAiKeyMissingException(
    val provider: AiEngineProvider = AiEngineProvider.OPENAI,
    message: String = "${provider.label} API key is not configured. Open Connected Accounts or choose an AI model to enter its API key."
) : IllegalStateException(message)

/**
 * Multi-provider OpenAI-compatible Chat Completions transport.
 * Powers ChatGPT (OpenAI), Groq, Grok (xAI), OpenCode Zen, OpenRouter, GLM (Zhipu),
 * and any Custom OpenAI-compatible router URL with real SSE streaming and image analysis.
 */
class OpenAiCloudTransport(
    private val context: Context?,
    private val apiKeyProvider: (() -> String)? = null,
    private val baseUrl: String = "https://api.openai.com/v1",
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(55, TimeUnit.SECONDS)
        .build(),
    private val engineProvider: () -> AiEngineProvider = { AiEngineProvider.OPENAI }
) : AiCloudTransport {

    private val secureStore by lazy {
        context?.let { SwiftSecureStore(it) }
    }

    private fun resolveProvider(): AiEngineProvider = engineProvider()

    private fun resolveBaseUrl(provider: AiEngineProvider): String {
        if (baseUrl != "https://api.openai.com/v1") return baseUrl.trimEnd('/')
        return when (provider) {
            AiEngineProvider.CUSTOM -> SwiftKeyConfigProvider.getCustomEndpointUrl(secureStore)
                .ifBlank { provider.baseUrl }
                .trimEnd('/')
            else -> provider.baseUrl.ifBlank { "https://api.openai.com/v1" }.trimEnd('/')
        }
    }

    private fun resolveApiKey(provider: AiEngineProvider): String {
        if (apiKeyProvider != null) {
            return apiKeyProvider.invoke().trim()
        }
        return SwiftKeyConfigProvider.getProviderApiKey(secureStore, provider.id)
    }

    private fun resolveModel(provider: AiEngineProvider, requestedModel: String): String {
        val discovered = SwiftKeyConfigProvider.getDiscoveredModelsForProvider(secureStore, provider.id)
            .ifEmpty { SwiftAiDiagnostics.snapshot.value.discoveredModelsByProvider[provider.id].orEmpty() }
        val allowed = (discovered + provider.curatedModels).distinct()

        val cleanRequested = requestedModel.trim()
        if (cleanRequested.isNotBlank()) {
            // When using Google AI Studio OpenAI-compat endpoint, map Firebase-only gemini-3.* IDs if needed
            if (provider == AiEngineProvider.GEMINI && cleanRequested.startsWith("gemini-3.") && cleanRequested !in discovered) {
                val liveGemini = discovered.firstOrNull { it.startsWith("gemini-") } ?: "gemini-2.5-flash"
                return liveGemini
            }
            if (provider == AiEngineProvider.CUSTOM ||
                provider == AiEngineProvider.OPENROUTER ||
                provider == AiEngineProvider.OPENCODE ||
                provider == AiEngineProvider.TOGETHER ||
                cleanRequested.contains("/") ||
                cleanRequested in allowed
            ) {
                return cleanRequested
            }
        }
        val savedCustom = if (provider == AiEngineProvider.CUSTOM) {
            SwiftKeyConfigProvider.getCustomModelId(secureStore)
        } else {
            SwiftKeyConfigProvider.getPreferredModelForProvider(secureStore, provider.id)
        }
        if (savedCustom.isNotBlank() && (savedCustom in allowed || savedCustom.contains("/"))) {
            return savedCustom
        }
        return discovered.firstOrNull() ?: provider.defaultModel
    }

    private fun validateEndpointSecurity(provider: AiEngineProvider, effectiveBase: String) {
        if (effectiveBase.isBlank()) {
            throw OpenAiKeyMissingException(
                provider = provider,
                message = "Custom router URL is empty. Enter your https:// endpoint URL in AI Provider Setup."
            )
        }
        if (!com.example.data.security.SwiftRuntimeIntegrity.isAllowedAiEndpointUrl(effectiveBase)) {
            throw OpenAiHttpException(
                httpCode = 400,
                message = "Blocked insecure endpoint ($effectiveBase). Only HTTPS endpoints are allowed.",
                provider = provider
            )
        }
    }

    private fun attachCommonHeaders(builder: Request.Builder, provider: AiEngineProvider, apiKey: String): Request.Builder {
        if (apiKey.isNotBlank()) {
            builder.header("Authorization", "Bearer $apiKey")
        }
        builder.header("User-Agent", "SWIFT-Android/2.19")
        if (provider == AiEngineProvider.OPENROUTER) {
            builder.header("HTTP-Referer", "https://swift-assistant.app")
            builder.header("X-Title", "SWIFT Assistant")
        }
        return builder
    }

    override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
        val provider = resolveProvider()
        val apiKey = resolveApiKey(provider)
        val effectiveBase = resolveBaseUrl(provider)
        if (apiKey.isBlank() && provider != AiEngineProvider.CUSTOM) {
            throw OpenAiKeyMissingException(provider = provider)
        }
        validateEndpointSecurity(provider, effectiveBase)
        val model = resolveModel(provider, modelName)
        val bodyJson = JSONObject().apply {
            put("model", model)
            put("stream", true)
            put(
                "messages",
                JSONArray().apply {
                    put(
                        JSONObject().apply {
                            put("role", "user")
                            put("content", prompt)
                        }
                    )
                }
            )
        }
        val reqBuilder = Request.Builder()
            .url("$effectiveBase/chat/completions")
            .header("Accept", "text/event-stream")
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        attachCommonHeaders(reqBuilder, provider, apiKey)

        val call = httpClient.newCall(reqBuilder.build())
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errText = response.body?.string().orEmpty()
                    throw OpenAiHttpException(
                        httpCode = response.code,
                        message = extractErrorMessage(provider, response.code, errText),
                        provider = provider
                    )
                }
                val contentType = response.header("Content-Type").orEmpty()
                val source = response.body?.source()
                    ?: throw AiResponseParsingException("${provider.label} stream returned an empty response body.")
                if (contentType.contains("application/json", ignoreCase = true) &&
                    !contentType.contains("event-stream", ignoreCase = true)
                ) {
                    val raw = source.readUtf8()
                    emit(extractNonStreamCompletion(provider, raw))
                    return@use
                }
                while (!source.exhausted()) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isBlank()) continue
                    if (data == "[DONE]") break
                    throwIfSsePayloadHasError(provider, data)
                    val delta = parseSseDelta(data)
                    if (!delta.isNullOrEmpty()) {
                        emit(delta)
                    }
                }
            }
        } catch (e: CancellationException) {
            call.cancel()
            throw e
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun generateText(modelName: String, prompt: String): String = withContext(Dispatchers.IO) {
        val provider = resolveProvider()
        val apiKey = resolveApiKey(provider)
        val effectiveBase = resolveBaseUrl(provider)
        if (apiKey.isBlank() && provider != AiEngineProvider.CUSTOM) {
            throw OpenAiKeyMissingException(provider = provider)
        }
        validateEndpointSecurity(provider, effectiveBase)
        val model = resolveModel(provider, modelName)
        val bodyJson = JSONObject().apply {
            put("model", model)
            put("stream", false)
            put(
                "messages",
                JSONArray().apply {
                    put(
                        JSONObject().apply {
                            put("role", "user")
                            put("content", prompt)
                        }
                    )
                }
            )
        }
        executeChatCompletion(provider, effectiveBase, apiKey, bodyJson)
    }

    override suspend fun generateWithDeviceTools(
        modelName: String,
        systemInstructionText: String,
        conversationPrompt: String,
        tools: List<Tool>,
        toolExecutor: suspend (FunctionCallPart) -> DeviceToolCallOutcome
    ): ToolCapableCloudResult? = withContext(Dispatchers.IO) {
        val provider = resolveProvider()
        val apiKey = resolveApiKey(provider)
        val effectiveBase = resolveBaseUrl(provider)
        if (apiKey.isBlank() && provider != AiEngineProvider.CUSTOM) {
            throw OpenAiKeyMissingException(provider = provider)
        }
        validateEndpointSecurity(provider, effectiveBase)
        val model = resolveModel(provider, modelName)

        val openAiTools = JSONArray().apply {
            com.example.data.tools.SwiftAiToolBridge.allToolSpecs().forEach { spec ->
                val props = JSONObject()
                val reqList = JSONArray()
                spec.parameters.forEach { param ->
                    props.put(
                        param.name,
                        JSONObject().apply {
                            put("type", param.jsonType)
                            put("description", param.description)
                            if (param.enumValues.isNotEmpty()) {
                                put("enum", JSONArray(param.enumValues))
                            }
                        }
                    )
                    if (param.required) {
                        reqList.put(param.name)
                    }
                }
                put(
                    JSONObject().apply {
                        put("type", "function")
                        put(
                            "function",
                            JSONObject().apply {
                                put("name", spec.name)
                                put("description", spec.description)
                                put(
                                    "parameters",
                                    JSONObject().apply {
                                        put("type", "object")
                                        put("properties", props)
                                        if (reqList.length() > 0) put("required", reqList)
                                    }
                                )
                            }
                        )
                    }
                )
            }
        }

        val messages = JSONArray().apply {
            put(JSONObject().apply { put("role", "system"); put("content", systemInstructionText) })
            put(JSONObject().apply { put("role", "user"); put("content", conversationPrompt) })
        }

        val producedImages = mutableListOf<com.example.data.model.ChatImageItem>()
        val executedTools = mutableListOf<String>()

        repeat(4) { round ->
            val bodyJson = JSONObject().apply {
                put("model", model)
                put("stream", false)
                put("messages", messages)
                put("tools", openAiTools)
            }
            val raw = try {
                executeRawChatCompletion(provider, effectiveBase, apiKey, bodyJson)
            } catch (httpErr: OpenAiHttpException) {
                // If endpoint/model rejects tool schema on first round (400/422), fall back cleanly to normal chat stream
                if (round == 0 && (httpErr.httpCode == 400 || httpErr.httpCode == 422)) {
                    return@withContext null
                }
                throw httpErr
            }
            val json = JSONObject(raw)
            val errObj = json.optJSONObject("error")
            if (errObj != null) {
                val code = errObj.optInt("code", 400).let { if (it in 400..599) it else 400 }
                throw OpenAiHttpException(code, "HTTP $code (${provider.label}): ${errObj.optString("message")}", provider)
            }
            val msgObj = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                ?: return@withContext null
            val toolCalls = msgObj.optJSONArray("tool_calls")
            if (toolCalls == null || toolCalls.length() == 0) {
                val text = extractContentFieldText(msgObj).trim()
                if (text.isBlank()) return@withContext null
                return@withContext ToolCapableCloudResult(
                    text = text,
                    producedImages = producedImages,
                    executedTools = executedTools
                )
            }

            messages.put(msgObj)
            for (i in 0 until toolCalls.length()) {
                val callObj = toolCalls.optJSONObject(i) ?: continue
                val callId = callObj.optString("id", "call_$i")
                val fn = callObj.optJSONObject("function") ?: continue
                val fnName = fn.optString("name")
                val rawArgStr = fn.optString("arguments", "{}").ifBlank { "{}" }
                val argMap: Map<String, JsonElement> = try {
                    Json.parseToJsonElement(rawArgStr).jsonObject
                } catch (_: Exception) {
                    emptyMap()
                }
                val outcome = toolExecutor(FunctionCallPart(name = fnName, args = argMap, id = callId))
                executedTools.add(fnName)
                outcome.producedImage?.let { producedImages.add(it) }
                messages.put(
                    JSONObject().apply {
                        put("role", "tool")
                        put("tool_call_id", callId)
                        put("name", fnName)
                        put("content", outcome.responseJson.toString())
                    }
                )
            }
        }

        null
    }

    override suspend fun generateMultimodal(modelName: String, inputContent: Content): String =
        withContext(Dispatchers.IO) {
            val provider = resolveProvider()
            val apiKey = resolveApiKey(provider)
            val effectiveBase = resolveBaseUrl(provider)
            if (apiKey.isBlank() && provider != AiEngineProvider.CUSTOM) {
                throw OpenAiKeyMissingException(provider = provider)
            }
            validateEndpointSecurity(provider, effectiveBase)
            val model = resolveModel(provider, modelName)
            val contentArray = JSONArray()
            inputContent.parts.forEach { part ->
                when (part) {
                    is TextPart -> {
                        if (part.text.isNotBlank()) {
                            contentArray.put(
                                JSONObject().apply {
                                    put("type", "text")
                                    put("text", part.text)
                                }
                            )
                        }
                    }
                    is ImagePart -> {
                        val b64 = bitmapToBase64Jpeg(part.image)
                        contentArray.put(
                            JSONObject().apply {
                                put("type", "image_url")
                                put(
                                    "image_url",
                                    JSONObject().apply {
                                        put("url", "data:image/jpeg;base64,$b64")
                                    }
                                )
                            }
                        )
                    }
                }
            }
            if (contentArray.length() == 0) {
                throw IllegalArgumentException("Multimodal request contained no valid text or image parts.")
            }
            val bodyJson = JSONObject().apply {
                put("model", model)
                put("stream", false)
                put(
                    "messages",
                    JSONArray().apply {
                        put(
                            JSONObject().apply {
                                put("role", "user")
                                put("content", contentArray)
                            }
                        )
                    }
                )
            }
            executeChatCompletion(provider, effectiveBase, apiKey, bodyJson)
        }

    private fun executeChatCompletion(
        provider: AiEngineProvider,
        effectiveBase: String,
        apiKey: String,
        bodyJson: JSONObject
    ): String {
        val raw = executeRawChatCompletion(provider, effectiveBase, apiKey, bodyJson)
        return extractNonStreamCompletion(provider, raw)
    }

    private fun executeRawChatCompletion(
        provider: AiEngineProvider,
        effectiveBase: String,
        apiKey: String,
        bodyJson: JSONObject
    ): String {
        val reqBuilder = Request.Builder()
            .url("$effectiveBase/chat/completions")
            .header("Accept", "application/json")
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        attachCommonHeaders(reqBuilder, provider, apiKey)

        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw OpenAiHttpException(
                    httpCode = response.code,
                    message = extractErrorMessage(provider, response.code, raw),
                    provider = provider
                )
            }
            return raw
        }
    }

    private fun extractContentFieldText(container: JSONObject?): String {
        if (container == null || !container.has("content") || container.isNull("content")) return ""
        val rawContent = container.opt("content") ?: return ""
        return when (rawContent) {
            is String -> rawContent
            is JSONArray -> buildString {
                for (i in 0 until rawContent.length()) {
                    val part = rawContent.opt(i)
                    when (part) {
                        is JSONObject -> append(part.optString("text").ifBlank { part.optString("content") })
                        is String -> append(part)
                    }
                }
            }
            else -> container.optString("content", "")
        }
    }

    private fun throwIfSsePayloadHasError(provider: AiEngineProvider, jsonPayload: String) {
        val obj = try {
            JSONObject(jsonPayload)
        } catch (_: Exception) {
            return
        }
        val errObj = obj.optJSONObject("error") ?: return
        val code = errObj.optInt("code", 400).let { if (it in 400..599) it else 400 }
        val msg = errObj.optString("message").ifBlank { errObj.toString() }
        throw OpenAiHttpException(
            httpCode = code,
            message = "HTTP $code (${provider.label}): $msg",
            provider = provider
        )
    }

    private fun extractNonStreamCompletion(provider: AiEngineProvider, raw: String): String {
        val json = try {
            JSONObject(raw)
        } catch (e: Exception) {
            throw AiResponseParsingException("Malformed JSON from ${provider.label} API.", e)
        }
        val errObj = json.optJSONObject("error")
        if (errObj != null) {
            val code = errObj.optInt("code", 400).let { if (it in 400..599) it else 400 }
            val msg = errObj.optString("message").ifBlank { errObj.toString() }
            throw OpenAiHttpException(httpCode = code, message = "HTTP $code (${provider.label}): $msg", provider = provider)
        }
        val msg = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
        val text = extractContentFieldText(msg).trim()
        if (text.isBlank()) {
            throw AiResponseParsingException("${provider.label} returned an empty response payload.")
        }
        return text
    }

    private fun parseSseDelta(jsonPayload: String): String? {
        return try {
            val obj = JSONObject(jsonPayload)
            val choices = obj.optJSONArray("choices") ?: return null
            if (choices.length() == 0) return null
            val firstChoice = choices.optJSONObject(0) ?: return null
            val deltaText = extractContentFieldText(firstChoice.optJSONObject("delta"))
            if (deltaText.isNotEmpty()) return deltaText
            val msgText = extractContentFieldText(firstChoice.optJSONObject("message"))
            if (msgText.isNotEmpty()) return msgText
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun extractErrorMessage(provider: AiEngineProvider, httpCode: Int, rawBody: String): String {
        val parsed = try {
            val root = JSONObject(rawBody)
            root.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: root.optString("message").takeIf { it.isNotBlank() }
                ?: ""
        } catch (_: Exception) {
            ""
        }
        return if (parsed.isNotBlank()) {
            "HTTP $httpCode (${provider.label}): $parsed"
        } else {
            "HTTP $httpCode from ${provider.label} API"
        }
    }

    private fun bitmapToBase64Jpeg(bitmap: Bitmap): String {
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, baos)
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }
}
