package com.example.system

import com.example.data.model.SwiftAutomationPlan
import com.example.data.model.SwiftAutomationStep

/**
 * SWIFT 3.0 Multi-Step Cross-Device Automation Planner.
 * Splits natural chained prompts ("open spotify then set volume to 50 and add note...")
 * into deterministic, reviewable steps, tagging sensitive PC/system commands with
 * explicit confirmation gates before execution.
 */
object SwiftAutomationEngine {

    private val DESTRUCTIVE_KEYWORDS = setOf(
        "shutdown", "shut down", "restart", "reboot", "delete", "erase", "wipe", "format", "lock pc"
    )

    fun parsePlan(rawCommand: String): SwiftAutomationPlan {
        val segments = rawCommand
            .split(Regex("\\s+(?:and then|then|after that)\\s+|\\s*;\\s*", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotBlank() }

        val steps = segments.map { segment ->
            val lower = segment.lowercase()
            val requiresConfirm = DESTRUCTIVE_KEYWORDS.any { lower.contains(it) }
            val category = when {
                lower.contains("volume") || lower.contains("mute") || lower.contains("unmute") -> "volume"
                lower.contains("pause") || lower.contains("play") || lower.contains("next track") -> "media"
                lower.contains("lock") || lower.contains("shutdown") || lower.contains("restart") -> "lock"
                lower.contains("steam") -> "pc"
                lower.contains("pc") || lower.contains("windows") || lower.contains("computer") -> "pc"
                lower.contains("note") -> "note"
                lower.contains("research") || lower.contains("search") -> "research"
                lower.contains("file") || lower.contains("folder") || lower.contains("send ") -> "file"
                else -> "app"
            }
            SwiftAutomationStep(
                title = segment.replaceFirstChar { it.uppercase() }.take(64),
                detail = segment,
                category = category,
                requiresConfirmation = requiresConfirm,
                completed = false,
                statusMessage = if (requiresConfirm) "Confirmation required" else "Ready"
            )
        }
        return SwiftAutomationPlan(
            rawCommand = rawCommand,
            steps = steps
        )
    }
}
