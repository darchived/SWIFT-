package com.example.data.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class AiConnectionStatus(val label: String) {
    READY("Ready"),
    CONNECTING("Connecting..."),
    ONLINE("Connected"),
    OFFLINE("Offline"),
    RATE_LIMITED("Quota / Rate Limited"),
    MISCONFIGURED("Config / Auth Error"),
    ERROR("Connection Error")
}

enum class AiConfigStatus(val label: String) {
    VALID("Valid (Firebase + App Check)"),
    FALLBACK_DEBUG("Valid (Debug Fallback)"),
    INVALID_MISSING_FIREBASE("Invalid (Firebase Not Initialized)"),
    INVALID_MISSING_APPCHECK("Invalid (Missing App Check Config)"),
    UNKNOWN("Checking...")
}

data class AiDiagnosticsSnapshot(
    val connectionStatus: AiConnectionStatus = AiConnectionStatus.READY,
    val selectedModel: String = SwiftAiDiagnostics.DEFAULT_MODEL,
    val apiConfigStatus: AiConfigStatus = AiConfigStatus.UNKNOWN,
    val apiConfigDetail: String = "Inspecting configuration...",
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
)

/**
 * Thread-safe diagnostics state store for Gemini AI connection health.
 * Never stores or exposes API keys, debug tokens, or private user prompt text.
 */
object SwiftAiDiagnostics {

    const val DEFAULT_MODEL = "gemini-3.8-flash"
    const val FAST_FALLBACK_MODEL = "gemini-3.5-flash-lite"
    val SUPPORTED_MODELS = listOf(DEFAULT_MODEL, FAST_FALLBACK_MODEL)

    private val _snapshot = MutableStateFlow(AiDiagnosticsSnapshot())
    val snapshot: StateFlow<AiDiagnosticsSnapshot> = _snapshot.asStateFlow()

    fun setSelectedModel(modelName: String) {
        if (modelName.isBlank()) return
        _snapshot.update { it.copy(selectedModel = modelName.trim()) }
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
        _snapshot.update {
            it.copy(
                apiConfigStatus = status,
                apiConfigDetail = sanitizeForDisplay(detail)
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
     * Redacts API keys, Bearer/JWT tokens, and query secret params before storing/logging/rendering.
     */
    fun sanitizeForDisplay(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw
            .replace(Regex("AIza[0-9A-Za-z\\-_]{16,}"), "[REDACTED_KEY]")
            .replace(Regex("(?i)(key|token|secret|authorization)[=:]\\s*[^\\s&\"']+"), "$1=[REDACTED]")
            .replace(Regex("Bearer\\s+[A-Za-z0-9\\-._~+/]+=*", RegexOption.IGNORE_CASE), "Bearer [REDACTED]")
            .replace(Regex("eyJ[A-Za-z0-9\\-_]+\\.[A-Za-z0-9\\-_]+\\.[A-Za-z0-9\\-_]+"), "[REDACTED_JWT]")
            .take(220)
    }

    fun resetForTesting() {
        _snapshot.value = AiDiagnosticsSnapshot()
    }
}
