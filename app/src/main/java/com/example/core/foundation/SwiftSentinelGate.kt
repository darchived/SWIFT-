package com.example.core.foundation

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class SentinelRiskLevel(val label: String) {
    LOW("Low"),
    MEDIUM("Medium"),
    HIGH("High"),
    CRITICAL("Critical")
}

enum class GrantLifetime(val ms: Long) {
    ONCE(60_000L),
    SESSION(4 * 60 * 60_000L),
    TIMED_15M(15 * 60_000L)
}

enum class SentinelDecision {
    ALLOW,
    NEED_APPROVAL,
    DENY
}

data class SentinelGrant(
    val id: String = UUID.randomUUID().toString(),
    val toolId: String,
    val targetScope: String,
    val conversationId: String,
    val lifetime: GrantLifetime,
    val grantedAtMs: Long = System.currentTimeMillis(),
    val expiresAtMs: Long = System.currentTimeMillis() + lifetime.ms,
    var usesRemaining: Int = if (lifetime == GrantLifetime.ONCE) 1 else Int.MAX_VALUE
) {
    fun isValid(nowMs: Long = System.currentTimeMillis()): Boolean =
        nowMs <= expiresAtMs && usesRemaining > 0
}

data class SentinelAuditEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestampMs: Long = System.currentTimeMillis(),
    val toolId: String,
    val target: String,
    val risk: SentinelRiskLevel,
    val decision: SentinelDecision,
    val outcome: String,
    val redactedSecretCount: Int = 0
)

data class SentinelGuardResult(
    val decision: SentinelDecision,
    val risk: SentinelRiskLevel,
    val reason: String,
    val matchedGrant: SentinelGrant? = null
)

/**
 * SWIFT Sentinel Gate (adapted from nanoMuse's Sentinel capability-grant & audit architecture).
 * Evaluates tool risk, enforces scoped capability grants bound to (tool, target, conversation),
 * redacts credentials/secrets from tool outputs & logs, and maintains a persistent audit trail.
 */
object SwiftSentinelGate {

    private const val PREFS_NAME = "swift_sentinel_audit_v1"
    private const val KEY_AUDIT_JSON = "audit_entries"
    private const val MAX_AUDIT_ENTRIES = 120

    private val grants = ConcurrentHashMap<String, SentinelGrant>()
    private val _auditLog = MutableStateFlow<List<SentinelAuditEntry>>(emptyList())
    val auditLog: StateFlow<List<SentinelAuditEntry>> = _auditLog.asStateFlow()

    @Volatile
    private var prefs: SharedPreferences? = null

    private val CRITICAL_TOOLS = setOf(
        "uninstall_app", "remote_lock_pc", "delete_file"
    )
    private val HIGH_RISK_TOOLS = setOf(
        "tap_screen", "click_element", "type_text", "scroll_screen", "navigate_system",
        "run_autonomous_ui_task", "save_file", "run_sandbox_script", "run_macro", "save_macro",
        "send_file_to_pc", "send_pc_command", "compose_sms", "dial_phone",
        "dismiss_notification", "write_clipboard"
    )
    private val MEDIUM_RISK_TOOLS = setOf(
        "open_app", "close_app", "take_screenshot", "start_screen_recording",
        "capture_photo", "record_audio", "get_notifications", "get_location",
        "get_location_history", "read_clipboard", "get_clipboard_history",
        "fetch_webpage", "scan_wifi_networks", "scan_bluetooth_devices", "list_directory"
    )

    private val SECRET_PATTERNS = listOf(
        Regex("AIza[0-9A-Za-z\\-_]{30,}"),
        Regex("sk-[A-Za-z0-9\\-_]{20,}"),
        Regex("ghp_[A-Za-z0-9]{20,}"),
        Regex("github_pat_[A-Za-z0-9_]{20,}"),
        Regex("xox[baprs]-[A-Za-z0-9-]{10,}"),
        Regex("(?i)(bearer\\s+)[A-Za-z0-9\\-._~+/]+=*")
    )

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = p
        _auditLog.value = loadAuditEntries(p)
    }

    fun classifyRisk(toolId: String, target: String = ""): SentinelRiskLevel {
        val normTool = toolId.trim().lowercase()
        val normTarget = target.trim().lowercase()
        if (normTool in CRITICAL_TOOLS ||
            normTarget.contains("factory reset") ||
            normTarget.contains("wipe") ||
            normTarget.contains("format")
        ) {
            return SentinelRiskLevel.CRITICAL
        }
        if (normTool in HIGH_RISK_TOOLS) return SentinelRiskLevel.HIGH
        if (normTool in MEDIUM_RISK_TOOLS) return SentinelRiskLevel.MEDIUM
        return SentinelRiskLevel.LOW
    }

    fun evaluate(
        toolId: String,
        target: String = "*",
        conversationId: String = "default",
        explicitlyConfirmed: Boolean = false
    ): SentinelGuardResult {
        val cleanTool = toolId.trim().lowercase()
        val cleanTarget = normalizeScope(target)
        val risk = classifyRisk(cleanTool, cleanTarget)

        pruneExpiredGrants()

        if (risk == SentinelRiskLevel.CRITICAL && !explicitlyConfirmed) {
            val activeGrant = findGrant(cleanTool, cleanTarget, conversationId)
            if (activeGrant == null) {
                return SentinelGuardResult(
                    decision = SentinelDecision.NEED_APPROVAL,
                    risk = risk,
                    reason = "Critical action '$cleanTool' targeting '$cleanTarget' requires explicit user confirmation."
                )
            }
            return SentinelGuardResult(
                decision = SentinelDecision.ALLOW,
                risk = risk,
                reason = "Approved via active capability grant.",
                matchedGrant = activeGrant
            )
        }

        val activeGrant = findGrant(cleanTool, cleanTarget, conversationId)
        return SentinelGuardResult(
            decision = SentinelDecision.ALLOW,
            risk = risk,
            reason = if (activeGrant != null) "Capability grant verified." else "Permitted under SWIFT policy.",
            matchedGrant = activeGrant
        )
    }

    fun grantCapability(
        toolId: String,
        target: String = "*",
        conversationId: String = "default",
        lifetime: GrantLifetime = GrantLifetime.SESSION
    ): SentinelGrant {
        val grant = SentinelGrant(
            toolId = toolId.trim().lowercase(),
            targetScope = normalizeScope(target),
            conversationId = conversationId,
            lifetime = lifetime
        )
        grants[grantKey(grant.toolId, grant.targetScope, grant.conversationId)] = grant
        return grant
    }

    fun revokeAllGrants() {
        grants.clear()
    }

    fun consumeGrantIfOnce(grant: SentinelGrant?) {
        if (grant == null) return
        if (grant.lifetime == GrantLifetime.ONCE) {
            grant.usesRemaining = (grant.usesRemaining - 1).coerceAtLeast(0)
            if (!grant.isValid()) {
                grants.remove(grantKey(grant.toolId, grant.targetScope, grant.conversationId))
            }
        }
    }

    fun redactSecrets(rawText: String): Pair<String, Int> {
        if (rawText.isBlank()) return rawText to 0
        var out = rawText
        var hits = 0
        for (pattern in SECRET_PATTERNS) {
            out = pattern.replace(out) { match ->
                hits++
                val prefix = if (match.groupValues.size > 1 && match.groupValues[1].isNotEmpty()) match.groupValues[1] else ""
                "$prefix[REDACTED_SECRET]"
            }
        }
        return out to hits
    }

    fun recordAudit(
        toolId: String,
        target: String,
        risk: SentinelRiskLevel,
        decision: SentinelDecision,
        rawOutcome: String
    ): SentinelAuditEntry {
        val (redactedOutcome, secretHits) = redactSecrets(rawOutcome)
        val entry = SentinelAuditEntry(
            toolId = toolId,
            target = target.take(120),
            risk = risk,
            decision = decision,
            outcome = redactedOutcome.take(400),
            redactedSecretCount = secretHits
        )
        val updated = (listOf(entry) + _auditLog.value).take(MAX_AUDIT_ENTRIES)
        _auditLog.value = updated
        prefs?.let { saveAuditEntries(it, updated) }
        return entry
    }

    private fun findGrant(toolId: String, scope: String, convId: String): SentinelGrant? {
        val candidates = listOf(
            grantKey(toolId, scope, convId),
            grantKey(toolId, "*", convId),
            grantKey(toolId, scope, "*"),
            grantKey(toolId, "*", "*")
        )
        val now = System.currentTimeMillis()
        for (key in candidates) {
            val g = grants[key]
            if (g != null && g.isValid(now)) return g
        }
        return null
    }

    private fun pruneExpiredGrants() {
        val now = System.currentTimeMillis()
        grants.entries.removeIf { !it.value.isValid(now) }
    }

    private fun normalizeScope(target: String): String =
        target.trim().lowercase().ifBlank { "*" }.take(96)

    private fun grantKey(toolId: String, scope: String, convId: String): String =
        "$toolId::$scope::$convId"

    private fun loadAuditEntries(p: SharedPreferences): List<SentinelAuditEntry> {
        val raw = p.getString(KEY_AUDIT_JSON, "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        SentinelAuditEntry(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            timestampMs = o.optLong("ts", System.currentTimeMillis()),
                            toolId = o.optString("tool", ""),
                            target = o.optString("target", ""),
                            risk = runCatching { SentinelRiskLevel.valueOf(o.optString("risk", "LOW")) }.getOrDefault(SentinelRiskLevel.LOW),
                            decision = runCatching { SentinelDecision.valueOf(o.optString("decision", "ALLOW")) }.getOrDefault(SentinelDecision.ALLOW),
                            outcome = o.optString("outcome", ""),
                            redactedSecretCount = o.optInt("redactions", 0)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveAuditEntries(p: SharedPreferences, entries: List<SentinelAuditEntry>) {
        val arr = JSONArray()
        entries.take(MAX_AUDIT_ENTRIES).forEach { e ->
            arr.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("ts", e.timestampMs)
                    put("tool", e.toolId)
                    put("target", e.target)
                    put("risk", e.risk.name)
                    put("decision", e.decision.name)
                    put("outcome", e.outcome)
                    put("redactions", e.redactedSecretCount)
                }
            )
        }
        p.edit().putString(KEY_AUDIT_JSON, arr.toString()).apply()
    }
}
