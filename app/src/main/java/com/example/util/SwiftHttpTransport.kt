package com.example.util

import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

data class SwiftHttpResponse(
    val code: Int,
    val body: String,
    val bytes: ByteArray = ByteArray(0),
    val isNetworkError: Boolean = false,
    val errorMessage: String? = null
) {
    val isSuccessful: Boolean get() = !isNetworkError && code in 200..299
    val isRateLimited: Boolean get() = code == 429
    val isUnauthorized: Boolean get() = code == 401
}

interface SwiftHttpTransport {
    suspend fun execute(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        bodyBytes: ByteArray? = null,
        contentType: String = "application/json"
    ): SwiftHttpResponse
}

class OkHttpSwiftTransport(
    private val client: OkHttpClient = defaultClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : SwiftHttpTransport {

    companion object {
        private const val TAG = "SwiftHttpTransport"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()

        fun formatIsoTimestamp(epochMs: Long): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            return fmt.format(Date(epochMs))
        }
    }

    override suspend fun execute(
        method: String,
        url: String,
        headers: Map<String, String>,
        bodyBytes: ByteArray?,
        contentType: String
    ): SwiftHttpResponse = withContext(ioDispatcher) {
        try {
            val upperMethod = method.uppercase()
            val reqBody = when {
                upperMethod == "GET" || upperMethod == "DELETE" || upperMethod == "HEAD" -> {
                    if (bodyBytes != null && upperMethod == "DELETE") {
                        bodyBytes.toRequestBody(contentType.toMediaType())
                    } else null
                }
                else -> (bodyBytes ?: ByteArray(0)).toRequestBody(contentType.toMediaType())
            }
            val builder = Request.Builder().url(url).method(upperMethod, reqBody)
            headers.forEach { (k, v) -> builder.header(k, v) }
            client.newCall(builder.build()).execute().use { response ->
                val rawBytes = response.body?.bytes() ?: ByteArray(0)
                val bodyStr = try {
                    rawBytes.toString(Charsets.UTF_8)
                } catch (_: Exception) {
                    ""
                }
                SwiftHttpResponse(
                    code = response.code,
                    body = bodyStr,
                    bytes = rawBytes,
                    isNetworkError = false,
                    errorMessage = if (response.isSuccessful) null else bodyStr
                )
            }
        } catch (e: IOException) {
            Log.w(TAG, "Network IO failure for $method request: ${e.javaClass.simpleName}")
            SwiftHttpResponse(
                code = -1,
                body = "",
                isNetworkError = true,
                errorMessage = e.message ?: "Network connection unavailable"
            )
        } catch (e: Exception) {
            Log.w(TAG, "HTTP transport failure for $method request: ${e.javaClass.simpleName}")
            SwiftHttpResponse(
                code = -1,
                body = "",
                isNetworkError = true,
                errorMessage = e.message ?: "Unexpected transport error"
            )
        }
    }
}
