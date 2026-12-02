package com.example.data.model

import java.util.UUID

enum class LibraryOrigin(val code: String, val label: String) {
    USER_UPLOADED("user_uploaded", "Uploaded"),
    AI_GENERATED("ai_generated", "AI Generated"),
    INTERNET_RETRIEVED("internet_retrieved", "Web Retrieved"),
    EDITED("edited", "Edited"),
    CODE_PROJECT("code_project", "Code Project"),
    DEVICE_TRANSFER("device_transfer", "Device Transfer");

    companion object {
        fun fromCode(raw: String): LibraryOrigin {
            return entries.firstOrNull { it.code.equals(raw.trim(), ignoreCase = true) } ?: USER_UPLOADED
        }
    }
}

enum class LibrarySyncState(val code: String, val label: String) {
    LOCAL_ONLY("local_only", "Local Only"),
    CLOUD_SYNCED("cloud_synced", "Cloud Synced"),
    UPLOADING("uploading", "Uploading..."),
    DOWNLOADING("downloading", "Downloading..."),
    OFFLINE("offline", "Offline Cached");

    companion object {
        fun fromCode(raw: String): LibrarySyncState {
            return entries.firstOrNull { it.code.equals(raw.trim(), ignoreCase = true) } ?: LOCAL_ONLY
        }
    }
}

enum class LibraryCategoryFilter(val label: String) {
    SUGGESTED("Suggested"),
    FAVORITES("Favorites"),
    FOLDERS("Folders"),
    ALL("All")
}

data class SwiftLibraryItem(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "",
    val fileName: String = "",
    val mimeType: String = "application/octet-stream",
    val itemType: String = "file", // image, video, pdf, doc, code, zip, audio, file
    val origin: LibraryOrigin = LibraryOrigin.USER_UPLOADED,
    val syncState: LibrarySyncState = LibrarySyncState.LOCAL_ONLY,
    val localPath: String? = null,
    val localUri: String? = null,
    val thumbnailPath: String? = null,
    val remoteUrl: String? = null,
    val sourcePageUrl: String? = null,
    val sourceDomain: String? = null,
    val licenseInfo: String? = null,
    val folderId: String? = null,
    val isFavorite: Boolean = false,
    val byteSize: Long = 0L,
    val sha256: String? = null,
    val linkedThreadId: String? = null,
    val tags: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class SwiftLibraryFolder(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val parentFolderId: String? = null,
    val colorHex: String = "#38BDF8",
    val iconKey: String = "folder",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class SwiftWebSource(
    val title: String,
    val url: String,
    val domain: String,
    val snippet: String = "",
    val publishedAt: String? = null
)

data class SwiftResearchReport(
    val query: String,
    val summaryMarkdown: String,
    val sources: List<SwiftWebSource> = emptyList(),
    val relatedImages: List<ChatImageItem> = emptyList(),
    val generatedAtMs: Long = System.currentTimeMillis()
)

enum class SwiftCodeLanguage(
    val id: String,
    val displayName: String,
    val extension: String,
    val canRunInAndroidSandbox: Boolean,
    val sandboxNote: String
) {
    PYTHON("python", "Python", "py", false, "Runs on paired Windows PC Companion subprocess"),
    JAVASCRIPT("javascript", "JavaScript", "js", true, "Runs live inside isolated WebView JS sandbox"),
    TYPESCRIPT("typescript", "TypeScript", "ts", false, "Transpile/run on paired Windows PC Companion"),
    HTML("html", "HTML", "html", true, "Live WebView DOM preview inside SWIFT"),
    CSS("css", "CSS", "css", true, "Live WebView stylesheet preview inside SWIFT"),
    JAVA("java", "Java", "java", false, "Compile/run on paired Windows PC JDK"),
    KOTLIN("kotlin", "Kotlin", "kt", false, "Android/Gradle & JVM project target"),
    C("c", "C", "c", false, "Compile/run on paired Windows PC C toolchain"),
    CPP("cpp", "C++", "cpp", false, "Compile/run on paired Windows PC C++ toolchain"),
    CSHARP("csharp", "C#", "cs", false, "Compile/run via .NET 8 on paired Windows PC"),
    PHP("php", "PHP", "php", false, "Execute via PHP CLI on paired Windows PC"),
    SQL("sql", "SQL", "sql", true, "Runs live on isolated in-memory Android SQLite engine"),
    BASH("bash", "Bash", "sh", false, "Shell script validated & exported; run on compatible host"),
    POWERSHELL("powershell", "PowerShell", "ps1", false, "Runs safely via paired Windows PC Companion"),
    DART("dart", "Dart", "dart", false, "Flutter/Dart project scaffold & export"),
    GO("go", "Go", "go", false, "Go module scaffold & PC execution"),
    RUST("rust", "Rust", "rs", false, "Cargo crate scaffold & PC execution"),
    RUBY("ruby", "Ruby", "rb", false, "Ruby script scaffold & PC execution"),
    SWIFT_LANG("swift", "Swift", "swift", false, "Apple Swift package scaffold & syntax preview");

    companion object {
        fun fromId(raw: String): SwiftCodeLanguage {
            val normalized = raw.trim().lowercase()
            return entries.firstOrNull {
                it.id == normalized ||
                    it.displayName.lowercase() == normalized ||
                    it.extension == normalized
            } ?: PYTHON
        }
    }
}

data class SwiftCodeFile(
    val path: String,
    val languageId: String,
    val content: String
)

data class SwiftCodeRevision(
    val revisionId: String = UUID.randomUUID().toString(),
    val label: String,
    val timestamp: Long = System.currentTimeMillis(),
    val summary: String = "",
    val files: List<SwiftCodeFile> = emptyList()
)

data class SwiftCodeProject(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val primaryLanguage: SwiftCodeLanguage = SwiftCodeLanguage.PYTHON,
    val description: String = "",
    val files: List<SwiftCodeFile> = emptyList(),
    val revisions: List<SwiftCodeRevision> = emptyList(),
    val lastSandboxOutput: String = "",
    val linkedThreadId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class SwiftPromptTemplate(
    val id: String,
    val category: String,
    val title: String,
    val description: String,
    val recommendedLanguage: SwiftCodeLanguage,
    val promptBody: String
)

object SwiftPromptCatalog {
    val CATEGORIES: List<SwiftPromptTemplate> = listOf(
        SwiftPromptTemplate(
            id = "web_app_builder",
            category = "Web App Builder",
            title = "Responsive Single-Page Web App",
            description = "Clean HTML/CSS/JS dashboard or landing app with interactive state and accessible UI.",
            recommendedLanguage = SwiftCodeLanguage.HTML,
            promptBody = "Build a responsive HTML, CSS, and JavaScript web application with clean semantic layout, dark/light contrast, form validation, and live state updates."
        ),
        SwiftPromptTemplate(
            id = "android_kotlin_compose",
            category = "Android App (Kotlin/Compose)",
            title = "MVVM Jetpack Compose Feature",
            description = "StateFlow ViewModel, Material 3 Scaffold, Room/Repository cleanly separated.",
            recommendedLanguage = SwiftCodeLanguage.KOTLIN,
            promptBody = "Build a Kotlin Jetpack Compose Material 3 screen backed by an MVVM ViewModel, immutable UI state, coroutines, and unit-testable repository methods."
        ),
        SwiftPromptTemplate(
            id = "game_script",
            category = "Game Script (Roblox Lua / Unity C# / Godot)",
            title = "Modular Game Mechanics Controller",
            description = "Player movement, inventory sync, or state machine cleanly commented and extensible.",
            recommendedLanguage = SwiftCodeLanguage.CSHARP,
            promptBody = "Write a clean C# Unity / Godot or Lua-compatible game controller script handling input smoothing, cooldown timers, and event-driven scoring."
        ),
        SwiftPromptTemplate(
            id = "python_automation",
            category = "Python Automation / AI Tool",
            title = "Typed Python CLI & Workflow Tool",
            description = "Async-ready Python 3.11+ script with pathlib, logging, argparse, and pytest unit tests.",
            recommendedLanguage = SwiftCodeLanguage.PYTHON,
            promptBody = "Create a well-structured Python 3.11+ automation package with dataclasses, pathlib file handling, structured logging, argparse CLI, and pytest tests."
        ),
        SwiftPromptTemplate(
            id = "discord_telegram_bot",
            category = "Discord / Telegram Bot",
            title = "Slash-Command Bot Scaffold",
            description = "Modular command router, rate-limit guard, and environment-variable token safety.",
            recommendedLanguage = SwiftCodeLanguage.PYTHON,
            promptBody = "Generate a multi-file Python bot scaffold using environment variable token loading, modular command handlers, error recovery, and README setup steps."
        ),
        SwiftPromptTemplate(
            id = "backend_api",
            category = "Backend API (Node / FastAPI / Firebase)",
            title = "REST API with Validation & Auth",
            description = "Structured routes, schema validation, health check endpoint, and Dockerfile.",
            recommendedLanguage = SwiftCodeLanguage.TYPESCRIPT,
            promptBody = "Create a TypeScript or FastAPI REST backend with strict request validation, typed responses, auth middleware hook, and health check endpoint."
        ),
        SwiftPromptTemplate(
            id = "sql_schema",
            category = "SQL Database Schema",
            title = "Normalized Schema + Seed & Queries",
            description = "Tables, foreign keys, indexes, and runnable SQLite sandbox verification queries.",
            recommendedLanguage = SwiftCodeLanguage.SQL,
            promptBody = "Design a normalized SQL schema with primary/foreign keys, indexes, realistic sample inserts, and analytical SELECT queries compatible with SQLite."
        ),
        SwiftPromptTemplate(
            id = "windows_automation",
            category = "Windows PC Automation Script",
            title = "PowerShell System Utility",
            description = "Safe diagnostics, window/audio automation, and scheduled cleanup with DryRun mode.",
            recommendedLanguage = SwiftCodeLanguage.POWERSHELL,
            promptBody = "Write a safe PowerShell automation script supporting -WhatIf / DryRun preview, system telemetry collection, and structured JSON output."
        ),
        SwiftPromptTemplate(
            id = "ui_animation",
            category = "UI Component & Animation",
            title = "Interactive Micro-Animation Component",
            description = "Smooth spring/easing interactive widget in HTML/CSS/JS or Compose.",
            recommendedLanguage = SwiftCodeLanguage.CSS,
            promptBody = "Create a sleek interactive UI card component with smooth GPU-friendly transforms, keyboard focus rings, and reduced-motion media query support."
        ),
        SwiftPromptTemplate(
            id = "algorithm_visualizer",
            category = "Algorithm & Data Structure Visualizer",
            title = "Step-by-Step Interactive Visualizer",
            description = "Interactive HTML Canvas / JS visualizer with pause, step, and speed controls.",
            recommendedLanguage = SwiftCodeLanguage.JAVASCRIPT,
            promptBody = "Build an interactive JavaScript + HTML Canvas algorithm visualizer supporting Play, Pause, Step Forward, Reset, and adjustable speed."
        ),
        SwiftPromptTemplate(
            id = "debug_fix",
            category = "Debug & Fix Broken Code",
            title = "Root-Cause Diagnosis & Patch",
            description = "Trace exact failure cause, apply minimal verified patch, and add regression test.",
            recommendedLanguage = SwiftCodeLanguage.PYTHON,
            promptBody = "Analyze the supplied stack trace or broken snippet, isolate the exact root cause, provide the minimal clean fix, and write a unit test preventing regressions."
        ),
        SwiftPromptTemplate(
            id = "code_explainer",
            category = "Code Explainer & Optimizer",
            title = "Complexity Breakdown & Refactor",
            description = "Walk through control flow line by line and optimize bottlenecks safely.",
            recommendedLanguage = SwiftCodeLanguage.GO,
            promptBody = "Explain how the supplied code works step by step, measure time/space complexity, and refactor bottlenecks cleanly without changing external contracts."
        ),
        SwiftPromptTemplate(
            id = "project_scaffolder",
            category = "Multi-File Project Scaffolder",
            title = "Complete Multi-File Workspace",
            description = "Full directory layout with entry point, config, tests, and README ready for ZIP export.",
            recommendedLanguage = SwiftCodeLanguage.RUST,
            promptBody = "Scaffold a complete multi-file project workspace containing source modules, build manifest, sample configuration, unit tests, and setup documentation."
        ),
        SwiftPromptTemplate(
            id = "regex_cron_builder",
            category = "Regex / Cron / CLI Builder",
            title = "Verified Pattern & Schedule Builder",
            description = "Explains every token, edge case, and runnable test cases.",
            recommendedLanguage = SwiftCodeLanguage.BASH,
            promptBody = "Construct an exact regex pattern, cron expression, or POSIX CLI pipeline with annotated token breakdown and positive/negative test cases."
        ),
        SwiftPromptTemplate(
            id = "api_tester",
            category = "API & Webhook Integration Builder",
            title = "Resilient Typed API Client",
            description = "HMAC webhook verification, retries, timeouts, and clean error parsing.",
            recommendedLanguage = SwiftCodeLanguage.PYTHON,
            promptBody = "Implement a resilient API integration client with timeouts, exponential backoff on 429/5xx, HMAC webhook signature verification, and strict typing."
        ),
        SwiftPromptTemplate(
            id = "security_audit",
            category = "Security & Performance Audit",
            title = "OWASP & Bottleneck Checklist Audit",
            description = "Identifies injection, secret leaks, auth flaws, and memory/I/O issues with fixes.",
            recommendedLanguage = SwiftCodeLanguage.KOTLIN,
            promptBody = "Perform a thorough security and performance audit covering secret handling, auth boundaries, injection risks, thread safety, and exact remediation diffs."
        )
    )
}

enum class SwiftConnectionTransportMode(val code: String, val label: String) {
    LAN_DIRECT("lan_direct", "LAN Direct (Wi-Fi)"),
    WEBRTC_P2P("webrtc_p2p", "WebRTC P2P"),
    CLOUD_RELAYED("cloud_relayed", "Cloud Relayed"),
    OFFLINE("offline", "Offline / Standby");

    companion object {
        fun fromCode(raw: String): SwiftConnectionTransportMode {
            return entries.firstOrNull { it.code.equals(raw.trim(), ignoreCase = true) } ?: OFFLINE
        }
    }
}

data class SwiftPairedDevice(
    val deviceId: String,
    val deviceName: String,
    val platform: String = "windows", // "windows" | "android"
    val osVersion: String = "",
    val appVersion: String = "3.3.0",
    val localIp: String = "",
    val lanPort: Int = 57420,
    val transportMode: SwiftConnectionTransportMode = SwiftConnectionTransportMode.OFFLINE,
    val isOnline: Boolean = false,
    val isRevoked: Boolean = false,
    val allowRemoteControl: Boolean = true,
    val allowFileTransfer: Boolean = true,
    val allowScreenStream: Boolean = true,
    val steamDetected: Boolean = false,
    val pairedAt: Long = System.currentTimeMillis(),
    val lastSeenAt: Long = System.currentTimeMillis(),
    val aliasName: String = "",
    val batteryPercent: Int = -1,
    val isScreenOn: Boolean = true,
    val isDeviceLocked: Boolean = false,
    val capabilitiesCsv: String = "",
    val permissionsSummary: String = "",
    val connectionLatencyMs: Int = 0,
    val connectionStatusLabel: String = "",
    val isCurrentDevice: Boolean = false
) {
    fun displayLabel(): String = aliasName.ifBlank { deviceName }
}

data class SwiftPairingSession(
    val codeId: String = UUID.randomUUID().toString(),
    val sixDigitCode: String,
    val qrPayload: String,
    val localEndpointHint: String,
    val expiresAtMs: Long,
    val used: Boolean = false,
    val claimedByDeviceName: String? = null
)

enum class SwiftTransferStatus(val code: String, val label: String) {
    QUEUED("queued", "Queued"),
    IN_PROGRESS("in_progress", "Transferring"),
    VERIFYING("verifying", "Verifying SHA-256"),
    COMPLETED("completed", "Completed"),
    FAILED("failed", "Failed"),
    CANCELLED("cancelled", "Cancelled");

    companion object {
        fun fromCode(raw: String): SwiftTransferStatus {
            return entries.firstOrNull { it.code.equals(raw.trim(), ignoreCase = true) } ?: QUEUED
        }
    }
}

data class SwiftFileTransferRecord(
    val id: String = UUID.randomUUID().toString(),
    val targetDeviceId: String,
    val targetDeviceName: String,
    val direction: String = "outgoing", // "outgoing" | "incoming"
    val fileName: String,
    val totalBytes: Long,
    val transferredBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val sha256: String = "",
    val sha256Verified: Boolean = false,
    val status: SwiftTransferStatus = SwiftTransferStatus.QUEUED,
    val localPath: String? = null,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class SwiftAutomationStep(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val detail: String,
    val category: String, // "app", "volume", "media", "lock", "file", "pc", "research", "message", "note"
    val requiresConfirmation: Boolean = false,
    val completed: Boolean = false,
    val statusMessage: String = "Pending"
)

data class SwiftAutomationPlan(
    val planId: String = UUID.randomUUID().toString(),
    val rawCommand: String,
    val steps: List<SwiftAutomationStep>,
    val cancelled: Boolean = false
)

data class SwiftReleaseInfo(
    val versionName: String,
    val versionCode: Int,
    val title: String,
    val releaseDateIso: String,
    val releaseDisplayDate: String,
    val summaryBullets: List<String>,
    val downloadUrl: String?,
    val expectedSha256: String? = null,
    val tagName: String = "v$versionName",
    val isMajorUpdate: Boolean = false
)

data class SwiftUpdateCheckResult(
    val checkedAtMs: Long = System.currentTimeMillis(),
    val currentVersion: String,
    val latestRelease: SwiftReleaseInfo? = null,
    val updateAvailable: Boolean = false,
    val errorMessage: String? = null
)

data class SwiftChangelogEntry(
    val version: String,
    val title: String,
    val releaseTimestampLabel: String,
    val highlights: List<String>,
    val fixes: List<String>,
    val isUnread: Boolean = false
)
