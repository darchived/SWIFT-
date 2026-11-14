package com.example.data.supabase

import android.util.Base64
import com.example.data.model.ConnectionStatus
import com.example.data.model.SwiftAccountStats
import com.example.data.model.SwiftConnectedAccount
import com.example.data.model.SwiftPrivacySettings
import com.example.data.model.SwiftUserProfile
import com.example.data.model.SwiftVoicePreferences
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

data class SupabaseSession(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtEpochSec: Long,
    val userId: String,
    val email: String,
    val emailVerified: Boolean,
    val provider: String = "email"
)

data class SupabaseUserIdentity(
    val id: String,
    val provider: String,
    val email: String?,
    val name: String?
)

sealed class ApiOutcome<out T> {
    data class Success<T>(val data: T) : ApiOutcome<T>()
    data class Failure(
        val message: String,
        val code: Int = -1,
        val errorCode: String? = null,
        val isNetworkError: Boolean = false,
        val isRateLimited: Boolean = false
    ) : ApiOutcome<Nothing>()
}

/**
 * Typed REST client wrapping Supabase GoTrue (/auth/v1), PostgREST (/rest/v1),
 * Postgres RPCs, and Storage (/storage/v1). Never uses a service_role key or logs tokens.
 */
class SupabaseApiClient(
    private val configProvider: () -> SupabaseRuntimeConfig,
    private val transport: SupabaseHttpTransport = OkHttpSupabaseTransport()
) {
    private val cfg: SupabaseRuntimeConfig
        get() = configProvider()

    private fun baseHeaders(accessToken: String? = null): MutableMap<String, String> {
        val c = cfg
        return linkedMapOf(
            "apikey" to c.anonKey,
            "Accept" to "application/json"
        ).apply {
            if (!accessToken.isNullOrBlank()) {
                put("Authorization", "Bearer $accessToken")
            } else {
                put("Authorization", "Bearer ${c.anonKey}")
            }
        }
    }

    private fun ensureConfigured(): ApiOutcome.Failure? {
        val c = cfg
        return if (!c.isConfigured) {
            ApiOutcome.Failure(
                message = "Supabase authentication backend is not configured. Set SUPABASE_URL and SUPABASE_ANON_KEY in AI Studio Secrets or Supabase Setup.",
                code = 0,
                errorCode = "not_configured"
            )
        } else null
    }

    private fun mapError(response: SupabaseHttpResponse, fallback: String): ApiOutcome.Failure {
        if (response.isNetworkError) {
            return ApiOutcome.Failure(
                message = "No network connection available. Check your connection and try again.",
                code = -1,
                errorCode = "network_error",
                isNetworkError = true
            )
        }
        val json = try { JSONObject(response.body) } catch (_: Exception) { null }
        val rawCode = json?.optString("error_code", "").orEmpty()
            .ifBlank { json?.optString("code", "").orEmpty() }
            .ifBlank { json?.optString("error", "").orEmpty() }
        val rawMsg = json?.optString("msg", "").orEmpty()
            .ifBlank { json?.optString("message", "").orEmpty() }
            .ifBlank { json?.optString("error_description", "").orEmpty() }
            .ifBlank { json?.optString("hint", "").orEmpty() }
            .ifBlank { fallback }

        val friendly = when {
            response.code == 429 || rawCode == "over_email_send_rate_limit" || rawCode == "over_request_rate_limit" ->
                "Too many requests. Please wait a minute before requesting another code."
            rawCode == "otp_expired" || rawMsg.contains("expired", ignoreCase = true) ->
                "That verification code has expired. Tap Resend Code for a fresh one."
            rawCode == "invalid_credentials" || rawMsg.contains("Invalid login credentials", ignoreCase = true) ->
                "Incorrect email/username or password."
            rawMsg.contains("USERNAME_COOLDOWN_ACTIVE", ignoreCase = true) ->
                "Username can only be changed once every 30 days."
            rawMsg.contains("USERNAME_TAKEN", ignoreCase = true) ->
                "That username is already taken. Please choose another."
            rawCode == "user_already_exists" || rawMsg.contains("already registered", ignoreCase = true) ->
                "An account with this email already exists. Please log in instead."
            rawCode == "email_not_confirmed" ->
                "Email verification is required before signing in."
            rawMsg.contains("Token has expired or is invalid", ignoreCase = true) ->
                "Invalid or expired verification code. Please check the code in your email."
            else -> rawMsg
        }
        return ApiOutcome.Failure(
            message = friendly,
            code = response.code,
            errorCode = rawCode.ifBlank { null },
            isNetworkError = false,
            isRateLimited = response.code == 429 || rawCode.contains("rate_limit", ignoreCase = true)
        )
    }

    // ------------------------------------------------------------------------
    // AUTHENTICATION (/auth/v1)
    // ------------------------------------------------------------------------

    suspend fun signUpWithEmailOtp(
        email: String,
        password: String,
        username: String,
        displayName: String
    ): ApiOutcome<SupabaseSession?> {
        ensureConfigured()?.let { return it }
        val payload = JSONObject().apply {
            put("email", email)
            put("password", password)
            put("data", JSONObject().apply {
                put("username", username)
                put("display_name", displayName)
            })
        }
        val headers = baseHeaders().apply { put("Content-Type", "application/json") }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/auth/v1/signup",
            headers = headers,
            bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        )
        if (!res.isSuccessful) return mapError(res, "Unable to create account.")
        val json = try { JSONObject(res.body) } catch (_: Exception) { JSONObject() }
        // If session is null, email confirmation / OTP is required (expected secure default)
        return ApiOutcome.Success(parseSessionOrNull(json))
    }

    suspend fun verifyEmailOtp(
        email: String,
        token: String,
        type: String // "signup", "email", "recovery", "email_change"
    ): ApiOutcome<SupabaseSession> {
        ensureConfigured()?.let { return it }
        val payload = JSONObject().apply {
            put("email", email)
            put("token", token.trim())
            put("type", type)
        }
        val headers = baseHeaders().apply { put("Content-Type", "application/json") }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/auth/v1/verify",
            headers = headers,
            bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        )
        if (!res.isSuccessful) return mapError(res, "Invalid or expired verification code.")
        val json = try { JSONObject(res.body) } catch (_: Exception) { null }
            ?: return ApiOutcome.Failure("Invalid response from verification server.", res.code)
        val session = parseSessionOrNull(json)
            ?: return ApiOutcome.Failure("Verification did not return an active session.", res.code)
        return ApiOutcome.Success(session)
    }

    suspend fun resendOtp(email: String, type: String): ApiOutcome<Unit> {
        ensureConfigured()?.let { return it }
        val payload = JSONObject().apply {
            put("type", type)
            put("email", email)
        }
        val headers = baseHeaders().apply { put("Content-Type", "application/json") }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/auth/v1/resend",
            headers = headers,
            bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        )
        return if (res.isSuccessful) ApiOutcome.Success(Unit) else mapError(res, "Could not resend verification code.")
    }

    suspend fun signInWithPassword(email: String, password: String): ApiOutcome<SupabaseSession> {
        ensureConfigured()?.let { return it }
        val payload = JSONObject().apply {
            put("email", email)
            put("password", password)
        }
        val headers = baseHeaders().apply { put("Content-Type", "application/json") }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/auth/v1/token?grant_type=password",
            headers = headers,
            bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        )
        if (!res.isSuccessful) return mapError(res, "Incorrect email or password.")
        val json = try { JSONObject(res.body) } catch (_: Exception) { null }
            ?: return ApiOutcome.Failure("Malformed authentication response.", res.code)
        val session = parseSessionOrNull(json)
            ?: return ApiOutcome.Failure("Authentication succeeded without session token.", res.code)
        return ApiOutcome.Success(session)
    }

    suspend fun sendLoginEmailOtp(email: String): ApiOutcome<Unit> {
        ensureConfigured()?.let { return it }
        val payload = JSONObject().apply {
            put("email", email)
            put("create_user", false)
        }
        val headers = baseHeaders().apply { put("Content-Type", "application/json") }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/auth/v1/otp",
            headers = headers,
            bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        )
        return if (res.isSuccessful) ApiOutcome.Success(Unit) else mapError(res, "Failed to dispatch login verification email.")
    }

    suspend fun sendRecoveryOtp(email: String): ApiOutcome<Unit> {
        ensureConfigured()?.let { return it }
        val payload = JSONObject().apply {
            put("email", email)
        }
        val headers = baseHeaders().apply { put("Content-Type", "application/json") }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/auth/v1/recover",
            headers = headers,
            bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        )
        return if (res.isSuccessful) ApiOutcome.Success(Unit) else mapError(res, "Could not send password recovery email.")
    }

    suspend fun signInWithGoogleIdToken(idToken: String, rawNonce: String? = null): ApiOutcome<SupabaseSession> {
        ensureConfigured()?.let { return it }
        val payload = JSONObject().apply {
            put("provider", "google")
            put("id_token", idToken)
            if (!rawNonce.isNullOrBlank()) put("nonce", rawNonce)
        }
        val headers = baseHeaders().apply { put("Content-Type", "application/json") }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/auth/v1/token?grant_type=id_token",
            headers = headers,
            bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        )
        if (!res.isSuccessful) return mapError(res, "Google sign-in validation failed on Supabase.")
        val json = try { JSONObject(res.body) } catch (_: Exception) { null }
            ?: return ApiOutcome.Failure("Invalid Google authentication response.", res.code)
        val session = parseSessionOrNull(json)
            ?: return ApiOutcome.Failure("Google sign-in did not yield a session.", res.code)
        return ApiOutcome.Success(session)
    }

    fun buildOAuthPkceUrl(
        provider: String,
        codeVerifier: String,
        redirectTo: String = cfg.redirectUri,
        scopes: String? = null
    ): String? {
        if (!cfg.isConfigured) return null
        val digest = MessageDigest.getInstance("SHA-256").digest(codeVerifier.toByteArray(Charsets.US_ASCII))
        val challenge = Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        val sb = StringBuilder("${cfg.url}/auth/v1/authorize")
            .append("?provider=").append(URLEncoder.encode(provider, "UTF-8"))
            .append("&redirect_to=").append(URLEncoder.encode(redirectTo, "UTF-8"))
            .append("&code_challenge=").append(URLEncoder.encode(challenge, "UTF-8"))
            .append("&code_challenge_method=s256")
        if (!scopes.isNullOrBlank()) {
            sb.append("&scopes=").append(URLEncoder.encode(scopes, "UTF-8"))
        }
        return sb.toString()
    }

    suspend fun exchangePkceCode(authCode: String, codeVerifier: String): ApiOutcome<SupabaseSession> {
        ensureConfigured()?.let { return it }
        val payload = JSONObject().apply {
            put("auth_code", authCode)
            put("code_verifier", codeVerifier)
        }
        val headers = baseHeaders().apply { put("Content-Type", "application/json") }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/auth/v1/token?grant_type=pkce",
            headers = headers,
            bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        )
        if (!res.isSuccessful) return mapError(res, "OAuth PKCE code exchange failed.")
        val json = try { JSONObject(res.body) } catch (_: Exception) { null }
            ?: return ApiOutcome.Failure("Invalid PKCE exchange response.", res.code)
        val session = parseSessionOrNull(json)
            ?: return ApiOutcome.Failure("PKCE exchange returned no session.", res.code)
        return ApiOutcome.Success(session)
    }

    suspend fun refreshSession(refreshToken: String): ApiOutcome<SupabaseSession> {
        ensureConfigured()?.let { return it }
        val payload = JSONObject().apply { put("refresh_token", refreshToken) }
        val headers = baseHeaders().apply { put("Content-Type", "application/json") }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/auth/v1/token?grant_type=refresh_token",
            headers = headers,
            bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        )
        if (!res.isSuccessful) return mapError(res, "Session expired. Please log in again.")
        val json = try { JSONObject(res.body) } catch (_: Exception) { null }
            ?: return ApiOutcome.Failure("Malformed session refresh response.", res.code)
        val session = parseSessionOrNull(json)
            ?: return ApiOutcome.Failure("Refresh returned empty session.", res.code)
        return ApiOutcome.Success(session)
    }

    suspend fun fetchUserIdentities(accessToken: String): ApiOutcome<List<SupabaseUserIdentity>> {
        ensureConfigured()?.let { return it }
        val res = transport.execute(
            method = "GET",
            url = "${cfg.url}/auth/v1/user",
            headers = baseHeaders(accessToken)
        )
        if (!res.isSuccessful) return mapError(res, "Could not inspect linked auth identities.")
        val json = try { JSONObject(res.body) } catch (_: Exception) { JSONObject() }
        val arr = json.optJSONArray("identities") ?: JSONArray()
        val list = mutableListOf<SupabaseUserIdentity>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val data = item.optJSONObject("identity_data")
            list.add(
                SupabaseUserIdentity(
                    id = item.optString("id", ""),
                    provider = item.optString("provider", ""),
                    email = data?.optString("email", "").orEmpty().ifBlank { null },
                    name = data?.optString("full_name", "").orEmpty()
                        .ifBlank { data?.optString("name", "").orEmpty() }
                        .ifBlank { null }
                )
            )
        }
        return ApiOutcome.Success(list)
    }

    suspend fun updateAuthUser(
        accessToken: String,
        newPassword: String? = null,
        newEmail: String? = null
    ): ApiOutcome<Unit> {
        ensureConfigured()?.let { return it }
        val payload = JSONObject().apply {
            if (!newPassword.isNullOrBlank()) put("password", newPassword)
            if (!newEmail.isNullOrBlank()) put("email", newEmail)
        }
        val headers = baseHeaders(accessToken).apply { put("Content-Type", "application/json") }
        val res = transport.execute(
            method = "PUT",
            url = "${cfg.url}/auth/v1/user",
            headers = headers,
            bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        )
        return if (res.isSuccessful) ApiOutcome.Success(Unit) else mapError(res, "Failed to update account credentials.")
    }

    suspend fun logout(accessToken: String): ApiOutcome<Unit> {
        ensureConfigured()?.let { return it }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/auth/v1/logout",
            headers = baseHeaders(accessToken),
            bodyBytes = ByteArray(0)
        )
        return if (res.isSuccessful || res.code == 401) ApiOutcome.Success(Unit) else mapError(res, "Logout error.")
    }

    // ------------------------------------------------------------------------
    // POSTGRES RPCs (/rest/v1/rpc/...)
    // ------------------------------------------------------------------------

    suspend fun checkUsernameAvailable(username: String): ApiOutcome<Boolean> {
        ensureConfigured()?.let { return it }
        val payload = JSONObject().apply { put("requested_username", username.trim()) }
        val headers = baseHeaders().apply { put("Content-Type", "application/json") }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/rest/v1/rpc/check_username_available",
            headers = headers,
            bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        )
        if (!res.isSuccessful) return mapError(res, "Could not verify username availability.")
        val available = res.body.trim().equals("true", ignoreCase = true)
        return ApiOutcome.Success(available)
    }

    suspend fun lookupLoginEmail(identifier: String): ApiOutcome<String?> {
        ensureConfigured()?.let { return it }
        val payload = JSONObject().apply { put("identifier", identifier.trim()) }
        val headers = baseHeaders().apply { put("Content-Type", "application/json") }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/rest/v1/rpc/lookup_login_email",
            headers = headers,
            bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        )
        if (!res.isSuccessful) return mapError(res, "Unable to resolve account username.")
        val cleaned = res.body.trim().removeSurrounding("\"")
        return ApiOutcome.Success(if (cleaned == "null" || cleaned.isBlank()) null else cleaned)
    }

    suspend fun createInitialProfile(
        accessToken: String,
        username: String,
        displayName: String?,
        builtinAvatarId: String,
        avatarUrl: String?,
        avatarType: String
    ): ApiOutcome<SwiftUserProfile> {
        ensureConfigured()?.let { return it }
        val payload = JSONObject().apply {
            put("p_username", username.trim())
            put("p_display_name", displayName?.trim()?.ifBlank { username.trim() } ?: username.trim())
            put("p_builtin_avatar_id", builtinAvatarId)
            if (avatarUrl != null) put("p_avatar_url", avatarUrl) else put("p_avatar_url", JSONObject.NULL)
            put("p_avatar_type", avatarType)
        }
        val headers = baseHeaders(accessToken).apply { put("Content-Type", "application/json") }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/rest/v1/rpc/create_initial_profile",
            headers = headers,
            bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        )
        if (!res.isSuccessful) return mapError(res, "Failed to create profile.")
        val json = try { JSONObject(res.body) } catch (_: Exception) { null }
            ?: return ApiOutcome.Failure("Malformed profile response.", res.code)
        return ApiOutcome.Success(parseProfileJson(json))
    }

    suspend fun changeUsernameAndResetStats(
        accessToken: String,
        newUsername: String
    ): ApiOutcome<Pair<SwiftUserProfile, SwiftAccountStats>> {
        ensureConfigured()?.let { return it }
        val payload = JSONObject().apply { put("new_username", newUsername.trim()) }
        val headers = baseHeaders(accessToken).apply { put("Content-Type", "application/json") }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/rest/v1/rpc/change_username_and_reset_stats",
            headers = headers,
            bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        )
        if (!res.isSuccessful) return mapError(res, "Username update rejected by server.")
        val json = try { JSONObject(res.body) } catch (_: Exception) { null }
            ?: return ApiOutcome.Failure("Invalid username update response.", res.code)
        val profile = parseProfileJson(json.getJSONObject("profile"))
        val stats = parseStatsJson(json.getJSONObject("statistics"))
        return ApiOutcome.Success(Pair(profile, stats))
    }

    suspend fun deleteMyAccount(accessToken: String): ApiOutcome<Unit> {
        ensureConfigured()?.let { return it }
        val headers = baseHeaders(accessToken).apply { put("Content-Type", "application/json") }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/rest/v1/rpc/delete_my_account",
            headers = headers,
            bodyBytes = "{}".toByteArray(Charsets.UTF_8)
        )
        return if (res.isSuccessful) ApiOutcome.Success(Unit) else mapError(res, "Account deletion failed.")
    }

    // ------------------------------------------------------------------------
    // POSTGREST TABLES (/rest/v1/...)
    // ------------------------------------------------------------------------

    suspend fun fetchProfile(accessToken: String, userId: String): ApiOutcome<SwiftUserProfile?> {
        ensureConfigured()?.let { return it }
        val res = transport.execute(
            method = "GET",
            url = "${cfg.url}/rest/v1/profiles?id=eq.$userId&select=*",
            headers = baseHeaders(accessToken)
        )
        if (!res.isSuccessful) return mapError(res, "Failed to load profile.")
        val arr = try { JSONArray(res.body) } catch (_: Exception) { JSONArray() }
        return ApiOutcome.Success(if (arr.length() > 0) parseProfileJson(arr.getJSONObject(0)) else null)
    }

    suspend fun updateProfileCustomization(accessToken: String, profile: SwiftUserProfile): ApiOutcome<SwiftUserProfile> {
        ensureConfigured()?.let { return it }
        val payload = JSONObject().apply {
            put("display_name", profile.displayName)
            put("bio", profile.bio)
            put("avatar_type", profile.avatarType)
            put("builtin_avatar_id", profile.builtinAvatarId)
            if (profile.avatarUrl != null) put("avatar_url", profile.avatarUrl) else put("avatar_url", JSONObject.NULL)
            put("avatar_bg_hex", profile.avatarBgHex)
            put("avatar_accent_hex", profile.avatarAccentHex)
            put("avatar_decoration", profile.avatarDecoration)
            put("profile_theme", profile.profileTheme)
            put("updated_at", formatIsoTimestamp(profile.updatedAt))
        }
        val headers = baseHeaders(accessToken).apply {
            put("Content-Type", "application/json")
            put("Prefer", "return=representation")
        }
        val res = transport.execute(
            method = "PATCH",
            url = "${cfg.url}/rest/v1/profiles?id=eq.${profile.userId}",
            headers = headers,
            bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        )
        if (!res.isSuccessful) return mapError(res, "Failed to update profile.")
        val arr = try { JSONArray(res.body) } catch (_: Exception) { JSONArray() }
        val parsed = if (arr.length() > 0) parseProfileJson(arr.getJSONObject(0)) else profile
        return ApiOutcome.Success(parsed)
    }

    suspend fun fetchPreferences(
        accessToken: String,
        userId: String
    ): ApiOutcome<Triple<String, SwiftPrivacySettings, SwiftVoicePreferences>?> {
        ensureConfigured()?.let { return it }
        val res = transport.execute(
            method = "GET",
            url = "${cfg.url}/rest/v1/user_preferences?user_id=eq.$userId&select=*",
            headers = baseHeaders(accessToken)
        )
        if (!res.isSuccessful) return mapError(res, "Failed to fetch preferences.")
        val arr = try { JSONArray(res.body) } catch (_: Exception) { JSONArray() }
        if (arr.length() == 0) return ApiOutcome.Success(null)
        val obj = arr.getJSONObject(0)
        val theme = obj.optString("theme_mode", "dark")
        val privacy = SwiftPrivacySettings(
            profileVisibility = obj.optString("privacy_profile_visibility", "private"),
            showStats = obj.optBoolean("privacy_show_stats", true),
            showBio = obj.optBoolean("privacy_show_bio", true),
            chatHistoryCloudSync = obj.optBoolean("privacy_chat_history_cloud_sync", true),
            saveLongTermMemory = obj.optBoolean("privacy_save_memory", true),
            allowDiagnostics = obj.optBoolean("privacy_allow_diagnostics", false)
        )
        val voice = SwiftVoicePreferences(
            provider = obj.optString("voice_provider", "android_tts"),
            voiceId = obj.optString("voice_id", "default_male"),
            voiceName = obj.optString("voice_name", "Deep Masculine Default"),
            gender = obj.optString("voice_gender", "male"),
            style = obj.optString("voice_style", "Natural"),
            speed = obj.optDouble("voice_speed", 1.0).toFloat(),
            pitch = obj.optDouble("voice_pitch", 0.58).toFloat(),
            volume = obj.optDouble("voice_volume", 1.0).toFloat(),
            languageCode = obj.optString("voice_language", "en-US"),
            accentLabel = obj.optString("voice_accent", "US English"),
            elevenLabsVoiceId = obj.optString("elevenlabs_voice_id", "pNInz6obpgDQGcFmaJgB")
        )
        return ApiOutcome.Success(Triple(theme, privacy, voice))
    }

    suspend fun upsertPreferences(
        accessToken: String,
        userId: String,
        themeMode: String,
        reducedMotion: Boolean,
        privacy: SwiftPrivacySettings,
        voice: SwiftVoicePreferences
    ): ApiOutcome<Unit> {
        ensureConfigured()?.let { return it }
        val payload = JSONObject().apply {
            put("user_id", userId)
            put("theme_mode", themeMode)
            put("reduced_motion", reducedMotion)
            put("privacy_profile_visibility", privacy.profileVisibility)
            put("privacy_show_stats", privacy.showStats)
            put("privacy_show_bio", privacy.showBio)
            put("privacy_chat_history_cloud_sync", privacy.chatHistoryCloudSync)
            put("privacy_save_memory", privacy.saveLongTermMemory)
            put("privacy_allow_diagnostics", privacy.allowDiagnostics)
            put("voice_provider", voice.provider)
            put("voice_id", voice.voiceId)
            put("voice_name", voice.voiceName)
            put("voice_gender", voice.gender)
            put("voice_style", voice.style)
            put("voice_speed", voice.speed.toDouble())
            put("voice_pitch", voice.pitch.toDouble())
            put("voice_volume", voice.volume.toDouble())
            put("voice_language", voice.languageCode)
            put("voice_accent", voice.accentLabel)
            put("elevenlabs_voice_id", voice.elevenLabsVoiceId)
            put("updated_at", formatIsoTimestamp(System.currentTimeMillis()))
        }
        val headers = baseHeaders(accessToken).apply {
            put("Content-Type", "application/json")
            put("Prefer", "resolution=merge-duplicates")
        }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/rest/v1/user_preferences?on_conflict=user_id",
            headers = headers,
            bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        )
        return if (res.isSuccessful) ApiOutcome.Success(Unit) else mapError(res, "Failed to sync preferences.")
    }

    suspend fun fetchStats(accessToken: String, userId: String): ApiOutcome<SwiftAccountStats?> {
        ensureConfigured()?.let { return it }
        val res = transport.execute(
            method = "GET",
            url = "${cfg.url}/rest/v1/account_statistics?user_id=eq.$userId&select=*",
            headers = baseHeaders(accessToken)
        )
        if (!res.isSuccessful) return mapError(res, "Failed to load account statistics.")
        val arr = try { JSONArray(res.body) } catch (_: Exception) { JSONArray() }
        return ApiOutcome.Success(if (arr.length() > 0) parseStatsJson(arr.getJSONObject(0)) else null)
    }

    suspend fun upsertStats(accessToken: String, userId: String, stats: SwiftAccountStats): ApiOutcome<Unit> {
        ensureConfigured()?.let { return it }
        val payload = JSONObject().apply {
            put("user_id", userId)
            put("commands_count", stats.commandsCount)
            put("conversation_count", stats.conversationCount)
            put("message_count", stats.messageCount)
            put("activity_count", stats.activityCount)
            put("days_active", stats.daysActive)
            put("hours_saved", stats.hoursSaved)
            put("daily_commands", stats.dailyCommands)
            if (stats.statsResetAt != null) put("stats_reset_at", formatIsoTimestamp(stats.statsResetAt))
            put("updated_at", formatIsoTimestamp(System.currentTimeMillis()))
        }
        val headers = baseHeaders(accessToken).apply {
            put("Content-Type", "application/json")
            put("Prefer", "resolution=merge-duplicates")
        }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/rest/v1/account_statistics?on_conflict=user_id",
            headers = headers,
            bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        )
        return if (res.isSuccessful) ApiOutcome.Success(Unit) else mapError(res, "Failed to sync statistics.")
    }

    suspend fun upsertTableRow(
        accessToken: String,
        table: String,
        onConflictColumn: String,
        payloadJson: String
    ): ApiOutcome<Unit> {
        ensureConfigured()?.let { return it }
        val headers = baseHeaders(accessToken).apply {
            put("Content-Type", "application/json")
            put("Prefer", "resolution=merge-duplicates")
        }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/rest/v1/$table?on_conflict=$onConflictColumn",
            headers = headers,
            bodyBytes = payloadJson.toByteArray(Charsets.UTF_8)
        )
        return if (res.isSuccessful) ApiOutcome.Success(Unit) else mapError(res, "Failed to sync $table.")
    }

    suspend fun fetchTableRows(
        accessToken: String,
        queryPath: String
    ): ApiOutcome<JSONArray> {
        ensureConfigured()?.let { return it }
        val res = transport.execute(
            method = "GET",
            url = "${cfg.url}/rest/v1/$queryPath",
            headers = baseHeaders(accessToken)
        )
        if (!res.isSuccessful) return mapError(res, "Failed to fetch $queryPath.")
        val arr = try { JSONArray(res.body) } catch (_: Exception) { JSONArray() }
        return ApiOutcome.Success(arr)
    }

    suspend fun deleteTableRow(
        accessToken: String,
        filterPath: String
    ): ApiOutcome<Unit> {
        ensureConfigured()?.let { return it }
        val res = transport.execute(
            method = "DELETE",
            url = "${cfg.url}/rest/v1/$filterPath",
            headers = baseHeaders(accessToken)
        )
        return if (res.isSuccessful) ApiOutcome.Success(Unit) else mapError(res, "Failed to delete $filterPath.")
    }

    // ------------------------------------------------------------------------
    // STORAGE (/storage/v1) FOR CUSTOM AVATARS
    // ------------------------------------------------------------------------

    suspend fun uploadAvatarBytes(
        accessToken: String,
        userId: String,
        bytes: ByteArray,
        mimeType: String = "image/jpeg"
    ): ApiOutcome<String> {
        ensureConfigured()?.let { return it }
        val objectPath = "$userId/avatar.jpg"
        val headers = baseHeaders(accessToken).apply {
            put("Content-Type", mimeType)
            put("x-upsert", "true")
        }
        val res = transport.execute(
            method = "POST",
            url = "${cfg.url}/storage/v1/object/avatars/$objectPath",
            headers = headers,
            bodyBytes = bytes,
            contentType = mimeType
        )
        return if (res.isSuccessful) ApiOutcome.Success(objectPath) else mapError(res, "Avatar upload failed.")
    }

    suspend fun downloadAvatarBytes(accessToken: String, objectPath: String): ApiOutcome<ByteArray> {
        ensureConfigured()?.let { return it }
        val res = transport.execute(
            method = "GET",
            url = "${cfg.url}/storage/v1/object/avatars/$objectPath",
            headers = baseHeaders(accessToken)
        )
        return if (res.isSuccessful) ApiOutcome.Success(res.bytes) else mapError(res, "Could not download avatar.")
    }

    suspend fun deleteAvatarObject(accessToken: String, objectPath: String): ApiOutcome<Unit> {
        ensureConfigured()?.let { return it }
        val res = transport.execute(
            method = "DELETE",
            url = "${cfg.url}/storage/v1/object/avatars/$objectPath",
            headers = baseHeaders(accessToken)
        )
        return if (res.isSuccessful || res.code == 404) ApiOutcome.Success(Unit) else mapError(res, "Could not remove avatar.")
    }

    // ------------------------------------------------------------------------
    // JSON PARSERS & PKCE / TIMESTAMP HELPERS
    // ------------------------------------------------------------------------

    private fun parseSessionOrNull(json: JSONObject): SupabaseSession? {
        val access = json.optString("access_token", "").ifBlank { return null }
        val refresh = json.optString("refresh_token", "")
        val expiresIn = json.optLong("expires_in", 3600L)
        val expiresAt = json.optLong("expires_at", (System.currentTimeMillis() / 1000L) + expiresIn)
        val userObj = json.optJSONObject("user") ?: JSONObject()
        val uid = userObj.optString("id", "").ifBlank { return null }
        val email = userObj.optString("email", "")
        val verified = !userObj.isNull("email_confirmed_at") &&
            userObj.optString("email_confirmed_at", "").isNotBlank()
        val provider = userObj.optJSONObject("app_metadata")?.optString("provider", "email") ?: "email"
        return SupabaseSession(
            accessToken = access,
            refreshToken = refresh,
            expiresAtEpochSec = expiresAt,
            userId = uid,
            email = email,
            emailVerified = verified,
            provider = provider
        )
    }

    private fun parseProfileJson(obj: JSONObject): SwiftUserProfile {
        return SwiftUserProfile(
            userId = obj.optString("id", ""),
            username = obj.optString("username", ""),
            displayName = obj.optString("display_name", obj.optString("username", "Swift User")),
            email = obj.optString("email", ""),
            emailVerified = obj.optBoolean("email_verified", false),
            bio = obj.optString("bio", "Using SWIFT AI on Android"),
            avatarType = obj.optString("avatar_type", "builtin"),
            builtinAvatarId = obj.optString("builtin_avatar_id", "neural_core"),
            avatarUrl = if (obj.isNull("avatar_url")) null else obj.optString("avatar_url").ifBlank { null },
            avatarBgHex = obj.optString("avatar_bg_hex", "#1E293B"),
            avatarAccentHex = obj.optString("avatar_accent_hex", "#38BDF8"),
            avatarDecoration = obj.optString("avatar_decoration", "Pulse Ring"),
            profileTheme = obj.optString("profile_theme", "Midnight Slate"),
            lastUsernameChangeAt = parseIsoTimestamp(obj.optString("last_username_change_at", "")),
            createdAt = parseIsoTimestamp(obj.optString("created_at", "")) ?: System.currentTimeMillis(),
            updatedAt = parseIsoTimestamp(obj.optString("updated_at", "")) ?: System.currentTimeMillis()
        )
    }

    private fun parseStatsJson(obj: JSONObject): SwiftAccountStats {
        return SwiftAccountStats(
            commandsCount = obj.optLong("commands_count", 0L),
            conversationCount = obj.optLong("conversation_count", 0L),
            messageCount = obj.optLong("message_count", 0L),
            activityCount = obj.optLong("activity_count", 0L),
            daysActive = obj.optLong("days_active", 0L),
            hoursSaved = obj.optDouble("hours_saved", 0.0),
            dailyCommands = obj.optLong("daily_commands", 0L),
            statsResetAt = parseIsoTimestamp(obj.optString("stats_reset_at", ""))
        )
    }

    companion object {
        fun generatePkceVerifier(): String {
            val bytes = ByteArray(48)
            SecureRandom().nextBytes(bytes)
            return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        }

        fun formatIsoTimestamp(epochMs: Long): String {
            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            sdf.timeZone = TimeZone.getTimeZone("UTC")
            return sdf.format(java.util.Date(epochMs))
        }

        fun parseIsoTimestamp(raw: String?): Long? {
            if (raw.isNullOrBlank() || raw == "null") return null
            val patterns = listOf(
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                "yyyy-MM-dd'T'HH:mm:ss'Z'",
                "yyyy-MM-dd'T'HH:mm:ssXXX",
                "yyyy-MM-dd'T'HH:mm:ss.SSSXXX"
            )
            for (pattern in patterns) {
                try {
                    val sdf = SimpleDateFormat(pattern, Locale.US)
                    sdf.timeZone = TimeZone.getTimeZone("UTC")
                    val parsed = sdf.parse(raw.replace("+00:00", "Z"))
                    if (parsed != null) return parsed.time
                } catch (_: Exception) {
                }
            }
            return null
        }

        fun parseConnectionStatus(raw: String): ConnectionStatus {
            return when (raw.lowercase(Locale.ROOT)) {
                "connected" -> ConnectionStatus.CONNECTED
                "reauth_required" -> ConnectionStatus.REAUTH_REQUIRED
                "not_configured" -> ConnectionStatus.NOT_CONFIGURED
                else -> ConnectionStatus.DISCONNECTED
            }
        }
    }
}
