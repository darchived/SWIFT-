package com.example.core.foundation

import org.json.JSONObject

data class ParsedMemoryFence(
    val key: String,
    val value: String,
    val category: String = "PREFERENCE"
)

data class ParsedHoldFence(
    val surface: HoldSurface,
    val reason: String
)

data class ParsedHandoffFence(
    val targetDevice: String,
    val task: String
)

data class SwiftFenceExtractionResult(
    val visibleText: String,
    val memoryDirectives: List<ParsedMemoryFence> = emptyList(),
    val holdDirectives: List<ParsedHoldFence> = emptyList(),
    val handoffDirectives: List<ParsedHandoffFence> = emptyList()
)

/**
 * Parses and strips structured protocol fences (adapted from nanoMuse `nanomuse/fences.py`)
 * so SWIFT can perform memory updates, human holds, and device handoffs invisibly without
 * leaking protocol JSON into user-visible chat bubbles.
 */
object SwiftFoundationFences {

    private const val TAG_MEMORY = "swift-memory"
    private const val TAG_HOLD = "swift-hold"
    private const val TAG_HANDOFF = "swift-handoff"

    private val ALL_TAGS = listOf(TAG_MEMORY, TAG_HOLD, TAG_HANDOFF)

    private fun fenceRegex(tag: String): Regex =
        Regex("```" + Regex.escape(tag) + "[ \\t]*\\r?\\n(.*?)```", setOf(RegexOption.DOT_MATCHES_ALL))

    fun stripPartialOrCompleteFences(rawText: String): String {
        if (!rawText.contains("```swift-")) return rawText
        var out = rawText
        for (tag in ALL_TAGS) {
            out = fenceRegex(tag).replace(out, "")
            val opener = "```$tag"
            val partialCut = out.lastIndexOf(opener)
            if (partialCut != -1) {
                out = out.substring(0, partialCut)
            }
        }
        return out.trimEnd()
    }

    fun extractAndStrip(rawText: String): SwiftFenceExtractionResult {
        if (!rawText.contains("```swift-")) {
            return SwiftFenceExtractionResult(visibleText = rawText)
        }
        val memories = mutableListOf<ParsedMemoryFence>()
        val holds = mutableListOf<ParsedHoldFence>()
        val handoffs = mutableListOf<ParsedHandoffFence>()

        fenceRegex(TAG_MEMORY).findAll(rawText).forEach { m ->
            parseJson(m.groupValues[1])?.let { obj ->
                val k = obj.optString("key").trim()
                val v = obj.optString("value").trim()
                val cat = obj.optString("category", "PREFERENCE").trim().uppercase().ifBlank { "PREFERENCE" }
                if (k.isNotBlank() && v.isNotBlank()) {
                    memories.add(ParsedMemoryFence(k, v, cat))
                }
            }
        }

        fenceRegex(TAG_HOLD).findAll(rawText).forEach { m ->
            parseJson(m.groupValues[1])?.let { obj ->
                val surfStr = obj.optString("surface", "phone_ui").trim().uppercase()
                val surf = when {
                    surfStr.contains("DESKTOP") || surfStr.contains("PC") -> HoldSurface.DESKTOP
                    surfStr.contains("BROWSER") || surfStr.contains("WEB") -> HoldSurface.BROWSER
                    else -> HoldSurface.PHONE_UI
                }
                val reason = obj.optString("reason", "Please complete verification and tap Done.")
                holds.add(ParsedHoldFence(surf, reason))
            }
        }

        fenceRegex(TAG_HANDOFF).findAll(rawText).forEach { m ->
            parseJson(m.groupValues[1])?.let { obj ->
                val target = obj.optString("target", "").trim()
                val task = obj.optString("task", "").trim()
                if (target.isNotBlank() && task.isNotBlank()) {
                    handoffs.add(ParsedHandoffFence(target, task))
                }
            }
        }

        val cleaned = stripPartialOrCompleteFences(rawText)
        return SwiftFenceExtractionResult(
            visibleText = cleaned,
            memoryDirectives = memories,
            holdDirectives = holds,
            handoffDirectives = handoffs
        )
    }

    private fun parseJson(raw: String): JSONObject? =
        runCatching { JSONObject(raw.trim()) }.getOrNull()
}

/**
 * Context Compaction & Turn Budgeting Helper (adapted from nanoMuse `nanomuse/agent/context.py`).
 * Compacts older turns when conversation length approaches context budget while keeping
 * recent turns verbatim.
 */
object SwiftContextFitter {

    fun estimateTokens(text: String): Int = (text.length / 4).coerceAtLeast(1)

    fun compactHistoryTurns(
        turns: List<Pair<String, String>>,
        maxHistoryChars: Int = 6_000,
        keepRecentTurns: Int = 6
    ): String {
        if (turns.isEmpty()) return ""
        val recent = turns.takeLast(keepRecentTurns)
        val older = if (turns.size > keepRecentTurns) turns.dropLast(keepRecentTurns) else emptyList()

        val sb = StringBuilder()
        if (older.isNotEmpty()) {
            sb.append("[Earlier conversation summary: ")
            val snippet = older.takeLast(6).joinToString(" | ") { (u, a) ->
                "User asked '${u.take(48)}' -> SWIFT: '${a.take(64)}'"
            }
            sb.append(snippet.take(maxHistoryChars / 3))
            sb.append("]\n")
        }
        for ((u, a) in recent) {
            val block = "User: ${u.take(800)}\nSWIFT: ${a.take(1200)}\n"
            if (sb.length + block.length > maxHistoryChars) break
            sb.append(block)
        }
        return sb.toString().trim()
    }
}
