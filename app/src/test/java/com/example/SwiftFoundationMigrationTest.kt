package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.foundation.GrantLifetime
import com.example.core.foundation.HoldSurface
import com.example.core.foundation.HubActionRequest
import com.example.core.foundation.SentinelDecision
import com.example.core.foundation.SentinelRiskLevel
import com.example.core.foundation.SwiftContextFitter
import com.example.core.foundation.SwiftFoundationFences
import com.example.core.foundation.SwiftHoldCoordinator
import com.example.core.foundation.SwiftHubProtocol
import com.example.core.foundation.SwiftSentinelGate
import com.example.data.memory.SwiftMemoryManager
import com.example.system.SwiftUpdateAndChangelogManager
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SwiftFoundationMigrationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        SwiftSentinelGate.init(context)
        SwiftSentinelGate.revokeAllGrants()
        SwiftHoldCoordinator.releaseAllForThread("test_thread")
    }

    @Test
    fun `sentinel gate classifies critical risk enforces scoped grants and redacts secrets`() {
        val initial = SwiftSentinelGate.evaluate("uninstall_app", "com.roblox.client", "conv_1")
        assertEquals(SentinelRiskLevel.CRITICAL, initial.risk)
        assertEquals(SentinelDecision.NEED_APPROVAL, initial.decision)

        val grant = SwiftSentinelGate.grantCapability(
            toolId = "uninstall_app",
            target = "com.roblox.client",
            conversationId = "conv_1",
            lifetime = GrantLifetime.ONCE
        )
        val allowed = SwiftSentinelGate.evaluate("uninstall_app", "com.roblox.client", "conv_1")
        assertEquals(SentinelDecision.ALLOW, allowed.decision)
        assertNotNull(allowed.matchedGrant)

        SwiftSentinelGate.consumeGrantIfOnce(grant)
        val afterConsume = SwiftSentinelGate.evaluate("uninstall_app", "com.roblox.client", "conv_1")
        assertEquals(SentinelDecision.NEED_APPROVAL, afterConsume.decision)

        val (redacted, hits) = SwiftSentinelGate.redactSecrets(
            "Using key AIzaSyDTestSecretKey12345678901234567890 and Bearer tok_abc123"
        )
        assertEquals(2, hits)
        assertFalse(redacted.contains("AIzaSyDTestSecretKey"))
        assertTrue(redacted.contains("[REDACTED_SECRET]"))

        val entry = SwiftSentinelGate.recordAudit(
            toolId = "uninstall_app",
            target = "com.roblox.client",
            risk = SentinelRiskLevel.CRITICAL,
            decision = SentinelDecision.ALLOW,
            rawOutcome = "Done with sk-live1234567890abcdefghij"
        )
        assertEquals(1, entry.redactedSecretCount)
        assertFalse(entry.outcome.contains("sk-live1234567890"))
    }

    @Test
    fun `hold coordinator pauses and resumes automation cleanly`() = runBlocking {
        val hold = SwiftHoldCoordinator.startUserTakeover("test_thread", HoldSurface.DESKTOP)
        assertTrue(SwiftHoldCoordinator.isHeld("test_thread", HoldSurface.DESKTOP))

        val waiter = async {
            SwiftHoldCoordinator.awaitHoldRelease("test_thread", HoldSurface.DESKTOP, timeoutMs = 2_000L)
        }
        delay(60L)
        val released = SwiftHoldCoordinator.releaseHold(hold.id)
        assertNotNull(released)
        assertTrue(waiter.await())
        assertFalse(SwiftHoldCoordinator.isHeld("test_thread", HoldSurface.DESKTOP))
    }

    @Test
    fun `fences strip partial streaming tags and extract structured directives`() {
        val raw = buildString {
            appendLine("Got it — handing off to your PC now.")
            appendLine("```swift-memory")
            appendLine("""{"key":"theme","value":"dark_glass","category":"PREFERENCE"}""")
            appendLine("```")
            appendLine("```swift-hold")
            appendLine("""{"surface":"browser","reason":"Finish 2FA check"}""")
            appendLine("```")
            appendLine("```swift-handoff")
            appendLine("""{"target":"Windows PC","task":"open_app Chrome"}""")
            appendLine("```")
        }
        val parsed = SwiftFoundationFences.extractAndStrip(raw)
        assertEquals("Got it — handing off to your PC now.", parsed.visibleText)
        assertEquals(1, parsed.memoryDirectives.size)
        assertEquals("theme", parsed.memoryDirectives.first().key)
        assertEquals(1, parsed.holdDirectives.size)
        assertEquals(HoldSurface.BROWSER, parsed.holdDirectives.first().surface)
        assertEquals(1, parsed.handoffDirectives.size)
        assertEquals("Windows PC", parsed.handoffDirectives.first().targetDevice)

        val partial = "One moment...\n```swift-memory\n{\"key\": \"half"
        assertEquals("One moment...", SwiftFoundationFences.stripPartialOrCompleteFences(partial))
    }

    @Test
    fun `context fitter compacts long histories and retains recent turns`() {
        val turns = (1..10).map { "User query $it" to "Assistant reply $it" }
        val compacted = SwiftContextFitter.compactHistoryTurns(turns, maxHistoryChars = 2_500, keepRecentTurns = 4)
        assertTrue(compacted.contains("[Earlier conversation summary:"))
        assertTrue(compacted.contains("User query 10"))
        assertTrue(SwiftContextFitter.estimateTokens(compacted) > 0)
    }

    @Test
    fun `hub protocol builds valid relay frames and handoff approvals`() {
        val hello = SwiftHubProtocol.buildHelloFrame(
            deviceId = "pixel_1",
            deviceName = "Pixel 9",
            osVersion = "15",
            appVersion = "3.4.0",
            actions = listOf("open_app", "tap_screen"),
            authKey = "sw_tok_demo"
        )
        assertEquals("hello", hello.getString("type"))
        assertEquals("phone", hello.getJSONObject("device").getString("kind"))

        val call = SwiftHubProtocol.buildCallFrame(
            targetDeviceId = "desktop",
            action = "desktop_screenshot",
            args = JSONObject().put("arg", "full")
        )
        assertEquals("call", call.getString("type"))
        assertEquals("desktop_screenshot", call.getString("action"))

        val okRes = SwiftHubProtocol.buildResultFrame("c_1", true, "Captured")
        assertTrue(okRes.getBoolean("ok"))

        SwiftHubProtocol.enqueueHandoffApproval(
            HubActionRequest(
                id = "ha_test1",
                fromDeviceId = "win_1",
                fromDeviceName = "Workstation",
                targetDeviceId = "local",
                action = "uninstall_app",
                arg = "com.example.demo"
            )
        )
        assertTrue(SwiftHubProtocol.pendingHandoffs.value.any { it.id == "ha_test1" })
        SwiftHubProtocol.resolveHandoffApproval("ha_test1", approved = false)
        assertFalse(SwiftHubProtocol.pendingHandoffs.value.any { it.id == "ha_test1" })
    }

    @Test
    fun `memory manager supports bigram recall undo and json export import`() {
        val mgr = SwiftMemoryManager(context)
        mgr.bindToUser("unit_test_foundation")
        mgr.clearAll()

        mgr.remember("ide", "Android Studio", "PREFERENCE")
        mgr.remember("city_jp", "東京スカイツリー", "HABIT")
        assertTrue(mgr.canUndo.value)

        val tokens = SwiftMemoryManager.tokenizeWithBigrams("東京スカイツリー")
        assertTrue(tokens.contains("東京"))

        val ranked = mgr.recallRanked("東京")
        assertTrue(ranked.isNotEmpty())
        assertEquals("city_jp", ranked.first().key)

        val json = mgr.exportMemoriesJson()
        assertTrue(json.contains("SWIFT"))
        assertNotNull(mgr.undoLastChange())
        assertEquals(1, mgr.memories.value.size)

        val imported = mgr.importMemoriesJson(json)
        assertEquals(2, imported)
        assertEquals(2, mgr.memories.value.size)
    }

    @Test
    fun `version and changelog reflect swift 3_4_0 migration`() {
        assertEquals("3.4.0", BuildConfig.VERSION_NAME)
        val latest = SwiftUpdateAndChangelogManager.BUILTIN_CHANGELOG.first()
        assertEquals("3.4.0", latest.version)
        assertTrue(latest.title.contains("nanoMuse"))
    }
}
