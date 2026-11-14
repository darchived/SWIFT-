package com.example

import com.example.data.ai.SwiftAiService
import com.example.data.ai.SwiftIntentRouter
import com.example.data.ai.UserIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SwiftConversationalIntelligenceTest {

    private lateinit var aiService: SwiftAiService

    @Before
    fun setup() {
        aiService = SwiftAiService(null)
    }

    @Test
    fun testCase1_whatIsOnePlusOne_answersTwo() {
        val input = "What is 1+1?"
        val intent = SwiftIntentRouter.classify(input)
        assertTrue("Expected Conversation intent, got: $intent", intent is UserIntent.Conversation)

        val answer = aiService.synthesizeLocalAssistantResponse(input)
        assertTrue("Expected answer to contain 2, got: $answer", answer.contains("2"))
        assertFalse("Should not contain robotic task phrasing", answer.contains("task", true))
        assertFalse("Should not contain 'How would you like me to proceed'", answer.contains("How would you like me to proceed", true))
    }

    @Test
    fun testCase2_whatIsRoblox_explainsWithoutOpening() {
        val input = "What is Roblox?"
        val intent = SwiftIntentRouter.classify(input)
        assertTrue("Expected Conversation intent, got: $intent", intent is UserIntent.Conversation)

        val answer = aiService.synthesizeLocalAssistantResponse(input)
        assertTrue("Expected answer to explain Roblox, got: $answer", answer.contains("Roblox", true))
        assertFalse("Should not execute an app launch command", answer.startsWith("Opening"))
    }

    @Test
    fun testCase3_canYouOpenRoblox_launchesRoblox() {
        val input = "Can you open Roblox?"
        val intent = SwiftIntentRouter.classify(input)
        assertTrue("Expected LaunchApp intent, got: $intent", intent is UserIntent.LaunchApp)
        assertEquals("roblox", (intent as UserIntent.LaunchApp).appQuery.lowercase())
    }

    @Test
    fun testCase4_imBoredLetsPlayMinecraft_understandsContextAndLaunches() {
        val input = "I'm bored, let's play Minecraft."
        val intent = SwiftIntentRouter.classify(input)
        assertTrue("Expected LaunchApp intent, got: $intent", intent is UserIntent.LaunchApp)
        assertEquals("minecraft", (intent as UserIntent.LaunchApp).appQuery.lowercase())
    }

    @Test
    fun testCase5_howDoIRecordMyScreen_explainsWithoutStartingRecording() {
        val input = "How do I record my screen?"
        val intent = SwiftIntentRouter.classify(input)
        assertTrue("Expected Conversation intent, got: $intent", intent is UserIntent.Conversation)

        val answer = aiService.synthesizeLocalAssistantResponse(input)
        assertTrue("Expected explanation of screen recording, got: $answer", answer.contains("record", true))
        assertFalse("Should not start recording", answer.contains("Screen recording initiated"))
    }

    @Test
    fun testCase6_swiftRecordThis_startsRecordingWorkflow() {
        val input = "SWIFT RECORD THIS"
        val intent = SwiftIntentRouter.classify(input)
        assertTrue("Expected StartRecording intent, got: $intent", intent is UserIntent.StartRecording)
    }

    @Test
    fun testCase7_stopRecording_stopsActiveRecording() {
        val input = "Stop recording."
        val intent = SwiftIntentRouter.classify(input)
        assertTrue("Expected StopRecording intent, got: $intent", intent is UserIntent.StopRecording)
    }

    @Test
    fun testIsRobloxFun_answersConversationallyWithoutOpening() {
        val input = "Is Roblox fun?"
        val intent = SwiftIntentRouter.classify(input)
        assertTrue("Expected Conversation intent, got: $intent", intent is UserIntent.Conversation)

        val answer = aiService.synthesizeLocalAssistantResponse(input)
        assertTrue("Expected conversational answer about Roblox, got: $answer", answer.contains("Roblox", true))
    }

    @Test
    fun testHowDoIOpenTikTok_explainsHowWithoutOpening() {
        val input = "How do I open TikTok?"
        val intent = SwiftIntentRouter.classify(input)
        assertTrue("Expected Conversation intent, got: $intent", intent is UserIntent.Conversation)

        val answer = aiService.synthesizeLocalAssistantResponse(input)
        assertTrue("Expected explanation of how to open TikTok, got: $answer", answer.contains("TikTok", true))
    }

    @Test
    fun testOpenTikTok_launchesTikTok() {
        val input = "Open TikTok."
        val intent = SwiftIntentRouter.classify(input)
        assertTrue("Expected LaunchApp intent, got: $intent", intent is UserIntent.LaunchApp)
        assertEquals("tiktok", (intent as UserIntent.LaunchApp).appQuery.lowercase())
    }

    @Test
    fun testSpeechDuplication_whatWhatIsOnePlusOne_deduplicatedAndAnswered() {
        val input = "what what is 1+1"
        val intent = SwiftIntentRouter.classify(input)
        assertTrue("Expected Conversation intent, got: $intent", intent is UserIntent.Conversation)

        val answer = aiService.synthesizeLocalAssistantResponse(input)
        assertTrue("Expected answer to contain 2, got: $answer", answer.contains("2"))
    }

    @Test
    fun testGeneralKnowledge_capitalOfJapan() {
        val answer = aiService.synthesizeLocalAssistantResponse("What's the capital of Japan?")
        assertEquals("The capital of Japan is Tokyo.", answer)
    }

    @Test
    fun testScience_photosynthesis() {
        val answer = aiService.synthesizeLocalAssistantResponse("Can you explain photosynthesis?")
        assertTrue(answer.contains("photosynthesis", true) && answer.contains("oxygen", true))
    }

    // ==========================================
    // MICROPHONE MANAGER & STATE MACHINE TESTS
    // ==========================================

    @Test
    fun testWakeWordsList_containsSwiftAndSwifty() {
        val wakeWords = com.example.system.SwiftMicrophoneManager.WAKE_WORDS
        assertTrue("Must support 'swift'", wakeWords.contains("swift"))
        assertTrue("Must support 'swifty'", wakeWords.contains("swifty"))
        assertTrue("Must support 'hey swift'", wakeWords.contains("hey swift"))
        assertTrue("Must support 'hey swifty'", wakeWords.contains("hey swifty"))
    }

    @Test
    fun testMicrophoneState_allRequiredStatesExist() {
        val requiredStates = listOf(
            "IDLE",
            "WAKE_WORD_LISTENING",
            "STARTING_RECOGNITION",
            "LISTENING_TO_USER",
            "PROCESSING_SPEECH",
            "SPEAKING_RESPONSE",
            "PAUSED",
            "STOPPING",
            "ERROR"
        )
        for (stateName in requiredStates) {
            val state = com.example.system.MicrophoneState.valueOf(stateName)
            org.junit.Assert.assertNotNull("State $stateName must be defined", state)
        }
    }

    @Test
    fun testMicrophoneDiagnostics_tracksStateAndMetrics() {
        val diag = com.example.system.MicrophoneDiagnostics(
            state = com.example.system.MicrophoneState.LISTENING_TO_USER,
            owner = "InteractiveConsole",
            activeSessionId = 42L,
            sessionStartTime = 1000L,
            sessionStopTime = 0L,
            restartCount = 2,
            errorCount = 1,
            lastError = "Speech timeout",
            lastErrorTime = 1050L,
            isWakeWordActive = false,
            isUserListeningActive = true
        )

        assertEquals(com.example.system.MicrophoneState.LISTENING_TO_USER, diag.state)
        assertEquals("InteractiveConsole", diag.owner)
        assertEquals(42L, diag.activeSessionId)
        assertEquals(2, diag.restartCount)
        assertEquals(1, diag.errorCount)
        assertEquals("Speech timeout", diag.lastError)
        assertFalse(diag.isWakeWordActive)
        assertTrue(diag.isUserListeningActive)
    }

    // ==========================================
    // FLOATING ASSISTANT STUDIO PRESETS & MODEL
    // ==========================================

    @Test
    fun testFloatingPresets_originalSwift() {
        val preset = com.example.system.SwiftFloatingPreferences.getPreset("Original SWIFT")
        assertEquals("Original SWIFT", preset.presetName)
        assertEquals("CIRCLE", preset.bubbleShape)
        assertEquals("#0F1115", preset.bubbleBgColor)
        assertEquals("#38BDF8", preset.outlineColor)
        assertEquals(2, preset.outlineThicknessDp)
    }

    @Test
    fun testFloatingPresets_minimal() {
        val preset = com.example.system.SwiftFloatingPreferences.getPreset("Minimal")
        assertEquals("Minimal", preset.presetName)
        assertEquals("ROUNDED_SQUARE", preset.bubbleShape)
        assertEquals("#000000", preset.bubbleBgColor)
        assertEquals(52, preset.imageSizeDp)
        assertEquals(1, preset.outlineThicknessDp)
    }

    @Test
    fun testFloatingPresets_transparent() {
        val preset = com.example.system.SwiftFloatingPreferences.getPreset("Transparent")
        assertEquals("Transparent", preset.presetName)
        assertEquals("SQUIRCLE", preset.bubbleShape)
        assertTrue("Opacity should be < 0.6", preset.bubbleBgOpacity < 0.6f)
        assertEquals("#06B6D4", preset.outlineColor)
    }

    @Test
    fun testFloatingPresets_dark() {
        val preset = com.example.system.SwiftFloatingPreferences.getPreset("Dark")
        assertEquals("Dark", preset.presetName)
        assertEquals("#121212", preset.bubbleBgColor)
        assertEquals("#E2E8F0", preset.outlineColor)
    }

    @Test
    fun testFloatingPresets_light() {
        val preset = com.example.system.SwiftFloatingPreferences.getPreset("Light")
        assertEquals("Light", preset.presetName)
        assertEquals("#F8FAFC", preset.bubbleBgColor)
        assertEquals("#0F172A", preset.outlineColor)
        assertEquals("#0F172A", preset.textColor)
    }

    @Test
    fun testFloatingPresets_glass() {
        val preset = com.example.system.SwiftFloatingPreferences.getPreset("Glass")
        assertEquals("Glass", preset.presetName)
        assertTrue("Glass should use gradient", preset.useGradient)
        assertTrue("Glass should enable glow", preset.glowEnabled)
        assertEquals("#38BDF8", preset.glowColor)
    }

    @Test
    fun testAssistantOverlayState_allStatesCovered() {
        val states = com.example.system.AssistantOverlayState.values()
        assertEquals(6, states.size)
        assertTrue(states.contains(com.example.system.AssistantOverlayState.IDLE))
        assertTrue(states.contains(com.example.system.AssistantOverlayState.WAKE_DETECTED))
        assertTrue(states.contains(com.example.system.AssistantOverlayState.LISTENING))
        assertTrue(states.contains(com.example.system.AssistantOverlayState.PROCESSING))
        assertTrue(states.contains(com.example.system.AssistantOverlayState.SPEAKING))
        assertTrue(states.contains(com.example.system.AssistantOverlayState.ERROR))
    }

    // ==========================================
    // WAKE WORD MATCHER & NO CANNED DEFLECTION TESTS
    // ==========================================

    @Test
    fun testWakeWordMatcher_matchesAllWakeWordsAndRejectsSubstrings() {
        assertEquals("swift", com.example.system.SwiftMicrophoneManager.matchWakeWord("Swift"))
        assertEquals("hey swift", com.example.system.SwiftMicrophoneManager.matchWakeWord("Hey Swift"))
        assertEquals("swifty", com.example.system.SwiftMicrophoneManager.matchWakeWord("Swifty"))
        assertEquals("hey swifty", com.example.system.SwiftMicrophoneManager.matchWakeWord("hey swifty!"))
        assertEquals("swift", com.example.system.SwiftMicrophoneManager.matchWakeWord("Swift what is 1+1"))
        assertEquals("open bar", com.example.system.SwiftMicrophoneManager.matchWakeWord("open bar"))
        assertEquals(null, com.example.system.SwiftMicrophoneManager.matchWakeWord("He ran swiftly past the door"))
    }

    @Test
    fun testExtractCommandAfterWakeWord_preservesYoAndCommands() {
        assertEquals("", com.example.system.SwiftMicrophoneManager.extractCommandAfterWakeWord("Swift"))
        assertEquals("", com.example.system.SwiftMicrophoneManager.extractCommandAfterWakeWord("Hey Swift"))
        assertEquals("", com.example.system.SwiftMicrophoneManager.extractCommandAfterWakeWord("Hey Swifty!"))
        assertEquals("Yo", com.example.system.SwiftMicrophoneManager.extractCommandAfterWakeWord("Yo Swift"))
        assertEquals("what is 1 + 1", com.example.system.SwiftMicrophoneManager.extractCommandAfterWakeWord("Swift, what is 1 + 1?"))
        assertEquals("open bar", com.example.system.SwiftMicrophoneManager.extractCommandAfterWakeWord("Hey Swift open bar"))
    }

    @Test
    fun testCasualYo_andNoCannedInterestingQuestionDeflection() {
        val yoReply = aiService.synthesizeLocalAssistantResponse("Yo")
        assertTrue("Expected natural reply to Yo, got: $yoReply", yoReply.contains("Yo", true) || yoReply.contains("Hey", true))
        assertFalse(yoReply.contains("interesting question", true))

        val arbitraryReply = aiService.synthesizeLocalAssistantResponse("Explain black hole event horizons")
        assertFalse(
            "Must NEVER fall back to canned 'That's an interesting question' deflection, got: $arbitraryReply",
            arbitraryReply.contains("interesting question", true)
        )
        assertFalse(arbitraryReply.contains("How would you like me to proceed", true))
    }
}
