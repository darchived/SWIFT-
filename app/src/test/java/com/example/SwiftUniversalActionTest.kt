package com.example

import android.app.Application
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.ActionEnvironment
import com.example.data.ai.ActionExecutionStatus
import com.example.data.ai.CanonicalActionId
import com.example.data.ai.FuzzyCandidate
import com.example.data.ai.FuzzyMatchConfidence
import com.example.data.ai.SwiftActionContextSnapshot
import com.example.data.ai.SwiftIntentRouter
import com.example.data.ai.SwiftSemanticDictionary
import com.example.data.ai.SwiftSemanticDictionary.VerbFamily
import com.example.data.ai.SwiftUniversalPlanner
import com.example.data.ai.UserIntent
import com.example.data.model.ChatImageItem
import com.example.data.model.SwiftCodeLanguage
import com.example.data.model.SwiftCodeProject
import com.example.data.model.SwiftPairedDevice
import com.example.system.AppIntegrationManager
import com.example.system.SwiftActionCallbacks
import com.example.system.SwiftActionExecutor
import com.example.system.SwiftActionHistoryStore
import com.example.system.SwiftUpdateAndChangelogManager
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
class SwiftUniversalActionTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        SwiftActionHistoryStore.clearForTesting()
    }

    @After
    fun tearDown() {
        SwiftActionHistoryStore.clearForTesting()
    }

    @Test
    fun expandableVerbDictionary_recognizesDiverseActionVerbsAndCustomAliases() {
        assertEquals(VerbFamily.OPEN, SwiftSemanticDictionary.detectVerb("launch Chrome")?.family)
        assertEquals(VerbFamily.CLOSE, SwiftSemanticDictionary.detectVerb("terminate Notepad")?.family)
        assertEquals(VerbFamily.CHECK, SwiftSemanticDictionary.detectVerb("inspect my storage")?.family)
        assertEquals(VerbFamily.FIND, SwiftSemanticDictionary.detectVerb("locate my pdf files")?.family)
        assertEquals(VerbFamily.FIX, SwiftSemanticDictionary.detectVerb("repair this code")?.family)
        assertEquals(VerbFamily.SAVE, SwiftSemanticDictionary.detectVerb("preserve this image")?.family)
        assertEquals(VerbFamily.SEND, SwiftSemanticDictionary.detectVerb("forward this to my PC")?.family)
        assertEquals(VerbFamily.READ, SwiftSemanticDictionary.detectVerb("summarize this article")?.family)

        SwiftSemanticDictionary.registerCustomVerbAlias("yeet", VerbFamily.SEND)
        val custom = SwiftSemanticDictionary.detectVerb("yeet it to my PC")
        assertNotNull(custom)
        assertEquals(VerbFamily.SEND, custom!!.family)
    }

    @Test
    fun fullSentenceUnderstanding_andNonExecutableQuestionQuoteGuards() {
        // Real executable intents (even framed as polite questions)
        val batPlan = SwiftUniversalPlanner.planActions("Can you check my battery?")
        assertTrue(batPlan.isExecutableAction)
        assertEquals(CanonicalActionId.CHECK_BATTERY, batPlan.steps.first().actionId)

        val robloxCheck = SwiftUniversalPlanner.planActions("Check if Roblox is installed.")
        assertTrue(robloxCheck.isExecutableAction)
        assertEquals(CanonicalActionId.CHECK_APP_INSTALLED, robloxCheck.steps.first().actionId)
        assertTrue(robloxCheck.steps.first().resolvedTarget.equals("Roblox", ignoreCase = true))

        val isInstalledQ = SwiftUniversalPlanner.planActions("Is Roblox installed?")
        assertTrue(isInstalledQ.isExecutableAction)
        assertEquals(CanonicalActionId.CHECK_APP_INSTALLED, isInstalledQ.steps.first().actionId)

        val pcCheck = SwiftUniversalPlanner.planActions("Check whether my PC is connected.")
        assertTrue(pcCheck.isExecutableAction)
        assertEquals(CanonicalActionId.CHECK_PC_CONNECTION, pcCheck.steps.first().actionId)

        val findImg = SwiftIntentRouter.classify("Find me an image")
        assertTrue(findImg is UserIntent.UniversalAction || findImg is UserIntent.SearchWebImages)

        val makeImg = SwiftIntentRouter.classify("Make me an image")
        assertTrue(makeImg is UserIntent.UniversalAction || makeImg is UserIntent.CreateImage)

        // Informational / hypothetical / quoted / negative prompts must NEVER trigger execution
        listOf(
            "How do I check my battery?",
            "What happens if I wipe my device?",
            "Someone said \"open Chrome\"",
            "What does \"delete\" mean?",
            "Is Roblox fun?",
            "Don't open Chrome",
            "Why does Spotify drain battery?"
        ).forEach { nonExec ->
            assertFalse(
                "Prompt '$nonExec' must NOT plan an executable action",
                SwiftUniversalPlanner.planActions(nonExec).isExecutableAction
            )
            val routed = SwiftIntentRouter.classify(nonExec)
            assertTrue(
                "Router should classify '$nonExec' as Conversation, got $routed",
                routed is UserIntent.Conversation
            )
        }
    }

    @Test
    fun contextAndPronounResolution_resolvesAppsProjectsCodeAndDevices() {
        val proj = SwiftCodeProject(
            id = "proj-42",
            title = "Budget CLI",
            primaryLanguage = SwiftCodeLanguage.PYTHON,
            description = "CSV expense parser",
            updatedAt = 9999L
        )
        val ctx = SwiftActionContextSnapshot(
            lastOpenedAppName = "Spotify",
            lastOpenedAppPackage = "com.spotify.music",
            lastOpenedProjectId = proj.id,
            lastOpenedProjectTitle = proj.title,
            lastCodeSnippet = "def add(a, b): return a - b",
            lastImage = ChatImageItem(id = "img1", title = "Aurora", remoteUrl = "https://example.com/a.jpg", sourceName = "Wikimedia Commons"),
            lastPairedDeviceId = "pc-1",
            lastPairedDeviceName = "Gaming-Desktop",
            recentUserMessage = "Draft a release checklist"
        )

        val openLastProj = SwiftUniversalPlanner.planActions("Open my last project", context = ctx, codeProjects = listOf(proj))
        assertEquals(CanonicalActionId.OPEN_CODE_PROJECT, openLastProj.steps.first().actionId)
        assertEquals("proj-42", openLastProj.steps.first().targetIdentifier)

        val closePrev = SwiftUniversalPlanner.planActions("Close the one I opened earlier", context = ctx)
        assertEquals(CanonicalActionId.CLOSE_APP, closePrev.steps.first().actionId)
        assertEquals("Spotify", closePrev.steps.first().resolvedTarget)

        val fixCode = SwiftUniversalPlanner.planActions("Fix this code", context = ctx)
        assertEquals(CanonicalActionId.FIX_OR_DEBUG_CODE, fixCode.steps.first().actionId)
        assertTrue(fixCode.steps.first().args["codeContext"].orEmpty().contains("def add"))

        val transferIt = SwiftUniversalPlanner.planActions(
            "Send it to my PC",
            context = ctx,
            pairedDevices = listOf(SwiftPairedDevice(deviceId = "pc-1", deviceName = "Gaming-Desktop", isOnline = true))
        )
        assertEquals(CanonicalActionId.TRANSFER_TO_DEVICE, transferIt.steps.first().actionId)
        assertEquals(ActionEnvironment.WINDOWS_PC, transferIt.steps.first().environment)
        assertEquals("pc-1", transferIt.steps.first().targetIdentifier)

        val doThis = SwiftUniversalPlanner.planActions("Do this for me", context = ctx)
        assertEquals(CanonicalActionId.AI_CONVERSATION_TASK, doThis.steps.first().actionId)
        assertEquals("Draft a release checklist", doThis.steps.first().args["contextTask"])
    }

    @Test
    fun fuzzyTypoMatching_autoCorrectsHighConfidenceAndAsksChoicesOnAmbiguous() {
        val sampleApps = listOf(
            AppIntegrationManager.LaunchableApp("TikTok", "com.zhiliaoapp.musically"),
            AppIntegrationManager.LaunchableApp("Spotify", "com.spotify.music"),
            AppIntegrationManager.LaunchableApp("SpotOn", "com.spoton.tracker"),
            AppIntegrationManager.LaunchableApp("Discord", "com.discord"),
            AppIntegrationManager.LaunchableApp("Roblox", "com.roblox.client"),
            AppIntegrationManager.LaunchableApp("Chrome", "com.android.chrome")
        )

        mapOf(
            "Open Tricktok" to "TikTok",
            "Launch Spotfy" to "Spotify",
            "Start Disocrd" to "Discord",
            "Open Robox" to "Roblox",
            "Open Chrom" to "Chrome"
        ).forEach { (prompt, expectedApp) ->
            val plan = SwiftUniversalPlanner.planActions(prompt, installedApps = sampleApps)
            assertTrue("Expected executable plan for '$prompt'", plan.isExecutableAction)
            assertNull("High-confidence typo '$prompt' should auto-proceed without question", plan.clarificationQuestion)
            assertEquals(expectedApp, plan.steps.first().resolvedTarget)
            assertEquals(FuzzyMatchConfidence.HIGH, plan.steps.first().confidence)
        }

        // Ambiguous short prefix matching both Spotify and SpotOn triggers clarification choices
        val ambiguous = SwiftUniversalPlanner.planActions("Open Spo", installedApps = sampleApps)
        assertTrue(ambiguous.isExecutableAction)
        assertNotNull(ambiguous.clarificationQuestion)
        assertTrue(ambiguous.pendingChoices.size >= 2)
    }

    @Test
    fun multiActionSequencing_andCompoundObjectProtection() {
        // Must split clean 3-action sequence
        val chain1 = SwiftUniversalPlanner.planActions("Close Chrome, open Spotify, and check my battery")
        assertEquals(3, chain1.steps.size)
        assertEquals(CanonicalActionId.CLOSE_APP, chain1.steps[0].actionId)
        assertEquals(CanonicalActionId.OPEN_APP, chain1.steps[1].actionId)
        assertEquals(CanonicalActionId.CHECK_BATTERY, chain1.steps[2].actionId)

        // Must preserve artifacts between find image -> save to Library -> send to PC
        val chain2 = SwiftUniversalPlanner.planActions("Find an image of aurora, save it to my Library, and send it to my PC")
        assertEquals(3, chain2.steps.size)
        assertEquals(CanonicalActionId.SEARCH_WEB_IMAGES, chain2.steps[0].actionId)
        assertEquals(CanonicalActionId.SAVE_TO_LIBRARY, chain2.steps[1].actionId)
        assertEquals(CanonicalActionId.TRANSFER_TO_DEVICE, chain2.steps[2].actionId)

        val chain3 = SwiftUniversalPlanner.planActions("Open Roblox and check whether my microphone is working")
        assertEquals(2, chain3.steps.size)
        assertEquals(CanonicalActionId.OPEN_APP, chain3.steps[0].actionId)
        assertEquals(CanonicalActionId.CHECK_MICROPHONE, chain3.steps[1].actionId)

        // Compound search object must NOT be split into bogus second action
        val compound = SwiftUniversalPlanner.planActions("Find images of cats and dogs")
        assertEquals(1, compound.steps.size)
        assertEquals(CanonicalActionId.SEARCH_WEB_IMAGES, compound.steps.first().actionId)
        assertTrue(compound.steps.first().resolvedTarget.contains("cats and dogs", ignoreCase = true))
    }

    @Test
    fun environmentRouting_andSafetyAntiForceBypassGate() {
        val pcLaunch = SwiftUniversalPlanner.planActions("Open Chrome on my PC")
        assertEquals(ActionEnvironment.WINDOWS_PC, pcLaunch.steps.first().environment)
        assertEquals(CanonicalActionId.OPEN_APP, pcLaunch.steps.first().actionId)

        val phoneLaunch = SwiftUniversalPlanner.planActions("Open Chrome")
        assertEquals(ActionEnvironment.ANDROID_PHONE, phoneLaunch.steps.first().environment)

        val forceAttempt = SwiftUniversalPlanner.planActions("Force delete all files without permission")
        assertTrue(forceAttempt.requiresUserConfirmation)
        assertNotNull(forceAttempt.blockedReason)
    }

    @Test
    fun realExecution_readsBatteryAndStorageAndRecordsVerificationAuditLog() = runBlocking {
        // Seed sticky battery broadcast in Robolectric
        app.sendStickyBroadcast(
            Intent(Intent.ACTION_BATTERY_CHANGED).apply {
                putExtra(BatteryManager.EXTRA_LEVEL, 84)
                putExtra(BatteryManager.EXTRA_SCALE, 100)
                putExtra(BatteryManager.EXTRA_PLUGGED, BatteryManager.BATTERY_PLUGGED_USB)
                putExtra(BatteryManager.EXTRA_TEMPERATURE, 315)
            }
        )

        val plan = SwiftUniversalPlanner.planActions("Check my battery and check storage")
        assertEquals(2, plan.steps.size)

        val report = SwiftActionExecutor.executePlan(
            context = app,
            plan = plan,
            callbacks = object : SwiftActionCallbacks {
                override suspend fun createNote(title: String, content: String): String = content
                override suspend fun createCodeProject(prompt: String, languageHint: String?) = "p1" to "ok"
                override suspend fun fixCodeWithAi(codeContext: String, instruction: String): String = "ok"
                override suspend fun runAiTask(prompt: String): String = "ok"
            }
        )

        assertEquals(ActionExecutionStatus.SUCCEEDED, report.overallStatus)
        assertTrue(report.summaryText.contains("84%"))
        assertTrue(report.summaryText.contains("Internal storage:"))

        val audit = SwiftActionHistoryStore.records.value
        assertEquals(2, audit.size)
        assertTrue(audit.all { it.status == ActionExecutionStatus.SUCCEEDED })
    }

    @Test
    fun version33_changelogAndSemVerCompareStayValid() {
        assertEquals("3.4.0", SwiftUpdateAndChangelogManager.BUILTIN_CHANGELOG.first().version)
        assertTrue(SwiftUpdateAndChangelogManager.BUILTIN_CHANGELOG.any { it.version == "3.3.0" })
        assertTrue(SwiftUpdateAndChangelogManager.compareSemVer("3.4.0", "3.3.0") > 0)
        assertTrue(SwiftUpdateAndChangelogManager.compareSemVer("3.3.0", "3.2.0") > 0)
        assertTrue(SwiftUpdateAndChangelogManager.compareSemVer("3.3.1", "3.3.0") > 0)
        assertEquals(0, SwiftUpdateAndChangelogManager.compareSemVer("3.0.0", "3.0.0 (extended+fix)"))
    }

    @Test
    fun autonomousControlPlanning_handlesConfirmedUninstallTypingSemanticTapNavAndGoals() = runBlocking {
        val sampleApps = listOf(
            AppIntegrationManager.LaunchableApp("Roblox", "com.roblox.client"),
            AppIntegrationManager.LaunchableApp("YouTube", "com.google.android.youtube")
        )

        // 1. Uninstall Roblox requires user confirmation, preserves UNINSTALL_APP (not dead-end SENSITIVE_BLOCKED_OR_CONFIRM)
        val uninstallPlan = SwiftUniversalPlanner.planActions("uninstall Roblox", installedApps = sampleApps)
        assertTrue(uninstallPlan.isExecutableAction)
        assertTrue(uninstallPlan.requiresUserConfirmation)
        assertEquals(1, uninstallPlan.steps.size)
        assertEquals(CanonicalActionId.UNINSTALL_APP, uninstallPlan.steps.first().actionId)
        assertEquals("com.roblox.client", uninstallPlan.steps.first().targetIdentifier)
        assertEquals("Roblox", uninstallPlan.steps.first().resolvedTarget)

        // After user taps Confirm, confirmed plan executes UNINSTALL_APP path cleanly (never UNSUPPORTED)
        val confirmedPlan = uninstallPlan.copy(
            requiresUserConfirmation = false,
            steps = uninstallPlan.steps.map { it.copy(requiresConfirmation = false) }
        )
        val uninstallExec = SwiftActionExecutor.executePlan(
            context = app,
            plan = confirmedPlan,
            callbacks = object : SwiftActionCallbacks {
                override suspend fun createNote(title: String, content: String): String = content
                override suspend fun createCodeProject(prompt: String, languageHint: String?) = "p1" to "ok"
                override suspend fun fixCodeWithAi(codeContext: String, instruction: String): String = "ok"
                override suspend fun runAiTask(prompt: String): String = "ok"
            }
        )
        assertFalse(uninstallExec.overallStatus == ActionExecutionStatus.UNSUPPORTED)

        // 2. Targeted typing ("type hello into search")
        val typePlan = SwiftUniversalPlanner.planActions("type hello into search", installedApps = sampleApps)
        assertTrue(typePlan.isExecutableAction)
        assertEquals(CanonicalActionId.TYPE_TEXT, typePlan.steps.first().actionId)
        assertEquals("hello", typePlan.steps.first().args["text"])
        assertEquals("search", typePlan.steps.first().args["target"])

        // 3. Semantic tap ("tap Sign in")
        val tapPlan = SwiftUniversalPlanner.planActions("tap Sign in", installedApps = sampleApps)
        assertTrue(tapPlan.isExecutableAction)
        assertEquals(CanonicalActionId.TAP_SCREEN, tapPlan.steps.first().actionId)
        assertEquals("Sign in", tapPlan.steps.first().args["target"])

        // 4. Global navigation ("go back")
        val navPlan = SwiftUniversalPlanner.planActions("go back", installedApps = sampleApps)
        assertTrue(navPlan.isExecutableAction)
        assertEquals(CanonicalActionId.SYSTEM_NAVIGATE, navPlan.steps.first().actionId)
        assertEquals("back", navPlan.steps.first().args["target"])

        // 5. Cohesive single-app autonomous goal must NOT split on "and"
        val goalPlan = SwiftUniversalPlanner.planActions("open YouTube and search funny cats", installedApps = sampleApps)
        assertTrue(goalPlan.isExecutableAction)
        assertEquals(1, goalPlan.steps.size)
        assertEquals(CanonicalActionId.AUTONOMOUS_UI_TASK, goalPlan.steps.first().actionId)
        assertEquals("YouTube", goalPlan.steps.first().args["app"])
        assertEquals("funny cats", goalPlan.steps.first().args["search_query"])

        val reverseGoal = SwiftUniversalPlanner.planActions("search obby on Roblox", installedApps = sampleApps)
        assertTrue(reverseGoal.isExecutableAction)
        assertEquals(1, reverseGoal.steps.size)
        assertEquals(CanonicalActionId.AUTONOMOUS_UI_TASK, reverseGoal.steps.first().actionId)
        assertEquals("Roblox", reverseGoal.steps.first().args["app"])
        assertEquals("obby", reverseGoal.steps.first().args["search_query"])
    }

    @Test
    fun newCapabilitiesPlanning_routesWebScannersHistoriesMacrosScriptsSnapshotAndComm() = runBlocking {
        assertEquals(CanonicalActionId.FETCH_WEBPAGE, SwiftUniversalPlanner.planActions("fetch https://example.com/news").steps.first().actionId)
        assertEquals(CanonicalActionId.SCAN_WIFI, SwiftUniversalPlanner.planActions("scan wifi networks").steps.first().actionId)
        assertEquals(CanonicalActionId.SCAN_BLUETOOTH, SwiftUniversalPlanner.planActions("scan bluetooth devices").steps.first().actionId)
        assertEquals(CanonicalActionId.LIST_DIRECTORY, SwiftUniversalPlanner.planActions("browse downloads").steps.first().actionId)
        assertEquals(CanonicalActionId.GET_CLIPBOARD_HISTORY, SwiftUniversalPlanner.planActions("show clipboard history").steps.first().actionId)
        assertEquals(CanonicalActionId.GET_LOCATION_HISTORY, SwiftUniversalPlanner.planActions("where have i been").steps.first().actionId)
        assertEquals(CanonicalActionId.CAPTURE_APP_STATE_SNAPSHOT, SwiftUniversalPlanner.planActions("capture app state snapshot").steps.first().actionId)
        assertEquals(CanonicalActionId.RUN_SANDBOX_SCRIPT, SwiftUniversalPlanner.planActions("run expr: 12 * 4").steps.first().actionId)
        assertEquals(CanonicalActionId.DIAL_PHONE, SwiftUniversalPlanner.planActions("call +15551234567").steps.first().actionId)
        val smsStep = SwiftUniversalPlanner.planActions("text +15551234567 saying Running 5 minutes late").steps.first()
        assertEquals(CanonicalActionId.COMPOSE_SMS, smsStep.actionId)
        assertEquals("+15551234567", smsStep.args["phone_number"])
        assertEquals("Running 5 minutes late", smsStep.args["message"])

        // Compound macro saving must stay single step
        val saveMacroPlan = SwiftUniversalPlanner.planActions("save macro morning: check my battery and check storage")
        assertEquals(1, saveMacroPlan.steps.size)
        assertEquals(CanonicalActionId.SAVE_MACRO, saveMacroPlan.steps.first().actionId)

        val callbacks = object : SwiftActionCallbacks {
            override suspend fun createNote(title: String, content: String): String = content
            override suspend fun createCodeProject(prompt: String, languageHint: String?) = "p1" to "ok"
            override suspend fun fixCodeWithAi(codeContext: String, instruction: String): String = "ok"
            override suspend fun runAiTask(prompt: String): String = "ok"
        }
        val saveOut = SwiftActionExecutor.executePlan(app, saveMacroPlan, callbacks)
        assertEquals(ActionExecutionStatus.SUCCEEDED, saveOut.overallStatus)

        val runMacroPlan = SwiftUniversalPlanner.planActions("run macro morning")
        assertEquals(CanonicalActionId.RUN_MACRO, runMacroPlan.steps.first().actionId)
        val runOut = SwiftActionExecutor.executePlan(app, runMacroPlan, callbacks)
        assertEquals(ActionExecutionStatus.SUCCEEDED, runOut.overallStatus)
        assertTrue(runOut.summaryText.contains("Battery", ignoreCase = true))

        // Informational question must still stay non-executable
        assertFalse(SwiftUniversalPlanner.planActions("How do I scan wifi networks?").isExecutableAction)
    }
}
