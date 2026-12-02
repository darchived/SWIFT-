package com.example

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.AiEngineProvider
import com.example.data.ai.SwiftAiDiagnostics
import com.example.data.ai.SwiftAiService
import com.example.data.ai.SwiftIntentRouter
import com.example.data.ai.UserIntent
import com.example.data.auth.SwiftAuthManager
import com.example.data.chat.SwiftChatHistoryStore
import com.example.data.connections.SwiftConnectionsManager
import com.example.data.local.SwiftRoomDatabase
import com.example.data.model.ChatImageItem
import com.example.data.model.ChatMessage
import com.example.data.model.SwiftLanguageCatalog
import com.example.data.model.SwiftVoicePreferences
import com.example.data.security.SwiftKeyConfigProvider
import com.example.data.security.SwiftSecureStore
import com.example.system.SwiftImageAssistant
import com.example.util.ElevenLabsVoicePreset
import com.example.util.SwiftHttpResponse
import com.example.util.SwiftHttpTransport
import com.example.util.SwiftNetworkMonitor
import com.example.util.SwiftVoiceEngine
import com.example.util.SwiftVoicePrefsStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SwiftVoiceLanguageAndImageTest {

    private lateinit var app: Application
    private lateinit var secureStore: SwiftSecureStore
    private lateinit var roomDb: SwiftRoomDatabase

    private val validPngHeader = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52
    )

    private class FakeTransport : SwiftHttpTransport {
        val requests = mutableListOf<Pair<String, String>>()
        var responder: (String, String) -> SwiftHttpResponse = { _, _ -> SwiftHttpResponse(200, "{}") }

        override suspend fun execute(
            method: String,
            url: String,
            headers: Map<String, String>,
            bodyBytes: ByteArray?,
            contentType: String
        ): SwiftHttpResponse {
            requests.add(method to url)
            return responder(method, url)
        }
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        secureStore = SwiftSecureStore(app)
        roomDb = SwiftRoomDatabase.createInMemoryForTesting(app)
        SwiftAiDiagnostics.resetForTesting()
        SwiftVoicePrefsStore.save(app, SwiftVoicePreferences())
        SwiftVoicePrefsStore.setAutoSpeak(app, true)
        SwiftVoicePrefsStore.clearFetchedElevenLabsVoices(app)

        // Ensure Robolectric ConnectivityManager reports online Wi-Fi so network-gated APIs execute cleanly in tests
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
    fun languageCatalog_pinsUsAndUkFirst_supports40PlusLanguages_andLocalizesGreetings() {
        assertTrue(SwiftLanguageCatalog.ALL_LANGUAGES.size >= 40)
        assertEquals("en-US", SwiftLanguageCatalog.ALL_LANGUAGES[0].code)
        assertEquals("en-GB", SwiftLanguageCatalog.ALL_LANGUAGES[1].code)
        assertEquals("Hello, how can I help you?", SwiftLanguageCatalog.wakeGreetingFor("en-US"))
        assertEquals("Hello, how can I help you?", SwiftLanguageCatalog.wakeGreetingFor("en-GB"))

        val spanish = SwiftLanguageCatalog.findByCode("es-ES")
        assertTrue(spanish.wakeGreeting.contains("Hola", ignoreCase = true))

        val tagalogHits = SwiftLanguageCatalog.search("tagalog")
        assertTrue(tagalogHits.any { it.code == "tl-PH" })
        assertTrue(tagalogHits.first().wakeGreeting.contains("Kumusta", ignoreCase = true))

        val jpLocale = SwiftLanguageCatalog.toLocale("ja-JP")
        assertEquals("ja", jpLocale.language)
    }

    @Test
    fun voicePrefsStore_persistsLanguageAutoSpeakAndElevenLabsCatalogCleanly() {
        val saved = SwiftVoicePrefsStore.save(
            app,
            SwiftVoicePreferences(
                provider = "elevenlabs",
                voiceId = "ErXwobaYiN019PkySvjV",
                voiceName = "Antoni",
                gender = "male",
                speed = 9.0f, // should clamp to 2.0
                pitch = 0.1f, // should clamp to 0.4
                languageCode = "fr-FR",
                elevenLabsVoiceId = "ErXwobaYiN019PkySvjV"
            )
        )
        assertEquals("fr-FR", saved.languageCode)
        assertEquals(2.0f, saved.speed, 0.01f)
        assertEquals(0.4f, saved.pitch, 0.01f)
        assertEquals("fr-FR", SwiftVoicePrefsStore.prefsFlow.value.languageCode)

        SwiftVoicePrefsStore.setAutoSpeak(app, false)
        assertFalse(SwiftVoicePrefsStore.isAutoSpeakEnabled(app))
        SwiftVoicePrefsStore.setAutoSpeak(app, true)
        assertTrue(SwiftVoicePrefsStore.isAutoSpeakEnabled(app))

        SwiftVoicePrefsStore.saveFetchedElevenLabsVoices(
            app,
            listOf(ElevenLabsVoicePreset("custom_id_1", "Custom Narrator", "male", "British", "Warm"))
        )
        val catalog = SwiftVoicePrefsStore.availableElevenLabsCatalog()
        assertTrue(catalog.any { it.voiceId == "custom_id_1" && it.name == "Custom Narrator" })
        assertTrue(catalog.any { it.voiceId == "pNInz6obpgDQGcFmaJgB" }) // built-in preset kept
    }

    @Test
    fun voiceEngine_toSpeakableText_stripsMarkdownUrlsAndCapsLength() {
        val raw = "## Summary\nHere is **important** info with [link](https://example.com) and `code()`.\n```kotlin\nval x = 1\n```\nhttps://openai.com/docs"
        val clean = SwiftVoiceEngine.toSpeakableText(raw)
        assertFalse(clean.contains("##"))
        assertFalse(clean.contains("**"))
        assertFalse(clean.contains("https://"))
        assertTrue(clean.contains("important"))
        assertTrue(clean.contains("Code snippet shown on screen."))

        val longText = ("Sentence one is quite readable. ".repeat(30)).trim()
        val truncated = SwiftVoiceEngine.toSpeakableText(longText, maxChars = 120)
        assertTrue(truncated.length <= 125)
    }

    @Test
    fun connectionsManager_fetchElevenLabsVoices_parsesAndSyncsCatalog_andDisconnectResetsProvider() = runBlocking {
        val transport = FakeTransport()
        transport.responder = { _, url ->
            when {
                url.contains("/v1/user") -> SwiftHttpResponse(200, """{"subscription":{"tier":"starter"}}""")
                url.contains("/v1/voices") -> SwiftHttpResponse(
                    200,
                    """{"voices":[{"voice_id":"v_123","name":"Clyde Deep","category":"premade","labels":{"gender":"male","accent":"american","use_case":"conversational"}}]}"""
                )
                else -> SwiftHttpResponse(200, "{}")
            }
        }
        val authMgr = SwiftAuthManager(app, secureStore, roomDb) { false }
        val connMgr = SwiftConnectionsManager(app, authMgr, roomDb, secureStore, transport)

        val connectResult = connMgr.connectElevenLabsKey("uid_el", "xi_valid_test_key")
        assertTrue(connectResult.isSuccess)
        val catalog = SwiftVoicePrefsStore.availableElevenLabsCatalog()
        assertTrue(catalog.any { it.voiceId == "v_123" && it.name == "Clyde Deep" && it.accent == "American" })

        SwiftVoicePrefsStore.save(app, SwiftVoicePreferences(provider = "elevenlabs", elevenLabsVoiceId = "v_123"))
        connMgr.disconnectProvider("uid_el", "elevenlabs")
        assertEquals("android_tts", SwiftVoicePrefsStore.getCurrent(app).provider)
        assertEquals("", SwiftKeyConfigProvider.getElevenLabsKey(secureStore))
    }

    @Test
    fun intentRouter_classifiesImageCreateSearchDeviceAlbumAndWakeCorrectly() {
        assertTrue(SwiftIntentRouter.classify("Swift") is UserIntent.WakeAcknowledge)
        assertTrue(SwiftIntentRouter.classify("Hey Swifty!") is UserIntent.WakeAcknowledge)

        val create1 = SwiftIntentRouter.classify("Create an image of a cyberpunk dragon")
        assertTrue(create1 is UserIntent.CreateImage)
        assertEquals("a cyberpunk dragon", (create1 as UserIntent.CreateImage).prompt)

        val create2 = SwiftIntentRouter.classify("Can you draw a golden retriever on a skateboard?")
        assertTrue(create2 is UserIntent.CreateImage)

        val webSearch = SwiftIntentRouter.classify("Search images of Aurora Borealis")
        assertTrue(webSearch is UserIntent.SearchWebImages)
        assertEquals("Aurora Borealis", (webSearch as UserIntent.SearchWebImages).query)

        val deviceSearch = SwiftIntentRouter.classify("Find my screenshots on my phone")
        assertTrue(deviceSearch is UserIntent.FindDeviceImages)

        val saveAlbum = SwiftIntentRouter.classify("Save this image to album Wallpapers")
        assertTrue(saveAlbum is UserIntent.SaveImageToAlbum)
        assertEquals("Wallpapers", (saveAlbum as UserIntent.SaveImageToAlbum).albumName)

        // Informational questions must remain Conversation, NOT execute creation or action
        val howTo = SwiftIntentRouter.classify("How do I create an image with AI?")
        assertTrue(howTo is UserIntent.Conversation)

        val idiom = SwiftIntentRouter.classify("Draw conclusion from the experiment")
        assertTrue(idiom is UserIntent.Conversation)
    }

    @Test
    fun imageAssistant_parsesWikimediaOpenverse_andGeneratesViaFluxOrOpenAi() = runBlocking {
        val wikiJson = """
            {
              "query": {
                "pages": {
                  "1": {
                    "title": "File:Northern Lights Norway.jpg",
                    "imageinfo": [{"url":"https://upload.wikimedia.org/aurora.jpg","thumburl":"https://upload.wikimedia.org/aurora_800.jpg","mime":"image/jpeg"}]
                  },
                  "2": {
                    "title": "File:VectorDiagram.svg",
                    "imageinfo": [{"url":"https://upload.wikimedia.org/diagram.svg","mime":"image/svg+xml"}]
                  }
                }
              }
            }
        """.trimIndent()
        val wikiItems = SwiftImageAssistant.parseWikimediaImagesJson(wikiJson)
        assertEquals(1, wikiItems.size)
        assertEquals("Northern Lights Norway", wikiItems.first().title)
        assertEquals("Wikimedia Commons", wikiItems.first().sourceName)

        val openverseJson = """
            {"results":[{"id":"ov_1","title":"Sunset Ocean","url":"https://cdn.openverse.org/sunset.jpg","thumbnail":"https://cdn.openverse.org/sunset_t.jpg","source":"flickr"}]}
        """.trimIndent()
        val ovItems = SwiftImageAssistant.parseOpenverseImagesJson(openverseJson)
        assertEquals(1, ovItems.size)
        assertEquals("Flickr", ovItems.first().sourceName)

        // Raster validation must accept real image bytes and reject HTML error pages
        assertTrue(SwiftImageAssistant.looksLikeRasterImage(validPngHeader))
        assertFalse(SwiftImageAssistant.looksLikeRasterImage("<html>404 Not Found</html>".toByteArray()))

        // Web image search fallback from empty Wikimedia to Openverse
        val searchTransport = FakeTransport()
        searchTransport.responder = { _, url ->
            if (url.contains("commons.wikimedia.org")) SwiftHttpResponse(200, """{"query":{"pages":{}}}""")
            else SwiftHttpResponse(200, openverseJson)
        }
        val searchRes = SwiftImageAssistant.searchWebImages(app, "sunset", transport = searchTransport)
        assertTrue(searchRes.isSuccess)
        assertEquals(1, searchRes.getOrNull()?.size)
        assertEquals("Sunset Ocean", searchRes.getOrNull()?.first()?.title)

        // AI image generation creates real cached file via HTTP transport
        val genTransport = FakeTransport()
        genTransport.responder = { _, _ ->
            SwiftHttpResponse(code = 200, body = "", bytes = validPngHeader)
        }
        val genRes = SwiftImageAssistant.createAiImage(app, "A neon futuristic skyline", transport = genTransport)
        assertTrue("Expected generated image result, got: $genRes", genRes.isSuccess)
        val generated = genRes.getOrNull()!!
        assertTrue(generated.isGenerated)
        assertNotNull(generated.localCachePath)
        assertTrue(File(generated.localCachePath!!).exists())
    }

    @Test
    fun chatHistoryStore_andAiService_preserveImagesAndLanguageDirective() {
        val store = SwiftChatHistoryStore.getInstance(app)
        store.bindToUser("uid_img_test")
        val thread = store.createNewThread("app")
        val img = ChatImageItem(
            id = "img_1",
            title = "Neon Skyline",
            remoteUrl = "https://example.com/neon.png",
            sourceName = "AI Flux Studio",
            isGenerated = true
        )
        store.appendMessage(
            thread.id,
            ChatMessage(
                sender = "swift",
                text = "Here is your created image.",
                images = listOf(img),
                sourceLabel = "Gemini"
            )
        )

        store.reloadFromDisk()
        val reloadedMsg = store.threads.value.first { it.id == thread.id }.messages.last()
        assertEquals(1, reloadedMsg.images.size)
        assertEquals("Neon Skyline", reloadedMsg.images.first().title)
        assertEquals("https://example.com/neon.png", reloadedMsg.images.first().remoteUrl)
        assertTrue(reloadedMsg.images.first().isGenerated)

        SwiftVoicePrefsStore.save(app, SwiftVoicePreferences(languageCode = "es-ES", accentLabel = "Spanish (Spain)"))
        val service = SwiftAiService(app)
        val answer = service.synthesizeLocalAssistantResponse("What is 2+2?")
        assertTrue(answer.contains("4"))
        assertEquals(AiEngineProvider.GEMINI, SwiftAiDiagnostics.resolveEffectiveEngine())
    }
}
