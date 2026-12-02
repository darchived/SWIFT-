package com.example

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.SwiftIntentRouter
import com.example.data.ai.UserIntent
import com.example.data.chat.SwiftChatHistoryStore
import com.example.data.local.LibraryFolderEntity
import com.example.data.local.SwiftRoomDatabase
import com.example.data.model.ChatImageItem
import com.example.data.model.ChatMessage
import com.example.data.model.LibraryCategoryFilter
import com.example.data.model.LibraryOrigin
import com.example.data.model.SwiftCodeLanguage
import com.example.system.SwiftAutomationEngine
import com.example.system.SwiftCodingStudioEngine
import com.example.system.SwiftConnectManager
import com.example.system.SwiftCropRatio
import com.example.system.SwiftImageAssistant
import com.example.system.SwiftImageEditorEngine
import com.example.system.SwiftImageFilter
import com.example.system.SwiftLibraryManager
import com.example.system.SwiftUpdateAndChangelogManager
import com.example.util.SwiftHttpResponse
import com.example.util.SwiftHttpTransport
import com.example.util.SwiftNetworkMonitor
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SwiftEcosystemTest {

    private lateinit var app: Application
    private lateinit var roomDb: SwiftRoomDatabase

    private class FakeTransport(
        private val responder: (String, String) -> SwiftHttpResponse
    ) : SwiftHttpTransport {
        override suspend fun execute(
            method: String,
            url: String,
            headers: Map<String, String>,
            bodyBytes: ByteArray?,
            contentType: String
        ): SwiftHttpResponse = responder(method, url)
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        roomDb = SwiftRoomDatabase.createInMemoryForTesting(app)
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val network = cm?.activeNetwork
        if (network != null) {
            val caps = ShadowNetworkCapabilities.newInstance()
            shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            shadowOf(cm).setNetworkCapabilities(network, caps)
        }
        SwiftNetworkMonitor.getInstance(app).refresh()
    }

    @After
    fun tearDown() {
        roomDb.close()
    }

    @Test
    fun roomMigration1To2_preservesExistingUserProfilesThreadsAndMessagesNonDestructively() = runBlocking {
        val dbFile = app.getDatabasePath("migration_test_v1_to_v2.db")
        if (dbFile.exists()) dbFile.delete()
        dbFile.parentFile?.mkdirs()

        // Seed an authentic Room v1 SQLite file directly
        val rawDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        rawDb.execSQL(
            """
            CREATE TABLE cached_profiles (
                userId TEXT NOT NULL PRIMARY KEY, username TEXT NOT NULL, displayName TEXT NOT NULL,
                email TEXT NOT NULL, emailVerified INTEGER NOT NULL, bio TEXT NOT NULL,
                avatarType TEXT NOT NULL, builtinAvatarId TEXT NOT NULL, avatarUrl TEXT,
                avatarBgHex TEXT NOT NULL, avatarAccentHex TEXT NOT NULL, avatarDecoration TEXT NOT NULL,
                profileTheme TEXT NOT NULL, lastUsernameChangeAt INTEGER, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
        rawDb.execSQL(
            """
            CREATE TABLE cached_preferences (
                userId TEXT NOT NULL PRIMARY KEY, themeMode TEXT NOT NULL, reducedMotion INTEGER NOT NULL,
                privacyProfileVisibility TEXT NOT NULL, privacyShowStats INTEGER NOT NULL, privacyShowBio INTEGER NOT NULL,
                privacyChatHistoryCloudSync INTEGER NOT NULL, privacySaveMemory INTEGER NOT NULL, privacyAllowDiagnostics INTEGER NOT NULL,
                voiceProvider TEXT NOT NULL, voiceId TEXT NOT NULL, voiceName TEXT NOT NULL,
                voiceGender TEXT NOT NULL, voiceStyle TEXT NOT NULL, voiceSpeed REAL NOT NULL, voicePitch REAL NOT NULL,
                voiceVolume REAL NOT NULL, voiceLanguage TEXT NOT NULL, voiceAccent TEXT NOT NULL,
                elevenLabsVoiceId TEXT NOT NULL, updatedAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
        rawDb.execSQL(
            """
            CREATE TABLE cached_stats (
                userId TEXT NOT NULL PRIMARY KEY, commandsCount INTEGER NOT NULL, conversationCount INTEGER NOT NULL,
                messageCount INTEGER NOT NULL, activityCount INTEGER NOT NULL, daysActive INTEGER NOT NULL,
                hoursSaved REAL NOT NULL, dailyCommands INTEGER NOT NULL, statsResetAt INTEGER, updatedAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
        rawDb.execSQL(
            "CREATE TABLE cached_threads (id TEXT NOT NULL PRIMARY KEY, userId TEXT NOT NULL, title TEXT NOT NULL, source TEXT NOT NULL, isDeleted INTEGER NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)"
        )
        rawDb.execSQL("CREATE INDEX index_cached_threads_userId_updatedAt ON cached_threads (userId, updatedAt)")
        rawDb.execSQL(
            "CREATE TABLE cached_messages (id TEXT NOT NULL PRIMARY KEY, threadId TEXT NOT NULL, userId TEXT NOT NULL, sender TEXT NOT NULL, text TEXT NOT NULL, timestamp INTEGER NOT NULL, sourceLabel TEXT, isError INTEGER NOT NULL, isLocalFallback INTEGER NOT NULL, attachedFileName TEXT)"
        )
        rawDb.execSQL("CREATE INDEX index_cached_messages_userId_threadId_timestamp ON cached_messages (userId, threadId, timestamp)")
        rawDb.execSQL("CREATE TABLE cached_memories (id TEXT NOT NULL PRIMARY KEY, userId TEXT NOT NULL, memoryKey TEXT NOT NULL, memoryValue TEXT NOT NULL, category TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)")
        rawDb.execSQL("CREATE INDEX index_cached_memories_userId_updatedAt ON cached_memories (userId, updatedAt)")
        rawDb.execSQL("CREATE TABLE cached_connections (id TEXT NOT NULL PRIMARY KEY, userId TEXT NOT NULL, provider TEXT NOT NULL, title TEXT NOT NULL, description TEXT NOT NULL, status TEXT NOT NULL, accountName TEXT, accountEmail TEXT, scopesCsv TEXT NOT NULL, syncStatus TEXT NOT NULL, lastSyncedAt INTEGER, updatedAt INTEGER NOT NULL)")
        rawDb.execSQL("CREATE INDEX index_cached_connections_userId_provider ON cached_connections (userId, provider)")
        rawDb.execSQL("CREATE TABLE sync_queue (queueId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, userId TEXT NOT NULL, entityType TEXT NOT NULL, entityId TEXT NOT NULL, operation TEXT NOT NULL, payloadJson TEXT NOT NULL, createdAt INTEGER NOT NULL, retryCount INTEGER NOT NULL, lastError TEXT)")
        rawDb.execSQL("CREATE INDEX index_sync_queue_userId_createdAt ON sync_queue (userId, createdAt)")

        rawDb.execSQL("INSERT INTO cached_profiles VALUES ('uid_1','st3rlight','Alex','a@b.com',1,'Bio','builtin','swift_cyber',NULL,'#000','#38BDF8','none','obsidian',NULL,100,200)")
        rawDb.execSQL("INSERT INTO cached_threads VALUES ('t_v1','uid_1','Existing v1 Thread','app',0,100,200)")
        rawDb.execSQL("INSERT INTO cached_messages VALUES ('m_v1','t_v1','uid_1','user','Preserved message across 3.0 upgrade',150,NULL,0,0,NULL)")
        rawDb.version = 1
        rawDb.close()

        val migrated = Room.databaseBuilder(app, SwiftRoomDatabase::class.java, dbFile.name)
            .addMigrations(SwiftRoomDatabase.MIGRATION_1_2, SwiftRoomDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()

        try {
            val profile = migrated.accountDao().getProfile("uid_1")
            val threads = migrated.chatDao().getThreadsForUser("uid_1")
            val msgs = migrated.chatDao().getAllMessagesForUser("uid_1")
            assertNotNull(profile)
            assertEquals("st3rlight", profile!!.username)
            assertEquals(1, threads.size)
            assertEquals("Existing v1 Thread", threads[0].title)
            assertFalse(threads[0].archived)
            assertEquals(1, msgs.size)
            assertEquals("Preserved message across 3.0 upgrade", msgs[0].text)

            // Verify newly migrated v2 table works immediately
            migrated.libraryDao().upsertFolder(
                LibraryFolderEntity("f1", "uid_1", "Assets", null, "#38BDF8", "folder", 1L, 1L)
            )
            assertEquals(1, migrated.libraryDao().getFoldersForUser("uid_1").size)
        } finally {
            migrated.close()
            dbFile.delete()
        }
    }

    @Test
    fun intentRouter_handlesSwift30RoutesAndSafetyGuardsAccurately() {
        assertTrue(SwiftIntentRouter.classify("swiftty") is UserIntent.WakeAcknowledge)
        assertTrue(SwiftIntentRouter.classify("hey swiftty") is UserIntent.WakeAcknowledge)

        val negative = SwiftIntentRouter.classify("don't open chrome please")
        assertTrue("Expected Conversation for negative command, got $negative", negative is UserIntent.Conversation)

        val imgSearch = SwiftIntentRouter.classify("find image of candlestick chart")
        assertTrue("Expected SearchWebImages, got $imgSearch", imgSearch is UserIntent.SearchWebImages)

        val imgCreate = SwiftIntentRouter.classify("create an image of cyberpunk skyline")
        assertTrue("Expected CreateImage, got $imgCreate", imgCreate is UserIntent.CreateImage)

        val imgEdit = SwiftIntentRouter.classify("edit this image make it monochrome 1:1")
        assertTrue("Expected EditImage, got $imgEdit", imgEdit is UserIntent.EditImage)

        val research = SwiftIntentRouter.classify("research quantum computing breakthroughs")
        assertTrue("Expected WebResearch, got $research", research is UserIntent.WebResearch)
        assertEquals("quantum computing breakthroughs", (research as UserIntent.WebResearch).query)

        val coding = SwiftIntentRouter.classify("build a python automation tool for csv cleanup")
        assertTrue("Expected CodingProject, got $coding", coding is UserIntent.CodingProject)
        assertEquals("python", (coding as UserIntent.CodingProject).languageHint)

        val chained = SwiftIntentRouter.classify("open youtube then mute volume")
        assertTrue("Expected MultiStepAutomation, got $chained", chained is UserIntent.MultiStepAutomation)
    }

    @Test
    fun chatHistoryStore_branchingEditingRetryReplacementAndPinArchiveWorkCleanly() {
        val store = SwiftChatHistoryStore.getInstance(app)
        store.bindToUser("user_branch_test")
        val t1 = store.createNewThread("app")
        val u1 = ChatMessage(id = "u1", sender = "user", text = "Explain futures trading")
        val a1 = ChatMessage(id = "a1", sender = "swift", text = "Original answer A1")
        val u2 = ChatMessage(id = "u2", sender = "user", text = "Second follow-up")
        store.appendMessage(t1.id, u1)
        store.appendMessage(t1.id, a1)
        store.appendMessage(t1.id, u2)

        // Branch at a1 should exclude u2 and keep original t1 untouched
        val branched = store.branchThreadFromMessage(t1.id, "a1")
        assertNotNull(branched)
        assertEquals(t1.id, branched!!.parentThreadId)
        assertTrue(branched.messages.any { it.text == "Original answer A1" })
        assertFalse(branched.messages.any { it.text == "Second follow-up" })

        val originalAfterBranch = store.threads.value.first { it.id == t1.id }
        assertTrue(originalAfterBranch.messages.any { it.text == "Second follow-up" })

        // Replace assistant message safely
        val replaced = store.replaceAssistantMessage(
            t1.id,
            "a1",
            a1.copy(text = "Regenerated answer A1 v2")
        )
        assertTrue(replaced)
        assertEquals(
            "Regenerated answer A1 v2",
            store.threads.value.first { it.id == t1.id }.messages.first { it.id == "a1" }.text
        )

        // Edit user message truncates trailing messages cleanly
        val edited = store.editUserMessageAndTruncateFollowing(t1.id, "u1", "Explain options trading")
        assertNotNull(edited)
        val afterEdit = store.threads.value.first { it.id == t1.id }
        assertEquals("Explain options trading", afterEdit.messages.last().text)
        assertFalse(afterEdit.messages.any { it.id == "a1" || it.id == "u2" })

        // Feedback, Pin, Archive toggles
        assertTrue(store.togglePinThread(t1.id))
        assertTrue(store.toggleArchiveThread(t1.id))
    }

    @Test
    fun webImageSearchPreservesAttribution_andImageEditorCreatesNonDestructiveCopy() = runBlocking {
        val wikimediaJson = """
            {
              "query": {
                "pages": {
                  "101": {
                    "title": "File:Candlestick_Anatomy.png",
                    "imageinfo": [{
                      "url": "https://upload.wikimedia.org/wikipedia/commons/a/aa/Candlestick_Anatomy.png",
                      "thumburl": "https://upload.wikimedia.org/wikipedia/commons/thumb/a/aa/Candlestick_Anatomy.png/800px-Candlestick_Anatomy.png",
                      "descriptionurl": "https://commons.wikimedia.org/wiki/File:Candlestick_Anatomy.png",
                      "extmetadata": {
                        "Artist": { "value": "<b>FinWiz Contributor</b>" },
                        "LicenseShortName": { "value": "CC BY-SA 4.0" }
                      }
                    }]
                  }
                }
              }
            }
        """.trimIndent()
        val transport = FakeTransport { _, _ -> SwiftHttpResponse(200, wikimediaJson) }
        val results = SwiftImageAssistant.searchWebImages(app, "candlestick chart", transport).getOrThrow()
        assertEquals(1, results.size)
        val first = results.first()
        assertEquals("https://commons.wikimedia.org/wiki/File:Candlestick_Anatomy.png", first.pageUrl)
        assertEquals("FinWiz Contributor", first.author)
        assertEquals("CC BY-SA 4.0", first.license)
        assertEquals(LibraryOrigin.INTERNET_RETRIEVED.code, first.origin)

        // Create real 120x80 source PNG and test non-destructive editor
        val srcBmp = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.CYAN)
        }
        val baos = ByteArrayOutputStream()
        srcBmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
        srcBmp.recycle()
        val srcFile = File(app.cacheDir, "original_source_test.png").apply {
            writeBytes(baos.toByteArray())
        }
        val origBytes = srcFile.readBytes()

        val editedRes = SwiftImageEditorEngine.applyEdit(
            context = app,
            source = ChatImageItem(id = "src1", title = "Source Photo", localCachePath = srcFile.absolutePath),
            filter = SwiftImageFilter.NOIR_MONO,
            cropRatio = SwiftCropRatio.SQUARE,
            overlayCaption = "SWIFT 3.0"
        )
        assertTrue(editedRes.isSuccess)
        val edited = editedRes.getOrThrow()
        assertEquals(LibraryOrigin.EDITED.code, edited.origin)
        assertEquals("src1", edited.editedFromId)
        assertNotEquals(srcFile.absolutePath, edited.localCachePath)
        val outFile = File(edited.localCachePath!!)
        assertTrue(outFile.exists() && outFile.length() > 0)
        // Original untouched
        assertTrue(origBytes.contentEquals(srcFile.readBytes()))
    }

    @Test
    fun codingStudio_supportsAll19LanguagesRevisionsZipExportSqlAndHtmlSandbox() {
        assertEquals(19, SwiftCodeLanguage.entries.size)
        SwiftCodeLanguage.entries.forEach { lang ->
            val project = SwiftCodingStudioEngine.scaffoldProject("Demo ${lang.displayName}", lang)
            assertTrue("Missing starter files for ${lang.displayName}", project.files.size >= 2)
            assertTrue(project.files.all { it.content.isNotBlank() })
        }

        // Revision history & diff
        val pyProj = SwiftCodingStudioEngine.scaffoldProject("Tracker", SwiftCodeLanguage.PYTHON)
        val updated = SwiftCodingStudioEngine.updateFileAndRecordRevision(
            pyProj,
            "src/main.py",
            "print('Updated SWIFT 3.0 script')\n"
        )
        assertEquals(2, updated.revisions.size)
        assertTrue(updated.revisions.first().summary.contains("src/main.py"))

        // ZIP archive export verification
        val zipFile = SwiftCodingStudioEngine.exportProjectToZip(app, updated)
        assertTrue(zipFile.exists() && zipFile.length() > 0)
        val entries = mutableListOf<String>()
        ZipInputStream(zipFile.inputStream()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                entries.add(entry.name)
                entry = zis.nextEntry
            }
        }
        assertTrue(entries.contains("src/main.py"))
        assertTrue(entries.contains("README.md"))

        // In-memory SQLite sandbox verification
        val sqlOut = SwiftCodingStudioEngine.runSqlInMemorySandbox(
            "CREATE TABLE items (id INTEGER PRIMARY KEY, name TEXT); INSERT INTO items VALUES (1, 'SWIFT'); SELECT id, name FROM items;"
        )
        assertTrue(sqlOut.contains("1 | SWIFT"))

        // HTML bundle preview verification
        val htmlProj = SwiftCodingStudioEngine.scaffoldProject("Dash", SwiftCodeLanguage.HTML)
        val bundled = SwiftCodingStudioEngine.buildHtmlSandboxDocument(htmlProj)
        assertTrue(bundled.contains("<style>") && bundled.contains("<script>"))
    }

    @Test
    fun updateAndChangelogManager_comparesSemVerParsesReleasesAndTracksReadState() = runBlocking {
        assertTrue(SwiftUpdateAndChangelogManager.compareSemVer("3.0.1", "3.0.0") > 0)
        assertTrue(SwiftUpdateAndChangelogManager.compareSemVer("3.0.0", "2.19") > 0)
        assertEquals(0, SwiftUpdateAndChangelogManager.compareSemVer("v3.0.0", "3.0.0"))

        val releaseJson = """
            {
              "tag_name": "v9.9.9",
              "name": "SWIFT 9.9.9 Ultra",
              "published_at": "2026-12-01T12:00:00Z",
              "body": "- Added neural sync\n- Fixed LAN reconnect",
              "assets": [
                { "name": "SWIFT-9.9.9.apk", "browser_download_url": "https://example.com/SWIFT-9.9.9.apk" }
              ]
            }
        """.trimIndent()
        val mgr = SwiftUpdateAndChangelogManager.getInstance(app)
        mgr.bindUser("updater_test_uid")
        val check = mgr.checkForUpdates(FakeTransport { _, _ -> SwiftHttpResponse(200, releaseJson) })
        assertTrue(check.updateAvailable)
        assertEquals("9.9.9", check.latestRelease?.versionName)
        assertEquals("https://example.com/SWIFT-9.9.9.apk", check.latestRelease?.downloadUrl)

        mgr.markVersionRead("3.0.0")
        assertTrue(mgr.changelog.value.first { it.version == "3.0.0" }.isUnread == false)
    }

    @Test
    fun libraryConnectAndAutomationEngine_verifyFilteringSha256AndSafetyGates() = runBlocking {
        val lib = SwiftLibraryManager.getInstance(app)
        lib.bindUser("lib_uid")
        val folder = lib.createFolder("Work Docs")
        assertNotNull(folder)

        val sampleFile = File(app.cacheDir, "report_sample.pdf").apply {
            writeBytes("%PDF-1.4\n%SWIFT".toByteArray())
        }
        val saved = lib.saveTransferredFile(sampleFile, "Windows PC")
        assertEquals("pdf", saved.itemType)
        assertEquals(64, saved.sha256?.length)
        lib.moveItemToFolder(saved.id, folder!!.id)
        lib.toggleFavorite(saved.id)

        val favHits = lib.filterItems(LibraryCategoryFilter.FAVORITES, "report")
        assertEquals(1, favHits.size)
        val folderHits = lib.filterItems(LibraryCategoryFilter.FOLDERS, "", selectedFolderId = folder.id)
        assertEquals(1, folderHits.size)

        // File SHA-256 verification helper matches Library SHA-256
        val connect = SwiftConnectManager.getInstance(app)
        assertEquals(saved.sha256, connect.computeFileSha256(sampleFile))

        // Multi-step automation planner flags destructive step for confirmation
        val plan = SwiftAutomationEngine.parsePlan("open spotify then lock pc")
        assertEquals(2, plan.steps.size)
        assertFalse(plan.steps[0].requiresConfirmation)
        assertTrue(plan.steps[1].requiresConfirmation)
    }
}
