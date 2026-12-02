package com.example.system

import com.example.data.ai.ActionEnvironment
import com.example.data.ai.ActionExecutionRecord
import com.example.data.ai.SwiftActionContextSnapshot
import com.example.data.model.ChatImageItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shared singleton tracking recent action execution history, resolved targets,
 * and cross-turn conversation context so both the Main App and Floating Overlay HUD
 * resolve references like "it", "the one I opened earlier", "my last project", etc.
 */
object SwiftActionHistoryStore {

    private const val MAX_RECORDS = 100

    private val _records = MutableStateFlow<List<ActionExecutionRecord>>(emptyList())
    val records: StateFlow<List<ActionExecutionRecord>> = _records.asStateFlow()

    private val _context = MutableStateFlow(SwiftActionContextSnapshot())
    val context: StateFlow<SwiftActionContextSnapshot> = _context.asStateFlow()

    fun recordExecution(record: ActionExecutionRecord) {
        _records.value = (listOf(record) + _records.value).take(MAX_RECORDS)
    }

    fun snapshot(): SwiftActionContextSnapshot = _context.value

    fun updateAppOpened(appName: String, packageName: String? = null, env: ActionEnvironment = ActionEnvironment.ANDROID_PHONE) {
        _context.value = _context.value.copy(
            lastOpenedAppName = appName,
            lastOpenedAppPackage = packageName ?: _context.value.lastOpenedAppPackage,
            lastEnvironment = env
        )
    }

    fun updateProjectContext(projectId: String, title: String, codeSnippet: String? = null) {
        _context.value = _context.value.copy(
            lastOpenedProjectId = projectId,
            lastOpenedProjectTitle = title,
            lastCodeSnippet = codeSnippet ?: _context.value.lastCodeSnippet
        )
    }

    fun updateImageContext(image: ChatImageItem) {
        _context.value = _context.value.copy(
            lastImage = image,
            lastFileName = image.title.ifBlank { _context.value.lastFileName },
            lastFilePath = image.localCachePath ?: _context.value.lastFilePath
        )
    }

    fun updateFileContext(fileName: String?, filePath: String? = null, libraryItemId: String? = null) {
        _context.value = _context.value.copy(
            lastFileName = fileName ?: _context.value.lastFileName,
            lastFilePath = filePath ?: _context.value.lastFilePath,
            lastLibraryItemId = libraryItemId ?: _context.value.lastLibraryItemId
        )
    }

    fun updateDeviceContext(deviceId: String?, deviceName: String?) {
        _context.value = _context.value.copy(
            lastPairedDeviceId = deviceId ?: _context.value.lastPairedDeviceId,
            lastPairedDeviceName = deviceName ?: _context.value.lastPairedDeviceName
        )
    }

    fun updateConversationText(
        userText: String? = null,
        assistantText: String? = null,
        codeSnippet: String? = null,
        searchQuery: String? = null
    ) {
        _context.value = _context.value.copy(
            recentUserMessage = userText ?: _context.value.recentUserMessage,
            recentAssistantMessage = assistantText ?: _context.value.recentAssistantMessage,
            lastCodeSnippet = codeSnippet ?: _context.value.lastCodeSnippet,
            lastSearchQuery = searchQuery ?: _context.value.lastSearchQuery
        )
    }

    fun clearForTesting() {
        _records.value = emptyList()
        _context.value = SwiftActionContextSnapshot()
    }
}
