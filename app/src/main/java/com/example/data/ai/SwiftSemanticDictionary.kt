package com.example.data.ai

import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/**
 * Expandable Semantic Verb Dictionary & Fuzzy Matching Engine for SWIFT.
 * Handles:
 * - 30+ universal action verb families + synonyms + informal phrasing
 * - Question / hypothetical / quoted-text exclusions so questions don't falsely execute actions
 * - Confidence-based Damerau-Levenshtein + token fuzzy matching across apps, files, projects & devices
 */
object SwiftSemanticDictionary {

    enum class VerbFamily(val category: ActionCategory) {
        DO(ActionCategory.AUTOMATION_DEV),
        OPEN(ActionCategory.APP_DEVICE_CONTROL),
        CLOSE(ActionCategory.APP_DEVICE_CONTROL),
        CHECK(ActionCategory.SYSTEM_INFO),
        FIND(ActionCategory.RESEARCH_DISCOVERY),
        SHOW(ActionCategory.RESEARCH_DISCOVERY),
        MAKE(ActionCategory.CREATION_EDITING),
        FIX(ActionCategory.CREATION_EDITING),
        CHANGE(ActionCategory.CREATION_EDITING),
        DELETE(ActionCategory.FILES_STORAGE),
        SAVE(ActionCategory.FILES_STORAGE),
        SEND(ActionCategory.FILES_STORAGE),
        GET(ActionCategory.FILES_STORAGE),
        RUN(ActionCategory.AUTOMATION_DEV),
        STOP(ActionCategory.MEDIA),
        CONTINUE(ActionCategory.AUTOMATION_DEV),
        PLAY(ActionCategory.MEDIA),
        RECORD(ActionCategory.MEDIA),
        INSTALL(ActionCategory.APP_DEVICE_CONTROL),
        CONNECT(ActionCategory.APP_DEVICE_CONTROL),
        ENABLE(ActionCategory.APP_DEVICE_CONTROL),
        DISABLE(ActionCategory.APP_DEVICE_CONTROL),
        MOVE(ActionCategory.FILES_STORAGE),
        WRITE(ActionCategory.CREATION_EDITING),
        READ(ActionCategory.RESEARCH_DISCOVERY),
        TEST(ActionCategory.AUTOMATION_DEV),
        COMPARE(ActionCategory.RESEARCH_DISCOVERY),
        ORGANIZE(ActionCategory.FILES_STORAGE),
        POST(ActionCategory.COMMUNICATION),
        REMIND(ActionCategory.TIME_TASKS),
        INTERACT(ActionCategory.INTERFACE_INTERACTION),
        WINDOW_STATE(ActionCategory.APP_DEVICE_CONTROL),
        POWER_LOCK(ActionCategory.APP_DEVICE_CONTROL),
        GROUP_SESSION(ActionCategory.GROUPS_SESSIONS)
    }

    private val verbAliases = mutableMapOf<String, VerbFamily>()

    // Common ASR misspellings & shorthand aliases for popular apps / targets
    private val appTypoAliases = mutableMapOf(
        "tricktok" to "tiktok",
        "tic tok" to "tiktok",
        "tik tok" to "tiktok",
        "tictok" to "tiktok",
        "spotfy" to "spotify",
        "spotifi" to "spotify",
        "spotfy music" to "spotify",
        "disocrd" to "discord",
        "discrd" to "discord",
        "discor" to "discord",
        "robox" to "roblox",
        "row blocks" to "roblox",
        "rowblocks" to "roblox",
        "roblx" to "roblox",
        "chrom" to "chrome",
        "crome" to "chrome",
        "chrme" to "chrome",
        "youtub" to "youtube",
        "u tube" to "youtube",
        "utube" to "youtube",
        "yt" to "youtube",
        "mincraft" to "minecraft",
        "mine craft" to "minecraft",
        "whats app" to "whatsapp",
        "watsapp" to "whatsapp",
        "whasapp" to "whatsapp",
        "cap cut" to "capcut",
        "capct" to "capcut",
        "instgram" to "instagram",
        "insta" to "instagram",
        "ig" to "instagram",
        "telegran" to "telegram",
        "tg" to "telegram",
        "vscode" to "visual studio code",
        "vs code" to "visual studio code",
        "vsc" to "visual studio code",
        "msedge" to "edge"
    )

    init {
        registerAll(
            VerbFamily.DO,
            "do", "perform", "execute", "carry out", "handle", "complete", "accomplish", "fulfill"
        )
        registerAll(
            VerbFamily.OPEN,
            "open", "opn", "op3n", "launch", "start", "access", "enter", "boot", "fire up", "bring up", "pop open"
        )
        registerAll(
            VerbFamily.CLOSE,
            "close", "exit", "quit", "terminate", "dismiss", "kill", "shut", "end", "force close"
        )
        registerAll(
            VerbFamily.CHECK,
            "check", "chk", "verify", "inspect", "examine", "review", "audit", "status", "is my", "whether", "scan"
        )
        registerAll(
            VerbFamily.FIND,
            "find", "search", "locate", "discover", "look for", "look up", "lookup", "seek", "hunt", "browse"
        )
        registerAll(
            VerbFamily.SHOW,
            "show", "display", "present", "view", "reveal", "pull up", "list"
        )
        registerAll(
            VerbFamily.MAKE,
            "make", "create", "generate", "gen", "build", "produce", "scaffold", "draw", "paint", "render", "design"
        )
        registerAll(
            VerbFamily.FIX,
            "fix", "repair", "debug", "resolve", "correct", "patch", "troubleshoot", "mend"
        )
        registerAll(
            VerbFamily.CHANGE,
            "change", "modify", "edit", "adjust", "update", "set", "tweak", "recolor", "crop", "filter"
        )
        registerAll(
            VerbFamily.DELETE,
            "delete", "del", "remove", "clear", "erase", "wipe", "purge", "format", "factory reset"
        )
        registerAll(
            VerbFamily.SAVE,
            "save", "store", "back up", "backup", "preserve", "bookmark", "archive"
        )
        registerAll(
            VerbFamily.SEND,
            "send", "transfer", "share", "forward", "push", "beam", "upload", "text", "sms", "message", "call", "dial"
        )
        registerAll(
            VerbFamily.GET,
            "get", "fetch", "retrieve", "collect", "grab", "download", "pull", "scrape"
        )
        registerAll(
            VerbFamily.RUN,
            "run", "trigger", "invoke", "automate", "kick off", "evaluate", "eval"
        )
        registerAll(
            VerbFamily.STOP,
            "stop", "halt", "cancel", "abort", "cease"
        )
        registerAll(
            VerbFamily.CONTINUE,
            "continue", "resume", "proceed", "unpause", "keep going"
        )
        registerAll(
            VerbFamily.PLAY,
            "play", "stream", "pause", "skip", "next track", "previous track", "mute", "unmute"
        )
        registerAll(
            VerbFamily.RECORD,
            "record", "capture", "screenshot", "snap"
        )
        registerAll(
            VerbFamily.INSTALL,
            "install", "uninstall", "reinstall", "upgrade"
        )
        registerAll(
            VerbFamily.CONNECT,
            "connect", "disconnect", "pair", "unpair", "link", "unlink", "sync"
        )
        registerAll(
            VerbFamily.ENABLE,
            "enable", "turn on", "activate", "switch on", "allow"
        )
        registerAll(
            VerbFamily.DISABLE,
            "disable", "turn off", "deactivate", "switch off", "block"
        )
        registerAll(
            VerbFamily.MOVE,
            "move", "copy", "duplicate", "rename", "export", "import"
        )
        registerAll(
            VerbFamily.WRITE,
            "write", "draft", "compose", "reply", "type"
        )
        registerAll(
            VerbFamily.READ,
            "read", "extract", "summarize", "tl;dr", "tldr", "speak", "read aloud"
        )
        registerAll(
            VerbFamily.TEST,
            "test", "validate", "diagnose", "benchmark", "ping"
        )
        registerAll(
            VerbFamily.COMPARE,
            "compare", "calculate", "calc", "compute", "convert", "translate"
        )
        registerAll(
            VerbFamily.ORGANIZE,
            "organize", "sort", "filter", "group"
        )
        registerAll(
            VerbFamily.POST,
            "post", "publish", "deploy"
        )
        registerAll(
            VerbFamily.REMIND,
            "remind", "schedule", "track", "notify", "monitor"
        )
        registerAll(
            VerbFamily.INTERACT,
            "click", "tap", "press", "long press", "scroll", "swipe", "drag", "drop",
            "navigate", "navigate back", "navigate home", "go back", "go home", "zoom", "switch window", "select"
        )
        registerAll(
            VerbFamily.WINDOW_STATE,
            "minimize", "maximize", "restore"
        )
        registerAll(
            VerbFamily.POWER_LOCK,
            "lock", "unlock", "restart", "reboot", "shut down", "shutdown", "sleep", "wake"
        )
        registerAll(
            VerbFamily.GROUP_SESSION,
            "join", "leave", "delegate", "merge", "split"
        )
    }

    private fun registerAll(family: VerbFamily, vararg phrases: String) {
        phrases.forEach { verbAliases[it.lowercase(Locale.ROOT)] = family }
    }

    /**
     * Allows runtime expansion of the semantic verb dictionary without modifying core code.
     */
    fun registerCustomVerbAlias(phrase: String, family: VerbFamily) {
        val clean = phrase.trim().lowercase(Locale.ROOT)
        if (clean.isNotBlank()) {
            verbAliases[clean] = family
        }
    }

    fun registerAppAlias(typoOrAlias: String, canonicalName: String) {
        val clean = typoOrAlias.trim().lowercase(Locale.ROOT)
        if (clean.isNotBlank()) {
            appTypoAliases[clean] = canonicalName.trim().lowercase(Locale.ROOT)
        }
    }

    fun normalizeAppQuery(raw: String): String {
        val lower = raw.trim().lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9\\s.+_-]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return appTypoAliases[lower] ?: lower
    }

    data class VerbMatch(
        val family: VerbFamily,
        val matchedPhrase: String,
        val remainder: String
    )

    private val POLITE_PREFIX_REGEX = Regex(
        "^(?:hey\\s+swift|swift|hi\\s+swift|please|pls|plz|kindly|can\\s+you|could\\s+you|would\\s+you|will\\s+you|go\\s+ahead\\s+and|help\\s+me|i\\s+want\\s+you\\s+to|i\\s+need\\s+you\\s+to|i'd\\s+like\\s+you\\s+to|let's|lets)[,\\s]+",
        RegexOption.IGNORE_CASE
    )

    fun stripPolitePrefixes(input: String): String {
        var cur = input.trim()
        repeat(3) {
            val next = cur.replace(POLITE_PREFIX_REGEX, "").trim()
            if (next == cur) return@repeat
            cur = next
        }
        return cur
    }

    /**
     * Detects non-executable informational questions, tutorials, hypothetical scenarios, and quoted text
     * so SWIFT answers naturally instead of misfiring system actions.
     */
    fun isNonExecutableQuestionOrQuote(raw: String): Boolean {
        val trim = raw.trim()
        val lower = trim.lowercase(Locale.ROOT)
        if (trim.length >= 4 && ((trim.startsWith("\"") && trim.endsWith("\"")) || (trim.startsWith("'") && trim.endsWith("'")))) {
            return true
        }
        val quoteMarkers = listOf(
            "someone said \"", "he said \"", "she said \"", "they wrote \"",
            "what does \"", "what does '", "meaning of \""
        )
        if (quoteMarkers.any { lower.contains(it) }) return true

        val nonExecStarts = listOf(
            "how do i ", "how can i ", "how to ", "how does ", "how would ",
            "what is ", "what's ", "what are ", "what does ", "what happens if ", "what if ",
            "why is ", "why does ", "why do ", "why won't ", "why didn't ",
            "when should i ", "should i ", "where can i learn ", "which is better",
            "explain ", "describe ", "tell me about ", "who is ", "who are ",
            "if i ", "if you ", "suppose ", "hypothetically ", "in theory ",
            "could someone ", "is it possible to "
        )
        if (nonExecStarts.any { lower.startsWith(it) }) return true

        // Notice: "Can you check my battery?" IS executable, whereas "Do you know how to check battery?" or "Can you explain open source?" is informational
        if (lower.startsWith("can you explain ") || lower.startsWith("could you explain ") ||
            lower.startsWith("do you know how") || lower.startsWith("can you tell me why") ||
            lower.startsWith("can you describe ")
        ) {
            return true
        }
        // Capability questions ending in '?' like "Can you lock my PC or wipe phones?" vs polite "Can you check my battery?"
        if (lower.startsWith("do you have the ability to ") || lower.startsWith("are you able to ")) {
            return true
        }
        return false
    }

    /**
     * Matches leading or embedded verb phrase from the normalized clause.
     */
    fun detectVerb(clause: String): VerbMatch? {
        var stripped = stripPolitePrefixes(clause)
            .replace(Regex("^(?:just|now|quickly|also|then|and)\\s+", RegexOption.IGNORE_CASE), "")
            .trim()
        if (stripped.isBlank()) return null

        val lower = stripped.lowercase(Locale.ROOT)
        // Check multi-word phrases longest-first
        val sortedKeys = verbAliases.keys.sortedByDescending { it.length }
        for (phrase in sortedKeys) {
            if (lower == phrase) {
                return VerbMatch(verbAliases.getValue(phrase), phrase, "")
            }
            if (lower.startsWith("$phrase ")) {
                val rem = stripped.substring(phrase.length).trim()
                return VerbMatch(verbAliases.getValue(phrase), phrase, rem)
            }
        }

        // Special polite question / predicate patterns ("Is Roblox installed?", "Are my PC and phone paired?", "Where have I been")
        if (lower.startsWith("where have i been")) {
            return VerbMatch(VerbFamily.CHECK, "where have i been", stripped)
        }
        if (lower.startsWith("is ") || lower.startsWith("are ") || lower.startsWith("was ") || lower.startsWith("has ")) {
            if (lower.contains("installed") || lower.contains("connected") || lower.contains("paired") ||
                lower.contains("working") || lower.contains("battery") || lower.contains("online") ||
                lower.contains("charging") || lower.contains("storage")
            ) {
                return VerbMatch(VerbFamily.CHECK, "is", stripped)
            }
        }

        // Handle indirect lead-ins like "I'd like to open Chrome", "Need to check storage", "Want you to send this"
        val wantMatch = Regex("^(?:i\\s+)?(?:want|need|would like|try)\\s+to\\s+(.+)$", RegexOption.IGNORE_CASE).find(stripped)
        if (wantMatch != null) {
            return detectVerb(wantMatch.groupValues[1])
        }

        // Fallback: check first token with small typo tolerance (edit distance <= 1 for length >= 4)
        val firstToken = lower.substringBefore(' ').trim(',', '.', '!', '?')
        if (firstToken.length >= 4) {
            var bestKey: String? = null
            var bestDist = Int.MAX_VALUE
            for (k in verbAliases.keys) {
                if (!k.contains(' ') && abs(k.length - firstToken.length) <= 1) {
                    val d = damerauLevenshtein(firstToken, k)
                    if (d <= 1 && d < bestDist) {
                        bestDist = d
                        bestKey = k
                    }
                }
            }
            if (bestKey != null) {
                val spaceIdx = stripped.indexOf(' ')
                val rem = if (spaceIdx > 0) stripped.substring(spaceIdx + 1).trim() else ""
                return VerbMatch(verbAliases.getValue(bestKey), bestKey, rem)
            }
        }
        return null
    }

    /**
     * Fuzzy matches a query against arbitrary named candidates (apps, files, projects, devices, folders).
     */
    fun fuzzyMatch(query: String, candidates: List<FuzzyCandidate>): FuzzyMatchResult {
        val normalizedRaw = normalizeAppQuery(query)
        if (normalizedRaw.isBlank() || candidates.isEmpty()) {
            return FuzzyMatchResult(query = query, confidence = FuzzyMatchConfidence.NONE)
        }

        val scored = candidates.mapNotNull { candidate ->
            val targetNorm = candidate.displayName.trim().lowercase(Locale.ROOT)
            val idNorm = candidate.identifier.trim().lowercase(Locale.ROOT)
            val score = computeCandidateScore(normalizedRaw, targetNorm, idNorm)
            if (score >= 0.48) candidate.copy(score = score) else null
        }.sortedWith(compareByDescending<FuzzyCandidate> { it.score }.thenBy { it.displayName.length })

        if (scored.isEmpty()) {
            return FuzzyMatchResult(query = query, confidence = FuzzyMatchConfidence.NONE)
        }

        val top = scored.first()
        val closeCompetitors = scored.filter { it.score >= top.score - 0.06 && it.displayName != top.displayName }

        // Multiple strong distinct matches (e.g. "Samsung Notes" & "Google Keep Notes")
        if (closeCompetitors.isNotEmpty() && top.score < 0.98) {
            return FuzzyMatchResult(
                query = query,
                confidence = FuzzyMatchConfidence.MEDIUM,
                bestMatch = top,
                choices = (listOf(top) + closeCompetitors).take(4)
            )
        }

        val confidence = when {
            top.score >= 0.78 -> FuzzyMatchConfidence.HIGH
            top.score >= 0.56 -> FuzzyMatchConfidence.MEDIUM
            else -> FuzzyMatchConfidence.LOW
        }
        return FuzzyMatchResult(
            query = query,
            confidence = confidence,
            bestMatch = top,
            choices = scored.take(4)
        )
    }

    private fun computeCandidateScore(query: String, targetName: String, identifier: String): Double {
        if (query == targetName || query == identifier) return 1.0
        val collapsedQuery = query.replace(" ", "")
        val collapsedTarget = targetName.replace(" ", "")
        if (collapsedQuery == collapsedTarget) return 0.99
        if (targetName.startsWith("$query ") || collapsedTarget.startsWith(collapsedQuery)) {
            val ratio = collapsedQuery.length.toDouble() / collapsedTarget.length.coerceAtLeast(1)
            return (0.74 + 0.22 * ratio).coerceAtMost(0.95)
        }
        if (targetName.contains(query) && query.length >= 3) {
            val ratio = query.length.toDouble() / targetName.length.coerceAtLeast(1)
            return (0.68 + 0.24 * ratio).coerceAtMost(0.92)
        }

        // Token-wise + full-string Damerau-Levenshtein similarity
        val dist = damerauLevenshtein(collapsedQuery, collapsedTarget)
        val maxLen = maxOf(collapsedQuery.length, collapsedTarget.length).coerceAtLeast(1)
        val fullSim = 1.0 - (dist.toDouble() / maxLen)

        val tokenSims = targetName.split(' ', '-', '_').filter { it.isNotBlank() }.map { token ->
            val d = damerauLevenshtein(collapsedQuery, token)
            1.0 - (d.toDouble() / maxOf(collapsedQuery.length, token.length).coerceAtLeast(1))
        }
        val bestTokenSim = tokenSims.maxOrNull() ?: 0.0
        return maxOf(fullSim, bestTokenSim * 0.94)
    }

    fun damerauLevenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val n = a.length
        val m = b.length
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in 0..n) dp[i][0] = i
        for (j in 0..m) dp[0][j] = j
        for (i in 1..n) {
            for (j in 1..m) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var value = min(
                    min(dp[i - 1][j] + 1, dp[i][j - 1] + 1),
                    dp[i - 1][j - 1] + cost
                )
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    value = min(value, dp[i - 2][j - 2] + cost)
                }
                dp[i][j] = value
            }
        }
        return dp[n][m]
    }
}
