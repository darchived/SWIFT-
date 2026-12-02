package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AuthDiagStage
import com.example.data.auth.SwiftAuthDiagnostics
import com.example.data.auth.SwiftAuthManager
import com.example.data.chat.SwiftChatHistoryStore
import com.example.data.connections.SwiftConnectionsManager
import com.example.data.local.CachedConnectionEntity
import com.example.data.local.CachedMemoryEntity
import com.example.data.local.CachedProfileEntity
import com.example.data.local.CachedStatsEntity
import com.example.data.local.CachedThreadEntity
import com.example.data.local.SwiftRoomDatabase
import com.example.data.local.SyncQueueEntity
import com.example.data.memory.SwiftMemoryManager
import com.example.data.model.ConnectionStatus
import com.example.data.model.SwiftVoicePreferences
import com.example.data.security.SwiftKeyConfigProvider
import com.example.data.security.SwiftSecureStore
import com.example.util.SwiftHttpResponse
import com.example.util.SwiftHttpTransport
import com.example.util.SwiftVoiceEngine
import kotlinx.coroutines.runBlocking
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SwiftAccountSystemTest {

    private lateinit var app: Application
    private lateinit var secureStore: SwiftSecureStore
    private lateinit var roomDb: SwiftRoomDatabase
    private lateinit var fakeTransport: FakeSwiftHttpTransport
    private lateinit var chatStore: SwiftChatHistoryStore

    private class FakeSwiftHttpTransport : SwiftHttpTransport {
        var elevenLabsKeyValid = true

        override suspend fun execute(
            method: String,
            url: String,
            headers: Map<String, String>,
            bodyBytes: ByteArray?,
            contentType: String
        ): SwiftHttpResponse {
            return if (url.startsWith("https://api.elevenlabs.io/v1/user")) {
                if (elevenLabsKeyValid) {
                    SwiftHttpResponse(200, """{"subscription":{"tier":"creator"}}""")
                } else {
                    SwiftHttpResponse(401, """{"detail":{"status":"invalid_api_key"}}""")
                }
            } else {
                SwiftHttpResponse(200, "{}")
            }
        }
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        secureStore = SwiftSecureStore(app)
        SwiftAuthDiagnostics.clearForTesting()
        roomDb = SwiftRoomDatabase.createInMemoryForTesting(app)
        fakeTransport = FakeSwiftHttpTransport()
        chatStore = SwiftChatHistoryStore.getInstance(app)
    }

    @After
    fun tearDown() {
        roomDb.close()
    }

    @Test
    fun firebaseConfigInspection_andUsernameValidation_workCorrectly() {
        val inspection = SwiftKeyConfigProvider.inspectFirebase(app)
        assertTrue(inspection.firestoreDatabaseId.isNotBlank())
        assertTrue(inspection.hasGoogleWebClientId)

        assertNull(SwiftAuthManager.USERNAME_REGEX.matches("swift_dev_01").takeIf { !it })
        assertTrue(SwiftAuthManager.USERNAME_REGEX.matches("swift_dev_01"))
        assertFalse(SwiftAuthManager.USERNAME_REGEX.matches("ab"))
        assertFalse(SwiftAuthManager.USERNAME_REGEX.matches("bad user!"))
    }

    @Test
    fun diagnosticsRedactor_stripsTokensKeysAndPasswords() {
        val raw = "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig api=AIzaSyA1234567890123456789012 password=MySecret99&xi-api-key=xi_live_abc"
        val clean = SwiftAuthDiagnostics.redactSecrets(raw)
        assertFalse(clean.contains("eyJhbGci"))
        assertFalse(clean.contains("AIzaSy"))
        assertFalse(clean.contains("MySecret99"))
        assertFalse(clean.contains("xi_live_abc"))

        SwiftAuthDiagnostics.record(
            stage = AuthDiagStage.FIREBASE_AUTH,
            success = false,
            errorCategory = "AUTH_FAIL",
            detail = raw
        )
        val diagSummary = SwiftAuthDiagnostics.snapshot.value.lastErrorSummary.orEmpty()
        assertFalse(diagSummary.contains("MySecret99"))
        assertFalse(diagSummary.contains("AIzaSy"))
    }

    @Test
    fun roomUserIsolation_wipesOtherUsersDataCleanly() = runBlocking {
        val now = System.currentTimeMillis()
        roomDb.accountDao().upsertProfile(
            CachedProfileEntity(
                userId = "user_a",
                username = "alpha",
                displayName = "Alpha",
                email = "a@test.com",
                emailVerified = true,
                bio = "",
                avatarType = "builtin",
                builtinAvatarId = "neural_core",
                avatarUrl = null,
                avatarBgHex = "#102840",
                avatarAccentHex = "#00D4FF",
                avatarDecoration = "none",
                profileTheme = "midnight",
                lastUsernameChangeAt = null,
                createdAt = now,
                updatedAt = now
            )
        )
        roomDb.accountDao().upsertStats(
            CachedStatsEntity(
                userId = "user_a",
                commandsCount = 12L,
                conversationCount = 0L,
                messageCount = 0L,
                activityCount = 0L,
                daysActive = 1L,
                hoursSaved = 0.2,
                dailyCommands = 12L,
                statsResetAt = null,
                updatedAt = now
            )
        )
        roomDb.chatDao().upsertThread(CachedThreadEntity("t_a", "user_a", "Alpha Chat", "app", false, now, now))
        roomDb.memoryDao().upsertMemory(CachedMemoryEntity("m_a", "user_a", "Theme", "Dark", "PREF", now, now))
        roomDb.syncQueueDao().enqueue(
            SyncQueueEntity(
                userId = "user_a",
                entityType = "thread",
                entityId = "t_a",
                operation = "upsert",
                payloadJson = "{}",
                createdAt = now
            )
        )

        roomDb.accountDao().upsertProfile(
            CachedProfileEntity(
                userId = "user_b",
                username = "beta",
                displayName = "Beta",
                email = "b@test.com",
                emailVerified = true,
                bio = "",
                avatarType = "builtin",
                builtinAvatarId = "neural_core",
                avatarUrl = null,
                avatarBgHex = "#102840",
                avatarAccentHex = "#00D4FF",
                avatarDecoration = "none",
                profileTheme = "midnight",
                lastUsernameChangeAt = null,
                createdAt = now,
                updatedAt = now
            )
        )

        roomDb.isolateActiveUser("user_b")

        assertNull(roomDb.accountDao().getProfile("user_a"))
        assertEquals(0, roomDb.chatDao().getThreadsForUser("user_a").size)
        assertEquals(0, roomDb.memoryDao().getMemoriesForUser("user_a").size)
        assertEquals(0, roomDb.syncQueueDao().getPendingCount("user_a"))
        assertNotNull(roomDb.accountDao().getProfile("user_b"))
    }

    @Test
    fun memoryIsolation_threadLifecycle_voiceSanitization_andElevenLabsVerification() = runBlocking {
        val memoryManager = SwiftMemoryManager.getInstance(app)
        memoryManager.bindToUser("user_mem_1")
        val rec = memoryManager.remember("Editor", "Dark Slate", "PREFERENCE")
        assertEquals(1, memoryManager.memories.value.size)

        memoryManager.bindToUser("user_mem_2")
        assertEquals(0, memoryManager.memories.value.size)

        memoryManager.bindToUser("user_mem_1")
        assertTrue(memoryManager.forgetById(rec.id))
        assertEquals(0, memoryManager.memories.value.size)

        val thread = chatStore.createNewThread("app")
        assertTrue(chatStore.renameThread(thread.id, "Firebase Architecture"))
        assertEquals("Firebase Architecture", chatStore.threads.value.first { it.id == thread.id }.title)
        chatStore.deleteThread(thread.id)
        assertFalse(chatStore.threads.value.any { it.id == thread.id })
        assertTrue(chatStore.deletedThreads.value.any { it.id == thread.id })
        assertNotNull(chatStore.restoreThread(thread.id))
        assertTrue(chatStore.threads.value.any { it.id == thread.id })

        val voiceEngine = SwiftVoiceEngine(app, fakeTransport)
        voiceEngine.applyPreferences(SwiftVoicePreferences(gender = "female", speed = 5.0f, pitch = 0.9f))
        assertEquals(2.0f, voiceEngine.currentSpeechRate.value, 0.01f)
        voiceEngine.resetToDefault()
        assertEquals(SwiftVoiceEngine.DEFAULT_SPEECH_RATE, voiceEngine.currentSpeechRate.value, 0.01f)
        voiceEngine.destroy()

        val authMgr = SwiftAuthManager(app, secureStore, roomDb) { false }
        val connMgr = SwiftConnectionsManager(app, authMgr, roomDb, secureStore, fakeTransport)

        fakeTransport.elevenLabsKeyValid = false
        assertTrue(connMgr.connectElevenLabsKey("uid_test", "xi_bad_key").isFailure)

        fakeTransport.elevenLabsKeyValid = true
        val okRes = connMgr.connectElevenLabsKey("uid_test", "xi_good_key")
        assertTrue(okRes.isSuccess)
        assertEquals(
            ConnectionStatus.CONNECTED,
            connMgr.connections.value.first { it.provider == "elevenlabs" }.status
        )
        connMgr.disconnectProvider("uid_test", "elevenlabs")
        assertEquals(
            ConnectionStatus.DISCONNECTED,
            connMgr.connections.value.first { it.provider == "elevenlabs" }.status
        )
        roomDb.connectionDao().upsertConnection(
            CachedConnectionEntity("uid_test_google", "uid_test", "google", "Google", "", "connected", null, null, "", "", null, 1L)
        )
        val userConnections = roomDb.connectionDao().getConnectionsForUser("uid_test")
        assertEquals(2, userConnections.size)
        assertTrue(userConnections.any { it.provider == "google" })
        assertTrue(userConnections.any { it.provider == "elevenlabs" })
    }
}
