package com.example.util

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.example.data.ai.AiConfigStatus
import com.example.data.ai.SwiftAiDiagnostics
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private const val TAG = "AppCheckInit"
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

data class AppCheckConfigInspection(
    val isValid: Boolean,
    val hasFirebaseApp: Boolean,
    val hasRecaptchaSiteKey: Boolean,
    val hasDebugToken: Boolean,
    val providerName: String,
    val summary: String
)

private val appCheckPrewarmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

@Volatile
private var isProviderInstalled = false

@Volatile
private var installedProviderLabel = "None"

@Volatile
private var hasPrewarmedToken = false

fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }

        val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
        if (BuildConfig.DEBUG && !debugToken.isNullOrEmpty()) {
            val persistenceKey = FirebaseApp.getInstance().persistenceKey
            val prefs = context.getSharedPreferences(
                "$DEBUG_STORE_PREFIX$persistenceKey",
                Context.MODE_PRIVATE
            )
            // CRITICAL: MUST use commit() instead of apply() so the secret is written
            // synchronously before DebugAppCheckProviderFactory reads it.
            prefs.edit()
                .putString(DEBUG_SECRET_KEY, debugToken)
                .commit()
            Log.d(TAG, "App Check debug secret configured successfully.")
        }

        if (!isProviderInstalled) {
            if (BuildConfig.DEBUG && !debugToken.isNullOrEmpty()) {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                installedProviderLabel = "DebugAppCheck"
                isProviderInstalled = true
                Log.d(TAG, "DebugAppCheckProviderFactory installed.")
            } else {
                val resId = context.resources.getIdentifier(
                    RECAPTCHA_SITE_KEY_RES,
                    "string",
                    context.packageName
                )
                val siteKey = if (resId != 0) context.getString(resId) else ""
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
                    installedProviderLabel = "DebugFallback"
                    isProviderInstalled = true
                    Log.w(TAG, "No debug token or recaptcha_site_key found; installed DebugAppCheckProviderFactory fallback.")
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
 * Warms up the App Check attestation token in the background on [Dispatchers.IO]
 * so the user's first Gemini AI message does not incur cold App Check initialization latency.
 */
fun prewarmAppCheckAsync() {
    if (hasPrewarmedToken) return
    hasPrewarmedToken = true
    appCheckPrewarmScope.launch {
        try {
            FirebaseAppCheck.getInstance().getAppCheckToken(false)
                .addOnSuccessListener {
                    Log.d(TAG, "App Check token prewarmed cleanly.")
                }
                .addOnFailureListener { err ->
                    Log.w(TAG, "App Check background prewarm deferred: ${err.message}")
                }
        } catch (e: Exception) {
            Log.w(TAG, "App Check prewarm skipped: ${e.message}")
        }
    }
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
        val resId = context.resources.getIdentifier(RECAPTCHA_SITE_KEY_RES, "string", context.packageName)
        val hasRecaptcha = resId != 0 && context.getString(resId).isNotBlank()
        val hasProjectOptions = hasApp && !FirebaseApp.getInstance().options.applicationId.isNullOrBlank() &&
            !FirebaseApp.getInstance().options.apiKey.isNullOrBlank()
        val provider = if (isProviderInstalled) {
            installedProviderLabel
        } else if (hasRecaptcha) {
            "RecaptchaConfigured"
        } else if (BuildConfig.DEBUG) {
            "DebugReady"
        } else {
            "Missing"
        }
        val valid = hasApp && hasProjectOptions && (hasRecaptcha || BuildConfig.DEBUG)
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
