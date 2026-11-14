package com.example

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AuthFlowOutcome
import com.example.data.auth.OtpPurpose
import com.example.data.auth.SwiftAuthManager
import com.example.data.chat.SwiftChatHistoryStore
import com.example.data.connections.SwiftConnectionsManager
import com.example.data.local.SwiftRoomDatabase
import com.example.data.memory.MemoryRecord
import com.example.data.memory.SwiftMemoryManager
import com.example.data.model.ChatMessage
import com.example.data.model.CloudSyncStatus
import com.example.data.model.ConnectionStatus
import com.example.data.model.SwiftPrivacySettings
import com.example.data.model.SwiftVoicePreferences
import com.example.data.supabase.SupabaseApiClient
import com.example.data.supabase.SupabaseConfigProvider
import com.example.data.supabase.SupabaseHttpResponse
import com.example.data.supabase.SupabaseHttpTransport
import com.example.data.supabase.SwiftSecureStore
import com.example.data.sync.SwiftCloudSyncManager
import com.example.util.SwiftVoiceEngine
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SwiftAccountSystemTest {

    private lateinit var app: Application
    private lateinit var secureStore: SwiftSecureStore
    private lateinit var roomDb: SwiftRoomDatabase
    private lateinit var fakeTransport: FakeSupabaseTransport
    private lateinit var authManager: SwiftAuthManager
    private lateinit var chatStore: SwiftChatHistoryStore
    private var online = true

    private class FakeSupabaseTransport : SupabaseHttpTransport {
        val requests = mutableListOf<Triple<String, String, String>>()
        val usersByEmail = mutableMapOf<String, MutableMap<String, Any>>()
        val profilesByUser = mutableMapOf<String, JSONObject>()
        val statsByUser = mutableMapOf<String, JSONObject>()
        val prefsByUser = mutableMapOf<String, JSONObject>()
        val conversations = linkedMapOf<String, JSONObject>()
        val messages = linkedMapOf<String, JSONObject>()
        val memories = linkedMapOf<String, JSONObject>()
        val connections = linkedMapOf<String, JSONObject>()

        var nextOtpCode = "482910"
        var rateLimitNextOtp = false
        var elevenLabsKeyValid = true

        override suspend fun execute(
            method: String,
            url: String,
            headers: Map<String, String>,
            bodyBytes: ByteArray?,
            contentType: String
        ): SupabaseHttpResponse {
            val body = bodyBytes?.toString(Charsets.UTF_8).orEmpty()
            requests.add(Triple(method, url, body))

            if (url.startsWith("https://api.elevenlabs.io/v1/user")) {
                return if (elevenLabsKeyValid) {
                    SupabaseHttpResponse(200, """{"subscription":{"tier":"creator"}}""")
                } else {
                    SupabaseHttpResponse(401, """{"detail":{"status":"invalid_api_key"}}""")
                }
            }

            val reqJson = try { JSONObject(body) } catch (_: Exception) { JSONObject() }
            val bearerUid = headers["Authorization"]?.removePrefix("Bearer ")
                ?.removePrefix("token_for_").orEmpty()

            return when {
                url.endsWith("/rest/v1/rpc/check_username_available") -> {
                    val requested = reqJson.optString("requested_username", "")
                    val taken = profilesByUser.values.any {
                        it.optString("username").equals(requested, ignoreCase = true)
                    }
                    SupabaseHttpResponse(200, (!taken).toString())
                }
                url.endsWith("/rest/v1/rpc/lookup_login_email") -> {
                    val id = reqJson.optString("identifier", "")
                    val found = profilesByUser.values.firstOrNull {
                        it.optString("username").equals(id, ignoreCase = true) ||
                            it.optString("email").equals(id, ignoreCase = true)
                    }?.optString("email")
                    SupabaseHttpResponse(200, if (found == null) "null" else "\"$found\"")
                }
                url.endsWith("/auth/v1/signup") -> {
                    val email = reqJson.optString("email").lowercase()
                    if (usersByEmail.containsKey(email)) {
                        return SupabaseHttpResponse(422, """{"error_code":"user_already_exists","msg":"User already registered"}""")
                    }
                    val uid = "uid_${usersByEmail.size + 1}"
                    usersByEmail[email] = mutableMapOf(
                        "id" to uid,
                        "email" to email,
                        "password" to reqJson.optString("password"),
                        "verified" to false
                    )
                    // Secure email verification enabled: no session until OTP verified
                    SupabaseHttpResponse(200, """{"id":"$uid","email":"$email"}""")
                }
                url.contains("/auth/v1/token?grant_type=password") -> {
                    val email = reqJson.optString("email").lowercase()
                    val pwd = reqJson.optString("password")
                    val u = usersByEmail[email]
                    if (u == null || u["password"] != pwd) {
                        SupabaseHttpResponse(400, """{"error_code":"invalid_credentials","msg":"Invalid login credentials"}""")
                    } else {
                        val uid = u["id"] as String
                        SupabaseHttpResponse(200, sessionJson(uid, email, "email"))
                    }
                }
                url.endsWith("/auth/v1/otp") || url.endsWith("/auth/v1/resend") || url.endsWith("/auth/v1/recover") -> {
                    if (rateLimitNextOtp) {
                        SupabaseHttpResponse(429, """{"error_code":"over_email_send_rate_limit","msg":"For security purposes, wait before requesting again."}""")
                    } else {
                        SupabaseHttpResponse(200, "{}")
                    }
                }
                url.endsWith("/auth/v1/verify") -> {
                    val email = reqJson.optString("email").lowercase()
                    val token = reqJson.optString("token")
                    val u = usersByEmail[email]
                    if (u == null || token != nextOtpCode) {
                        SupabaseHttpResponse(400, """{"error_code":"otp_expired","msg":"Token has expired or is invalid"}""")
                    } else {
                        u["verified"] = true
                        SupabaseHttpResponse(200, sessionJson(u["id"] as String, email, "email"))
                    }
                }
                url.contains("/auth/v1/token?grant_type=id_token") -> {
                    val idToken = reqJson.optString("id_token")
                    if (idToken.startsWith("invalid")) {
                        SupabaseHttpResponse(401, """{"error_code":"bad_oauth_callback","msg":"Invalid Google token"}""")
                    } else {
                        val email = if (idToken.contains("existing")) "existing@gmail.com" else "newgoogle@gmail.com"
                        val uid = usersByEmail[email]?.get("id") as? String ?: "uid_google_${usersByEmail.size + 1}"
                        usersByEmail.putIfAbsent(email, mutableMapOf("id" to uid, "email" to email, "verified" to true))
                        SupabaseHttpResponse(200, sessionJson(uid, email, "google"))
                    }
                }
                url.contains("/auth/v1/token?grant_type=refresh_token") -> {
                    SupabaseHttpResponse(200, sessionJson("uid_1", "user@example.com", "email"))
                }
                url.endsWith("/auth/v1/user") && method == "PUT" -> {
                    val user = usersByEmail.values.firstOrNull { it["id"] == bearerUid }
                    if (user != null && reqJson.has("password")) {
                        user["password"] = reqJson.optString("password")
                    }
                    SupabaseHttpResponse(200, "{}")
                }
                url.endsWith("/auth/v1/user") && method == "GET" -> {
                    SupabaseHttpResponse(200, """{"id":"$bearerUid","identities":[{"id":"id1","provider":"google","identity_data":{"email":"newgoogle@gmail.com","full_name":"Alex Swift"}}]}""")
                }
                url.endsWith("/auth/v1/logout") -> SupabaseHttpResponse(204, "")
                url.endsWith("/rest/v1/rpc/create_initial_profile") -> {
                    val username = reqJson.optString("p_username")
                    val taken = profilesByUser.values.any { it.optString("username").equals(username, true) }
                    if (taken) {
                        SupabaseHttpResponse(409, """{"message":"USERNAME_TAKEN"}""")
                    } else {
                        val email = usersByEmail.values.firstOrNull { it["id"] == bearerUid }?.get("email") as? String ?: ""
                        val prof = JSONObject().apply {
                            put("id", bearerUid)
                            put("username", username)
                            put("display_name", reqJson.optString("p_display_name", username))
                            put("email", email)
                            put("email_verified", true)
                            put("avatar_type", reqJson.optString("p_avatar_type", "builtin"))
                            put("builtin_avatar_id", reqJson.optString("p_builtin_avatar_id", "neural_core"))
                            put("created_at", SupabaseApiClient.formatIsoTimestamp(System.currentTimeMillis()))
                            put("updated_at", SupabaseApiClient.formatIsoTimestamp(System.currentTimeMillis()))
                        }
                        profilesByUser[bearerUid] = prof
                        statsByUser[bearerUid] = zeroStatsJson(bearerUid)
                        SupabaseHttpResponse(200, prof.toString())
                    }
                }
                url.endsWith("/rest/v1/rpc/change_username_and_reset_stats") -> {
                    val prof = profilesByUser[bearerUid]
                        ?: return SupabaseHttpResponse(404, """{"message":"Profile not found"}""")
                    val lastIso = prof.optString("last_username_change_at", "")
                    val lastMs = SupabaseApiClient.parseIsoTimestamp(lastIso)
                    if (lastMs != null && System.currentTimeMillis() - lastMs < TimeUnit.DAYS.toMillis(30)) {
                        return SupabaseHttpResponse(400, """{"message":"USERNAME_COOLDOWN_ACTIVE"}""")
                    }
                    val newU = reqJson.optString("new_username")
                    val nowIso = SupabaseApiClient.formatIsoTimestamp(System.currentTimeMillis())
                    prof.put("username", newU)
                    prof.put("last_username_change_at", nowIso)
                    val zeroStats = zeroStatsJson(bearerUid).apply { put("stats_reset_at", nowIso) }
                    statsByUser[bearerUid] = zeroStats
                    SupabaseHttpResponse(200, JSONObject().apply {
                        put("profile", prof)
                        put("statistics", zeroStats)
                    }.toString())
                }
                url.endsWith("/rest/v1/rpc/delete_my_account") -> {
                    profilesByUser.remove(bearerUid)
                    statsByUser.remove(bearerUid)
                    prefsByUser.remove(bearerUid)
                    conversations.entries.removeIf { it.value.optString("user_id") == bearerUid }
                    messages.entries.removeIf { it.value.optString("user_id") == bearerUid }
                    memories.entries.removeIf { it.value.optString("user_id") == bearerUid }
                    usersByEmail.entries.removeIf { it.value["id"] == bearerUid }
                    SupabaseHttpResponse(200, "null")
                }
                url.contains("/rest/v1/profiles") && method == "GET" -> {
                    val prof = profilesByUser[bearerUid]
                    val arr = JSONArray().apply { if (prof != null) put(prof) }
                    SupabaseHttpResponse(200, arr.toString())
                }
                url.contains("/rest/v1/profiles") && method == "PATCH" -> {
                    val prof = profilesByUser[bearerUid] ?: JSONObject().apply { put("id", bearerUid) }
                    reqJson.keys().forEach { k -> prof.put(k, reqJson.get(k)) }
                    profilesByUser[bearerUid] = prof
                    SupabaseHttpResponse(200, JSONArray().apply { put(prof) }.toString())
                }
                url.contains("/rest/v1/user_preferences") && method == "POST" -> {
                    prefsByUser[bearerUid] = reqJson
                    SupabaseHttpResponse(201, "")
                }
                url.contains("/rest/v1/user_preferences") && method == "GET" -> {
                    val p = prefsByUser[bearerUid]
                    SupabaseHttpResponse(200, JSONArray().apply { if (p != null) put(p) }.toString())
                }
                url.contains("/rest/v1/account_statistics") && method == "POST" -> {
                    statsByUser[bearerUid] = reqJson
                    SupabaseHttpResponse(201, "")
                }
                url.contains("/rest/v1/account_statistics") && method == "GET" -> {
                    val s = statsByUser[bearerUid]
                    SupabaseHttpResponse(200, JSONArray().apply { if (s != null) put(s) }.toString())
                }
                url.contains("/rest/v1/conversations") && method == "POST" -> {
                    conversations[reqJson.optString("id")] = reqJson
                    SupabaseHttpResponse(201, "")
                }
                url.contains("/rest/v1/conversations") && method == "GET" -> {
                    val arr = JSONArray()
                    conversations.values.filter { it.optString("user_id") == bearerUid }.forEach { arr.put(it) }
                    SupabaseHttpResponse(200, arr.toString())
                }
                url.contains("/rest/v1/messages") && method == "POST" -> {
                    messages[reqJson.optString("id")] = reqJson
                    SupabaseHttpResponse(201, "")
                }
                url.contains("/rest/v1/messages") && method == "GET" -> {
                    val arr = JSONArray()
                    messages.values.filter { it.optString("user_id") == bearerUid }.forEach { arr.put(it) }
                    SupabaseHttpResponse(200, arr.toString())
                }
                url.contains("/rest/v1/user_memories") && method == "POST" -> {
                    memories[reqJson.optString("id")] = reqJson
                    SupabaseHttpResponse(201, "")
                }
                url.contains("/rest/v1/user_memories") && method == "GET" -> {
                    val arr = JSONArray()
                    memories.values.filter { it.optString("user_id") == bearerUid }.forEach { arr.put(it) }
                    SupabaseHttpResponse(200, arr.toString())
                }
                url.contains("/rest/v1/user_memories") && method == "DELETE" -> {
                    val targetId = url.substringAfter("id=eq.", "").substringBefore("&")
                    if (targetId.isNotBlank()) {
                        memories.remove(targetId)
                    } else {
                        memories.entries.removeIf { it.value.optString("user_id") == bearerUid }
                    }
                    SupabaseHttpResponse(204, "")
                }
                url.contains("/rest/v1/connected_accounts") && method == "POST" -> {
                    connections[reqJson.optString("id")] = reqJson
                    SupabaseHttpResponse(201, "")
                }
                url.contains("/rest/v1/connected_accounts") && method == "GET" -> {
                    SupabaseHttpResponse(200, "[]")
                }
                else -> SupabaseHttpResponse(200, "{}")
            }
        }

        private fun sessionJson(uid: String, email: String, provider: String): String = JSONObject().apply {
            put("access_token", "token_for_$uid")
            put("refresh_token", "refresh_for_$uid")
            put("expires_in", 3600)
            put("expires_at", (System.currentTimeMillis() / 1000L) + 3600L)
            put("user", JSONObject().apply {
                put("id", uid)
                put("email", email)
                put("email_confirmed_at", "2026-11-14T10:00:00Z")
                put("app_metadata", JSONObject().apply { put("provider", provider) })
            })
        }.toString()

        private fun zeroStatsJson(uid: String): JSONObject = JSONObject().apply {
            put("user_id", uid)
            put("commands_count", 0)
            put("conversation_count", 0)
            put("message_count", 0)
            put("activity_count", 0)
            put("days_active", 0)
            put("hours_saved", 0.0)
            put("daily_commands", 0)
        }
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        secureStore = SwiftSecureStore(app)
        SupabaseConfigProvider.saveRuntimeOverride(
            secureStore,
            "https://testproj.supabase.co",
            "sb_anon_test_public_key"
        )
        roomDb = SwiftRoomDatabase.createInMemoryForTesting(app)
        fakeTransport = FakeSupabaseTransport()
        authManager = SwiftAuthManager(app, secureStore, fakeTransport, roomDb)
        authManager.clearSessionLocal()
        chatStore = SwiftChatHistoryStore.getInstance(app)
        online = true
    }

    @After
    fun tearDown() {
        authManager.clearSessionLocal()
        roomDb.close()
    }

    @Test
    fun emailSignup_requiresRealOtpVerification_rejectsInvalidOtp_andStartsWithZeroStats() = runBlocking {
        // Reject weak password & mismatched confirm locally before API call
        val weak = authManager.startEmailSignup("swiftdev", "alex@example.com", "weak", "weak")
        assertTrue(weak is AuthFlowOutcome.Error)
        val mismatch = authManager.startEmailSignup("swiftdev", "alex@example.com", "SwiftPass99", "Different99")
        assertTrue(mismatch is AuthFlowOutcome.Error)

        // Valid signup dispatches server OTP without granting unverified active session
        val signup = authManager.startEmailSignup("swiftdev", "alex@example.com", "SwiftPass99", "SwiftPass99")
        assertTrue(signup is AuthFlowOutcome.NeedsOtpVerification)
        assertNull(authManager.getActiveSession())

        val challenge = (signup as AuthFlowOutcome.NeedsOtpVerification).challenge
        assertEquals(OtpPurpose.SIGNUP, challenge.purpose)

        // Reject wrong OTP
        val wrongOtp = authManager.verifyOtpAndComplete(challenge, "000000")
        assertTrue(wrongOtp is AuthFlowOutcome.Error)
        assertNull(authManager.getActiveSession())

        // Resend cooldown enforced strictly (60s)
        val earlyResend = authManager.resendOtp(challenge)
        assertTrue(earlyResend is AuthFlowOutcome.Error)
        assertTrue((earlyResend as AuthFlowOutcome.Error).isRateLimited)

        // Valid server OTP succeeds and creates profile + zeroed stats
        val verified = authManager.verifyOtpAndComplete(challenge, fakeTransport.nextOtpCode)
        assertTrue(verified is AuthFlowOutcome.Authenticated)
        val ok = verified as AuthFlowOutcome.Authenticated
        assertTrue(ok.isNewUser)
        assertEquals("swiftdev", ok.profile?.username)

        val sync = SwiftCloudSyncManager(app, authManager, roomDb, chatStore) { online }
        sync.bindUserAndLoadLocal(ok.session.userId)
        sync.syncFullNow(ok.session.userId)
        val stats = sync.stats.value
        assertEquals(0L, stats.commandsCount)
        assertEquals(0L, stats.conversationCount)
        assertEquals(0L, stats.messageCount)
        assertEquals(0L, stats.activityCount)
    }

    @Test
    fun loginWithUsernameAndEmail_requiresSecondFactorEmailOtp_andSupportsPasswordReset() = runBlocking {
        // Seed verified user
        val signup = authManager.startEmailSignup("nova_user", "nova@example.com", "NovaPass123", "NovaPass123")
            as AuthFlowOutcome.NeedsOtpVerification
        val created = authManager.verifyOtpAndComplete(signup.challenge, fakeTransport.nextOtpCode)
            as AuthFlowOutcome.Authenticated
        authManager.clearSessionLocal()

        // Wrong password rejected cleanly
        val badPwd = authManager.startEmailOrUsernameLogin("nova_user", "WrongPass999")
        assertTrue(badPwd is AuthFlowOutcome.Error)
        assertNull(authManager.getActiveSession())

        // Login with username resolves server-side via lookup_login_email RPC & triggers real email OTP step
        val loginStep1 = authManager.startEmailOrUsernameLogin("nova_user", "NovaPass123")
        assertTrue(loginStep1 is AuthFlowOutcome.NeedsOtpVerification)
        val mfaChallenge = (loginStep1 as AuthFlowOutcome.NeedsOtpVerification).challenge
        assertEquals("nova@example.com", mfaChallenge.email)
        assertEquals(OtpPurpose.LOGIN_MFA, mfaChallenge.purpose)
        assertNull("Session must NOT be active before OTP verified", authManager.getActiveSession())

        // Verify login OTP completes authentication and restores profile
        val loginDone = authManager.verifyOtpAndComplete(mfaChallenge, fakeTransport.nextOtpCode)
        assertTrue(loginDone is AuthFlowOutcome.Authenticated)
        assertEquals(created.session.userId, (loginDone as AuthFlowOutcome.Authenticated).session.userId)

        // Password reset recovery OTP flow updates credentials cleanly
        val resetStep = authManager.sendPasswordReset("nova@example.com")
        assertTrue(resetStep is AuthFlowOutcome.NeedsOtpVerification)
        val resetDone = authManager.verifyRecoveryAndSetPassword(
            "nova@example.com",
            fakeTransport.nextOtpCode,
            "NewSwiftPass77",
            "NewSwiftPass77"
        )
        assertTrue(resetDone is AuthFlowOutcome.MessageSuccess)
    }

    @Test
    fun googleOAuth_routesNewUserToProfileSetup_andRestoresExistingAccount() = runBlocking {
        // New Google user -> NeedsGoogleProfileSetup
        val newOutcome = authManager.completeGoogleIdTokenSignIn("valid_google_new_id_token", displayNameHint = "Alex")
        assertTrue(newOutcome is AuthFlowOutcome.NeedsGoogleProfileSetup)

        val completed = authManager.completeGoogleProfileSetup(
            username = "alex_google",
            displayName = "Alex Cloud",
            builtinAvatarId = "cosmic_orb"
        )
        assertTrue(completed is AuthFlowOutcome.Authenticated)
        assertEquals("alex_google", (completed as AuthFlowOutcome.Authenticated).profile?.username)
        authManager.clearSessionLocal()

        // Existing Google user -> restores profile without asking for setup again
        fakeTransport.usersByEmail["existing@gmail.com"] = mutableMapOf("id" to "uid_existing_g", "email" to "existing@gmail.com", "verified" to true)
        fakeTransport.profilesByUser["uid_existing_g"] = JSONObject().apply {
            put("id", "uid_existing_g")
            put("username", "returning_hero")
            put("display_name", "Returning Hero")
            put("email", "existing@gmail.com")
        }
        val existingOutcome = authManager.completeGoogleIdTokenSignIn("valid_existing_google_token")
        assertTrue(existingOutcome is AuthFlowOutcome.Authenticated)
        assertEquals("returning_hero", (existingOutcome as AuthFlowOutcome.Authenticated).profile?.username)
    }

    @Test
    fun usernameChange_resetsStatsToZero_preservesChatsAndMemories_andEnforces30DayRule() = runBlocking {
        val signup = authManager.startEmailSignup("alpha_one", "alpha@example.com", "AlphaPass123", "AlphaPass123")
            as AuthFlowOutcome.NeedsOtpVerification
        val auth = authManager.verifyOtpAndComplete(signup.challenge, fakeTransport.nextOtpCode)
            as AuthFlowOutcome.Authenticated
        val uid = auth.session.userId

        val sync = SwiftCloudSyncManager(app, authManager, roomDb, chatStore) { online }
        sync.bindUserAndLoadLocal(uid)

        // Accumulate real commands, conversation, memory
        val thread = chatStore.createNewThread("app")
        chatStore.appendMessage(thread.id, ChatMessage(sender = "user", text = "Remember my favorite synthwave track"))
        sync.syncThread(thread)
        sync.syncMemory(MemoryRecord(id = "mem_1", key = "music", value = "Synthwave", category = "preference"))
        sync.recordCommandExecuted(commandsDelta = 5L, messagesDelta = 2L, newConversation = true)
        assertEquals(5L, sync.stats.value.commandsCount)
        assertEquals(1L, sync.stats.value.conversationCount)

        // Change username -> resets all stats to 0 while keeping chat history and memory untouched
        val changeRes = sync.changeUsernameWithStatsReset("alpha_two")
        assertTrue(changeRes.isSuccess)
        assertEquals("alpha_two", sync.profile.value?.username)
        assertEquals(0L, sync.stats.value.commandsCount)
        assertEquals(0L, sync.stats.value.conversationCount)
        assertEquals(0L, sync.stats.value.messageCount)
        assertEquals(0L, sync.stats.value.activityCount)
        assertTrue(chatStore.threads.value.any { it.id == thread.id })
        assertEquals(1, roomDb.memoryDao().getMemoriesForUser(uid).size)

        // Second username change within 30 days MUST be rejected (~30 days left)
        val remainingDays = sync.getUsernameChangeRemainingDays(sync.profile.value!!)
        assertTrue(remainingDays in 29..30)
        val blocked = sync.changeUsernameWithStatsReset("alpha_three")
        assertTrue(blocked.isFailure)
        assertEquals("alpha_two", sync.profile.value?.username)
    }

    @Test
    fun offlineChangesQueueAndSyncOnReconnectWithoutDuplicates_andIsolateUsers() = runBlocking {
        // User A creates offline edits while disconnected
        val signupA = authManager.startEmailSignup("user_alpha", "ua@example.com", "PassAlpha1", "PassAlpha1")
            as AuthFlowOutcome.NeedsOtpVerification
        val authA = authManager.verifyOtpAndComplete(signupA.challenge, fakeTransport.nextOtpCode)
            as AuthFlowOutcome.Authenticated
        val uidA = authA.session.userId

        online = false
        val sync = SwiftCloudSyncManager(app, authManager, roomDb, chatStore) { online }
        sync.bindUserAndLoadLocal(uidA)
        val threadA = chatStore.createNewThread("app")
        val msgA = ChatMessage(id = "msg_a_1", sender = "user", text = "Offline secret thought")
        chatStore.appendMessage(threadA.id, msgA)
        sync.syncThread(threadA)
        sync.syncMessage(threadA.id, msgA)
        sync.savePrivacyAndVoicePreferences(
            privacy = SwiftPrivacySettings(allowDiagnostics = false, saveLongTermMemory = true),
            voice = SwiftVoicePreferences(speed = 1.25f, accentLabel = "UK English", languageCode = "en-GB")
        )

        assertTrue(roomDb.syncQueueDao().getPendingCount(uidA) >= 3)
        assertEquals(CloudSyncStatus.OFFLINE_CHANGES_PENDING, sync.syncState.value.status)

        // Reconnect & flush offline queue cleanly with zero duplicate messages
        online = true
        val flushRes = sync.syncFullNow(uidA)
        assertTrue(flushRes.isSuccess)
        assertEquals(0, roomDb.syncQueueDao().getPendingCount(uidA))
        assertEquals(CloudSyncStatus.SYNCED, sync.syncState.value.status)
        assertEquals(1, fakeTransport.messages.values.count { it.optString("id") == "msg_a_1" })

        // Switch to User B -> complete data isolation in Room and ChatHistoryStore
        authManager.clearSessionLocal()
        val signupB = authManager.startEmailSignup("user_beta", "ub@example.com", "PassBeta1", "PassBeta1")
            as AuthFlowOutcome.NeedsOtpVerification
        val authB = authManager.verifyOtpAndComplete(signupB.challenge, fakeTransport.nextOtpCode)
            as AuthFlowOutcome.Authenticated
        val uidB = authB.session.userId
        sync.bindUserAndLoadLocal(uidB, isolateOtherUsers = true)

        assertEquals(0, roomDb.chatDao().getThreadsForUser(uidA).size)
        assertFalse(chatStore.threads.value.any { it.id == threadA.id })
        assertEquals("user_beta", sync.profile.value?.username)
    }

    @Test
    fun connectionsElevenLabsVerification_voicePrefs_unconfiguredFail_andPermanentDeletion() = runBlocking {
        val signup = authManager.startEmailSignup("del_user", "del@example.com", "DeletePass1", "DeletePass1")
            as AuthFlowOutcome.NeedsOtpVerification
        val auth = authManager.verifyOtpAndComplete(signup.challenge, fakeTransport.nextOtpCode)
            as AuthFlowOutcome.Authenticated
        val uid = auth.session.userId

        // Connections: ElevenLabs live check (valid vs rejected)
        val connMgr = SwiftConnectionsManager(app, authManager, roomDb, secureStore, fakeTransport)
        fakeTransport.elevenLabsKeyValid = false
        assertTrue(connMgr.connectElevenLabsKey(uid, "xi_bad_key").isFailure)

        fakeTransport.elevenLabsKeyValid = true
        val elOk = connMgr.connectElevenLabsKey(uid, "xi_live_verified_key")
        assertTrue(elOk.isSuccess)
        assertEquals(
            ConnectionStatus.CONNECTED,
            connMgr.connections.value.first { it.provider == "elevenlabs" }.status
        )

        // Voice Engine preference sanitization + reset
        val voiceEngine = SwiftVoiceEngine(app, fakeTransport)
        voiceEngine.applyPreferences(SwiftVoicePreferences(gender = "female", speed = 5.0f, pitch = 0.9f))
        assertEquals(2.0f, voiceEngine.currentSpeechRate.value, 0.01f)
        voiceEngine.resetToDefault()
        assertEquals(SwiftVoiceEngine.DEFAULT_SPEECH_RATE, voiceEngine.currentSpeechRate.value, 0.01f)
        voiceEngine.destroy()

        // JSON Data Export never exposes tokens or ElevenLabs key
        val sync = SwiftCloudSyncManager(app, authManager, roomDb, chatStore) { online }
        sync.bindUserAndLoadLocal(uid)
        val exported = sync.exportUserDataJson(uid)
        assertFalse(exported.contains("token_for_"))
        assertFalse(exported.contains("xi_live_verified_key"))
        assertTrue(exported.contains("del_user"))

        // Permanent deletion deletes server account, Room records, and local session
        val deleted = authManager.permanentlyDeleteAccount()
        assertTrue(deleted is AuthFlowOutcome.MessageSuccess)
        assertNull(authManager.getActiveSession())
        assertNull(roomDb.accountDao().getProfile(uid))
        assertNull(fakeTransport.profilesByUser[uid])

        // Unconfigured backend fails cleanly instead of using a fake login
        SupabaseConfigProvider.saveRuntimeOverride(secureStore, "", "")
        val unconfigured = SwiftAuthManager(app, secureStore, fakeTransport, roomDb)
        assertFalse(unconfigured.isBackendConfigured())
        assertTrue(unconfigured.startEmailSignup("abc", "a@b.com", "ValidPass1", "ValidPass1") is AuthFlowOutcome.Error)
    }

    @Test
    fun memoryIsolation_cloudPull_offlineDelete_andThreadRenameRestore() = runBlocking {
        val memoryManager = SwiftMemoryManager.getInstance(app)

        // User A signs up
        val signupA = authManager.startEmailSignup("mem_alpha", "mema@example.com", "MemPass123", "MemPass123")
            as AuthFlowOutcome.NeedsOtpVerification
        val authA = authManager.verifyOtpAndComplete(signupA.challenge, fakeTransport.nextOtpCode)
            as AuthFlowOutcome.Authenticated
        val uidA = authA.session.userId

        val sync = SwiftCloudSyncManager(app, authManager, roomDb, chatStore, memoryManager) { online }
        sync.bindUserAndLoadLocal(uidA)

        // Pre-populate a cloud-side memory for User A (e.g., created on another device)
        fakeTransport.memories["mem_cloud_1"] = JSONObject().apply {
            put("id", "mem_cloud_1")
            put("user_id", uidA)
            put("memory_key", "Editor")
            put("memory_value", "Prefers concise dark cards")
            put("category", "PREFERENCE")
            put("created_at", SupabaseApiClient.formatIsoTimestamp(System.currentTimeMillis()))
            put("updated_at", SupabaseApiClient.formatIsoTimestamp(System.currentTimeMillis()))
        }

        // Full sync pulls cloud memory into Room and SwiftMemoryManager
        assertTrue(sync.syncFullNow(uidA).isSuccess)
        assertEquals(1, memoryManager.memories.value.size)
        assertEquals("Editor", memoryManager.memories.value.first().key)

        // Add local memory & verify offline deletion queues and deletes on server after reconnect
        val localRec = memoryManager.remember("Project", "SWIFT Launch", "PROJECT")
        sync.syncMemory(localRec)
        assertTrue(fakeTransport.memories.containsKey(localRec.id))

        online = false
        assertTrue(memoryManager.forgetById(localRec.id))
        sync.deleteMemory(localRec.id)
        assertEquals(1, roomDb.syncQueueDao().getPendingCount(uidA))
        assertTrue(fakeTransport.memories.containsKey(localRec.id))

        online = true
        assertTrue(sync.syncFullNow(uidA).isSuccess)
        assertFalse(fakeTransport.memories.containsKey(localRec.id))
        assertEquals(1, memoryManager.memories.value.size)

        // Verify chat thread rename, delete, and restore round-trip
        val thread = chatStore.createNewThread("app")
        assertTrue(chatStore.renameThread(thread.id, "Cloud Architecture"))
        assertEquals("Cloud Architecture", chatStore.threads.value.first { it.id == thread.id }.title)
        chatStore.deleteThread(thread.id)
        assertFalse(chatStore.threads.value.any { it.id == thread.id })
        assertTrue(chatStore.deletedThreads.value.any { it.id == thread.id })
        val restored = chatStore.restoreThread(thread.id)
        assertNotNull(restored)
        assertTrue(chatStore.threads.value.any { it.id == thread.id })

        // Switch to User B -> User A's memories MUST NEVER appear for User B
        authManager.clearSessionLocal()
        val signupB = authManager.startEmailSignup("mem_beta", "memb@example.com", "MemPass123", "MemPass123")
            as AuthFlowOutcome.NeedsOtpVerification
        val authB = authManager.verifyOtpAndComplete(signupB.challenge, fakeTransport.nextOtpCode)
            as AuthFlowOutcome.Authenticated
        sync.bindUserAndLoadLocal(authB.session.userId, isolateOtherUsers = true)
        assertEquals(0, memoryManager.memories.value.size)
    }
}
