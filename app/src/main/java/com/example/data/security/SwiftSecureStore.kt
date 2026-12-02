package com.example.data.security

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.example.BuildConfig
import com.example.R
import com.google.firebase.FirebaseApp
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed [EncryptedSharedPreferences] vault (MasterKey AES256_GCM + AES256_SIV keys + AES256_GCM values)
 * for user-provided AI API keys and sensitive preferences.
 * Migrates legacy vault entries automatically and falls back cleanly on JVM/Robolectric test environments
 * where AndroidKeyStore is absent.
 */
class SwiftSecureStore(context: Context) {

    companion object {
        private const val PREFS_NAME = "swift_secure_vault_v1"
        private const val ENCRYPTED_PREFS_NAME = "swift_encrypted_ai_keys_v1"
        private const val KEY_ALIAS = "swift_vault_aes_key"
        private const val GCM_PREFIX = "enc1:"
    }

    private val appContext: Context = context.applicationContext

    private val legacyPrefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Suppress("DEPRECATION")
    private val encryptedPrefs: SharedPreferences? = try {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            appContext,
            ENCRYPTED_PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (_: Exception) {
        null
    }

    val isEncryptedSharedPreferencesActive: Boolean
        get() = encryptedPrefs != null

    fun putString(key: String, value: String?) {
        val enc = encryptedPrefs
        if (enc != null) {
            if (value == null) {
                enc.edit().remove(key).apply()
                legacyPrefs.edit().remove(key).apply()
            } else {
                enc.edit().putString(key, value).apply()
                if (legacyPrefs.contains(key)) {
                    legacyPrefs.edit().remove(key).apply()
                }
            }
            return
        }
        if (value == null) {
            legacyPrefs.edit().remove(key).apply()
            return
        }
        val stored = encryptIfSupported(value)
        legacyPrefs.edit().putString(key, stored).apply()
    }

    fun getString(key: String): String? {
        val enc = encryptedPrefs
        if (enc != null) {
            val existing = enc.getString(key, null)
            if (existing != null) return existing
            // Migrate any pre-existing key from legacyPrefs into EncryptedSharedPreferences cleanly
            val legacyRaw = legacyPrefs.getString(key, null) ?: return null
            val migrated = if (legacyRaw.startsWith(GCM_PREFIX)) {
                decryptIfSupported(legacyRaw.removePrefix(GCM_PREFIX))
            } else {
                legacyRaw
            }
            if (migrated != null) {
                enc.edit().putString(key, migrated).apply()
                legacyPrefs.edit().remove(key).apply()
            }
            return migrated
        }
        val raw = legacyPrefs.getString(key, null) ?: return null
        return if (raw.startsWith(GCM_PREFIX)) {
            decryptIfSupported(raw.removePrefix(GCM_PREFIX))
        } else {
            raw
        }
    }

    fun putLong(key: String, value: Long) {
        (encryptedPrefs ?: legacyPrefs).edit().putLong(key, value).apply()
    }

    fun getLong(key: String, defaultValue: Long = 0L): Long {
        val enc = encryptedPrefs
        if (enc != null && enc.contains(key)) {
            return enc.getLong(key, defaultValue)
        }
        return legacyPrefs.getLong(key, defaultValue)
    }

    fun remove(key: String) {
        encryptedPrefs?.edit()?.remove(key)?.apply()
        legacyPrefs.edit().remove(key).apply()
    }

    fun clearKeys(keys: List<String>) {
        encryptedPrefs?.edit()?.apply {
            keys.forEach { remove(it) }
            apply()
        }
        legacyPrefs.edit().apply {
            keys.forEach { remove(it) }
            apply()
        }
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

data class FirebaseRuntimeInspection(
    val isConfigured: Boolean,
    val projectId: String,
    val firestoreDatabaseId: String,
    val hasGoogleWebClientId: Boolean
)

object SwiftKeyConfigProvider {
    private const val KEY_ELEVENLABS_USER = "user_elevenlabs_api_key"
    private const val KEY_OPENAI_USER = "user_openai_api_key"
    private const val KEY_PREFERRED_ENGINE = "preferred_ai_engine"
    private const val KEY_PREFIX_PROVIDER = "provider_key_"
    private const val KEY_PREFIX_MODEL = "provider_model_"
    private const val KEY_PREFIX_DISCOVERED_MODELS = "provider_discovered_models_"
    private const val KEY_CUSTOM_BASE_URL = "custom_ai_base_url"
    private const val KEY_CUSTOM_MODEL_ID = "custom_ai_model_id"

    val BYOK_PROVIDER_IDS = listOf(
        "groq",
        "gemini",
        "openrouter",
        "cerebras",
        "mistral",
        "cohere",
        "nvidia",
        "github_models",
        "glm",
        "opencode",
        "openai",
        "claude",
        "grok",
        "deepseek",
        "together",
        "custom"
    )

    fun inspectFirebase(context: Context): FirebaseRuntimeInspection {
        val app = FirebaseApp.getApps(context).firstOrNull()
        val projectId = app?.options?.projectId.orEmpty()
        val appId = app?.options?.applicationId.orEmpty()
        val apiKey = app?.options?.apiKey.orEmpty()
        val dbId = getFirestoreDatabaseId(context)
        val webClientId = getGoogleWebClientId(context)
        val configured = appId.isNotBlank() &&
            apiKey.isNotBlank() &&
            dbId.isNotBlank() &&
            webClientId.isNotBlank()
        return FirebaseRuntimeInspection(
            isConfigured = configured,
            projectId = projectId,
            firestoreDatabaseId = dbId,
            hasGoogleWebClientId = webClientId.isNotBlank()
        )
    }

    fun getFirestoreDatabaseId(context: Context): String {
        return try {
            context.getString(R.string.firestore_database_id).trim()
        } catch (_: Exception) {
            ""
        }
    }

    fun getGoogleWebClientId(context: Context): String {
        return try {
            context.getString(R.string.default_web_client_id).trim()
        } catch (_: Exception) {
            ""
        }
    }

    fun getElevenLabsKey(store: SwiftSecureStore): String {
        val buildEleven = try {
            BuildConfig.ELEVENLABS_API_KEY.trim()
                .takeUnless { it.startsWith("YOUR_") }
                .orEmpty()
        } catch (_: Exception) {
            ""
        }
        return store.getString(KEY_ELEVENLABS_USER).orEmpty().ifBlank { buildEleven }
    }

    fun saveUserElevenLabsKey(store: SwiftSecureStore, key: String) {
        store.putString(KEY_ELEVENLABS_USER, key.trim().ifBlank { null })
    }

    fun getBuildOpenAiKey(): String {
        return try {
            BuildConfig.OPENAI_API_KEY.trim()
                .takeUnless { it.startsWith("YOUR_") }
                .orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    fun getOpenAiKey(store: SwiftSecureStore?): String {
        val saved = store?.getString(KEY_OPENAI_USER).orEmpty().trim()
        return saved.ifBlank { getBuildOpenAiKey() }
    }

    fun saveUserOpenAiKey(store: SwiftSecureStore, key: String) {
        store.putString(KEY_OPENAI_USER, key.trim().ifBlank { null })
    }

    fun hasGeminiByokKey(store: SwiftSecureStore?): Boolean {
        return store?.getString("${KEY_PREFIX_PROVIDER}gemini").orEmpty().trim().isNotBlank()
    }

    fun getProviderApiKey(store: SwiftSecureStore?, providerId: String): String {
        val id = providerId.trim().lowercase()
        return when (id) {
            "openai" -> getOpenAiKey(store)
            else -> store?.getString("$KEY_PREFIX_PROVIDER$id").orEmpty().trim()
        }
    }

    fun saveProviderApiKey(store: SwiftSecureStore, providerId: String, key: String) {
        val id = providerId.trim().lowercase()
        val clean = key.trim().ifBlank { null }
        when (id) {
            "openai" -> store.putString(KEY_OPENAI_USER, clean)
            else -> store.putString("$KEY_PREFIX_PROVIDER$id", clean)
        }
        if (clean == null) {
            saveDiscoveredModelsForProvider(store, id, emptyList())
        }
    }

    fun isProviderConfigured(store: SwiftSecureStore?, providerId: String): Boolean {
        val id = providerId.trim().lowercase()
        return when (id) {
            "gemini" -> true // Available via Firebase AI Logic SDK OR optional Google AI Studio BYOK key
            "custom" -> getCustomEndpointUrl(store).isNotBlank() &&
                (getProviderApiKey(store, "custom").isNotBlank() || getCustomModelId(store).isNotBlank())
            else -> getProviderApiKey(store, id).isNotBlank()
        }
    }

    fun getConfiguredByokProviders(store: SwiftSecureStore?): Set<String> {
        return BYOK_PROVIDER_IDS.filter { id ->
            if (id == "gemini") {
                hasGeminiByokKey(store)
            } else {
                isProviderConfigured(store, id)
            }
        }.toSet()
    }

    private val DEPRECATED_MODELS_BY_PROVIDER: Map<String, Set<String>> = mapOf(
        "groq" to setOf("qwen/qwen3-32b", "mixtral-8x7b-32768", "gemma-7b-it")
    )

    private fun isDeprecatedModel(providerId: String, modelId: String): Boolean {
        val cleanModel = modelId.trim()
        if (cleanModel.isBlank()) return false
        return cleanModel in DEPRECATED_MODELS_BY_PROVIDER[providerId.trim().lowercase()].orEmpty()
    }

    fun saveDiscoveredModelsForProvider(
        store: SwiftSecureStore,
        providerId: String,
        models: List<String>
    ) {
        val id = providerId.trim().lowercase()
        val cleaned = models.map { it.trim() }
            .filter { it.isNotBlank() && !isDeprecatedModel(id, it) }
            .distinct()
            .take(60)
        if (cleaned.isEmpty()) {
            store.remove("$KEY_PREFIX_DISCOVERED_MODELS$id")
        } else {
            store.putString("$KEY_PREFIX_DISCOVERED_MODELS$id", cleaned.joinToString("\n"))
        }
    }

    fun getDiscoveredModelsForProvider(store: SwiftSecureStore?, providerId: String): List<String> {
        val id = providerId.trim().lowercase()
        val raw = store?.getString("$KEY_PREFIX_DISCOVERED_MODELS$id").orEmpty()
        if (raw.isBlank()) return emptyList()
        val parsed = raw.split('\n').map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val filtered = parsed.filterNot { isDeprecatedModel(id, it) }
        if (filtered.size != parsed.size && store != null) {
            saveDiscoveredModelsForProvider(store, id, filtered)
        }
        return filtered
    }

    fun getAllDiscoveredModels(store: SwiftSecureStore?): Map<String, List<String>> {
        if (store == null) return emptyMap()
        return BYOK_PROVIDER_IDS.mapNotNull { id ->
            val models = getDiscoveredModelsForProvider(store, id)
            if (models.isEmpty()) null else id to models
        }.toMap()
    }

    fun getPreferredAiEngine(store: SwiftSecureStore): String {
        return store.getString(KEY_PREFERRED_ENGINE).orEmpty().ifBlank { "auto" }
    }

    fun savePreferredAiEngine(store: SwiftSecureStore, engine: String) {
        store.putString(KEY_PREFERRED_ENGINE, engine.trim().lowercase().ifBlank { "auto" })
    }

    fun getPreferredModelForProvider(store: SwiftSecureStore?, providerId: String): String {
        val id = providerId.trim().lowercase()
        val saved = store?.getString("$KEY_PREFIX_MODEL$id").orEmpty().trim()
        if (saved.isNotBlank() && isDeprecatedModel(id, saved)) {
            store?.remove("$KEY_PREFIX_MODEL$id")
            return ""
        }
        return saved
    }

    fun savePreferredModelForProvider(store: SwiftSecureStore, providerId: String, modelId: String) {
        val id = providerId.trim().lowercase()
        val clean = modelId.trim().takeUnless { isDeprecatedModel(id, it) }
        store.putString("$KEY_PREFIX_MODEL$id", clean?.ifBlank { null })
    }

    fun getCustomEndpointUrl(store: SwiftSecureStore?): String {
        return store?.getString(KEY_CUSTOM_BASE_URL).orEmpty().trim()
    }

    fun saveCustomEndpointUrl(store: SwiftSecureStore, baseUrl: String) {
        store.putString(KEY_CUSTOM_BASE_URL, baseUrl.trim().trimEnd('/').ifBlank { null })
    }

    fun getCustomModelId(store: SwiftSecureStore?): String {
        return store?.getString(KEY_CUSTOM_MODEL_ID).orEmpty().trim()
    }

    fun saveCustomModelId(store: SwiftSecureStore, modelId: String) {
        store.putString(KEY_CUSTOM_MODEL_ID, modelId.trim().ifBlank { null })
    }

    private const val KEY_UNSPLASH_ACCESS = "search_key_unsplash"
    private const val KEY_PEXELS_API = "search_key_pexels"
    private const val KEY_GITHUB_RELEASES_REPO = "swift_github_releases_repo"
    private const val KEY_CUSTOM_TURN_URL = "swift_connect_turn_url"
    private const val KEY_SWIFT_RELAY_URL = "swift_hub_relay_ws_url"

    fun getUnsplashKey(store: SwiftSecureStore?): String =
        store?.getString(KEY_UNSPLASH_ACCESS).orEmpty().trim()

    fun saveUnsplashKey(store: SwiftSecureStore, key: String) {
        store.putString(KEY_UNSPLASH_ACCESS, key.trim().ifBlank { null })
    }

    fun getPexelsKey(store: SwiftSecureStore?): String =
        store?.getString(KEY_PEXELS_API).orEmpty().trim()

    fun savePexelsKey(store: SwiftSecureStore, key: String) {
        store.putString(KEY_PEXELS_API, key.trim().ifBlank { null })
    }

    fun getGitHubReleasesRepo(store: SwiftSecureStore?): String =
        store?.getString(KEY_GITHUB_RELEASES_REPO).orEmpty().trim()
            .ifBlank { "st3rlight/swift-releases" }

    fun saveGitHubReleasesRepo(store: SwiftSecureStore, repoSlug: String) {
        store.putString(KEY_GITHUB_RELEASES_REPO, repoSlug.trim().ifBlank { null })
    }

    fun getCustomTurnUrl(store: SwiftSecureStore?): String =
        store?.getString(KEY_CUSTOM_TURN_URL).orEmpty().trim()

    fun saveCustomTurnUrl(store: SwiftSecureStore, url: String) {
        store.putString(KEY_CUSTOM_TURN_URL, url.trim().ifBlank { null })
    }

    fun getSwiftRelayUrl(store: SwiftSecureStore?): String =
        store?.getString(KEY_SWIFT_RELAY_URL).orEmpty().trim()

    fun saveSwiftRelayUrl(store: SwiftSecureStore, url: String) {
        store.putString(KEY_SWIFT_RELAY_URL, url.trim().ifBlank { null })
    }
}
