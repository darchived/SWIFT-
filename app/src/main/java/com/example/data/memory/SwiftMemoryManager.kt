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

/**
 * Enterprise Long-Term Memory Engine for SWIFT.
 * Stores structured preferences, project notes, and learned facts persistently.
 * Injects recalled memories into AI prompts to enable persistent personal knowledge.
 */
class SwiftMemoryManager(context: Context) {

    private val appContext: Context = context.applicationContext

    companion object {
        private const val TAG = "SwiftMemoryManager"
        private const val PREFS_PREFIX = "swift_long_term_memory"
        private const val KEY_MEMORIES_JSON = "memories_records_v1"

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
    }

    @Volatile
    private var activeUserId: String? = null
    private var prefs: SharedPreferences = appContext.getSharedPreferences(prefsNameFor(null), Context.MODE_PRIVATE)

    private val _memories = MutableStateFlow<List<MemoryRecord>>(emptyList())
    val memories: StateFlow<List<MemoryRecord>> = _memories.asStateFlow()

    init {
        loadMemories()
    }

    @Synchronized
    fun bindToUser(userId: String?) {
        val clean = userId?.trim()?.takeIf { it.isNotBlank() }
        if (clean == activeUserId && _memories.value.isNotEmpty()) return
        activeUserId = clean
        prefs = appContext.getSharedPreferences(prefsNameFor(clean), Context.MODE_PRIVATE)
        loadMemories()
    }

    fun getBoundUserId(): String? = activeUserId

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
        val currentList = _memories.value.toMutableList()
        val existingIndex = currentList.indexOfFirst {
            it.key.equals(key.trim(), ignoreCase = true) ||
                it.value.contains(key.trim(), ignoreCase = true)
        }

        val record = if (existingIndex != -1) {
            val updated = currentList[existingIndex].copy(value = value.trim(), category = category)
            currentList[existingIndex] = updated
            updated
        } else {
            val newRecord = MemoryRecord(
                id = UUID.randomUUID().toString(),
                key = key.trim(),
                value = value.trim(),
                category = category
            )
            currentList.add(0, newRecord)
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
        return all.filter { mem ->
            lower.contains(mem.key.lowercase()) ||
                lower.contains(mem.value.lowercase()) ||
                mem.key.lowercase().contains(lower) ||
                mem.value.lowercase().contains(lower)
        }
    }

    /**
     * Remove a specific memory by ID
     */
    @Synchronized
    fun forgetById(id: String): Boolean {
        val currentList = _memories.value.toMutableList()
        val removed = currentList.removeAll { it.id == id }
        if (removed) {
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
        val currentList = _memories.value.toMutableList()
        val initialSize = currentList.size
        currentList.removeAll { mem ->
            mem.key.lowercase().contains(lower) ||
                mem.value.lowercase().contains(lower) ||
                lower.contains(mem.key.lowercase())
        }
        val count = initialSize - currentList.size
        if (count > 0) {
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
        saveToDisk(emptyList())
        Log.i(TAG, "All memories wiped successfully.")
    }

    /**
     * Formats all active memories into a compact prompt context block for Gemini
     */
    fun formatMemoriesForPrompt(): String {
        val all = _memories.value
        if (all.isEmpty()) return ""
        val sb = StringBuilder("=== SWIFT LONG-TERM MEMORY (PERSISTENT FACTS & USER PREFERENCES) ===\n")
        all.forEach { mem ->
            sb.append("- [${mem.category}] ${mem.key}: ${mem.value}\n")
        }
        sb.append("=====================================================================\n")
        return sb.toString()
    }
}
