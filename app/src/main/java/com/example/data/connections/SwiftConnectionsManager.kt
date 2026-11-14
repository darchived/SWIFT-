package com.example.data.connections

import android.content.Context
import com.example.data.auth.SwiftAuthManager
import com.example.data.local.CachedConnectionEntity
import com.example.data.local.SwiftRoomDatabase
import com.example.data.model.ConnectionStatus
import com.example.data.model.SwiftConnectedAccount
import com.example.data.supabase.ApiOutcome
import com.example.data.supabase.OkHttpSupabaseTransport
import com.example.data.supabase.SupabaseConfigProvider
import com.example.data.supabase.SupabaseHttpTransport
import com.example.data.supabase.SwiftSecureStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Manages real connected external accounts via OAuth / verified API credentials.
 * Never requests or stores third-party account passwords.
 */
class SwiftConnectionsManager(
    private val context: Context,
    private val authManager: SwiftAuthManager,
    private val roomDb: SwiftRoomDatabase = SwiftRoomDatabase.getInstance(context),
    private val secureStore: SwiftSecureStore = SwiftSecureStore(context),
    private val transport: SupabaseHttpTransport = OkHttpSupabaseTransport()
) {
    private val _connections = MutableStateFlow<List<SwiftConnectedAccount>>(defaultCatalog())
    val connections: StateFlow<List<SwiftConnectedAccount>> = _connections.asStateFlow()

    companion object {
        fun defaultCatalog(): List<SwiftConnectedAccount> = listOf(
            SwiftConnectedAccount(
                id = "google",
                provider = "google",
                title = "Google Account",
                description = "Official Google Identity and profile verification via OAuth 2.0.",
                status = ConnectionStatus.DISCONNECTED,
                scopes = listOf("email", "profile"),
                supportsOAuthInSupabase = true,
                oauthProviderKey = "google"
            ),
            SwiftConnectedAccount(
                id = "youtube",
                provider = "youtube",
                title = "YouTube Studio",
                description = "Google OAuth with YouTube read-only channel metadata scope.",
                status = ConnectionStatus.DISCONNECTED,
                scopes = listOf("https://www.googleapis.com/auth/youtube.readonly"),
                supportsOAuthInSupabase = true,
                oauthProviderKey = "google"
            ),
            SwiftConnectedAccount(
                id = "discord",
                provider = "discord",
                title = "Discord",
                description = "Connect your Discord identity via official Discord OAuth 2.0.",
                status = ConnectionStatus.DISCONNECTED,
                scopes = listOf("identify", "email"),
                supportsOAuthInSupabase = true,
                oauthProviderKey = "discord"
            ),
            SwiftConnectedAccount(
                id = "twitch",
                provider = "twitch",
                title = "Twitch",
                description = "Connect your Twitch creator account via official Twitch OAuth 2.0.",
                status = ConnectionStatus.DISCONNECTED,
                scopes = listOf("user:read:email"),
                supportsOAuthInSupabase = true,
                oauthProviderKey = "twitch"
            ),
            SwiftConnectedAccount(
                id = "spotify",
                provider = "spotify",
                title = "Spotify",
                description = "Link Spotify account via official Spotify OAuth 2.0.",
                status = ConnectionStatus.DISCONNECTED,
                scopes = listOf("user-read-email", "user-read-currently-playing"),
                supportsOAuthInSupabase = true,
                oauthProviderKey = "spotify"
            ),
            SwiftConnectedAccount(
                id = "github",
                provider = "github",
                title = "GitHub",
                description = "Link developer account via official GitHub OAuth 2.0.",
                status = ConnectionStatus.DISCONNECTED,
                scopes = listOf("read:user", "user:email"),
                supportsOAuthInSupabase = true,
                oauthProviderKey = "github"
            ),
            SwiftConnectedAccount(
                id = "elevenlabs",
                provider = "elevenlabs",
                title = "ElevenLabs Voice API",
                description = "Verify your encrypted ElevenLabs API key against ElevenLabs servers for neural TTS.",
                status = if (BuildConfigKeyPresent()) ConnectionStatus.CONNECTED else ConnectionStatus.DISCONNECTED,
                scopes = listOf("text_to_speech", "voices_read"),
                supportsOAuthInSupabase = false,
                oauthProviderKey = null
            )
        )

        private fun BuildConfigKeyPresent(): Boolean {
            return try {
                val key = com.example.BuildConfig.ELEVENLABS_API_KEY.trim()
                key.isNotBlank() && !key.startsWith("YOUR_")
            } catch (_: Exception) {
                false
            }
        }
    }

    suspend fun refreshConnections(userId: String) {
        val dao = roomDb.connectionDao()
        val cached = dao.getConnectionsForUser(userId)
        val merged = mergeWithDefaults(cached)
        _connections.value = merged

        val token = authManager.ensureValidAccessToken() ?: return
        val api = authManager.apiClient
        val identitiesRes = api.fetchUserIdentities(token)
        val identities = (identitiesRes as? ApiOutcome.Success)?.data.orEmpty()

        val rowsRes = api.fetchTableRows(token, "connected_accounts?user_id=eq.$userId&select=*")
        val remoteMap = mutableMapOf<String, JSONObject>()
        if (rowsRes is ApiOutcome.Success) {
            for (i in 0 until rowsRes.data.length()) {
                val obj = rowsRes.data.optJSONObject(i) ?: continue
                remoteMap[obj.optString("provider", "")] = obj
            }
        }

        val hasElevenLabsKey = SupabaseConfigProvider.getElevenLabsKey(secureStore).isNotBlank()
        val now = System.currentTimeMillis()
        val updatedList = defaultCatalog().map { base ->
            val identityMatch = identities.firstOrNull { it.provider.equals(base.provider, ignoreCase = true) }
            val remoteObj = remoteMap[base.provider]
            when {
                base.provider == "elevenlabs" -> {
                    base.copy(
                        id = "${userId}_elevenlabs",
                        status = if (hasElevenLabsKey) ConnectionStatus.CONNECTED else ConnectionStatus.DISCONNECTED,
                        accountName = remoteObj?.optString("external_account_name")?.ifBlank { null }
                            ?: if (hasElevenLabsKey) "API Key Verified" else null,
                        syncStatus = if (hasElevenLabsKey) "Encrypted locally" else "API key not set"
                    )
                }
                remoteObj != null -> {
                    val status = when (remoteObj.optString("status", "disconnected").lowercase()) {
                        "connected" -> ConnectionStatus.CONNECTED
                        "reauth_required" -> ConnectionStatus.REAUTH_REQUIRED
                        "not_configured" -> ConnectionStatus.NOT_CONFIGURED
                        else -> ConnectionStatus.DISCONNECTED
                    }
                    base.copy(
                        id = "${userId}_${base.provider}",
                        status = status,
                        accountName = remoteObj.optString("external_account_name").ifBlank { identityMatch?.name },
                        accountEmail = remoteObj.optString("external_account_email").ifBlank { identityMatch?.email },
                        syncStatus = remoteObj.optString("sync_status", if (status == ConnectionStatus.CONNECTED) "Active OAuth" else "Not synced"),
                        lastSyncedAt = com.example.data.supabase.SupabaseApiClient.parseIsoTimestamp(
                            remoteObj.optString("last_synced_at", "")
                        )
                    )
                }
                identityMatch != null -> {
                    base.copy(
                        id = "${userId}_${base.provider}",
                        status = ConnectionStatus.CONNECTED,
                        accountName = identityMatch.name ?: identityMatch.email ?: "OAuth Linked",
                        accountEmail = identityMatch.email,
                        syncStatus = "Verified by Supabase Auth",
                        lastSyncedAt = now
                    )
                }
                else -> base.copy(id = "${userId}_${base.provider}")
            }
        }

        dao.upsertConnections(updatedList.map { toEntity(userId, it, now) })
        _connections.value = updatedList
    }

    /**
     * Verifies an ElevenLabs API key against the real ElevenLabs /v1/user endpoint.
     */
    suspend fun connectElevenLabsKey(userId: String, rawApiKey: String): Result<String> {
        val cleanKey = rawApiKey.trim()
        if (cleanKey.isBlank()) {
            return Result.failure(IllegalArgumentException("Enter a valid ElevenLabs API key."))
        }
        val res = transport.execute(
            method = "GET",
            url = "https://api.elevenlabs.io/v1/user",
            headers = mapOf(
                "xi-api-key" to cleanKey,
                "Accept" to "application/json"
            )
        )
        if (res.isNetworkError) {
            return Result.failure(IllegalStateException("Network unavailable while verifying ElevenLabs API key."))
        }
        if (!res.isSuccessful) {
            return Result.failure(IllegalStateException("ElevenLabs rejected that API key (HTTP ${res.code})."))
        }

        val json = try { JSONObject(res.body) } catch (_: Exception) { JSONObject() }
        val tier = json.optJSONObject("subscription")?.optString("tier", "Verified").orEmpty().ifBlank { "Verified" }
        SupabaseConfigProvider.saveUserElevenLabsKey(secureStore, cleanKey)

        val now = System.currentTimeMillis()
        persistConnectionState(
            userId = userId,
            provider = "elevenlabs",
            status = ConnectionStatus.CONNECTED,
            accountName = "ElevenLabs ($tier)",
            accountEmail = null,
            scopes = listOf("text_to_speech", "voices_read"),
            syncStatus = "Key verified via ElevenLabs API",
            lastSyncedAt = now
        )
        return Result.success("ElevenLabs connected ($tier tier).")
    }

    suspend fun recordOAuthConnection(
        userId: String,
        provider: String,
        accountName: String?,
        accountEmail: String?,
        scopes: List<String>
    ) {
        val now = System.currentTimeMillis()
        persistConnectionState(
            userId = userId,
            provider = provider,
            status = ConnectionStatus.CONNECTED,
            accountName = accountName ?: accountEmail ?: "OAuth Linked",
            accountEmail = accountEmail,
            scopes = scopes,
            syncStatus = "Connected via OAuth",
            lastSyncedAt = now
        )
    }

    suspend fun disconnectProvider(userId: String, provider: String) {
        if (provider == "elevenlabs") {
            SupabaseConfigProvider.saveUserElevenLabsKey(secureStore, "")
        }
        persistConnectionState(
            userId = userId,
            provider = provider,
            status = ConnectionStatus.DISCONNECTED,
            accountName = null,
            accountEmail = null,
            scopes = emptyList(),
            syncStatus = "Disconnected",
            lastSyncedAt = null
        )
    }

    private suspend fun persistConnectionState(
        userId: String,
        provider: String,
        status: ConnectionStatus,
        accountName: String?,
        accountEmail: String?,
        scopes: List<String>,
        syncStatus: String,
        lastSyncedAt: Long?
    ) {
        val now = System.currentTimeMillis()
        val existing = _connections.value.firstOrNull { it.provider == provider }
            ?: defaultCatalog().first { it.provider == provider }
        val updatedItem = existing.copy(
            id = "${userId}_$provider",
            status = status,
            accountName = accountName,
            accountEmail = accountEmail,
            scopes = if (scopes.isNotEmpty()) scopes else existing.scopes,
            syncStatus = syncStatus,
            lastSyncedAt = lastSyncedAt
        )
        roomDb.connectionDao().upsertConnection(toEntity(userId, updatedItem, now))
        _connections.value = _connections.value.map { if (it.provider == provider) updatedItem else it }

        val token = authManager.ensureValidAccessToken() ?: return
        val statusDb = when (status) {
            ConnectionStatus.CONNECTED -> "connected"
            ConnectionStatus.REAUTH_REQUIRED -> "reauth_required"
            ConnectionStatus.NOT_CONFIGURED -> "not_configured"
            ConnectionStatus.DISCONNECTED -> "disconnected"
        }
        val payload = JSONObject().apply {
            put("id", "${userId}_$provider")
            put("user_id", userId)
            put("provider", provider)
            if (accountName != null) put("external_account_name", accountName) else put("external_account_name", JSONObject.NULL)
            if (accountEmail != null) put("external_account_email", accountEmail) else put("external_account_email", JSONObject.NULL)
            put("status", statusDb)
            put("scopes", JSONArray(updatedItem.scopes))
            put("sync_status", syncStatus)
            if (lastSyncedAt != null) {
                put("last_synced_at", com.example.data.supabase.SupabaseApiClient.formatIsoTimestamp(lastSyncedAt))
            } else {
                put("last_synced_at", JSONObject.NULL)
            }
            put("updated_at", com.example.data.supabase.SupabaseApiClient.formatIsoTimestamp(now))
        }
        authManager.apiClient.upsertTableRow(
            accessToken = token,
            table = "connected_accounts",
            onConflictColumn = "user_id,provider",
            payloadJson = payload.toString()
        )
    }

    private fun mergeWithDefaults(cached: List<CachedConnectionEntity>): List<SwiftConnectedAccount> {
        val map = cached.associateBy { it.provider }
        val hasEleven = SupabaseConfigProvider.getElevenLabsKey(secureStore).isNotBlank()
        return defaultCatalog().map { base ->
            val entity = map[base.provider]
            if (entity != null) {
                base.copy(
                    id = entity.id,
                    status = com.example.data.supabase.SupabaseApiClient.parseConnectionStatus(entity.status),
                    accountName = entity.accountName,
                    accountEmail = entity.accountEmail,
                    scopes = entity.scopesCsv.split(",").filter { it.isNotBlank() }.ifEmpty { base.scopes },
                    syncStatus = entity.syncStatus,
                    lastSyncedAt = entity.lastSyncedAt
                )
            } else if (base.provider == "elevenlabs" && hasEleven) {
                base.copy(status = ConnectionStatus.CONNECTED, accountName = "API Key Saved", syncStatus = "Ready")
            } else {
                base
            }
        }
    }

    private fun toEntity(userId: String, item: SwiftConnectedAccount, updatedAt: Long): CachedConnectionEntity {
        val statusDb = when (item.status) {
            ConnectionStatus.CONNECTED -> "connected"
            ConnectionStatus.REAUTH_REQUIRED -> "reauth_required"
            ConnectionStatus.NOT_CONFIGURED -> "not_configured"
            ConnectionStatus.DISCONNECTED -> "disconnected"
        }
        return CachedConnectionEntity(
            id = "${userId}_${item.provider}",
            userId = userId,
            provider = item.provider,
            title = item.title,
            description = item.description,
            status = statusDb,
            accountName = item.accountName,
            accountEmail = item.accountEmail,
            scopesCsv = item.scopes.joinToString(","),
            syncStatus = item.syncStatus,
            lastSyncedAt = item.lastSyncedAt,
            updatedAt = updatedAt
        )
    }
}
