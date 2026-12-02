package com.example.data.security

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import java.net.URI
import java.security.MessageDigest

data class SecurityPostureSnapshot(
    val encryptedKeyVaultActive: Boolean,
    val backupDisabled: Boolean,
    val cleartextBlocked: Boolean,
    val releaseHardeningActive: Boolean,
    val apkSigningDigestPrefix: String
) {
    val summaryScoreLabel: String
        get() {
            val checks = listOf(encryptedKeyVaultActive, backupDisabled, cleartextBlocked)
            val passed = checks.count { it }
            return "$passed/${checks.size} Core Guards Active"
        }
}

/**
 * Play-policy-compliant runtime security auditor & network URL validator.
 * Uses only public Android PackageManager / ApplicationInfo flags without dynamic code loading.
 */
object SwiftRuntimeIntegrity {

    fun inspect(context: Context): SecurityPostureSnapshot {
        val appContext = context.applicationContext
        val store = SwiftSecureStore(appContext)
        val appInfo = appContext.applicationInfo
        val allowBackupEnabled = (appInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP) != 0
        val cleartextAllowed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            (appInfo.flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC) != 0
        } else {
            false
        }
        val isDebuggable = (appInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val certDigest = computeSigningSha256Prefix(appContext)
        return SecurityPostureSnapshot(
            encryptedKeyVaultActive = store.isEncryptedSharedPreferencesActive,
            backupDisabled = !allowBackupEnabled,
            cleartextBlocked = !cleartextAllowed,
            releaseHardeningActive = !isDebuggable,
            apkSigningDigestPrefix = certDigest
        )
    }

    /**
     * Rejects remote unencrypted http:// endpoints to protect bearer API keys in transit.
     * Loopback hosts (127.0.0.1 / localhost / 10.0.2.2) remain allowed only for local device testing.
     */
    fun isAllowedAiEndpointUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return false
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase().orEmpty()
            val host = uri.host?.lowercase().orEmpty()
            if (host.isBlank()) return false
            when (scheme) {
                "https" -> true
                "http" -> host == "127.0.0.1" || host == "localhost" || host == "10.0.2.2"
                else -> false
            }
        } catch (_: Exception) {
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun computeSigningSha256Prefix(context: Context): String {
        return try {
            val pm = context.packageManager
            val pkgName = context.packageName
            val rawBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(pkgName, PackageManager.GET_SIGNING_CERTIFICATES)
                info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
            } else {
                val info = pm.getPackageInfo(pkgName, PackageManager.GET_SIGNATURES)
                info.signatures?.firstOrNull()?.toByteArray()
            }
            if (rawBytes == null) return "Unavailable"
            val digest = MessageDigest.getInstance("SHA-256").digest(rawBytes)
            digest.take(6).joinToString(":") { b -> "%02X".format(b) }
        } catch (_: Exception) {
            "Unavailable"
        }
    }
}
