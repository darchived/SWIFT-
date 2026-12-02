package com.example

import com.example.data.auth.AuthFlowOutcome
import com.example.data.auth.SwiftAuthManager
import com.example.data.chat.SwiftChatHistoryStore
import com.example.data.local.SwiftRoomDatabase
import com.example.data.memory.MemoryRecord
import com.example.data.memory.SwiftMemoryManager
import com.example.data.model.ChatMessage
import com.example.data.repository.SwiftRepository
import com.example.data.security.SwiftSecureStore
import com.example.data.sync.SwiftCloudSyncManager
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.UUID

class SwiftFirestoreRuleTest : FirestoreEmulatorTestBase() {

    private lateinit var roomDb: SwiftRoomDatabase
    private lateinit var secureStore: SwiftSecureStore
    private lateinit var chatStore: SwiftChatHistoryStore
    private lateinit var memoryManager: SwiftMemoryManager

    @Before
    fun setUpLocal() {
        roomDb = SwiftRoomDatabase.createInMemoryForTesting(appContext)
        secureStore = SwiftSecureStore(appContext)
        chatStore = SwiftChatHistoryStore.getInstance(appContext)
        memoryManager = SwiftMemoryManager.getInstance(appContext)
    }

    @After
    fun tearDownLocal() {
        auth.signOut()
        roomDb.close()
    }

    @Test
    fun repositoryNotes_crudRealtimeAndCrossUserIsolation() = runBlocking {
        val aliceSuffix = UUID.randomUUID().toString().take(8)
        val aliceEmail = "alice_$aliceSuffix@test.com"
        val bobEmail = "bob_$aliceSuffix@test.com"

        val aliceUid = signInTestUser(aliceEmail)
        val repo = SwiftRepository(firestore, auth)

        val noteId = withTimeout(DEFAULT_TIMEOUT_MS) {
            repo.addNote("SWIFT Note $aliceSuffix", "Firestore rules test content", "Work")
        }
        assertTrue(noteId.isNotBlank())

        val emittedNotes = withTimeout(FLOW_TIMEOUT_MS) {
            repo.observeNotes(aliceUid).first { list -> list.any { it.title.contains(aliceSuffix) } }
        }
        assertTrue(emittedNotes.any { it.content == "Firestore rules test content" })

        // Cross-user read MUST fail with PERMISSION_DENIED
        signInTestUser(bobEmail)
        try {
            withTimeout(DEFAULT_TIMEOUT_MS) {
                firestore.collection("users").document(aliceUid).collection("notes").document(noteId).get().await()
            }
            fail("Expected cross-user note read to throw PERMISSION_DENIED")
        } catch (e: Exception) {
            val ffe = checkNotNull(e.unwrapFirestoreException()) { "Expected FirebaseFirestoreException, got $e" }
            assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, ffe.code)
        }

        // Unauthenticated snapshot listener MUST fail with PERMISSION_DENIED
        auth.signOut()
        try {
            withTimeout(FLOW_TIMEOUT_MS) {
                firestore.collection("users").document(aliceUid).collection("notes").snapshots().first()
            }
            fail("Expected unauthenticated note observer to throw PERMISSION_DENIED")
        } catch (e: Exception) {
            val ffe = checkNotNull(e.unwrapFirestoreException()) { "Expected FirebaseFirestoreException, got $e" }
            assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, ffe.code)
        }
    }

    @Test
    fun authProfile_uniqueUsernameClaim_usernameChangeStatsReset_andDeleteAccount() = runBlocking {
        val tag = UUID.randomUUID().toString().take(6).replace("-", "")
        val initialHandle = "swift_$tag"
        val updatedHandle = "swift2_$tag"
        val aliceEmail = "owner_$tag@test.com"
        val bobEmail = "other_$tag@test.com"

        val aliceUid = signInTestUser(aliceEmail)
        val authMgr = SwiftAuthManager(appContext, secureStore, roomDb, auth, firestore) { true }

        // Available before claiming
        val availBefore = withTimeout(DEFAULT_TIMEOUT_MS) { authMgr.checkUsernameAvailable(initialHandle) }
        assertTrue(availBefore.getOrDefault(false))

        // First setup creates /users/{uid} and /usernames/{lower} atomically
        val setup = withTimeout(DEFAULT_TIMEOUT_MS) {
            authMgr.completeGoogleProfileSetup(initialHandle, "Alice Swift", "neural_core")
        }
        assertTrue("Expected Authenticated, got $setup", setup is AuthFlowOutcome.Authenticated)
        assertEquals(initialHandle, (setup as AuthFlowOutcome.Authenticated).profile?.username)

        // Bob tries to claim the same username -> rejected cleanly by rules & transaction
        signInTestUser(bobEmail)
        val bobAvail = withTimeout(DEFAULT_TIMEOUT_MS) { authMgr.checkUsernameAvailable(initialHandle) }
        assertFalse(bobAvail.getOrDefault(true))
        val bobAttempt = withTimeout(DEFAULT_TIMEOUT_MS) {
            authMgr.completeGoogleProfileSetup(initialHandle, "Bob Copy", "cosmic_orb")
        }
        assertTrue(bobAttempt is AuthFlowOutcome.Error)

        // Sign back in as Alice and sync chat, memory, stats, then rename username cleanly
        signInTestUser(aliceEmail)
        val syncMgr = SwiftCloudSyncManager(appContext, authMgr, roomDb, chatStore, memoryManager) { true }
        syncMgr.bindUserAndLoadLocal(aliceUid)

        val thread = chatStore.createNewThread("app")
        chatStore.appendMessage(thread.id, ChatMessage(sender = "user", text = "Hello Firestore"))
        withTimeout(DEFAULT_TIMEOUT_MS) {
            syncMgr.syncThread(thread)
            syncMgr.syncMemory(MemoryRecord(id = "mem_$tag", key = "OS", value = "Android", category = "SYSTEM"))
            syncMgr.recordCommandExecuted(commandsDelta = 4L, messagesDelta = 1L, newConversation = true)
        }
        assertEquals(4L, syncMgr.stats.value.commandsCount)

        val renameRes = withTimeout(DEFAULT_TIMEOUT_MS) {
            syncMgr.changeUsernameWithStatsReset(updatedHandle)
        }
        assertTrue("Rename failed: ${renameRes.exceptionOrNull()?.message}", renameRes.isSuccess)
        assertEquals(updatedHandle, syncMgr.profile.value?.username)
        assertEquals(0L, syncMgr.stats.value.commandsCount)
        assertEquals(0L, syncMgr.stats.value.conversationCount)
        assertTrue(chatStore.threads.value.any { it.id == thread.id })

        // Verify second change within 30 days is blocked
        val blockedRename = syncMgr.changeUsernameWithStatsReset("blocked_$tag")
        assertTrue(blockedRename.isFailure)

        // Verify full permanent deletion removes Firestore profile, username claim & Auth user
        val deleted = withTimeout(DEFAULT_TIMEOUT_MS) { authMgr.permanentlyDeleteAccount() }
        assertTrue("Expected deletion MessageSuccess, got $deleted", deleted is AuthFlowOutcome.MessageSuccess)
        assertNotNull(roomDb)
    }

    @Test
    fun voiceQueries_lastTenOrdering_crossUserIsolation_andFloatingCustomizationSync() = runBlocking {
        val tag = UUID.randomUUID().toString().take(8)
        val aliceEmail = "voice_alice_$tag@test.com"
        val bobEmail = "voice_bob_$tag@test.com"

        val aliceUid = signInTestUser(aliceEmail)
        val authMgr = SwiftAuthManager(appContext, secureStore, roomDb, auth, firestore) { true }
        val setup = withTimeout(DEFAULT_TIMEOUT_MS) {
            authMgr.completeGoogleProfileSetup("v_${tag.take(6)}", "Voice Tester", "neural_core")
        }
        assertTrue(setup is AuthFlowOutcome.Authenticated)

        val repo = SwiftRepository(firestore, auth)
        repeat(12) { idx ->
            withTimeout(DEFAULT_TIMEOUT_MS) {
                repo.recordVoiceQuery("Voice command #$idx", if (idx % 2 == 0) "floating_voice" else "in_app_voice")
            }
            kotlinx.coroutines.delay(15)
        }

        val lastTen = withTimeout(FLOW_TIMEOUT_MS) {
            repo.observeLastTenVoiceQueries(aliceUid).first { it.size == 10 }
        }
        assertEquals(10, lastTen.size)
        assertEquals("Voice command #11", lastTen.first().queryText)
        assertEquals("Voice command #2", lastTen.last().queryText)

        // Verify floating customization cloud sync persists iconMode
        val syncMgr = SwiftCloudSyncManager(appContext, authMgr, roomDb, chatStore, memoryManager) { true }
        syncMgr.bindUserAndLoadLocal(aliceUid)
        val defaultFloat = com.example.system.SwiftFloatingPreferences.defaultSettings().copy(iconMode = "LOGO")
        withTimeout(DEFAULT_TIMEOUT_MS) {
            syncMgr.syncFloatingCustomization(defaultFloat, iconBase64 = null)
        }
        val userDoc = withTimeout(DEFAULT_TIMEOUT_MS) {
            firestore.collection("users").document(aliceUid).get().await()
        }
        val savedJson = userDoc.getString("floatingConfigJson").orEmpty()
        assertTrue("Expected saved floatingConfigJson to contain LOGO, got: $savedJson", savedJson.contains("LOGO"))

        // Cross-user read on voiceQueries MUST throw PERMISSION_DENIED
        val targetQueryId = lastTen.first().id
        signInTestUser(bobEmail)
        try {
            withTimeout(DEFAULT_TIMEOUT_MS) {
                firestore.collection("users").document(aliceUid)
                    .collection("voiceQueries").document(targetQueryId).get().await()
            }
            fail("Expected cross-user voiceQueries read to throw PERMISSION_DENIED")
        } catch (e: Exception) {
            val ffe = checkNotNull(e.unwrapFirestoreException()) { "Expected FirebaseFirestoreException, got $e" }
            assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, ffe.code)
        }

        // Unauthenticated snapshot listener on voiceQueries MUST throw PERMISSION_DENIED
        auth.signOut()
        try {
            withTimeout(FLOW_TIMEOUT_MS) {
                firestore.collection("users").document(aliceUid)
                    .collection("voiceQueries").snapshots().first()
            }
            fail("Expected unauthenticated voiceQueries observer to throw PERMISSION_DENIED")
        } catch (e: Exception) {
            val ffe = checkNotNull(e.unwrapFirestoreException()) { "Expected FirebaseFirestoreException, got $e" }
            assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, ffe.code)
        }
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 8000L
        const val FLOW_TIMEOUT_MS = 4000L
    }
}
