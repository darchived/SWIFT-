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
import com.example.data.auth.AuthDiagStage
import com.example.data.auth.AuthDiagnosticsSnapshot
import com.example.data.auth.AuthFlowOutcome
import com.example.data.auth.BackendHealthState
import com.example.data.auth.SwiftAuthDiagnostics
import com.example.data.auth.SwiftAuthManager
import com.example.data.chat.SwiftChatHistoryStore
import com.example.data.connections.SwiftConnectionsManager
import com.example.data.model.ActivityLog
import com.example.data.model.ChatImageItem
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
import com.example.util.applyCustomDebugToken
import com.example.util.getOrCreateLocalDeviceDebugToken
import com.example.util.inspectAppCheckConfiguration
import com.example.util.switchAppCheckProviderAndReset
import com.example.util.verifyAppCheckTokenNow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

enum class ScreenDestination {
    ONBOARDING,
    AUTH,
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
    FLOATING_STUDIO,
    USER_PROFILE,
    AI_PROVIDER_SETUP,
    LIBRARY,
    CODING_STUDIO,
    CONNECT_HUB,
    RESEARCH,
    UPDATES,
    CHANGELOG
}

sealed interface VoiceQueriesUiState {
    data object Loading : VoiceQueriesUiState
    data class Success(val items: List<com.example.data.model.VoiceQueryItem>) : VoiceQueriesUiState
    data class Error(val message: String) : VoiceQueriesUiState
}

sealed interface PendingDeviceConsent {
    data class MediaProjectionScreenshot(val analyzeAfter: Boolean = false) : PendingDeviceConsent
    data object MediaProjectionRecording : PendingDeviceConsent
    data object CameraPhotoCapture : PendingDeviceConsent
    data class RuntimePermission(val permission: String, val resumePrompt: String? = null) : PendingDeviceConsent
    data class SpecialSetting(val kind: String, val title: String) : PendingDeviceConsent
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
    val libraryManager = com.example.system.SwiftLibraryManager.getInstance(application)
    val connectManager = com.example.system.SwiftConnectManager.getInstance(application).also {
        it.attachAuth(authManager)
    }
    val updateManager = com.example.system.SwiftUpdateAndChangelogManager.getInstance(application).also {
        it.attachAuth(authManager)
    }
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
    private val _googleSetupHintName = MutableStateFlow("")
    val googleSetupHintName: StateFlow<String> = _googleSetupHintName.asStateFlow()
    private val _googleSetupEmail = MutableStateFlow("")
    val googleSetupEmail: StateFlow<String> = _googleSetupEmail.asStateFlow()
    private val _welcomeIsNewUser = MutableStateFlow(false)
    val welcomeIsNewUser: StateFlow<Boolean> = _welcomeIsNewUser.asStateFlow()

    private val _isVoiceTesting = MutableStateFlow(false)
    val isVoiceTesting: StateFlow<Boolean> = _isVoiceTesting.asStateFlow()

    val autoSpeakResponses: StateFlow<Boolean> = com.example.util.SwiftVoicePrefsStore.autoSpeakFlow
    val elevenLabsVoices: StateFlow<List<com.example.util.ElevenLabsVoicePreset>> =
        com.example.util.SwiftVoicePrefsStore.elevenLabsVoicesFlow

    val aiDiagnostics: StateFlow<AiDiagnosticsSnapshot> = SwiftAiDiagnostics.snapshot
    val authDiagnostics: StateFlow<AuthDiagnosticsSnapshot> = SwiftAuthDiagnostics.snapshot
    private val _backendHealth = MutableStateFlow<BackendHealthState>(BackendHealthState.Checking)
    val backendHealth: StateFlow<BackendHealthState> = _backendHealth.asStateFlow()
    private val _authErrorBanner = MutableStateFlow<String?>(null)
    val authErrorBanner: StateFlow<String?> = _authErrorBanner.asStateFlow()
    fun clearAuthErrorBanner() { _authErrorBanner.value = null }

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
    private var voiceQueriesJob: Job? = null
    private var lastKnownOnline = false
    private var lastPresentedImage: ChatImageItem? = null

    private val _voiceQueriesState = MutableStateFlow<VoiceQueriesUiState>(VoiceQueriesUiState.Success(emptyList()))
    val voiceQueriesState: StateFlow<VoiceQueriesUiState> = _voiceQueriesState.asStateFlow()

    private val _codeProjects = MutableStateFlow<List<com.example.data.model.SwiftCodeProject>>(emptyList())
    val codeProjects: StateFlow<List<com.example.data.model.SwiftCodeProject>> = _codeProjects.asStateFlow()

    private val _activeCodeProjectId = MutableStateFlow<String?>(null)
    val activeCodeProjectId: StateFlow<String?> = _activeCodeProjectId.asStateFlow()

    private val _latestResearchReport = MutableStateFlow<com.example.data.model.SwiftResearchReport?>(null)
    val latestResearchReport: StateFlow<com.example.data.model.SwiftResearchReport?> = _latestResearchReport.asStateFlow()

    private val _isResearchLoading = MutableStateFlow(false)
    val isResearchLoading: StateFlow<Boolean> = _isResearchLoading.asStateFlow()

    private val _pendingAutomationPlan = MutableStateFlow<com.example.data.model.SwiftAutomationPlan?>(null)
    val pendingAutomationPlan: StateFlow<com.example.data.model.SwiftAutomationPlan?> = _pendingAutomationPlan.asStateFlow()

    private val _pendingActionConfirmation = MutableStateFlow<com.example.data.ai.PendingActionConfirmation?>(null)
    val pendingActionConfirmation: StateFlow<com.example.data.ai.PendingActionConfirmation?> = _pendingActionConfirmation.asStateFlow()

    val actionExecutionLog: StateFlow<List<com.example.data.ai.ActionExecutionRecord>> =
        com.example.system.SwiftActionHistoryStore.records

    private val _activeEditImage = MutableStateFlow<ChatImageItem?>(null)
    val activeEditImage: StateFlow<ChatImageItem?> = _activeEditImage.asStateFlow()

    private val _fullscreenWritingCanvas = MutableStateFlow<Pair<String, String>?>(null)
    val fullscreenWritingCanvas: StateFlow<Pair<String, String>?> = _fullscreenWritingCanvas.asStateFlow()

    private val _pendingDeviceConsent = MutableStateFlow<PendingDeviceConsent?>(null)
    val pendingDeviceConsent: StateFlow<PendingDeviceConsent?> = _pendingDeviceConsent.asStateFlow()

    val lockState: StateFlow<com.example.system.SwiftDeviceLockSnapshot> =
        com.example.system.SwiftLockStateCoordinator.state
    val phoneAgentStatus: StateFlow<com.example.system.SwiftPhoneAgentStatus> =
        com.example.system.SwiftPhoneLanAgent.status
    val screenCaptureStatus: StateFlow<com.example.system.SwiftScreenCaptureStatus> =
        com.example.system.SwiftScreenCaptureService.captureStatus
    val audioRecordingState: StateFlow<com.example.system.SwiftAudioRecordingState> =
        com.example.system.SwiftAudioRecorderManager.state

    val activeHolds: StateFlow<List<com.example.core.foundation.ActiveHold>> =
        com.example.core.foundation.SwiftHoldCoordinator.activeHolds
    val sentinelAuditLog: StateFlow<List<com.example.core.foundation.SentinelAuditEntry>> =
        com.example.core.foundation.SwiftSentinelGate.auditLog
    val hubConnectionState: StateFlow<com.example.core.foundation.HubConnectionState> =
        com.example.core.foundation.SwiftHubProtocol.connectionState
    val hubDevices: StateFlow<List<com.example.core.foundation.HubRemoteDevice>> =
        com.example.core.foundation.SwiftHubProtocol.hubDevices
    val pendingHubHandoffs: StateFlow<List<com.example.core.foundation.HubActionRequest>> =
        com.example.core.foundation.SwiftHubProtocol.pendingHandoffs
    val canUndoMemory: StateFlow<Boolean> = memoryManager.canUndo
    val lastMemoryChangeSummary: StateFlow<String?> = memoryManager.lastChangeSummary

    init {
        com.example.core.foundation.SwiftSentinelGate.init(application)
        inspectAppCheckConfiguration(application)
        com.example.system.SwiftLockStateCoordinator.ensureReceiverRegistered(application)
        com.example.system.SwiftPhoneLanAgent.start(application)
        connectionsManager.refreshLocalOnlyConnections()
        aiService.refreshEngineConfiguration()
        val net = networkMonitor.refresh()
        lastKnownOnline = net.isOnline
        SwiftAiDiagnostics.updateConnectivity(net.isOnline, net.networkType)
        configureFoundationHubProtocol()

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
        com.example.util.SwiftVoicePrefsStore.init(application)
        viewModelScope.launch {
            cloudSyncManager.voicePrefs.collect { prefs ->
                voiceEngine.applyPreferences(prefs, persist = false)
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
        viewModelScope.launch {
            com.example.system.SwiftScreenCaptureService.latestScreenshotEvent.collect { artifact ->
                if (artifact != null) {
                    com.example.system.SwiftScreenCaptureService.consumeScreenshotEvent(artifact.id)
                    handleCapturedScreenshotArtifact(artifact)
                }
            }
        }
        viewModelScope.launch { restoreActiveSessionOnBoot() }
    }

    fun retryBackendInitialization() {
        viewModelScope.launch {
            _backendHealth.value = BackendHealthState.Checking
            _backendHealth.value = authManager.initializeBackendHealth()
        }
    }

    private suspend fun restoreActiveSessionOnBoot() {
        _backendHealth.value = BackendHealthState.Checking
        _backendHealth.value = authManager.initializeBackendHealth()

        val active = authManager.getActiveSession()
        val bindUid = active?.userId ?: "guest"
        libraryManager.bindUser(bindUid)
        connectManager.bindUser(bindUid)
        updateManager.bindUser(bindUid)
        loadCodeProjectsForUser(bindUid)

        if (active == null) return
        cloudSyncManager.bindUserAndLoadLocal(active.userId)
        startObservingVoiceQueries(active.userId)
        connectionsManager.refreshConnections(active.userId)
        connectManager.registerCurrentAndroidDevice("boot")
        connectManager.startCloudListeners(active.userId)
        connectManager.syncDevicesFromCloud()
        if (lastKnownOnline && authManager.isBackendConfigured()) {
            val firebaseUser = authManager.firebaseAuth.currentUser
            if (firebaseUser != null) {
                val resolved = authManager.resolveProfileAfterFirebaseSignIn(
                    firebaseUser,
                    active.name
                )
                if (resolved is AuthFlowOutcome.NeedsGoogleProfileSetup) {
                    handleAuthFlowOutcome(resolved)
                    return
                }
            }
            SwiftAuthDiagnostics.record(
                stage = AuthDiagStage.SESSION_RESTORE,
                success = true,
                detail = "Firebase Auth & Firestore session restored cleanly"
            )
            cloudSyncManager.syncFullNow(active.userId)
            connectionsManager.refreshConnections(active.userId)
        }
    }

    fun startObservingVoiceQueries(userId: String) {
        voiceQueriesJob?.cancel()
        _voiceQueriesState.value = VoiceQueriesUiState.Loading
        voiceQueriesJob = viewModelScope.launch {
            try {
                repository.observeLastTenVoiceQueries(userId).collect { list ->
                    _voiceQueriesState.value = VoiceQueriesUiState.Success(list)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _voiceQueriesState.value = VoiceQueriesUiState.Error(
                    e.message ?: "Unable to load voice history from Firestore."
                )
            }
        }
    }

    fun retryLoadVoiceQueries() {
        val uid = authManager.getActiveSession()?.userId ?: return
        startObservingVoiceQueries(uid)
    }

    fun deleteVoiceQuery(queryId: String) {
        viewModelScope.launch {
            try {
                repository.deleteVoiceQuery(queryId)
            } catch (e: Exception) {
                showNotification(e.message ?: "Unable to delete voice query")
            }
        }
    }

    suspend fun saveFloatingCustomization(
        context: Context,
        settings: com.example.system.FloatingCustomizationSettings,
        stagedBitmap: android.graphics.Bitmap?,
        clearCustomBitmap: Boolean = false
    ): Boolean {
        var finalSettings = settings
        var iconBase64: String? = null

        if (clearCustomBitmap) {
            val file = com.example.system.SwiftFloatingPreferences.getCustomIconFile(context)
            if (file.exists()) runCatching { file.delete() }
            if (finalSettings.iconMode == "CUSTOM_IMAGE") {
                finalSettings = finalSettings.copy(iconMode = "GLYPH", useCustomImage = false, customImageUri = null)
            }
            iconBase64 = ""
        } else if (stagedBitmap != null) {
            val saved = com.example.system.SwiftFloatingPreferences.saveCustomFloatingIconBitmap(context, stagedBitmap)
            if (saved != null) {
                finalSettings = finalSettings.copy(
                    iconMode = "CUSTOM_IMAGE",
                    useCustomImage = true,
                    customImageUri = saved.first
                )
                iconBase64 = saved.second
            }
        } else if (finalSettings.iconMode != "CUSTOM_IMAGE") {
            finalSettings = finalSettings.copy(useCustomImage = false)
        }

        val ok = com.example.system.SwiftFloatingPreferences.saveSettings(context, finalSettings)
        if (ok) {
            viewModelScope.launch {
                cloudSyncManager.syncFloatingCustomization(finalSettings, iconBase64)
            }
        }
        return ok
    }

    fun handleAuthFlowOutcome(outcome: AuthFlowOutcome) {
        when (outcome) {
            is AuthFlowOutcome.NeedsGoogleProfileSetup -> {
                _authErrorBanner.value = null
                _googleSetupHintName.value = outcome.suggestedDisplayName
                _googleSetupEmail.value = outcome.suggestedEmail
                navigateTo(ScreenDestination.GOOGLE_PROFILE_SETUP)
            }
            is AuthFlowOutcome.Authenticated -> {
                _authErrorBanner.value = null
                _welcomeIsNewUser.value = outcome.isNewUser
                viewModelScope.launch {
                    cloudSyncManager.bindUserAndLoadLocal(outcome.session.userId)
                    libraryManager.bindUser(outcome.session.userId)
                    connectManager.bindUser(outcome.session.userId)
                    updateManager.bindUser(outcome.session.userId)
                    loadCodeProjectsForUser(outcome.session.userId)
                    startObservingVoiceQueries(outcome.session.userId)
                    cloudSyncManager.syncFullNow(outcome.session.userId)
                    connectionsManager.refreshConnections(outcome.session.userId)
                    connectManager.registerCurrentAndroidDevice("signin")
                    connectManager.startCloudListeners(outcome.session.userId)
                    connectManager.syncDevicesFromCloud()
                    navigateTo(ScreenDestination.WELCOME, clearBackStack = true)
                }
            }
            is AuthFlowOutcome.MessageSuccess -> showNotification(outcome.message)
            is AuthFlowOutcome.Error -> {
                _authErrorBanner.value = outcome.message
                showNotification(outcome.message)
            }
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
        val clean = modelName.trim()
        if (clean.isBlank()) return
        val currentEffective = SwiftAiDiagnostics.resolveEffectiveEngine()
        val owner = com.example.data.ai.AiEngineProvider.ownerForModel(clean) ?: currentEffective
        val store = com.example.data.security.SwiftSecureStore(getApplication())
        if (owner != com.example.data.ai.AiEngineProvider.GEMINI &&
            !com.example.data.security.SwiftKeyConfigProvider.isProviderConfigured(store, owner.id)
        ) {
            showNotification("${owner.shortBadge} needs an API key first — enter it in AI Selection.")
            return
        }
        if (owner == com.example.data.ai.AiEngineProvider.CUSTOM) {
            com.example.data.security.SwiftKeyConfigProvider.saveCustomModelId(store, clean)
        } else {
            com.example.data.security.SwiftKeyConfigProvider.savePreferredModelForProvider(store, owner.id, clean)
        }
        if (owner != currentEffective) {
            com.example.data.security.SwiftKeyConfigProvider.savePreferredAiEngine(store, owner.id)
        }
        SwiftAiDiagnostics.updateProviderState(
            configuredProviders = com.example.data.security.SwiftKeyConfigProvider.getConfiguredByokProviders(store),
            preferredEngineId = com.example.data.security.SwiftKeyConfigProvider.getPreferredAiEngine(store),
            selectedModelOverride = clean,
            discoveredModelsOverride = com.example.data.security.SwiftKeyConfigProvider.getAllDiscoveredModels(store)
        )
        aiService.refreshEngineConfiguration()
        showNotification("Active AI: ${owner.shortBadge} · $clean")
    }

    fun selectSingleAiProviderAndModel(
        provider: com.example.data.ai.AiEngineProvider,
        modelId: String = provider.defaultModel
    ): Boolean {
        val store = com.example.data.security.SwiftSecureStore(getApplication())
        val configured = com.example.data.security.SwiftKeyConfigProvider.getConfiguredByokProviders(store)
        val discovered = com.example.data.security.SwiftKeyConfigProvider.getAllDiscoveredModels(store)
        if (provider != com.example.data.ai.AiEngineProvider.GEMINI &&
            provider != com.example.data.ai.AiEngineProvider.AUTO &&
            !com.example.data.security.SwiftKeyConfigProvider.isProviderConfigured(store, provider.id)
        ) {
            return false
        }
        val cleanModel = modelId.trim().ifBlank {
            discovered[provider.id]?.firstOrNull() ?: provider.defaultModel
        }
        com.example.data.security.SwiftKeyConfigProvider.savePreferredAiEngine(store, provider.id)
        if (provider == com.example.data.ai.AiEngineProvider.CUSTOM) {
            com.example.data.security.SwiftKeyConfigProvider.saveCustomModelId(store, cleanModel)
        } else {
            com.example.data.security.SwiftKeyConfigProvider.savePreferredModelForProvider(store, provider.id, cleanModel)
        }
        SwiftAiDiagnostics.updateProviderState(
            configuredProviders = configured,
            preferredEngineId = provider.id,
            selectedModelOverride = cleanModel,
            discoveredModelsOverride = discovered
        )
        aiService.refreshEngineConfiguration()
        showNotification("Active AI: ${provider.shortBadge} ($cleanModel)")
        return true
    }

    fun isProviderKeyConnected(provider: com.example.data.ai.AiEngineProvider): Boolean {
        if (provider == com.example.data.ai.AiEngineProvider.GEMINI ||
            provider == com.example.data.ai.AiEngineProvider.AUTO
        ) return true
        val store = com.example.data.security.SwiftSecureStore(getApplication())
        return com.example.data.security.SwiftKeyConfigProvider.isProviderConfigured(store, provider.id)
    }

    fun getCustomRouterSettings(): Pair<String, String> {
        val store = com.example.data.security.SwiftSecureStore(getApplication())
        val url = com.example.data.security.SwiftKeyConfigProvider.getCustomEndpointUrl(store)
            .ifBlank { com.example.data.ai.AiEngineProvider.CUSTOM.baseUrl }
        val model = com.example.data.security.SwiftKeyConfigProvider.getCustomModelId(store)
            .ifBlank { com.example.data.ai.AiEngineProvider.CUSTOM.defaultModel }
        return url to model
    }

    fun getSavedModelForProvider(provider: com.example.data.ai.AiEngineProvider): String {
        val store = com.example.data.security.SwiftSecureStore(getApplication())
        return if (provider == com.example.data.ai.AiEngineProvider.CUSTOM) {
            com.example.data.security.SwiftKeyConfigProvider.getCustomModelId(store).ifBlank { provider.defaultModel }
        } else {
            com.example.data.security.SwiftKeyConfigProvider.getPreferredModelForProvider(store, provider.id)
                .ifBlank {
                    com.example.data.security.SwiftKeyConfigProvider.getDiscoveredModelsForProvider(store, provider.id)
                        .firstOrNull()
                        ?: provider.defaultModel
                }
        }
    }

    fun setPreferredAiEngine(engineId: String) {
        val store = com.example.data.security.SwiftSecureStore(getApplication())
        val requested = com.example.data.ai.AiEngineProvider.fromId(engineId)
        com.example.data.security.SwiftKeyConfigProvider.savePreferredAiEngine(store, requested.id)
        val configured = com.example.data.security.SwiftKeyConfigProvider.getConfiguredByokProviders(store)
        val discovered = com.example.data.security.SwiftKeyConfigProvider.getAllDiscoveredModels(store)
        val effective = SwiftAiDiagnostics.resolveEffectiveEngine(requested, configured)
        val savedModel = getSavedModelForProvider(effective)
        SwiftAiDiagnostics.updateProviderState(configured, requested.id, savedModel.ifBlank { null }, discovered)
        if (requested != com.example.data.ai.AiEngineProvider.AUTO &&
            requested != com.example.data.ai.AiEngineProvider.GEMINI &&
            requested.id !in configured
        ) {
            showNotification("${requested.label} selected — enter API key in AI Selection")
        } else {
            showNotification("Active AI engine: ${effective.label} (${SwiftAiDiagnostics.snapshot.value.selectedModel})")
        }
    }

    fun runAiConnectionTest() {
        if (_isTestingConnection.value) return
        _isTestingConnection.value = true
        val active = SwiftAiDiagnostics.resolveEffectiveEngine()
        _connectionTestSummary.value = if (active == com.example.data.ai.AiEngineProvider.GEMINI) {
            "Verifying App Check & probing Gemini AI..."
        } else {
            "Probing ${active.label}..."
        }
        viewModelScope.launch {
            try {
                if (active == com.example.data.ai.AiEngineProvider.GEMINI) {
                    inspectAppCheckConfiguration(getApplication())
                    verifyAppCheckTokenNow(getApplication(), forceRefresh = false)
                }
                val result = aiService.testConnection()
                _connectionTestSummary.value = result.summary
                showNotification(result.summary)
            } finally {
                _isTestingConnection.value = false
            }
        }
    }

    fun getLocalDeviceDebugUuid(): String? {
        return getOrCreateLocalDeviceDebugToken(getApplication())
    }

    fun applyDebugTokenAndTest(token: String) {
        if (_isTestingConnection.value) return
        val clean = token.trim()
        if (clean.isBlank()) {
            showNotification("Enter a valid Firebase App Check debug token UUID.")
            return
        }
        _isTestingConnection.value = true
        _connectionTestSummary.value = "Applying Debug Token & verifying App Check..."
        viewModelScope.launch {
            try {
                val applied = applyCustomDebugToken(getApplication(), clean)
                if (!applied) {
                    _connectionTestSummary.value = "Failed to apply debug token."
                    showNotification("Failed to apply debug token.")
                    return@launch
                }
                verifyAppCheckTokenNow(getApplication(), forceRefresh = true)
                val result = aiService.testConnection()
                _connectionTestSummary.value = result.summary
                showNotification(result.summary)
            } finally {
                _isTestingConnection.value = false
            }
        }
    }

    fun switchAppCheckProviderAndTest(mode: String, customSiteKey: String? = null) {
        if (_isTestingConnection.value) return
        _isTestingConnection.value = true
        _connectionTestSummary.value = "Switching App Check provider & testing..."
        viewModelScope.launch {
            try {
                switchAppCheckProviderAndReset(getApplication(), mode, customSiteKey)
                verifyAppCheckTokenNow(getApplication(), forceRefresh = true)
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
        val trailingErrorId = messages.value.lastOrNull { it.sender == "swift" && it.isError }?.id
        sendUserMessage(
            text = target,
            fromVoice = false,
            skipDuplicateUserBubble = true,
            replaceMessageId = trailingErrorId
        )
    }

    fun sendUserMessage(
        text: String,
        attachedUri: android.net.Uri? = null,
        attachedName: String? = null,
        fromVoice: Boolean = false,
        skipDuplicateUserBubble: Boolean = false,
        replaceMessageId: String? = null
    ) {
        if (text.isBlank() && attachedUri == null) return
        if (_isAiLoading.value && attachedUri == null) {
            showNotification("Still waiting for AI response — tap Stop to cancel")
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
            com.example.system.SwiftActionHistoryStore.updateConversationText(userText = text)
            if (attachedName != null || attachedUri != null) {
                com.example.system.SwiftActionHistoryStore.updateFileContext(attachedName, attachedUri?.toString())
            }
            viewModelScope.launch {
                cloudSyncManager.syncThread(chatStore.getActiveThread())
                cloudSyncManager.syncMessage(targetThreadId, userMsg)
                cloudSyncManager.recordCommandExecuted(commandsDelta = 1L, messagesDelta = 1L)
                if (fromVoice && text.isNotBlank()) {
                    repository.recordVoiceQuery(text, "in_app_voice")
                }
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
                    val imgSourceLabel = com.example.data.ai.ResponseSource.fromEngine(
                        com.example.data.ai.SwiftAiDiagnostics.resolveEffectiveEngine()
                    ).badge
                    val msg = ChatMessage(sender = "swift", text = reply, sourceLabel = imgSourceLabel)
                    chatStore.appendMessage(targetThreadId, msg)
                    cloudSyncManager.syncMessage(targetThreadId, msg)
                    val shouldSpeak = fromVoice || com.example.util.SwiftVoicePrefsStore.isAutoSpeakEnabled(getApplication())
                    speakThen(reply, shouldSpeak) {
                        if (fromVoice) ensureInAppWakeWordIfAllowed()
                    }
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
                val langCode = com.example.util.SwiftVoicePrefsStore.getCurrent(getApplication()).languageCode
                val greeting = com.example.data.model.SwiftLanguageCatalog.wakeGreetingFor(langCode)
                if (fromVoice) {
                    micManager.onAssistantSpeaking()
                    voiceEngine.speakWakeGreeting {
                        startInAppUserListen()
                    }
                } else {
                    chatStore.appendMessage(targetThreadId, ChatMessage(sender = "swift", text = greeting, isLocalFallback = true, sourceLabel = "Ready"))
                    if (com.example.util.SwiftVoicePrefsStore.isAutoSpeakEnabled(getApplication())) {
                        voiceEngine.speakWakeGreeting()
                    }
                }
            }
            is com.example.data.ai.UserIntent.LaunchApp -> {
                val res = com.example.system.AppIntegrationManager.launchAppByName(getApplication(), intent.appQuery)
                if (res.success) {
                    com.example.system.SwiftActionHistoryStore.updateAppOpened(res.appName)
                }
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
            is com.example.data.ai.UserIntent.CreateImage -> {
                handleCreateImageIntent(targetThreadId, intent.prompt, fromVoice)
            }
            is com.example.data.ai.UserIntent.SearchWebImages -> {
                handleSearchWebImagesIntent(targetThreadId, intent.query, fromVoice)
            }
            is com.example.data.ai.UserIntent.EditImage -> {
                handleEditImageIntent(targetThreadId, intent.instruction, fromVoice)
            }
            is com.example.data.ai.UserIntent.FindDeviceImages -> {
                handleFindDeviceImagesIntent(targetThreadId, intent.query, fromVoice)
            }
            is com.example.data.ai.UserIntent.SaveImageToAlbum -> {
                handleSaveLatestImageToAlbumIntent(targetThreadId, intent.albumName, fromVoice)
            }
            is com.example.data.ai.UserIntent.WebResearch -> {
                handleWebResearchIntent(targetThreadId, intent.query, fromVoice)
            }
            is com.example.data.ai.UserIntent.CodingProject -> {
                handleCodingProjectIntent(targetThreadId, intent.prompt, intent.languageHint, fromVoice)
            }
            is com.example.data.ai.UserIntent.MultiStepAutomation -> {
                val plan = com.example.system.SwiftAutomationEngine.parsePlan(intent.rawCommand)
                _pendingAutomationPlan.value = plan
                val stepList = plan.steps.mapIndexed { idx, s -> "${idx + 1}. ${s.title}${if (s.requiresConfirmation) " (Confirmation)" else ""}" }
                val msg = ChatMessage(
                    sender = "swift",
                    text = "Prepared ${plan.steps.size}-step workflow. Review and tap Run Workflow below:",
                    taskSteps = stepList,
                    isTaskPlan = true,
                    sourceLabel = "Automation Planner"
                )
                chatStore.appendMessage(targetThreadId, msg)
                viewModelScope.launch { cloudSyncManager.syncMessage(targetThreadId, msg) }
                speakThen("Prepared ${plan.steps.size} workflow steps.", fromVoice) {
                    if (fromVoice) ensureInAppWakeWordIfAllowed()
                }
            }
            is com.example.data.ai.UserIntent.UniversalAction -> {
                handleUniversalActionIntent(targetThreadId, intent.rawPrompt, fromVoice, replaceMessageId)
            }
            is com.example.data.ai.UserIntent.TakeScreenshot -> {
                val appCtx = getApplication<Application>()
                val a11y = com.example.system.SwiftAccessibilityService.activeService()
                if (a11y != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    a11y.captureScreenshotBitmap { bmp ->
                        if (bmp != null) {
                            com.example.system.SwiftScreenCaptureService.persistCapturedBitmap(
                                context = appCtx,
                                bitmap = bmp,
                                analyzeAfter = intent.analyzeAfter
                            )
                        } else {
                            _pendingDeviceConsent.value = PendingDeviceConsent.MediaProjectionScreenshot(intent.analyzeAfter)
                            appendLocalReply(
                                targetThreadId,
                                "Please approve Android screen capture permission to save your screenshot.",
                                "Permission Required",
                                fromVoice
                            )
                        }
                    }
                } else {
                    _pendingDeviceConsent.value = PendingDeviceConsent.MediaProjectionScreenshot(intent.analyzeAfter)
                    appendLocalReply(
                        targetThreadId,
                        "Approve Android screen capture consent in the prompt to capture and save your screenshot.",
                        "MediaProjection Consent",
                        fromVoice
                    )
                }
            }
            is com.example.data.ai.UserIntent.CapturePhoto -> {
                val appCtx = getApplication<Application>()
                val hasCam = androidx.core.content.ContextCompat.checkSelfPermission(
                    appCtx,
                    android.Manifest.permission.CAMERA
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                if (hasCam) {
                    _pendingDeviceConsent.value = PendingDeviceConsent.CameraPhotoCapture
                    appendLocalReply(targetThreadId, "Opening camera capture...", "Camera", fromVoice)
                } else {
                    _pendingDeviceConsent.value = PendingDeviceConsent.RuntimePermission(
                        permission = android.Manifest.permission.CAMERA,
                        resumePrompt = text
                    )
                    appendLocalReply(targetThreadId, "Grant Camera permission to take a photo.", "Permission Required", fromVoice)
                }
            }
            is com.example.data.ai.UserIntent.RecordAudio -> {
                val appCtx = getApplication<Application>()
                if (text.contains("stop", ignoreCase = true)) {
                    val (ok, msg) = com.example.system.SwiftAudioRecorderManager.stopRecording(appCtx)
                    appendLocalReply(targetThreadId, msg, if (ok) "Audio Saved" else "Audio Recorder", fromVoice)
                } else {
                    val hasMic = androidx.core.content.ContextCompat.checkSelfPermission(
                        appCtx,
                        android.Manifest.permission.RECORD_AUDIO
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    if (hasMic) {
                        val (_, msg) = com.example.system.SwiftAudioRecorderManager.startRecording(appCtx)
                        appendLocalReply(targetThreadId, msg, "Audio Recorder", fromVoice)
                    } else {
                        _pendingDeviceConsent.value = PendingDeviceConsent.RuntimePermission(
                            permission = android.Manifest.permission.RECORD_AUDIO,
                            resumePrompt = text
                        )
                        appendLocalReply(targetThreadId, "Grant Microphone permission to start recording audio.", "Permission Required", fromVoice)
                    }
                }
            }
            is com.example.data.ai.UserIntent.Conversation -> {
                runConversationAi(targetThreadId, intent.query, fromVoice, replaceMessageId)
            }
        }
    }

    private fun buildDeviceToolUiBridge(): com.example.data.tools.DeviceToolUiBridge {
        return object : com.example.data.tools.DeviceToolUiBridge {
            override fun requestScreenshotConsent(analyzeAfter: Boolean) {
                _pendingDeviceConsent.value = PendingDeviceConsent.MediaProjectionScreenshot(analyzeAfter)
            }
            override fun requestScreenRecordingConsent() {
                _pendingDeviceConsent.value = PendingDeviceConsent.MediaProjectionRecording
            }
            override fun requestCameraPhotoConsent() {
                _pendingDeviceConsent.value = PendingDeviceConsent.CameraPhotoCapture
            }
            override fun requestRuntimePermission(permission: String, resumePrompt: String?) {
                _pendingDeviceConsent.value = PendingDeviceConsent.RuntimePermission(permission, resumePrompt)
            }
            override fun requestSpecialSetting(settingKind: String, title: String) {
                _pendingDeviceConsent.value = PendingDeviceConsent.SpecialSetting(settingKind, title)
            }
        }
    }

    private fun runConversationAi(
        targetThreadId: String,
        query: String,
        fromVoice: Boolean,
        replaceMessageId: String? = null
    ) {
        activeAiJob?.cancel()
        _isAiLoading.value = true
        voiceEngine.setProcessing()
        val canReplaceExisting = !replaceMessageId.isNullOrBlank() &&
            messages.value.any { it.id == replaceMessageId }
        val placeholderId = if (canReplaceExisting) replaceMessageId!! else UUID.randomUUID().toString()
        if (canReplaceExisting) {
            chatStore.updateMessage(targetThreadId, placeholderId, persistToDisk = false) { prev ->
                prev.copy(
                    text = "Thinking...",
                    isError = false,
                    isLocalFallback = false,
                    sourceLabel = "Streaming...",
                    retryPrompt = null,
                    images = emptyList()
                )
            }
        } else {
            chatStore.appendMessage(
                targetThreadId,
                ChatMessage(id = placeholderId, sender = "swift", text = "Thinking...", sourceLabel = "Streaming...")
            )
        }

        activeAiJob = viewModelScope.launch {
            try {
                val result = aiService.sendMessageDetailed(
                    prompt = query,
                    toolBridge = buildDeviceToolUiBridge(),
                    enableDeviceTools = true
                ) { partial ->
                    chatStore.updateMessage(targetThreadId, placeholderId, persistToDisk = false) { it.copy(text = partial, sourceLabel = "Streaming...") }
                }
                when (result) {
                    is AiResponseResult.Success -> {
                        _lastFailedPrompt.value = null
                        com.example.system.SwiftActionHistoryStore.updateConversationText(assistantText = result.text)
                        var savedMsg: ChatMessage? = null
                        val toolSuffix = if (result.executedTools.isNotEmpty()) " · ${result.executedTools.distinct().size} tool(s)" else ""
                        chatStore.updateMessage(targetThreadId, placeholderId, persistToDisk = true) { msg ->
                            val isCloud = result.source.isCloud
                            msg.copy(
                                text = result.text,
                                isError = false,
                                isLocalFallback = !isCloud,
                                sourceLabel = if (isCloud) "${result.source.badge} · ${result.modelUsed} (${result.durationMs}ms)$toolSuffix" else result.source.badge,
                                retryPrompt = null,
                                images = result.producedImages
                            ).also { savedMsg = it }
                        }
                        if (result.producedImages.isNotEmpty()) {
                            lastPresentedImage = result.producedImages.first()
                            com.example.system.SwiftActionHistoryStore.updateImageContext(result.producedImages.first())
                        }
                        savedMsg?.let { cloudSyncManager.syncMessage(targetThreadId, it) }
                        cloudSyncManager.recordCommandExecuted(commandsDelta = 0L, messagesDelta = 1L)
                        val shouldSpeak = fromVoice || com.example.util.SwiftVoicePrefsStore.isAutoSpeakEnabled(getApplication())
                        speakThen(result.text, shouldSpeak) {
                            if (fromVoice) ensureInAppWakeWordIfAllowed()
                        }
                    }
                    is AiResponseResult.Error -> {
                        _lastFailedPrompt.value = query
                        chatStore.updateMessage(targetThreadId, placeholderId, persistToDisk = true) { msg ->
                            msg.copy(text = result.userMessage, isError = true, isLocalFallback = false, sourceLabel = result.errorType.label, retryPrompt = if (result.canRetry) query else null)
                        }
                        voiceEngine.setIdle()
                        if (fromVoice) ensureInAppWakeWordIfAllowed()
                    }
                }
            } catch (e: CancellationException) {
                voiceEngine.setIdle()
                throw e
            } catch (e: Exception) {
                _lastFailedPrompt.value = query
                chatStore.updateMessage(targetThreadId, placeholderId, persistToDisk = true) { msg ->
                    msg.copy(text = "Couldn't complete that request (${e.message ?: "Unexpected error"}). Tap Retry to try again.", isError = true, sourceLabel = "Error", retryPrompt = query)
                }
                voiceEngine.setIdle()
            } finally {
                _isAiLoading.value = false
                if (voiceEngine.voiceState.value == com.example.util.AssistantVoiceState.PROCESSING) voiceEngine.setIdle()
            }
        }
    }

    private fun handleUniversalActionIntent(
        targetThreadId: String,
        rawPrompt: String,
        fromVoice: Boolean,
        replaceMessageId: String? = null
    ) {
        viewModelScope.launch {
            val appCtx = getApplication<Application>()
            val installedApps = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.example.system.AppIntegrationManager.getAllInstalledLaunchableApps(appCtx)
            }
            val plan = com.example.data.ai.SwiftUniversalPlanner.planActions(
                rawPrompt = rawPrompt,
                context = com.example.system.SwiftActionHistoryStore.snapshot(),
                installedApps = installedApps,
                pairedDevices = connectManager.devices.value,
                codeProjects = _codeProjects.value,
                libraryItems = libraryManager.items.value,
                libraryFolders = libraryManager.folders.value
            )

            if (!plan.isExecutableAction) {
                runConversationAi(targetThreadId, rawPrompt, fromVoice, replaceMessageId)
                return@launch
            }

            if (plan.blockedReason != null) {
                val blockedMsg = plan.blockedReason
                com.example.system.SwiftActionHistoryStore.recordExecution(
                    com.example.data.ai.ActionExecutionRecord(
                        id = UUID.randomUUID().toString(),
                        intent = rawPrompt,
                        resolvedTarget = "Security Policy",
                        environment = plan.steps.firstOrNull()?.environment ?: com.example.data.ai.ActionEnvironment.ANDROID_PHONE,
                        selectedCapability = "Safety Gate",
                        status = com.example.data.ai.ActionExecutionStatus.NEEDS_CONFIRMATION,
                        verificationResult = blockedMsg
                    )
                )
                appendLocalReply(targetThreadId, blockedMsg, "Security Policy", fromVoice)
                return@launch
            }

            if (plan.clarificationQuestion != null) {
                val question = plan.clarificationQuestion
                _pendingActionConfirmation.value = com.example.data.ai.PendingActionConfirmation(
                    id = UUID.randomUUID().toString(),
                    title = "Clarify Action Target",
                    message = question,
                    plan = plan,
                    isDestructive = false,
                    choices = plan.pendingChoices
                )
                appendLocalReply(targetThreadId, question, "Clarification Needed", fromVoice)
                return@launch
            }

            if (plan.requiresUserConfirmation) {
                val confirmMsg = plan.confirmationMessage ?: "Please confirm before running this sensitive action."
                _pendingActionConfirmation.value = com.example.data.ai.PendingActionConfirmation(
                    id = UUID.randomUUID().toString(),
                    title = "Confirmation Required",
                    message = confirmMsg,
                    plan = plan,
                    isDestructive = true
                )
                appendLocalReply(targetThreadId, confirmMsg, "Safety Confirmation", fromVoice)
                return@launch
            }

            executeSemanticPlan(targetThreadId, plan, fromVoice)
        }
    }

    fun confirmPendingAction(selectedChoice: com.example.data.ai.FuzzyCandidate? = null) {
        val pending = _pendingActionConfirmation.value ?: return
        _pendingActionConfirmation.value = null
        val updatedSteps = pending.plan.steps.map { step ->
            val needsChoice = selectedChoice != null &&
                (step.confidence != com.example.data.ai.FuzzyMatchConfidence.HIGH || step.choices.size > 1)
            when {
                needsChoice && selectedChoice != null -> step.copy(
                    resolvedTarget = selectedChoice.displayName,
                    targetIdentifier = selectedChoice.identifier,
                    confidence = com.example.data.ai.FuzzyMatchConfidence.HIGH,
                    choices = listOf(selectedChoice),
                    requiresConfirmation = false,
                    isDestructive = false
                )
                else -> step.copy(requiresConfirmation = false, isDestructive = false)
            }
        }
        val approvedPlan = pending.plan.copy(
            steps = updatedSteps,
            clarificationQuestion = null,
            requiresUserConfirmation = false
        )
        updatedSteps.forEach { step ->
            val toolKey = step.actionId.name.lowercase()
            val targetName = step.targetIdentifier?.ifBlank { step.resolvedTarget } ?: step.resolvedTarget
            com.example.core.foundation.SwiftSentinelGate.grantCapability(
                toolId = toolKey,
                target = targetName,
                conversationId = activeThreadId.value,
                lifetime = com.example.core.foundation.GrantLifetime.ONCE
            )
            if (step.actionId == com.example.data.ai.CanonicalActionId.UNINSTALL_APP) {
                com.example.core.foundation.SwiftSentinelGate.grantCapability(
                    toolId = "uninstall_app",
                    target = targetName,
                    conversationId = activeThreadId.value,
                    lifetime = com.example.core.foundation.GrantLifetime.ONCE
                )
            }
        }
        viewModelScope.launch {
            executeSemanticPlan(activeThreadId.value, approvedPlan, fromVoice = false)
        }
    }

    fun cancelPendingAction() {
        val pending = _pendingActionConfirmation.value ?: return
        _pendingActionConfirmation.value = null
        com.example.system.SwiftActionHistoryStore.recordExecution(
            com.example.data.ai.ActionExecutionRecord(
                id = UUID.randomUUID().toString(),
                intent = pending.plan.rawPrompt,
                resolvedTarget = pending.title,
                environment = pending.plan.steps.firstOrNull()?.environment ?: com.example.data.ai.ActionEnvironment.ANDROID_PHONE,
                selectedCapability = "Confirmation Gate",
                status = com.example.data.ai.ActionExecutionStatus.CANCELLED,
                verificationResult = "Action cancelled by user."
            )
        )
        showNotification("Action cancelled")
        appendLocalReply(activeThreadId.value, "Cancelled: ${pending.message}", "Cancelled", fromVoice = false)
    }

    private suspend fun executeSemanticPlan(
        targetThreadId: String,
        plan: com.example.data.ai.SemanticActionPlan,
        fromVoice: Boolean
    ) {
        _isAiLoading.value = true
        voiceEngine.setProcessing()
        try {
            val report = com.example.system.SwiftActionExecutor.executePlan(
                context = getApplication(),
                plan = plan,
                callbacks = object : com.example.system.SwiftActionCallbacks {
                    override suspend fun createNote(title: String, content: String): String {
                        addNote(title, content, "Universal Engine")
                        return "Saved note: \"$content\""
                    }

                    override suspend fun createCodeProject(prompt: String, languageHint: String?): Pair<String, String> {
                        val lang = com.example.data.model.SwiftCodeLanguage.fromId(languageHint ?: "python")
                        val project = createCodeProject(
                            title = com.example.data.chat.SwiftChatHistoryStore.smartTitleFromPrompt(prompt),
                            language = lang,
                            description = prompt,
                            linkedThreadId = targetThreadId
                        )
                        return project.id to "Created ${project.title} (${lang.displayName}, ${project.files.size} files) in Coding Studio."
                    }

                    override suspend fun fixCodeWithAi(codeContext: String, instruction: String): String {
                        val res = aiService.sendMessageDetailed(
                            "Inspect and fix issues in the following code.\nInstruction: $instruction\n\nCode:\n$codeContext"
                        )
                        return when (res) {
                            is AiResponseResult.Success -> res.text
                            is AiResponseResult.Error -> "Could not analyze/fix code: ${res.userMessage}"
                        }
                    }

                    override suspend fun runAiTask(prompt: String): String {
                        return when (val res = aiService.sendMessageDetailed(prompt)) {
                            is AiResponseResult.Success -> res.text
                            is AiResponseResult.Error -> res.userMessage
                        }
                    }
                }
            )

            if (report.collectedImages.isNotEmpty()) {
                lastPresentedImage = report.collectedImages.first()
                com.example.system.SwiftActionHistoryStore.updateImageContext(report.collectedImages.first())
            }
            if (report.latestResearchReport != null) {
                _latestResearchReport.value = report.latestResearchReport
            }
            if (report.openedProjectId != null) {
                selectCodeProject(report.openedProjectId)
            }
            when (report.navigateToScreen) {
                "CODING_STUDIO" -> navigateTo(ScreenDestination.CODING_STUDIO)
                "LIBRARY" -> navigateTo(ScreenDestination.LIBRARY)
                "CONNECT_HUB" -> navigateTo(ScreenDestination.CONNECT_HUB)
                "RESEARCH" -> navigateTo(ScreenDestination.RESEARCH)
                "UPDATES" -> navigateTo(ScreenDestination.UPDATES)
                "CHANGELOG" -> navigateTo(ScreenDestination.CHANGELOG)
                "DIAGNOSTICS", "TOOLS" -> navigateTo(ScreenDestination.TOOLS)
            }
            when (report.pendingConsentKind) {
                "MEDIA_PROJECTION_SCREENSHOT" -> {
                    _pendingDeviceConsent.value = PendingDeviceConsent.MediaProjectionScreenshot(report.analyzeScreenshotAfter)
                }
                "MEDIA_PROJECTION_RECORDING" -> {
                    _pendingDeviceConsent.value = PendingDeviceConsent.MediaProjectionRecording
                }
                "CAMERA_TAKE_PICTURE" -> {
                    _pendingDeviceConsent.value = PendingDeviceConsent.CameraPhotoCapture
                }
                "RUNTIME_PERMISSION" -> {
                    val perm = report.pendingConsentDetail ?: android.Manifest.permission.RECORD_AUDIO
                    _pendingDeviceConsent.value = PendingDeviceConsent.RuntimePermission(perm, plan.rawPrompt)
                }
                "SPECIAL_SETTING" -> {
                    _pendingDeviceConsent.value = PendingDeviceConsent.SpecialSetting(
                        kind = report.pendingConsentDetail ?: "ACCESSIBILITY",
                        title = "Enable Android Permission"
                    )
                }
            }

            com.example.system.SwiftActionHistoryStore.updateConversationText(assistantText = report.summaryText)
            val msg = ChatMessage(
                sender = "swift",
                text = report.summaryText,
                isLocalFallback = report.stepResults.none {
                    it.step.actionId == com.example.data.ai.CanonicalActionId.FIX_OR_DEBUG_CODE ||
                        it.step.actionId == com.example.data.ai.CanonicalActionId.AI_CONVERSATION_TASK
                },
                isError = report.overallStatus == com.example.data.ai.ActionExecutionStatus.FAILED,
                sourceLabel = "Universal Engine · ${report.overallStatus.label}",
                images = report.collectedImages,
                codeProjectId = report.openedProjectId
            )
            chatStore.appendMessage(targetThreadId, msg)
            cloudSyncManager.syncMessage(targetThreadId, msg)
            val shouldSpeak = fromVoice || com.example.util.SwiftVoicePrefsStore.isAutoSpeakEnabled(getApplication())
            speakThen(report.summaryText.take(260), shouldSpeak) {
                if (fromVoice) ensureInAppWakeWordIfAllowed()
            }
        } finally {
            _isAiLoading.value = false
            if (voiceEngine.voiceState.value == com.example.util.AssistantVoiceState.PROCESSING) {
                voiceEngine.setIdle()
            }
        }
    }

    private fun handleCreateImageIntent(threadId: String, prompt: String, fromVoice: Boolean) {
        activeAiJob?.cancel()
        _isAiLoading.value = true
        voiceEngine.setProcessing()
        val placeholderId = UUID.randomUUID().toString()
        chatStore.appendMessage(
            threadId,
            ChatMessage(id = placeholderId, sender = "swift", text = "Creating image: \"$prompt\"...", sourceLabel = "Image Studio")
        )
        activeAiJob = viewModelScope.launch {
            try {
                val res = com.example.system.SwiftImageAssistant.createAiImage(getApplication(), prompt)
                res.onSuccess { item ->
                    lastPresentedImage = item
                    com.example.system.SwiftActionHistoryStore.updateImageContext(item)
                    var savedMsg: ChatMessage? = null
                    val reply = "Here's your created image for \"$prompt\". Tap Save to Album or Move Anywhere below it!"
                    chatStore.updateMessage(threadId, placeholderId, persistToDisk = true) { prev ->
                        prev.copy(
                            text = reply,
                            isError = false,
                            sourceLabel = item.sourceName,
                            images = listOf(item)
                        ).also { savedMsg = it }
                    }
                    savedMsg?.let { cloudSyncManager.syncMessage(threadId, it) }
                    val shouldSpeak = fromVoice || com.example.util.SwiftVoicePrefsStore.isAutoSpeakEnabled(getApplication())
                    speakThen("Image ready for $prompt.", shouldSpeak) {
                        if (fromVoice) ensureInAppWakeWordIfAllowed()
                    }
                }.onFailure { err ->
                    val errText = err.message ?: "Couldn't create that image."
                    chatStore.updateMessage(threadId, placeholderId, persistToDisk = true) { prev ->
                        prev.copy(text = errText, isError = true, sourceLabel = "Image Error", retryPrompt = "Create image of $prompt")
                    }
                    voiceEngine.setIdle()
                    if (fromVoice) ensureInAppWakeWordIfAllowed()
                }
            } finally {
                _isAiLoading.value = false
            }
        }
    }

    private fun handleSearchWebImagesIntent(threadId: String, query: String, fromVoice: Boolean) {
        activeAiJob?.cancel()
        _isAiLoading.value = true
        voiceEngine.setProcessing()
        val placeholderId = UUID.randomUUID().toString()
        chatStore.appendMessage(
            threadId,
            ChatMessage(id = placeholderId, sender = "swift", text = "Searching images for \"$query\"...", sourceLabel = "Image Search")
        )
        activeAiJob = viewModelScope.launch {
            try {
                val res = com.example.system.SwiftImageAssistant.searchWebImages(getApplication(), query)
                res.onSuccess { list ->
                    if (list.isEmpty()) {
                        val emptyMsg = "I couldn't find any web images matching \"$query\". Try a different keyword!"
                        chatStore.updateMessage(threadId, placeholderId, persistToDisk = true) { prev ->
                            prev.copy(text = emptyMsg, sourceLabel = "Image Search", isLocalFallback = true)
                        }
                        speakThen(emptyMsg, fromVoice) { if (fromVoice) ensureInAppWakeWordIfAllowed() }
                    } else {
                        lastPresentedImage = list.first()
                        com.example.system.SwiftActionHistoryStore.updateImageContext(list.first())
                        val reply = "Found ${list.size} image(s) for \"$query\". Tap any image to view full screen, Save to Album, or Move Anywhere."
                        var savedMsg: ChatMessage? = null
                        chatStore.updateMessage(threadId, placeholderId, persistToDisk = true) { prev ->
                            prev.copy(text = reply, isError = false, sourceLabel = "Web Images", images = list).also { savedMsg = it }
                        }
                        savedMsg?.let { cloudSyncManager.syncMessage(threadId, it) }
                        val shouldSpeak = fromVoice || com.example.util.SwiftVoicePrefsStore.isAutoSpeakEnabled(getApplication())
                        speakThen("Found ${list.size} images for $query.", shouldSpeak) {
                            if (fromVoice) ensureInAppWakeWordIfAllowed()
                        }
                    }
                }.onFailure { err ->
                    val errText = err.message ?: "Image search failed."
                    chatStore.updateMessage(threadId, placeholderId, persistToDisk = true) { prev ->
                        prev.copy(text = errText, isError = true, sourceLabel = "Search Error", retryPrompt = "Find images of $query")
                    }
                    voiceEngine.setIdle()
                    if (fromVoice) ensureInAppWakeWordIfAllowed()
                }
            } finally {
                _isAiLoading.value = false
            }
        }
    }

    private fun handleFindDeviceImagesIntent(threadId: String, query: String, fromVoice: Boolean) {
        viewModelScope.launch {
            val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.example.system.SwiftImageAssistant.findDeviceImages(getApplication(), query)
            }
            if (found.isEmpty()) {
                val msg = if (query.isBlank()) {
                    "No images found in device storage yet."
                } else {
                    "No photos on this device matched \"$query\"."
                }
                appendLocalReply(threadId, msg, "Device Gallery", fromVoice)
            } else {
                lastPresentedImage = found.first()
                val label = if (query.isBlank()) "your latest device photos" else "\"$query\""
                val reply = "Found ${found.size} photo(s) for $label on your phone."
                val chatMsg = ChatMessage(
                    sender = "swift",
                    text = reply,
                    isLocalFallback = true,
                    sourceLabel = "Device Gallery",
                    images = found
                )
                chatStore.appendMessage(threadId, chatMsg)
                cloudSyncManager.syncMessage(threadId, chatMsg)
                val shouldSpeak = fromVoice || com.example.util.SwiftVoicePrefsStore.isAutoSpeakEnabled(getApplication())
                speakThen(reply, shouldSpeak) {
                    if (fromVoice) ensureInAppWakeWordIfAllowed()
                }
            }
        }
    }

    private fun handleSaveLatestImageToAlbumIntent(threadId: String, albumName: String, fromVoice: Boolean) {
        val candidate = lastPresentedImage ?: messages.value.asReversed().firstNotNullOfOrNull { it.images.firstOrNull() }
        if (candidate == null) {
            appendLocalReply(
                threadId,
                "Ask me to create or find an image first, then say \"Save this image to $albumName\" or tap Save to Album.",
                "Gallery",
                fromVoice
            )
            return
        }
        viewModelScope.launch {
            val res = com.example.system.SwiftImageAssistant.saveImageToAlbum(getApplication(), candidate, albumName)
            res.onSuccess { msg ->
                appendLocalReply(threadId, msg, "Album Saved", fromVoice)
            }.onFailure { err ->
                appendLocalReply(threadId, err.message ?: "Could not save image.", "Gallery Error", fromVoice)
            }
        }
    }

    fun saveImageToAlbum(image: ChatImageItem, albumName: String = "SWIFT") {
        viewModelScope.launch {
            val res = com.example.system.SwiftImageAssistant.saveImageToAlbum(getApplication(), image, albumName)
            res.onSuccess { msg -> showNotification(msg) }
                .onFailure { err -> showNotification(err.message ?: "Unable to save image to album.") }
        }
    }

    fun exportImageToUri(image: ChatImageItem, destinationUri: android.net.Uri) {
        viewModelScope.launch {
            val res = com.example.system.SwiftImageAssistant.exportImageToUri(getApplication(), image, destinationUri)
            res.onSuccess { msg -> showNotification(msg) }
                .onFailure { err -> showNotification(err.message ?: "Unable to move image.") }
        }
    }

    private fun speakThen(text: String, shouldSpeak: Boolean, afterDone: () -> Unit = {}) {
        val cleanSpeech = com.example.util.SwiftVoiceEngine.toSpeakableText(text)
        if (!shouldSpeak || cleanSpeech.isBlank()) {
            voiceEngine.setIdle()
            afterDone()
            return
        }
        micManager.onAssistantSpeaking()
        voiceEngine.speak(cleanSpeech) {
            afterDone()
        }
    }

    private fun appendLocalReply(threadId: String, reply: String, label: String, fromVoice: Boolean) {
        showNotification(reply)
        val msg = ChatMessage(sender = "swift", text = reply, isLocalFallback = true, sourceLabel = label)
        chatStore.appendMessage(threadId, msg)
        viewModelScope.launch { cloudSyncManager.syncMessage(threadId, msg) }
        val shouldSpeak = fromVoice || com.example.util.SwiftVoicePrefsStore.isAutoSpeakEnabled(getApplication())
        speakThen(reply, shouldSpeak) {
            if (fromVoice) ensureInAppWakeWordIfAllowed()
        }
    }

    fun startInAppUserListen(onFallbackPromptRequired: (() -> Unit)? = null) {
        val app = getApplication<Application>()
        val hasMic = androidx.core.content.ContextCompat.checkSelfPermission(
            app,
            android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            voiceEngine.setIdle()
            showNotification("Microphone permission is required to listen.")
            return
        }
        voiceEngine.setListening()
        micManager.startListeningToUser(
            owner = "AssistantScreen",
            onResult = { spoken ->
                voiceEngine.setIdle()
                if (spoken.isNotBlank()) {
                    sendUserMessage(spoken, fromVoice = true)
                } else {
                    showNotification("Didn't catch any speech. Tap the mic and speak clearly.")
                    ensureInAppWakeWordIfAllowed()
                }
            },
            onError = { err ->
                voiceEngine.setIdle()
                showNotification("Mic: $err")
                val shouldOfferSystemPopup = onFallbackPromptRequired != null && (
                    err.contains("not available", ignoreCase = true) ||
                        err.contains("unavailable", ignoreCase = true) ||
                        err.contains("Client error", ignoreCase = true) ||
                        err.contains("Recognizer busy", ignoreCase = true) ||
                        err.contains("did not respond", ignoreCase = true)
                    )
                if (shouldOfferSystemPopup) {
                    onFallbackPromptRequired?.invoke()
                } else {
                    ensureInAppWakeWordIfAllowed()
                }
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
            ScreenDestination.PROFILE, ScreenDestination.SETTINGS, ScreenDestination.LIBRARY,
            ScreenDestination.CODING_STUDIO, ScreenDestination.CONNECT_HUB, ScreenDestination.RESEARCH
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
                if (command.isBlank()) {
                    micManager.onAssistantSpeaking()
                    voiceEngine.speakWakeGreeting {
                        startInAppUserListen()
                    }
                } else if (lower == "open bar" || lower.contains("open console")) {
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
        val app = getApplication<Application>()
        val hasMic = androidx.core.content.ContextCompat.checkSelfPermission(
            app,
            android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            _isVoiceTesting.value = false
            voiceEngine.setIdle()
            showNotification("Microphone permission is required to test the mic.")
            return
        }
        _isVoiceTesting.value = true
        voiceEngine.setListening()
        micManager.startListeningToUser(
            owner = "MicVoiceTest",
            onResult = { spoken ->
                _isVoiceTesting.value = false
                voiceEngine.setIdle()
                if (spoken.isNotBlank()) {
                    showNotification("Mic working! Heard: \"$spoken\"")
                } else {
                    showNotification("Mic active — no speech detected.")
                }
                ensureInAppWakeWordIfAllowed()
            },
            onError = { err ->
                _isVoiceTesting.value = false
                voiceEngine.setIdle()
                showNotification("Mic Test: $err")
                ensureInAppWakeWordIfAllowed()
            }
        )
    }

    fun addNote(title: String, content: String, category: String = "General") {
        val mem = memoryManager.remember(title, content, category)
        com.example.system.SwiftActionHistoryStore.updateConversationText(assistantText = content)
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

    fun isElevenLabsConnected(): Boolean {
        val store = com.example.data.security.SwiftSecureStore(getApplication())
        return com.example.data.security.SwiftKeyConfigProvider.getElevenLabsKey(store).isNotBlank()
    }

    fun setAutoSpeakResponses(enabled: Boolean) {
        com.example.util.SwiftVoicePrefsStore.setAutoSpeak(getApplication(), enabled)
        showNotification(if (enabled) "Auto-speak voice replies enabled" else "Auto-speak muted for typed messages")
    }

    fun setAssistantLanguage(languageCode: String) {
        val spec = com.example.data.model.SwiftLanguageCatalog.findByCode(languageCode)
        val updated = voicePreferences.value.copy(languageCode = spec.code, accentLabel = spec.label)
        voiceEngine.applyPreferences(updated, persist = true)
        viewModelScope.launch {
            cloudSyncManager.savePrivacyAndVoicePreferences(voice = updated)
        }
        if (com.example.system.SwiftAssistantPowerPrefs.isEnabled(getApplication()) &&
            !com.example.system.SwiftFloatingOverlayService.isRunning.value
        ) {
            ensureInAppWakeWordIfAllowed()
        }
        showNotification("SWIFT language: ${spec.label}")
    }

    fun selectElevenLabsVoice(preset: com.example.util.ElevenLabsVoicePreset) {
        val useEleven = isElevenLabsConnected()
        val updated = voicePreferences.value.copy(
            provider = if (useEleven) "elevenlabs" else voicePreferences.value.provider,
            voiceId = preset.voiceId,
            elevenLabsVoiceId = preset.voiceId,
            voiceName = preset.name,
            gender = preset.gender,
            style = preset.style,
            accentLabel = preset.accent
        )
        voiceEngine.applyPreferences(updated, persist = true)
        viewModelScope.launch {
            cloudSyncManager.savePrivacyAndVoicePreferences(voice = updated)
        }
        showNotification(
            if (useEleven) "Switched voice to ${preset.name} (ElevenLabs)"
            else "Selected ${preset.name} — connect ElevenLabs API key to stream neural audio"
        )
    }

    fun fetchElevenLabsVoices() {
        val uid = authManager.getActiveSession()?.userId
        viewModelScope.launch {
            val res = connectionsManager.fetchElevenLabsVoices(uid)
            res.onSuccess { list ->
                showNotification("Loaded ${list.size} ElevenLabs voices")
            }.onFailure { err ->
                showNotification(err.message ?: "Unable to fetch ElevenLabs voices")
            }
        }
    }

    suspend fun connectElevenLabsKeyAndSwitch(apiKey: String): Result<String> {
        val uid = authManager.getActiveSession()?.userId
        val res = connectionsManager.connectElevenLabsKey(uid, apiKey)
        if (res.isSuccess) {
            val updated = voicePreferences.value.copy(provider = "elevenlabs")
            voiceEngine.applyPreferences(updated, persist = true)
            cloudSyncManager.savePrivacyAndVoicePreferences(voice = updated)
        }
        return res
    }

    fun updateElevenLabsKey(apiKey: String) {
        val uid = authManager.getActiveSession()?.userId
        viewModelScope.launch {
            if (apiKey.isBlank()) {
                connectionsManager.disconnectProvider(uid, "elevenlabs")
                val reverted = voicePreferences.value.copy(provider = "android_tts")
                voiceEngine.applyPreferences(reverted, persist = true)
                cloudSyncManager.savePrivacyAndVoicePreferences(voice = reverted)
                showNotification("ElevenLabs key removed")
            } else {
                val res = connectElevenLabsKeyAndSwitch(apiKey)
                showNotification(res.getOrElse { it.message ?: "Invalid ElevenLabs key" })
            }
        }
    }

    fun logout(context: Context? = null) {
        viewModelScope.launch {
            runCatching { connectManager.markCurrentDeviceOffline() }
            authManager.clearSession {
                if (context != null) {
                    withContext(NonCancellable) {
                        androidx.credentials.CredentialManager.create(context)
                            .clearCredentialState(androidx.credentials.ClearCredentialStateRequest())
                    }
                }
            }
            connectManager.bindUser("guest")
            voiceQueriesJob?.cancel()
            _voiceQueriesState.value = VoiceQueriesUiState.Success(emptyList())
            cloudSyncManager.clearInMemoryState()
            chatStore.bindToUser(null)
            _authErrorBanner.value = null
            _googleSetupHintName.value = ""
            _googleSetupEmail.value = ""
            _userProfile.value = null
            _notes.value = emptyList()
            _logs.value = emptyList()
            navigateTo(ScreenDestination.AUTH, clearBackStack = true)
        }
    }

    fun completeAccountDeletionCleanup() {
        viewModelScope.launch { connectManager.bindUser("guest") }
        voiceQueriesJob?.cancel()
        _voiceQueriesState.value = VoiceQueriesUiState.Success(emptyList())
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
    fun hasAllFilesAccess(context: Context): Boolean = com.example.system.AppIntegrationManager.hasAllFilesAccess(context)
    fun openAllFilesAccessSettings(context: Context) = com.example.system.AppIntegrationManager.openAllFilesAccessSettings(context)
    fun openFilesViewer(context: Context) = com.example.system.AppIntegrationManager.openFilesViewer(context)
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

    fun performSystemScreenshot(analyzeAfter: Boolean = false) {
        val appCtx = getApplication<Application>()
        val a11y = com.example.system.SwiftAccessibilityService.activeService()
        if (a11y != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            a11y.captureScreenshotBitmap { bmp ->
                if (bmp != null) {
                    com.example.system.SwiftScreenCaptureService.persistCapturedBitmap(appCtx, bmp, analyzeAfter)
                } else {
                    _pendingDeviceConsent.value = PendingDeviceConsent.MediaProjectionScreenshot(analyzeAfter)
                }
            }
        } else {
            _pendingDeviceConsent.value = PendingDeviceConsent.MediaProjectionScreenshot(analyzeAfter)
        }
    }

    fun dismissPendingConsent() {
        _pendingDeviceConsent.value = null
    }

    fun requestMediaProjectionScreenshot(analyzeAfter: Boolean = false) {
        _pendingDeviceConsent.value = PendingDeviceConsent.MediaProjectionScreenshot(analyzeAfter)
    }

    fun requestCameraPhotoCapture() {
        val appCtx = getApplication<Application>()
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            appCtx,
            android.Manifest.permission.CAMERA
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) {
            _pendingDeviceConsent.value = PendingDeviceConsent.CameraPhotoCapture
        } else {
            _pendingDeviceConsent.value = PendingDeviceConsent.RuntimePermission(
                permission = android.Manifest.permission.CAMERA,
                resumePrompt = "Take a photo"
            )
        }
    }

    fun onMediaProjectionConsentResult(
        granted: Boolean,
        resultCode: Int,
        data: Intent?,
        consent: PendingDeviceConsent?
    ) {
        _pendingDeviceConsent.value = null
        val appCtx = getApplication<Application>()
        if (!granted || data == null) {
            showNotification("Screen capture permission declined")
            appendLocalReply(activeThreadId.value, "Screen capture permission was declined.", "Permission Declined", fromVoice = false)
            return
        }
        when (consent) {
            is PendingDeviceConsent.MediaProjectionRecording -> {
                com.example.system.SwiftScreenCaptureService.startScreenRecording(appCtx, resultCode, data)
                showNotification("Screen recording started (Movies/SWIFT Recordings)")
                appendLocalReply(activeThreadId.value, "🎥 Screen recording started. Say \"stop recording\" when finished.", "Screen Recorder", fromVoice = false)
            }
            is PendingDeviceConsent.MediaProjectionScreenshot -> {
                com.example.system.SwiftScreenCaptureService.startScreenshotCapture(
                    context = appCtx,
                    resultCode = resultCode,
                    data = data,
                    analyzeAfter = consent.analyzeAfter
                )
                showNotification("Capturing screenshot...")
            }
            else -> Unit
        }
    }

    fun onCameraPhotoCaptured(file: java.io.File?) {
        _pendingDeviceConsent.value = null
        if (file == null || !file.exists() || file.length() <= 0L) {
            showNotification("Camera photo capture cancelled")
            return
        }
        val uri = android.net.Uri.fromFile(file)
        val item = ChatImageItem(
            title = "Camera Photo (${file.name})",
            localUri = uri.toString(),
            localCachePath = file.absolutePath,
            sourceName = "SWIFT Camera",
            origin = "camera"
        )
        lastPresentedImage = item
        com.example.system.SwiftActionHistoryStore.updateImageContext(item)
        val tid = activeThreadId.value
        val msg = ChatMessage(
            sender = "swift",
            text = "Captured camera photo (${file.length() / 1024} KB). You can inspect, edit, or save it to Library.",
            sourceLabel = "Camera Capture",
            images = listOf(item),
            isLocalFallback = true
        )
        chatStore.appendMessage(tid, msg)
        viewModelScope.launch { cloudSyncManager.syncMessage(tid, msg) }
        showNotification("Photo captured (${file.name})")
    }

    fun onRuntimePermissionResult(permission: String, granted: Boolean, resumePrompt: String?) {
        _pendingDeviceConsent.value = null
        if (granted) {
            showNotification("Permission granted")
            if (permission == android.Manifest.permission.CAMERA) {
                _pendingDeviceConsent.value = PendingDeviceConsent.CameraPhotoCapture
            } else if (!resumePrompt.isNullOrBlank()) {
                sendUserMessage(resumePrompt, fromVoice = false, skipDuplicateUserBubble = true)
            }
        } else {
            val friendly = permission.substringAfterLast('.')
            showNotification("$friendly permission denied")
            appendLocalReply(activeThreadId.value, "$friendly permission was denied. Enable it in Permissions or Android Settings to continue.", "Permission Denied", fromVoice = false)
        }
    }

    private fun handleCapturedScreenshotArtifact(artifact: com.example.system.SwiftScreenshotArtifact) {
        val imgUri = artifact.galleryUri ?: android.net.Uri.fromFile(java.io.File(artifact.filePath)).toString()
        val item = ChatImageItem(
            title = "Screenshot (${artifact.width}×${artifact.height})",
            localUri = imgUri,
            localCachePath = artifact.filePath,
            sourceName = "SWIFT Screenshot",
            origin = "screenshot"
        )
        lastPresentedImage = item
        com.example.system.SwiftActionHistoryStore.updateImageContext(item)
        val tid = activeThreadId.value
        val savedLocation = artifact.galleryUri ?: artifact.filePath
        val msg = ChatMessage(
            sender = "swift",
            text = "📸 Screenshot captured (${artifact.width}×${artifact.height}) and saved to $savedLocation.",
            sourceLabel = "Screenshot Captured",
            images = listOf(item),
            isLocalFallback = true
        )
        chatStore.appendMessage(tid, msg)
        viewModelScope.launch { cloudSyncManager.syncMessage(tid, msg) }
        showNotification("Screenshot saved (${artifact.width}×${artifact.height})")

        if (artifact.analyzeAfterCapture && networkStatus.value.isOnline) {
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val bmp = android.graphics.BitmapFactory.decodeFile(artifact.filePath) ?: return@launch
                val analysis = aiService.analyzeImage(bmp, "Analyze this screenshot and summarize what is on screen.")
                val analysisMsg = ChatMessage(
                    sender = "swift",
                    text = analysis,
                    sourceLabel = "Vision Screenshot Analysis"
                )
                chatStore.appendMessage(tid, analysisMsg)
                cloudSyncManager.syncMessage(tid, analysisMsg)
            }
        }
    }

    fun renameLocalPhoneAlias(alias: String) {
        com.example.system.SwiftPhoneLanAgent.setAliasName(getApplication(), alias)
        showNotification("Updated this phone's alias to \"${alias.trim()}\"")
    }

    fun renamePairedDeviceAlias(deviceId: String, alias: String) {
        viewModelScope.launch {
            if (connectManager.renameDeviceAlias(deviceId, alias)) {
                showNotification("Renamed device to \"${alias.trim()}\"")
            }
        }
    }

    fun refreshPairedFleet() {
        viewModelScope.launch {
            com.example.system.SwiftLockStateCoordinator.refreshState(getApplication())
            connectManager.registerCurrentAndroidDevice("refresh")
            connectManager.syncDevicesFromCloud()
            val refreshed = connectManager.pingAndRefreshAllDevices()
            val onlineCount = refreshed.count { it.isOnline }
            showNotification("Fleet refreshed: $onlineCount/${refreshed.size} devices online")
        }
    }

    fun connectPairedDevice(deviceId: String) {
        viewModelScope.launch {
            val res = connectManager.connectDevice(deviceId)
            res.onSuccess {
                showNotification("${it.displayLabel()}: ${it.connectionStatusLabel}")
            }.onFailure { err ->
                showNotification(err.message ?: "Unable to connect device")
            }
        }
    }

    fun disconnectPairedDevice(deviceId: String) {
        viewModelScope.launch {
            connectManager.disconnectDevice(deviceId)
            showNotification("Device disconnected")
        }
    }

    fun revokePairedDevice(deviceId: String) {
        viewModelScope.launch {
            connectManager.revokeDevice(deviceId)
            showNotification("Device access revoked")
        }
    }

    fun restorePairedDeviceAccess(deviceId: String) {
        viewModelScope.launch {
            connectManager.restoreDeviceAccess(deviceId)
            showNotification("Device access restored")
        }
    }

    fun unpairPairedDevice(deviceId: String) {
        viewModelScope.launch {
            connectManager.unpairDevice(deviceId)
            showNotification("Device removed from fleet")
        }
    }

    fun dispatchMultiPhoneAction(targetQuery: String, action: String, arg: String = "") {
        viewModelScope.launch {
            val allPhones = connectManager.devices.value.filter { it.platform.equals("android", true) }
            val targets = connectManager.resolveTargetDevices(targetQuery, platformFilter = "android", candidatePool = allPhones)
                .ifEmpty { allPhones }
            if (targets.isEmpty()) {
                showNotification("No paired Android phones found in SWIFT Connect.")
                return@launch
            }
            val summary = connectManager.executeMultiDeviceCommand(targets, action, arg)
            showNotification(summary.toReadableReport().lineSequence().firstOrNull() ?: "Dispatched")
        }
    }

    fun wakeLocalScreen() {
        val (_, msg) = com.example.system.SwiftLockStateCoordinator.wakeScreen(getApplication(), "Manual SWIFT Connect check")
        showNotification(msg)
    }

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

    // ------------------------------------------------------------------------
    // SWIFT 3.0 ECOSYSTEM COORDINATORS (BRANCHING, RETRY, EDIT, IMAGES, RESEARCH, CODING STUDIO, LIBRARY, CONNECT, UPDATES)
    // ------------------------------------------------------------------------

    fun openFullscreenWritingCanvas(title: String, content: String) {
        _fullscreenWritingCanvas.value = title to content
    }

    fun closeFullscreenWritingCanvas() {
        _fullscreenWritingCanvas.value = null
    }

    fun branchThreadFromMessage(messageId: String) {
        val currentId = activeThreadId.value
        val branched = chatStore.branchThreadFromMessage(currentId, messageId)
        if (branched != null) {
            viewModelScope.launch {
                cloudSyncManager.syncThread(branched)
                branched.messages.forEach { m -> cloudSyncManager.syncMessage(branched.id, m) }
            }
            showNotification("Branched into new chat: ${branched.title}")
        }
    }

    fun togglePinThread(threadId: String) {
        val pinned = chatStore.togglePinThread(threadId)
        chatStore.threads.value.firstOrNull { it.id == threadId }?.let { t ->
            viewModelScope.launch { cloudSyncManager.syncThread(t) }
        }
        showNotification(if (pinned) "Pinned chat" else "Unpinned chat")
    }

    fun toggleArchiveThread(threadId: String) {
        val archived = chatStore.toggleArchiveThread(threadId)
        chatStore.threads.value.firstOrNull { it.id == threadId }?.let { t ->
            viewModelScope.launch { cloudSyncManager.syncThread(t) }
        }
        showNotification(if (archived) "Archived chat" else "Unarchived chat")
    }

    fun setMessageFeedback(messageId: String, feedback: String?) {
        val threadId = activeThreadId.value
        chatStore.setMessageFeedback(threadId, messageId, feedback)
        chatStore.getActiveThread().messages.firstOrNull { it.id == messageId }?.let { msg ->
            viewModelScope.launch { cloudSyncManager.syncMessage(threadId, msg) }
        }
    }

    /**
     * Retries an assistant message while keeping the original message intact if the retry fails.
     */
    fun retryAssistantMessage(assistantMessageId: String) {
        if (_isAiLoading.value) return
        val thread = chatStore.getActiveThread()
        val msgIdx = thread.messages.indexOfFirst { it.id == assistantMessageId }
        if (msgIdx < 0) return
        val originalMsg = thread.messages[msgIdx]
        val promptToRun = originalMsg.retryPrompt?.takeIf { it.isNotBlank() }
            ?: thread.messages.subList(0, msgIdx).lastOrNull { it.sender == "user" }?.text?.trim()
            ?: return

        activeAiJob?.cancel()
        _isAiLoading.value = true
        voiceEngine.setProcessing()
        activeAiJob = viewModelScope.launch {
            try {
                val res = aiService.sendMessageDetailed(promptToRun)
                when (res) {
                    is AiResponseResult.Success -> {
                        val isCloud = res.source.isCloud
                        val replacement = originalMsg.copy(
                            text = res.text,
                            isError = false,
                            isLocalFallback = !isCloud,
                            sourceLabel = if (isCloud) "${res.source.badge} · ${res.modelUsed} (${res.durationMs}ms)" else res.source.badge,
                            retryPrompt = null,
                            timestamp = System.currentTimeMillis()
                        )
                        chatStore.replaceAssistantMessage(thread.id, assistantMessageId, replacement)
                        cloudSyncManager.syncMessage(thread.id, replacement)
                        showNotification("Response regenerated")
                    }
                    is AiResponseResult.Error -> {
                        // Preserve original message text untouched and notify user of failure
                        showNotification("Retry failed (${res.errorType.label}) — original answer kept")
                    }
                }
            } finally {
                _isAiLoading.value = false
                if (voiceEngine.voiceState.value == com.example.util.AssistantVoiceState.PROCESSING) {
                    voiceEngine.setIdle()
                }
            }
        }
    }

    fun editUserMessageAndResend(messageId: String, newText: String) {
        val threadId = activeThreadId.value
        val edited = chatStore.editUserMessageAndTruncateFollowing(threadId, messageId, newText) ?: return
        viewModelScope.launch {
            cloudSyncManager.syncThread(chatStore.getActiveThread())
            cloudSyncManager.syncMessage(threadId, edited)
        }
        sendUserMessage(text = edited.text, fromVoice = false, skipDuplicateUserBubble = true)
    }

    fun openImageEditor(image: ChatImageItem) {
        _activeEditImage.value = image
    }

    fun dismissImageEditor() {
        _activeEditImage.value = null
    }

    fun applyNonDestructiveImageEdit(
        source: ChatImageItem,
        filter: com.example.system.SwiftImageFilter,
        crop: com.example.system.SwiftCropRatio,
        caption: String
    ) {
        viewModelScope.launch {
            val res = com.example.system.SwiftImageEditorEngine.applyEdit(
                context = getApplication(),
                source = source,
                filter = filter,
                cropRatio = crop,
                overlayCaption = caption
            )
            res.onSuccess { edited ->
                lastPresentedImage = edited
                _activeEditImage.value = null
                val tid = activeThreadId.value
                val msg = ChatMessage(
                    sender = "swift",
                    text = "Edited image created (${filter.label}, ${crop.label}). Original kept untouched.",
                    sourceLabel = "Image Editor",
                    images = listOf(edited)
                )
                chatStore.appendMessage(tid, msg)
                libraryManager.saveFromChatImage(edited, linkedThreadId = tid)
                showNotification("Edited copy saved to chat & Library")
            }.onFailure { err ->
                showNotification(err.message ?: "Image edit failed")
            }
        }
    }

    fun saveChatImageToLibrary(image: ChatImageItem) {
        viewModelScope.launch {
            val saved = libraryManager.saveFromChatImage(image, linkedThreadId = activeThreadId.value)
            showNotification("Saved '${saved.title}' to SWIFT Library")
        }
    }

    fun runWebResearch(query: String) {
        val clean = query.trim()
        if (clean.isBlank() || _isResearchLoading.value) return
        _isResearchLoading.value = true
        viewModelScope.launch {
            try {
                val res = com.example.system.SwiftResearchEngine.research(getApplication(), clean)
                res.onSuccess { report ->
                    _latestResearchReport.value = report
                }.onFailure { err ->
                    showNotification(err.message ?: "Web research failed")
                }
            } finally {
                _isResearchLoading.value = false
            }
        }
    }

    private fun handleEditImageIntent(threadId: String, instruction: String, fromVoice: Boolean) {
        val candidate = lastPresentedImage ?: messages.value.asReversed().firstNotNullOfOrNull { it.images.firstOrNull() }
        if (candidate == null) {
            appendLocalReply(threadId, "Attach or create/find an image first, then ask me to edit or apply a filter.", "Image Editor", fromVoice)
            return
        }
        val lower = instruction.lowercase()
        val filter = when {
            lower.contains("mono") || lower.contains("black") || lower.contains("noir") -> com.example.system.SwiftImageFilter.NOIR_MONO
            lower.contains("cool") || lower.contains("cyan") || lower.contains("blue") -> com.example.system.SwiftImageFilter.COOL_CYAN
            lower.contains("warm") || lower.contains("amber") -> com.example.system.SwiftImageFilter.WARM_AMBER
            lower.contains("invert") -> com.example.system.SwiftImageFilter.INVERT
            lower.contains("contrast") || lower.contains("crisp") -> com.example.system.SwiftImageFilter.CRISP_CONTRAST
            else -> com.example.system.SwiftImageFilter.CRISP_CONTRAST
        }
        val crop = when {
            lower.contains("square") || lower.contains("1:1") -> com.example.system.SwiftCropRatio.SQUARE
            lower.contains("16:9") || lower.contains("wide") -> com.example.system.SwiftCropRatio.LANDSCAPE_16_9
            lower.contains("9:16") || lower.contains("wallpaper") -> com.example.system.SwiftCropRatio.PORTRAIT_9_16
            else -> com.example.system.SwiftCropRatio.FREE
        }
        applyNonDestructiveImageEdit(candidate, filter, crop, "")
    }

    private fun handleWebResearchIntent(threadId: String, query: String, fromVoice: Boolean) {
        activeAiJob?.cancel()
        _isAiLoading.value = true
        _isResearchLoading.value = true
        val placeholderId = UUID.randomUUID().toString()
        chatStore.appendMessage(threadId, ChatMessage(id = placeholderId, sender = "swift", text = "Researching \"$query\" online...", sourceLabel = "Web Research"))
        activeAiJob = viewModelScope.launch {
            try {
                val res = com.example.system.SwiftResearchEngine.research(getApplication(), query)
                res.onSuccess { report ->
                    _latestResearchReport.value = report
                    val sourcesStr = com.example.system.SwiftResearchEngine.serializeSourcesToJson(report.sources)
                    val msg = ChatMessage(
                        id = placeholderId,
                        sender = "swift",
                        text = report.summaryMarkdown,
                        sourceLabel = "Web Research · ${report.sources.size} source(s)",
                        images = report.relatedImages,
                        sourcesJson = sourcesStr
                    )
                    chatStore.replaceAssistantMessage(threadId, placeholderId, msg)
                    cloudSyncManager.syncMessage(threadId, msg)
                    speakThen("Research ready for $query.", fromVoice) { if (fromVoice) ensureInAppWakeWordIfAllowed() }
                }.onFailure { err ->
                    chatStore.updateMessage(threadId, placeholderId, persistToDisk = true) { prev ->
                        prev.copy(text = err.message ?: "Web research failed.", isError = true, sourceLabel = "Research Error")
                    }
                }
            } finally {
                _isAiLoading.value = false
                _isResearchLoading.value = false
            }
        }
    }

    private fun handleCodingProjectIntent(threadId: String, prompt: String, langHint: String?, fromVoice: Boolean) {
        viewModelScope.launch {
            val lang = com.example.data.model.SwiftCodeLanguage.fromId(langHint ?: "python")
            val project = createCodeProject(
                title = com.example.data.chat.SwiftChatHistoryStore.smartTitleFromPrompt(prompt),
                language = lang,
                description = prompt,
                linkedThreadId = threadId
            )
            val mainFile = project.files.firstOrNull()
            val previewMarkdown = buildString {
                appendLine("### ${project.title} (${lang.displayName})")
                appendLine("Created **${project.files.size} files** in Coding Studio.")
                if (mainFile != null) {
                    appendLine()
                    appendLine("```${lang.id}")
                    appendLine(mainFile.content.trim())
                    appendLine("```")
                }
            }
            val msg = ChatMessage(
                sender = "swift",
                text = previewMarkdown,
                sourceLabel = "Coding Studio · ${lang.displayName}",
                codeProjectId = project.id
            )
            chatStore.appendMessage(threadId, msg)
            cloudSyncManager.syncMessage(threadId, msg)
            if (fromVoice) ensureInAppWakeWordIfAllowed()
        }
    }

    fun executeAutomationPlan(confirmedDestructive: Boolean = false) {
        val plan = _pendingAutomationPlan.value ?: return
        if (plan.steps.any { it.requiresConfirmation } && !confirmedDestructive) {
            showNotification("Confirm sensitive steps before running automation.")
            return
        }
        val uidThreadId = activeThreadId.value
        val onlineDevice = connectManager.devices.value.firstOrNull { it.isOnline }
        viewModelScope.launch {
            val completedSteps = plan.steps.map { step ->
                val resultMsg = when (step.category) {
                    "note" -> {
                        addNote("Automation Note", step.detail, "Workflow")
                        "Saved note"
                    }
                    "pc", "volume", "media", "lock" -> {
                        if (onlineDevice != null) {
                            val act = when {
                                step.detail.contains("mute", true) -> "mute"
                                step.detail.contains("lock", true) -> "lock_pc"
                                step.detail.contains("pause", true) || step.detail.contains("play", true) -> "media_play_pause"
                                step.detail.contains("steam", true) -> "steam_big_picture"
                                else -> "open_app"
                            }
                            connectManager.sendRemoteCommand(onlineDevice, act, step.detail)
                                .getOrElse { it.message ?: "PC error" }
                        } else {
                            "No paired online PC for '${step.title}'"
                        }
                    }
                    "app" -> {
                        val target = step.detail.replace(Regex("^(open|launch|start)\\s+", RegexOption.IGNORE_CASE), "").trim()
                        com.example.system.AppIntegrationManager.launchAppByName(getApplication(), target).message
                    }
                    else -> "Completed step"
                }
                step.copy(completed = true, statusMessage = resultMsg)
            }
            _pendingAutomationPlan.value = null
            chatStore.appendMessage(
                uidThreadId,
                ChatMessage(
                    sender = "swift",
                    text = "Workflow executed (${completedSteps.size} step(s)).",
                    taskSteps = completedSteps.map { "${it.title}: ${it.statusMessage}" },
                    isTaskPlan = true,
                    sourceLabel = "Automation Complete"
                )
            )
        }
    }

    fun cancelAutomationPlan() {
        _pendingAutomationPlan.value = null
        showNotification("Workflow cancelled")
    }

    private fun activeUidOrGuest(): String = authManager.getActiveSession()?.userId ?: "guest"

    fun loadCodeProjectsForUser(userId: String = activeUidOrGuest()) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val entities = com.example.data.local.SwiftRoomDatabase.getInstance(getApplication())
                .ecosystemDao().getProjectsForUser(userId)
            val list = entities.map { e ->
                com.example.data.model.SwiftCodeProject(
                    id = e.id,
                    title = e.title,
                    primaryLanguage = com.example.data.model.SwiftCodeLanguage.fromId(e.primaryLanguageId),
                    description = e.description,
                    files = com.example.system.SwiftCodingStudioEngine.parseFilesJson(e.filesJson),
                    revisions = com.example.system.SwiftCodingStudioEngine.parseRevisionsJson(e.revisionsJson),
                    lastSandboxOutput = e.lastSandboxOutput,
                    linkedThreadId = e.linkedThreadId,
                    createdAt = e.createdAt,
                    updatedAt = e.updatedAt
                )
            }
            _codeProjects.value = list
            if (_activeCodeProjectId.value == null || list.none { it.id == _activeCodeProjectId.value }) {
                _activeCodeProjectId.value = list.firstOrNull()?.id
            }
        }
    }

    suspend fun createCodeProject(
        title: String,
        language: com.example.data.model.SwiftCodeLanguage,
        description: String = "",
        linkedThreadId: String? = null
    ): com.example.data.model.SwiftCodeProject = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val project = com.example.system.SwiftCodingStudioEngine.scaffoldProject(title, language, description, linkedThreadId)
        persistCodeProject(project)
        _activeCodeProjectId.value = project.id
        com.example.system.SwiftActionHistoryStore.updateProjectContext(
            project.id,
            project.title,
            project.files.firstOrNull()?.content
        )
        project
    }

    fun selectCodeProject(projectId: String) {
        _activeCodeProjectId.value = projectId
        _codeProjects.value.firstOrNull { it.id == projectId }?.let { proj ->
            com.example.system.SwiftActionHistoryStore.updateProjectContext(
                proj.id,
                proj.title,
                proj.files.firstOrNull()?.content
            )
        }
    }

    fun updateCodeProjectFile(projectId: String, filePath: String, content: String) {
        val current = _codeProjects.value.firstOrNull { it.id == projectId } ?: return
        val updated = com.example.system.SwiftCodingStudioEngine.updateFileAndRecordRevision(current, filePath, content)
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            persistCodeProject(updated)
        }
    }

    fun runSqlSandboxOnProject(projectId: String, sqlScript: String) {
        val current = _codeProjects.value.firstOrNull { it.id == projectId } ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val out = com.example.system.SwiftCodingStudioEngine.runSqlInMemorySandbox(sqlScript)
            persistCodeProject(current.copy(lastSandboxOutput = out, updatedAt = System.currentTimeMillis()))
        }
    }

    fun exportAndSaveCodeProjectZip(projectId: String) {
        val current = _codeProjects.value.firstOrNull { it.id == projectId } ?: return
        viewModelScope.launch {
            val zipFile = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.example.system.SwiftCodingStudioEngine.exportProjectToZip(getApplication(), current)
            }
            libraryManager.saveCodeProjectZip(current, zipFile)
            showNotification("Exported ${zipFile.name} to SWIFT Library")
        }
    }

    private suspend fun persistCodeProject(project: com.example.data.model.SwiftCodeProject) {
        val uid = activeUidOrGuest()
        com.example.data.local.SwiftRoomDatabase.getInstance(getApplication())
            .ecosystemDao().upsertProject(
                com.example.data.local.CodeProjectEntity(
                    id = project.id,
                    userId = uid,
                    title = project.title,
                    primaryLanguageId = project.primaryLanguage.id,
                    description = project.description,
                    filesJson = com.example.system.SwiftCodingStudioEngine.serializeFilesJson(project.files),
                    revisionsJson = com.example.system.SwiftCodingStudioEngine.serializeRevisionsJson(project.revisions),
                    lastSandboxOutput = project.lastSandboxOutput,
                    linkedThreadId = project.linkedThreadId,
                    createdAt = project.createdAt,
                    updatedAt = project.updatedAt
                )
            )
        loadCodeProjectsForUser(uid)
    }

    fun checkUpdatesNow() {
        viewModelScope.launch {
            val res = updateManager.checkForUpdates()
            if (res.updateAvailable) {
                showNotification("A NEW SWIFT UPDATE IS AVAILABLE! (${res.latestRelease?.versionName})")
            } else {
                showNotification(res.errorMessage ?: "SWIFT v${res.currentVersion} is up to date")
            }
        }
    }

    private fun configureFoundationHubProtocol() {
        val appCtx = getApplication<Application>()
        com.example.core.foundation.SwiftHubProtocol.setIncomingCallHandler { _, _, action, args ->
            val targetArg = args.optString("arg").ifBlank { args.optString("target") }
            when (action.lowercase()) {
                "ping" -> Pair(true, "pong from SWIFT Android")
                "wake_screen" -> com.example.system.SwiftLockStateCoordinator.wakeScreen(appCtx, "Remote Hub wake")
                "open_app" -> {
                    val res = com.example.system.AppIntegrationManager.launchAppByName(appCtx, targetArg)
                    Pair(res.success, res.message)
                }
                "battery_status" -> Pair(true, "Battery ${lockState.value.batteryPercent}%")
                "open_url" -> {
                    val normalized = targetArg.trim().let {
                        if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it"
                    }
                    runCatching {
                        val uri = android.net.Uri.parse(normalized)
                        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        appCtx.startActivity(intent)
                        Pair(true, "Opened $normalized")
                    }.getOrElse { Pair(false, it.message ?: "Unable to open URL") }
                }
                else -> Pair(false, "Action '$action' requires local approval.")
            }
        }
        val store = com.example.data.security.SwiftSecureStore(appCtx)
        val savedRelay = com.example.data.security.SwiftKeyConfigProvider.getSwiftRelayUrl(store)
        if (savedRelay.isNotBlank()) {
            connectHubRelay(savedRelay)
        }
    }

    fun getSavedHubRelayUrl(): String {
        val store = com.example.data.security.SwiftSecureStore(getApplication())
        return com.example.data.security.SwiftKeyConfigProvider.getSwiftRelayUrl(store)
    }

    fun connectHubRelay(url: String) {
        val cleanUrl = url.trim()
        val appCtx = getApplication<Application>()
        val store = com.example.data.security.SwiftSecureStore(appCtx)
        com.example.data.security.SwiftKeyConfigProvider.saveSwiftRelayUrl(store, cleanUrl)
        if (cleanUrl.isBlank()) {
            com.example.core.foundation.SwiftHubProtocol.disconnect()
            return
        }
        val hello = com.example.core.foundation.SwiftHubProtocol.buildHelloFrame(
            deviceId = com.example.system.SwiftPhoneLanAgent.getOrCreateDeviceId(appCtx),
            deviceName = com.example.system.SwiftPhoneLanAgent.status.value.aliasName.ifBlank { android.os.Build.MODEL },
            osVersion = android.os.Build.VERSION.RELEASE ?: "14",
            appVersion = com.example.BuildConfig.VERSION_NAME,
            actions = listOf("ping", "wake_screen", "open_app", "battery_status", "open_url")
        )
        com.example.core.foundation.SwiftHubProtocol.connect(cleanUrl, "", hello)
        showNotification("Connecting to SWIFT Hub Relay...")
    }

    fun disconnectHubRelay() {
        val store = com.example.data.security.SwiftSecureStore(getApplication())
        com.example.data.security.SwiftKeyConfigProvider.saveSwiftRelayUrl(store, "")
        com.example.core.foundation.SwiftHubProtocol.disconnect()
        showNotification("Hub Relay disconnected")
    }

    fun resolveHubHandoff(requestId: String, approved: Boolean) {
        val resolved = com.example.core.foundation.SwiftHubProtocol.resolveHandoffApproval(requestId, approved)
        if (resolved != null) {
            if (approved) {
                com.example.core.foundation.SwiftSentinelGate.grantCapability(
                    toolId = resolved.action,
                    target = resolved.arg.ifBlank { resolved.targetDeviceId },
                    conversationId = activeThreadId.value,
                    lifetime = com.example.core.foundation.GrantLifetime.ONCE
                )
            }
            com.example.core.foundation.SwiftSentinelGate.recordAudit(
                toolId = resolved.action,
                target = "${resolved.targetDeviceId} (${resolved.arg})",
                risk = com.example.core.foundation.SentinelRiskLevel.HIGH,
                decision = if (approved) com.example.core.foundation.SentinelDecision.ALLOW else com.example.core.foundation.SentinelDecision.DENY,
                rawOutcome = if (approved) "Approved cross-device handoff" else "Declined cross-device handoff"
            )
            showNotification(if (approved) "Approved & sent '${resolved.action}'" else "Declined '${resolved.action}'")
        }
    }

    fun requestUserTakeover(
        surface: com.example.core.foundation.HoldSurface = com.example.core.foundation.HoldSurface.PHONE_UI,
        reason: String = "Manual control active — tap Done · Resume SWIFT when ready."
    ) {
        com.example.core.foundation.SwiftHoldCoordinator.startUserTakeover(
            threadId = activeThreadId.value.ifBlank { "default" },
            surface = surface,
            reason = reason
        )
        showNotification("SWIFT paused for manual control")
    }

    fun releaseHold(holdId: String) {
        val released = com.example.core.foundation.SwiftHoldCoordinator.releaseHold(holdId)
        if (released != null) {
            showNotification("Manual hold finished — SWIFT resumed")
        }
    }

    fun undoLastMemoryChange() {
        val msg = memoryManager.undoLastChange()
        showNotification(msg ?: "Nothing to undo")
    }

    fun exportMemoriesJson(): String = memoryManager.exportMemoriesJson()

    override fun onCleared() {
        super.onCleared()
        voiceEngine.destroy()
    }
}
