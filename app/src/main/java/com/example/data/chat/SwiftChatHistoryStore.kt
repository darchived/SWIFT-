package com.example.data.chat

import android.content.Context
import android.util.Log
import com.example.data.ai.SwiftAiService
import com.example.data.model.ChatMessage
import com.example.data.model.ChatThread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Unified, crash-safe, user-isolated persistent Chat Thread & History Store shared between
 * the in-app SWIFT Assistant and the Floating Overlay Bar.
 */
class SwiftChatHistoryStore private constructor(private val appContext: Context) {

    companion object {
        private const val TAG = "SwiftChatHistoryStore"
        private const val DEFAULT_FILE_NAME = "swift_chat_threads_v1.json"
        private const val MAX_STORED_THREADS = 100
        private const val MAX_MESSAGES_PER_THREAD = 250

        @Volatile
        private var instance: SwiftChatHistoryStore? = null

        fun getInstance(context: Context): SwiftChatHistoryStore {
            return instance ?: synchronized(this) {
                instance ?: SwiftChatHistoryStore(context.applicationContext).also { instance = it }
            }
        }

        fun defaultWelcomeMessage(): ChatMessage {
            return ChatMessage(
                id = UUID.randomUUID().toString(),
                sender = "swift",
                text = "What's up?",
                timestamp = System.currentTimeMillis()
            )
        }

        fun smartTitleFromPrompt(rawPrompt: String): String {
            val cleaned = rawPrompt.trim()
                .replace(
                    Regex("^(hey\\s+swifty|hey\\s+swift|hi\\s+swift|ok\\s+swift|okay\\s+swift|yo\\s+swift|swifty|swift)[,\\s:]+", RegexOption.IGNORE_CASE),
                    ""
                )
                .replace(Regex("\\s+"), " ")
                .trim()
            if (cleaned.isBlank()) return "New Chat"
            val capped = if (cleaned.length > 42) cleaned.take(40).trimEnd() + "..." else cleaned
            return capped.replaceFirstChar { it.uppercase() }
        }
    }

    private val lock = Any()
    private var activeUserId: String? = null
    private var historyFile: File = File(appContext.filesDir, DEFAULT_FILE_NAME)

    private val _threads = MutableStateFlow<List<ChatThread>>(emptyList())
    val threads: StateFlow<List<ChatThread>> = _threads.asStateFlow()

    private val _deletedThreads = MutableStateFlow<List<ChatThread>>(emptyList())
    val deletedThreads: StateFlow<List<ChatThread>> = _deletedThreads.asStateFlow()

    private val _activeThreadId = MutableStateFlow("")
    val activeThreadId: StateFlow<String> = _activeThreadId.asStateFlow()

    private val _activeThread = MutableStateFlow(ChatThread())
    val activeThread: StateFlow<ChatThread> = _activeThread.asStateFlow()

    private val _activeMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val activeMessages: StateFlow<List<ChatMessage>> = _activeMessages.asStateFlow()

    init {
        loadFromDisk()
    }

    fun bindToUser(userId: String?) {
        synchronized(lock) {
            val sanitized = userId?.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            if (activeUserId == sanitized) return
            activeUserId = sanitized
            historyFile = if (sanitized.isNullOrBlank()) {
                File(appContext.filesDir, DEFAULT_FILE_NAME)
            } else {
                File(appContext.filesDir, "swift_chat_threads_$sanitized.json")
            }
            SwiftAiService.replaceConversationHistory(emptyList())
            loadFromDisk()
        }
    }

    fun reloadFromDisk() {
        loadFromDisk()
    }

    fun replaceThreadsFromSync(threadsList: List<ChatThread>, deletedList: List<ChatThread> = _deletedThreads.value) {
        synchronized(lock) {
            val activeId = _activeThreadId.value
            val resolved = if (threadsList.isEmpty()) listOf(createEmptyThreadObject("app")) else threadsList
            _deletedThreads.value = deletedList
            publishAndSaveLocked(resolved, activeId, persist = true)
            syncAiContextLocked(_activeThreadId.value)
        }
    }

    private fun loadFromDisk() {
        synchronized(lock) {
            val loadedThreads = mutableListOf<ChatThread>()
            val loadedDeleted = mutableListOf<ChatThread>()
            var savedActiveId = ""
            try {
                if (historyFile.exists()) {
                    val raw = historyFile.readText(Charsets.UTF_8)
                    if (raw.isNotBlank()) {
                        val root = JSONObject(raw)
                        savedActiveId = root.optString("activeThreadId", "")
                        val arr = root.optJSONArray("threads") ?: JSONArray()
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            parseThread(obj)?.let { loadedThreads.add(it) }
                        }
                        val delArr = root.optJSONArray("deletedThreads") ?: JSONArray()
                        for (i in 0 until delArr.length()) {
                            val obj = delArr.optJSONObject(i) ?: continue
                            parseThread(obj)?.let { loadedDeleted.add(it) }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not load chat history cleanly: ${e.message}")
            }

            _deletedThreads.value = loadedDeleted
            if (loadedThreads.isEmpty()) {
                val initial = createEmptyThreadObject("app")
                loadedThreads.add(initial)
                savedActiveId = initial.id
                publishAndSaveLocked(loadedThreads, savedActiveId, persist = true)
            } else {
                val resolvedActive = if (loadedThreads.any { it.id == savedActiveId }) {
                    savedActiveId
                } else {
                    loadedThreads.maxByOrNull { it.updatedAt }!!.id
                }
                publishAndSaveLocked(loadedThreads, resolvedActive, persist = false)
            }
            syncAiContextLocked(_activeThreadId.value)
        }
    }

    private fun createEmptyThreadObject(source: String): ChatThread {
        val now = System.currentTimeMillis()
        return ChatThread(
            id = UUID.randomUUID().toString(),
            title = "New Chat",
            messages = listOf(defaultWelcomeMessage()),
            createdAt = now,
            updatedAt = now,
            source = source
        )
    }

    fun getActiveThread(): ChatThread {
        synchronized(lock) { return _activeThread.value }
    }

    fun createNewThread(source: String = "app"): ChatThread {
        synchronized(lock) {
            val current = _threads.value.firstOrNull { it.id == _activeThreadId.value }
            if (current != null && current.messages.none { it.sender == "user" }) {
                syncAiContextLocked(current.id)
                return current
            }
            val newThread = createEmptyThreadObject(source)
            val updatedList = (listOf(newThread) + _threads.value).take(MAX_STORED_THREADS)
            publishAndSaveLocked(updatedList, newThread.id, persist = true)
            syncAiContextLocked(newThread.id)
            return newThread
        }
    }

    fun selectThread(threadId: String): ChatThread? {
        synchronized(lock) {
            val found = _threads.value.firstOrNull { it.id == threadId } ?: return null
            publishAndSaveLocked(_threads.value, found.id, persist = true)
            syncAiContextLocked(found.id)
            return found
        }
    }

    fun renameThread(threadId: String, newTitle: String): Boolean {
        val clean = newTitle.trim()
        if (clean.isBlank()) return false
        synchronized(lock) {
            val list = _threads.value.toMutableList()
            val idx = list.indexOfFirst { it.id == threadId }
            if (idx < 0) return false
            list[idx] = list[idx].copy(title = clean, updatedAt = System.currentTimeMillis())
            publishAndSaveLocked(list, _activeThreadId.value, persist = true)
            return true
        }
    }

    fun deleteThread(threadId: String) {
        synchronized(lock) {
            val target = _threads.value.firstOrNull { it.id == threadId }
            val remaining = _threads.value.filterNot { it.id == threadId }.toMutableList()
            if (target != null) {
                val updatedTrash = (listOf(target.copy(updatedAt = System.currentTimeMillis())) +
                    _deletedThreads.value.filterNot { it.id == threadId }).take(30)
                _deletedThreads.value = updatedTrash
            }
            val nextActiveId = if (_activeThreadId.value == threadId) {
                if (remaining.isEmpty()) {
                    val fresh = createEmptyThreadObject("app")
                    remaining.add(fresh)
                    fresh.id
                } else {
                    remaining.maxByOrNull { it.updatedAt }!!.id
                }
            } else {
                _activeThreadId.value
            }
            publishAndSaveLocked(remaining, nextActiveId, persist = true)
            syncAiContextLocked(nextActiveId)
        }
    }

    fun restoreThread(threadId: String): ChatThread? {
        synchronized(lock) {
            val target = _deletedThreads.value.firstOrNull { it.id == threadId } ?: return null
            val restored = target.copy(updatedAt = System.currentTimeMillis())
            _deletedThreads.value = _deletedThreads.value.filterNot { it.id == threadId }
            val nextList = (listOf(restored) + _threads.value.filterNot { it.id == threadId }).take(MAX_STORED_THREADS)
            publishAndSaveLocked(nextList, restored.id, persist = true)
            syncAiContextLocked(restored.id)
            return restored
        }
    }

    fun searchThreads(query: String): List<ChatThread> {
        val q = query.trim().lowercase()
        if (q.isBlank()) return _threads.value
        return _threads.value.filter { t ->
            t.title.lowercase().contains(q) ||
                t.messages.any { it.text.lowercase().contains(q) }
        }
    }

    fun appendMessage(threadId: String, message: ChatMessage) {
        synchronized(lock) {
            val list = _threads.value.toMutableList()
            var idx = list.indexOfFirst { it.id == threadId }
            if (idx < 0) {
                idx = list.indexOfFirst { it.id == _activeThreadId.value }
            }
            val targetThread = if (idx >= 0) {
                list[idx]
            } else {
                createEmptyThreadObject("app").also {
                    list.add(0, it)
                    idx = 0
                }
            }

            val uniqueMsg = if (targetThread.messages.any { it.id == message.id }) {
                message.copy(id = UUID.randomUUID().toString())
            } else {
                message
            }

            val updatedMessages = (targetThread.messages + uniqueMsg).takeLast(MAX_MESSAGES_PER_THREAD)
            val newTitle = if (
                targetThread.title == "New Chat" &&
                uniqueMsg.sender == "user" &&
                uniqueMsg.text.isNotBlank()
            ) {
                smartTitleFromPrompt(uniqueMsg.text)
            } else {
                targetThread.title
            }

            val updatedThread = targetThread.copy(
                title = newTitle,
                messages = updatedMessages,
                updatedAt = System.currentTimeMillis()
            )
            list[idx] = updatedThread
            publishAndSaveLocked(list, _activeThreadId.value.ifBlank { updatedThread.id }, persist = true)
        }
    }

    fun updateMessage(
        threadId: String,
        messageId: String,
        persistToDisk: Boolean = true,
        transform: (ChatMessage) -> ChatMessage
    ) {
        synchronized(lock) {
            val list = _threads.value.toMutableList()
            val threadIdx = list.indexOfFirst { it.id == threadId }
            if (threadIdx < 0) return

            val targetThread = list[threadIdx]
            val msgIdx = targetThread.messages.indexOfFirst { it.id == messageId }
            if (msgIdx < 0) return

            val updatedMessages = targetThread.messages.toMutableList()
            updatedMessages[msgIdx] = transform(updatedMessages[msgIdx])

            val updatedThread = targetThread.copy(
                messages = updatedMessages,
                updatedAt = if (persistToDisk) System.currentTimeMillis() else targetThread.updatedAt
            )
            list[threadIdx] = updatedThread
            publishAndSaveLocked(list, _activeThreadId.value, persist = persistToDisk)
        }
    }

    private fun publishAndSaveLocked(
        threadsList: List<ChatThread>,
        activeId: String,
        persist: Boolean
    ) {
        val sorted = threadsList.sortedByDescending { it.updatedAt }
        val resolvedActive = sorted.firstOrNull { it.id == activeId }
            ?: sorted.firstOrNull()
            ?: createEmptyThreadObject("app")

        _threads.value = sorted
        _activeThreadId.value = resolvedActive.id
        _activeThread.value = resolvedActive
        _activeMessages.value = resolvedActive.messages

        if (persist) {
            saveToDiskLocked(sorted, _deletedThreads.value, resolvedActive.id)
        }
    }

    private fun syncAiContextLocked(threadId: String) {
        val thread = _threads.value.firstOrNull { it.id == threadId } ?: return
        val pairs = mutableListOf<Pair<String, String>>()
        var pendingUser: String? = null
        for (msg in thread.messages) {
            if (msg.sender == "user" && msg.text.isNotBlank()) {
                pendingUser = msg.text
            } else if (msg.sender == "swift" && pendingUser != null && !msg.isError && msg.text.isNotBlank()) {
                pairs.add(Pair(pendingUser, msg.text))
                pendingUser = null
            }
        }
        SwiftAiService.replaceConversationHistory(pairs.takeLast(8))
    }

    private fun saveToDiskLocked(threadsList: List<ChatThread>, deletedList: List<ChatThread>, activeId: String) {
        try {
            val root = JSONObject().apply {
                put("activeThreadId", activeId)
                put("threads", JSONArray().apply { threadsList.forEach { put(serializeThread(it)) } })
                put("deletedThreads", JSONArray().apply { deletedList.forEach { put(serializeThread(it)) } })
            }
            val tmpFile = File(appContext.filesDir, "${historyFile.name}.tmp")
            tmpFile.writeText(root.toString(), Charsets.UTF_8)
            if (!tmpFile.renameTo(historyFile)) {
                historyFile.writeText(root.toString(), Charsets.UTF_8)
                tmpFile.delete()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed saving chat history to disk: ${e.message}")
        }
    }

    private fun serializeThread(thread: ChatThread): JSONObject {
        val msgsArr = JSONArray()
        thread.messages.forEach { msg ->
            msgsArr.put(
                JSONObject().apply {
                    put("id", msg.id)
                    put("sender", msg.sender)
                    put("text", msg.text)
                    put("timestamp", msg.timestamp)
                    put("isAction", msg.isAction)
                    if (msg.attachedUri != null) put("attachedUri", msg.attachedUri)
                    if (msg.attachedFileName != null) put("attachedFileName", msg.attachedFileName)
                    if (msg.taskSteps.isNotEmpty()) put("taskSteps", JSONArray(msg.taskSteps))
                    put("isTaskPlan", msg.isTaskPlan)
                    put("isError", msg.isError)
                    put("isLocalFallback", msg.isLocalFallback)
                    if (msg.sourceLabel != null) put("sourceLabel", msg.sourceLabel)
                    if (msg.retryPrompt != null) put("retryPrompt", msg.retryPrompt)
                }
            )
        }
        return JSONObject().apply {
            put("id", thread.id)
            put("title", thread.title)
            put("createdAt", thread.createdAt)
            put("updatedAt", thread.updatedAt)
            put("source", thread.source)
            put("messages", msgsArr)
        }
    }

    private fun parseThread(obj: JSONObject): ChatThread? {
        val id = obj.optString("id", "").ifBlank { return null }
        val title = obj.optString("title", "New Chat").ifBlank { "New Chat" }
        val createdAt = obj.optLong("createdAt", System.currentTimeMillis())
        val updatedAt = obj.optLong("updatedAt", createdAt)
        val source = obj.optString("source", "app")
        val msgsArr = obj.optJSONArray("messages") ?: JSONArray()
        val msgs = mutableListOf<ChatMessage>()
        val seenIds = mutableSetOf<String>()
        for (i in 0 until msgsArr.length()) {
            val m = msgsArr.optJSONObject(i) ?: continue
            var msgId = m.optString("id", "").ifBlank { UUID.randomUUID().toString() }
            if (!seenIds.add(msgId)) {
                msgId = UUID.randomUUID().toString()
                seenIds.add(msgId)
            }
            val stepsArr = m.optJSONArray("taskSteps")
            val steps = mutableListOf<String>()
            if (stepsArr != null) {
                for (s in 0 until stepsArr.length()) {
                    steps.add(stepsArr.optString(s, ""))
                }
            }
            msgs.add(
                ChatMessage(
                    id = msgId,
                    sender = m.optString("sender", "swift"),
                    text = m.optString("text", ""),
                    timestamp = m.optLong("timestamp", createdAt),
                    isAction = m.optBoolean("isAction", false),
                    attachedUri = if (m.has("attachedUri") && !m.isNull("attachedUri")) m.optString("attachedUri") else null,
                    attachedFileName = if (m.has("attachedFileName") && !m.isNull("attachedFileName")) m.optString("attachedFileName") else null,
                    taskSteps = steps,
                    isTaskPlan = m.optBoolean("isTaskPlan", false),
                    isError = m.optBoolean("isError", false),
                    isLocalFallback = m.optBoolean("isLocalFallback", false),
                    sourceLabel = if (m.has("sourceLabel") && !m.isNull("sourceLabel")) m.optString("sourceLabel") else null,
                    retryPrompt = if (m.has("retryPrompt") && !m.isNull("retryPrompt")) m.optString("retryPrompt") else null
                )
            )
        }
        return ChatThread(
            id = id,
            title = title,
            messages = if (msgs.isEmpty()) listOf(defaultWelcomeMessage()) else msgs,
            createdAt = createdAt,
            updatedAt = updatedAt,
            source = source
        )
    }
}
