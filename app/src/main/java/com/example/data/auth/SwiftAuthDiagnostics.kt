package com.example.data.auth

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed class BackendHealthState {
    data object Checking : BackendHealthState()
    data class Ready(val host: String) : BackendHealthState()
    data class Unreachable(val message: String, val httpCode: Int = -1) : BackendHealthState()
    data class Misconfigured(val message: String) : BackendHealthState()
}

enum class AuthDiagStage(val label: String) {
    INIT("Firebase Init"),
    HEALTH_CHECK("Firestore Health"),
    USERNAME_CHECK("Username Availability"),
    GOOGLE_CREDENTIAL("Google CredentialManager"),
    FIREBASE_AUTH("Firebase Auth"),
    PROFILE_CREATE("Create Firestore Profile"),
    PROFILE_FETCH("Fetch Firestore Profile"),
    SESSION_RESTORE("Session Restore"),
    LOGOUT("Sign Out"),
    ACCOUNT_DELETE("Account Deletion")
}

data class AuthDiagnosticEvent(
    val timestampMs: Long,
    val stage: AuthDiagStage,
    val success: Boolean,
    val errorCategory: String? = null,
    val errorCode: String? = null,
    val detail: String
)

data class AuthDiagnosticsSnapshot(
    val backendConfigured: Boolean = false,
    val firebaseProjectId: String = "",
    val firestoreDatabaseId: String = "",
    val appCheckSummary: String = "",
    val googleWebClientConfigured: Boolean = false,
    val healthState: BackendHealthState = BackendHealthState.Checking,
    val lastStage: AuthDiagStage? = null,
    val lastErrorCategory: String? = null,
    val lastErrorSummary: String? = null,
    val recentEvents: List<AuthDiagnosticEvent> = emptyList()
)

/**
 * Developer-focused authentication and Firebase diagnostics recorder.
 * Strictly redacts JWTs, API keys, passwords, ID tokens, and authorization secrets.
 */
object SwiftAuthDiagnostics {
    private const val TAG = "SwiftAuthDiag"
    private const val MAX_EVENTS = 25

    private val _snapshot = MutableStateFlow(AuthDiagnosticsSnapshot())
    val snapshot: StateFlow<AuthDiagnosticsSnapshot> = _snapshot.asStateFlow()

    private val lock = Any()

    fun updateInitState(
        configured: Boolean,
        projectId: String,
        firestoreDatabaseId: String,
        appCheckSummary: String,
        hasGoogleWebClientId: Boolean
    ) {
        synchronized(lock) {
            _snapshot.value = _snapshot.value.copy(
                backendConfigured = configured,
                firebaseProjectId = projectId,
                firestoreDatabaseId = firestoreDatabaseId,
                appCheckSummary = appCheckSummary,
                googleWebClientConfigured = hasGoogleWebClientId,
                healthState = if (configured) _snapshot.value.healthState else BackendHealthState.Misconfigured(
                    "Firebase configuration is missing in this build."
                )
            )
        }
    }

    fun updateHealth(state: BackendHealthState) {
        synchronized(lock) {
            _snapshot.value = _snapshot.value.copy(healthState = state)
        }
    }

    fun record(
        stage: AuthDiagStage,
        success: Boolean,
        httpCode: Int? = null,
        errorCategory: String? = null,
        errorCode: String? = null,
        detail: String
    ) {
        val cleanDetail = redactSecrets(detail).take(240)
        val cleanCategory = errorCategory?.let { redactSecrets(it).take(48) }
        val cleanErrorCode = errorCode?.let { redactSecrets(it).take(48) }

        val event = AuthDiagnosticEvent(
            timestampMs = System.currentTimeMillis(),
            stage = stage,
            success = success,
            errorCategory = cleanCategory,
            errorCode = cleanErrorCode,
            detail = cleanDetail
        )

        synchronized(lock) {
            val prev = _snapshot.value
            val updatedEvents = (prev.recentEvents + event).takeLast(MAX_EVENTS)
            _snapshot.value = prev.copy(
                lastStage = stage,
                lastErrorCategory = if (success) prev.lastErrorCategory else cleanCategory,
                lastErrorSummary = if (success) null else cleanDetail,
                recentEvents = updatedEvents
            )
        }

        val logLine = buildString {
            append("[${stage.name}] ")
            append(if (success) "OK" else "FAIL")
            if (httpCode != null && httpCode > 0) append(" code=$httpCode")
            if (!cleanCategory.isNullOrBlank()) append(" cat=$cleanCategory")
            if (!cleanErrorCode.isNullOrBlank()) append(" err=$cleanErrorCode")
            append(" - ").append(cleanDetail)
        }
        try {
            if (success) Log.i(TAG, logLine) else Log.w(TAG, logLine)
        } catch (_: Throwable) {
        }
    }

    fun clearForTesting() {
        synchronized(lock) {
            _snapshot.value = AuthDiagnosticsSnapshot()
        }
    }

    fun redactSecrets(input: String): String {
        if (input.isBlank()) return ""
        var s = input
        s = s.replace(Regex("Bearer\\s+[A-Za-z0-9._-]+", RegexOption.IGNORE_CASE), "Bearer [REDACTED]")
        s = s.replace(Regex("\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]*"), "[REDACTED_JWT]")
        s = s.replace(Regex("\\bAIza[0-9A-Za-z_-]{20,}"), "[REDACTED_API_KEY]")
        s = s.replace(Regex("\\bsb_(publishable|secret)_[A-Za-z0-9_-]+"), "[REDACTED_KEY]")
        s = s.replace(
            Regex("""("?(?:access_token|refresh_token|id_token|password|token|code_verifier|auth_code|apikey|xi-api-key|client_secret)"?\s*[:=]\s*"?)([^"&,\s}]+)""", RegexOption.IGNORE_CASE),
            "$1[REDACTED]"
        )
        s = s.replace(
            Regex("""([?&](?:code|access_token|refresh_token|id_token|code_verifier)=)([^&#\s]+)""", RegexOption.IGNORE_CASE),
            "$1[REDACTED]"
        )
        return s
    }
}
