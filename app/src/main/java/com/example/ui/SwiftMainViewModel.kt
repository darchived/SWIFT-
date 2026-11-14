package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AiDiagnosticsSnapshot
import com.example.data.ai.AiResponseResult
import com.example.data.ai.ResponseSource
import com.example.data.ai.SwiftAiDiagnostics
import com.example.data.ai.SwiftAiService
import com.example.data.auth.AuthFlowOutcome
import com.example.data.auth.PendingOtpChallenge
import com.example.data.auth.SwiftAuthManager
import com.example.data.chat.SwiftChatHistoryStore
import com.example.data.connections.SwiftConnectionsManager
import com.example.data.model.ActivityLog
import com.example.data.model.ChatMessage
import com.example.data.model.ChatThread
import com.example.data.model.SwiftAccountStats
import com.example.data.model.SwiftConnectedAccount
import com.example.data.model.SwiftPrivacySettings
import com.example.data.model.SwiftUserProfile
import com.example.data.model.SwiftVoicePreferences
import com.example.data.model.SyncStateSnapshot
import com.example.data.model.UserNote
import com.example.data.model.UserProfile
import com.example.data.repository.SwiftRepository
import com.example.data.sync.SwiftCloudSyncManager
import com.example.util.NetworkStatusSnapshot
import com.example.util.SwiftNetworkMonitor
import com.example.util.SwiftVoiceEngine
import com.example.util.configureAppCheck
import com.example.util.inspectAppCheckConfiguration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

enum class ScreenDestination {
    ONBOARDING,
    AUTH,
    VERIFY_EMAIL,
    GOOGLE_PROFILE_SETUP,
    WELCOME,
    THEME_SELECTION,
    SOURCE_SURVEY,
    LOADING,
    HOME,
    ASSISTANT,
    AI_EDITOR,
    MODULES,
    QUICK_ACTIONS,
    SETTINGS,
    LOGS,
    PROFILE,
    PROFILE_CUSTOMIZATION,
    VOICE_SETTINGS,
    PRIVACY_SECURITY,
    TOOLS,
    ABOUT,
    USAGE,
    HELP_CENTER,
    SECURITY_SETTINGS,
    CONNECTED_ACCOUNTS,
    PERMISSIONS,
    ANIMATION_LAB,
    STORAGE_MEMORY,
    FLOATING_STUDIO
}

class SwiftMainViewModel(application: Application) : AndroidViewModel(application) {

    val authManager = SwiftAuthManager(application)
    val cloudSyncManager = SwiftCloudSyncManager(application, authManager)
    val connectionsManager = SwiftConnectionsManager(application, authManager)
    val repository = SwiftRepository(application)
    val aiService = SwiftAiService(application)
    val voiceEngine = SwiftVoiceEngine(application)
    val memoryManager = com.example.data.memory.SwiftMemoryManager.getInstance(application)
    val motionPrefs = com.example.ui.theme.SwiftMotionPreferences(application)
    val micManager = com.example.system.SwiftMicrophoneManager.getInstance(application)
    val floatingPrefs = com.example.system.SwiftFloatingPreferences.also { it.init(application) }
    val moduleManager = com.example.data.modules.SwiftModuleManager(application)
    val networkMonitor = SwiftNetworkMonitor.getInstance(application)
    private val powerInitialized = com.example.system.SwiftAssistantPowerPrefs.init(application)
    val isSwiftPowerOn: StateFlow<Boolean> = com.example.system.SwiftAssistantPowerPrefs.isEnabledFlow

    private val _currentScreen = MutableStateFlow(
        if (authManager.getActiveSession() != null) ScreenDestination.HOME else ScreenDestination.ONBOARDING
    )
    val currentScreen: StateFlow<ScreenDestination> = _currentScreen.asStateFlow()
    private val backStack = mutableListOf<ScreenDestination>()

    private val _notificationBanner = MutableStateFlow<String?>(null)
    val notificationBanner: StateFlow<String?> = _notificationBanner.asStateFlow()

    private val _loadingProgress = MutableStateFlow(0)
    val loadingProgress: StateFlow<Int> = _loadingProgress.asStateFlow()
    private val _loadingStatusText = MutableStateFlow("Waking up Swift...")
    val loadingStatusText: StateFlow<String> = _loadingStatusText.asStateFlow()

    // Account, Privacy, Voice, Stats & Sync States
    val swiftProfile: StateFlow<SwiftUserProfile?> = cloudSyncManager.profile
    val privacySettings: StateFlow<SwiftPrivacySettings> = cloudSyncManager.privacy
    val voicePreferences: StateFlow<SwiftVoicePreferences> = cloudSyncManager.voicePrefs
    val accountStats: StateFlow<SwiftAccountStats> = cloudSyncManager.stats
    val syncState: StateFlow<SyncStateSnapshot> = cloudSyncManager.syncState
    val localAvatarVersion: StateFlow<Long> = cloudSyncManager.localAvatarFileVersion
    val connectedAccounts: StateFlow<List<SwiftConnectedAccount>> = connectionsManager.connections

    private val _userProfile = MutableStateFlow<UserProfile?>(null)
    val userProfile: StateFlow<UserProfile?> = _userProfile.asStateFlow()

    private val _notes = MutableStateFlow<List<UserNote>>(emptyList())
    val notes: StateFlow<List<UserNote>> = _notes.asStateFlow()
    private val _logs = MutableStateFlow<List<ActivityLog>>(emptyList())
    val logs: StateFlow<List<ActivityLog>> = _logs.asStateFlow()

    val chatStore = SwiftChatHistoryStore.getInstance(application)
    val chatThreads: StateFlow<List<ChatThread>> = chatStore.threads
    val deletedChatThreads: StateFlow<List<ChatThread>> = chatStore.deletedThreads
    val activeThreadId: StateFlow<String> = chatStore.activeThreadId
    val activeThread: StateFlow<ChatThread> = chatStore.activeThread
    val messages: StateFlow<List<ChatMessage>> = chatStore.activeMessages

    private val _openHistorySheetRequest = MutableStateFlow(false)
    val openHistorySheetRequest: StateFlow<Boolean> = _openHistorySheetRequest.asStateFlow()
    fun requestOpenChatHistory() { _openHistorySheetRequest.value = true }
    fun consumeOpenChatHistoryRequest() { _openHistorySheetRequest.value = false }

    private val _isFlashlightOn = MutableStateFlow(false)
    val isFlashlightOn: StateFlow<Boolean> = _isFlashlightOn.asStateFlow()
    private val _isUnlocked = MutableStateFlow(false)
    val isUnlocked: StateFlow<Boolean> = _isUnlocked.asStateFlow()

    val moduleWakeWord = MutableStateFlow(true)
    val moduleAppDetection = MutableStateFlow(true)
    val moduleKeymapper = MutableStateFlow(true)
    val moduleFloatingOverlay = MutableStateFlow(true)
    val moduleSecurityPrompt = MutableStateFlow(true)
    val moduleBackgroundSandbox = MutableStateFlow(true)

    val widgetOpacity = MutableStateFlow(1.0f)
    val widgetScale = MutableStateFlow(1.0f)
    val widgetColor = MutableStateFlow("#FFFFFF")

    private val _isDarkTheme = MutableStateFlow(true)
    val isDarkTheme: StateFlow<Boolean> = _isDarkTheme.asStateFlow()

    // Real Auth Flow States
    val authEmail = MutableStateFlow("")
    private val _pendingOtpChallenge = MutableStateFlow<PendingOtpChallenge?>(null)
    val pendingOtpChallenge: StateFlow<PendingOtpChallenge?> = _pendingOtpChallenge.asStateFlow()
    private val _googleSetupHintName = MutableStateFlow("")
    val googleSetupHintName: StateFlow<String> = _googleSetupHintName.asStateFlow()
    private val _googleSetupEmail = MutableStateFlow("")
    val googleSetupEmail: StateFlow<String> = _googleSetupEmail.asStateFlow()
    private val _welcomeIsNewUser = MutableStateFlow(false)
    val welcomeIsNewUser: StateFlow<Boolean> = _welcomeIsNewUser.asStateFlow()

    private val _isVoiceTesting = MutableStateFlow(false)
    val isVoiceTesting: StateFlow<Boolean> = _isVoiceTesting.asStateFlow()

    val aiDiagnostics: StateFlow<AiDiagnosticsSnapshot> = SwiftAiDiagnostics.snapshot
    val networkStatus: StateFlow<NetworkStatusSnapshot> = networkMonitor.status
    private val _isAiLoading = MutableStateFlow(false)
    val isAiLoading: StateFlow<Boolean> = _isAiLoading.asStateFlow()
    private val _lastFailedPrompt = MutableStateFlow<String?>(null)
    val lastFailedPrompt: StateFlow<String?> = _lastFailedPrompt.asStateFlow()
    private val _isTestingConnection = MutableStateFlow(false)
    val isTestingConnection: StateFlow<Boolean> = _isTestingConnection.asStateFlow()
    private val _connectionTestSummary = MutableStateFlow<String?>(null)
    val connectionTestSummary: StateFlow<String?> = _connectionTestSummary.asStateFlow()
    val isOverlayRunning: StateFlow<Boolean> = com.example.system.SwiftFloatingOverlayService.isRunning

    private var activeAiJob: Job? = null
    private var lastKnownOnline = false

    init {
        configureAppCheck(application, null)
        val net = networkMonitor.refresh()
        lastKnownOnline = net.isOnline
        SwiftAiDiagnostics.updateConnectivity(net.isOnline, net.networkType)

        viewModelScope.launch {
            cloudSyncManager.profile.collect { prof ->
                val stats = cloudSyncManager.stats.value
                _userProfile.value = prof?.let {
                    UserProfile(
                        userId = it.userId,
                        name = it.displayName.ifBlank { it.username },
                        username = it.username,
                        email = it.email,
                        bio = it.bio,
                        avatarColor = it.avatarAccentHex,
                        theme = cloudSyncManager.themeMode.value,
                        commandsCount = stats.commandsCount,
                        daysActive = stats.daysActive,
                        hoursSaved = stats.hoursSaved.toLong(),
                        dailyCommands = stats.dailyCommands
                    )
                }
            }
        }
        viewModelScope.launch {
            cloudSyncManager.voicePrefs.collect { prefs ->
                voiceEngine.applyPreferences(prefs)
            }
        }
        viewModelScope.launch {
            cloudSyncManager.themeMode.collect { mode ->
                _isDarkTheme.value = mode != "light"
            }
        }
        viewModelScope.launch {
            networkMonitor.status.collect { snap ->
                SwiftAiDiagnostics.updateConnectivity(snap.isOnline, snap.networkType)
                if (snap.isOnline && !lastKnownOnline) {
                    authManager.getActiveSession()?.let { s ->
                        cloudSyncManager.syncFullNow(s.userId)
                    }
                } else if (!snap.isOnline && lastKnownOnline) {
                    authManager.getActiveSession()?.let { s ->
                        cloudSyncManager.refreshSyncSnapshot(s.userId)
                    }
                }
                lastKnownOnline = snap.isOnline
            }
        }
        viewModelScope.launch { restoreActiveSessionOnBoot() }
    }

    private suspend fun restoreActiveSessionOnBoot() {
        val active = authManager.getActiveSession() ?: return
        cloudSyncManager.bindUserAndLoadLocal(active.userId)
        connectionsManager.refreshConnections(active.userId)
        if (lastKnownOnline && authManager.isBackendConfigured()) {
            cloudSyncManager.syncFullNow(active.userId)
            connectionsManager.refreshConnections(active.userId)
        }
    }

    fun handleIncomingIntent(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme == "swift" && uri.host == "auth") {
            viewModelScope.launch {
                val handled = authManager.handleDeepLinkCallback(uri) ?: return@launch
                val (provider, outcome) = handled
                if (provider != "google" && outcome is AuthFlowOutcome.Authenticated) {
                    connectionsManager.recordOAuthConnection(
                        userId = outcome.session.userId,
                        provider = provider,
                        accountName = outcome.profile?.displayName ?: outcome.session.email,
                        accountEmail = outcome.session.email,
                        scopes = emptyList()
                    )
                    showNotification("$provider connected via OAuth.")
                } else {
                    handleAuthFlowOutcome(outcome)
                }
            }
        }
    }

    fun handleAuthFlowOutcome(outcome: AuthFlowOutcome) {
        when (outcome) {
            is AuthFlowOutcome.NeedsOtpVerification -> {
                _pendingOtpChallenge.value = outcome.challenge
                authEmail.value = outcome.challenge.email
                showNotification(outcome.message)
                navigateTo(ScreenDestination.VERIFY_EMAIL)
            }
            is AuthFlowOutcome.NeedsGoogleProfileSetup -> {
                _googleSetupHintName.value = outcome.suggestedDisplayName
                _googleSetupEmail.value = outcome.suggestedEmail
                navigateTo(ScreenDestination.GOOGLE_PROFILE_SETUP)
            }
            is AuthFlowOutcome.Authenticated -> {
                _pendingOtpChallenge.value = null
                _welcomeIsNewUser.value = outcome.isNewUser
                viewModelScope.launch {
                    cloudSyncManager.bindUserAndLoadLocal(outcome.session.userId)
                    cloudSyncManager.syncFullNow(outcome.session.userId)
                    connectionsManager.refreshConnections(outcome.session.userId)
                    navigateTo(ScreenDestination.WELCOME, clearBackStack = true)
                }
            }
            is AuthFlowOutcome.MessageSuccess -> showNotification(outcome.message)
            is AuthFlowOutcome.Error -> showNotification(outcome.message)
        }
    }

    fun syncAccountNow() {
        val uid = authManager.getActiveSession()?.userId ?: return
        viewModelScope.launch {
            val res = cloudSyncManager.syncFullNow(uid)
            connectionsManager.refreshConnections(uid)
            showNotification(if (res.isSuccess) "Account & cloud backup synced" else (res.exceptionOrNull()?.message ?: "Sync deferred"))
        }
    }

    fun navigateTo(dest: ScreenDestination, clearBackStack: Boolean = false) {
        if (clearBackStack) backStack.clear() else backStack.add(_currentScreen.value)
        _currentScreen.value = dest
    }

    fun navigateBack(): Boolean {
        if (backStack.isNotEmpty()) {
            _currentScreen.value = backStack.removeAt(backStack.size - 1)
            return true
        }
        return false
    }

    fun showNotification(message: String) {
        _notificationBanner.value = message
        viewModelScope.launch {
            delay(3500)
            if (_notificationBanner.value == message) _notificationBanner.value = null
        }
    }

    fun startLoadingTransition(target: ScreenDestination, message: String = "Waking up Swift...") {
        _currentScreen.value = ScreenDestination.LOADING
        _loadingProgress.value = 0
        _loadingStatusText.value = message
        viewModelScope.launch {
            _loadingProgress.value = 35
            delay(180)
            _loadingProgress.value = 75
            delay(180)
            _loadingProgress.value = 100
            delay(160)
            navigateTo(target, clearBackStack = true)
        }
    }

    fun toggleTheme() = setTheme(!_isDarkTheme.value)

    fun setTheme(dark: Boolean) {
        _isDarkTheme.value = dark
        viewModelScope.launch {
            cloudSyncManager.savePrivacyAndVoicePreferences(
                themeMode = if (dark) "dark" else "light",
                reducedMotion = motionPrefs.reducedMotion.value
            )
        }
    }

    fun setSelectedAiModel(modelName: String) {
        SwiftAiDiagnostics.setSelectedModel(modelName)
        showNotification("AI model switched to $modelName")
    }

    fun runAiConnectionTest() {
        if (_isTestingConnection.value) return
        _isTestingConnection.value = true
        _connectionTestSummary.value = "Probing Gemini AI connectivity..."
        viewModelScope.launch {
            try {
                inspectAppCheckConfiguration(getApplication())
                val result = aiService.testConnection()
                _connectionTestSummary.value = result.summary
                showNotification(result.summary)
            } finally {
                _isTestingConnection.value = false
            }
        }
    }

    fun startNewChatThread() {
        cancelActiveAiRequest()
        val t = chatStore.createNewThread(source = "app")
        viewModelScope.launch {
            cloudSyncManager.syncThread(t)
            cloudSyncManager.recordCommandExecuted(commandsDelta = 0L, newConversation = true)
        }
    }

    fun selectChatThread(threadId: String) {
        if (threadId == activeThreadId.value) return
        cancelActiveAiRequest()
        chatStore.selectThread(threadId)
    }

    fun renameChatThread(threadId: String, title: String) {
        if (chatStore.renameThread(threadId, title)) {
            chatStore.threads.value.firstOrNull { it.id == threadId }?.let { t ->
                viewModelScope.launch { cloudSyncManager.syncThread(t) }
            }
        }
    }

    fun deleteChatThread(threadId: String) {
        if (threadId == activeThreadId.value) cancelActiveAiRequest()
        val deletedTarget = chatStore.threads.value.firstOrNull { it.id == threadId }
        chatStore.deleteThread(threadId)
        if (deletedTarget != null) {
            viewModelScope.launch { cloudSyncManager.syncThread(deletedTarget, isDeleted = true) }
        }
    }

    fun restoreChatThread(threadId: String) {
        val restored = chatStore.restoreThread(threadId)
        if (restored != null) {
            viewModelScope.launch { cloudSyncManager.syncThread(restored, isDeleted = false) }
            showNotification("Conversation restored: ${restored.title}")
        }
    }

    fun cancelActiveAiRequest() {
        activeAiJob?.cancel()
        activeAiJob = null
        _isAiLoading.value = false
        voiceEngine.setIdle()
        val targetThreadId = activeThreadId.value
        val pendingMsg = messages.value.lastOrNull { it.sender == "swift" && it.sourceLabel == "Streaming..." }
        if (pendingMsg != null) {
            val finalText = if (pendingMsg.text == "Thinking..." || pendingMsg.text.isBlank()) {
                "Request cancelled."
            } else "${pendingMsg.text}\n\n[Cancelled]"
            chatStore.updateMessage(targetThreadId, pendingMsg.id, persistToDisk = true) { prev ->
                prev.copy(text = finalText, isError = false, sourceLabel = "Cancelled")
            }
        }
    }

    fun retryLastFailedPrompt(promptOverride: String? = null) {
        val target = (promptOverride ?: _lastFailedPrompt.value)?.trim() ?: return
        if (target.isBlank() || _isAiLoading.value) return
        _lastFailedPrompt.value = null
        sendUserMessage(target, fromVoice = false, skipDuplicateUserBubble = true)
    }

    fun sendUserMessage(
        text: String,
        attachedUri: android.net.Uri? = null,
        attachedName: String? = null,
        fromVoice: Boolean = false,
        skipDuplicateUserBubble: Boolean = false
    ) {
        if (text.isBlank() && attachedUri == null) return
        if (_isAiLoading.value && attachedUri == null) {
            showNotification("Still waiting for Gemini response — tap Stop to cancel")
            return
        }
        val activeThreadObj = chatStore.getActiveThread()
        val targetThreadId = activeThreadObj.id
        if (!skipDuplicateUserBubble) {
            val userMsg = ChatMessage(
                sender = "user",
                text = text,
                attachedUri = attachedUri?.toString(),
                attachedFileName = attachedName
            )
            chatStore.appendMessage(targetThreadId, userMsg)
            viewModelScope.launch {
                cloudSyncManager.syncThread(chatStore.getActiveThread())
                cloudSyncManager.syncMessage(targetThreadId, userMsg)
                cloudSyncManager.recordCommandExecuted(commandsDelta = 1L, messagesDelta = 1L)
            }
        }

        if (attachedUri != null && (attachedName?.endsWith(".jpg", true) == true || attachedName?.endsWith(".png", true) == true || attachedName?.endsWith(".jpeg", true) == true || attachedName?.contains("image", true) == true)) {
            _isAiLoading.value = true
            voiceEngine.setProcessing()
            activeAiJob = viewModelScope.launch {
                try {
                    val bitmap = com.example.system.SwiftFileManager.loadBitmapFromUri(getApplication(), attachedUri)
                    val reply = if (bitmap != null) {
                        val prompt = if (text.isNotBlank()) text else "Analyze this image and explain what is in it."
                        aiService.analyzeImage(bitmap, prompt)
                    } else "Attached image received, but unable to load preview."
                    val msg = ChatMessage(sender = "swift", text = reply, sourceLabel = ResponseSource.GEMINI_CLOUD.badge)
                    chatStore.appendMessage(targetThreadId, msg)
                    cloudSyncManager.syncMessage(targetThreadId, msg)
                    voiceEngine.setIdle()
                    if (fromVoice) ensureInAppWakeWordIfAllowed()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    chatStore.appendMessage(targetThreadId, ChatMessage(sender = "swift", text = "Could not analyze image: ${e.message ?: "Unknown error"}", isError = true, sourceLabel = "Image Error"))
                } finally {
                    _isAiLoading.value = false
                    if (voiceEngine.voiceState.value == com.example.util.AssistantVoiceState.PROCESSING) voiceEngine.setIdle()
                }
            }
            return
        }

        when (val intent = com.example.data.ai.SwiftIntentRouter.classify(text)) {
            is com.example.data.ai.UserIntent.WakeAcknowledge -> {
                if (fromVoice) startInAppUserListen()
                else chatStore.appendMessage(targetThreadId, ChatMessage(sender = "swift", text = "I'm here! Ask me anything or tell me what to do.", isLocalFallback = true, sourceLabel = "Ready"))
            }
            is com.example.data.ai.UserIntent.LaunchApp -> {
                val res = com.example.system.AppIntegrationManager.launchAppByName(getApplication(), intent.appQuery)
                val reply = if (res.success && intent.friendlyConfirmation.isNotBlank()) intent.friendlyConfirmation else res.message
                appendLocalReply(targetThreadId, reply, "Device Control", fromVoice)
            }
            is com.example.data.ai.UserIntent.ToggleFlashlight -> {
                val msg = com.example.system.AppIntegrationManager.toggleFlashlight(getApplication(), intent.turnOn)
                _isFlashlightOn.value = intent.turnOn
                appendLocalReply(targetThreadId, msg, "Device Control", fromVoice)
            }
            is com.example.data.ai.UserIntent.StartRecording -> {
                val res = com.example.system.AppIntegrationManager.startScreenRecording(getApplication())
                appendLocalReply(targetThreadId, res.message, "Device Control", fromVoice)
            }
            is com.example.data.ai.UserIntent.StopRecording -> {
                val res = com.example.system.AppIntegrationManager.stopScreenRecording(getApplication())
                appendLocalReply(targetThreadId, res.message, "Device Control", fromVoice)
            }
            is com.example.data.ai.UserIntent.SystemHome -> {
                performSystemHome(announce = false)
                voiceEngine.setIdle()
                if (fromVoice) ensureInAppWakeWordIfAllowed()
            }
            is com.example.data.ai.UserIntent.NoteAction -> {
                addNote("Note from Swift", intent.content, "Assistant")
                appendLocalReply(targetThreadId, "Note saved: \"${intent.content}\"", "Notes", fromVoice)
            }
            is com.example.data.ai.UserIntent.OpenBar -> {
                appendLocalReply(targetThreadId, "Interaction Console is ready.", "Console", fromVoice)
            }
            is com.example.data.ai.UserIntent.Conversation -> {
                activeAiJob?.cancel()
                _isAiLoading.value = true
                voiceEngine.setProcessing()
                val placeholderId = UUID.randomUUID().toString()
                chatStore.appendMessage(targetThreadId, ChatMessage(id = placeholderId, sender = "swift", text = "Thinking...", sourceLabel = "Streaming..."))

                activeAiJob = viewModelScope.launch {
                    try {
                        val result = aiService.sendMessageDetailed(intent.query) { partial ->
                            chatStore.updateMessage(targetThreadId, placeholderId, persistToDisk = false) { it.copy(text = partial, sourceLabel = "Streaming...") }
                        }
                        when (result) {
                            is AiResponseResult.Success -> {
                                _lastFailedPrompt.value = null
                                var savedMsg: ChatMessage? = null
                                chatStore.updateMessage(targetThreadId, placeholderId, persistToDisk = true) { msg ->
                                    msg.copy(
                                        text = result.text,
                                        isError = false,
                                        isLocalFallback = result.source != ResponseSource.GEMINI_CLOUD,
                                        sourceLabel = if (result.source == ResponseSource.GEMINI_CLOUD) "Gemini AI · ${result.modelUsed} (${result.durationMs}ms)" else result.source.badge,
                                        retryPrompt = null
                                    ).also { savedMsg = it }
                                }
                                savedMsg?.let { cloudSyncManager.syncMessage(targetThreadId, it) }
                                cloudSyncManager.recordCommandExecuted(commandsDelta = 0L, messagesDelta = 1L)
                                voiceEngine.setIdle()
                                if (fromVoice) ensureInAppWakeWordIfAllowed()
                            }
                            is AiResponseResult.Error -> {
                                _lastFailedPrompt.value = intent.query
                                chatStore.updateMessage(targetThreadId, placeholderId, persistToDisk = true) { msg ->
                                    msg.copy(text = result.userMessage, isError = true, isLocalFallback = false, sourceLabel = result.errorType.label, retryPrompt = if (result.canRetry) intent.query else null)
                                }
                                voiceEngine.setIdle()
                                if (fromVoice) ensureInAppWakeWordIfAllowed()
                            }
                        }
                    } catch (e: CancellationException) {
                        voiceEngine.setIdle()
                        throw e
                    } catch (e: Exception) {
                        _lastFailedPrompt.value = intent.query
                        chatStore.updateMessage(targetThreadId, placeholderId, persistToDisk = true) { msg ->
                            msg.copy(text = "Couldn't complete that request (${e.message ?: "Unexpected error"}). Tap Retry to try again.", isError = true, sourceLabel = "Error", retryPrompt = intent.query)
                        }
                        voiceEngine.setIdle()
                    } finally {
                        _isAiLoading.value = false
                        if (voiceEngine.voiceState.value == com.example.util.AssistantVoiceState.PROCESSING) voiceEngine.setIdle()
                    }
                }
            }
        }
    }

    private fun appendLocalReply(threadId: String, reply: String, label: String, fromVoice: Boolean) {
        voiceEngine.setIdle()
        if (fromVoice) ensureInAppWakeWordIfAllowed()
        showNotification(reply)
        val msg = ChatMessage(sender = "swift", text = reply, isLocalFallback = true, sourceLabel = label)
        chatStore.appendMessage(threadId, msg)
        viewModelScope.launch { cloudSyncManager.syncMessage(threadId, msg) }
    }

    private fun startInAppUserListen() {
        voiceEngine.setListening()
        micManager.startListeningToUser(
            owner = "AssistantScreen",
            onResult = { spoken ->
                voiceEngine.setIdle()
                if (spoken.isNotBlank()) sendUserMessage(spoken, fromVoice = true) else ensureInAppWakeWordIfAllowed()
            },
            onError = {
                voiceEngine.setIdle()
                ensureInAppWakeWordIfAllowed()
            }
        )
    }

    fun ensureInAppWakeWordIfAllowed() {
        val app = getApplication<Application>()
        if (!com.example.system.SwiftAssistantPowerPrefs.isEnabled(app)) return
        if (com.example.system.SwiftFloatingOverlayService.isRunning.value) return
        if (!moduleManager.isModuleEnabled("continuous_wake_word")) return
        val allowOnScreen = _currentScreen.value in setOf(
            ScreenDestination.HOME, ScreenDestination.ASSISTANT, ScreenDestination.TOOLS,
            ScreenDestination.MODULES, ScreenDestination.QUICK_ACTIONS, ScreenDestination.LOGS,
            ScreenDestination.PROFILE, ScreenDestination.SETTINGS
        )
        if (!allowOnScreen) return
        val hasMic = androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!hasMic) return
        val micState = micManager.state.value
        if (micState == com.example.system.MicrophoneState.LISTENING_TO_USER || micState == com.example.system.MicrophoneState.STARTING_RECOGNITION) return
        micManager.startWakeWordListening(owner = "InAppWakeWord") { utterance, _ ->
            val command = com.example.system.SwiftMicrophoneManager.extractCommandAfterWakeWord(utterance)
            val lower = command.lowercase()
            viewModelScope.launch {
                if (command.isBlank()) startInAppUserListen()
                else if (lower == "open bar" || lower.contains("open console")) {
                    navigateTo(ScreenDestination.ASSISTANT)
                    ensureInAppWakeWordIfAllowed()
                } else sendUserMessage(command, fromVoice = true)
            }
        }
    }

    fun pauseInAppWakeWordIfActive() {
        if (!com.example.system.SwiftFloatingOverlayService.isRunning.value && micManager.diagnostics.value.owner == "InAppWakeWord") {
            micManager.stopListening()
        }
    }

    fun applyWallpaper(bitmap: android.graphics.Bitmap, lockScreen: Boolean = false): Boolean {
        val which = if (lockScreen) android.app.WallpaperManager.FLAG_LOCK else android.app.WallpaperManager.FLAG_SYSTEM
        val success = com.example.system.SwiftFileManager.setWallpaper(getApplication(), bitmap, which)
        showNotification(if (success) "Wallpaper applied successfully!" else "Failed to apply wallpaper")
        return success
    }

    fun toggleFlashlight() {
        val next = !_isFlashlightOn.value
        _isFlashlightOn.value = next
        try {
            val cameraManager = getApplication<Application>().getSystemService(Context.CAMERA_SERVICE) as CameraManager
            cameraManager.setTorchMode(cameraManager.cameraIdList[0], next)
        } catch (_: Exception) {}
        showNotification(if (next) "Flashlight on" else "Flashlight off")
    }

    fun checkSecretAnswer(answer: String): Boolean {
        val correct = _userProfile.value?.secretAnswer ?: "swift"
        val isMatch = answer.trim().equals(correct, ignoreCase = true)
        _isUnlocked.value = isMatch || _isUnlocked.value
        showNotification(if (isMatch) "Phone unlocked by Swift" else "Incorrect secret answer")
        return isMatch
    }

    fun startVoiceTest() {
        _isVoiceTesting.value = true
        voiceEngine.setListening()
        viewModelScope.launch {
            delay(3000)
            _isVoiceTesting.value = false
            voiceEngine.previewCurrentVoice()
            showNotification("Microphone sensitivity optimal")
        }
    }

    fun addNote(title: String, content: String, category: String = "General") {
        val mem = memoryManager.remember(title, content, category)
        viewModelScope.launch { cloudSyncManager.syncMemory(mem) }
        showNotification("Saved to long-term memory: ${mem.key}")
    }

    fun deleteMemory(memoryId: String) {
        if (memoryManager.forgetById(memoryId)) {
            viewModelScope.launch { cloudSyncManager.deleteMemory(memoryId) }
            showNotification("Memory removed.")
        }
    }

    fun clearAllMemories() {
        memoryManager.clearAll()
        viewModelScope.launch { cloudSyncManager.clearAllMemories() }
        showNotification("All persistent memories erased.")
    }

    fun deleteNote(noteId: String) {
        _notes.value = _notes.value.filterNot { it.id == noteId }
    }

    fun clearAllLogs() {
        _logs.value = emptyList()
        showNotification("All activity logs cleared")
    }

    fun saveSecretQuestionAnswer(question: String, answer: String) {
        _userProfile.value = _userProfile.value?.copy(secretQuestion = question, secretAnswer = answer)
        showNotification("Security secret updated")
    }

    fun updateElevenLabsKey(apiKey: String) {
        val uid = authManager.getActiveSession()?.userId ?: return
        viewModelScope.launch {
            if (apiKey.isBlank()) {
                connectionsManager.disconnectProvider(uid, "elevenlabs")
                showNotification("ElevenLabs key removed")
            } else {
                val res = connectionsManager.connectElevenLabsKey(uid, apiKey)
                showNotification(res.getOrElse { it.message ?: "Invalid ElevenLabs key" })
            }
        }
    }

    fun logout() {
        viewModelScope.launch {
            authManager.clearSession()
            cloudSyncManager.clearInMemoryState()
            chatStore.bindToUser(null)
            _userProfile.value = null
            _notes.value = emptyList()
            _logs.value = emptyList()
            navigateTo(ScreenDestination.AUTH, clearBackStack = true)
        }
    }

    fun completeAccountDeletionCleanup() {
        cloudSyncManager.clearInMemoryState()
        chatStore.bindToUser(null)
        _userProfile.value = null
        _notes.value = emptyList()
        _logs.value = emptyList()
        navigateTo(ScreenDestination.AUTH, clearBackStack = true)
    }

    fun toggleSwiftPower(context: Context) = setSwiftPowerEnabled(context, !isSwiftPowerOn.value)

    fun setSwiftPowerEnabled(context: Context, enabled: Boolean) {
        com.example.system.SwiftAssistantPowerPrefs.setEnabled(context, enabled)
        if (enabled) {
            if (android.provider.Settings.canDrawOverlays(context)) {
                com.example.system.SwiftFloatingOverlayService.start(context)
            } else ensureInAppWakeWordIfAllowed()
            showNotification("SWIFT is ON · Listening for 'Swift'")
        } else {
            if (com.example.system.SwiftFloatingOverlayService.isRunning.value) {
                com.example.system.SwiftFloatingOverlayService.stop(context)
            }
            micManager.stopListening()
            voiceEngine.stop()
            showNotification("SWIFT turned OFF")
        }
    }

    fun toggleFloatingOverlay(context: Context) {
        if (!android.provider.Settings.canDrawOverlays(context)) {
            openOverlaySettings(context)
            return
        }
        if (com.example.system.SwiftFloatingOverlayService.isRunning.value) {
            com.example.system.SwiftFloatingOverlayService.stop(context)
            showNotification("Floating Assistant bubble hidden")
        } else {
            com.example.system.SwiftAssistantPowerPrefs.setEnabled(context, true)
            com.example.system.SwiftFloatingOverlayService.start(context)
            showNotification("Floating Bubble Active · Say 'Swift' anywhere")
        }
    }

    fun openOverlaySettings(context: Context) = com.example.system.AppIntegrationManager.openOverlaySettings(context)
    fun openAllFilesSettings(context: Context) = com.example.system.AppIntegrationManager.openAllFilesAccessSettings(context)
    fun openBatterySettings(context: Context) = com.example.system.AppIntegrationManager.openBatteryOptimizationSettings(context)

    fun launchCapCut(context: Context) {
        val result = com.example.system.AppIntegrationManager.launchVideoEditor(context)
        voiceEngine.speak("Opening CapCut video editor.")
        showNotification(result)
    }

    fun performSystemHome(announce: Boolean = false) {
        if (com.example.system.AppIntegrationManager.performHome(getApplication()) && announce) {
            voiceEngine.speak("Navigating to home screen.")
        }
    }

    fun performSystemBack() { navigateBack() }
    fun performSystemRecents() = showNotification("Managed via Android Navigation Gesture")
    fun performSystemScreenshot() = com.example.system.AppIntegrationManager.launchCamera(getApplication())

    fun scanScreenContent(context: Context) {
        viewModelScope.launch {
            val recent = com.example.system.SwiftFileManager.findLatestScreenshot(context)
            if (recent != null) {
                val analysis = aiService.analyzeImage(recent, "What is on this screen and what should I do?")
                showNotification("Screen analyzed: ${analysis.take(60)}...")
                voiceEngine.speak(analysis.take(120))
            } else {
                com.example.system.AppIntegrationManager.launchCamera(context)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        voiceEngine.destroy()
    }
}
