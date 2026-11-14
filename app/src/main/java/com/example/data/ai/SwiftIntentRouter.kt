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
}

/**
 * High-Precision Intent Classification Engine.
 * Accurately separates standalone wake-word triggers, conversational questions/dialogues,
 * and explicit Android device-control commands without stripping "Swift" from ordinary sentences.
 */
object SwiftIntentRouter {

    private val STANDALONE_WAKE_REGEX = Regex(
        "^(?:hey|hi|ok|okay|yo)?[\\s,]*(swift|swifty|swiftie|swiftee|swiftt)[\\s,!?.]*$",
        RegexOption.IGNORE_CASE
    )

    fun classify(rawPrompt: String): UserIntent {
        val trimmedRaw = rawPrompt.trim()
        if (trimmedRaw.isBlank()) {
            return UserIntent.WakeAcknowledge("swift")
        }

        // 0. Standalone typed or spoken wake-word ("Swift", "Swifty", "Hey Swift", "Hey Swifty")
        // MUST NOT be submitted to Gemini AI as a cloud prompt.
        val standaloneMatch = STANDALONE_WAKE_REGEX.find(trimmedRaw)
        if (standaloneMatch != null) {
            return UserIntent.WakeAcknowledge(standaloneMatch.groupValues[1].lowercase(Locale.ROOT))
        }

        // Strip ONLY leading wake-word prefix or trailing explicit vocative (e.g. "Hey Swift, what's 1+1?" -> "what's 1+1")
        // Preserves "Swift" inside sentences such as "Tell me about Taylor Swift" or "Is Swift fast?".
        var clean = SwiftMicrophoneManager.extractCommandAfterWakeWord(trimmedRaw)
            .trim(' ', '.', '!', '?')

        // Clean repeated consecutive words from speech-to-text stutter (e.g. "what what is" -> "what is")
        clean = clean.replace(Regex("\\b(\\w+)\\s+\\1\\b", RegexOption.IGNORE_CASE), "$1").trim()

        if (clean.isBlank()) {
            return UserIntent.WakeAcknowledge("swift")
        }

        val lower = clean.lowercase(Locale.ROOT)

        // 1. Explicit Open Bar Command
        if (lower == "open bar" || lower == "open the bar" || lower == "open console" || lower == "open interaction console") {
            return UserIntent.OpenBar
        }

        // 2. Questions, Inquiries & Explanations (ALWAYS CONVERSATION)
        // Even if they mention "open", "roblox", "tiktok", "camera", "record"!
        val isExplicitQuestion = lower.startsWith("what is") || lower.startsWith("what's") || lower.startsWith("what are") ||
            lower.startsWith("how do i") || lower.startsWith("how to") || lower.startsWith("how can i") ||
            lower.startsWith("how does") || lower.startsWith("can you explain") || lower.startsWith("explain ") ||
            lower.startsWith("tell me about") || lower.startsWith("who is") || lower.startsWith("who are") ||
            lower.startsWith("why is") || lower.startsWith("why does") || lower.startsWith("why do") ||
            lower.startsWith("is it") || lower.startsWith("is ") || lower.startsWith("are ") ||
            lower.contains("?") || lower.startsWith("do you know")

        if (isExplicitQuestion) {
            return UserIntent.Conversation(clean)
        }

        // 3. Stop Recording
        if (lower == "stop recording" || lower == "stop record" || lower == "end recording" ||
            lower == "stop screen recording" || lower.startsWith("stop recording") || lower.startsWith("stop record")
        ) {
            return UserIntent.StopRecording
        }

        // 4. Start Recording ("SWIFT RECORD THIS", "Record this", "Record screen")
        if (lower == "record this" || lower == "record screen" || lower == "start recording" ||
            lower == "record my screen" || lower == "screen record" || lower == "start screen recording" ||
            lower.startsWith("record this") || lower.startsWith("start recording")
        ) {
            return UserIntent.StartRecording
        }

        // 5. Hardware Flashlight Control
        if (lower.contains("flashlight") || lower.contains("torch")) {
            val turnOff = lower.contains("off") || lower.contains("disable")
            return UserIntent.ToggleFlashlight(!turnOff)
        }

        // 6. System Navigation: Home
        if (lower == "go home" || lower == "take me home" || lower == "home screen" || lower == "minimize everything") {
            return UserIntent.SystemHome
        }

        // 7. Contextual Game / Play Commands:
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

        // 8. Explicit App Launch Commands:
        val isLaunchCommand = lower.startsWith("open ") || lower.startsWith("launch ") ||
            lower.startsWith("start ") || lower.startsWith("run ") ||
            lower.startsWith("can you open ") || lower.startsWith("please open ") ||
            lower.startsWith("could you open ") || lower.startsWith("bring up ")

        if (isLaunchCommand) {
            val appQuery = clean
                .replace(Regex("^(can you open|please open|could you open|open|launch|start|run|bring up)\\s+", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\s+(for me|please|app|game|now)$", RegexOption.IGNORE_CASE), "")
                .trim()

            if (appQuery.isNotBlank()) {
                val formattedName = appQuery.replaceFirstChar { it.uppercase() }
                return UserIntent.LaunchApp(
                    appQuery = appQuery,
                    appName = formattedName,
                    friendlyConfirmation = "Opening $formattedName."
                )
            }
        }

        // 9. Notes & Reminders
        if (lower.startsWith("create note") || lower.startsWith("add note") || lower.startsWith("take note")) {
            val noteContent = clean
                .replace(Regex("^(create note|add note|take note|write note)\\s*(about|that|:)?\\s*", RegexOption.IGNORE_CASE), "")
                .trim()
            return UserIntent.NoteAction(noteContent.ifBlank { "New note from SWIFT" })
        }

        // 10. Default: Conversational Question / Dialogue
        return UserIntent.Conversation(clean)
    }
}
