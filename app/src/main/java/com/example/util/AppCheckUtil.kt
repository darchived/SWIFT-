package com.example.util

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.example.data.ai.AiConfigStatus
import com.example.data.ai.SwiftAiDiagnostics
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.AppCheckToken
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.coroutines.resume

private const val TAG = "AppCheckInit"

// App Check contract keys defined by Firebase SDK and the runtime harness.
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

// Firebase SDK emits this Base64 dummy token ("{"error":"UNKNOWN_ERROR"}") whenever provider token generation fails.
internal const val APP_CHECK_DUMMY_ERROR_TOKEN = "eyJlcnJvciI6IlVOS05PV05fRVJST1IifQ=="

private const val DEV_APPCHECK_PREFS = "swift_dev_appcheck_prefs"
private const val KEY_PROVIDER_MODE = "provider_mode" // "auto" | "debug" | "recaptcha"
private const val KEY_CUSTOM_SITE_KEY = "custom_recaptcha_site_key"
private const val KEY_CUSTOM_DEBUG_TOKEN = "custom_debug_token"

data class AppCheckConfigInspection(
    val isValid: Boolean,
    val hasFirebaseApp: Boolean,
    val hasRecaptchaSiteKey: Boolean,
    val hasDebugToken: Boolean,
    val providerName: String,
    val summary: String
)

data class AppCheckTokenProbeResult(
    val isSuccess: Boolean,
    val providerName: String,
    val detail: String,
    val isDummyErrorToken: Boolean = false
)

private val appCheckPrewarmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

@Volatile
private var isProviderInstalled = false

@Volatile
private var installedProviderLabel = "None"

@Volatile
private var hasPrewarmedToken = false

@Volatile
private var hasInjectedIntentDebugToken = false

fun isIntentDebugTokenInjected(): Boolean = hasInjectedIntentDebugToken

fun getAppCheckModeOverride(context: Context): String {
    return context.applicationContext
        .getSharedPreferences(DEV_APPCHECK_PREFS, Context.MODE_PRIVATE)
        .getString(KEY_PROVIDER_MODE, "auto")
        .orEmpty()
        .ifBlank { "auto" }
}

fun getCustomRecaptchaSiteKey(context: Context): String {
    return context.applicationContext
        .getSharedPreferences(DEV_APPCHECK_PREFS, Context.MODE_PRIVATE)
        .getString(KEY_CUSTOM_SITE_KEY, "")
        .orEmpty()
        .trim()
}

private fun resolveEffectiveRecaptchaSiteKey(context: Context): String {
    val custom = getCustomRecaptchaSiteKey(context)
    if (custom.isNotBlank()) return custom
    val resId = context.resources.getIdentifier(
        RECAPTCHA_SITE_KEY_RES,
        "string",
        context.packageName
    )
    return if (resId != 0) context.getString(resId).trim() else ""
}

private fun writeDebugSecretSync(context: Context, token: String) {
    val persistenceKey = FirebaseApp.getInstance().persistenceKey
    val prefs = context.applicationContext.getSharedPreferences(
        "$DEBUG_STORE_PREFIX$persistenceKey",
        Context.MODE_PRIVATE
    )
    // CRITICAL: MUST use commit() instead of apply() so the secret is written
    // synchronously before DebugAppCheckProviderFactory reads it.
    prefs.edit()
        .putString(DEBUG_SECRET_KEY, token)
        .commit()
}

/**
 * Returns the device-local DebugAppCheck UUID when running without an injected runtime
 * intent extra so a physical device tester can copy & register it in Firebase Console -> App Check.
 * Never reveals an AI Studio harness intent-injected secret.
 */
fun getOrCreateLocalDeviceDebugToken(context: Context): String? {
    if (!BuildConfig.DEBUG || hasInjectedIntentDebugToken) return null
    return try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val prefs = context.applicationContext.getSharedPreferences(
            "$DEBUG_STORE_PREFIX$persistenceKey",
            Context.MODE_PRIVATE
        )
        val existing = prefs.getString(DEBUG_SECRET_KEY, null)?.trim()
        if (!existing.isNullOrBlank()) {
            existing
        } else {
            val generated = UUID.randomUUID().toString()
            prefs.edit().putString(DEBUG_SECRET_KEY, generated).commit()
            generated
        }
    } catch (e: Exception) {
        Log.w(TAG, "Unable to resolve local debug token: ${e.message}")
        null
    }
}

fun applyCustomDebugToken(context: Context, token: String): Boolean {
    val clean = token.trim()
    if (clean.isBlank()) return false
    return try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        val devPrefs = context.applicationContext.getSharedPreferences(DEV_APPCHECK_PREFS, Context.MODE_PRIVATE)
        devPrefs.edit()
            .putString(KEY_CUSTOM_DEBUG_TOKEN, clean)
            .putString(KEY_PROVIDER_MODE, "debug")
            .commit()

        writeDebugSecretSync(context, clean)
        hasInjectedIntentDebugToken = false
        hasPrewarmedToken = false

        val appCheck = FirebaseAppCheck.getInstance()
        appCheck.installAppCheckProviderFactory(DebugAppCheckProviderFactory.getInstance())
        installedProviderLabel = "DebugAppCheck"
        isProviderInstalled = true
        SwiftAiDiagnostics.updateAppCheckAttestation(
            providerName = installedProviderLabel,
            verified = null,
            detail = "Applying updated debug secret..."
        )
        true
    } catch (e: Exception) {
        Log.e(TAG, "Failed to apply custom debug token: ${e.message}")
        false
    }
}

fun switchAppCheckProviderAndReset(
    context: Context,
    mode: String,
    customSiteKey: String? = null
): Boolean {
    return try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        val normalizedMode = when (mode.lowercase()) {
            "debug" -> "debug"
            "recaptcha" -> "recaptcha"
            else -> "auto"
        }
        val devPrefs = context.applicationContext.getSharedPreferences(DEV_APPCHECK_PREFS, Context.MODE_PRIVATE)
        devPrefs.edit().apply {
            putString(KEY_PROVIDER_MODE, normalizedMode)
            if (customSiteKey != null) {
                putString(KEY_CUSTOM_SITE_KEY, customSiteKey.trim())
            }
        }.commit()

        hasPrewarmedToken = false
        isProviderInstalled = false
        configureAppCheck(context, null)
        true
    } catch (e: Exception) {
        Log.e(TAG, "Failed to switch App Check provider: ${e.message}")
        false
    }
}

fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }

        val debugTokenFromIntent = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)?.takeIf { it.isNotBlank() }
        val devPrefs = context.applicationContext.getSharedPreferences(DEV_APPCHECK_PREFS, Context.MODE_PRIVATE)
        val manualDebugToken = devPrefs.getString(KEY_CUSTOM_DEBUG_TOKEN, null)?.takeIf { it.isNotBlank() }
        val modeOverride = devPrefs.getString(KEY_PROVIDER_MODE, "auto").orEmpty().ifBlank { "auto" }

        if (BuildConfig.DEBUG) {
            if (debugTokenFromIntent != null) {
                hasInjectedIntentDebugToken = true
                writeDebugSecretSync(context, debugTokenFromIntent)
                Log.d(TAG, "App Check debug secret configured from launch intent.")
            } else if (manualDebugToken != null) {
                writeDebugSecretSync(context, manualDebugToken)
                Log.d(TAG, "App Check debug secret configured from developer settings.")
            } else {
                Log.w(TAG, "No debug token in Intent extra; using DebugAppCheck local device secret.")
            }
        }

        if (!isProviderInstalled) {
            val useRecaptchaInDebug = BuildConfig.DEBUG &&
                !hasInjectedIntentDebugToken &&
                modeOverride == "recaptcha"

            if (BuildConfig.DEBUG && !useRecaptchaInDebug) {
                // Ensure a persistent local UUID exists before provider init on physical devices
                if (!hasInjectedIntentDebugToken && manualDebugToken == null) {
                    getOrCreateLocalDeviceDebugToken(context)
                }
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                installedProviderLabel = "DebugAppCheck"
                isProviderInstalled = true
                Log.d(TAG, "DebugAppCheckProviderFactory installed.")
            } else {
                val siteKey = resolveEffectiveRecaptchaSiteKey(context)
                if (siteKey.isNotBlank()) {
                    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                        RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                    )
                    installedProviderLabel = "RecaptchaEnterprise"
                    isProviderInstalled = true
                    Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
                } else if (BuildConfig.DEBUG) {
                    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                        DebugAppCheckProviderFactory.getInstance()
                    )
                    installedProviderLabel = "DebugAppCheck"
                    isProviderInstalled = true
                    Log.w(TAG, "recaptcha_site_key missing; installed DebugAppCheckProviderFactory.")
                } else {
                    installedProviderLabel = "Missing"
                    Log.e(TAG, "recaptcha_site_key string resource not found or blank in package.")
                }
            }
        }

        val inspection = inspectAppCheckConfiguration(context)
        SwiftAiDiagnostics.updateConfigStatus(
            status = when {
                !inspection.hasFirebaseApp -> AiConfigStatus.INVALID_MISSING_FIREBASE
                !inspection.isValid -> AiConfigStatus.INVALID_MISSING_APPCHECK
                inspection.providerName.contains("Debug") -> AiConfigStatus.FALLBACK_DEBUG
                else -> AiConfigStatus.VALID
            },
            detail = inspection.summary
        )

        if (isProviderInstalled && !hasPrewarmedToken) {
            prewarmAppCheckAsync()
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check: ${e.message}")
        SwiftAiDiagnostics.updateConfigStatus(
            AiConfigStatus.INVALID_MISSING_FIREBASE,
            "App Check init failed: ${SwiftAiDiagnostics.sanitizeForDisplay(e.message)}"
        )
    }
}

/**
 * Evaluates an [AppCheckTokenResult] truthfully: Firebase SDK wraps provider errors into
 * [AppCheckTokenResult.getError] + a Base64 dummy token (`APP_CHECK_DUMMY_ERROR_TOKEN`) rather than
 * failing the Task, so callers MUST inspect `result.error` and `result.token`.
 */
internal fun evaluateAppCheckTokenResult(
    token: String?,
    error: Exception?,
    providerName: String
): AppCheckTokenProbeResult {
    val isDummy = token.isNullOrBlank() || token == APP_CHECK_DUMMY_ERROR_TOKEN
    if (error != null || isDummy) {
        val rawReason = error?.message
            ?: error?.cause?.message
            ?: if (token == APP_CHECK_DUMMY_ERROR_TOKEN) {
                "App Check provider returned error dummy token"
            } else {
                "Empty App Check token returned"
            }
        val formatted = formatAppCheckFailureMessage(rawReason, providerName)
        return AppCheckTokenProbeResult(
            isSuccess = false,
            providerName = providerName,
            detail = formatted,
            isDummyErrorToken = isDummy
        )
    }
    return AppCheckTokenProbeResult(
        isSuccess = true,
        providerName = providerName,
        detail = "App Check token active ($providerName)",
        isDummyErrorToken = false
    )
}

internal fun formatAppCheckFailureMessage(rawReason: String?, providerName: String): String {
    val clean = SwiftAiDiagnostics.sanitizeForDisplay(rawReason).ifBlank { "Attestation rejected" }
    val lower = clean.lowercase()
    return when {
        providerName.contains("Debug", ignoreCase = true) &&
            (lower.contains("403") || lower.contains("attestation") || lower.contains("token")) -> {
            "Device Debug UUID is not registered in Firebase Console -> App Check -> Manage debug tokens ($clean)."
        }
        providerName.contains("Recaptcha", ignoreCase = true) &&
            (lower.contains("403") || lower.contains("attestation") || lower.contains("package") || lower.contains("site") || lower.contains("recaptcha")) -> {
            "reCAPTCHA Enterprise rejected attestation for ${com.example.BuildConfig.APPLICATION_ID} ($clean). Switch to Debug Provider in Tools or update reCAPTCHA key."
        }
        else -> clean
    }
}

/**
 * Warms up the App Check attestation token in the background on [Dispatchers.IO] and records
 * the genuine verification result into [SwiftAiDiagnostics].
 */
fun prewarmAppCheckAsync() {
    if (hasPrewarmedToken) return
    hasPrewarmedToken = true
    appCheckPrewarmScope.launch {
        try {
            FirebaseAppCheck.getInstance().getAppCheckToken(false)
                .addOnSuccessListener { result: AppCheckToken ->
                    val probe = evaluateAppCheckTokenResult(
                        token = result.token,
                        error = null,
                        providerName = installedProviderLabel
                    )
                    SwiftAiDiagnostics.updateAppCheckAttestation(
                        providerName = probe.providerName,
                        verified = probe.isSuccess,
                        detail = probe.detail
                    )
                    if (probe.isSuccess) {
                        Log.d(TAG, "App Check token verified cleanly (${probe.providerName}).")
                    } else {
                        Log.e(TAG, "App Check token verification failed (${probe.providerName}): ${probe.detail}")
                    }
                }
                .addOnFailureListener { err ->
                    val detail = formatAppCheckFailureMessage(err.message, installedProviderLabel)
                    SwiftAiDiagnostics.updateAppCheckAttestation(
                        providerName = installedProviderLabel,
                        verified = false,
                        detail = detail
                    )
                    Log.e(TAG, "App Check token task failed: $detail")
                }
        } catch (e: Exception) {
            val detail = formatAppCheckFailureMessage(e.message, installedProviderLabel)
            SwiftAiDiagnostics.updateAppCheckAttestation(
                providerName = installedProviderLabel,
                verified = false,
                detail = detail
            )
            Log.w(TAG, "App Check prewarm skipped: $detail")
        }
    }
}

/**
 * Actively fetches/verifies an App Check token with an 8-second timeout and updates [SwiftAiDiagnostics].
 * Used by AI Diagnostics "Test AI Connection" and before surfacing 401/403 causes.
 */
suspend fun verifyAppCheckTokenNow(
    context: Context,
    forceRefresh: Boolean = false
): AppCheckTokenProbeResult {
    configureAppCheck(context, null)
    val provider = installedProviderLabel
    val result = withTimeoutOrNull(8_000L) {
        suspendCancellableCoroutine<AppCheckTokenProbeResult> { cont ->
            try {
                FirebaseAppCheck.getInstance().getAppCheckToken(forceRefresh)
                    .addOnSuccessListener { tokenResult: AppCheckToken ->
                        val probe = evaluateAppCheckTokenResult(
                            token = tokenResult.token,
                            error = null,
                            providerName = provider
                        )
                        if (cont.isActive) cont.resume(probe)
                    }
                    .addOnFailureListener { err ->
                        val detail = formatAppCheckFailureMessage(err.message, provider)
                        if (cont.isActive) {
                            cont.resume(
                                AppCheckTokenProbeResult(
                                    isSuccess = false,
                                    providerName = provider,
                                    detail = detail,
                                    isDummyErrorToken = true
                                )
                            )
                        }
                    }
            } catch (e: Exception) {
                val detail = formatAppCheckFailureMessage(e.message, provider)
                if (cont.isActive) {
                    cont.resume(
                        AppCheckTokenProbeResult(
                            isSuccess = false,
                            providerName = provider,
                            detail = detail,
                            isDummyErrorToken = true
                        )
                    )
                }
            }
        }
    } ?: AppCheckTokenProbeResult(
        isSuccess = false,
        providerName = provider,
        detail = "Timed out waiting for $provider attestation.",
        isDummyErrorToken = true
    )

    SwiftAiDiagnostics.updateAppCheckAttestation(
        providerName = result.providerName,
        verified = result.isSuccess,
        detail = result.detail
    )
    return result
}

/**
 * Inspects local Firebase & App Check configuration without exposing any keys or secrets.
 */
fun inspectAppCheckConfiguration(context: Context?): AppCheckConfigInspection {
    if (context == null) {
        return AppCheckConfigInspection(
            isValid = false,
            hasFirebaseApp = false,
            hasRecaptchaSiteKey = false,
            hasDebugToken = false,
            providerName = "Unavailable",
            summary = "Context unavailable for config inspection"
        )
    }
    return try {
        val apps = FirebaseApp.getApps(context)
        val hasApp = apps.isNotEmpty()
        val effectiveSiteKey = resolveEffectiveRecaptchaSiteKey(context)
        val hasRecaptcha = effectiveSiteKey.isNotBlank()
        val hasProjectOptions = hasApp && !FirebaseApp.getInstance().options.applicationId.isNullOrBlank() &&
            !FirebaseApp.getInstance().options.apiKey.isNullOrBlank()
        val provider = if (isProviderInstalled) {
            installedProviderLabel
        } else if (BuildConfig.DEBUG) {
            "DebugAppCheck"
        } else if (hasRecaptcha) {
            "RecaptchaConfigured"
        } else {
            "Missing"
        }
        val valid = hasApp && hasProjectOptions && (BuildConfig.DEBUG || hasRecaptcha)
        val summary = buildString {
            append(if (hasApp && hasProjectOptions) "Firebase OK" else "Firebase Missing")
            append(" · App Check: ")
            append(provider)
        }
        AppCheckConfigInspection(
            isValid = valid,
            hasFirebaseApp = hasApp && hasProjectOptions,
            hasRecaptchaSiteKey = hasRecaptcha,
            hasDebugToken = BuildConfig.DEBUG && isProviderInstalled && installedProviderLabel.contains("Debug"),
            providerName = provider,
            summary = summary
        )
    } catch (e: Exception) {
        AppCheckConfigInspection(
            isValid = false,
            hasFirebaseApp = false,
            hasRecaptchaSiteKey = false,
            hasDebugToken = false,
            providerName = "Error",
            summary = "Inspection error: ${SwiftAiDiagnostics.sanitizeForDisplay(e.message)}"
        )
    }
}
