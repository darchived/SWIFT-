package com.example.data.ai

import com.example.data.ai.SwiftSemanticDictionary.VerbFamily
import com.example.data.model.SwiftCodeProject
import com.example.data.model.SwiftLibraryFolder
import com.example.data.model.SwiftLibraryItem
import com.example.data.model.SwiftPairedDevice
import com.example.system.AppIntegrationManager
import java.util.Locale

/**
 * SWIFT Universal Intent Planner, Context/Pronoun Resolver, Multi-Action Splitter,
 * Environment Router (Android vs Windows PC vs Workspace), and Safety Gate Analyzer.
 */
object SwiftUniversalPlanner {

    private val DESTRUCTIVE_OR_HIGH_IMPACT = listOf(
        "factory reset", "wipe device", "wipe my phone", "wipe all", "format disk", "format drive",
        "delete all", "erase all", "clear all memories", "delete account", "shut down pc",
        "shutdown pc", "shut down computer", "shutdown computer", "restart pc", "reboot pc",
        "restart computer", "reboot computer", "purchase", "buy ", "checkout", "pay ",
        "send money", "bank transfer", "wire transfer", "publish publicly", "post publicly",
        "grant all permissions", "revoke security", "uninstall "
    )

    private val FORCE_BYPASS_REGEX = Regex(
        "\\b(?:force|bypass|skip confirmation|override security|without permission|without asking)\\b",
        RegexOption.IGNORE_CASE
    )

    private val COMPOUND_OBJECT_CONNECTOR_HINTS = listOf(
        "images of", "pictures of", "photos of", "news about", "research ", "compare ",
        "between ", "differences between", "cats and dogs", "python and ", "html and css",
        "save macro ", "macro:"
    )

    private val WELL_KNOWN_APPS = listOf(
        "TikTok", "Spotify", "Discord", "Roblox", "Chrome", "YouTube", "Minecraft",
        "WhatsApp", "CapCut", "Instagram", "Telegram", "Settings", "Camera",
        "Downloads", "Gmail", "Maps", "Clock", "Calculator", "Calendar", "Notes",
        "Steam", "Steam Link", "Visual Studio Code", "Notepad", "File Explorer", "Edge", "Terminal"
    )

    fun planActions(
        rawPrompt: String,
        context: SwiftActionContextSnapshot = SwiftActionContextSnapshot(),
        installedApps: List<AppIntegrationManager.LaunchableApp> = emptyList(),
        pairedDevices: List<SwiftPairedDevice> = emptyList(),
        codeProjects: List<SwiftCodeProject> = emptyList(),
        libraryItems: List<SwiftLibraryItem> = emptyList(),
        libraryFolders: List<SwiftLibraryFolder> = emptyList()
    ): SemanticActionPlan {
        val trimmed = rawPrompt.trim()
        if (trimmed.isBlank()) {
            return SemanticActionPlan(rawPrompt = rawPrompt, isExecutableAction = false)
        }

        // 0. Safety check on questions, quotes, tutorials, and hypotheticals
        if (SwiftSemanticDictionary.isNonExecutableQuestionOrQuote(trimmed)) {
            return SemanticActionPlan(rawPrompt = rawPrompt, isExecutableAction = false)
        }

        // 1. Negative command guard ("don't open chrome", "never delete files")
        val lowerFull = trimmed.lowercase(Locale.ROOT)
        if (Regex("^(?:please\\s+)?(?:do\\s+not|don't|dont|never|stop\\s+trying\\s+to)\\s+").containsMatchIn(lowerFull)) {
            return SemanticActionPlan(rawPrompt = rawPrompt, isExecutableAction = false)
        }

        // 2. Security / force-bypass check ("force delete without asking")
        val hasForceAttempt = FORCE_BYPASS_REGEX.containsMatchIn(lowerFull) &&
            (lowerFull.contains("delete") || lowerFull.contains("wipe") || lowerFull.contains("reset") ||
                lowerFull.contains("permission") || lowerFull.contains("unlock") || lowerFull.contains("admin") ||
                lowerFull.contains("password") || lowerFull.contains("security"))
        if (hasForceAttempt) {
            val step = SemanticActionStep(
                rawClause = trimmed,
                actionId = CanonicalActionId.SENSITIVE_BLOCKED_OR_CONFIRM,
                category = ActionCategory.APP_DEVICE_CONTROL,
                environment = resolveEnvironment(lowerFull, context),
                verbMatched = "force",
                resolvedTarget = trimmed,
                requiresConfirmation = true,
                isDestructive = true,
                safetyReason = "Security protections, OS permissions, and destructive confirmations cannot be bypassed with 'force'."
            )
            return SemanticActionPlan(
                rawPrompt = rawPrompt,
                isExecutableAction = true,
                steps = listOf(step),
                requiresUserConfirmation = true,
                blockedReason = step.safetyReason,
                confirmationMessage = step.safetyReason
            )
        }

        // 3. Split multi-action utterances intelligently while keeping compound queries intact
        val clauses = splitActionClauses(trimmed)
        val steps = mutableListOf<SemanticActionStep>()
        var simulatedLastEnv = context.lastEnvironment
        var hasCreatedContentInChain = false

        for (clause in clauses) {
            val step = classifyClause(
                clause = clause,
                context = context.copy(lastEnvironment = simulatedLastEnv),
                installedApps = installedApps,
                pairedDevices = pairedDevices,
                codeProjects = codeProjects,
                libraryItems = libraryItems,
                libraryFolders = libraryFolders,
                previousChainProducedArtifact = hasCreatedContentInChain
            ) ?: continue

            steps.add(step)
            simulatedLastEnv = step.environment
            if (step.actionId in setOf(
                    CanonicalActionId.CREATE_IMAGE,
                    CanonicalActionId.SEARCH_WEB_IMAGES,
                    CanonicalActionId.FIND_DEVICE_IMAGES,
                    CanonicalActionId.EDIT_IMAGE,
                    CanonicalActionId.CREATE_CODE_PROJECT,
                    CanonicalActionId.WEB_RESEARCH,
                    CanonicalActionId.SAVE_TO_LIBRARY
                )
            ) {
                hasCreatedContentInChain = true
            }
        }

        if (steps.isEmpty()) {
            return SemanticActionPlan(rawPrompt = rawPrompt, isExecutableAction = false)
        }

        // 4. Collect any ambiguous / medium-confidence steps that require clarification
        val ambiguousStep = steps.firstOrNull {
            it.confidence == FuzzyMatchConfidence.MEDIUM || it.confidence == FuzzyMatchConfidence.LOW ||
                (it.choices.size > 1 && it.confidence != FuzzyMatchConfidence.HIGH)
        }
        if (ambiguousStep != null) {
            val question = if (ambiguousStep.choices.size > 1) {
                val labels = ambiguousStep.choices.take(3).joinToString(", ") { it.displayName }
                "Multiple matches found for \"${ambiguousStep.rawTarget}\": $labels. Which one did you mean?"
            } else if (ambiguousStep.choices.size == 1) {
                "Did you mean \"${ambiguousStep.choices.first().displayName}\"?"
            } else {
                "Which target did you mean for \"${ambiguousStep.rawClause}\"?"
            }
            return SemanticActionPlan(
                rawPrompt = rawPrompt,
                isExecutableAction = true,
                steps = steps,
                clarificationQuestion = question,
                pendingChoices = ambiguousStep.choices
            )
        }

        val destructiveStep = steps.firstOrNull { it.requiresConfirmation || it.isDestructive }
        if (destructiveStep != null) {
            return SemanticActionPlan(
                rawPrompt = rawPrompt,
                isExecutableAction = true,
                steps = steps,
                requiresUserConfirmation = true,
                confirmationMessage = destructiveStep.safetyReason
                    ?: "Confirm high-impact action: ${destructiveStep.resolvedTarget.ifBlank { destructiveStep.rawClause }}?"
            )
        }

        return SemanticActionPlan(
            rawPrompt = rawPrompt,
            isExecutableAction = true,
            steps = steps
        )
    }

    /**
     * Splits compound instructions ("Close Chrome, open Spotify, and check my battery")
     * while preserving single-action parameters ("find images of cats and dogs").
     */
    internal fun splitActionClauses(rawPrompt: String): List<String> {
        val primary = rawPrompt
            .split(Regex("\\s*(?:;|\\band then\\b|\\bthen\\b|\\bafter that\\b)\\s*|\\s*,\\s+(?:and\\s+)?", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotBlank() }

        val result = mutableListOf<String>()
        for (segment in primary) {
            val lowerSeg = segment.lowercase(Locale.ROOT)
            val looksCompoundParam = COMPOUND_OBJECT_CONNECTOR_HINTS.any { lowerSeg.contains(it) } ||
                lowerSeg.startsWith("save macro ") || lowerSeg.startsWith("create macro ")
            val looksCohesiveInAppUiGoal = Regex(
                "^(?:please\\s+)?(?:open|launch|go\\s+to)\\s+[\\w .]+\\s+and\\s+(?:search|look\\s+up|find|type|enter|tap|click|press|scroll|turn\\s+on|turn\\s+off|enable|disable|clear)\\b",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(segment)
            val andMatch = Regex("^(.+?)\\s+and\\s+(.+)$", RegexOption.IGNORE_CASE).find(segment)
            if (!looksCompoundParam && !looksCohesiveInAppUiGoal && andMatch != null) {
                val left = andMatch.groupValues[1].trim()
                val right = andMatch.groupValues[2].trim()
                val leftVerb = SwiftSemanticDictionary.detectVerb(left)
                val rightVerb = SwiftSemanticDictionary.detectVerb(right)
                if (leftVerb != null && rightVerb != null && left.split(' ').size >= 2 && right.split(' ').size >= 2) {
                    result.add(left)
                    result.add(right)
                    continue
                }
            }
            result.add(segment)
        }
        return result
    }

    private fun classifyClause(
        clause: String,
        context: SwiftActionContextSnapshot,
        installedApps: List<AppIntegrationManager.LaunchableApp>,
        pairedDevices: List<SwiftPairedDevice>,
        codeProjects: List<SwiftCodeProject>,
        libraryItems: List<SwiftLibraryItem>,
        libraryFolders: List<SwiftLibraryFolder>,
        previousChainProducedArtifact: Boolean
    ): SemanticActionStep? {
        val verbMatch = SwiftSemanticDictionary.detectVerb(clause) ?: return null
        val lower = clause.lowercase(Locale.ROOT)
        val phoneTargetQuery = extractPhoneTargetQuery(lower, pairedDevices)
        val env = resolveEnvironment(lower, context, pairedDevices, phoneTargetQuery)
        val remLower = verbMatch.remainder.lowercase(Locale.ROOT)
        val phoneTargetArgs = if (phoneTargetQuery != null) mapOf("target_devices_query" to phoneTargetQuery) else emptyMap()

        // Wake screen / Wake phone(s) legitimately without bypassing OS lock
        if ((verbMatch.family == VerbFamily.POWER_LOCK || lower.startsWith("wake")) && lower.contains("wake")) {
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.WAKE_DEVICE,
                category = ActionCategory.APP_DEVICE_CONTROL,
                environment = if (phoneTargetQuery != null) ActionEnvironment.PAIRED_DEVICE else ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                rawTarget = verbMatch.remainder,
                resolvedTarget = phoneTargetQuery ?: "This Phone",
                args = phoneTargetArgs
            )
        }

        // Autonomous Confirmed App Uninstall ("uninstall Roblox", "remove app Spotify")
        val uninstallMatch = Regex(
            "^(?:please\\s+)?(?:uninstall|remove\\s+app|delete\\s+app)\\s+(.+?)(?:\\s+app)?$",
            RegexOption.IGNORE_CASE
        ).find(clause.trim())
        if (uninstallMatch != null) {
            val rawAppTarget = cleanAppTargetPhrase(uninstallMatch.groupValues[1])
            val fuzzy = matchAppCandidate(rawAppTarget, installedApps)
            val displayName = fuzzy.bestMatch?.displayName
                ?: SwiftSemanticDictionary.normalizeAppQuery(rawAppTarget).replaceFirstChar { it.uppercase() }
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.UNINSTALL_APP,
                category = ActionCategory.APP_DEVICE_CONTROL,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = "uninstall",
                rawTarget = rawAppTarget,
                resolvedTarget = displayName,
                targetIdentifier = fuzzy.bestMatch?.identifier,
                confidence = if (fuzzy.confidence == FuzzyMatchConfidence.NONE) FuzzyMatchConfidence.HIGH else fuzzy.confidence,
                choices = fuzzy.choices,
                requiresConfirmation = true,
                isDestructive = true,
                safetyReason = "Confirm uninstalling $displayName? Once confirmed, SWIFT will launch Android uninstall and automatically confirm removal via Accessibility Control."
            )
        }

        // Check destructive / confirmation keywords
        val destructiveHit = DESTRUCTIVE_OR_HIGH_IMPACT.firstOrNull { lower.contains(it) }
        val isDeleteIntent = verbMatch.family == VerbFamily.DELETE && !lower.contains("memory card")
        val requiresSafetyConfirm = destructiveHit != null || isDeleteIntent ||
            (verbMatch.family == VerbFamily.POST && (lower.contains("public") || lower.contains("publish"))) ||
            (verbMatch.family == VerbFamily.POWER_LOCK && (lower.contains("restart") || lower.contains("shut down") || lower.contains("shutdown") || lower.contains("lock pc") || lower.contains("lock my pc")))

        // Handle "DO" family pronouns ("Do it", "Do this for me", "Handle that")
        if (verbMatch.family == VerbFamily.DO && isPronounTarget(remLower.removeSuffix("for me").trim())) {
            val targetCtx = context.recentUserMessage ?: context.recentAssistantMessage ?: context.lastNoteContent
            if (targetCtx.isNullOrBlank()) {
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = CanonicalActionId.AI_CONVERSATION_TASK,
                    category = ActionCategory.AUTOMATION_DEV,
                    environment = ActionEnvironment.SWIFT_APP,
                    verbMatched = verbMatch.matchedPhrase,
                    rawTarget = clause,
                    confidence = FuzzyMatchConfidence.LOW
                )
            }
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.AI_CONVERSATION_TASK,
                category = ActionCategory.AUTOMATION_DEV,
                environment = ActionEnvironment.SWIFT_APP,
                verbMatched = verbMatch.matchedPhrase,
                rawTarget = verbMatch.remainder,
                resolvedTarget = targetCtx.take(120),
                args = mapOf("contextTask" to targetCtx)
            )
        }

        // 3.1 Real Hardware Capture (Screenshot, Screen Recording, Audio Recording, Camera Photo)
        if (lower == "screenshot" || lower == "take screenshot" || lower == "take a screenshot" ||
            lower == "capture screenshot" || lower == "capture screen" || lower == "capture my screen" ||
            lower.contains("screenshot on ") ||
            Regex("^(?:take|capture|snap|grab|make)\\s+(?:a\\s+)?screen\\s*shot(?:\\s+now)?$", RegexOption.IGNORE_CASE).matches(clause.trim())
        ) {
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.TAKE_SCREENSHOT,
                category = ActionCategory.MEDIA,
                environment = if (phoneTargetQuery != null) ActionEnvironment.PAIRED_DEVICE else ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = phoneTargetQuery ?: "Screen Capture",
                args = phoneTargetArgs
            )
        }
        if (lower.contains("audio recording") || lower.contains("voice recording") ||
            lower == "record audio" || lower == "record my voice"
        ) {
            val stopAudio = verbMatch.family == VerbFamily.STOP || lower.startsWith("stop")
            return SemanticActionStep(
                rawClause = clause,
                actionId = if (stopAudio) CanonicalActionId.STOP_AUDIO_RECORDING else CanonicalActionId.RECORD_AUDIO,
                category = ActionCategory.MEDIA,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = if (stopAudio) "Stop Audio Recording" else "Microphone Audio Recording"
            )
        }
        if (lower == "record screen" || lower == "record my screen" || lower == "start screen recording" ||
            lower == "start recording" || lower == "stop screen recording" || lower == "stop recording"
        ) {
            val stopRec = verbMatch.family == VerbFamily.STOP || lower.startsWith("stop")
            return SemanticActionStep(
                rawClause = clause,
                actionId = if (stopRec) CanonicalActionId.STOP_SCREEN_RECORDING else CanonicalActionId.START_SCREEN_RECORDING,
                category = ActionCategory.MEDIA,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = if (stopRec) "Stop Screen Recording" else "Screen Video Recording"
            )
        }
        if (Regex("^(?:take|capture|snap)\\s+(?:a\\s+)?(?:photo|picture)(?:\\s+now)?$", RegexOption.IGNORE_CASE).matches(clause.trim())) {
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.CAPTURE_PHOTO,
                category = ActionCategory.MEDIA,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "Camera Photo"
            )
        }

        // 3.15 Web Browsing API, Wi-Fi/BT Scanners, File Explorer, Histories, App-State Snapshot, Sandbox Scripts, Macros & Safe Call/SMS
        val urlMatch = Regex("(https?://[^\\s\"']+)", RegexOption.IGNORE_CASE).find(clause)
        val bareDomainMatch = Regex("\\b((?:www\\.)?[a-z0-9-]+\\.(?:com|org|net|io|dev|edu|gov|ai)(?:/[^\\s\"']*)?)\\b", RegexOption.IGNORE_CASE).find(clause)
        if ((urlMatch != null || (bareDomainMatch != null && (lower.startsWith("fetch ") || lower.startsWith("browse ") || lower.startsWith("scrape ") || lower.contains("webpage") || lower.contains("web page") || lower.contains("website")))) &&
            !lower.contains("open chrome")
        ) {
            val targetUrl = urlMatch?.groupValues?.get(1) ?: bareDomainMatch?.groupValues?.get(1).orEmpty()
            if (targetUrl.isNotBlank()) {
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = CanonicalActionId.FETCH_WEBPAGE,
                    category = ActionCategory.RESEARCH_DISCOVERY,
                    environment = ActionEnvironment.ANDROID_PHONE,
                    verbMatched = verbMatch.matchedPhrase,
                    rawTarget = targetUrl,
                    resolvedTarget = targetUrl,
                    args = mapOf("url" to targetUrl)
                )
            }
        }

        if ((lower.contains("wifi") || lower.contains("wi-fi")) &&
            (lower.startsWith("scan") || lower.contains("scan wifi") || lower.contains("scan wi-fi") || lower.contains("nearby wifi") || lower.contains("wifi networks"))
        ) {
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.SCAN_WIFI,
                category = ActionCategory.SYSTEM_INFO,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "Wi-Fi Networks"
            )
        }

        if (lower.contains("bluetooth") &&
            (lower.startsWith("scan") || lower.contains("scan bluetooth") || lower.contains("bluetooth devices") || lower.contains("paired bluetooth") || lower.contains("nearby bluetooth"))
        ) {
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.SCAN_BLUETOOTH,
                category = ActionCategory.SYSTEM_INFO,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "Bluetooth Devices"
            )
        }

        val dirMatch = Regex("^(?:please\\s+)?(?:list|browse|show|open)\\s+(?:directory|folder|files\\s+in)?\\s*(downloads|documents|pictures|screenshots|movies|music|recordings|swift|workspace|root|storage|/[^\\s]+)\\s*$", RegexOption.IGNORE_CASE).find(clause.trim())
        if (dirMatch != null || (lower.startsWith("list directory") || lower.startsWith("browse directory") || lower.startsWith("list files in"))) {
            val folderArg = dirMatch?.groupValues?.get(1)?.trim()
                ?: clause.replace(Regex("^(?:please\\s+)?(?:list|browse|show)\\s+(?:directory|folder|files\\s+in)?\\s*", RegexOption.IGNORE_CASE), "").trim().ifBlank { "downloads" }
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.LIST_DIRECTORY,
                category = ActionCategory.FILES_STORAGE,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = folderArg,
                args = mapOf("path" to folderArg)
            )
        }

        if (lower.contains("location history") || lower.startsWith("where have i been")) {
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.GET_LOCATION_HISTORY,
                category = ActionCategory.SYSTEM_INFO,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "Location History"
            )
        }

        if (lower.contains("clipboard history")) {
            val isClear = verbMatch.family == VerbFamily.DELETE || lower.contains("clear clipboard history")
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.GET_CLIPBOARD_HISTORY,
                category = ActionCategory.SYSTEM_INFO,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "Clipboard History",
                args = mapOf("clear" to isClear.toString())
            )
        }

        if (lower.contains("app state snapshot") || lower.contains("app-state snapshot") || lower.contains("state snapshot") || lower.contains("system snapshot")) {
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.CAPTURE_APP_STATE_SNAPSHOT,
                category = ActionCategory.SYSTEM_INFO,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "App-State Snapshot"
            )
        }

        val saveMacroMatch = Regex("^(?:please\\s+)?(?:save|create)\\s+macro\\s+([^:=]+?)\\s*[:=]\\s*(.+)$", RegexOption.IGNORE_CASE).find(clause.trim())
        if (saveMacroMatch != null) {
            val macroName = saveMacroMatch.groupValues[1].trim()
            val macroCmds = saveMacroMatch.groupValues[2].trim()
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.SAVE_MACRO,
                category = ActionCategory.AUTOMATION_DEV,
                environment = ActionEnvironment.SWIFT_APP,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = macroName,
                args = mapOf("name" to macroName, "commands" to macroCmds)
            )
        }

        val runMacroMatch = Regex("^(?:please\\s+)?(?:run|execute|trigger)\\s+macro\\s+(.+)$", RegexOption.IGNORE_CASE).find(clause.trim())
        if (runMacroMatch != null) {
            val macroName = runMacroMatch.groupValues[1].trim().trim('"', '\'')
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.RUN_MACRO,
                category = ActionCategory.AUTOMATION_DEV,
                environment = ActionEnvironment.SWIFT_APP,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = macroName,
                args = mapOf("name" to macroName)
            )
        }

        val scriptMatch = Regex("^(?:please\\s+)?(?:run|execute|eval|evaluate)\\s+(sql|sqlite|expr|math|script)\\s*[:\\s]\\s*(.+)$", RegexOption.IGNORE_CASE).find(clause.trim())
        if (scriptMatch != null) {
            val rawLang = scriptMatch.groupValues[1].lowercase(Locale.ROOT)
            val lang = if (rawLang == "sql" || rawLang == "sqlite") "sql" else "expr"
            val code = scriptMatch.groupValues[2].trim()
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.RUN_SANDBOX_SCRIPT,
                category = ActionCategory.AUTOMATION_DEV,
                environment = ActionEnvironment.SWIFT_APP,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "Sandbox ($lang)",
                args = mapOf("language" to lang, "script" to code)
            )
        }

        val dialMatch = Regex("^(?:please\\s+)?(?:call|dial)\\s+([+0-9][0-9\\s().-]{2,})$", RegexOption.IGNORE_CASE).find(clause.trim())
        if (dialMatch != null) {
            val phone = dialMatch.groupValues[1].trim()
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.DIAL_PHONE,
                category = ActionCategory.COMMUNICATION,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = phone,
                args = mapOf("phone_number" to phone)
            )
        }

        val smsMatch = Regex("^(?:please\\s+)?(?:send\\s+sms\\s+to|text|sms|compose\\s+sms\\s+to|message)\\s+([+0-9][0-9().-]{2,})\\s*(?:saying|:)?\\s*(.*)$", RegexOption.IGNORE_CASE).find(clause.trim())
        if (smsMatch != null) {
            val phone = smsMatch.groupValues[1].trim()
            val body = smsMatch.groupValues[2].trim().trim('"', '\'')
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.COMPOSE_SMS,
                category = ActionCategory.COMMUNICATION,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = phone,
                args = mapOf("phone_number" to phone, "message" to body)
            )
        }

        // 3.2 Location, Notifications, Clipboard, Device Info, Installed Apps List, System Settings
        if (lower.contains("my location") || lower.contains("current location") || lower.contains("gps location") ||
            lower == "get location" || lower == "check location" || lower == "where am i"
        ) {
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.GET_LOCATION,
                category = ActionCategory.SYSTEM_INFO,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "Device Location"
            )
        }
        if (lower.contains("notification") && (verbMatch.family == VerbFamily.CHECK || verbMatch.family == VerbFamily.READ || verbMatch.family == VerbFamily.GET || verbMatch.family == VerbFamily.SHOW || verbMatch.family == VerbFamily.DELETE)) {
            val dismiss = verbMatch.family == VerbFamily.DELETE || lower.contains("dismiss") || lower.contains("clear")
            return SemanticActionStep(
                rawClause = clause,
                actionId = if (dismiss) CanonicalActionId.DISMISS_NOTIFICATION else CanonicalActionId.GET_NOTIFICATIONS,
                category = ActionCategory.SYSTEM_INFO,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "Notifications",
                args = mapOf("query" to remLower)
            )
        }
        if (lower.contains("clipboard")) {
            val isWrite = verbMatch.family == VerbFamily.SEND || verbMatch.family == VerbFamily.WRITE ||
                verbMatch.family == VerbFamily.SAVE || lower.contains("copy ") || lower.contains("write ")
            val textArg = clause.replace(Regex("^(?:copy|write|put|set)\\s+", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\s+(?:to|into|on)\\s+(?:my\\s+)?clipboard$", RegexOption.IGNORE_CASE), "")
                .trim()
            return SemanticActionStep(
                rawClause = clause,
                actionId = if (isWrite && textArg.isNotBlank()) CanonicalActionId.WRITE_CLIPBOARD else CanonicalActionId.READ_CLIPBOARD,
                category = ActionCategory.SYSTEM_INFO,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "Clipboard",
                args = mapOf("text" to textArg)
            )
        }
        if (lower.contains("device info") || lower.contains("device information") || lower.contains("phone specs")) {
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.GET_DEVICE_INFO,
                category = ActionCategory.SYSTEM_INFO,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "Device Information"
            )
        }
        if ((verbMatch.family == VerbFamily.SHOW || verbMatch.family == VerbFamily.FIND || verbMatch.family == VerbFamily.CHECK) &&
            (lower.contains("installed apps") || lower.contains("list apps") || lower == "my apps")
        ) {
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.LIST_APPS,
                category = ActionCategory.APP_DEVICE_CONTROL,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "Installed Apps"
            )
        }
        if (lower.contains("settings") && (verbMatch.family == VerbFamily.OPEN || verbMatch.family == VerbFamily.SHOW)) {
            val targetSetting = lower
                .replace("open", "")
                .replace("show", "")
                .replace("settings", "")
                .replace("my", "")
                .trim()
                .ifBlank { "main" }
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.OPEN_SETTINGS,
                category = ActionCategory.APP_DEVICE_CONTROL,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "$targetSetting Settings",
                args = mapOf("setting_name" to targetSetting)
            )
        }

        // 3.3 UI Interaction Gestures & Autonomous Human-Like Control (Accessibility Service)
        if (lower == "go back" || lower == "press back" || lower == "navigate back" ||
            lower == "open recents" || lower == "recent apps" || lower == "show recents" ||
            lower == "open notifications" || lower == "notification shade" || lower == "open quick settings"
        ) {
            val navTarget = when {
                lower.contains("back") -> "back"
                lower.contains("recent") -> "recents"
                lower.contains("quick") -> "quick_settings"
                else -> "notifications"
            }
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.SYSTEM_NAVIGATE,
                category = ActionCategory.INTERFACE_INTERACTION,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "Navigate $navTarget",
                args = mapOf("target" to navTarget)
            )
        }

        // Autonomous compound UI goals: "open YouTube and search funny cats", "search obby on Roblox", "autonomously ..."
        val openAndUiGoal = Regex(
            "^(?:please\\s+)?(?:open|launch|go\\s+to)\\s+([\\w .]+?)\\s+(?:and|then)\\s+(search|look\\s+up|find|type|enter|tap|click|press|scroll|turn\\s+on|turn\\s+off|enable|disable|clear)\\s+(.+)",
            RegexOption.IGNORE_CASE
        ).find(clause.trim())
        val searchInAppGoal = Regex(
            "^(?:please\\s+)?(?:search|look\\s+up)\\s+(?:for\\s+)?(.+?)\\s+(?:on|in)\\s+(youtube|roblox|spotify|chrome|tiktok|instagram|whatsapp|settings|play\\s+store|maps)\\b",
            RegexOption.IGNORE_CASE
        ).find(clause.trim())
        if (openAndUiGoal != null || searchInAppGoal != null || lower.contains("autonomously") || lower.contains("automatically")) {
            val goalArgs = buildMap {
                put("goal", clause.trim())
                if (openAndUiGoal != null) {
                    put("app", openAndUiGoal.groupValues[1].trim())
                    val nestedVerb = openAndUiGoal.groupValues[2].trim().lowercase(Locale.ROOT)
                    val nestedRest = openAndUiGoal.groupValues[3].trim()
                    if (nestedVerb in setOf("search", "look up", "find")) {
                        put("search_query", nestedRest.replace(Regex("^for\\s+", RegexOption.IGNORE_CASE), "").trim())
                    }
                }
                if (searchInAppGoal != null) {
                    put("search_query", searchInAppGoal.groupValues[1].trim())
                    put("app", searchInAppGoal.groupValues[2].trim())
                }
            }
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.AUTONOMOUS_UI_TASK,
                category = ActionCategory.INTERFACE_INTERACTION,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = clause.trim(),
                args = goalArgs
            )
        }

        // Typing into fields (VerbFamily.WRITE or VerbFamily.INTERACT): "type hello", "type hello into search", "enter dark mode"
        if (lower.startsWith("type ") || lower.startsWith("enter text ")) {
            val afterType = clause.trim().replace(Regex("^(?:type|enter\\s+text)\\s+", RegexOption.IGNORE_CASE), "").trim()
            val intoMatch = Regex("^(.+?)\\s+(?:into|in|inside)\\s+(.+)$", RegexOption.IGNORE_CASE).find(afterType)
            val txt = (intoMatch?.groupValues?.get(1) ?: afterType).trim().trim('"', '\'')
            val targetField = intoMatch?.groupValues?.get(2)?.trim().orEmpty()
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.TYPE_TEXT,
                category = ActionCategory.INTERFACE_INTERACTION,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = "type",
                resolvedTarget = if (targetField.isNotBlank()) "Type into $targetField" else "Type text",
                args = buildMap {
                    put("text", txt)
                    if (targetField.isNotBlank()) put("target", targetField)
                    put("submit", "true")
                }
            )
        }

        if (verbMatch.family == VerbFamily.INTERACT) {
            if (lower.startsWith("scroll") || lower.startsWith("swipe")) {
                val dir = when {
                    lower.contains("up") -> "up"
                    lower.contains("left") -> "left"
                    lower.contains("right") -> "right"
                    else -> "down"
                }
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = CanonicalActionId.SCROLL_SCREEN,
                    category = ActionCategory.INTERFACE_INTERACTION,
                    environment = ActionEnvironment.ANDROID_PHONE,
                    verbMatched = verbMatch.matchedPhrase,
                    resolvedTarget = "Scroll $dir",
                    args = mapOf("direction" to dir)
                )
            }
            if (lower.startsWith("tap ") || lower.startsWith("click ") || lower.startsWith("press ")) {
                val targetLabel = verbMatch.remainder
                    .replace(Regex("^(?:the\\s+|on\\s+)?", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("\\s+button$", RegexOption.IGNORE_CASE), "")
                    .trim()
                val nums = Regex("\\d+").findAll(lower).map { it.value }.toList()
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = CanonicalActionId.TAP_SCREEN,
                    category = ActionCategory.INTERFACE_INTERACTION,
                    environment = ActionEnvironment.ANDROID_PHONE,
                    verbMatched = verbMatch.matchedPhrase,
                    resolvedTarget = targetLabel.ifBlank { "Screen Tap" },
                    args = buildMap {
                        if (nums.size >= 2) {
                            put("x", nums[0])
                            put("y", nums[1])
                        }
                        if (targetLabel.isNotBlank() && nums.size < 2) {
                            put("target", targetLabel)
                        }
                    }
                )
            }
        }

        // 3.4 File Reading ("read file report.txt") & Saving ("save file notes.txt ...")
        if (verbMatch.family == VerbFamily.READ && (lower.contains("file") || lower.contains(".txt") || lower.contains(".kt") || lower.contains(".py") || lower.contains(".json") || lower.contains(".md"))) {
            val fileQuery = verbMatch.remainder.replace(Regex("^(?:the\\s+)?file\\s+", RegexOption.IGNORE_CASE), "").trim()
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.READ_FILE,
                category = ActionCategory.FILES_STORAGE,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = fileQuery.ifBlank { context.lastFileName ?: "File" },
                args = mapOf("file_id" to fileQuery.ifBlank { context.lastFilePath ?: context.lastFileName.orEmpty() })
            )
        }

        // System Information & Status checks (Category B)
        if (verbMatch.family == VerbFamily.CHECK || verbMatch.family == VerbFamily.TEST) {
            if (lower.contains("battery") || lower.contains("charge") || lower.contains("power level")) {
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = CanonicalActionId.CHECK_BATTERY,
                    category = ActionCategory.SYSTEM_INFO,
                    environment = if (phoneTargetQuery != null) ActionEnvironment.PAIRED_DEVICE else ActionEnvironment.ANDROID_PHONE,
                    verbMatched = verbMatch.matchedPhrase,
                    resolvedTarget = phoneTargetQuery ?: "Battery",
                    args = phoneTargetArgs
                )
            }
            if (lower.contains("storage") || lower.contains("disk space") || lower.contains("free space") || lower.contains("memory space")) {
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = CanonicalActionId.CHECK_STORAGE,
                    category = ActionCategory.SYSTEM_INFO,
                    environment = env,
                    verbMatched = verbMatch.matchedPhrase,
                    resolvedTarget = "Storage"
                )
            }
            if (lower.contains("microphone") || lower.contains("mic ") || lower.endsWith("mic")) {
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = CanonicalActionId.CHECK_MICROPHONE,
                    category = ActionCategory.SYSTEM_INFO,
                    environment = ActionEnvironment.ANDROID_PHONE,
                    verbMatched = verbMatch.matchedPhrase,
                    resolvedTarget = "Microphone"
                )
            }
            if ((lower.contains("pc") || lower.contains("computer") || lower.contains("laptop") || lower.contains("desktop") || lower.contains("companion")) &&
                (lower.contains("connected") || lower.contains("paired") || lower.contains("online") || lower.contains("check my pc") || lower.contains("check my computer") || lower.contains("check whether my pc"))
            ) {
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = CanonicalActionId.CHECK_PC_CONNECTION,
                    category = ActionCategory.SYSTEM_INFO,
                    environment = ActionEnvironment.WINDOWS_PC,
                    verbMatched = verbMatch.matchedPhrase,
                    resolvedTarget = pairedDevices.firstOrNull()?.deviceName ?: "Windows PC"
                )
            }
            if (lower.contains("wifi") || lower.contains("wi-fi") || lower.contains("internet") || lower.contains("network") || lower.contains("connectivity")) {
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = CanonicalActionId.CHECK_NETWORK,
                    category = ActionCategory.SYSTEM_INFO,
                    environment = ActionEnvironment.ANDROID_PHONE,
                    verbMatched = verbMatch.matchedPhrase,
                    resolvedTarget = "Network Connectivity"
                )
            }
            if (lower.contains("permission")) {
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = CanonicalActionId.CHECK_PERMISSIONS,
                    category = ActionCategory.SYSTEM_INFO,
                    environment = ActionEnvironment.ANDROID_PHONE,
                    verbMatched = verbMatch.matchedPhrase,
                    resolvedTarget = "App Permissions"
                )
            }
            if (lower.contains("installed")) {
                val appTarget = extractInstalledQuery(verbMatch.remainder)
                val match = matchAppCandidate(appTarget, installedApps)
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = CanonicalActionId.CHECK_APP_INSTALLED,
                    category = ActionCategory.SYSTEM_INFO,
                    environment = ActionEnvironment.ANDROID_PHONE,
                    verbMatched = verbMatch.matchedPhrase,
                    rawTarget = appTarget,
                    resolvedTarget = match.bestMatch?.displayName ?: SwiftSemanticDictionary.normalizeAppQuery(appTarget).replaceFirstChar { it.uppercase() },
                    targetIdentifier = match.bestMatch?.identifier,
                    confidence = if (match.confidence == FuzzyMatchConfidence.NONE) FuzzyMatchConfidence.HIGH else match.confidence,
                    choices = match.choices
                )
            }
            if (lower.contains("update")) {
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = CanonicalActionId.CHECK_UPDATES,
                    category = ActionCategory.SYSTEM_INFO,
                    environment = ActionEnvironment.SWIFT_APP,
                    verbMatched = verbMatch.matchedPhrase,
                    resolvedTarget = "SWIFT Updates"
                )
            }
            if (lower.contains("my phone") || lower.contains("system") || lower.contains("status") || isPronounTarget(remLower)) {
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = if (env == ActionEnvironment.WINDOWS_PC) CanonicalActionId.CHECK_PC_CONNECTION else CanonicalActionId.CHECK_SYSTEM_SUMMARY,
                    category = ActionCategory.SYSTEM_INFO,
                    environment = env,
                    verbMatched = verbMatch.matchedPhrase,
                    resolvedTarget = if (env == ActionEnvironment.WINDOWS_PC) "Windows PC Status" else "System Health"
                )
            }
        }

        // Audio / Flashlight / Screen Capture / Steam Controls
        if (lower.contains("flashlight") || lower.contains("torch")) {
            val turnOn = verbMatch.family != VerbFamily.DISABLE && !lower.contains("off")
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.TOGGLE_FLASHLIGHT,
                category = ActionCategory.APP_DEVICE_CONTROL,
                environment = if (phoneTargetQuery != null) ActionEnvironment.PAIRED_DEVICE else ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = phoneTargetQuery ?: "Flashlight",
                args = phoneTargetArgs + mapOf("enable" to turnOn.toString())
            )
        }
        if (lower.contains("volume") || lower == "mute" || lower.startsWith("mute ") || lower == "unmute" || lower.startsWith("unmute ")) {
            val mode = when {
                lower.contains("unmute") -> "unmute"
                lower.contains("mute") -> "mute"
                lower.contains("up") || lower.contains("increase") || lower.contains("raise") || lower.contains("louder") -> "up"
                lower.contains("down") || lower.contains("decrease") || lower.contains("lower") || lower.contains("quieter") -> "down"
                else -> "inspect"
            }
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.CONTROL_VOLUME,
                category = ActionCategory.MEDIA,
                environment = env,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "Volume ($mode)",
                args = mapOf("mode" to mode)
            )
        }
        if (verbMatch.family == VerbFamily.PLAY && (lower == "pause" || lower == "play" || lower.contains("next track") || lower.contains("previous track") || lower.contains("play/pause") || lower.contains("skip track"))) {
            val mediaCmd = when {
                lower.contains("next") || lower.contains("skip") -> "next"
                lower.contains("prev") -> "prev"
                else -> "play_pause"
            }
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.CONTROL_MEDIA,
                category = ActionCategory.MEDIA,
                environment = env,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "Media ($mediaCmd)",
                args = mapOf("cmd" to mediaCmd)
            )
        }
        if ((verbMatch.family == VerbFamily.SHOW || verbMatch.family == VerbFamily.PLAY || verbMatch.family == VerbFamily.OPEN) &&
            (lower.contains("phone screen") || lower.contains("my screen") || lower.contains("screen stream") || lower.contains("cast screen"))
        ) {
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.STREAM_PHONE_SCREEN,
                category = ActionCategory.MEDIA,
                environment = ActionEnvironment.ANDROID_PHONE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "Phone Screen Stream"
            )
        }
        if (lower.contains("steam big picture") || (lower.contains("steam") && env == ActionEnvironment.WINDOWS_PC)) {
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.STEAM_BIG_PICTURE,
                category = ActionCategory.GAME_INTERACTION,
                environment = ActionEnvironment.WINDOWS_PC,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "Steam"
            )
        }

        // Power & Lock Controls (Require Confirmation for destructive PC restart/shutdown/lock)
        if (verbMatch.family == VerbFamily.POWER_LOCK || lower.contains("shut down") || lower.contains("shutdown")) {
            val isShutdownOrRestart = lower.contains("shutdown") || lower.contains("shut down") || lower.contains("restart") || lower.contains("reboot")
            val isLock = lower.contains("lock")
            if (isShutdownOrRestart || isLock) {
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = if (isShutdownOrRestart) CanonicalActionId.RESTART_OR_SHUTDOWN_DEVICE else CanonicalActionId.LOCK_DEVICE,
                    category = ActionCategory.APP_DEVICE_CONTROL,
                    environment = if (env == ActionEnvironment.WINDOWS_PC || lower.contains("pc") || lower.contains("computer")) ActionEnvironment.WINDOWS_PC else ActionEnvironment.ANDROID_PHONE,
                    verbMatched = verbMatch.matchedPhrase,
                    resolvedTarget = if (isShutdownOrRestart) "Device Power State" else "Lock Device",
                    requiresConfirmation = true,
                    isDestructive = isShutdownOrRestart,
                    safetyReason = "Confirm ${clause.trim()} before changing device power or lock state."
                )
            }
        }

        // Project Resolution ("Open my last project", "Open the current project")
        if ((verbMatch.family in setOf(VerbFamily.OPEN, VerbFamily.SHOW, VerbFamily.CONTINUE, VerbFamily.CHANGE) || lower.contains("project")) &&
            (lower.contains("project") || lower.contains("coding studio"))
        ) {
            if (verbMatch.family in setOf(VerbFamily.MAKE, VerbFamily.WRITE)) {
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = CanonicalActionId.CREATE_CODE_PROJECT,
                    category = ActionCategory.CREATION_EDITING,
                    environment = ActionEnvironment.PROJECT_WORKSPACE,
                    verbMatched = verbMatch.matchedPhrase,
                    rawTarget = verbMatch.remainder,
                    resolvedTarget = verbMatch.remainder.ifBlank { "New Coding Project" }
                )
            }
            val resolvedProject = resolveProject(verbMatch.remainder, context, codeProjects)
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.OPEN_CODE_PROJECT,
                category = ActionCategory.AUTOMATION_DEV,
                environment = ActionEnvironment.PROJECT_WORKSPACE,
                verbMatched = verbMatch.matchedPhrase,
                rawTarget = verbMatch.remainder,
                resolvedTarget = resolvedProject?.title ?: context.lastOpenedProjectTitle ?: "Latest Project",
                targetIdentifier = resolvedProject?.id ?: context.lastOpenedProjectId
            )
        }

        // Fix / Debug Code ("Fix this code", "Debug it")
        if (verbMatch.family == VerbFamily.FIX && (lower.contains("code") || isPronounTarget(remLower) && !context.lastCodeSnippet.isNullOrBlank())) {
            val snippet = context.lastCodeSnippet ?: context.recentAssistantMessage ?: ""
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.FIX_OR_DEBUG_CODE,
                category = ActionCategory.CREATION_EDITING,
                environment = ActionEnvironment.PROJECT_WORKSPACE,
                verbMatched = verbMatch.matchedPhrase,
                rawTarget = verbMatch.remainder,
                resolvedTarget = context.lastOpenedProjectTitle ?: "Active Code",
                args = mapOf("codeContext" to snippet.take(3000))
            )
        }

        // Image Creation vs Web Search vs Device Photo Search vs Editing
        val mentionsImage = lower.contains("image") || lower.contains("picture") || lower.contains("photo") ||
            lower.contains("wallpaper") || lower.contains("illustration") || lower.contains("pic")
        val isFigurativeDraw = verbMatch.matchedPhrase == "draw" && (
            remLower.startsWith("conclusion") || remLower.startsWith("attention") ||
                remLower.startsWith("a comparison") || remLower.startsWith("comparison") ||
                remLower.startsWith("parallel") || remLower.startsWith("inspiration")
            )
        if (mentionsImage || (verbMatch.matchedPhrase in setOf("draw", "paint") && !isFigurativeDraw)) {
            if (verbMatch.family == VerbFamily.CHANGE || lower.contains("edit ") || lower.contains("monochrome") || lower.contains("filter") || lower.contains("crop")) {
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = CanonicalActionId.EDIT_IMAGE,
                    category = ActionCategory.CREATION_EDITING,
                    environment = ActionEnvironment.SWIFT_APP,
                    verbMatched = verbMatch.matchedPhrase,
                    resolvedTarget = context.lastImage?.title ?: "Selected Image",
                    args = mapOf("instruction" to clause)
                )
            }
            if (verbMatch.family == VerbFamily.SAVE || (verbMatch.family == VerbFamily.MOVE && lower.contains("album"))) {
                val targetIsLibrary = lower.contains("library")
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = if (targetIsLibrary) CanonicalActionId.SAVE_TO_LIBRARY else CanonicalActionId.SAVE_IMAGE_TO_ALBUM,
                    category = ActionCategory.FILES_STORAGE,
                    environment = if (targetIsLibrary) ActionEnvironment.LIBRARY_WORKSPACE else ActionEnvironment.ANDROID_PHONE,
                    verbMatched = verbMatch.matchedPhrase,
                    resolvedTarget = if (targetIsLibrary) "SWIFT Library" else "SWIFT Gallery Album"
                )
            }
            if (verbMatch.family == VerbFamily.FIND || verbMatch.family == VerbFamily.GET || verbMatch.family == VerbFamily.SHOW) {
                val isDevice = lower.contains("my phone") || lower.contains("screenshot") || lower.contains("gallery") || lower.contains("my photo")
                val cleanedQuery = extractImageSearchQuery(verbMatch.remainder)
                    .ifBlank { context.lastSearchQuery.orEmpty() }
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = if (isDevice) CanonicalActionId.FIND_DEVICE_IMAGES else CanonicalActionId.SEARCH_WEB_IMAGES,
                    category = ActionCategory.RESEARCH_DISCOVERY,
                    environment = ActionEnvironment.SWIFT_APP,
                    verbMatched = verbMatch.matchedPhrase,
                    rawTarget = cleanedQuery,
                    resolvedTarget = cleanedQuery.ifBlank { "Web Images" },
                    args = mapOf("query" to cleanedQuery)
                )
            }
            if (verbMatch.family == VerbFamily.MAKE) {
                val prompt = extractImageSearchQuery(verbMatch.remainder)
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = CanonicalActionId.CREATE_IMAGE,
                    category = ActionCategory.CREATION_EDITING,
                    environment = ActionEnvironment.SWIFT_APP,
                    verbMatched = verbMatch.matchedPhrase,
                    rawTarget = prompt,
                    resolvedTarget = prompt.ifBlank { "AI Artwork" },
                    args = mapOf("prompt" to prompt.ifBlank { "artistic futuristic landscape" })
                )
            }
        }

        // Save to Library ("save it to my Library", "store this in Library")
        if (verbMatch.family == VerbFamily.SAVE && (lower.contains("library") || previousChainProducedArtifact || isPronounTarget(remLower.substringBefore(" to ").trim()))) {
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.SAVE_TO_LIBRARY,
                category = ActionCategory.FILES_STORAGE,
                environment = ActionEnvironment.LIBRARY_WORKSPACE,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = context.lastImage?.title ?: context.lastFileName ?: "Current Item"
            )
        }

        // Cross-device Transfer ("send it to my PC", "send it to all three phones", "transfer this to second phone")
        if ((verbMatch.family == VerbFamily.SEND || verbMatch.family == VerbFamily.MOVE) &&
            (phoneTargetQuery != null || lower.contains("pc") || lower.contains("computer") || lower.contains("laptop") || lower.contains("desktop") || lower.contains("other device"))
        ) {
            val device = resolvePairedDevice(lower, pairedDevices)
            val targetName = when {
                previousChainProducedArtifact -> "Workflow Output"
                !context.lastFileName.isNullOrBlank() -> context.lastFileName
                context.lastImage != null -> context.lastImage.title
                else -> "Selected File"
            }
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.TRANSFER_TO_DEVICE,
                category = ActionCategory.FILES_STORAGE,
                environment = if (phoneTargetQuery != null) ActionEnvironment.PAIRED_DEVICE else ActionEnvironment.WINDOWS_PC,
                verbMatched = verbMatch.matchedPhrase,
                rawTarget = targetName,
                resolvedTarget = phoneTargetQuery ?: device?.deviceName ?: "Paired PC",
                targetIdentifier = device?.deviceId ?: context.lastPairedDeviceId,
                args = phoneTargetArgs + mapOf("sourceHint" to clause)
            )
        }

        // Delete / Erase Safety Gate
        if (verbMatch.family == VerbFamily.DELETE) {
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.DELETE_RESOURCE,
                category = ActionCategory.FILES_STORAGE,
                environment = env,
                verbMatched = verbMatch.matchedPhrase,
                rawTarget = verbMatch.remainder,
                resolvedTarget = resolvePronounLabel(verbMatch.remainder, context).ifBlank { verbMatch.remainder },
                requiresConfirmation = true,
                isDestructive = true,
                safetyReason = "Permanent deletion requires your explicit confirmation."
            )
        }

        // Find Files / Locate Documents
        if ((verbMatch.family == VerbFamily.FIND || verbMatch.family == VerbFamily.GET) &&
            (lower.contains("file") || lower.contains("pdf") || lower.contains("document") || lower.contains("folder") || lower.contains("download"))
        ) {
            val q = verbMatch.remainder
                .replace(Regex("^(?:my|the|any|some)\\s+", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\b(?:files?|documents?|folders?)\\b", RegexOption.IGNORE_CASE), "")
                .trim()
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.FIND_FILES,
                category = ActionCategory.FILES_STORAGE,
                environment = ActionEnvironment.LIBRARY_WORKSPACE,
                verbMatched = verbMatch.matchedPhrase,
                rawTarget = q,
                resolvedTarget = q.ifBlank { "Recent Files" },
                args = mapOf("query" to q)
            )
        }

        // Research / Summarize / Extract / Translate / Compare / Calculate
        if (verbMatch.family == VerbFamily.FIND && !mentionsImage && (lower.contains("research") || lower.contains("look up") || lower.contains("discover") || lower.contains("news"))) {
            val q = verbMatch.remainder.replace(Regex("^(?:about|for|on)\\s+", RegexOption.IGNORE_CASE), "").trim()
            if (q.isNotBlank()) {
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = CanonicalActionId.WEB_RESEARCH,
                    category = ActionCategory.RESEARCH_DISCOVERY,
                    environment = ActionEnvironment.SWIFT_APP,
                    verbMatched = verbMatch.matchedPhrase,
                    rawTarget = q,
                    resolvedTarget = q,
                    args = mapOf("query" to q)
                )
            }
        }
        if (verbMatch.family == VerbFamily.READ && (lower.contains("summarize") || lower.contains("extract") || lower.contains("tl;dr") || lower.contains("read aloud") || isPronounTarget(remLower))) {
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.SUMMARIZE_OR_EXTRACT,
                category = ActionCategory.RESEARCH_DISCOVERY,
                environment = ActionEnvironment.SWIFT_APP,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = "Current Content",
                args = mapOf("instruction" to clause)
            )
        }
        if (verbMatch.family == VerbFamily.COMPARE && (lower.contains("translate") || lower.contains("convert") || lower.contains("calculate") || lower.contains("compute") || lower.contains("compare"))) {
            return SemanticActionStep(
                rawClause = clause,
                actionId = if (lower.contains("translate")) CanonicalActionId.TRANSLATE_TEXT else CanonicalActionId.RUN_CALCULATOR_OR_CONVERSION,
                category = ActionCategory.RESEARCH_DISCOVERY,
                environment = ActionEnvironment.SWIFT_APP,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = verbMatch.remainder.ifBlank { clause },
                args = mapOf("expression" to clause)
            )
        }

        // Notes / Reminders
        if (verbMatch.family in setOf(VerbFamily.REMIND, VerbFamily.WRITE) && (lower.contains("note") || lower.contains("remind"))) {
            val content = verbMatch.remainder.replace(Regex("^(?:me\\s+to|a\\s+note|note|down)\\s*", RegexOption.IGNORE_CASE), "").trim()
            return SemanticActionStep(
                rawClause = clause,
                actionId = if (lower.contains("remind") || verbMatch.family == VerbFamily.REMIND) CanonicalActionId.REMIND_OR_SCHEDULE else CanonicalActionId.CREATE_NOTE,
                category = ActionCategory.TIME_TASKS,
                environment = ActionEnvironment.SWIFT_APP,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = content.ifBlank { "Reminder" },
                args = mapOf("content" to content.ifBlank { clause })
            )
        }

        // Close / Quit / Exit / Terminate App (Resolving "the one I opened earlier" or explicit name)
        if (verbMatch.family == VerbFamily.CLOSE) {
            val rawTarget = cleanAppTargetPhrase(verbMatch.remainder)
            val resolved = if (isPronounTarget(rawTarget.lowercase(Locale.ROOT)) ||
                rawTarget.contains("earlier", true) || rawTarget.contains("previous", true)
            ) {
                context.lastOpenedAppName ?: ""
            } else {
                rawTarget
            }
            if (resolved.isBlank()) {
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = CanonicalActionId.CLOSE_APP,
                    category = ActionCategory.APP_DEVICE_CONTROL,
                    environment = env,
                    verbMatched = verbMatch.matchedPhrase,
                    rawTarget = rawTarget,
                    confidence = FuzzyMatchConfidence.LOW
                )
            }
            val fuzzy = matchAppCandidate(resolved, installedApps)
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.CLOSE_APP,
                category = ActionCategory.APP_DEVICE_CONTROL,
                environment = env,
                verbMatched = verbMatch.matchedPhrase,
                rawTarget = resolved,
                resolvedTarget = fuzzy.bestMatch?.displayName ?: SwiftSemanticDictionary.normalizeAppQuery(resolved).replaceFirstChar { it.uppercase() },
                targetIdentifier = fuzzy.bestMatch?.identifier,
                confidence = if (fuzzy.confidence == FuzzyMatchConfidence.NONE) FuzzyMatchConfidence.HIGH else fuzzy.confidence,
                choices = fuzzy.choices
            )
        }

        // Open / Launch / Access / Enter / Start App or Screen
        if (verbMatch.family == VerbFamily.OPEN) {
            val rawTarget = cleanAppTargetPhrase(verbMatch.remainder)
            // Built-in SWIFT screen names
            val screenTarget = when {
                rawTarget.equals("library", true) || rawTarget.equals("my library", true) -> "LIBRARY"
                rawTarget.equals("coding studio", true) -> "CODING_STUDIO"
                rawTarget.equals("connect", true) || rawTarget.equals("swift connect", true) -> "CONNECT_HUB"
                rawTarget.equals("research", true) -> "RESEARCH"
                rawTarget.equals("changelog", true) -> "CHANGELOG"
                rawTarget.equals("updates", true) -> "UPDATES"
                rawTarget.equals("diagnostics", true) -> "DIAGNOSTICS"
                else -> null
            }
            if (screenTarget != null) {
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = CanonicalActionId.OPEN_SCREEN,
                    category = ActionCategory.APP_DEVICE_CONTROL,
                    environment = ActionEnvironment.SWIFT_APP,
                    verbMatched = verbMatch.matchedPhrase,
                    resolvedTarget = rawTarget.replaceFirstChar { it.uppercase() },
                    targetIdentifier = screenTarget
                )
            }

            if (isPronounTarget(rawTarget.lowercase(Locale.ROOT))) {
                val ctxTarget = context.lastOpenedAppName ?: context.lastOpenedProjectTitle ?: ""
                if (ctxTarget.isBlank()) {
                    return SemanticActionStep(
                        rawClause = clause,
                        actionId = CanonicalActionId.OPEN_APP,
                        category = ActionCategory.APP_DEVICE_CONTROL,
                        environment = env,
                        verbMatched = verbMatch.matchedPhrase,
                        rawTarget = rawTarget,
                        confidence = FuzzyMatchConfidence.LOW
                    )
                }
                return SemanticActionStep(
                    rawClause = clause,
                    actionId = if (context.lastOpenedProjectTitle == ctxTarget && context.lastOpenedAppName == null) {
                        CanonicalActionId.OPEN_CODE_PROJECT
                    } else {
                        CanonicalActionId.OPEN_APP
                    },
                    category = ActionCategory.APP_DEVICE_CONTROL,
                    environment = env,
                    verbMatched = verbMatch.matchedPhrase,
                    rawTarget = rawTarget,
                    resolvedTarget = ctxTarget,
                    targetIdentifier = context.lastOpenedAppPackage ?: context.lastOpenedProjectId
                )
            }

            val fuzzy = matchAppCandidate(rawTarget, installedApps)
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.OPEN_APP,
                category = ActionCategory.APP_DEVICE_CONTROL,
                environment = if (phoneTargetQuery != null) ActionEnvironment.PAIRED_DEVICE else env,
                verbMatched = verbMatch.matchedPhrase,
                rawTarget = rawTarget,
                resolvedTarget = fuzzy.bestMatch?.displayName ?: SwiftSemanticDictionary.normalizeAppQuery(rawTarget).replaceFirstChar { it.uppercase() },
                targetIdentifier = fuzzy.bestMatch?.identifier,
                args = phoneTargetArgs,
                confidence = if (fuzzy.confidence == FuzzyMatchConfidence.NONE) FuzzyMatchConfidence.HIGH else fuzzy.confidence,
                choices = fuzzy.choices
            )
        }

        // Connect / Pair Device ("connect all three phones", "pair my pc")
        if (verbMatch.family == VerbFamily.CONNECT && (phoneTargetQuery != null || lower.contains("pc") || lower.contains("computer") || lower.contains("device") || lower.contains("phone"))) {
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.PAIR_DEVICE,
                category = ActionCategory.APP_DEVICE_CONTROL,
                environment = if (phoneTargetQuery != null) ActionEnvironment.PAIRED_DEVICE else ActionEnvironment.WINDOWS_PC,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = phoneTargetQuery ?: pairedDevices.firstOrNull()?.deviceName ?: "Windows PC",
                args = phoneTargetArgs
            )
        }

        // High-impact / confirmation fallback
        if (requiresSafetyConfirm) {
            return SemanticActionStep(
                rawClause = clause,
                actionId = CanonicalActionId.SENSITIVE_BLOCKED_OR_CONFIRM,
                category = verbMatch.family.category,
                environment = env,
                verbMatched = verbMatch.matchedPhrase,
                resolvedTarget = clause,
                requiresConfirmation = true,
                isDestructive = destructiveHit != null,
                safetyReason = "Confirm sensitive action before proceeding: $clause"
            )
        }

        // Generic actionable request handled intelligently by AI + context
        return SemanticActionStep(
            rawClause = clause,
            actionId = CanonicalActionId.AI_CONVERSATION_TASK,
            category = verbMatch.family.category,
            environment = env,
            verbMatched = verbMatch.matchedPhrase,
            rawTarget = verbMatch.remainder,
            resolvedTarget = resolvePronounLabel(verbMatch.remainder, context).ifBlank { clause },
            args = mapOf("prompt" to clause)
        )
    }

    private fun resolveEnvironment(
        lower: String,
        context: SwiftActionContextSnapshot,
        pairedDevices: List<SwiftPairedDevice> = emptyList(),
        phoneTargetQuery: String? = null
    ): ActionEnvironment {
        if (phoneTargetQuery != null) return ActionEnvironment.PAIRED_DEVICE
        val mentionsPc = lower.contains("on my pc") || lower.contains("on pc") ||
            lower.contains("on my computer") || lower.contains("to my pc") ||
            lower.contains("to my computer") || lower.contains("on windows") ||
            lower.contains("my desktop") || lower.contains("my laptop") ||
            pairedDevices.any { !it.platform.equals("android", true) && it.deviceName.isNotBlank() && lower.contains(it.deviceName.lowercase(Locale.ROOT)) }
        if (mentionsPc) return ActionEnvironment.WINDOWS_PC
        if (lower.contains("on my phone") || lower.contains("on phone") || lower.contains("this device")) {
            return ActionEnvironment.ANDROID_PHONE
        }
        if (lower.contains("project") || lower.contains("coding studio")) return ActionEnvironment.PROJECT_WORKSPACE
        if (lower.contains("library")) return ActionEnvironment.LIBRARY_WORKSPACE
        return context.lastEnvironment
    }

    private fun extractPhoneTargetQuery(lower: String, pairedDevices: List<SwiftPairedDevice>): String? {
        val explicitMulti = listOf(
            "all three phones", "all three", "all 3 phones", "all 3", "all phones",
            "all my phones", "every phone", "all devices", "both phones",
            "first phone", "1st phone", "phone 1", "phone one",
            "second phone", "2nd phone", "phone 2", "phone two",
            "third phone", "3rd phone", "phone 3", "phone three",
            "fourth phone", "phone 4", "gaming phone", "backup phone"
        )
        explicitMulti.firstOrNull { lower.contains(it) }?.let { return it }

        val pairedAndroid = pairedDevices.firstOrNull { dev ->
            dev.platform.equals("android", true) && (
                (dev.aliasName.isNotBlank() && lower.contains(dev.aliasName.lowercase(Locale.ROOT))) ||
                    (dev.deviceName.isNotBlank() && lower.contains(dev.deviceName.lowercase(Locale.ROOT)))
                )
        }
        return pairedAndroid?.aliasName?.ifBlank { pairedAndroid.deviceName }
    }

    private fun matchAppCandidate(
        query: String,
        installedApps: List<AppIntegrationManager.LaunchableApp>
    ): FuzzyMatchResult {
        val clean = cleanAppTargetPhrase(query)
        val pool = if (installedApps.isNotEmpty()) {
            installedApps.map {
                FuzzyCandidate(displayName = it.name, identifier = it.packageName, resourceType = "installed_app", score = 0.0)
            }
        } else {
            WELL_KNOWN_APPS.map {
                FuzzyCandidate(displayName = it, identifier = it.lowercase(Locale.ROOT), resourceType = "known_app", score = 0.0)
            }
        }
        val normalized = SwiftSemanticDictionary.normalizeAppQuery(clean)
        // First check exact match directly against pool before fuzzy
        pool.firstOrNull { it.displayName.equals(normalized, ignoreCase = true) }?.let { exact ->
            return FuzzyMatchResult(clean, FuzzyMatchConfidence.HIGH, exact.copy(score = 1.0), listOf(exact.copy(score = 1.0)))
        }
        return SwiftSemanticDictionary.fuzzyMatch(normalized, pool)
    }

    private fun resolveProject(
        target: String,
        context: SwiftActionContextSnapshot,
        codeProjects: List<SwiftCodeProject>
    ): SwiftCodeProject? {
        if (codeProjects.isEmpty()) return null
        val lower = target.lowercase(Locale.ROOT)
        if (lower.contains("last") || lower.contains("latest") || lower.contains("recent") || lower.contains("current") || isPronounTarget(lower)) {
            val byCtx = context.lastOpenedProjectId?.let { id -> codeProjects.firstOrNull { it.id == id } }
            return byCtx ?: codeProjects.maxByOrNull { it.updatedAt }
        }
        val candidates = codeProjects.map { FuzzyCandidate(it.title, it.id, "project", 0.0) }
        val res = SwiftSemanticDictionary.fuzzyMatch(target, candidates)
        return res.bestMatch?.identifier?.let { id -> codeProjects.firstOrNull { it.id == id } }
    }

    private fun resolvePairedDevice(lower: String, devices: List<SwiftPairedDevice>): SwiftPairedDevice? {
        if (devices.isEmpty()) return null
        return devices.firstOrNull { lower.contains(it.deviceName.lowercase(Locale.ROOT)) }
            ?: devices.firstOrNull { it.isOnline }
            ?: devices.first()
    }

    private fun cleanAppTargetPhrase(raw: String): String {
        return raw
            .replace(Regex("\\s+(?:on|to)\\s+(?:all\\s+(?:three|3|my)?\\s*(?:phones|devices)|(?:first|1st|second|2nd|third|3rd|fourth|gaming|backup)\\s+phone|phone\\s+(?:1|2|3|4|one|two|three)).*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+on\\s+my\\s+(?:pc|computer|phone|laptop|device).*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+(?:app|application|program|please|now)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^(?:the\\s+)?app\\s+", RegexOption.IGNORE_CASE), "")
            .trim(' ', '.', '!', '?')
    }

    private fun extractInstalledQuery(remainder: String): String {
        return remainder
            .replace(Regex("^(?:if|whether|is|are)\\s+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+is\\s+installed.*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+installed.*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+on\\s+my\\s+(?:phone|device|pc).*$", RegexOption.IGNORE_CASE), "")
            .trim(' ', '.', '!', '?')
    }

    private fun extractImageSearchQuery(remainder: String): String {
        return remainder
            .replace(Regex("^(?:me\\s+)?(?:an?\\s+|some\\s+)?(?:web\\s+|online\\s+|real\\s+|ai\\s+)?(?:images?|pictures?|photos?|pics?|wallpapers?|diagrams?|charts?)\\s*(?:of|about|for|showing)?\\s*", RegexOption.IGNORE_CASE), "")
            .trim(' ', '.', '!', '?')
    }

    private fun isPronounTarget(lower: String): Boolean {
        val norm = lower.trim(' ', '.', '!', '?')
        return norm in setOf(
            "", "it", "this", "that", "those", "them",
            "the previous one", "previous one", "the last one", "last one",
            "the one we discussed", "one we discussed",
            "the one i opened earlier", "one i opened earlier",
            "this for me", "that for me"
        )
    }

    private fun resolvePronounLabel(raw: String, context: SwiftActionContextSnapshot): String {
        return when {
            isPronounTarget(raw.lowercase(Locale.ROOT)) ->
                context.lastImage?.title ?: context.lastFileName ?: context.lastOpenedProjectTitle ?: context.lastOpenedAppName ?: ""
            else -> raw
        }
    }
}
