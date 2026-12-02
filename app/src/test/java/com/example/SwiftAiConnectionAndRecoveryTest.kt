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
@Config(sdk = [34])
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

    // Scenario 20: App Check dummy error token & provider exceptions surface as ATTESTATION_FAILED and enrich 401 messages
    @Test
    fun scenario20_appCheckDummyErrorToken_detectedAndSurfacedHonestlyInDiagnosticsAnd401() = runBlocking {
        val dummyProbe = com.example.util.evaluateAppCheckTokenResult(
            token = "eyJlcnJvciI6IlVOS05PV05fRVJST1IifQ==",
            error = com.google.firebase.FirebaseException("403 App attestation failed"),
            providerName = "DebugAppCheck"
        )
        assertFalse(dummyProbe.isSuccess)
        assertTrue(dummyProbe.isDummyErrorToken)
        assertTrue(dummyProbe.detail.contains("Debug UUID", ignoreCase = true))

        SwiftAiDiagnostics.updateAppCheckAttestation(
            providerName = dummyProbe.providerName,
            verified = false,
            detail = dummyProbe.detail
        )

        // Subsequent updateConfigStatus(VALID, ...) must NOT overwrite ATTESTATION_FAILED
        SwiftAiDiagnostics.updateConfigStatus(AiConfigStatus.VALID, "Firebase OK · App Check: DebugAppCheck")
        val snap = SwiftAiDiagnostics.snapshot.value
        assertEquals(AiConfigStatus.ATTESTATION_FAILED, snap.apiConfigStatus)
        assertEquals(false, snap.appCheckAttestationVerified)

        // HTTP 401 from Gemini must preserve and enrich error with the underlying App Check diagnosis
        val failing401Transport = object : AiCloudTransport {
            override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                throw RuntimeException("HTTP 401: Firebase App Check token is invalid.")
            }
            override suspend fun generateText(modelName: String, prompt: String): String = ""
            override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = ""
        }
        val service = SwiftAiService(
            context = null,
            transport = failing401Transport,
            connectivityChecker = { true },
            ioDispatcher = Dispatchers.Unconfined,
            backoffDelaysMs = listOf(1L)
        )
        val err = service.sendMessageDetailed("Explain how gravity works") as AiResponseResult.Error
        assertEquals(AiErrorType.INVALID_CONFIG, err.errorType)
        assertEquals(401, err.httpStatusCode)
        assertTrue(err.userMessage.contains("AI Connection Diagnostics", ignoreCase = true))
        assertTrue(err.technicalSummary.contains("Debug UUID", ignoreCase = true))
    }

    // Scenario 21: Local device debug UUID generation and custom debug token synchronous persistence
    @Test
    fun scenario21_localDeviceDebugToken_generatedAndOverriddenSynchronously() {
        val generated = com.example.util.getOrCreateLocalDeviceDebugToken(appContext)
        assertNotNull(generated)
        assertTrue(generated!!.isNotBlank())

        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val customUuid = "11111111-2222-3333-4444-555555555555"
        val applied = com.example.util.applyCustomDebugToken(appContext, customUuid)
        assertTrue(applied)

        val storedSecret = appContext.getSharedPreferences(
            "com.google.firebase.appcheck.debug.store.$persistenceKey",
            Context.MODE_PRIVATE
        ).getString("com.google.firebase.appcheck.debug.DEBUG_SECRET", null)
        assertEquals(customUuid, storedSecret)
        assertEquals(customUuid, com.example.util.getOrCreateLocalDeviceDebugToken(appContext))
    }

    // Scenario 22: Cloud 401 recovers deterministic math ("1+1?") cleanly while open-ended questions still fail honestly
    @Test
    fun scenario22_cloud401_solvesDeterministicMathLocally_whileOpenEndedFailsHonestly() = runBlocking {
        val failing401Transport = object : AiCloudTransport {
            override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                throw RuntimeException("HTTP 401: Unauthorized")
            }
            override suspend fun generateText(modelName: String, prompt: String): String = ""
            override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = ""
        }
        val service = SwiftAiService(
            context = null,
            transport = failing401Transport,
            connectivityChecker = { true },
            ioDispatcher = Dispatchers.Unconfined,
            backoffDelaysMs = listOf(1L)
        )

        val mathRes = service.sendMessageDetailed("1+1?") as AiResponseResult.Success
        assertEquals(ResponseSource.LOCAL_OFFLINE, mathRes.source)
        assertEquals("Local Calculator / Clock", mathRes.modelUsed)
        assertTrue(mathRes.text.contains("1 + 1 = 2!"))

        val openEndedRes = service.sendMessageDetailed("Explain Einstein relativity")
        assertTrue(openEndedRes is AiResponseResult.Error)
        assertEquals(AiErrorType.INVALID_CONFIG, (openEndedRes as AiResponseResult.Error).errorType)
    }

    // Scenario 23: OpenAI / ChatGPT availability switches Auto engine & model cleanly and redacts sk- keys
    @Test
    fun scenario23_openAiDiagnosticsRouting_andKeyRedaction() = runBlocking {
        SwiftAiDiagnostics.updateOpenAiAvailability(configured = true, preferredEngineId = "auto")
        val snap = SwiftAiDiagnostics.snapshot.value
        assertEquals(com.example.data.ai.AiEngineProvider.OPENAI, SwiftAiDiagnostics.resolveEffectiveEngine())
        assertEquals(SwiftAiDiagnostics.DEFAULT_OPENAI_MODEL, snap.selectedModel)
        assertEquals(AiConfigStatus.OPENAI_READY, snap.apiConfigStatus)

        val redacted = SwiftAiDiagnostics.sanitizeForDisplay("Error with sk-proj-SecretOpenAiKeyValue123456")
        assertFalse(redacted.contains("SecretOpenAiKeyValue"))
        assertTrue(redacted.contains("[REDACTED_KEY]"))

        val missingKeyTransport = com.example.data.ai.OpenAiCloudTransport(
            context = null,
            apiKeyProvider = { "" }
        )
        val service = SwiftAiService(
            context = null,
            transport = missingKeyTransport,
            connectivityChecker = { true },
            ioDispatcher = Dispatchers.Unconfined
        )
        val err = service.sendMessageDetailed("Tell me a fact") as AiResponseResult.Error
        assertEquals(AiErrorType.INVALID_CONFIG, err.errorType)
        assertEquals(401, err.httpStatusCode)
        assertTrue(err.userMessage.contains("Switch AI", ignoreCase = true) || err.userMessage.contains("not configured", ignoreCase = true))
    }

    // Scenario 24: Multi-provider single-active routing (Groq, Claude, OpenCode, OpenRouter, GLM, Grok, Custom), key redaction & HTTP 402 billing error
    @Test
    fun scenario24_multiProviderByokRouting_singleActiveResolutionAndHttp402() = runBlocking {
        // 1. Activate Groq for everyday chat with auto routing
        SwiftAiDiagnostics.updateProviderState(
            configuredProviders = setOf("groq", "claude"),
            preferredEngineId = "auto"
        )
        assertEquals(com.example.data.ai.AiEngineProvider.GROQ, SwiftAiDiagnostics.resolveEffectiveEngine())
        assertEquals("llama-3.3-70b-versatile", SwiftAiDiagnostics.snapshot.value.selectedModel)
        assertEquals(AiConfigStatus.PROVIDER_READY, SwiftAiDiagnostics.snapshot.value.apiConfigStatus)

        // 2. Switch explicitly to Claude for coding -> strictly 1 active engine changes cleanly
        SwiftAiDiagnostics.updateProviderState(
            configuredProviders = setOf("groq", "claude"),
            preferredEngineId = "claude",
            selectedModelOverride = "claude-sonnet-4-20250514"
        )
        assertEquals(com.example.data.ai.AiEngineProvider.CLAUDE, SwiftAiDiagnostics.resolveEffectiveEngine())
        assertEquals("claude-sonnet-4-20250514", SwiftAiDiagnostics.snapshot.value.selectedModel)
        assertEquals(ResponseSource.CLAUDE_CLOUD, ResponseSource.fromEngine(com.example.data.ai.AiEngineProvider.CLAUDE))
        assertEquals(ResponseSource.OPENCODE_CLOUD, ResponseSource.fromEngine(com.example.data.ai.AiEngineProvider.OPENCODE))
        assertEquals(ResponseSource.OPENROUTER_CLOUD, ResponseSource.fromEngine(com.example.data.ai.AiEngineProvider.OPENROUTER))
        assertEquals(ResponseSource.GLM_CLOUD, ResponseSource.fromEngine(com.example.data.ai.AiEngineProvider.GLM))
        assertEquals(ResponseSource.GROK_CLOUD, ResponseSource.fromEngine(com.example.data.ai.AiEngineProvider.GROK))

        // 3. Key redaction for Groq, Claude, xAI, and OpenRouter tokens
        val redacted = SwiftAiDiagnostics.sanitizeForDisplay(
            "Auth failed gsk_secretGroq999999 and sk-ant-secretClaude8888 and xai-secretGrok7777"
        )
        assertFalse(redacted.contains("secretGroq"))
        assertFalse(redacted.contains("secretClaude"))
        assertFalse(redacted.contains("secretGrok"))

        // 4. HTTP 402 / insufficient_quota clearly classifies as QUOTA_EXCEEDED and suggests switching providers
        val creditsTransport = object : AiCloudTransport {
            override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                throw com.example.data.ai.OpenAiHttpException(
                    httpCode = 402,
                    message = "HTTP 402 insufficient_quota: credit balance exhausted",
                    provider = com.example.data.ai.AiEngineProvider.OPENAI
                )
            }
            override suspend fun generateText(modelName: String, prompt: String): String = ""
            override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = ""
        }
        val service = SwiftAiService(
            context = null,
            transport = creditsTransport,
            connectivityChecker = { true },
            ioDispatcher = Dispatchers.Unconfined
        )
        val res = service.sendMessageDetailed("Write Kotlin code") as AiResponseResult.Error
        assertEquals(AiErrorType.QUOTA_EXCEEDED, res.errorType)
        assertEquals(402, res.httpStatusCode)
        assertTrue(res.userMessage.contains("credits", ignoreCase = true))
        assertTrue(res.userMessage.contains("Groq", ignoreCase = true))
    }

    // Scenario 25: SecureStore saves/retrieves/clears BYOK AI provider keys and unlocks provider model selection
    @Test
    fun scenario25_secureStoreMultiProviderKeyLifecycleAndValidationState() {
        val store = com.example.data.security.SwiftSecureStore(appContext)
        store.clearKeys(
            listOf(
                "user_openai_api_key",
                "provider_key_claude",
                "provider_key_groq",
                "provider_key_opencode"
            )
        )

        assertFalse(com.example.data.security.SwiftKeyConfigProvider.isProviderConfigured(store, "claude"))
        assertFalse(com.example.data.security.SwiftKeyConfigProvider.isProviderConfigured(store, "groq"))
        assertTrue(com.example.data.security.SwiftKeyConfigProvider.isProviderConfigured(store, "gemini"))

        com.example.data.security.SwiftKeyConfigProvider.saveProviderApiKey(store, "claude", "sk-ant-test-123456")
        com.example.data.security.SwiftKeyConfigProvider.saveProviderApiKey(store, "groq", "gsk_test_abcdef")
        com.example.data.security.SwiftKeyConfigProvider.savePreferredModelForProvider(
            store,
            "claude",
            "claude-3-7-sonnet-20250219"
        )
        com.example.data.security.SwiftKeyConfigProvider.savePreferredAiEngine(store, "claude")

        assertTrue(com.example.data.security.SwiftKeyConfigProvider.isProviderConfigured(store, "claude"))
        assertTrue(com.example.data.security.SwiftKeyConfigProvider.isProviderConfigured(store, "groq"))
        assertEquals("sk-ant-test-123456", com.example.data.security.SwiftKeyConfigProvider.getProviderApiKey(store, "claude"))
        assertEquals("gsk_test_abcdef", com.example.data.security.SwiftKeyConfigProvider.getProviderApiKey(store, "groq"))
        assertEquals(
            "claude-3-7-sonnet-20250219",
            com.example.data.security.SwiftKeyConfigProvider.getPreferredModelForProvider(store, "claude")
        )

        val configured = com.example.data.security.SwiftKeyConfigProvider.getConfiguredByokProviders(store)
        SwiftAiDiagnostics.updateProviderState(
            configuredProviders = configured,
            preferredEngineId = "claude",
            selectedModelOverride = "claude-3-7-sonnet-20250219"
        )
        assertTrue("claude" in SwiftAiDiagnostics.snapshot.value.configuredProviders)
        assertEquals("claude-3-7-sonnet-20250219", SwiftAiDiagnostics.snapshot.value.selectedModel)

        // Removing Claude key revokes configured status immediately
        com.example.data.security.SwiftKeyConfigProvider.saveProviderApiKey(store, "claude", "")
        assertFalse(com.example.data.security.SwiftKeyConfigProvider.isProviderConfigured(store, "claude"))
        assertEquals("", com.example.data.security.SwiftKeyConfigProvider.getProviderApiKey(store, "claude"))
    }

    // Scenario 26: 16-provider catalog has billing tiers, removed dead Groq qwen model, and Auto prefers free-tier keys ahead of paid APIs
    @Test
    fun scenario26_sixteenProviderCatalog_billingTiersAndFreeFirstAutoPriority() {
        val selectable = com.example.data.ai.AiEngineProvider.selectableProviders
        assertEquals(16, selectable.size)

        val groq = com.example.data.ai.AiEngineProvider.GROQ
        assertFalse(groq.curatedModels.contains("qwen/qwen3-32b"))
        assertTrue(groq.curatedModels.contains("llama-3.3-70b-versatile"))
        assertEquals(com.example.data.ai.AiProviderCategory.EVERYDAY, groq.category)
        assertEquals(com.example.data.ai.AiBillingTier.FREE_KEY, groq.billingTier)

        val gemini = com.example.data.ai.AiEngineProvider.GEMINI
        assertEquals(com.example.data.ai.AiProviderCategory.DIRECT, gemini.category)
        assertEquals(com.example.data.ai.AiBillingTier.FREE_KEY, gemini.billingTier)

        val openRouter = com.example.data.ai.AiEngineProvider.OPENROUTER
        assertEquals(com.example.data.ai.AiProviderCategory.ROUTER, openRouter.category)
        assertEquals(com.example.data.ai.AiBillingTier.FREE_MODELS_ROUTER, openRouter.billingTier)
        assertEquals("openrouter/free", openRouter.defaultModel)

        listOf(
            com.example.data.ai.AiEngineProvider.CEREBRAS,
            com.example.data.ai.AiEngineProvider.MISTRAL,
            com.example.data.ai.AiEngineProvider.COHERE,
            com.example.data.ai.AiEngineProvider.NVIDIA,
            com.example.data.ai.AiEngineProvider.GITHUB_MODELS
        ).forEach { freeProvider ->
            assertEquals(com.example.data.ai.AiBillingTier.FREE_KEY, freeProvider.billingTier)
        }

        listOf(
            com.example.data.ai.AiEngineProvider.OPENAI,
            com.example.data.ai.AiEngineProvider.OPENCODE,
            com.example.data.ai.AiEngineProvider.CLAUDE,
            com.example.data.ai.AiEngineProvider.GROK,
            com.example.data.ai.AiEngineProvider.DEEPSEEK,
            com.example.data.ai.AiEngineProvider.TOGETHER
        ).forEach { paidProvider ->
            assertEquals(com.example.data.ai.AiBillingTier.CREDITS_REQUIRED, paidProvider.billingTier)
        }

        // Auto priority must select free-friendly Groq ahead of paid OpenAI when both are configured
        val autoChosen = SwiftAiDiagnostics.resolveEffectiveEngine(
            preferred = com.example.data.ai.AiEngineProvider.AUTO,
            configuredProviders = setOf("openai", "groq")
        )
        assertEquals(com.example.data.ai.AiEngineProvider.GROQ, autoChosen)

        val fallbackCerebras = SwiftAiDiagnostics.resolveEffectiveEngine(
            preferred = com.example.data.ai.AiEngineProvider.AUTO,
            configuredProviders = setOf("openai", "cerebras")
        )
        assertEquals(com.example.data.ai.AiEngineProvider.CEREBRAS, fallbackCerebras)
    }

    // Scenario 27: Live /models discovery + 1-turn credit ping + HTTP blocker + 404 model fallback recovery
    @Test
    fun scenario27_liveDiscovery_zeroCreditRejection_httpsEnforcement_and404Recovery() = runBlocking {
        val store = com.example.data.security.SwiftSecureStore(appContext)
        store.clearKeys(
            listOf(
                "user_openai_api_key",
                "provider_key_groq",
                "provider_key_custom",
                "preferred_ai_engine",
                "preferred_model_groq",
                "discovered_models_groq"
            )
        )
        val roomDb = com.example.data.local.SwiftRoomDatabase.createInMemoryForTesting(appContext)
        try {
            val authMgr = com.example.data.auth.SwiftAuthManager(appContext, store, roomDb) { true }
            val recordedModels = mutableListOf<String>()

            val fakeHttp = object : com.example.util.SwiftHttpTransport {
                override suspend fun execute(
                    method: String,
                    url: String,
                    headers: Map<String, String>,
                    bodyBytes: ByteArray?,
                    contentType: String
                ): com.example.util.SwiftHttpResponse {
                    return when {
                        url.contains("api.groq.com") && method == "GET" && url.endsWith("/models") -> {
                            com.example.util.SwiftHttpResponse(
                                code = 200,
                                body = """{"data":[{"id":"llama-3.3-70b-versatile"},{"id":"llama-3.1-8b-instant"},{"id":"whisper-large-v3"}]}"""
                            )
                        }
                        url.contains("api.groq.com") && method == "POST" && url.endsWith("/chat/completions") -> {
                            val reqJson = bodyBytes?.toString(Charsets.UTF_8).orEmpty()
                            recordedModels.add(reqJson)
                            com.example.util.SwiftHttpResponse(
                                code = 200,
                                body = """{"choices":[{"message":{"content":"OK"}}]}"""
                            )
                        }
                        url.contains("api.openai.com") && method == "GET" && url.endsWith("/models") -> {
                            com.example.util.SwiftHttpResponse(
                                code = 200,
                                body = """{"data":[{"id":"gpt-4o-mini"}]}"""
                            )
                        }
                        url.contains("api.openai.com") && method == "POST" && url.endsWith("/chat/completions") -> {
                            com.example.util.SwiftHttpResponse(
                                code = 429,
                                body = """{"error":{"code":"insufficient_quota","message":"You exceeded your current quota, please check your plan and billing details."}}"""
                            )
                        }
                        else -> com.example.util.SwiftHttpResponse(404, """{"error":{"message":"Not found"}}""")
                    }
                }
            }

            val connMgr = com.example.data.connections.SwiftConnectionsManager(
                context = appContext,
                authManager = authMgr,
                roomDb = roomDb,
                secureStore = store,
                transport = fakeHttp
            )

            // 1. Live Groq key verification discovers chat models (filtering audio whisper-large-v3) & persists them
            val groqResult = connMgr.connectAiProviderKey(
                userId = "uid_27",
                provider = com.example.data.ai.AiEngineProvider.GROQ,
                rawApiKey = "gsk_live_verified_key_999"
            )
            assertTrue(groqResult.isSuccess)
            val savedModels = com.example.data.security.SwiftKeyConfigProvider.getDiscoveredModelsForProvider(store, "groq")
            assertTrue(savedModels.contains("llama-3.3-70b-versatile"))
            assertFalse(savedModels.contains("whisper-large-v3"))
            assertTrue(SwiftAiDiagnostics.snapshot.value.modelsFor(com.example.data.ai.AiEngineProvider.GROQ).contains("llama-3.3-70b-versatile"))

            // 2. $0-credit OpenAI key passes GET /models (200) but is rejected on 1-turn POST (insufficient_quota)
            val openAiResult = connMgr.connectAiProviderKey(
                userId = "uid_27",
                provider = com.example.data.ai.AiEngineProvider.OPENAI,
                rawApiKey = "sk-proj-emptycredits123456"
            )
            assertTrue(openAiResult.isFailure)
            assertFalse(com.example.data.security.SwiftKeyConfigProvider.isProviderConfigured(store, "openai"))

            // 3. Remote plaintext http:// custom endpoint is blocked for security
            val httpBlocked = connMgr.connectAiProviderKey(
                userId = "uid_27",
                provider = com.example.data.ai.AiEngineProvider.CUSTOM,
                rawApiKey = "sk-test",
                selectedModel = "llama3",
                customBaseUrl = "http://remote-insecure.example.com/v1"
            )
            assertTrue(httpBlocked.isFailure)

            // 4. 404 MODEL_UNAVAILABLE multi-candidate recovery in both sendMessageDetailed and testConnection
            val triedModelsChat = mutableListOf<String>()
            val fallbackTransport = object : AiCloudTransport {
                override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                    triedModelsChat.add(modelName)
                    if (modelName == SwiftAiDiagnostics.DEFAULT_MODEL) {
                        throw RuntimeException("HTTP 404: Model not found")
                    }
                    emit("Recovered via fallback!")
                }
                override suspend fun generateText(modelName: String, prompt: String): String {
                    triedModelsChat.add(modelName)
                    if (modelName == SwiftAiDiagnostics.DEFAULT_MODEL) {
                        throw RuntimeException("HTTP 404: Model not found")
                    }
                    return "OK"
                }
                override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = "OK"
            }
            SwiftAiDiagnostics.resetForTesting()
            val recoveryService = SwiftAiService(
                context = null,
                transport = fallbackTransport,
                connectivityChecker = { true },
                ioDispatcher = Dispatchers.Unconfined,
                backoffDelaysMs = listOf(1L)
            )
            val chatRecovered = recoveryService.sendMessageDetailed("Explain tides simply") as AiResponseResult.Success
            assertEquals("Recovered via fallback!", chatRecovered.text)
            assertEquals(SwiftAiDiagnostics.FAST_FALLBACK_MODEL, chatRecovered.modelUsed)
            assertEquals(SwiftAiDiagnostics.FAST_FALLBACK_MODEL, SwiftAiDiagnostics.snapshot.value.selectedModel)

            SwiftAiDiagnostics.resetForTesting()
            val probeRecovered = recoveryService.testConnection()
            assertTrue(probeRecovered.success)
            assertEquals(SwiftAiDiagnostics.FAST_FALLBACK_MODEL, probeRecovered.modelUsed)
            assertTrue(triedModelsChat.contains(SwiftAiDiagnostics.DEFAULT_MODEL))
            assertTrue(triedModelsChat.contains(SwiftAiDiagnostics.FAST_FALLBACK_MODEL))
        } finally {
            roomDb.close()
        }
    }

    // Scenario 28: Gemini optional BYOK key lifecycle, disconnect safety, runtime security posture, HTTPS enforcement & new key redaction
    @Test
    fun scenario28_geminiByokLifecycle_runtimeIntegrity_andExpandedRedaction() = runBlocking {
        val store = com.example.data.security.SwiftSecureStore(appContext)
        store.clearKeys(listOf("provider_key_gemini", "preferred_ai_engine", "discovered_models_gemini"))
        val roomDb = com.example.data.local.SwiftRoomDatabase.createInMemoryForTesting(appContext)
        try {
            val authMgr = com.example.data.auth.SwiftAuthManager(appContext, store, roomDb) { true }
            val connMgr = com.example.data.connections.SwiftConnectionsManager(
                context = appContext,
                authManager = authMgr,
                roomDb = roomDb,
                secureStore = store
            )

            assertFalse(com.example.data.security.SwiftKeyConfigProvider.hasGeminiByokKey(store))
            assertFalse("gemini" in com.example.data.security.SwiftKeyConfigProvider.getConfiguredByokProviders(store))

            com.example.data.security.SwiftKeyConfigProvider.saveProviderApiKey(store, "gemini", "AIzaSyGeminiByokTestKey123456")
            assertTrue(com.example.data.security.SwiftKeyConfigProvider.hasGeminiByokKey(store))
            assertTrue("gemini" in com.example.data.security.SwiftKeyConfigProvider.getConfiguredByokProviders(store))

            // Must disconnect cleanly without crashing on defaultCatalog lookup
            connMgr.disconnectProvider(null, "gemini")
            assertFalse(com.example.data.security.SwiftKeyConfigProvider.hasGeminiByokKey(store))

            // Runtime security posture audit
            val posture = com.example.data.security.SwiftRuntimeIntegrity.inspect(appContext)
            assertTrue(posture.backupDisabled)
            assertTrue(posture.cleartextBlocked)

            assertTrue(com.example.data.security.SwiftRuntimeIntegrity.isAllowedAiEndpointUrl("https://api.groq.com/openai/v1"))
            assertTrue(com.example.data.security.SwiftRuntimeIntegrity.isAllowedAiEndpointUrl("http://localhost:11434/v1"))
            assertTrue(com.example.data.security.SwiftRuntimeIntegrity.isAllowedAiEndpointUrl("http://127.0.0.1:8080/v1"))
            assertFalse(com.example.data.security.SwiftRuntimeIntegrity.isAllowedAiEndpointUrl("http://evil.attacker.com/v1"))

            // Redact newly added free-tier provider token prefixes
            val leaked = SwiftAiDiagnostics.sanitizeForDisplay(
                "csk-cerebras123456 nvapi-nvidiaToken98765 github_pat_abc123def456 ghp_gitHubToken999 tgp_v1_togetherKey"
            )
            assertFalse(leaked.contains("cerebras123456"))
            assertFalse(leaked.contains("nvidiaToken98765"))
            assertFalse(leaked.contains("abc123def456"))
            assertFalse(leaked.contains("gitHubToken999"))
            assertFalse(leaked.contains("togetherKey"))
        } finally {
            roomDb.close()
        }
    }

    // Scenario 29: Groq stale model purge, Gemini BYOK 401 without App Check blame, SSE error & unary fallback, skipLiveTest & All Files Access permission
    @Test
    fun scenario29_groqModelPurge_byok401Attribution_streamFallback_skipPing_andAllFilesPermission() = runBlocking {
        val store = com.example.data.security.SwiftSecureStore(appContext)
        store.clearKeys(
            listOf(
                "provider_key_gemini",
                "provider_key_groq",
                "preferred_ai_engine",
                "preferred_model_groq",
                "discovered_models_groq"
            )
        )
        val roomDb = com.example.data.local.SwiftRoomDatabase.createInMemoryForTesting(appContext)
        try {
            // 1. Stale deprecated Groq model ("qwen/qwen3-32b") must be purged automatically on read/write
            store.putString("preferred_model_groq", "qwen/qwen3-32b")
            com.example.data.security.SwiftKeyConfigProvider.saveDiscoveredModelsForProvider(
                store,
                "groq",
                listOf("qwen/qwen3-32b", "llama-3.3-70b-versatile", "llama-3.1-8b-instant")
            )
            assertEquals(
                "",
                com.example.data.security.SwiftKeyConfigProvider.getPreferredModelForProvider(store, "groq")
            )
            val cleanedDiscovered = com.example.data.security.SwiftKeyConfigProvider.getDiscoveredModelsForProvider(store, "groq")
            assertFalse("qwen/qwen3-32b" in cleanedDiscovered)
            assertTrue("llama-3.3-70b-versatile" in cleanedDiscovered)
            assertEquals("llama-3.3-70b-versatile", cleanedDiscovered.first())

            // 2. Gemini BYOK 401 must NOT blame Firebase App Check
            com.example.data.security.SwiftKeyConfigProvider.saveProviderApiKey(store, "gemini", "AIzaSyByok401TestKey")
            com.example.data.security.SwiftKeyConfigProvider.savePreferredAiEngine(store, "gemini")
            val failingGeminiByokTransport = object : AiCloudTransport {
                override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                    throw com.example.data.ai.OpenAiHttpException(
                        httpCode = 401,
                        message = "HTTP 401 (Gemini): Invalid API key.",
                        provider = com.example.data.ai.AiEngineProvider.GEMINI
                    )
                }
                override suspend fun generateText(modelName: String, prompt: String): String {
                    throw com.example.data.ai.OpenAiHttpException(
                        httpCode = 401,
                        message = "HTTP 401 (Gemini): Invalid API key.",
                        provider = com.example.data.ai.AiEngineProvider.GEMINI
                    )
                }
                override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = "OK"
            }
            SwiftAiDiagnostics.resetForTesting()
            val byokService = SwiftAiService(
                context = appContext,
                transport = failingGeminiByokTransport,
                connectivityChecker = { true },
                ioDispatcher = Dispatchers.Unconfined,
                backoffDelaysMs = listOf(1L)
            )
            val errRes = byokService.sendMessageDetailed("Test Gemini BYOK 401 attribution") as AiResponseResult.Error
            assertFalse(errRes.userMessage.contains("App Check", ignoreCase = true))
            assertFalse(errRes.technicalSummary.contains("App Check", ignoreCase = true))

            // 3. Empty SSE stream falls back cleanly to unary generateText()
            val emptyStreamTransport = object : AiCloudTransport {
                override fun streamText(modelName: String, prompt: String): Flow<String> = flow { }
                override suspend fun generateText(modelName: String, prompt: String): String = "Unary recovered answer"
                override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = "OK"
            }
            SwiftAiDiagnostics.resetForTesting()
            val fallbackService = SwiftAiService(
                context = appContext,
                transport = emptyStreamTransport,
                connectivityChecker = { true },
                ioDispatcher = Dispatchers.Unconfined,
                backoffDelaysMs = listOf(1L)
            )
            val unaryOk = fallbackService.sendMessageDetailed("Hello from unary fallback") as AiResponseResult.Success
            assertEquals("Unary recovered answer", unaryOk.text)

            // 4. OpenAiCloudTransport detects inline SSE {"error": ...} and extracts JSONArray content blocks
            val sseMediaType = okhttp3.MediaType.Companion.run { "text/event-stream".toMediaType() }
            val jsonMediaType = okhttp3.MediaType.Companion.run { "application/json".toMediaType() }
            val sseErrorClient = okhttp3.OkHttpClient.Builder()
                .addInterceptor { chain ->
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("Content-Type", "text/event-stream")
                        .body(
                            okhttp3.ResponseBody.Companion.run {
                                "data: {\"error\":{\"message\":\"Provider overloaded during stream\"}}\n\ndata: [DONE]\n\n"
                                    .toResponseBody(sseMediaType)
                            }
                        )
                        .build()
                }
                .build()
            val sseErrorTransport = com.example.data.ai.OpenAiCloudTransport(
                context = appContext,
                apiKeyProvider = { "gsk_test" },
                baseUrl = "https://api.groq.com/openai/v1",
                httpClient = sseErrorClient,
                engineProvider = { com.example.data.ai.AiEngineProvider.GROQ }
            )
            var sseExceptionCaught: Throwable? = null
            try {
                sseErrorTransport.streamText("llama-3.3-70b-versatile", "hi").collect { }
            } catch (t: Throwable) {
                sseExceptionCaught = t
            }
            assertNotNull(sseExceptionCaught)
            assertTrue(sseExceptionCaught?.message?.contains("Provider overloaded") == true)

            val arrayJsonClient = okhttp3.OkHttpClient.Builder()
                .addInterceptor { chain ->
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("Content-Type", "application/json")
                        .body(
                            okhttp3.ResponseBody.Companion.run {
                                "{\"choices\":[{\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"Block one \"},{\"type\":\"text\",\"text\":\"Block two\"}]}}]}"
                                    .toResponseBody(jsonMediaType)
                            }
                        )
                        .build()
                }
                .build()
            val arrayTransport = com.example.data.ai.OpenAiCloudTransport(
                context = appContext,
                apiKeyProvider = { "gsk_test" },
                baseUrl = "https://api.groq.com/openai/v1",
                httpClient = arrayJsonClient,
                engineProvider = { com.example.data.ai.AiEngineProvider.GROQ }
            )
            assertEquals("Block one Block two", arrayTransport.generateText("llama-3.3-70b-versatile", "hi"))

            // 5. SwiftConnectionsManager skipLiveTest=true saves key & selects engine without network ping, while still enforcing HTTPS
            val authMgr = com.example.data.auth.SwiftAuthManager(appContext, store, roomDb) { true }
            val neverCalledTransport = object : com.example.util.SwiftHttpTransport {
                override suspend fun execute(
                    method: String,
                    url: String,
                    headers: Map<String, String>,
                    bodyBytes: ByteArray?,
                    contentType: String
                ): com.example.util.SwiftHttpResponse {
                    throw AssertionError("Network should not be called when skipLiveTest=true")
                }
            }
            val skipMgr = com.example.data.connections.SwiftConnectionsManager(
                context = appContext,
                authManager = authMgr,
                roomDb = roomDb,
                secureStore = store,
                transport = neverCalledTransport
            )
            val savedSkip = skipMgr.connectAiProviderKey(
                userId = null,
                provider = com.example.data.ai.AiEngineProvider.GROQ,
                rawApiKey = "gsk_skip_live_test_123",
                selectedModel = "llama-3.3-70b-versatile",
                skipLiveTest = true
            )
            assertTrue(savedSkip.isSuccess)
            assertEquals("groq", com.example.data.security.SwiftKeyConfigProvider.getPreferredAiEngine(store))

            // 6. All Files & Documents Access permission definition restored cleanly
            val permMgr = com.example.system.SwiftPermissionManager(appContext)
            val filesPerm = permMgr.permissions.value.firstOrNull {
                it.id == com.example.system.SwiftPermissionManager.ID_FILES_DOCS
            }
            assertNotNull(filesPerm)
            assertTrue(filesPerm?.name?.contains("All Files") == true)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                assertEquals(android.Manifest.permission.MANAGE_EXTERNAL_STORAGE, filesPerm?.manifestPermission)
                assertTrue(filesPerm?.isSpecialSetting == true)
            }
        } finally {
            store.clearKeys(
                listOf(
                    "provider_key_gemini",
                    "provider_key_groq",
                    "preferred_ai_engine",
                    "preferred_model_groq",
                    "discovered_models_groq"
                )
            )
            roomDb.close()
        }
    }

    // Scenario 30: Single Content-Type header (no HTTP/2 framing duplicate), unary fallback when SSE stream throws IOException, and detailed SERVER_UNAVAILABLE message
    @Test
    fun scenario30_singleContentTypeHeader_streamExceptionUnaryFallback_andDetailedServerError() = runBlocking {
        // 1. OpenAiCloudTransport must emit at most ONE Content-Type header (via RequestBody, never duplicated via addHeader)
        var capturedContentTypeCount = -1
        var capturedUserAgent: String? = null
        val jsonMediaType = okhttp3.MediaType.Companion.run { "application/json".toMediaType() }
        val inspectHeadersClient = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedContentTypeCount = req.headers("Content-Type").size + (if (req.body?.contentType() != null) 1 else 0)
                capturedUserAgent = req.header("User-Agent")
                okhttp3.Response.Builder()
                    .request(req)
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "application/json")
                    .body(
                        okhttp3.ResponseBody.Companion.run {
                            "{\"choices\":[{\"message\":{\"content\":\"Clean single header\"}}]}"
                                .toResponseBody(jsonMediaType)
                        }
                    )
                    .build()
            }
            .build()
        val transport = com.example.data.ai.OpenAiCloudTransport(
            context = appContext,
            apiKeyProvider = { "gsk_header_test" },
            baseUrl = "https://api.groq.com/openai/v1",
            httpClient = inspectHeadersClient,
            engineProvider = { com.example.data.ai.AiEngineProvider.GROQ }
        )
        assertEquals("Clean single header", transport.generateText("llama-3.3-70b-versatile", "hello"))
        assertEquals(1, capturedContentTypeCount)
        assertTrue(capturedUserAgent?.startsWith("SWIFT-Android") == true)

        // 2. When SSE streamText throws IOException (e.g. cellular stream reset) before first chunk, SwiftAiService falls back to unary generateText()
        val streamResetUnaryOkTransport = object : AiCloudTransport {
            override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                throw IOException("stream was reset: PROTOCOL_ERROR")
            }
            override suspend fun generateText(modelName: String, prompt: String): String = "Recovered over non-stream"
            override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = "OK"
        }
        SwiftAiDiagnostics.resetForTesting()
        val serviceRecovered = SwiftAiService(
            context = null,
            transport = streamResetUnaryOkTransport,
            connectivityChecker = { true },
            ioDispatcher = Dispatchers.Unconfined,
            backoffDelaysMs = listOf(1L)
        )
        val okRes = serviceRecovered.sendMessageDetailed("hello") as AiResponseResult.Success
        assertEquals("Recovered over non-stream", okRes.text)

        // 3. When both stream and unary throw IOException, error surfaces detailed sanitized reason instead of generic message
        val bothFailTransport = object : AiCloudTransport {
            override fun streamText(modelName: String, prompt: String): Flow<String> = flow {
                throw java.net.UnknownHostException("api.groq.com DNS lookup failed")
            }
            override suspend fun generateText(modelName: String, prompt: String): String {
                throw java.net.UnknownHostException("api.groq.com DNS lookup failed")
            }
            override suspend fun generateMultimodal(modelName: String, inputContent: Content): String = "OK"
        }
        SwiftAiDiagnostics.resetForTesting()
        val failingService = SwiftAiService(
            context = null,
            transport = bothFailTransport,
            connectivityChecker = { true },
            ioDispatcher = Dispatchers.Unconfined,
            backoffDelaysMs = listOf(1L)
        )
        val errRes = failingService.sendMessageDetailed("hello") as AiResponseResult.Error
        assertEquals(AiErrorType.SERVER_UNAVAILABLE, errRes.errorType)
        assertTrue(errRes.userMessage.contains("DNS lookup failed"))
    }
}
