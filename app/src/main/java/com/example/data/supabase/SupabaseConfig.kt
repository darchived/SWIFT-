package com.example.data.supabase

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.BuildConfig
import com.example.R
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed (Android Keystore AES-256-GCM when available) encrypted key-value store
 * for sensitive session tokens, PKCE verifiers, and user ElevenLabs API keys.
 * Falls back cleanly on JVM/Robolectric test environments where AndroidKeyStore is absent.
 */
class SwiftSecureStore(context: Context) {

    companion object {
        private const val PREFS_NAME = "swift_secure_vault_v1"
        private const val KEY_ALIAS = "swift_vault_aes_key"
        private const val GCM_PREFIX = "enc1:"
    }

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun putString(key: String, value: String?) {
        if (value == null) {
            prefs.edit().remove(key).apply()
            return
        }
        val stored = encryptIfSupported(value)
        prefs.edit().putString(key, stored).apply()
    }

    fun getString(key: String): String? {
        val raw = prefs.getString(key, null) ?: return null
        return if (raw.startsWith(GCM_PREFIX)) {
            decryptIfSupported(raw.removePrefix(GCM_PREFIX))
        } else {
            raw
        }
    }

    fun putLong(key: String, value: Long) {
        prefs.edit().putLong(key, value).apply()
    }

    fun getLong(key: String, defaultValue: Long = 0L): Long {
        return prefs.getLong(key, defaultValue)
    }

    fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    fun clearKeys(keys: List<String>) {
        val ed = prefs.edit()
        keys.forEach { ed.remove(it) }
        ed.apply()
    }

    private fun getOrCreateKey(): SecretKey? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
        return try {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing
            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGen.init(spec)
            keyGen.generateKey()
        } catch (_: Exception) {
            null
        }
    }

    private fun encryptIfSupported(plain: String): String {
        val key = getOrCreateKey() ?: return plain
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(1 + iv.size + encrypted.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
            GCM_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (_: Exception) {
            plain
        }
    }

    private fun decryptIfSupported(encoded: String): String? {
        val key = getOrCreateKey() ?: return null
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size < 2) return null
            val ivLen = combined[0].toInt() and 0xFF
            if (combined.size <= 1 + ivLen) return null
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}

data class SupabaseRuntimeConfig(
    val url: String,
    val anonKey: String,
    val googleWebClientId: String,
    val redirectUri: String = "swift://auth/callback"
) {
    val isConfigured: Boolean
        get() = isValidUrl(url) && anonKey.isNotBlank() && !anonKey.contains("YOUR_SUPABASE")

    companion object {
        fun isValidUrl(candidate: String): Boolean {
            val trimmed = candidate.trim().trimEnd('/')
            if (trimmed.isBlank() || trimmed.contains("YOUR_PROJECT_REF")) return false
            return trimmed.startsWith("https://") ||
                trimmed.startsWith("http://localhost") ||
                trimmed.startsWith("http://127.0.0.1") ||
                trimmed.startsWith("http://10.0.2.2")
        }
    }
}

object SupabaseConfigProvider {
    private const val KEY_URL_OVERRIDE = "supabase_url_override"
    private const val KEY_ANON_OVERRIDE = "supabase_anon_override"
    private const val KEY_ELEVENLABS_USER = "user_elevenlabs_api_key"

    fun load(context: Context, store: SwiftSecureStore = SwiftSecureStore(context)): SupabaseRuntimeConfig {
        val buildUrl = BuildConfig.SUPABASE_URL.trim().trimEnd('/')
        val rawBuildKey = BuildConfig.SUPABASE_ANON_KEY.trim()
        val buildKey = rawBuildKey.takeUnless { it.startsWith("YOUR_") }.orEmpty()
        val url = (if (SupabaseRuntimeConfig.isValidUrl(buildUrl)) buildUrl else store.getString(KEY_URL_OVERRIDE).orEmpty())
            .trim()
            .trimEnd('/')
        val anon = (buildKey.ifBlank { store.getString(KEY_ANON_OVERRIDE).orEmpty() }).trim()

        val defaultGoogleClient = try {
            context.getString(R.string.default_web_client_id)
        } catch (_: Exception) {
            ""
        }
        val rawGoogleId = BuildConfig.SUPABASE_GOOGLE_WEB_CLIENT_ID.trim()
        val googleId = if (rawGoogleId.isBlank() || rawGoogleId.startsWith("YOUR_")) {
            defaultGoogleClient
        } else {
            rawGoogleId
        }

        return SupabaseRuntimeConfig(
            url = url,
            anonKey = anon,
            googleWebClientId = googleId
        )
    }

    fun saveRuntimeOverride(store: SwiftSecureStore, url: String, anonKey: String) {
        store.putString(KEY_URL_OVERRIDE, url.trim().trimEnd('/').ifBlank { null })
        store.putString(KEY_ANON_OVERRIDE, anonKey.trim().ifBlank { null })
    }

    fun getElevenLabsKey(store: SwiftSecureStore): String {
        val buildEleven = BuildConfig.ELEVENLABS_API_KEY.trim()
            .takeUnless { it.startsWith("YOUR_") }
            .orEmpty()
        return store.getString(KEY_ELEVENLABS_USER).orEmpty().ifBlank { buildEleven }
    }

    fun saveUserElevenLabsKey(store: SwiftSecureStore, key: String) {
        store.putString(KEY_ELEVENLABS_USER, key.trim().ifBlank { null })
    }
}
