package com.example.data.auth

import android.content.Context
import android.net.Uri
import android.util.Patterns
import com.example.data.local.SwiftRoomDatabase
import com.example.data.model.SwiftUserProfile
import com.example.data.supabase.ApiOutcome
import com.example.data.supabase.OkHttpSupabaseTransport
import com.example.data.supabase.SupabaseApiClient
import com.example.data.supabase.SupabaseConfigProvider
import com.example.data.supabase.SupabaseHttpTransport
import com.example.data.supabase.SupabaseSession
import com.example.data.supabase.SwiftSecureStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

sealed class AuthResult {
    data class Success(val userId: String, val email: String, val name: String, val message: String) : AuthResult()
    data class Error(val message: String) : AuthResult()
}

enum class OtpPurpose(val supabaseType: String, val title: String) {
    SIGNUP("signup", "Verify your email"),
    LOGIN_MFA("email", "Confirm login verification"),
    RECOVERY("recovery", "Verify password recovery"),
    EMAIL_CHANGE("email_change", "Confirm new email")
}

data class PendingOtpChallenge(
    val email: String,
    val purpose: OtpPurpose,
    val pendingUsername: String = "",
    val pendingDisplayName: String = "",
    val sentAtEpochMs: Long = System.currentTimeMillis()
)

sealed class AuthFlowOutcome {
    data class Authenticated(
        val session: SupabaseSession,
        val profile: SwiftUserProfile?,
        val isNewUser: Boolean,
        val message: String
    ) : AuthFlowOutcome()

    data class NeedsOtpVerification(
        val challenge: PendingOtpChallenge,
        val message: String
    ) : AuthFlowOutcome()

    data class NeedsGoogleProfileSetup(
        val session: SupabaseSession,
        val suggestedDisplayName: String,
        val suggestedEmail: String
    ) : AuthFlowOutcome()

    data class MessageSuccess(val message: String) : AuthFlowOutcome()
    data class Error(val message: String, val isRateLimited: Boolean = false) : AuthFlowOutcome()
}

data class UserSession(
    val userId: String,
    val email: String,
    val name: String,
    val username: String = "",
    val emailVerified: Boolean = false,
    val provider: String = "email"
)

/**
 * Real Supabase-backed Authentication Manager for SWIFT.
 * - Zero fake verification codes, zero local backdoors, zero plaintext passwords stored.
 * - Tokens persisted exclusively inside hardware-backed Android Keystore AES-GCM store.
 */
class SwiftAuthManager(
    private val context: Context,
    private val secureStore: SwiftSecureStore = SwiftSecureStore(context),
    private val transport: SupabaseHttpTransport = OkHttpSupabaseTransport(),
    private val roomDb: SwiftRoomDatabase = SwiftRoomDatabase.getInstance(context)
) {
    companion object {
        private const val KEY_ACCESS = "sb_access_token"
        private const val KEY_REFRESH = "sb_refresh_token"
        private const val KEY_EXPIRES = "sb_expires_at"
        private const val KEY_UID = "sb_user_id"
        private const val KEY_EMAIL = "sb_user_email"
        private const val KEY_EMAIL_VERIFIED = "sb_email_verified"
        private const val KEY_PROVIDER = "sb_provider"
        private const val KEY_DISPLAY_NAME = "sb_display_name"
        private const val KEY_USERNAME = "sb_username"
        private const val KEY_PKCE_VERIFIER = "sb_pkce_verifier"
        private const val KEY_PKCE_PROVIDER = "sb_pkce_provider"
        private const val KEY_LAST_OTP_RESEND = "sb_last_otp_resend_ms"

        const val OTP_COOLDOWN_SECONDS = 60
        val USERNAME_REGEX = Regex("^[a-zA-Z0-9_]{3,24}$")
    }

    val apiClient = SupabaseApiClient(
        configProvider = { SupabaseConfigProvider.load(context, secureStore) },
        transport = transport
    )

    private val _sessionState = MutableStateFlow(loadStoredSupabaseSession())
    val sessionState: StateFlow<SupabaseSession?> = _sessionState.asStateFlow()

    fun isBackendConfigured(): Boolean = SupabaseConfigProvider.load(context, secureStore).isConfigured

    fun getCurrentSupabaseSession(): SupabaseSession? = _sessionState.value ?: loadStoredSupabaseSession()

    fun getActiveSession(): UserSession? {
        val sb = getCurrentSupabaseSession() ?: return null
        val displayName = secureStore.getString(KEY_DISPLAY_NAME).orEmpty()
            .ifBlank { secureStore.getString(KEY_USERNAME).orEmpty() }
            .ifBlank { sb.email.substringBefore("@").ifBlank { "SWIFT User" } }
        val username = secureStore.getString(KEY_USERNAME).orEmpty()
        return UserSession(
            userId = sb.userId,
            email = sb.email,
            name = displayName,
            username = username,
            emailVerified = sb.emailVerified,
            provider = sb.provider
        )
    }

    private fun loadStoredSupabaseSession(): SupabaseSession? {
        val access = secureStore.getString(KEY_ACCESS).orEmpty()
        val refresh = secureStore.getString(KEY_REFRESH).orEmpty()
        val uid = secureStore.getString(KEY_UID).orEmpty()
        val email = secureStore.getString(KEY_EMAIL).orEmpty()
        if (access.isBlank() || uid.isBlank()) return null
        return SupabaseSession(
            accessToken = access,
            refreshToken = refresh,
            expiresAtEpochSec = secureStore.getLong(KEY_EXPIRES, 0L),
            userId = uid,
            email = email,
            emailVerified = secureStore.getString(KEY_EMAIL_VERIFIED) == "true",
            provider = secureStore.getString(KEY_PROVIDER).orEmpty().ifBlank { "email" }
        )
    }

    fun persistSession(session: SupabaseSession, username: String? = null, displayName: String? = null) {
        secureStore.putString(KEY_ACCESS, session.accessToken)
        secureStore.putString(KEY_REFRESH, session.refreshToken)
        secureStore.putLong(KEY_EXPIRES, session.expiresAtEpochSec)
        secureStore.putString(KEY_UID, session.userId)
        secureStore.putString(KEY_EMAIL, session.email)
        secureStore.putString(KEY_EMAIL_VERIFIED, session.emailVerified.toString())
        secureStore.putString(KEY_PROVIDER, session.provider)
        if (!username.isNullOrBlank()) secureStore.putString(KEY_USERNAME, username)
        if (!displayName.isNullOrBlank()) secureStore.putString(KEY_DISPLAY_NAME, displayName)
        _sessionState.value = session
    }

    fun clearSessionLocal() {
        secureStore.clearKeys(
            listOf(
                KEY_ACCESS, KEY_REFRESH, KEY_UID, KEY_EMAIL,
                KEY_EMAIL_VERIFIED, KEY_PROVIDER, KEY_DISPLAY_NAME,
                KEY_USERNAME, KEY_PKCE_VERIFIER, KEY_PKCE_PROVIDER
            )
        )
        secureStore.putLong(KEY_EXPIRES, 0L)
        _sessionState.value = null
    }

    suspend fun clearSession() {
        val token = getCurrentSupabaseSession()?.accessToken
        if (!token.isNullOrBlank() && isBackendConfigured()) {
            apiClient.logout(token)
        }
        clearSessionLocal()
    }

    suspend fun ensureValidAccessToken(): String? {
        val current = getCurrentSupabaseSession() ?: return null
        val nowSec = System.currentTimeMillis() / 1000L
        if (current.expiresAtEpochSec > nowSec + 60L) {
            return current.accessToken
        }
        if (current.refreshToken.isBlank()) return current.accessToken
        return when (val refreshed = apiClient.refreshSession(current.refreshToken)) {
            is ApiOutcome.Success -> {
                persistSession(refreshed.data)
                refreshed.data.accessToken
            }
            is ApiOutcome.Failure -> {
                if (refreshed.isNetworkError) {
                    current.accessToken
                } else {
                    if (refreshed.code == 400 || refreshed.code == 401) {
                        clearSessionLocal()
                    }
                    null
                }
            }
        }
    }

    fun validatePasswordStrength(password: String): String? {
        if (password.length < 8) return "Password must be at least 8 characters long."
        val hasLetter = password.any { it.isLetter() }
        val hasDigit = password.any { it.isDigit() }
        if (!hasLetter || !hasDigit) {
            return "Password must include at least one letter and one number."
        }
        return null
    }

    fun validateUsername(raw: String): String? {
        val clean = raw.trim()
        if (!USERNAME_REGEX.matches(clean)) {
            return "Username must be 3-24 characters using letters, numbers, or underscores only."
        }
        return null
    }

    suspend fun startEmailSignup(
        username: String,
        email: String,
        password: String,
        confirmPassword: String
    ): AuthFlowOutcome {
        val cleanUser = username.trim()
        val cleanEmail = email.trim().lowercase()

        validateUsername(cleanUser)?.let { return AuthFlowOutcome.Error(it) }
        if (cleanEmail.isBlank() || !Patterns.EMAIL_ADDRESS.matcher(cleanEmail).matches()) {
            return AuthFlowOutcome.Error("Please enter a valid email address.")
        }
        validatePasswordStrength(password)?.let { return AuthFlowOutcome.Error(it) }
        if (password != confirmPassword) {
            return AuthFlowOutcome.Error("Passwords do not match.")
        }

        // Check username uniqueness server-side first
        when (val avail = apiClient.checkUsernameAvailable(cleanUser)) {
            is ApiOutcome.Failure -> return AuthFlowOutcome.Error(avail.message, avail.isRateLimited)
            is ApiOutcome.Success -> if (!avail.data) {
                return AuthFlowOutcome.Error("Username @$cleanUser is already taken.")
            }
        }

        return when (val signup = apiClient.signUpWithEmailOtp(cleanEmail, password, cleanUser, cleanUser)) {
            is ApiOutcome.Failure -> AuthFlowOutcome.Error(signup.message, signup.isRateLimited)
            is ApiOutcome.Success -> {
                markOtpSentNow()
                AuthFlowOutcome.NeedsOtpVerification(
                    challenge = PendingOtpChallenge(
                        email = cleanEmail,
                        purpose = OtpPurpose.SIGNUP,
                        pendingUsername = cleanUser,
                        pendingDisplayName = cleanUser
                    ),
                    message = "Verification code sent to $cleanEmail. Check your inbox."
                )
            }
        }
    }

    suspend fun startEmailOrUsernameLogin(
        identifier: String,
        password: String
    ): AuthFlowOutcome {
        val cleanId = identifier.trim()
        if (cleanId.isBlank()) return AuthFlowOutcome.Error("Enter your username or email address.")
        if (password.isBlank()) return AuthFlowOutcome.Error("Enter your password.")

        // Resolve username -> email securely on server via RPC
        val resolvedEmail = if (cleanId.contains("@")) {
            cleanId.lowercase()
        } else {
            when (val lookup = apiClient.lookupLoginEmail(cleanId)) {
                is ApiOutcome.Failure -> return AuthFlowOutcome.Error(lookup.message)
                is ApiOutcome.Success -> lookup.data
                    ?: return AuthFlowOutcome.Error("No account found for username @$cleanId.")
            }
        }

        // Step 1: Validate password strictly against Supabase Auth
        when (val pwdOutcome = apiClient.signInWithPassword(resolvedEmail, password)) {
            is ApiOutcome.Failure -> return AuthFlowOutcome.Error(pwdOutcome.message, pwdOutcome.isRateLimited)
            is ApiOutcome.Success -> {
                // Step 2: Require genuine server email OTP confirmation before granting full session
                apiClient.logout(pwdOutcome.data.accessToken)
            }
        }

        return when (val otpDispatch = apiClient.sendLoginEmailOtp(resolvedEmail)) {
            is ApiOutcome.Failure -> AuthFlowOutcome.Error(otpDispatch.message, otpDispatch.isRateLimited)
            is ApiOutcome.Success -> {
                markOtpSentNow()
                AuthFlowOutcome.NeedsOtpVerification(
                    challenge = PendingOtpChallenge(
                        email = resolvedEmail,
                        purpose = OtpPurpose.LOGIN_MFA
                    ),
                    message = "Security code sent to $resolvedEmail. Enter it to finish signing in."
                )
            }
        }
    }

    suspend fun verifyOtpAndComplete(
        challenge: PendingOtpChallenge,
        code: String
    ): AuthFlowOutcome {
        val cleanCode = code.trim()
        if (cleanCode.length != 6 || !cleanCode.all { it.isDigit() }) {
            return AuthFlowOutcome.Error("Enter the 6-digit verification code from your email.")
        }

        val verifyOutcome = apiClient.verifyEmailOtp(
            email = challenge.email,
            token = cleanCode,
            type = challenge.purpose.supabaseType
        )
        val session = when (verifyOutcome) {
            is ApiOutcome.Failure -> return AuthFlowOutcome.Error(verifyOutcome.message, verifyOutcome.isRateLimited)
            is ApiOutcome.Success -> verifyOutcome.data
        }

        persistSession(session)

        return when (challenge.purpose) {
            OtpPurpose.SIGNUP -> {
                val created = apiClient.createInitialProfile(
                    accessToken = session.accessToken,
                    username = challenge.pendingUsername.ifBlank {
                        session.email.substringBefore("@").replace(Regex("[^a-zA-Z0-9_]"), "_").take(20)
                    },
                    displayName = challenge.pendingDisplayName.ifBlank { challenge.pendingUsername },
                    builtinAvatarId = "neural_core",
                    avatarUrl = null,
                    avatarType = "builtin"
                )
                when (created) {
                    is ApiOutcome.Success -> {
                        persistSession(session, created.data.username, created.data.displayName)
                        AuthFlowOutcome.Authenticated(
                            session = session,
                            profile = created.data,
                            isNewUser = true,
                            message = "Welcome to SWIFT, @${created.data.username}!"
                        )
                    }
                    is ApiOutcome.Failure -> AuthFlowOutcome.Error(created.message)
                }
            }
            OtpPurpose.LOGIN_MFA -> {
                when (val prof = apiClient.fetchProfile(session.accessToken, session.userId)) {
                    is ApiOutcome.Success -> {
                        val p = prof.data
                        if (p == null) {
                            AuthFlowOutcome.NeedsGoogleProfileSetup(
                                session = session,
                                suggestedDisplayName = session.email.substringBefore("@"),
                                suggestedEmail = session.email
                            )
                        } else {
                            persistSession(session, p.username, p.displayName)
                            AuthFlowOutcome.Authenticated(
                                session = session,
                                profile = p,
                                isNewUser = false,
                                message = "Welcome back, @${p.username}!"
                            )
                        }
                    }
                    is ApiOutcome.Failure -> AuthFlowOutcome.Error(prof.message)
                }
            }
            OtpPurpose.EMAIL_CHANGE -> {
                persistSession(session)
                AuthFlowOutcome.MessageSuccess("Email address updated and verified.")
            }
            OtpPurpose.RECOVERY -> {
                AuthFlowOutcome.MessageSuccess("Recovery verified. Set your new password below.")
            }
        }
    }

    fun getRemainingResendCooldownSeconds(): Int {
        val last = secureStore.getLong(KEY_LAST_OTP_RESEND, 0L)
        val elapsedSec = ((System.currentTimeMillis() - last) / 1000L).toInt()
        return (OTP_COOLDOWN_SECONDS - elapsedSec).coerceAtLeast(0)
    }

    private fun markOtpSentNow() {
        secureStore.putLong(KEY_LAST_OTP_RESEND, System.currentTimeMillis())
    }

    suspend fun resendOtp(challenge: PendingOtpChallenge): AuthFlowOutcome {
        val remaining = getRemainingResendCooldownSeconds()
        if (remaining > 0) {
            return AuthFlowOutcome.Error("Please wait ${remaining}s before requesting another code.", isRateLimited = true)
        }
        val outcome = when (challenge.purpose) {
            OtpPurpose.SIGNUP -> apiClient.resendOtp(challenge.email, "signup")
            OtpPurpose.LOGIN_MFA -> apiClient.sendLoginEmailOtp(challenge.email)
            OtpPurpose.RECOVERY -> apiClient.sendRecoveryOtp(challenge.email)
            OtpPurpose.EMAIL_CHANGE -> apiClient.resendOtp(challenge.email, "email_change")
        }
        return when (outcome) {
            is ApiOutcome.Success -> {
                markOtpSentNow()
                AuthFlowOutcome.MessageSuccess("A fresh code was sent to ${challenge.email}.")
            }
            is ApiOutcome.Failure -> AuthFlowOutcome.Error(outcome.message, outcome.isRateLimited)
        }
    }

    suspend fun completeGoogleIdTokenSignIn(
        idToken: String,
        rawNonce: String? = null,
        displayNameHint: String = "SWIFT User"
    ): AuthFlowOutcome {
        val outcome = apiClient.signInWithGoogleIdToken(idToken, rawNonce)
        val session = when (outcome) {
            is ApiOutcome.Failure -> return AuthFlowOutcome.Error(outcome.message, outcome.isRateLimited)
            is ApiOutcome.Success -> outcome.data
        }
        return finishExternalOAuthSession(session, displayNameHint)
    }

    fun buildGoogleOAuthPkceUrl(): String? {
        val verifier = SupabaseApiClient.generatePkceVerifier()
        secureStore.putString(KEY_PKCE_VERIFIER, verifier)
        secureStore.putString(KEY_PKCE_PROVIDER, "google")
        return apiClient.buildOAuthPkceUrl(
            provider = "google",
            codeVerifier = verifier,
            scopes = "email profile"
        )
    }

    fun buildConnectedProviderOAuthUrl(provider: String, scopes: String? = null): String? {
        val verifier = SupabaseApiClient.generatePkceVerifier()
        secureStore.putString(KEY_PKCE_VERIFIER, verifier)
        secureStore.putString(KEY_PKCE_PROVIDER, provider)
        return apiClient.buildOAuthPkceUrl(
            provider = provider,
            codeVerifier = verifier,
            scopes = scopes
        )
    }

    suspend fun handleDeepLinkCallback(uri: Uri): Pair<String, AuthFlowOutcome>? {
        if (uri.scheme != "swift" || uri.host != "auth") return null
        val errDesc = uri.getQueryParameter("error_description") ?: uri.getQueryParameter("error")
        val targetProvider = secureStore.getString(KEY_PKCE_PROVIDER).orEmpty().ifBlank { "google" }
        if (!errDesc.isNullOrBlank()) {
            secureStore.remove(KEY_PKCE_VERIFIER)
            secureStore.remove(KEY_PKCE_PROVIDER)
            return Pair(targetProvider, AuthFlowOutcome.Error(errDesc))
        }
        val code = uri.getQueryParameter("code").orEmpty()
        val verifier = secureStore.getString(KEY_PKCE_VERIFIER).orEmpty()
        secureStore.remove(KEY_PKCE_VERIFIER)
        secureStore.remove(KEY_PKCE_PROVIDER)

        if (code.isBlank() || verifier.isBlank()) {
            return Pair(targetProvider, AuthFlowOutcome.Error("Missing OAuth authorization code."))
        }
        val exchanged = apiClient.exchangePkceCode(code, verifier)
        return when (exchanged) {
            is ApiOutcome.Failure -> Pair(targetProvider, AuthFlowOutcome.Error(exchanged.message))
            is ApiOutcome.Success -> {
                val res = finishExternalOAuthSession(exchanged.data, exchanged.data.email.substringBefore("@"))
                Pair(targetProvider, res)
            }
        }
    }

    private suspend fun finishExternalOAuthSession(
        session: SupabaseSession,
        displayNameHint: String
    ): AuthFlowOutcome {
        persistSession(session)
        return when (val prof = apiClient.fetchProfile(session.accessToken, session.userId)) {
            is ApiOutcome.Failure -> AuthFlowOutcome.Error(prof.message)
            is ApiOutcome.Success -> {
                val existing = prof.data
                if (existing == null) {
                    AuthFlowOutcome.NeedsGoogleProfileSetup(
                        session = session,
                        suggestedDisplayName = displayNameHint.ifBlank { session.email.substringBefore("@") },
                        suggestedEmail = session.email
                    )
                } else {
                    persistSession(session, existing.username, existing.displayName)
                    AuthFlowOutcome.Authenticated(
                        session = session,
                        profile = existing,
                        isNewUser = false,
                        message = "Signed in as @${existing.username}"
                    )
                }
            }
        }
    }

    suspend fun completeGoogleProfileSetup(
        username: String,
        displayName: String,
        builtinAvatarId: String,
        pendingCustomAvatarBytes: ByteArray? = null
    ): AuthFlowOutcome {
        val session = getCurrentSupabaseSession()
            ?: return AuthFlowOutcome.Error("Your Google sign-in session expired. Please sign in again.")
        val cleanUser = username.trim()
        validateUsername(cleanUser)?.let { return AuthFlowOutcome.Error(it) }

        when (val avail = apiClient.checkUsernameAvailable(cleanUser)) {
            is ApiOutcome.Failure -> return AuthFlowOutcome.Error(avail.message)
            is ApiOutcome.Success -> if (!avail.data) {
                return AuthFlowOutcome.Error("Username @$cleanUser is already taken.")
            }
        }

        var avatarType = "builtin"
        var uploadedUrl: String? = null
        if (pendingCustomAvatarBytes != null) {
            when (val up = apiClient.uploadAvatarBytes(session.accessToken, session.userId, pendingCustomAvatarBytes)) {
                is ApiOutcome.Success -> {
                    avatarType = "custom"
                    uploadedUrl = up.data
                }
                is ApiOutcome.Failure -> return AuthFlowOutcome.Error(up.message)
            }
        }

        return when (
            val created = apiClient.createInitialProfile(
                accessToken = session.accessToken,
                username = cleanUser,
                displayName = displayName.trim().ifBlank { cleanUser },
                builtinAvatarId = builtinAvatarId,
                avatarUrl = uploadedUrl,
                avatarType = avatarType
            )
        ) {
            is ApiOutcome.Failure -> AuthFlowOutcome.Error(created.message)
            is ApiOutcome.Success -> {
                persistSession(session, created.data.username, created.data.displayName)
                AuthFlowOutcome.Authenticated(
                    session = session,
                    profile = created.data,
                    isNewUser = true,
                    message = "Welcome to SWIFT, @${created.data.username}!"
                )
            }
        }
    }

    suspend fun sendPasswordReset(email: String): AuthFlowOutcome {
        val clean = email.trim().lowercase()
        if (clean.isBlank() || !Patterns.EMAIL_ADDRESS.matcher(clean).matches()) {
            return AuthFlowOutcome.Error("Enter the email address associated with your account.")
        }
        return when (val outcome = apiClient.sendRecoveryOtp(clean)) {
            is ApiOutcome.Success -> {
                markOtpSentNow()
                AuthFlowOutcome.NeedsOtpVerification(
                    challenge = PendingOtpChallenge(email = clean, purpose = OtpPurpose.RECOVERY),
                    message = "Password recovery code sent to $clean."
                )
            }
            is ApiOutcome.Failure -> AuthFlowOutcome.Error(outcome.message, outcome.isRateLimited)
        }
    }

    suspend fun verifyRecoveryAndSetPassword(
        email: String,
        code: String,
        newPassword: String,
        confirmPassword: String
    ): AuthFlowOutcome {
        validatePasswordStrength(newPassword)?.let { return AuthFlowOutcome.Error(it) }
        if (newPassword != confirmPassword) return AuthFlowOutcome.Error("Passwords do not match.")
        val cleanCode = code.trim()
        if (cleanCode.length != 6 || !cleanCode.all { it.isDigit() }) {
            return AuthFlowOutcome.Error("Enter the 6-digit recovery code sent to $email.")
        }
        val session = when (val v = apiClient.verifyEmailOtp(email.trim().lowercase(), cleanCode, "recovery")) {
            is ApiOutcome.Failure -> return AuthFlowOutcome.Error(v.message)
            is ApiOutcome.Success -> v.data
        }
        return when (val upd = apiClient.updateAuthUser(session.accessToken, newPassword = newPassword)) {
            is ApiOutcome.Failure -> AuthFlowOutcome.Error(upd.message)
            is ApiOutcome.Success -> {
                apiClient.logout(session.accessToken)
                AuthFlowOutcome.MessageSuccess("Password updated successfully. You can now log in.")
            }
        }
    }

    suspend fun changePassword(
        currentPassword: String,
        newPassword: String,
        confirmPassword: String
    ): AuthFlowOutcome {
        val session = getCurrentSupabaseSession()
            ?: return AuthFlowOutcome.Error("You must be signed in to change your password.")
        if (currentPassword.isBlank()) return AuthFlowOutcome.Error("Enter your current password.")
        validatePasswordStrength(newPassword)?.let { return AuthFlowOutcome.Error(it) }
        if (newPassword != confirmPassword) return AuthFlowOutcome.Error("New passwords do not match.")

        // Re-authenticate with current password first
        when (val verify = apiClient.signInWithPassword(session.email, currentPassword)) {
            is ApiOutcome.Failure -> return AuthFlowOutcome.Error("Current password is incorrect.")
            is ApiOutcome.Success -> persistSession(verify.data)
        }
        val freshToken = ensureValidAccessToken()
            ?: return AuthFlowOutcome.Error("Session expired. Log in again.")
        return when (val res = apiClient.updateAuthUser(freshToken, newPassword = newPassword)) {
            is ApiOutcome.Success -> AuthFlowOutcome.MessageSuccess("Password updated successfully.")
            is ApiOutcome.Failure -> AuthFlowOutcome.Error(res.message)
        }
    }

    suspend fun requestEmailChange(newEmail: String): AuthFlowOutcome {
        val clean = newEmail.trim().lowercase()
        if (!Patterns.EMAIL_ADDRESS.matcher(clean).matches()) {
            return AuthFlowOutcome.Error("Please enter a valid email address.")
        }
        val token = ensureValidAccessToken() ?: return AuthFlowOutcome.Error("Session expired. Log in again.")
        return when (val res = apiClient.updateAuthUser(token, newEmail = clean)) {
            is ApiOutcome.Success -> AuthFlowOutcome.NeedsOtpVerification(
                challenge = PendingOtpChallenge(email = clean, purpose = OtpPurpose.EMAIL_CHANGE),
                message = "Verification code sent to $clean to confirm your new email."
            )
            is ApiOutcome.Failure -> AuthFlowOutcome.Error(res.message)
        }
    }

    suspend fun permanentlyDeleteAccount(): AuthFlowOutcome {
        val session = getCurrentSupabaseSession()
            ?: return AuthFlowOutcome.Error("No active account session.")
        val token = ensureValidAccessToken() ?: session.accessToken
        val res = apiClient.deleteMyAccount(token)
        if (res is ApiOutcome.Failure) {
            return AuthFlowOutcome.Error(res.message)
        }
        val uid = session.userId
        roomDb.wipeUser(uid)
        com.example.data.memory.SwiftMemoryManager.wipeUser(context, uid)
        File(context.filesDir, "avatars/$uid").deleteRecursively()
        File(context.filesDir, "swift_chat_threads_$uid.json").delete()
        clearSessionLocal()
        return AuthFlowOutcome.MessageSuccess("Your account and all associated data have been permanently deleted.")
    }
}
