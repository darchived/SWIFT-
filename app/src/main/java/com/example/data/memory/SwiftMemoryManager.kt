package com.example.data.memory

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class MemoryRecord(
    val id: String = UUID.randomUUID().toString(),
    val key: String,
    val value: String,
    val category: String = "PREFERENCE", // PREFERENCE, PROJECT, PERSONAL, CONTEXT
    val createdAt: Long = System.currentTimeMillis()
)

data class MemoryChange(
    val id: String = UUID.randomUUID().toString(),
    val action: String, // ADD, UPDATE, FORGET, CLEAR, IMPORT
    val summary: String,
    val beforeSnapshot: List<MemoryRecord>,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Enterprise Long-Term Memory Engine for SWIFT (upgraded with nanoMuse ranked bigram recall & undo log).
 * Stores structured preferences, project notes, and learned facts persistently.
 * Injects recalled memories into AI prompts to enable persistent personal knowledge.
 */
class SwiftMemoryManager(context: Context) {

    private val appContext: Context = context.applicationContext

    companion object {
        private const val TAG = "SwiftMemoryManager"
        private const val PREFS_PREFIX = "swift_long_term_memory"
        private const val KEY_MEMORIES_JSON = "memories_records_v1"
        private const val MAX_UNDO_HISTORY = 25

        @Volatile
        private var instance: SwiftMemoryManager? = null

        fun getInstance(context: Context): SwiftMemoryManager {
            return instance ?: synchronized(this) {
                instance ?: SwiftMemoryManager(context.applicationContext).also { instance = it }
            }
        }

        fun prefsNameFor(userId: String?): String {
            val clean = userId?.trim()?.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            return if (clean.isNullOrBlank()) "${PREFS_PREFIX}_guest" else "${PREFS_PREFIX}_$clean"
        }

        fun wipeUser(context: Context, userId: String) {
            if (userId.isBlank()) return
            val name = prefsNameFor(userId)
            val appCtx = context.applicationContext
            appCtx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().apply()
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                try {
                    appCtx.deleteSharedPreferences(name)
                } catch (_: Exception) {
                }
            }
            instance?.let { active ->
                if (active.activeUserId == userId) {
                    active.bindToUser(null)
                }
            }
        }

        /**
         * Word + CJK character bigram tokenizer (adapted from nanoMuse `memory/store.py`).
         */
        fun tokenizeWithBigrams(text: String): Set<String> {
            val lower = text.lowercase()
            val words = Regex("[\\p{L}\\p{Nd}_]{2,}").findAll(lower).map { it.value }.toMutableSet()
            val cjkChars = lower.filter { ch -> Character.UnicodeBlock.of(ch) == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS }
            for (i in 0 until (cjkChars.length - 1)) {
                words.add(cjkChars.substring(i, i + 2))
            }
            return words
        }
    }

    @Volatile
    private var activeUserId: String? = null
    private var prefs: SharedPreferences = appContext.getSharedPreferences(prefsNameFor(null), Context.MODE_PRIVATE)

    private val _memories = MutableStateFlow<List<MemoryRecord>>(emptyList())
    val memories: StateFlow<List<MemoryRecord>> = _memories.asStateFlow()

    private val changeHistory = mutableListOf<MemoryChange>()
    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()
    private val _lastChangeSummary = MutableStateFlow<String?>(null)
    val lastChangeSummary: StateFlow<String?> = _lastChangeSummary.asStateFlow()

    init {
        loadMemories()
    }

    @Synchronized
    fun bindToUser(userId: String?) {
        val clean = userId?.trim()?.takeIf { it.isNotBlank() }
        if (clean == activeUserId && _memories.value.isNotEmpty()) return
        activeUserId = clean
        changeHistory.clear()
        _canUndo.value = false
        _lastChangeSummary.value = null
        prefs = appContext.getSharedPreferences(prefsNameFor(clean), Context.MODE_PRIVATE)
        loadMemories()
    }

    fun getBoundUserId(): String? = activeUserId

    private fun recordUndoSnapshot(action: String, summary: String, before: List<MemoryRecord>) {
        changeHistory.add(MemoryChange(action = action, summary = summary, beforeSnapshot = before.toList()))
        while (changeHistory.size > MAX_UNDO_HISTORY) {
            changeHistory.removeAt(0)
        }
        _canUndo.value = changeHistory.isNotEmpty()
        _lastChangeSummary.value = summary
    }

    private fun loadMemories() {
        try {
            val jsonStr = prefs.getString(KEY_MEMORIES_JSON, "[]") ?: "[]"
            val array = JSONArray(jsonStr)
            val list = mutableListOf<MemoryRecord>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                list.add(
                    MemoryRecord(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        key = obj.optString("key", "General"),
                        value = obj.optString("value", ""),
                        category = obj.optString("category", "PREFERENCE"),
                        createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                    )
                )
            }
            _memories.value = list
        } catch (e: Exception) {
            Log.e(TAG, "Error loading memories: ${e.message}")
            _memories.value = emptyList()
        }
    }

    private fun saveToDisk(list: List<MemoryRecord>) {
        try {
            val array = JSONArray()
            list.forEach { mem ->
                val obj = JSONObject().apply {
                    put("id", mem.id)
                    put("key", mem.key)
                    put("value", mem.value)
                    put("category", mem.category)
                    put("createdAt", mem.createdAt)
                }
                array.put(obj)
            }
            prefs.edit().putString(KEY_MEMORIES_JSON, array.toString()).apply()
            _memories.value = list
        } catch (e: Exception) {
            Log.e(TAG, "Error saving memories: ${e.message}")
        }
    }

    @Synchronized
    fun replaceAll(records: List<MemoryRecord>) {
        saveToDisk(records.sortedByDescending { it.createdAt })
    }

    /**
     * Store or update a persistent memory fact or preference
     */
    @Synchronized
    fun remember(key: String, value: String, category: String = "PREFERENCE"): MemoryRecord {
        val before = _memories.value.toList()
        val currentList = before.toMutableList()
        val existingIndex = currentList.indexOfFirst {
            it.key.equals(key.trim(), ignoreCase = true) ||
                it.value.contains(key.trim(), ignoreCase = true)
        }

        val record = if (existingIndex != -1) {
            val updated = currentList[existingIndex].copy(value = value.trim(), category = category)
            currentList[existingIndex] = updated
            recordUndoSnapshot("UPDATE", "Updated '${updated.key}'", before)
            updated
        } else {
            val newRecord = MemoryRecord(
                id = UUID.randomUUID().toString(),
                key = key.trim(),
                value = value.trim(),
                category = category
            )
            currentList.add(0, newRecord)
            recordUndoSnapshot("ADD", "Saved '${newRecord.key}'", before)
            newRecord
        }

        saveToDisk(currentList)
        Log.i(TAG, "Memory stored: '${record.key}' -> '${record.value}'")
        return record
    }

    /**
     * Recall memories relevant to a query or conversational context
     */
    fun recall(query: String): List<MemoryRecord> {
        val lower = query.lowercase().trim()
        val all = _memories.value
        if (lower.isBlank() || lower.contains("all") || lower.contains("everything")) {
            return all
        }
        return recallRanked(query, limit = all.size.coerceAtLeast(1)).ifEmpty {
            all.filter { mem ->
                lower.contains(mem.key.lowercase()) ||
                    lower.contains(mem.value.lowercase()) ||
                    mem.key.lowercase().contains(lower) ||
                    mem.value.lowercase().contains(lower)
            }
        }
    }

    /**
     * Scored lexical + bigram recall (adapted from nanoMuse memory engine) prioritizing most relevant entries.
     */
    fun recallRanked(query: String, limit: Int = 8): List<MemoryRecord> {
        val all = _memories.value
        if (all.isEmpty()) return emptyList()
        val lower = query.lowercase().trim()
        if (lower.isBlank()) return all.take(limit)
        val qTokens = tokenizeWithBigrams(lower)
        val scored = all.mapNotNull { mem ->
            val keyLower = mem.key.lowercase()
            val valLower = mem.value.lowercase()
            var score = 0
            if (lower.contains(keyLower) || keyLower.contains(lower)) score += 6
            if (lower.contains(valLower) || valLower.contains(lower)) score += 4
            if (qTokens.isNotEmpty()) {
                val mTokens = tokenizeWithBigrams("$keyLower $valLower")
                score += qTokens.count { it in mTokens } * 2
            }
            if (score > 0) mem to score else null
        }.sortedByDescending { it.second }.map { it.first }
        return scored.take(limit)
    }

    /**
     * Undo the most recent mutation (add, update, forget, clear, import).
     */
    @Synchronized
    fun undoLastChange(): String? {
        if (changeHistory.isEmpty()) return null
        val last = changeHistory.removeAt(changeHistory.size - 1)
        saveToDisk(last.beforeSnapshot)
        _canUndo.value = changeHistory.isNotEmpty()
        _lastChangeSummary.value = changeHistory.lastOrNull()?.summary
        return "Undid: ${last.summary}"
    }

    /**
     * Export current memories as portable JSON.
     */
    fun exportMemoriesJson(): String {
        val arr = JSONArray()
        _memories.value.forEach { m ->
            arr.put(
                JSONObject().apply {
                    put("id", m.id)
                    put("key", m.key)
                    put("value", m.value)
                    put("category", m.category)
                    put("createdAt", m.createdAt)
                }
            )
        }
        return JSONObject().apply {
            put("product", "SWIFT")
            put("schema", "swift-memory-v1")
            put("count", _memories.value.size)
            put("memories", arr)
        }.toString(2)
    }

    /**
     * Import portable JSON memories (merges cleanly and supports Undo).
     */
    @Synchronized
    fun importMemoriesJson(rawJson: String): Int {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return 0
        val arr = root.optJSONArray("memories") ?: return 0
        val before = _memories.value.toList()
        val merged = before.toMutableList()
        var imported = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val k = o.optString("key").trim()
            val v = o.optString("value").trim()
            val cat = o.optString("category", "PREFERENCE").trim().ifBlank { "PREFERENCE" }
            if (k.isNotBlank() && v.isNotBlank()) {
                val idx = merged.indexOfFirst { it.key.equals(k, ignoreCase = true) }
                val rec = MemoryRecord(
                    id = o.optString("id", UUID.randomUUID().toString()).ifBlank { UUID.randomUUID().toString() },
                    key = k,
                    value = v,
                    category = cat,
                    createdAt = o.optLong("createdAt", System.currentTimeMillis())
                )
                if (idx >= 0) merged[idx] = rec else merged.add(0, rec)
                imported++
            }
        }
        if (imported > 0) {
            recordUndoSnapshot("IMPORT", "Imported $imported memory item(s)", before)
            saveToDisk(merged)
        }
        return imported
    }

    /**
     * Remove a specific memory by ID
     */
    @Synchronized
    fun forgetById(id: String): Boolean {
        val before = _memories.value.toList()
        val hit = before.firstOrNull { it.id == id } ?: return false
        val currentList = before.toMutableList()
        val removed = currentList.removeAll { it.id == id }
        if (removed) {
            recordUndoSnapshot("FORGET", "Removed '${hit.key}'", before)
            saveToDisk(currentList)
            Log.i(TAG, "Memory removed by id: $id")
        }
        return removed
    }

    /**
     * Remove memories matching a search query or topic
     */
    @Synchronized
    fun forgetByQuery(topic: String): Int {
        val lower = topic.lowercase().trim()
        val before = _memories.value.toList()
        val currentList = before.toMutableList()
        val initialSize = currentList.size
        currentList.removeAll { mem ->
            mem.key.lowercase().contains(lower) ||
                mem.value.lowercase().contains(lower) ||
                lower.contains(mem.key.lowercase())
        }
        val count = initialSize - currentList.size
        if (count > 0) {
            recordUndoSnapshot("FORGET", "Removed $count memory item(s) matching '$topic'", before)
            saveToDisk(currentList)
            Log.i(TAG, "Removed $count memories matching '$topic'")
        }
        return count
    }

    /**
     * Clear all long-term memories for active bound user
     */
    @Synchronized
    fun clearAll() {
        val before = _memories.value.toList()
        if (before.isNotEmpty()) {
            recordUndoSnapshot("CLEAR", "Cleared ${before.size} memory item(s)", before)
        }
        saveToDisk(emptyList())
        Log.i(TAG, "All memories wiped successfully.")
    }

    /**
     * Formats active memories (prioritizing ranked hits for [queryHint] when present) into a compact prompt block.
     */
    fun formatMemoriesForPrompt(queryHint: String? = null, maxItems: Int = 20): String {
        val all = _memories.value
        if (all.isEmpty()) return ""
        val selected = if (!queryHint.isNullOrBlank() && all.size > maxItems) {
            (recallRanked(queryHint, limit = maxItems / 2) + all).distinctBy { it.id }.take(maxItems)
        } else {
            all.take(maxItems)
        }
        val sb = StringBuilder("=== SWIFT LONG-TERM MEMORY (PERSISTENT FACTS & USER PREFERENCES) ===\n")
        selected.forEach { mem ->
            sb.append("- [${mem.category}] ${mem.key}: ${mem.value}\n")
        }
        sb.append("=====================================================================\n")
        return sb.toString()
    }
}
