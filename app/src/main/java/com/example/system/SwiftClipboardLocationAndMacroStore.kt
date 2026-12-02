package com.example.system

import android.content.ClipboardManager
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class ClipboardHistoryEntry(
    val text: String,
    val source: String,
    val timestampMs: Long
)

data class LocationHistoryEntry(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val label: String,
    val timestampMs: Long
)

data class SwiftSavedMacro(
    val name: String,
    val commandsRaw: String,
    val createdAtMs: Long,
    val runCount: Int = 0
)

/**
 * Persistent device-local stores for SWIFT 3.2.0:
 * - Clipboard History (with OS primary-clip listener)
 * - Location History (real GPS/network fixes only, zero mock data)
 * - Saved Multi-Step Macros
 */
object SwiftClipboardLocationAndMacroStore {

    private const val PREF_CLIPBOARD = "swift_clipboard_history"
    private const val KEY_CLIPBOARD = "entries_json"
    private const val MAX_CLIPBOARD_ENTRIES = 50

    private const val PREF_LOCATION = "swift_location_history"
    private const val KEY_LOCATION = "entries_json"
    private const val MAX_LOCATION_ENTRIES = 100

    private const val PREF_MACROS = "swift_saved_macros"
    private const val KEY_MACROS = "macros_json"

    private val clipboardHookRegistered = AtomicBoolean(false)
    private val lock = Any()

    fun ensureClipboardListener(context: Context) {
        if (!clipboardHookRegistered.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        runCatching {
            val cm = appCtx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            cm.addPrimaryClipChangedListener {
                runCatching {
                    val clip = cm.primaryClip ?: return@runCatching
                    if (clip.itemCount > 0) {
                        val txt = clip.getItemAt(0).coerceToText(appCtx)?.toString().orEmpty().trim()
                        if (txt.isNotBlank()) {
                            recordClipboardText(appCtx, txt, source = "System Clipboard")
                        }
                    }
                }
            }
        }
    }

    fun recordClipboardText(context: Context, text: String, source: String = "Clipboard") {
        val clean = text.trim()
        if (clean.isBlank()) return
        synchronized(lock) {
            val current = getClipboardHistory(context, MAX_CLIPBOARD_ENTRIES).toMutableList()
            if (current.firstOrNull()?.text == clean) return
            current.removeAll { it.text == clean }
            current.add(0, ClipboardHistoryEntry(text = clean.take(4000), source = source, timestampMs = System.currentTimeMillis()))
            val trimmed = current.take(MAX_CLIPBOARD_ENTRIES)
            val arr = JSONArray()
            trimmed.forEach { e ->
                arr.put(
                    JSONObject().apply {
                        put("text", e.text)
                        put("source", e.source)
                        put("timestampMs", e.timestampMs)
                    }
                )
            }
            context.applicationContext.getSharedPreferences(PREF_CLIPBOARD, Context.MODE_PRIVATE)
                .edit().putString(KEY_CLIPBOARD, arr.toString()).apply()
        }
    }

    fun getClipboardHistory(context: Context, limit: Int = 20): List<ClipboardHistoryEntry> {
        synchronized(lock) {
            val raw = context.applicationContext.getSharedPreferences(PREF_CLIPBOARD, Context.MODE_PRIVATE)
                .getString(KEY_CLIPBOARD, null) ?: return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until minOf(arr.length(), limit.coerceAtLeast(1))) {
                        val o = arr.optJSONObject(i) ?: continue
                        val txt = o.optString("text", "")
                        if (txt.isNotBlank()) {
                            add(
                                ClipboardHistoryEntry(
                                    text = txt,
                                    source = o.optString("source", "Clipboard"),
                                    timestampMs = o.optLong("timestampMs", 0L)
                                )
                            )
                        }
                    }
                }
            }.getOrDefault(emptyList())
        }
    }

    fun clearClipboardHistory(context: Context) {
        synchronized(lock) {
            context.applicationContext.getSharedPreferences(PREF_CLIPBOARD, Context.MODE_PRIVATE)
                .edit().remove(KEY_CLIPBOARD).apply()
        }
    }

    fun formatClipboardHistoryReport(context: Context, limit: Int = 15): String {
        val entries = getClipboardHistory(context, limit)
        if (entries.isEmpty()) {
            return "Clipboard history is empty. Copy text or use write_clipboard/read_clipboard while SWIFT is active to record entries."
        }
        val fmt = SimpleDateFormat("MMM d HH:mm", Locale.US)
        return "Clipboard History (${entries.size} item(s)):\n" + entries.mapIndexed { idx, e ->
            val ts = if (e.timestampMs > 0) fmt.format(Date(e.timestampMs)) else "Recent"
            val preview = e.text.replace('\n', ' ').let { if (it.length > 90) it.take(90) + "…" else it }
            "${idx + 1}. [$ts · ${e.source}] \"$preview\""
        }.joinToString("\n")
    }

    fun recordLocation(
        context: Context,
        latitude: Double,
        longitude: Double,
        accuracyMeters: Float,
        label: String
    ) {
        synchronized(lock) {
            val current = getLocationHistory(context, MAX_LOCATION_ENTRIES).toMutableList()
            val last = current.firstOrNull()
            val now = System.currentTimeMillis()
            // Avoid flooding duplicate identical fixes within 30s
            if (last != null &&
                kotlin.math.abs(last.latitude - latitude) < 0.0001 &&
                kotlin.math.abs(last.longitude - longitude) < 0.0001 &&
                (now - last.timestampMs) < 30_000L
            ) {
                return
            }
            current.add(0, LocationHistoryEntry(latitude, longitude, accuracyMeters, label, now))
            val trimmed = current.take(MAX_LOCATION_ENTRIES)
            val arr = JSONArray()
            trimmed.forEach { e ->
                arr.put(
                    JSONObject().apply {
                        put("lat", e.latitude)
                        put("lon", e.longitude)
                        put("acc", e.accuracyMeters.toDouble())
                        put("label", e.label)
                        put("ts", e.timestampMs)
                    }
                )
            }
            context.applicationContext.getSharedPreferences(PREF_LOCATION, Context.MODE_PRIVATE)
                .edit().putString(KEY_LOCATION, arr.toString()).apply()
        }
    }

    fun getLocationHistory(context: Context, limit: Int = 20): List<LocationHistoryEntry> {
        synchronized(lock) {
            val raw = context.applicationContext.getSharedPreferences(PREF_LOCATION, Context.MODE_PRIVATE)
                .getString(KEY_LOCATION, null) ?: return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until minOf(arr.length(), limit.coerceAtLeast(1))) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            LocationHistoryEntry(
                                latitude = o.optDouble("lat", 0.0),
                                longitude = o.optDouble("lon", 0.0),
                                accuracyMeters = o.optDouble("acc", 0.0).toFloat(),
                                label = o.optString("label", ""),
                                timestampMs = o.optLong("ts", 0L)
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }
    }

    fun clearLocationHistory(context: Context) {
        synchronized(lock) {
            context.applicationContext.getSharedPreferences(PREF_LOCATION, Context.MODE_PRIVATE)
                .edit().remove(KEY_LOCATION).apply()
        }
    }

    fun formatLocationHistoryReport(context: Context, limit: Int = 15): String {
        val entries = getLocationHistory(context, limit)
        if (entries.isEmpty()) {
            return "No location history recorded yet. Ask for current location (with Location permission granted) to start logging GPS fixes."
        }
        val fmt = SimpleDateFormat("MMM d HH:mm", Locale.US)
        return "Location History (${entries.size} real fix(es)):\n" + entries.mapIndexed { idx, e ->
            val ts = if (e.timestampMs > 0) fmt.format(Date(e.timestampMs)) else "Recorded"
            val coords = String.format(Locale.US, "%.5f, %.5f (±%.0fm)", e.latitude, e.longitude, e.accuracyMeters)
            val area = if (e.label.isNotBlank()) "${e.label} · " else ""
            "${idx + 1}. [$ts] $area$coords"
        }.joinToString("\n")
    }

    fun saveMacro(context: Context, name: String, commandsRaw: String): SwiftSavedMacro {
        val cleanName = name.trim().take(60).ifBlank { "macro_${System.currentTimeMillis() % 10000}" }
        val cleanCmds = commandsRaw.trim()
        synchronized(lock) {
            val current = listMacros(context).toMutableList()
            current.removeAll { it.name.equals(cleanName, ignoreCase = true) }
            val created = SwiftSavedMacro(cleanName, cleanCmds, System.currentTimeMillis(), runCount = 0)
            current.add(0, created)
            persistMacros(context, current.take(40))
            return created
        }
    }

    fun getMacro(context: Context, name: String): SwiftSavedMacro? {
        val q = name.trim()
        if (q.isBlank()) return null
        val list = listMacros(context)
        return list.firstOrNull { it.name.equals(q, ignoreCase = true) }
            ?: list.firstOrNull { it.name.contains(q, ignoreCase = true) }
    }

    fun listMacros(context: Context): List<SwiftSavedMacro> {
        synchronized(lock) {
            val raw = context.applicationContext.getSharedPreferences(PREF_MACROS, Context.MODE_PRIVATE)
                .getString(KEY_MACROS, null) ?: return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val name = o.optString("name", "")
                        val cmds = o.optString("commandsRaw", "")
                        if (name.isNotBlank() && cmds.isNotBlank()) {
                            add(
                                SwiftSavedMacro(
                                    name = name,
                                    commandsRaw = cmds,
                                    createdAtMs = o.optLong("createdAtMs", 0L),
                                    runCount = o.optInt("runCount", 0)
                                )
                            )
                        }
                    }
                }
            }.getOrDefault(emptyList())
        }
    }

    fun recordMacroRun(context: Context, name: String) {
        synchronized(lock) {
            val updated = listMacros(context).map { m ->
                if (m.name.equals(name, ignoreCase = true)) m.copy(runCount = m.runCount + 1) else m
            }
            persistMacros(context, updated)
        }
    }

    private fun persistMacros(context: Context, list: List<SwiftSavedMacro>) {
        val arr = JSONArray()
        list.forEach { m ->
            arr.put(
                JSONObject().apply {
                    put("name", m.name)
                    put("commandsRaw", m.commandsRaw)
                    put("createdAtMs", m.createdAtMs)
                    put("runCount", m.runCount)
                }
            )
        }
        context.applicationContext.getSharedPreferences(PREF_MACROS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MACROS, arr.toString()).apply()
    }
}
