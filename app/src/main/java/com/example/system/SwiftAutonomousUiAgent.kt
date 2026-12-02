package com.example.system

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.example.data.ai.ActionExecutionStatus
import com.example.data.ai.SwiftSemanticDictionary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

data class AutonomousUiOutcome(
    val status: ActionExecutionStatus,
    val message: String,
    val pendingConsentKind: String? = null,
    val pendingConsentDetail: String? = null
)

/**
 * Autonomous On-Device UI Execution Agent built over [SwiftAccessibilityService] & [AppIntegrationManager].
 *
 * Supports:
 * 1. Confirmed Autonomous App Uninstallation (launches ACTION_DELETE / App Info, automatically locates & clicks
 *    system Uninstall/OK confirmation buttons via AccessibilityService, and verifies PackageManager removal).
 * 2. Deterministic Human-Like UI Primitives (semantic tap-by-text, field-targeted typing with paste fallback
 *    & submit, scroll-and-find, open-app + search/type flows, global Back/Home/Recents).
 * 3. Multi-Step AI Observe -> Think -> Act Loop reading live [SwiftAccessibilityService.formatTreeForAgent]
 *    and executing real Accessibility interactions up to 10 steps until the user's goal finishes.
 */
object SwiftAutonomousUiAgent {

    private val CONFIRM_UNINSTALL_WORDS = listOf("uninstall", "ok", "delete", "remove", "confirm", "yes")
    private val FORBIDDEN_CANCEL_WORDS = setOf("cancel", "no", "keep", "back", "deny", "don't allow")

    suspend fun uninstallAppAutonomously(
        context: Context,
        packageName: String?,
        displayName: String
    ): AutonomousUiOutcome {
        val resolvedApp = resolveTargetPackage(context, packageName, displayName)
            ?: return AutonomousUiOutcome(
                status = ActionExecutionStatus.FAILED,
                message = "\"${displayName.ifBlank { "That app" }}\" is not installed on this device."
            )

        val pkg = resolvedApp.packageName
        val label = resolvedApp.name
        if (pkg == context.packageName) {
            return AutonomousUiOutcome(
                status = ActionExecutionStatus.UNSUPPORTED,
                message = "SWIFT cannot uninstall itself while running this action."
            )
        }

        val svc = SwiftAccessibilityService.activeService()
        val launchedDelete = withContext(Dispatchers.Main) {
            try {
                val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            } catch (_: Throwable) {
                try {
                    val infoIntent = Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", pkg, null)
                    ).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(infoIntent)
                    true
                } catch (_: Throwable) {
                    false
                }
            }
        }

        if (!launchedDelete) {
            return AutonomousUiOutcome(
                status = ActionExecutionStatus.FAILED,
                message = "Could not open Android's uninstall screen for $label ($pkg)."
            )
        }

        if (svc == null) {
            return AutonomousUiOutcome(
                status = ActionExecutionStatus.PERMISSION_REQUIRED,
                message = "Opened Android's uninstall prompt for $label ($pkg). Enable SWIFT Accessibility Control in Android Settings -> Accessibility -> SWIFT so SWIFT can tap Uninstall/OK automatically next time.",
                pendingConsentKind = "SPECIAL_SETTING",
                pendingConsentDetail = "accessibility"
            )
        }

        // Wait for the PackageInstaller / App Info screen and auto-confirm Uninstall -> OK
        var clicksPerformed = 0
        val dialogHit = svc.waitForAnyNodeText(
            candidates = listOf("uninstall", "ok", "delete", "do you want to uninstall"),
            forbiddenExact = FORBIDDEN_CANCEL_WORDS,
            timeoutMs = 4500L
        )

        if (dialogHit != null) {
            for (round in 1..2) {
                if (!AppIntegrationManager.isPackageInstalled(context, pkg)) break
                val clicked = tryClickConfirmButton(svc)
                if (clicked) {
                    clicksPerformed++
                    delay(850)
                } else {
                    break
                }
            }
        }

        // Wait briefly for PackageManager to finalize removal
        val waitDeadline = System.currentTimeMillis() + 4500L
        while (System.currentTimeMillis() <= waitDeadline) {
            if (!AppIntegrationManager.isPackageInstalled(context, pkg)) {
                return AutonomousUiOutcome(
                    status = ActionExecutionStatus.SUCCEEDED,
                    message = "Uninstalled $label ($pkg) autonomously."
                )
            }
            delay(300)
        }

        return if (!AppIntegrationManager.isPackageInstalled(context, pkg)) {
            AutonomousUiOutcome(
                status = ActionExecutionStatus.SUCCEEDED,
                message = "Uninstalled $label ($pkg) autonomously."
            )
        } else if (clicksPerformed > 0) {
            AutonomousUiOutcome(
                status = ActionExecutionStatus.PARTIAL,
                message = "Triggered Android uninstall confirmation for $label ($pkg), but Android has not removed the package yet (${svc.readVisibleScreenSummary(8)})."
            )
        } else {
            AutonomousUiOutcome(
                status = ActionExecutionStatus.PARTIAL,
                message = "Opened uninstall screen for $label ($pkg), but Android did not expose a clickable OK/Uninstall button to Accessibility (${svc.readVisibleScreenSummary(8)})."
            )
        }
    }

    suspend fun executeAutonomousGoal(
        context: Context,
        rawGoal: String,
        args: Map<String, String> = emptyMap(),
        aiDecideStep: (suspend (String) -> String)? = null
    ): AutonomousUiOutcome {
        val svc = SwiftAccessibilityService.activeService()
            ?: return AutonomousUiOutcome(
                status = ActionExecutionStatus.PERMISSION_REQUIRED,
                message = "Enable SWIFT Accessibility Control in Android Settings -> Accessibility -> SWIFT so SWIFT can tap, type, scroll, and operate apps autonomously.",
                pendingConsentKind = "SPECIAL_SETTING",
                pendingConsentDetail = "accessibility"
            )

        val goal = rawGoal.trim()
        val lower = goal.lowercase(Locale.ROOT)

        // Fast-path 1: Explicit semantic tap ("tap ...", "click ...", "press ...")
        val explicitTarget = args["target"]?.trim().orEmpty()
        val explicitText = args["text"]?.trim().orEmpty()
        val explicitApp = args["app"]?.trim().orEmpty()

        // Fast-path 2: Open App + Search Query ("open youtube and search ...", "search obby on roblox")
        val searchQuery = args["search_query"]?.trim().orEmpty()
        if (searchQuery.isNotBlank() && explicitApp.isNotBlank()) {
            return runOpenAndSearch(context, svc, explicitApp, searchQuery)
        }

        extractOpenAndSearchPair(goal)?.let { (appName, query) ->
            return runOpenAndSearch(context, svc, appName, query)
        }

        // Fast-path 3: Type text into target or focused field
        if (explicitText.isNotBlank() && (lower.startsWith("type ") || lower.startsWith("enter ") || lower.startsWith("write "))) {
            val pressEnter = args["submit"]?.toBooleanStrictOrNull() ?: true
            val ok = svc.typeIntoField(explicitTarget.ifBlank { null }, explicitText, pressEnter = pressEnter)
            return if (ok) {
                AutonomousUiOutcome(
                    status = ActionExecutionStatus.SUCCEEDED,
                    message = "Typed \"$explicitText\"${if (explicitTarget.isNotBlank()) " into $explicitTarget" else ""}."
                )
            } else {
                AutonomousUiOutcome(
                    status = ActionExecutionStatus.FAILED,
                    message = "Could not find an editable input field on screen right now."
                )
            }
        }

        // Fast-path 4: Click/Tap named UI element (with scroll fallback)
        if (explicitTarget.isNotBlank() && (lower.contains("tap") || lower.contains("click") || lower.contains("press") || lower.contains("select"))) {
            val ok = svc.scrollAndFindAndClick(explicitTarget, direction = "down", maxSwipes = 3)
            return if (ok) {
                AutonomousUiOutcome(
                    status = ActionExecutionStatus.SUCCEEDED,
                    message = "Tapped \"$explicitTarget\" on screen."
                )
            } else {
                AutonomousUiOutcome(
                    status = ActionExecutionStatus.FAILED,
                    message = "Could not locate clickable element \"$explicitTarget\" (${svc.readVisibleScreenSummary(8)})."
                )
            }
        }

        // Fast-path 5: Multi-step AI Observe -> Think -> Act loop
        if (aiDecideStep == null) {
            return AutonomousUiOutcome(
                status = ActionExecutionStatus.FAILED,
                message = "Accessibility Control is active (${svc.readVisibleScreenSummary(6)}), but an AI planner callback is required for open-ended multi-step navigation."
            )
        }

        return runAiUiLoop(context, svc, goal, aiDecideStep)
    }

    private suspend fun runOpenAndSearch(
        context: Context,
        svc: SwiftAccessibilityService,
        appName: String,
        query: String
    ): AutonomousUiOutcome {
        val launch = withContext(Dispatchers.Main) {
            AppIntegrationManager.launchAppByName(context, appName)
        }
        if (!launch.success) {
            return AutonomousUiOutcome(ActionExecutionStatus.FAILED, launch.message)
        }
        delay(1400)
        // Click Search icon/bar if editable box is not immediately focused
        svc.clickNodeByText("Search", exact = false)
        delay(550)
        val typed = svc.typeIntoField(targetHint = "search", text = query, pressEnter = true)
        return if (typed) {
            AutonomousUiOutcome(
                status = ActionExecutionStatus.SUCCEEDED,
                message = "Opened ${launch.appName} and searched for \"$query\" autonomously."
            )
        } else {
            AutonomousUiOutcome(
                status = ActionExecutionStatus.PARTIAL,
                message = "Opened ${launch.appName}, but the app did not expose an editable search field to Accessibility (${svc.readVisibleScreenSummary(6)})."
            )
        }
    }

    private suspend fun runAiUiLoop(
        context: Context,
        svc: SwiftAccessibilityService,
        goal: String,
        aiDecideStep: suspend (String) -> String
    ): AutonomousUiOutcome {
        val history = mutableListOf<String>()
        var lastActionSignature = ""
        var repeatedCount = 0

        for (stepIdx in 1..10) {
            val tree = svc.formatTreeForAgent(maxNodes = 55)
            val prompt = buildString {
                appendLine("You are SWIFT's on-device Android Accessibility UI agent.")
                appendLine("User Goal: $goal")
                appendLine("Step $stepIdx of 10.")
                if (history.isNotEmpty()) {
                    appendLine("Actions taken so far:")
                    history.takeLast(5).forEach { appendLine("- $it") }
                }
                appendLine()
                appendLine("Current Screen UI Tree:")
                appendLine(tree)
                appendLine()
                appendLine("Respond ONLY with strict JSON for ONE atomic next action:")
                appendLine("""{"done": false, "summary": "brief note", "action": "click_node|click_text|tap_xy|type_text|scroll|back|home|recents|open_app|wait", "node_index": 0, "target": "label or package", "text": "input text", "submit": true, "direction": "down", "x": 540, "y": 960}""")
                appendLine("""If the user's goal is already achieved on screen, respond with {"done": true, "summary": "what was accomplished", "action": "done"}.""")
            }

            val rawReply = runCatching { aiDecideStep(prompt) }.getOrElse { err ->
                return AutonomousUiOutcome(
                    status = ActionExecutionStatus.FAILED,
                    message = "Autonomous UI step failed querying AI: ${err.message}"
                )
            }

            val json = parseFirstJsonObject(rawReply)
                ?: return AutonomousUiOutcome(
                    status = ActionExecutionStatus.FAILED,
                    message = "Could not parse autonomous UI decision at step $stepIdx: ${rawReply.take(160)}"
                )

            val isDone = json.optBoolean("done", false)
            val summary = json.optString("summary", "").trim()
            val action = json.optString("action", "").trim().lowercase(Locale.ROOT)
            val target = json.optString("target", "").trim()
            val text = json.optString("text", "")
            val nodeIdx = if (json.has("node_index") && !json.isNull("node_index")) json.optInt("node_index", -1) else -1

            if (isDone || action == "done") {
                return AutonomousUiOutcome(
                    status = ActionExecutionStatus.SUCCEEDED,
                    message = summary.ifBlank { "Completed \"$goal\" autonomously in $stepIdx step(s)." }
                )
            }

            val signature = "$action|$nodeIdx|$target|$text"
            if (signature == lastActionSignature) {
                repeatedCount++
                if (repeatedCount >= 2) {
                    return AutonomousUiOutcome(
                        status = ActionExecutionStatus.PARTIAL,
                        message = "Stopped autonomous loop to avoid repeating '$action' on $target. Screen: ${svc.readVisibleScreenSummary(6)}"
                    )
                }
            } else {
                lastActionSignature = signature
                repeatedCount = 0
            }

            val ok = when (action) {
                "click_node" -> if (nodeIdx >= 0) svc.clickNodeByIndex(nodeIdx) else svc.clickNodeByText(target)
                "click_text" -> svc.clickNodeByText(target)
                "tap_xy" -> {
                    val x = json.optDouble("x", 540.0).toFloat()
                    val y = json.optDouble("y", 960.0).toFloat()
                    svc.tapAt(x, y)
                }
                "type_text" -> {
                    val submit = json.optBoolean("submit", true)
                    svc.typeIntoField(target.ifBlank { null }, text, pressEnter = submit)
                }
                "scroll" -> svc.scroll(json.optString("direction", "down"))
                "back" -> svc.performSystemNavigation("back")
                "home" -> svc.performSystemNavigation("home")
                "recents" -> svc.performSystemNavigation("recents")
                "open_app" -> withContext(Dispatchers.Main) {
                    AppIntegrationManager.launchAppByName(context, target).success
                }
                "wait" -> true
                else -> false
            }

            history.add("Step $stepIdx [$action $target $text] -> ${if (ok) "OK" else "FAILED"}")
            delay(if (action == "open_app") 1300L else 700L)
        }

        return AutonomousUiOutcome(
            status = ActionExecutionStatus.PARTIAL,
            message = "Ran 10 autonomous steps for \"$goal\". Latest screen: ${svc.readVisibleScreenSummary(6)}"
        )
    }

    private fun tryClickConfirmButton(svc: SwiftAccessibilityService): Boolean {
        for (word in CONFIRM_UNINSTALL_WORDS) {
            if (svc.clickNodeByText(word, exact = true, excludeExact = FORBIDDEN_CANCEL_WORDS)) {
                return true
            }
        }
        for (word in listOf("uninstall", "ok", "delete", "confirm")) {
            if (svc.clickNodeByText(word, exact = false, excludeExact = FORBIDDEN_CANCEL_WORDS)) {
                return true
            }
        }
        return false
    }

    private fun resolveTargetPackage(
        context: Context,
        explicitPkg: String?,
        displayName: String
    ): AppIntegrationManager.LaunchableApp? {
        val apps = AppIntegrationManager.getAllInstalledLaunchableApps(context)
        if (!explicitPkg.isNullOrBlank()) {
            val byPkg = apps.firstOrNull { it.packageName.equals(explicitPkg, ignoreCase = true) }
            if (byPkg != null) return byPkg
            if (explicitPkg.contains(".") && AppIntegrationManager.isPackageInstalled(context, explicitPkg)) {
                return AppIntegrationManager.LaunchableApp(displayName.ifBlank { explicitPkg }, explicitPkg)
            }
        }
        val clean = SwiftSemanticDictionary.normalizeAppQuery(displayName)
        if (clean.isBlank()) return null
        return apps.firstOrNull { it.name.equals(clean, ignoreCase = true) }
            ?: apps.firstOrNull { it.name.contains(clean, ignoreCase = true) }
            ?: apps.firstOrNull { it.packageName.contains(clean, ignoreCase = true) }
    }

    private fun extractOpenAndSearchPair(goal: String): Pair<String, String>? {
        val r1 = Regex(
            "(?:open|launch|go to)\\s+([\\w .]+?)\\s+(?:and|then)\\s+(?:search|look up|find)\\s+(?:for\\s+)?(.+)",
            RegexOption.IGNORE_CASE
        )
        r1.find(goal)?.let { m ->
            val app = m.groupValues[1].trim()
            val q = m.groupValues[2].trim()
            if (app.isNotBlank() && q.isNotBlank()) return app to q
        }
        val r2 = Regex(
            "(?:search|look up)\\s+(?:for\\s+)?(.+?)\\s+(?:on|in)\\s+(youtube|roblox|spotify|chrome|tiktok|instagram|whatsapp|settings|play store|maps)\\b",
            RegexOption.IGNORE_CASE
        )
        r2.find(goal)?.let { m ->
            val q = m.groupValues[1].trim()
            val app = m.groupValues[2].trim()
            if (app.isNotBlank() && q.isNotBlank()) return app to q
        }
        return null
    }

    private fun parseFirstJsonObject(raw: String): JSONObject? {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            JSONObject(cleaned.substring(start, end + 1))
        } catch (_: Throwable) {
            null
        }
    }
}
