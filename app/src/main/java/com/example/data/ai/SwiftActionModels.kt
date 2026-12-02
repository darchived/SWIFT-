package com.example.data.ai

import com.example.data.model.ChatImageItem

/**
 * High-level semantic action categories spanning categories A–L of SWIFT's capability matrix.
 */
enum class ActionCategory(val label: String) {
    APP_DEVICE_CONTROL("App & Device Control"),
    SYSTEM_INFO("System Information"),
    RESEARCH_DISCOVERY("Research & Discovery"),
    CREATION_EDITING("Creation & Editing"),
    FILES_STORAGE("Files & Storage"),
    COMMUNICATION("Communication"),
    TIME_TASKS("Time & Tasks"),
    MEDIA("Media & Audio"),
    INTERFACE_INTERACTION("Interface Interaction"),
    AUTOMATION_DEV("Automation & Development"),
    GROUPS_SESSIONS("Groups & Sessions"),
    GAME_INTERACTION("Game & App Interaction"),
    CONVERSATION("Conversation")
}

/**
 * Target execution environment resolved from full sentence & conversation context.
 */
enum class ActionEnvironment(val label: String) {
    ANDROID_PHONE("Android Phone"),
    WINDOWS_PC("Windows PC"),
    PAIRED_DEVICE("Paired Device"),
    PROJECT_WORKSPACE("Coding Studio"),
    LIBRARY_WORKSPACE("SWIFT Library"),
    CONNECTED_SERVICE("Connected Service"),
    SWIFT_APP("SWIFT Assistant")
}

enum class ActionExecutionStatus(val label: String) {
    SUCCEEDED("Succeeded"),
    FAILED("Failed"),
    PARTIAL("Partial"),
    NEEDS_CONFIRMATION("Needs Confirmation"),
    AMBIGUOUS_CHOICE("Needs Clarification"),
    PERMISSION_REQUIRED("Permission Required"),
    UNSUPPORTED("Unsupported by Platform"),
    CANCELLED("Cancelled")
}

enum class FuzzyMatchConfidence {
    HIGH,
    MEDIUM,
    LOW,
    NONE
}

data class FuzzyCandidate(
    val displayName: String,
    val identifier: String,
    val resourceType: String,
    val score: Double
)

data class FuzzyMatchResult(
    val query: String,
    val confidence: FuzzyMatchConfidence,
    val bestMatch: FuzzyCandidate? = null,
    val choices: List<FuzzyCandidate> = emptyList()
)

/**
 * Canonical action IDs executed by [com.example.system.SwiftUniversalActionEngine].
 */
enum class CanonicalActionId {
    // Device & App Control
    OPEN_APP,
    CLOSE_APP,
    CHECK_APP_INSTALLED,
    LIST_APPS,
    GO_HOME,
    OPEN_SETTINGS,
    TOGGLE_FLASHLIGHT,
    CONTROL_VOLUME,
    CONTROL_MEDIA,
    LOCK_DEVICE,
    RESTART_OR_SHUTDOWN_DEVICE,
    INSPECT_UI_INTERACTION,
    GAME_COMMAND,

    // System Info
    CHECK_BATTERY,
    CHECK_STORAGE,
    CHECK_NETWORK,
    CHECK_MICROPHONE,
    CHECK_PERMISSIONS,
    CHECK_PC_CONNECTION,
    CHECK_SYSTEM_SUMMARY,
    GET_DEVICE_INFO,
    GET_LOCATION,
    GET_NOTIFICATIONS,
    DISMISS_NOTIFICATION,

    // Media & Images & Hardware Capture
    CREATE_IMAGE,
    SEARCH_WEB_IMAGES,
    FIND_DEVICE_IMAGES,
    EDIT_IMAGE,
    SAVE_IMAGE_TO_ALBUM,
    SAVE_TO_LIBRARY,
    TAKE_SCREENSHOT,
    CAPTURE_PHOTO,
    RECORD_AUDIO,
    STOP_AUDIO_RECORDING,
    START_SCREEN_RECORDING,
    STOP_SCREEN_RECORDING,
    STREAM_PHONE_SCREEN,

    // Files & Cross-Device Transfer
    FIND_FILES,
    READ_FILE,
    SAVE_FILE,
    DELETE_RESOURCE,
    TRANSFER_TO_DEVICE,
    CLIPBOARD_PUSH,
    READ_CLIPBOARD,
    WRITE_CLIPBOARD,
    STEAM_BIG_PICTURE,
    PAIR_DEVICE,

    // UI Automation & Autonomous Device Execution
    TAP_SCREEN,
    SCROLL_SCREEN,
    TYPE_TEXT,
    SYSTEM_NAVIGATE,
    AUTONOMOUS_UI_TASK,
    UNINSTALL_APP,

    // Web, Scanners, Histories, Scripts, Macros, Snapshot & Safe Comm Intents
    FETCH_WEBPAGE,
    LIST_DIRECTORY,
    SCAN_WIFI,
    SCAN_BLUETOOTH,
    GET_CLIPBOARD_HISTORY,
    GET_LOCATION_HISTORY,
    CAPTURE_APP_STATE_SNAPSHOT,
    RUN_SANDBOX_SCRIPT,
    SAVE_MACRO,
    RUN_MACRO,
    COMPOSE_SMS,
    DIAL_PHONE,

    // Coding & AI Tasks
    OPEN_CODE_PROJECT,
    CREATE_CODE_PROJECT,
    FIX_OR_DEBUG_CODE,
    RUN_CALCULATOR_OR_CONVERSION,
    WEB_RESEARCH,
    SUMMARIZE_OR_EXTRACT,
    TRANSLATE_TEXT,
    CREATE_NOTE,
    REMIND_OR_SCHEDULE,
    START_VOICE_TEST,
    CHECK_UPDATES,
    OPEN_SCREEN,
    GROUP_OR_SESSION_ACTION,
    MULTI_DEVICE_COMMAND,
    WAKE_DEVICE,
    SENSITIVE_BLOCKED_OR_CONFIRM,
    AI_CONVERSATION_TASK
}

data class SemanticActionStep(
    val rawClause: String,
    val actionId: CanonicalActionId,
    val category: ActionCategory,
    val environment: ActionEnvironment = ActionEnvironment.ANDROID_PHONE,
    val verbMatched: String = "",
    val rawTarget: String = "",
    val resolvedTarget: String = "",
    val targetIdentifier: String? = null,
    val args: Map<String, String> = emptyMap(),
    val confidence: FuzzyMatchConfidence = FuzzyMatchConfidence.HIGH,
    val choices: List<FuzzyCandidate> = emptyList(),
    val requiresConfirmation: Boolean = false,
    val isDestructive: Boolean = false,
    val safetyReason: String? = null
)

data class SemanticActionPlan(
    val rawPrompt: String,
    val isExecutableAction: Boolean,
    val steps: List<SemanticActionStep> = emptyList(),
    val clarificationQuestion: String? = null,
    val pendingChoices: List<FuzzyCandidate> = emptyList(),
    val requiresUserConfirmation: Boolean = false,
    val confirmationMessage: String? = null,
    val blockedReason: String? = null
)

data class PendingActionConfirmation(
    val id: String,
    val title: String,
    val message: String,
    val plan: SemanticActionPlan,
    val isDestructive: Boolean = false,
    val choices: List<FuzzyCandidate> = emptyList()
)

data class ActionExecutionRecord(
    val id: String,
    val intent: String,
    val resolvedTarget: String,
    val environment: ActionEnvironment,
    val selectedCapability: String,
    val status: ActionExecutionStatus,
    val verificationResult: String,
    val errorDetails: String? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Snapshot of active session context used to resolve pronouns ("it", "this", "that", "my last project", etc.).
 */
data class SwiftActionContextSnapshot(
    val lastOpenedAppName: String? = null,
    val lastOpenedAppPackage: String? = null,
    val lastOpenedProjectId: String? = null,
    val lastOpenedProjectTitle: String? = null,
    val lastImage: ChatImageItem? = null,
    val lastFileName: String? = null,
    val lastFilePath: String? = null,
    val lastLibraryItemId: String? = null,
    val lastFolderName: String? = null,
    val lastPairedDeviceId: String? = null,
    val lastPairedDeviceName: String? = null,
    val lastEnvironment: ActionEnvironment = ActionEnvironment.ANDROID_PHONE,
    val lastCodeSnippet: String? = null,
    val lastNoteContent: String? = null,
    val lastSearchQuery: String? = null,
    val recentUserMessage: String? = null,
    val recentAssistantMessage: String? = null
)
