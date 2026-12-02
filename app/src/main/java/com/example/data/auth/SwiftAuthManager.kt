package com.example.data.auth

import android.content.Context
import android.util.Log
import com.example.R
import com.example.data.local.CachedPreferencesEntity
import com.example.data.local.CachedProfileEntity
import com.example.data.local.CachedStatsEntity
import com.example.data.local.SwiftRoomDatabase
import com.example.data.model.SwiftPrivacySettings
import com.example.data.model.SwiftUserProfile
import com.example.data.model.SwiftVoicePreferences
import com.example.data.profile.SwiftAvatarManager
import com.example.data.security.SwiftKeyConfigProvider
import com.example.data.security.SwiftSecureStore
import com.example.util.OperationType
import com.example.util.SwiftNetworkMonitor
import com.example.util.handleFirestoreError
import com.example.util.inspectAppCheckConfiguration
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import java.io.File

data class UserSession(
    val userId: String,
    val email: String,
    val name: String,
    val username: String = "",
    val emailVerified: Boolean = false,
    val provider: String = "google"
)

sealed class AuthFlowOutcome {
    data class Authenticated(
        val session: UserSession,
        val profile: SwiftUserProfile?,
        val isNewUser: Boolean,
        val message: String
    ) : AuthFlowOutcome()

    data class NeedsGoogleProfileSetup(
        val session: UserSession,
        val suggestedDisplayName: String,
        val suggestedEmail: String
    ) : AuthFlowOutcome()

    data class MessageSuccess(val message: String) : AuthFlowOutcome()
    data class Error(val message: String, val isRateLimited: Boolean = false) : AuthFlowOutcome()
}

private class UsernameAlreadyClaimedException(val username: String) : Exception("Username @$username is already taken.")

/**
 * Pure Firebase Authentication (Google Sign-In via Credential Manager) +
 * Cloud Firestore Enterprise account & profile manager for SWIFT.
 */
class SwiftAuthManager(
    private val context: Context,
    private val secureStore: SwiftSecureStore = SwiftSecureStore(context),
    private val roomDb: SwiftRoomDatabase = SwiftRoomDatabase.getInstance(context),
    private val injectedAuth: FirebaseAuth? = null,
    private val injectedFirestore: FirebaseFirestore? = null,
    private val isOnlineProvider: () -> Boolean = { SwiftNetworkMonitor.getInstance(context).refresh().isOnline }
) {
    companion object {
        private const val TAG = "SwiftAuthManager"
        private const val KEY_USERNAME = "fb_username"
        private const val KEY_DISPLAY_NAME = "fb_display_name"
        val USERNAME_REGEX = Regex("^[a-zA-Z0-9_]{3,24}$")
    }

    val firebaseAuth: FirebaseAuth by lazy {
        if (injectedAuth != null) return@lazy injectedAuth
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        Firebase.auth
    }

    val firestore: FirebaseFirestore by lazy {
        if (injectedFirestore != null) return@lazy injectedFirestore
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        val dbId = context.applicationContext.getString(R.string.firestore_database_id)
        FirebaseFirestore.getInstance(dbId)
    }

    private val _sessionState = MutableStateFlow<UserSession?>(null)
    val sessionState: StateFlow<UserSession?> = _sessionState.asStateFlow()

    init {
        refreshSessionState()
    }

    fun isBackendConfigured(): Boolean {
        return try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context)
            }
            SwiftKeyConfigProvider.inspectFirebase(context).isConfigured
        } catch (_: Exception) {
            false
        }
    }

    fun initializeBackendHealth(): BackendHealthState {
        val inspection = try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context)
            }
            SwiftKeyConfigProvider.inspectFirebase(context)
        } catch (_: Exception) {
            null
        }
        val appCheck = inspectAppCheckConfiguration(context)
        SwiftAuthDiagnostics.updateInitState(
            configured = inspection?.isConfigured == true,
            projectId = inspection?.projectId.orEmpty(),
            firestoreDatabaseId = inspection?.firestoreDatabaseId.orEmpty(),
            appCheckSummary = appCheck.summary,
            hasGoogleWebClientId = inspection?.hasGoogleWebClientId == true
        )
        val state = when {
            inspection == null || !inspection.isConfigured -> {
                BackendHealthState.Misconfigured(
                    "Firebase Auth or Firestore Database configuration is missing in this build."
                )
            }
            !isOnlineProvider() -> {
                BackendHealthState.Unreachable(
                    "Device is offline. Connect to the internet to sign in or sync with Firestore."
                )
            }
            else -> {
                BackendHealthState.Ready("${inspection.projectId} · Firestore")
            }
        }
        SwiftAuthDiagnostics.updateHealth(state)
        return state
    }

    fun getActiveSession(): UserSession? {
        return try {
            val user = firebaseAuth.currentUser ?: return null.also { _sessionState.value = null }
            val session = buildSession(user)
            _sessionState.value = session
            session
        } catch (_: Exception) {
            null
        }
    }

    fun refreshSessionState(): UserSession? = getActiveSession()

    private fun buildSession(
        user: FirebaseUser,
        usernameOverride: String? = null,
        displayNameOverride: String? = null
    ): UserSession {
        val username = usernameOverride?.takeIf { it.isNotBlank() }
            ?: secureStore.getString(KEY_USERNAME).orEmpty()
        val displayName = displayNameOverride?.takeIf { it.isNotBlank() }
            ?: secureStore.getString(KEY_DISPLAY_NAME).orEmpty()
            .ifBlank { user.displayName.orEmpty() }
            .ifBlank { username }
            .ifBlank { user.email?.substringBefore("@").orEmpty() }
            .ifBlank { "SWIFT User" }
        return UserSession(
            userId = user.uid,
            email = user.email.orEmpty(),
            name = displayName,
            username = username,
            emailVerified = user.isEmailVerified,
            provider = "google"
        )
    }

    fun cacheProfileIdentity(username: String, displayName: String) {
        if (username.isNotBlank()) secureStore.putString(KEY_USERNAME, username)
        if (displayName.isNotBlank()) secureStore.putString(KEY_DISPLAY_NAME, displayName)
        refreshSessionState()
    }

    fun validateUsername(raw: String): String? {
        val clean = raw.trim()
        if (!USERNAME_REGEX.matches(clean)) {
            return "Username must be 3-24 characters using letters, numbers, or underscores only."
        }
        return null
    }

    suspend fun completeGoogleIdTokenSignIn(
        idToken: String,
        displayNameHint: String = "SWIFT User"
    ): AuthFlowOutcome {
        if (idToken.isBlank()) {
            return AuthFlowOutcome.Error("Google sign-in returned an empty ID token.")
        }
        return try {
            val cred = GoogleAuthProvider.getCredential(idToken, null)
            val result = firebaseAuth.signInWithCredential(cred).await()
            val firebaseUser = result.user
                ?: return AuthFlowOutcome.Error("Google sign-in completed without a Firebase user.")

            SwiftAuthDiagnostics.record(
                stage = AuthDiagStage.FIREBASE_AUTH,
                success = true,
                detail = "Firebase Auth signed in with Google credential"
            )

            resolveProfileAfterFirebaseSignIn(firebaseUser, displayNameHint)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SwiftAuthDiagnostics.record(
                stage = AuthDiagStage.FIREBASE_AUTH,
                success = false,
                errorCategory = e.javaClass.simpleName,
                detail = e.message ?: "Firebase Google sign-in failed"
            )
            AuthFlowOutcome.Error("Google sign-in failed: ${e.message ?: "Please try again."}")
        }
    }

    suspend fun resolveProfileAfterFirebaseSignIn(
        firebaseUser: FirebaseUser,
        displayNameHint: String = "SWIFT User"
    ): AuthFlowOutcome {
        val path = "users/${firebaseUser.uid}"
        return try {
            val snap = firestore.collection("users").document(firebaseUser.uid).get().await()
            if (!snap.exists()) {
                val session = buildSession(
                    firebaseUser,
                    displayNameOverride = firebaseUser.displayName ?: displayNameHint
                )
                _sessionState.value = session
                SwiftAuthDiagnostics.record(
                    stage = AuthDiagStage.PROFILE_FETCH,
                    success = true,
                    detail = "New Google user detected; routing to SWIFT profile & @username setup"
                )
                AuthFlowOutcome.NeedsGoogleProfileSetup(
                    session = session,
                    suggestedDisplayName = firebaseUser.displayName
                        ?.takeIf { it.isNotBlank() }
                        ?: displayNameHint.ifBlank { firebaseUser.email?.substringBefore("@").orEmpty() },
                    suggestedEmail = firebaseUser.email.orEmpty()
                )
            } else {
                val profile = snapshotToSwiftProfile(snap, firebaseUser)
                cacheProfileIdentity(profile.username, profile.displayName)
                val session = buildSession(firebaseUser, profile.username, profile.displayName)
                _sessionState.value = session
                SwiftAuthDiagnostics.record(
                    stage = AuthDiagStage.PROFILE_FETCH,
                    success = true,
                    detail = "Loaded existing Firestore profile for @${profile.username}"
                )
                AuthFlowOutcome.Authenticated(
                    session = session,
                    profile = profile,
                    isNewUser = false,
                    message = "Signed in as @${profile.username}"
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            SwiftAuthDiagnostics.record(
                stage = AuthDiagStage.PROFILE_FETCH,
                success = false,
                errorCategory = e.javaClass.simpleName,
                detail = e.message ?: "Failed to load user profile from Firestore"
            )
            AuthFlowOutcome.Error("Could not reach Cloud Firestore: ${e.message ?: "Network error"}")
        }
    }

    suspend fun checkUsernameAvailable(username: String): Result<Boolean> {
        val clean = username.trim()
        validateUsername(clean)?.let { return Result.failure(IllegalArgumentException(it)) }
        firebaseAuth.currentUser ?: return Result.failure(IllegalStateException("Sign in with Google first."))
        val lower = clean.lowercase()
        val path = "usernames/$lower"
        return try {
            val snap = firestore.collection("usernames").document(lower).get().await()
            val available = !snap.exists() || snap.getString("userId") == firebaseAuth.currentUser?.uid
            SwiftAuthDiagnostics.record(
                stage = AuthDiagStage.USERNAME_CHECK,
                success = true,
                detail = "Checked @$clean availability -> available=$available"
            )
            Result.success(available)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            SwiftAuthDiagnostics.record(
                stage = AuthDiagStage.USERNAME_CHECK,
                success = false,
                errorCategory = e.javaClass.simpleName,
                detail = e.message ?: "Username check failed"
            )
            Result.failure(e)
        }
    }

    suspend fun completeGoogleProfileSetup(
        username: String,
        displayName: String,
        builtinAvatarId: String,
        pendingCustomAvatarBytes: ByteArray? = null
    ): AuthFlowOutcome {
        val user = firebaseAuth.currentUser
            ?: return AuthFlowOutcome.Error("Your Google sign-in session expired. Please sign in again.")

        val cleanUser = username.trim()
        validateUsername(cleanUser)?.let { return AuthFlowOutcome.Error(it) }
        val lowerUser = cleanUser.lowercase()
        val cleanDisplay = displayName.trim().ifBlank { cleanUser }.take(60)
        val email = user.email.orEmpty().ifBlank { "${user.uid}@google.user" }

        var avatarType = "builtin"
        var thumbnailBase64: String? = null
        if (pendingCustomAvatarBytes != null && pendingCustomAvatarBytes.isNotEmpty()) {
            SwiftAvatarManager.saveLocalAvatarBytes(context, user.uid, pendingCustomAvatarBytes)
            thumbnailBase64 = SwiftAvatarManager.encodeThumbnailBase64(pendingCustomAvatarBytes)
            avatarType = "custom"
        }

        val userDocRef = firestore.collection("users").document(user.uid)
        val claimDocRef = firestore.collection("usernames").document(lowerUser)

        val defaultPriv = SwiftPrivacySettings()
        val defaultVoice = SwiftVoicePreferences()

        val initialUserMap = mutableMapOf<String, Any?>(
            "userId" to user.uid,
            "name" to cleanDisplay,
            "displayName" to cleanDisplay,
            "username" to cleanUser,
            "email" to email,
            "emailVerified" to user.isEmailVerified,
            "bio" to "Using SWIFT AI on Android",
            "avatarType" to avatarType,
            "builtinAvatarId" to builtinAvatarId,
            "avatarDataBase64" to thumbnailBase64,
            "avatarBgHex" to "#1E293B",
            "avatarAccentHex" to "#38BDF8",
            "avatarDecoration" to "Pulse Ring",
            "profileTheme" to "Midnight Slate",
            "theme" to "dark",
            "reducedMotion" to false,
            "aiModel" to "gemini-2.5-flash",
            "voiceProvider" to defaultVoice.provider,
            "voiceId" to defaultVoice.voiceId,
            "voiceName" to defaultVoice.voiceName,
            "voiceGender" to defaultVoice.gender,
            "voiceStyle" to defaultVoice.style,
            "voiceSpeed" to defaultVoice.speed.toDouble(),
            "voicePitch" to defaultVoice.pitch.toDouble(),
            "voiceVolume" to defaultVoice.volume.toDouble(),
            "voiceLanguage" to defaultVoice.languageCode,
            "voiceAccent" to defaultVoice.accentLabel,
            "elevenLabsVoiceId" to defaultVoice.elevenLabsVoiceId,
            "privacyProfileVisibility" to defaultPriv.profileVisibility,
            "privacyShowStats" to defaultPriv.showStats,
            "privacyShowBio" to defaultPriv.showBio,
            "privacyChatHistoryCloudSync" to defaultPriv.chatHistoryCloudSync,
            "privacySaveMemory" to defaultPriv.saveLongTermMemory,
            "privacyAllowDiagnostics" to defaultPriv.allowDiagnostics,
            "commandsCount" to 0L,
            "conversationCount" to 0L,
            "messageCount" to 0L,
            "activityCount" to 0L,
            "daysActive" to 0L,
            "hoursSaved" to 0.0,
            "dailyCommands" to 0L,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null }

        return try {
            firestore.runTransaction { tx ->
                val claimSnap = tx.get(claimDocRef)
                if (claimSnap.exists() && claimSnap.getString("userId") != user.uid) {
                    throw UsernameAlreadyClaimedException(cleanUser)
                }
                if (!claimSnap.exists()) {
                    tx.set(
                        claimDocRef,
                        mapOf(
                            "userId" to user.uid,
                            "username" to cleanUser,
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                tx.set(userDocRef, initialUserMap)
            }.await()

            val now = System.currentTimeMillis()
            val profile = SwiftUserProfile(
                userId = user.uid,
                username = cleanUser,
                displayName = cleanDisplay,
                email = email,
                emailVerified = user.isEmailVerified,
                bio = "Using SWIFT AI on Android",
                avatarType = avatarType,
                builtinAvatarId = builtinAvatarId,
                createdAt = now,
                updatedAt = now
            )

            roomDb.accountDao().upsertProfile(
                CachedProfileEntity(
                    userId = profile.userId,
                    username = profile.username,
                    displayName = profile.displayName,
                    email = profile.email,
                    emailVerified = profile.emailVerified,
                    bio = profile.bio,
                    avatarType = profile.avatarType,
                    builtinAvatarId = profile.builtinAvatarId,
                    avatarUrl = null,
                    avatarBgHex = profile.avatarBgHex,
                    avatarAccentHex = profile.avatarAccentHex,
                    avatarDecoration = profile.avatarDecoration,
                    profileTheme = profile.profileTheme,
                    lastUsernameChangeAt = null,
                    createdAt = now,
                    updatedAt = now
                )
            )
            roomDb.accountDao().upsertStats(
                CachedStatsEntity(
                    userId = user.uid,
                    commandsCount = 0L,
                    conversationCount = 0L,
                    messageCount = 0L,
                    activityCount = 0L,
                    daysActive = 0L,
                    hoursSaved = 0.0,
                    dailyCommands = 0L,
                    statsResetAt = null,
                    updatedAt = now
                )
            )
            roomDb.accountDao().upsertPreferences(
                CachedPreferencesEntity(
                    userId = user.uid,
                    themeMode = "dark",
                    reducedMotion = false,
                    privacyProfileVisibility = defaultPriv.profileVisibility,
                    privacyShowStats = defaultPriv.showStats,
                    privacyShowBio = defaultPriv.showBio,
                    privacyChatHistoryCloudSync = defaultPriv.chatHistoryCloudSync,
                    privacySaveMemory = defaultPriv.saveLongTermMemory,
                    privacyAllowDiagnostics = defaultPriv.allowDiagnostics,
                    voiceProvider = defaultVoice.provider,
                    voiceId = defaultVoice.voiceId,
                    voiceName = defaultVoice.voiceName,
                    voiceGender = defaultVoice.gender,
                    voiceStyle = defaultVoice.style,
                    voiceSpeed = defaultVoice.speed,
                    voicePitch = defaultVoice.pitch,
                    voiceVolume = defaultVoice.volume,
                    voiceLanguage = defaultVoice.languageCode,
                    voiceAccent = defaultVoice.accentLabel,
                    elevenLabsVoiceId = defaultVoice.elevenLabsVoiceId,
                    updatedAt = now
                )
            )

            cacheProfileIdentity(cleanUser, cleanDisplay)
            val session = buildSession(user, cleanUser, cleanDisplay)
            _sessionState.value = session
            SwiftAuthDiagnostics.record(
                stage = AuthDiagStage.PROFILE_CREATE,
                success = true,
                detail = "Created Firestore profile and reserved @$cleanUser"
            )
            AuthFlowOutcome.Authenticated(
                session = session,
                profile = profile,
                isNewUser = true,
                message = "Welcome to SWIFT, @$cleanUser!"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: UsernameAlreadyClaimedException) {
            AuthFlowOutcome.Error(e.message ?: "Username @$cleanUser is already taken.")
        } catch (e: FirebaseFirestoreException) {
            handleFirestoreError(e, OperationType.CREATE, userDocRef.path)
            val msg = if (e.code == FirebaseFirestoreException.Code.ALREADY_EXISTS ||
                e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
            ) {
                "Could not claim @$cleanUser right now (${e.code.name}). Try another username."
            } else {
                "Firestore error creating profile: ${e.message ?: e.code.name}"
            }
            SwiftAuthDiagnostics.record(
                stage = AuthDiagStage.PROFILE_CREATE,
                success = false,
                errorCategory = e.code.name,
                detail = msg
            )
            AuthFlowOutcome.Error(msg)
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, userDocRef.path)
            SwiftAuthDiagnostics.record(
                stage = AuthDiagStage.PROFILE_CREATE,
                success = false,
                errorCategory = e.javaClass.simpleName,
                detail = e.message ?: "Failed to create profile"
            )
            AuthFlowOutcome.Error("Failed to create profile: ${e.message ?: "Please try again."}")
        }
    }

    fun clearSessionLocal() {
        secureStore.clearKeys(listOf(KEY_USERNAME, KEY_DISPLAY_NAME))
        _sessionState.value = null
    }

    suspend fun clearSession(onCredentialCleared: suspend () -> Unit = {}) {
        try {
            onCredentialCleared()
        } catch (e: Exception) {
            Log.w(TAG, "CredentialManager clear state note: ${e.message}")
        }
        try {
            firebaseAuth.signOut()
        } catch (_: Exception) {
        }
        clearSessionLocal()
        SwiftAuthDiagnostics.record(AuthDiagStage.LOGOUT, true, detail = "Signed out of Firebase Auth")
    }

    suspend fun permanentlyDeleteAccount(): AuthFlowOutcome {
        val user = firebaseAuth.currentUser
            ?: return AuthFlowOutcome.Error("No active account session.")
        val uid = user.uid
        val userRef = firestore.collection("users").document(uid)

        return try {
            val userSnap = userRef.get().await()
            val claimedUsername = userSnap.getString("username")?.trim()?.lowercase().orEmpty()
            if (claimedUsername.isNotBlank()) {
                val claimRef = firestore.collection("usernames").document(claimedUsername)
                val claimSnap = claimRef.get().await()
                if (claimSnap.exists() && claimSnap.getString("userId") == uid) {
                    claimRef.delete().await()
                }
            }

            // Delete user-owned Firestore subcollections
            val subcollections = listOf(
                "notes", "logs", "voiceQueries", "quickActions",
                "conversations", "messages", "memories", "connections"
            )
            for (col in subcollections) {
                val docs = userRef.collection(col).get().await()
                if (!docs.isEmpty) {
                    val batch = firestore.batch()
                    docs.documents.forEach { batch.delete(it.reference) }
                    batch.commit().await()
                }
            }
            if (userSnap.exists()) {
                userRef.delete().await()
            }

            // Delete Firebase Auth user record
            user.delete().await()

            // Wipe local Room & caches
            roomDb.wipeUser(uid)
            com.example.data.memory.SwiftMemoryManager.wipeUser(context, uid)
            File(context.filesDir, "avatars/$uid").deleteRecursively()
            File(context.filesDir, "swift_chat_threads_$uid.json").delete()
            clearSessionLocal()

            SwiftAuthDiagnostics.record(
                stage = AuthDiagStage.ACCOUNT_DELETE,
                success = true,
                detail = "Deleted Firebase Auth user and Firestore workspace"
            )
            AuthFlowOutcome.MessageSuccess("Your account and all cloud data have been permanently deleted.")
        } catch (e: CancellationException) {
            throw e
        } catch (_: FirebaseAuthRecentLoginRequiredException) {
            AuthFlowOutcome.Error(
                "For your security, sign out and sign back in with Google right before deleting your account."
            )
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, userRef.path)
            SwiftAuthDiagnostics.record(
                stage = AuthDiagStage.ACCOUNT_DELETE,
                success = false,
                errorCategory = e.javaClass.simpleName,
                detail = e.message ?: "Account deletion failed"
            )
            AuthFlowOutcome.Error("Could not delete account: ${e.message ?: "Try again."}")
        }
    }

    fun snapshotToSwiftProfile(snap: DocumentSnapshot, firebaseUser: FirebaseUser? = null): SwiftUserProfile {
        val now = System.currentTimeMillis()
        val createdMs = (snap.get("createdAt") as? Timestamp)?.toDate()?.time ?: now
        val updatedMs = (snap.get("updatedAt") as? Timestamp)?.toDate()?.time ?: now
        val lastUserChangeMs = (snap.get("lastUsernameChangeAt") as? Timestamp)?.toDate()?.time
        val email = snap.getString("email").orEmpty().ifBlank { firebaseUser?.email.orEmpty() }
        val username = snap.getString("username").orEmpty()
            .ifBlank { email.substringBefore("@").replace(Regex("[^a-zA-Z0-9_]"), "_").take(20) }
        val display = snap.getString("displayName").orEmpty()
            .ifBlank { snap.getString("name").orEmpty() }
            .ifBlank { firebaseUser?.displayName.orEmpty() }
            .ifBlank { username }

        return SwiftUserProfile(
            userId = snap.getString("userId").orEmpty().ifBlank { snap.id },
            username = username,
            displayName = display,
            email = email,
            emailVerified = snap.getBoolean("emailVerified") ?: firebaseUser?.isEmailVerified ?: true,
            bio = snap.getString("bio") ?: "Using SWIFT AI on Android",
            avatarType = snap.getString("avatarType") ?: "builtin",
            builtinAvatarId = snap.getString("builtinAvatarId") ?: "neural_core",
            avatarUrl = snap.getString("avatarUrl"),
            avatarBgHex = snap.getString("avatarBgHex") ?: "#1E293B",
            avatarAccentHex = snap.getString("avatarAccentHex") ?: snap.getString("avatarColor") ?: "#38BDF8",
            avatarDecoration = snap.getString("avatarDecoration") ?: "Pulse Ring",
            profileTheme = snap.getString("profileTheme") ?: "Midnight Slate",
            lastUsernameChangeAt = lastUserChangeMs,
            createdAt = createdMs,
            updatedAt = updatedMs
        )
    }
}
