package com.example.data.ai

import com.example.system.SwiftMicrophoneManager
import java.util.Locale

sealed class UserIntent {
    data class Conversation(val query: String) : UserIntent()
    data class LaunchApp(val appQuery: String, val appName: String, val friendlyConfirmation: String) : UserIntent()
    data class ToggleFlashlight(val turnOn: Boolean) : UserIntent()
    object StartRecording : UserIntent()
    object StopRecording : UserIntent()
    object SystemHome : UserIntent()
    object OpenBar : UserIntent()
    data class WakeAcknowledge(val wakeWord: String) : UserIntent()
    data class NoteAction(val content: String) : UserIntent()
    data class CreateImage(val prompt: String) : UserIntent()
    data class SearchWebImages(val query: String) : UserIntent()
    data class EditImage(val instruction: String) : UserIntent()
    data class FindDeviceImages(val query: String) : UserIntent()
    data class SaveImageToAlbum(val albumName: String) : UserIntent()
    data class WebResearch(val query: String) : UserIntent()
    data class CodingProject(val prompt: String, val languageHint: String? = null) : UserIntent()
    data class MultiStepAutomation(val rawCommand: String) : UserIntent()
    data class UniversalAction(val rawPrompt: String) : UserIntent()
    data class TakeScreenshot(val analyzeAfter: Boolean = false) : UserIntent()
    data class CapturePhoto(val analyzeAfter: Boolean = false) : UserIntent()
    data class RecordAudio(val stop: Boolean = false) : UserIntent()
}

/**
 * SWIFT 3.0 High-Precision Intent Classification Engine.
 * Strictly separates conversational prompts, wake words (including ASR typos like "swiftty"),
 * negative commands ("don't open..."), multi-step automations, 3-way images (create vs search vs edit),
 * live web research, Coding Studio scaffolding, and Android/PC actions.
 */
object SwiftIntentRouter {

    private val STANDALONE_WAKE_REGEX = Regex(
        "^(?:hey|hi|ok|okay|yo|hello)?[\\s,]*(swift|swifty|swiftie|swiftee|swiftt|swiftty|swifttie|swiftyy|swiftey)[\\s,!?.]*$",
        RegexOption.IGNORE_CASE
    )

    private val NEGATIVE_COMMAND_GUARD = Regex(
        "^(?:please\\s+)?(?:do\\s+not|don't|dont|never|stop\\s+trying\\s+to)\\s+(?:open|launch|start|run)\\b",
        RegexOption.IGNORE_CASE
    )

    private val CREATE_IMAGE_REGEX = Regex(
        "^(?:can you|could you|please|pls|would you)?\\s*(?:create|generate|make|draw|paint|design|render|imagine)\\s+(?:me\\s+)?(?:an?\\s+)?(?:ai\\s+)?(?:image|picture|photo|artwork|illustration|drawing|wallpaper|logo|icon|poster)(?:\\s+(?:of|about|with|for|showing))?\\s*(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val DRAW_DIRECT_REGEX = Regex(
        "^(?:can you|could you|please|pls)?\\s*(?:draw|paint)\\s+(?:me\\s+)?(?:an?\\s+)?(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val EDIT_IMAGE_REGEX = Regex(
        "^(?:can you|could you|please|pls)?\\s*(?:edit|modify|filter|recolor|enhance|crop|convert|make|remove)\\s+(?:this|the|my|last|latest)?\\s*(?:image|picture|photo|pic)?\\s*(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val FIND_DEVICE_IMAGE_REGEX = Regex(
        "^(?:can you|could you|please|pls)?\\s*(?:find|search|show|get|locate)\\s+(?:me\\s+)?(?:my\\s+|all\\s+|recent\\s+)?(?:device\\s+|local\\s+|phone\\s+|gallery\\s+)?(?:screenshots?|screen\\s*shots?|photos?|pictures?|images?)(?:\\s+(?:on my phone|on device|on my device|in gallery|from gallery|in my phone))?(?:\\s+(?:of|named|called|with|for|matching)\\s+(.+))?$",
        RegexOption.IGNORE_CASE
    )

    private val SEARCH_WEB_IMAGE_REGEX = Regex(
        "^(?:can you|could you|please|pls)?\\s*(?:search|find|look up|fetch|give me|show me|get me)\\s+(?:some\\s+|for\\s+)?(?:an?\\s+)?(?:web\\s+|online\\s+|real\\s+|internet\\s+)?(?:images?|pictures?|photos?|pics?|wallpapers?|diagrams?|charts?)\\s*(?:of|about|for|showing|from the web)?\\s*(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val SAVE_TO_ALBUM_REGEX = Regex(
        "^(?:can you|could you|please|pls)?\\s*(?:save|move|export|put|add|copy)\\s+(?:this|the|that|last|latest)?\\s*(?:image|picture|photo|pic)?\\s*(?:to|into|in)\\s+(?:my\\s+|the\\s+)?(?:album|gallery|folder|pictures)?\\s*([a-zA-Z0-9_\\- ]*)$",
        RegexOption.IGNORE_CASE
    )

    private val RESEARCH_REGEX = Regex(
        "^(?:can you|could you|please|pls)?\\s*(?:research|search the web(?: for)?|search online(?: for)?|look up(?: online)?|find(?: latest)? news(?: about| on)?|fact check)\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val CODING_PROJECT_REGEX = Regex(
        "^(?:can you|could you|please|pls)?\\s*(?:build|scaffold|create|write|code)\\s+(?:a\\s+|an\\s+)?(?:" +
            "(?:(?:multi-file|complete|full|simple|modern|custom)\\s+)?(?:python|javascript|typescript|html|css|java|kotlin|c\\+\\+|c#|csharp|php|sql|bash|powershell|dart|flutter|go|rust|ruby|swift)\\s+(?:[a-z0-9\\-]+\\s+){0,2}(?:project|app|script|bot|website|api|schema|program|game|tool|cli|utility|service|server|dashboard|portfolio)" +
            "|" +
            "(?:[a-z0-9\\-]+\\s+){0,3}(?:project|app|script|bot|website|api|schema|program|game|tool|cli|utility|service|server)\\s+(?:in|with|using)\\s+(?:python|javascript|typescript|html|css|java|kotlin|c\\+\\+|c#|csharp|php|sql|bash|powershell|dart|flutter|go|rust|ruby|swift)" +
            ")\\b(.*)$",
        RegexOption.IGNORE_CASE
    )

    fun classify(rawPrompt: String): UserIntent {
        val trimmedRaw = rawPrompt.trim()
        if (trimmedRaw.isBlank()) {
            return UserIntent.WakeAcknowledge("swift")
        }

        // 0. Standalone typed or spoken wake-word ("Swift", "Swiftty", "Hey Swift")
        val standaloneMatch = STANDALONE_WAKE_REGEX.find(trimmedRaw)
        if (standaloneMatch != null) {
            return UserIntent.WakeAcknowledge(standaloneMatch.groupValues[1].lowercase(Locale.ROOT))
        }

        val singleCandidate = trimmedRaw.lowercase(Locale.ROOT)
            .replace(Regex("^(?:hey|hi|ok|okay|yo|hello)[\\s,]+"), "")
            .trim(' ', ',', '.', '!', '?')
        if (!singleCandidate.contains(' ') && SwiftMicrophoneManager.isFuzzyWakeToken(singleCandidate)) {
            return UserIntent.WakeAcknowledge(singleCandidate)
        }

        var clean = SwiftMicrophoneManager.extractCommandAfterWakeWord(trimmedRaw)
            .trim(' ', '.', '!', '?')
        clean = clean.replace(Regex("\\b(\\w+)\\s+\\1\\b", RegexOption.IGNORE_CASE), "$1").trim()

        if (clean.isBlank()) {
            return UserIntent.WakeAcknowledge("swift")
        }

        val lower = clean.lowercase(Locale.ROOT)

        // 1. Negative Command Guard ("don't open settings", "do not launch chrome")
        if (NEGATIVE_COMMAND_GUARD.containsMatchIn(lower)) {
            return UserIntent.Conversation(clean)
        }

        // 2. Explicit Open Bar Command
        if (lower == "open bar" || lower == "open the bar" || lower == "open console" || lower == "open interaction console") {
            return UserIntent.OpenBar
        }

        // 3. Explicit Chained Multi-Step Automation
        val universalPreCheck = SwiftUniversalPlanner.planActions(clean)
        if (universalPreCheck.isExecutableAction && universalPreCheck.steps.size > 1) {
            val isClassicAutomation = !lower.contains(",") &&
                !lower.contains("battery") && !lower.contains("microphone") &&
                !lower.contains("library") && !lower.contains("image") &&
                !lower.contains("pc") && !lower.contains("computer") &&
                (lower.contains(" then ") || lower.contains(" and then ") || lower.contains(" after that "))
            return if (isClassicAutomation) {
                UserIntent.MultiStepAutomation(clean)
            } else {
                UserIntent.UniversalAction(clean)
            }
        }
        val hasChainConnector = lower.contains(" then ") || lower.contains(" and then ") || lower.contains(" after that ")
        val isActionHeavyChain = hasChainConnector && (
            lower.contains("open ") || lower.contains("volume") || lower.contains("flashlight") ||
                lower.contains("mute") || lower.contains("lock") || lower.contains("pc") ||
                lower.contains("note") || lower.contains("research ") || lower.contains("steam")
            )
        if (isActionHeavyChain) {
            return UserIntent.MultiStepAutomation(clean)
        }

        // 4. Explicit Save / Move Image to Album Command
        val saveMatch = SAVE_TO_ALBUM_REGEX.find(clean)
        if (saveMatch != null && (lower.contains("image") || lower.contains("picture") || lower.contains("photo") || lower.contains("album") || lower.contains("gallery"))) {
            val rawAlbum = saveMatch.groupValues[1]
                .replace(Regex("\\b(album|folder|please|now)\\b", RegexOption.IGNORE_CASE), "")
                .trim()
            return UserIntent.SaveImageToAlbum(rawAlbum.ifBlank { "SWIFT" })
        }

        // 5. Image Pipelines (Edit vs Device Search vs Create vs Real Web Search)
        val isInformationalQuestion = lower.startsWith("what is") || lower.startsWith("what's") || lower.startsWith("what are") ||
            lower.startsWith("how do i") || lower.startsWith("how to") || lower.startsWith("how can i") ||
            lower.startsWith("how does") || lower.startsWith("why is") || lower.startsWith("why does") ||
            lower.startsWith("why do") || lower.startsWith("explain ")

        if (!isInformationalQuestion) {
            val hasExplicitEditModifier = lower.contains("mono") || lower.contains("black and white") ||
                lower.contains("noir") || lower.contains("filter") || lower.contains("tint") ||
                lower.contains("crop") || lower.contains("contrast") || lower.contains("invert") ||
                lower.contains("edit") || lower.contains("modify") || lower.contains("recolor") ||
                lower.contains("enhance") || lower.contains("this image") || lower.contains("the image") ||
                lower.contains("that image") || lower.contains("this photo") || lower.contains("this picture")
            if (lower.contains("edit this image") || lower.contains("edit image") ||
                lower.contains("apply filter") || lower.contains("make it monochrome") ||
                lower.contains("make monochrome") || lower.contains("black and white") ||
                (hasExplicitEditModifier && EDIT_IMAGE_REGEX.containsMatchIn(clean) &&
                    (lower.contains("image") || lower.contains("photo") || lower.contains("picture") || lower.contains("tint") || lower.contains("crop") || lower.contains("filter")))
            ) {
                return UserIntent.EditImage(clean)
            }

            CREATE_IMAGE_REGEX.find(clean)?.let { m ->
                val prompt = m.groupValues[1].trim()
                if (prompt.isNotBlank()) {
                    return UserIntent.CreateImage(prompt)
                }
            }
            DRAW_DIRECT_REGEX.find(clean)?.let { m ->
                val target = m.groupValues[1].trim()
                if (target.isNotBlank() && !target.startsWith("attention", ignoreCase = true) && !target.startsWith("conclusion", ignoreCase = true)) {
                    return UserIntent.CreateImage(target)
                }
            }

            val isExplicitScreenshotCapture = lower == "screenshot" ||
                lower == "screen shot" ||
                lower == "take screenshot" ||
                lower == "take a screenshot" ||
                lower == "capture screenshot" ||
                lower == "capture a screenshot" ||
                lower == "capture screen" ||
                lower == "capture my screen" ||
                lower == "snap screen" ||
                lower == "screenshot this" ||
                lower == "screenshot my screen" ||
                Regex("^(?:can you|could you|please|pls)?\\s*(?:take|capture|snap|grab|make)\\s+(?:a\\s+)?screen\\s*shot(?:\\s+and\\s+analyze.*|\\s+now)?$", RegexOption.IGNORE_CASE).matches(clean)
            if (isExplicitScreenshotCapture) {
                val analyze = lower.contains("analyze") || lower.contains("explain") || lower.contains("what")
                return UserIntent.TakeScreenshot(analyzeAfter = analyze)
            }

            if (Regex("^(?:can you|could you|please|pls)?\\s*(?:take|capture|snap)\\s+(?:a\\s+)?(?:photo|picture)(?:\\s+with\\s+camera|\\s+now)?$", RegexOption.IGNORE_CASE).matches(clean)) {
                return UserIntent.CapturePhoto(analyzeAfter = lower.contains("analyze"))
            }

            val mentionsDevice = lower.contains("my screenshot") || lower.contains("screenshots") ||
                lower.contains("on my phone") || lower.contains("on device") ||
                lower.contains("on my device") || lower.contains("in gallery") ||
                lower.contains("from gallery") || lower.contains("my photos") ||
                lower.contains("my pictures") || lower.contains("my images")
            if (mentionsDevice) {
                FIND_DEVICE_IMAGE_REGEX.find(clean)?.let { m ->
                    val q = m.groupValues.getOrNull(1).orEmpty().trim()
                    val fallbackQuery = if (lower.contains("screenshot")) "screenshot" else q
                    return UserIntent.FindDeviceImages(fallbackQuery)
                }
                if (lower.contains("screenshot") && (lower.contains("find") || lower.contains("show") || lower.contains("search") || lower.contains("my "))) {
                    return UserIntent.FindDeviceImages("screenshot")
                }
            }

            SEARCH_WEB_IMAGE_REGEX.find(clean)?.let { m ->
                val q = m.groupValues[1].trim()
                if (q.isNotBlank()) {
                    return UserIntent.SearchWebImages(q)
                }
            }
        }

        // 6. Explicit Web Research Command ("research ...", "look up online ...")
        RESEARCH_REGEX.find(clean)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotBlank()) {
                return UserIntent.WebResearch(q)
            }
        }

        // 7. Coding Studio Project Scaffold Command
        if (CODING_PROJECT_REGEX.containsMatchIn(clean) ||
            lower.startsWith("open coding studio") ||
            lower.startsWith("scaffold ")
        ) {
            val langHint = extractLanguageHint(lower)
            return UserIntent.CodingProject(clean, langHint)
        }

        // 7.5 Universal Executable Action Check (above naive '?' filter so "Can you check my battery?" & "Is Roblox installed?" work while questions stay guarded)
        if (!SwiftSemanticDictionary.isNonExecutableQuestionOrQuote(clean) && universalPreCheck.isExecutableAction) {
            val first = universalPreCheck.steps.firstOrNull()
            if (first != null && first.actionId in setOf(
                    CanonicalActionId.CHECK_BATTERY,
                    CanonicalActionId.CHECK_STORAGE,
                    CanonicalActionId.CHECK_NETWORK,
                    CanonicalActionId.CHECK_MICROPHONE,
                    CanonicalActionId.CHECK_PERMISSIONS,
                    CanonicalActionId.CHECK_PC_CONNECTION,
                    CanonicalActionId.CHECK_APP_INSTALLED,
                    CanonicalActionId.CHECK_SYSTEM_SUMMARY,
                    CanonicalActionId.CHECK_UPDATES,
                    CanonicalActionId.CLOSE_APP,
                    CanonicalActionId.OPEN_CODE_PROJECT,
                    CanonicalActionId.FIX_OR_DEBUG_CODE,
                    CanonicalActionId.TRANSFER_TO_DEVICE,
                    CanonicalActionId.SAVE_TO_LIBRARY,
                    CanonicalActionId.CONTROL_VOLUME,
                    CanonicalActionId.CONTROL_MEDIA,
                    CanonicalActionId.DELETE_RESOURCE,
                    CanonicalActionId.STREAM_PHONE_SCREEN,
                    CanonicalActionId.PAIR_DEVICE,
                    CanonicalActionId.OPEN_SCREEN,
                    CanonicalActionId.OPEN_SETTINGS,
                    CanonicalActionId.LIST_APPS,
                    CanonicalActionId.GO_HOME,
                    CanonicalActionId.GET_DEVICE_INFO,
                    CanonicalActionId.GET_LOCATION,
                    CanonicalActionId.GET_NOTIFICATIONS,
                    CanonicalActionId.DISMISS_NOTIFICATION,
                    CanonicalActionId.READ_CLIPBOARD,
                    CanonicalActionId.WRITE_CLIPBOARD,
                    CanonicalActionId.READ_FILE,
                    CanonicalActionId.SAVE_FILE,
                    CanonicalActionId.TAP_SCREEN,
                    CanonicalActionId.SCROLL_SCREEN,
                    CanonicalActionId.TYPE_TEXT,
                    CanonicalActionId.SYSTEM_NAVIGATE,
                    CanonicalActionId.AUTONOMOUS_UI_TASK,
                    CanonicalActionId.UNINSTALL_APP,
                    CanonicalActionId.TAKE_SCREENSHOT,
                    CanonicalActionId.CAPTURE_PHOTO,
                    CanonicalActionId.RECORD_AUDIO,
                    CanonicalActionId.STOP_AUDIO_RECORDING,
                    CanonicalActionId.START_SCREEN_RECORDING,
                    CanonicalActionId.STOP_SCREEN_RECORDING,
                    CanonicalActionId.LOCK_DEVICE,
                    CanonicalActionId.RESTART_OR_SHUTDOWN_DEVICE,
                    CanonicalActionId.SENSITIVE_BLOCKED_OR_CONFIRM
                )
            ) {
                return when (first.actionId) {
                    CanonicalActionId.STOP_SCREEN_RECORDING -> UserIntent.StopRecording
                    CanonicalActionId.START_SCREEN_RECORDING -> UserIntent.StartRecording
                    CanonicalActionId.STOP_AUDIO_RECORDING -> UserIntent.RecordAudio(stop = true)
                    CanonicalActionId.RECORD_AUDIO -> UserIntent.RecordAudio(stop = false)
                    CanonicalActionId.TAKE_SCREENSHOT -> UserIntent.TakeScreenshot(
                        analyzeAfter = lower.contains("analyze") || lower.contains("explain") || lower.contains("what")
                    )
                    CanonicalActionId.CAPTURE_PHOTO -> UserIntent.CapturePhoto(analyzeAfter = lower.contains("analyze"))
                    else -> UserIntent.UniversalAction(clean)
                }
            }
        }

        // 8. Questions & Explanations (ALWAYS CONVERSATION)
        val isExplicitQuestion = lower.startsWith("what is") || lower.startsWith("what's") || lower.startsWith("what are") ||
            lower.startsWith("how do i") || lower.startsWith("how to") || lower.startsWith("how can i") ||
            lower.startsWith("how does") || lower.startsWith("can you explain") || lower.startsWith("explain ") ||
            lower.startsWith("tell me about") || lower.startsWith("who is") || lower.startsWith("who are") ||
            lower.startsWith("why is") || lower.startsWith("why does") || lower.startsWith("why do") ||
            lower.startsWith("is it") || lower.startsWith("is ") || lower.startsWith("are ") ||
            lower.contains("?") || lower.startsWith("do you know")

        if (isExplicitQuestion && !(lower.startsWith("can you open ") || lower.startsWith("could you open "))) {
            return UserIntent.Conversation(clean)
        }

        // 9. Audio & Screen Recording Commands
        if (lower.contains("audio recording") || lower.contains("voice recording") ||
            lower == "record audio" || lower == "record my voice" || lower == "start audio recording" ||
            lower == "stop audio" || lower == "stop voice recording"
        ) {
            val stopAudio = lower.startsWith("stop") || lower.startsWith("end")
            return UserIntent.RecordAudio(stop = stopAudio)
        }
        if (lower == "stop recording" || lower == "stop record" || lower == "end recording" ||
            lower == "stop screen recording" || lower.startsWith("stop recording") || lower.startsWith("stop record")
        ) {
            return UserIntent.StopRecording
        }
        if (lower == "record this" || lower == "record screen" || lower == "start recording" ||
            lower == "record my screen" || lower == "screen record" || lower == "start screen recording" ||
            lower.startsWith("record this") || lower.startsWith("start recording")
        ) {
            return UserIntent.StartRecording
        }

        // 10. Flashlight Control
        if (lower.contains("flashlight") || lower.contains("torch")) {
            val turnOff = lower.contains("off") || lower.contains("disable")
            return UserIntent.ToggleFlashlight(!turnOff)
        }

        // 11. System Navigation: Home
        if (lower == "go home" || lower == "take me home" || lower == "home screen" || lower == "minimize everything") {
            return UserIntent.SystemHome
        }

        // 12. Contextual Game / Play Commands
        val playRegex = Regex(".*(?:let's play|wanna play|want to play)\\s+([a-zA-Z0-9_ ]+?)(?:\\.|!|\\s+open it|$)", RegexOption.IGNORE_CASE)
        val playMatch = playRegex.find(clean)
        if (playMatch != null) {
            val gameTarget = playMatch.groupValues[1].trim()
            if (gameTarget.isNotBlank() && gameTarget.length < 30) {
                return UserIntent.LaunchApp(
                    appQuery = gameTarget,
                    appName = gameTarget.replaceFirstChar { it.uppercase() },
                    friendlyConfirmation = "Opening ${gameTarget.replaceFirstChar { it.uppercase() }}! Let's play."
                )
            }
        }

        // 13. Explicit App Launch Commands (PC/pronoun/project -> UniversalAction; direct local app -> LaunchApp)
        val isLaunchCommand = lower.startsWith("open ") || lower.startsWith("launch ") ||
            lower.startsWith("start ") || lower.startsWith("run ") ||
            lower.startsWith("can you open ") || lower.startsWith("please open ") ||
            lower.startsWith("could you open ") || lower.startsWith("bring up ") ||
            lower.startsWith("access ") || lower.startsWith("enter ")

        if (isLaunchCommand) {
            val isPcOrContextual = lower.contains("on my pc") || lower.contains("on pc") ||
                lower.contains("on my computer") || lower.contains("project") ||
                lower.endsWith(" it") || lower == "open it" || lower.endsWith(" that") || lower.endsWith(" this") ||
                lower.contains("earlier") || lower.contains("previous")
            if (isPcOrContextual) {
                return UserIntent.UniversalAction(clean)
            }
            val appQuery = clean
                .replace(Regex("^(can you open|please open|could you open|open|launch|start|run|bring up|access|enter)\\s+", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\s+(for me|please|app|game|now)$", RegexOption.IGNORE_CASE), "")
                .trim()

            if (appQuery.isNotBlank()) {
                val normalized = SwiftSemanticDictionary.normalizeAppQuery(appQuery)
                val formattedName = normalized.replaceFirstChar { it.uppercase() }
                return UserIntent.LaunchApp(
                    appQuery = normalized,
                    appName = formattedName,
                    friendlyConfirmation = "Opening $formattedName."
                )
            }
        }

        // 14. Notes
        if (lower.startsWith("create note") || lower.startsWith("add note") || lower.startsWith("take note")) {
            val noteContent = clean
                .replace(Regex("^(create note|add note|take note|write note)\\s*(about|that|:)?\\s*", RegexOption.IGNORE_CASE), "")
                .trim()
            return UserIntent.NoteAction(noteContent.ifBlank { "New note from SWIFT" })
        }

        // 14.5 Remaining Universal Action Verbs (e.g., "find me an image", "make me an image", "do this for me", "steam big picture")
        if (!SwiftSemanticDictionary.isNonExecutableQuestionOrQuote(clean) && universalPreCheck.isExecutableAction) {
            val first = universalPreCheck.steps.firstOrNull()
            if (first != null && first.actionId != CanonicalActionId.AI_CONVERSATION_TASK) {
                return UserIntent.UniversalAction(clean)
            }
            if (first?.verbMatched == "do" || first?.verbMatched == "perform" || first?.verbMatched == "handle" || first?.verbMatched == "complete") {
                return UserIntent.UniversalAction(clean)
            }
        }

        // 15. Default: Conversation
        return UserIntent.Conversation(clean)
    }

    private fun extractLanguageHint(lower: String): String? {
        val map = listOf(
            "python" to "python",
            "typescript" to "typescript",
            "javascript" to "javascript",
            "html" to "html",
            "css" to "css",
            "kotlin" to "kotlin",
            "java" to "java",
            "c++" to "cpp",
            "c#" to "csharp",
            "csharp" to "csharp",
            "powershell" to "powershell",
            "bash" to "bash",
            "rust" to "rust",
            "ruby" to "ruby",
            "dart" to "dart",
            "flutter" to "dart",
            "php" to "php",
            "sql" to "sql",
            "go" to "go",
            "swift" to "swift"
        )
        return map.firstOrNull { (k, _) -> lower.contains(k) }?.second
    }
}
