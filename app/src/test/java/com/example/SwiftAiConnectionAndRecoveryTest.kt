package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.AiCloudTransport
import com.example.data.ai.AiConfigStatus
import com.example.data.ai.AiConnectionStatus
import com.example.data.ai.AiErrorType
import com.example.data.ai.AiResponseParsingException
import com.example.data.ai.AiResponseResult
import com.example.data.ai.ResponseSource
import com.example.data.ai.SwiftAiDiagnostics
import com.example.data.ai.SwiftAiService
import com.example.data.ai.SwiftIntentRouter
import com.example.data.ai.UserIntent
import com.example.data.repository.SwiftAiRepository
import com.example.system.MicrophoneState
import com.example.system.SwiftMicrophoneManager
import com.example.util.inspectAppCheckConfiguration
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.ai.type.Content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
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
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SwiftAiConnectionAndRecoveryTest {

    private lateinit var appContext: Application

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        SwiftAiDiagnostics.resetForTesting()
        SwiftAiService.clearConversationHistory()
        if (FirebaseApp.getApps(appContext).isEmpty()) {
            FirebaseApp.initializeApp(
                appContext,
                FirebaseOptions.Builder()
                    .setApplicationId("1:1234567890:android:abcdef123456")
                    .setApiKey("AIzaSyTestPlaceholderValueForRobolectricOnly")
                    .setProjectId("swift-test-project")
                    .build()
            )
        }
    }

    // Scenario 1: Send normal prompt and confirm Gemini AI response + telemetry
    @Test
    fun scenario01_normalPrompt_returnsCloudGeminiResponseAndUpdatesDiagnostics() = runBlocking {
        val fakeTransport = object : AiCloudTransport {
            override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                emit("Hello ")
                emit("from Gemini AI!")
            }
            override suspend fun generateText(modelName: String, prompt: String): String = "OK"
            override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = "Image"
        }
        val service = SwiftAiService(
            context = null,
            transport = fakeTransport,
            connectivityChecker = { true },
            ioDispatcher = Dispatchers.Unconfined
        )

        val chunks = mutableListOf<String>()
        val result = service.sendMessageDetailed("Explain how rainbows form.") { chunks.add(it) }

        assertTrue(result is AiResponseResult.Success)
        val ok = result as AiResponseResult.Success
        assertEquals("Hello from Gemini AI!", ok.text)
        assertEquals(ResponseSource.GEMINI_CLOUD, ok.source)
        assertEquals(2, chunks.size)

        val diag = SwiftAiDiagnostics.snapshot.value
        assertEquals(AiConnectionStatus.ONLINE, diag.connectionStatus)
        assertEquals(200, diag.lastHttpStatusCode)
        assertNotNull(diag.lastSuccessTimestamp)
        assertEquals(0, diag.timeoutCount)
    }

    // Scenario 2: "What is 1 + 1?" answered conversationally online and locally when offline
    @Test
    fun scenario02_onePlusOne_usesGeminiOnlineAndLocalMathOffline() = runBlocking {
        val cloudCalls = AtomicInteger(0)
        val onlineFlag = booleanArrayOf(true)
        val fakeTransport = object : AiCloudTransport {
            override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                cloudCalls.incrementAndGet()
                emit("1 + 1 equals 2!")
            }
            override suspend fun generateText(modelName: String, prompt: String): String = "OK"
            override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = ""
        }
        val service = SwiftAiService(
            context = null,
            transport = fakeTransport,
            connectivityChecker = { onlineFlag[0] },
            ioDispatcher = Dispatchers.Unconfined
        )

        val onlineRes = service.sendMessageDetailed("What is 1 + 1?") as AiResponseResult.Success
        assertEquals(ResponseSource.GEMINI_CLOUD, onlineRes.source)
        assertEquals(1, cloudCalls.get())

        onlineFlag[0] = false
        val offlineRes = service.sendMessageDetailed("What is 1 + 1?") as AiResponseResult.Success
        assertEquals(ResponseSource.LOCAL_OFFLINE, offlineRes.source)
        assertTrue(offlineRes.text.contains("2"))
        assertEquals(1, cloudCalls.get()) // Cloud was NOT called while offline
    }

    // Scenario 3: Send multiple consecutive prompts cleanly
    @Test
    fun scenario03_consecutivePrompts_preserveConversationContext() = runBlocking {
        val receivedPrompts = mutableListOf<String>()
        val fakeTransport = object : AiCloudTransport {
            override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                receivedPrompts.add(prompt)
                emit("Answer #${receivedPrompts.size}")
            }
            override suspend fun generateText(modelName: String, prompt: String): String = "OK"
            override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = ""
        }
        val service = SwiftAiService(
            context = null,
            transport = fakeTransport,
            connectivityChecker = { true },
            ioDispatcher = Dispatchers.Unconfined
        )

        repeat(5) { idx ->
            val res = service.sendMessageDetailed("Prompt number $idx")
            assertTrue(res is AiResponseResult.Success)
        }
        assertEquals(5, receivedPrompts.size)
        assertTrue(receivedPrompts.last().contains("Prompt number 3"))
        assertEquals(5, SwiftAiService.getConversationHistorySnapshot().size)
    }

    // Scenario 4: Very long prompt streams cleanly
    @Test
    fun scenario04_veryLongPrompt_succeedsWithoutTruncationFailure() = runBlocking {
        val longPrompt = "Explain quantum computing in detail. ".repeat(120)
        val fakeTransport = object : AiCloudTransport {
            override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                emit("Quantum computing ")
                emit("uses qubits in superposition.")
            }
            override suspend fun generateText(modelName: String, prompt: String): String = "OK"
            override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = ""
        }
        val service = SwiftAiService(
            context = null,
            transport = fakeTransport,
            connectivityChecker = { true },
            ioDispatcher = Dispatchers.Unconfined
        )

        val res = service.sendMessageDetailed(longPrompt)
        assertTrue(res is AiResponseResult.Success)
        assertTrue((res as AiResponseResult.Success).text.contains("qubits"))
    }

    // Scenario 5: Slow response after first chunk succeeds while stalled first chunk times out + retries transiently
    @Test
    fun scenario05_slowFirstChunkTimeoutAndRetries_recoverOrReportTimeoutAccurately() = runBlocking {
        val calls = AtomicInteger(0)
        val flakySlowTransport = object : AiCloudTransport {
            override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                val n = calls.incrementAndGet()
                if (n <= 2) {
                    delay(1_000L) // Exceeds 80ms firstChunkTimeoutMs -> retryable
                    emit("Too late")
                } else {
                    delay(20L)
                    emit("Recovered after slow start!")
                }
            }
            override suspend fun generateText(modelName: String, prompt: String): String = "OK"
            override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = ""
        }
        val service = SwiftAiService(
            context = null,
            transport = flakySlowTransport,
            connectivityChecker = { true },
            ioDispatcher = Dispatchers.Default,
            backoffDelaysMs = listOf(10L, 15L),
            firstChunkTimeoutMs = 80L,
            overallRequestTimeoutMs = 5_000L,
            sleeper = { delay(it) }
        )

        val res = service.sendMessageDetailed("Hello Swift")
        assertTrue("Expected success on 3rd attempt, got $res", res is AiResponseResult.Success)
        assertEquals(3, calls.get())
        assertEquals(2, SwiftAiDiagnostics.snapshot.value.retryCount)
    }

    // Scenario 5b: Persistent timeout exceeds max retries, increments timeoutCount, never outputs generic action list
    @Test
    fun scenario05b_persistentTimeout_reportsTimeoutWithoutMisleadingFallback() = runBlocking {
        val calls = AtomicInteger(0)
        val stuckTransport = object : AiCloudTransport {
            override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                calls.incrementAndGet()
                delay(500L)
                emit("Never arrives")
            }
            override suspend fun generateText(modelName: String, prompt: String): String = "OK"
            override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = ""
        }
        val service = SwiftAiService(
            context = null,
            transport = stuckTransport,
            connectivityChecker = { true },
            ioDispatcher = Dispatchers.Default,
            backoffDelaysMs = listOf(5L, 10L),
            firstChunkTimeoutMs = 50L,
            overallRequestTimeoutMs = 200L,
            sleeper = { delay(it) }
        )

        val res = service.sendMessageDetailed("What is quantum entanglement?")
        assertTrue(res is AiResponseResult.Error)
        val err = res as AiResponseResult.Error
        assertEquals(AiErrorType.TIMEOUT, err.errorType)
        assertTrue(err.canRetry)
        assertFalse("Must NOT contain old generic flashlight/math fallback", err.userMessage.contains("toggle the flashlight", true))
        assertEquals(3, calls.get()) // 1 initial + 2 retries
        assertEquals(1, SwiftAiDiagnostics.snapshot.value.timeoutCount)
    }

    // Scenario 6 & 7: Offline fail-fast (0ms, 0 retries) then restore connection seamlessly
    @Test
    fun scenario06_07_offlineFailsImmediatelyWithoutRetries_andOnlineRestoresWithoutDuplication() = runBlocking {
        val online = booleanArrayOf(false)
        val cloudCalls = AtomicInteger(0)
        val transport = object : AiCloudTransport {
            override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                cloudCalls.incrementAndGet()
                emit("Back online response!")
            }
            override suspend fun generateText(modelName: String, prompt: String): String = "OK"
            override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = ""
        }
        val service = SwiftAiService(
            context = null,
            transport = transport,
            connectivityChecker = { online[0] },
            ioDispatcher = Dispatchers.Unconfined,
            backoffDelaysMs = listOf(500L, 1000L)
        )

        // While offline -> instant fail with 0 retries and 0 transport calls
        val offlineRes = service.sendMessageDetailed("Explain black holes")
        assertTrue(offlineRes is AiResponseResult.Error)
        assertEquals(AiErrorType.OFFLINE, (offlineRes as AiResponseResult.Error).errorType)
        assertEquals(0, cloudCalls.get())
        assertEquals(0, SwiftAiDiagnostics.snapshot.value.retryCount)
        assertEquals(AiConnectionStatus.OFFLINE, SwiftAiDiagnostics.snapshot.value.connectionStatus)

        // Restore connection -> diagnostics transition cleanly & next call succeeds once
        online[0] = true
        SwiftAiDiagnostics.updateConnectivity(true, "Wi-Fi")
        val onlineRes = service.sendMessageDetailed("Explain black holes")
        assertTrue(onlineRes is AiResponseResult.Success)
        assertEquals(1, cloudCalls.get())
        assertEquals(AiConnectionStatus.ONLINE, SwiftAiDiagnostics.snapshot.value.connectionStatus)
    }

    // Scenario 8: Invalid API key / App Check failure -> 0 retries, accurate config error, no secrets leaked
    @Test
    fun scenario08_invalidConfigOrAppCheck_doesNotRetryAndRedactsKeys() = runBlocking {
        val calls = AtomicInteger(0)
        val transport = object : AiCloudTransport {
            override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                calls.incrementAndGet()
                throw IllegalStateException("HTTP 403 App Check token invalid for key AIzaSySecretKeyShouldBeRedacted12345")
            }
            override suspend fun generateText(modelName: String, prompt: String): String = "OK"
            override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = ""
        }
        val service = SwiftAiService(
            context = null,
            transport = transport,
            connectivityChecker = { true },
            ioDispatcher = Dispatchers.Unconfined
        )

        val res = service.sendMessageDetailed("Hello")
        assertTrue(res is AiResponseResult.Error)
        val err = res as AiResponseResult.Error
        assertEquals(AiErrorType.INVALID_CONFIG, err.errorType)
        assertEquals(1, calls.get()) // NEVER retry permanent config errors
        assertFalse(err.canRetry)
        assertEquals(0, SwiftAiDiagnostics.snapshot.value.retryCount)
        assertFalse(SwiftAiDiagnostics.snapshot.value.lastErrorMessage.orEmpty().contains("AIzaSy"))
    }

    // Scenario 9: Quota exceeded -> 0 retries, quotaErrorCount incremented
    @Test
    fun scenario09_quotaExceeded_reportsQuotaErrorWithoutRetrying() = runBlocking {
        val calls = AtomicInteger(0)
        val transport = object : AiCloudTransport {
            override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                calls.incrementAndGet()
                throw IllegalStateException("HTTP 429 RESOURCE_EXHAUSTED quota exceeded")
            }
            override suspend fun generateText(modelName: String, prompt: String): String = "OK"
            override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = ""
        }
        val service = SwiftAiService(
            context = null,
            transport = transport,
            connectivityChecker = { true },
            ioDispatcher = Dispatchers.Unconfined
        )

        val res = service.sendMessageDetailed("Tell me a story")
        assertTrue(res is AiResponseResult.Error)
        val err = res as AiResponseResult.Error
        assertEquals(AiErrorType.QUOTA_EXCEEDED, err.errorType)
        assertEquals(429, err.httpStatusCode)
        assertEquals(1, calls.get())
        assertEquals(1, SwiftAiDiagnostics.snapshot.value.quotaErrorCount)
        assertEquals(AiConnectionStatus.RATE_LIMITED, SwiftAiDiagnostics.snapshot.value.connectionStatus)
    }

    // Scenario 10: Unsupported model -> falls back once to gemini-3.5-flash-lite, or reports MODEL_UNAVAILABLE if both 404
    @Test
    fun scenario10_unsupportedModel_fallsBackOnceOrReportsModelError() = runBlocking {
        val requestedModels = mutableListOf<String>()
        val transportWithFallback = object : AiCloudTransport {
            override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                requestedModels.add(modelName)
                if (modelName == SwiftAiDiagnostics.DEFAULT_MODEL) {
                    throw IllegalStateException("HTTP 404 model not found")
                }
                emit("Success from lite fallback!")
            }
            override suspend fun generateText(modelName: String, prompt: String): String = "OK"
            override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = ""
        }
        val service = SwiftAiService(
            context = null,
            transport = transportWithFallback,
            connectivityChecker = { true },
            ioDispatcher = Dispatchers.Unconfined
        )

        val ok = service.sendMessageDetailed("Explain mitosis") as AiResponseResult.Success
        assertEquals(listOf(SwiftAiDiagnostics.DEFAULT_MODEL, SwiftAiDiagnostics.FAST_FALLBACK_MODEL), requestedModels)
        assertEquals(SwiftAiDiagnostics.FAST_FALLBACK_MODEL, ok.modelUsed)
    }

    // Scenario 11: Cancel active request cleanly propagates CancellationException without corrupting state
    @Test
    fun scenario11_cancelActiveRequest_stopsCleanly() = runBlocking {
        val hangingTransport = object : AiCloudTransport {
            override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                delay(5_000L)
                emit("Should not arrive")
            }
            override suspend fun generateText(modelName: String, prompt: String): String = "OK"
            override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = ""
        }
        val service = SwiftAiService(
            context = null,
            transport = hangingTransport,
            connectivityChecker = { true },
            ioDispatcher = Dispatchers.Default
        )

        val job = async {
            service.sendMessageDetailed("Write an essay")
        }
        delay(30L)
        job.cancel()
        assertTrue(job.isCancelled)
        assertEquals(0, SwiftAiService.getConversationHistorySnapshot().size)
    }

    // Scenario 12 & 13: Wake-word handling (standalone, prefix, and inside ordinary sentences)
    @Test
    fun scenario12_13_wakeWordHandling_neverSubmitsStandaloneAndPreservesOrdinarySentences() = runBlocking {
        val cloudCalls = AtomicInteger(0)
        val fakeTransport = object : AiCloudTransport {
            override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                cloudCalls.incrementAndGet()
                emit("Taylor Swift is a singer-songwriter.")
            }
            override suspend fun generateText(modelName: String, prompt: String): String = "OK"
            override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = ""
        }
        val service = SwiftAiService(
            context = null,
            transport = fakeTransport,
            connectivityChecker = { true },
            ioDispatcher = Dispatchers.Unconfined
        )

        // Standalone "swift" / "Swifty" / "Hey Swift" -> WakeAcknowledge, 0 Gemini calls
        assertTrue(SwiftIntentRouter.classify("swift") is UserIntent.WakeAcknowledge)
        assertTrue(SwiftIntentRouter.classify("Swifty") is UserIntent.WakeAcknowledge)
        assertTrue(SwiftIntentRouter.classify("Hey Swift!") is UserIntent.WakeAcknowledge)
        val wakeServiceReply = service.sendMessageDetailed("swift") as AiResponseResult.Success
        assertEquals(ResponseSource.LOCAL_OFFLINE, wakeServiceReply.source)
        assertEquals(0, cloudCalls.get())

        // "Hey Swift, what's 1 + 1?" -> strips only leading prefix -> Conversation("what's 1 + 1")
        val prefixed = SwiftIntentRouter.classify("Hey Swift, what's 1 + 1?")
        assertTrue(prefixed is UserIntent.Conversation)
        assertEquals("what's 1 + 1", (prefixed as UserIntent.Conversation).query)

        // "Tell me about Taylor Swift" -> must NOT trigger wake word & must NOT strip "Swift"!
        assertNull(SwiftMicrophoneManager.matchWakeWord("Tell me about Taylor Swift"))
        assertNull(SwiftMicrophoneManager.matchWakeWord("How does Swift coding work?"))
        val taylorIntent = SwiftIntentRouter.classify("Tell me about Taylor Swift")
        assertTrue(taylorIntent is UserIntent.Conversation)
        assertEquals("Tell me about Taylor Swift", (taylorIntent as UserIntent.Conversation).query)
    }

    // Scenario 14: Local features (Open Roblox, notes, math) still work when offline
    @Test
    fun scenario14_localFeaturesWorkOffline_evenWhenCloudIsUnavailable() = runBlocking {
        val intent = SwiftIntentRouter.classify("Open Roblox")
        assertTrue(intent is UserIntent.LaunchApp)
        assertEquals("roblox", (intent as UserIntent.LaunchApp).appQuery.lowercase())

        val offlineService = SwiftAiService(
            context = null,
            connectivityChecker = { false },
            ioDispatcher = Dispatchers.Unconfined
        )
        val mathRes = offlineService.sendMessageDetailed("What is 12 * 12?") as AiResponseResult.Success
        assertEquals(ResponseSource.LOCAL_OFFLINE, mathRes.source)
        assertTrue(mathRes.text.contains("144"))
    }

    // Scenario 15: Gemini failures NEVER touch or restart microphone capture & Diagnostics/Config validation
    @Test
    fun scenario15_geminiFailuresDoNotTriggerMicLoops_andDiagnosticsTrackEverythingCleanly() = runBlocking {
        val micManager = SwiftMicrophoneManager.getInstance(appContext)
        micManager.stopListening()
        val beforeDiag = micManager.diagnostics.value
        assertEquals(MicrophoneState.IDLE, beforeDiag.state)

        val failingTransport = object : AiCloudTransport {
            override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                throw AiResponseParsingException("Corrupt JSON payload")
            }
            override suspend fun generateText(modelName: String, prompt: String): String =
                throw IOException("Network reset")
            override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = ""
        }
        val service = SwiftAiService(
            context = appContext,
            transport = failingTransport,
            connectivityChecker = { true },
            ioDispatcher = Dispatchers.Unconfined,
            backoffDelaysMs = listOf(1L)
        )

        val parseErr = service.sendMessageDetailed("Test parsing error") as AiResponseResult.Error
        assertEquals(AiErrorType.PARSING_ERROR, parseErr.errorType)
        assertEquals(1, SwiftAiDiagnostics.snapshot.value.parsingErrorCount)

        val testProbe = service.testConnection()
        assertFalse(testProbe.success)
        assertEquals(1, SwiftAiDiagnostics.snapshot.value.networkErrorCount)

        // Microphone must remain completely IDLE with zero restarts
        val afterDiag = micManager.diagnostics.value
        assertEquals(MicrophoneState.IDLE, afterDiag.state)
        assertEquals(beforeDiag.restartCount, afterDiag.restartCount)
        assertFalse(afterDiag.isUserListeningActive)

        // Repository genuine config validation (no hardcoded true)
        val repoWithContext = SwiftAiRepository(appContext)
        val repoWithoutContext = SwiftAiRepository(null)
        assertFalse(repoWithoutContext.isAiConfigured())
        val inspection = inspectAppCheckConfiguration(appContext)
        assertEquals(inspection.isValid, repoWithContext.isAiConfigured())
        assertTrue(SwiftAiDiagnostics.snapshot.value.apiConfigStatus != AiConfigStatus.UNKNOWN)
    }

    // Scenario 16: Unified Logo ON/OFF toggle persists state and releases mic cleanly when OFF
    @Test
    fun scenario16_swiftPowerPrefsAndLogoToggle_persistOnOffAndKeepMicIdle() {
        com.example.system.SwiftAssistantPowerPrefs.setEnabled(appContext, true)
        assertTrue(com.example.system.SwiftAssistantPowerPrefs.isEnabled(appContext))
        assertTrue(com.example.system.SwiftAssistantPowerPrefs.isEnabledFlow.value)

        val vm = com.example.ui.SwiftMainViewModel(appContext)
        assertTrue(vm.isSwiftPowerOn.value)

        vm.toggleSwiftPower(appContext)
        assertFalse(vm.isSwiftPowerOn.value)
        assertFalse(com.example.system.SwiftAssistantPowerPrefs.isEnabled(appContext))
        assertEquals(MicrophoneState.IDLE, vm.micManager.state.value)

        // Calling ensureInAppWakeWordIfAllowed while powered OFF must keep mic completely IDLE
        vm.ensureInAppWakeWordIfAllowed()
        assertEquals(MicrophoneState.IDLE, vm.micManager.state.value)

        vm.toggleSwiftPower(appContext)
        assertTrue(vm.isSwiftPowerOn.value)
        assertTrue(com.example.system.SwiftAssistantPowerPrefs.isEnabled(appContext))

        // Clean up to leave default state
        vm.setSwiftPowerEnabled(appContext, false)
        assertFalse(vm.isSwiftPowerOn.value)
    }

    // Scenario 17: Standalone "Swift" listens first; "Swift <request>" routes directly to automatic execution
    @Test
    fun scenario17_wakeWordStandaloneVsDirectRequest_classifiedCleanly() {
        // Standalone wake word -> blank command, classified as WakeAcknowledge (triggers listening immediately)
        assertEquals("", SwiftMicrophoneManager.extractCommandAfterWakeWord("Swift"))
        assertTrue(SwiftIntentRouter.classify("Swift") is UserIntent.WakeAcknowledge)

        // Direct app-launch request with wake word -> routes straight to LaunchApp
        val launchCmd = SwiftMicrophoneManager.extractCommandAfterWakeWord("Swift open Roblox")
        assertEquals("open Roblox", launchCmd)
        val launchIntent = SwiftIntentRouter.classify("Swift open Roblox")
        assertTrue(launchIntent is UserIntent.LaunchApp)
        assertEquals("roblox", (launchIntent as UserIntent.LaunchApp).appQuery.lowercase())

        // Direct flashlight request -> ToggleFlashlight
        val torchIntent = SwiftIntentRouter.classify("Swift turn on flashlight")
        assertTrue(torchIntent is UserIntent.ToggleFlashlight)
        assertTrue((torchIntent as UserIntent.ToggleFlashlight).turnOn)

        // Direct question with wake word -> Conversation with wake prefix stripped
        val convIntent = SwiftIntentRouter.classify("Hey Swift what is 5 + 7")
        assertTrue(convIntent is UserIntent.Conversation)
        assertEquals("what is 5 + 7", (convIntent as UserIntent.Conversation).query)
    }

    // Scenario 18: Persistent multi-thread chat history (shared between Bar and App, never deleted on close)
    @Test
    fun scenario18_chatHistoryStore_persistsThreadsRestoresContextAndNeverDeletesOnReload() {
        val store = com.example.data.chat.SwiftChatHistoryStore.getInstance(appContext)
        val firstThread = store.createNewThread(source = "bar")
        store.appendMessage(
            firstThread.id,
            com.example.data.model.ChatMessage(sender = "user", text = "Explain quantum tunneling simply")
        )
        store.appendMessage(
            firstThread.id,
            com.example.data.model.ChatMessage(
                sender = "swift",
                text = "Particles can pass through energy barriers like waves.",
                sourceLabel = "Gemini AI"
            )
        )

        // Smart auto-title from first prompt
        val updatedFirst = store.threads.value.first { it.id == firstThread.id }
        assertEquals("Explain quantum tunneling simply", updatedFirst.title)

        // Create a second thread (just like Gemini "+ New Chat")
        val secondThread = store.createNewThread(source = "app")
        assertTrue(secondThread.id != firstThread.id)
        store.appendMessage(
            secondThread.id,
            com.example.data.model.ChatMessage(sender = "user", text = "What is the capital of Japan?")
        )
        store.appendMessage(
            secondThread.id,
            com.example.data.model.ChatMessage(sender = "swift", text = "The capital of Japan is Tokyo.")
        )

        // Simulate closing floating bar / reloading store from disk
        store.reloadFromDisk()
        assertTrue(store.threads.value.any { it.id == firstThread.id })
        assertTrue(store.threads.value.any { it.id == secondThread.id })

        // Switch back to first thread and verify messages & AI context restored
        val switched = store.selectThread(firstThread.id)
        assertNotNull(switched)
        assertEquals(firstThread.id, store.activeThreadId.value)
        assertTrue(store.activeMessages.value.any { it.text.contains("quantum tunneling") })
        val aiCtx = SwiftAiService.getConversationHistorySnapshot()
        assertTrue(aiCtx.any { it.first.contains("quantum tunneling") })

        // Deleting a thread removes only that thread and falls back cleanly
        store.deleteThread(firstThread.id)
        assertFalse(store.threads.value.any { it.id == firstThread.id })
        assertEquals(secondThread.id, store.activeThreadId.value)
    }

    // Scenario 19: In-app Assistant messaging works without crashing even without Firebase Auth session
    @Test
    fun scenario19_assistantViewModelMessaging_doesNotCrashWithoutFirebaseAuthAndPersistsHistory() = runBlocking {
        val vm = com.example.ui.SwiftMainViewModel(appContext)
        vm.startNewChatThread()
        val startThreadId = vm.activeThreadId.value

        vm.sendUserMessage("What is 2 + 2?")
        delay(200L)

        val msgs = vm.messages.value
        assertTrue(msgs.any { it.sender == "user" && it.text == "What is 2 + 2?" })
        assertTrue(msgs.any { it.sender == "swift" && it.id.isNotBlank() })
        assertEquals(startThreadId, vm.activeThreadId.value)

        // Start another thread and verify previous thread stays in chatThreads
        vm.startNewChatThread()
        assertTrue(vm.chatThreads.value.any { it.id == startThreadId })
    }
}

