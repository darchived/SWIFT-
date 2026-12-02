package com.example.data.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import com.example.data.security.SwiftKeyConfigProvider
import com.example.data.security.SwiftSecureStore
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.TextPart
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
import java.util.concurrent.TimeUnit

/**
 * Native Anthropic Claude Messages API transport (https://api.anthropic.com/v1/messages)
 * with x-api-key auth, SSE content_block_delta streaming, and Base64 vision analysis.
 */
class AnthropicClaudeTransport(
    private val context: Context?,
    private val apiKeyProvider: (() -> String)? = null,
    private val baseUrl: String = "https://api.anthropic.com/v1",
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(55, TimeUnit.SECONDS)
        .build()
) : AiCloudTransport {

    private val secureStore by lazy {
        context?.let { SwiftSecureStore(it) }
    }

    private fun resolveApiKey(): String {
        val custom = apiKeyProvider?.invoke().orEmpty().trim()
        if (custom.isNotBlank()) return custom
        return SwiftKeyConfigProvider.getProviderApiKey(secureStore, AiEngineProvider.CLAUDE.id)
    }

    private fun resolveModel(requestedModel: String): String {
        return requestedModel.trim().ifBlank { AiEngineProvider.CLAUDE.defaultModel }
    }

    override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
        val apiKey = resolveApiKey()
        if (apiKey.isBlank()) {
            throw OpenAiKeyMissingException(provider = AiEngineProvider.CLAUDE)
        }
        val model = resolveModel(modelName)
        val bodyJson = JSONObject().apply {
            put("model", model)
            put("max_tokens", 2048)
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
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/messages")
            .header("x-api-key", apiKey)
            .header("anthropic-version", "2023-06-01")
            .header("User-Agent", "SWIFT-Android/2.19")
            .header("Accept", "text/event-stream")
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val call = httpClient.newCall(request)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errText = response.body?.string().orEmpty()
                    throw OpenAiHttpException(
                        httpCode = response.code,
                        message = extractClaudeError(response.code, errText),
                        provider = AiEngineProvider.CLAUDE
                    )
                }
                val source = response.body?.source()
                    ?: throw AiResponseParsingException("Claude stream returned an empty response body.")
                while (!source.exhausted()) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isBlank()) continue
                    val delta = parseClaudeDelta(data)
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
        val apiKey = resolveApiKey()
        if (apiKey.isBlank()) {
            throw OpenAiKeyMissingException(provider = AiEngineProvider.CLAUDE)
        }
        val bodyJson = JSONObject().apply {
            put("model", resolveModel(modelName))
            put("max_tokens", 1024)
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
        executeUnary(apiKey, bodyJson)
    }

    override suspend fun generateMultimodal(modelName: String, inputContent: Content): String =
        withContext(Dispatchers.IO) {
            val apiKey = resolveApiKey()
            if (apiKey.isBlank()) {
                throw OpenAiKeyMissingException(provider = AiEngineProvider.CLAUDE)
            }
            val contentArray = JSONArray()
            inputContent.parts.forEach { part ->
                when (part) {
                    is ImagePart -> {
                        val b64 = bitmapToBase64Jpeg(part.image)
                        contentArray.put(
                            JSONObject().apply {
                                put("type", "image")
                                put(
                                    "source",
                                    JSONObject().apply {
                                        put("type", "base64")
                                        put("media_type", "image/jpeg")
                                        put("data", b64)
                                    }
                                )
                            }
                        )
                    }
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
                }
            }
            if (contentArray.length() == 0) {
                throw IllegalArgumentException("Claude image request contained no text or image content.")
            }
            val bodyJson = JSONObject().apply {
                put("model", resolveModel(modelName))
                put("max_tokens", 1500)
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
            executeUnary(apiKey, bodyJson)
        }

    private fun executeUnary(apiKey: String, bodyJson: JSONObject): String {
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/messages")
            .header("x-api-key", apiKey)
            .header("anthropic-version", "2023-06-01")
            .header("User-Agent", "SWIFT-Android/2.19")
            .header("Accept", "application/json")
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        httpClient.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw OpenAiHttpException(
                    httpCode = response.code,
                    message = extractClaudeError(response.code, raw),
                    provider = AiEngineProvider.CLAUDE
                )
            }
            val json = try {
                JSONObject(raw)
            } catch (e: Exception) {
                throw AiResponseParsingException("Malformed JSON from Claude API.", e)
            }
            val blocks = json.optJSONArray("content")
            val text = buildString {
                if (blocks != null) {
                    for (i in 0 until blocks.length()) {
                        val b = blocks.optJSONObject(i) ?: continue
                        if (b.optString("type") == "text") {
                            append(b.optString("text"))
                        }
                    }
                }
            }.trim()
            if (text.isBlank()) {
                throw AiResponseParsingException("Claude returned an empty response payload.")
            }
            return text
        }
    }

    private fun parseClaudeDelta(jsonPayload: String): String? {
        return try {
            val obj = JSONObject(jsonPayload)
            when (obj.optString("type")) {
                "content_block_delta" -> obj.optJSONObject("delta")?.optString("text")?.takeIf { it.isNotEmpty() }
                "error" -> {
                    val msg = obj.optJSONObject("error")?.optString("message").orEmpty()
                    throw OpenAiHttpException(400, "Claude stream error: $msg", AiEngineProvider.CLAUDE)
                }
                else -> null
            }
        } catch (e: OpenAiHttpException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun extractClaudeError(httpCode: Int, rawBody: String): String {
        val parsed = try {
            JSONObject(rawBody).optJSONObject("error")?.optString("message").orEmpty()
        } catch (_: Exception) {
            ""
        }
        return if (parsed.isNotBlank()) {
            "HTTP $httpCode (Claude): $parsed"
        } else {
            "HTTP $httpCode from Anthropic Claude API"
        }
    }

    private fun bitmapToBase64Jpeg(bitmap: Bitmap): String {
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, baos)
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }
}
