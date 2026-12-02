package com.example.data.tools

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.core.foundation.HoldSurface
import com.example.core.foundation.SentinelDecision
import com.example.core.foundation.SwiftHoldCoordinator
import com.example.core.foundation.SwiftSentinelGate
import com.example.data.ai.ActionEnvironment
import com.example.data.ai.ActionExecutionRecord
import com.example.data.ai.ActionExecutionStatus
import com.example.data.model.ChatImageItem
import com.example.data.ai.SwiftUniversalPlanner
import com.example.system.AppIntegrationManager
import com.example.system.SwiftAccessibilityService
import com.example.system.SwiftActionCallbacks
import com.example.system.SwiftActionExecutor
import com.example.system.SwiftActionHistoryStore
import com.example.system.SwiftAudioRecorderManager
import com.example.system.SwiftAutonomousUiAgent
import com.example.system.SwiftClipboardLocationAndMacroStore
import com.example.system.SwiftConnectManager
import com.example.system.SwiftDeviceCapabilities
import com.example.system.SwiftFileManager
import com.example.system.SwiftLockStateCoordinator
import com.example.system.SwiftNotificationListenerService
import com.example.system.SwiftScannerAndWebEngine
import com.example.system.SwiftScreenCaptureService
import com.google.firebase.ai.type.FunctionDeclaration
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.Tool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID
import kotlin.coroutines.resume

data class DeviceToolCallOutcome(
    val toolName: String,
    val ok: Boolean,
    val message: String,
    val responseJson: JsonObject,
    val requiresUserConsent: Boolean = false,
    val consentKind: String? = null,
    val consentTarget: String? = null,
    val producedImage: ChatImageItem? = null
)

data class SwiftToolParamSpec(
    val name: String,
    val jsonType: String,
    val description: String,
    val required: Boolean = true,
    val enumValues: List<String> = emptyList()
)

data class SwiftToolSpec(
    val name: String,
    val description: String,
    val parameters: List<SwiftToolParamSpec> = emptyList()
)

interface DeviceToolUiBridge {
    fun requestScreenshotConsent(analyzeAfter: Boolean)
    fun requestScreenRecordingConsent()
    fun requestCameraPhotoConsent()
    fun requestRuntimePermission(permission: String, resumePrompt: String?)
    fun requestSpecialSetting(settingKind: String, title: String)
}

/**
 * Connects Gemini Firebase AI Logic native Function Calling (`Tool.functionDeclarations`)
 * and OpenAI/BYOK tool calling directly to SWIFT's real Android OS device APIs, services, and permission flows.
 */
object SwiftAiToolBridge {

    fun allToolSpecs(): List<SwiftToolSpec> = listOf(
        SwiftToolSpec(
            name = "open_app",
            description = "Discover and launch an installed Android application on the user's phone by name (supports fuzzy spelling matching).",
            parameters = listOf(SwiftToolParamSpec("app_name", "string", "Human name or package of the app, e.g. Spotify, Chrome, Roblox, Settings"))
        ),
        SwiftToolSpec(
            name = "close_app",
            description = "Close SWIFT floating overlay or open Android App Info settings for another app (since Android forbids force-killing other apps silently).",
            parameters = listOf(SwiftToolParamSpec("app_name", "string", "Name of the app or 'overlay' to stop"))
        ),
        SwiftToolSpec(
            name = "list_installed_apps",
            description = "List launchable applications currently installed on the user's Android device.",
            parameters = listOf(SwiftToolParamSpec("query", "string", "Optional filter substring", required = false))
        ),
        SwiftToolSpec(
            name = "take_screenshot",
            description = "Capture a real screenshot of the Android screen (via Accessibility API 30+ or Android MediaProjection consent) and save PNG to Pictures/SWIFT Screenshots.",
            parameters = listOf(SwiftToolParamSpec("analyze_after", "boolean", "Whether to inspect the captured screenshot visually right away", required = false))
        ),
        SwiftToolSpec(
            name = "start_screen_recording",
            description = "Start a real MP4 screen recording via Android MediaProjection foreground service (prompts for OS screen capture consent)."
        ),
        SwiftToolSpec(
            name = "stop_screen_recording",
            description = "Stop the currently active SWIFT screen recording and save the MP4 video to Movies/SWIFT Recordings."
        ),
        SwiftToolSpec(
            name = "capture_photo",
            description = "Trigger real Android Camera photo capture flow and attach the resulting photo into chat."
        ),
        SwiftToolSpec(
            name = "record_audio",
            description = "Start recording real microphone audio (.m4a) using MediaRecorder (requires RECORD_AUDIO permission)."
        ),
        SwiftToolSpec(
            name = "stop_audio_recording",
            description = "Stop active microphone audio recording and save the file to Music/SWIFT Recordings."
        ),
        SwiftToolSpec(
            name = "find_file",
            description = "Search accessible device storage (Downloads, Documents, screenshots, recordings, MediaStore images) for matching files.",
            parameters = listOf(SwiftToolParamSpec("query", "string", "Filename keyword or extension, or empty string for recent files", required = false))
        ),
        SwiftToolSpec(
            name = "read_file",
            description = "Read UTF-8 text content from an accessible local file path, filename, or content URI.",
            parameters = listOf(SwiftToolParamSpec("file_id", "string", "Filename, absolute path, or content:// URI"))
        ),
        SwiftToolSpec(
            name = "save_file",
            description = "Save text or code data into a file in SWIFT workspace and Downloads/SWIFT.",
            parameters = listOf(
                SwiftToolParamSpec("file_name", "string", "File name including extension, e.g. summary.txt or script.py"),
                SwiftToolParamSpec("file_data", "string", "Complete text contents to write to the file")
            )
        ),
        SwiftToolSpec(
            name = "open_settings",
            description = "Open a real Android System Settings screen (wifi, bluetooth, display, sound, location, battery, notifications, accessibility, notification_listener, overlay, all_files, app_details, main).",
            parameters = listOf(SwiftToolParamSpec("setting_name", "string", "Target settings page name"))
        ),
        SwiftToolSpec(
            name = "scroll_screen",
            description = "Scroll or swipe the screen using Android Accessibility Service gestures (up, down, left, right).",
            parameters = listOf(SwiftToolParamSpec("direction", "string", "Scroll direction", enumValues = listOf("down", "up", "left", "right")))
        ),
        SwiftToolSpec(
            name = "tap_screen",
            description = "Tap screen coordinates (x, y) via Android Accessibility Service gesture dispatch.",
            parameters = listOf(
                SwiftToolParamSpec("x", "integer", "Horizontal pixel coordinate"),
                SwiftToolParamSpec("y", "integer", "Vertical pixel coordinate")
            )
        ),
        SwiftToolSpec(
            name = "type_text",
            description = "Type text into a matching or focused editable Android field via Accessibility Service (supports optional target field hint and submit/Enter).",
            parameters = listOf(
                SwiftToolParamSpec("text", "string", "Text string to type"),
                SwiftToolParamSpec("target", "string", "Optional input hint/label e.g. 'search' or 'message'", required = false),
                SwiftToolParamSpec("submit", "boolean", "Whether to press Enter/Search/Send after typing", required = false)
            )
        ),
        SwiftToolSpec(
            name = "inspect_ui_tree",
            description = "Inspect the current active Android window's interactive UI hierarchy (buttons, inputs, labels, scrollable views, exact coordinates and node indices) via Accessibility Service."
        ),
        SwiftToolSpec(
            name = "click_element",
            description = "Autonomously find and tap a visible button, tab, icon, or label by its text/description/node index (scrolls if needed).",
            parameters = listOf(
                SwiftToolParamSpec("target", "string", "Visible button/link/icon text or contentDescription, e.g. 'Search', 'Uninstall', 'Sign in'"),
                SwiftToolParamSpec("node_index", "integer", "Optional node index from inspect_ui_tree", required = false)
            )
        ),
        SwiftToolSpec(
            name = "navigate_system",
            description = "Perform global Android navigation via Accessibility Service: back, home, recents, notifications, or quick_settings.",
            parameters = listOf(
                SwiftToolParamSpec("target", "string", "System navigation action", enumValues = listOf("back", "home", "recents", "notifications", "quick_settings"))
            )
        ),
        SwiftToolSpec(
            name = "uninstall_app",
            description = "Uninstall an installed Android app and autonomously confirm the Android system Uninstall/OK dialog via Accessibility Service.",
            parameters = listOf(
                SwiftToolParamSpec("app_name", "string", "App name or package name to uninstall, e.g. 'Roblox'")
            )
        ),
        SwiftToolSpec(
            name = "run_autonomous_ui_task",
            description = "Execute a multi-step human-like UI workflow on the phone (e.g. 'open YouTube and search funny cats', 'tap Wi-Fi in Settings').",
            parameters = listOf(
                SwiftToolParamSpec("goal", "string", "Natural language description of the on-device UI workflow to execute")
            )
        ),
        SwiftToolSpec(
            name = "get_battery_status",
            description = "Read actual Android battery percentage, charging state, plug source, and temperature."
        ),
        SwiftToolSpec(
            name = "get_device_information",
            description = "Read actual Android device model, OS release/API level, battery, internal storage space, and enabled service flags."
        ),
        SwiftToolSpec(
            name = "get_location",
            description = "Read real GPS/network device coordinates and city when Location permission is granted."
        ),
        SwiftToolSpec(
            name = "get_notifications",
            description = "Read active device notifications when Notification Listener access is granted."
        ),
        SwiftToolSpec(
            name = "dismiss_notification",
            description = "Dismiss a matching active notification or 'all' clearable notifications via Notification Listener service.",
            parameters = listOf(SwiftToolParamSpec("query", "string", "App name, title keyword, notification key, or 'all'"))
        ),
        SwiftToolSpec(
            name = "read_clipboard",
            description = "Read text currently stored on the Android system clipboard."
        ),
        SwiftToolSpec(
            name = "write_clipboard",
            description = "Copy text to the Android system clipboard.",
            parameters = listOf(SwiftToolParamSpec("text", "string", "Text to copy to clipboard"))
        ),
        SwiftToolSpec(
            name = "toggle_flashlight",
            description = "Turn the device LED camera flashlight on or off.",
            parameters = listOf(SwiftToolParamSpec("enable", "boolean", "true to turn on, false to turn off"))
        ),
        SwiftToolSpec(
            name = "control_volume",
            description = "Inspect or adjust Android media audio volume (inspect, up, down, mute, unmute).",
            parameters = listOf(SwiftToolParamSpec("mode", "string", "Volume action", enumValues = listOf("inspect", "up", "down", "mute", "unmute")))
        ),
        SwiftToolSpec(
            name = "control_media",
            description = "Control active media playback or check what track is playing (play_pause, play, pause, next, prev, stop, status).",
            parameters = listOf(SwiftToolParamSpec("command", "string", "Media command", enumValues = listOf("play_pause", "play", "pause", "next", "prev", "stop", "status")))
        ),
        SwiftToolSpec(
            name = "wake_phone",
            description = "Legitimately wake this phone's screen (or inspect lock status and pending post-unlock task queue without bypassing PIN/biometrics).",
            parameters = listOf(SwiftToolParamSpec("reason", "string", "Reason for waking screen", required = false))
        ),
        SwiftToolSpec(
            name = "control_paired_phones",
            description = "Identify and execute actions across 1 or multiple paired Android phones simultaneously (e.g. 'all three phones', 'second phone', 'gaming phone'). Reports per-device success, locked-queued, or offline status honestly.",
            parameters = listOf(
                SwiftToolParamSpec("target_query", "string", "Phone selector: 'all phones', 'all three phones', 'second phone', 'phone 3', or alias like 'gaming phone'"),
                SwiftToolParamSpec("action", "string", "Action to dispatch", enumValues = listOf("open_app", "take_screenshot", "wake_screen", "battery", "flashlight_on", "flashlight_off", "volume_up", "volume_down", "mute", "media_play_pause", "clipboard_push")),
                SwiftToolParamSpec("arg", "string", "Optional action argument such as app name or clipboard text", required = false)
            )
        ),
        SwiftToolSpec(
            name = "fetch_webpage",
            description = "Fetch a live HTTPS webpage and extract its title, description, headings, readable article/body text, and key links.",
            parameters = listOf(
                SwiftToolParamSpec("url", "string", "HTTPS/HTTP URL to fetch, e.g. 'https://news.ycombinator.com' or 'en.wikipedia.org/wiki/Android'"),
                SwiftToolParamSpec("max_chars", "integer", "Optional maximum extracted text length (default 5500)", required = false)
            )
        ),
        SwiftToolSpec(
            name = "list_directory",
            description = "Browse folders and files in accessible Android storage (aliases: downloads, documents, pictures, screenshots, movies, recordings, music, swift, root, or an exact folder path).",
            parameters = listOf(
                SwiftToolParamSpec("path", "string", "Directory alias or absolute path, e.g. 'downloads', 'documents', 'swift', '/sdcard/Download'", required = false)
            )
        ),
        SwiftToolSpec(
            name = "scan_wifi_networks",
            description = "Inspect active Wi-Fi connection telemetry (SSID, RSSI, link speed, frequency) and scan visible nearby Wi-Fi networks.",
            parameters = emptyList()
        ),
        SwiftToolSpec(
            name = "scan_bluetooth_devices",
            description = "Inspect Bluetooth adapter state, paired/bonded devices (Classic/BLE), and trigger nearby Bluetooth discovery.",
            parameters = emptyList()
        ),
        SwiftToolSpec(
            name = "get_clipboard_history",
            description = "Retrieve recently copied clipboard items tracked by SWIFT.",
            parameters = listOf(
                SwiftToolParamSpec("limit", "integer", "Optional max items to return (default 15)", required = false)
            )
        ),
        SwiftToolSpec(
            name = "clear_clipboard_history",
            description = "Clear SWIFT's saved clipboard history entries."
        ),
        SwiftToolSpec(
            name = "get_location_history",
            description = "Retrieve historical GPS/network location fixes recorded on this device.",
            parameters = listOf(
                SwiftToolParamSpec("limit", "integer", "Optional max entries to return (default 15)", required = false)
            )
        ),
        SwiftToolSpec(
            name = "run_sandbox_script",
            description = "Execute a safe in-memory SQL script ('sql') or mathematical/variable expression script ('expr') inside SWIFT's isolated sandbox.",
            parameters = listOf(
                SwiftToolParamSpec("language", "string", "Sandbox script language", enumValues = listOf("sql", "expr")),
                SwiftToolParamSpec("script", "string", "SQL statements or arithmetic/variable expressions with optional print(...)")
            )
        ),
        SwiftToolSpec(
            name = "save_macro",
            description = "Save a reusable multi-step automation macro workflow (semicolon or comma separated commands).",
            parameters = listOf(
                SwiftToolParamSpec("name", "string", "Short macro name, e.g. 'morning routine'"),
                SwiftToolParamSpec("commands", "string", "Semicolon/comma separated actions, e.g. 'check battery; turn on flashlight'")
            )
        ),
        SwiftToolSpec(
            name = "run_macro",
            description = "Execute a previously saved SWIFT automation macro by name, or list saved macros if name is omitted.",
            parameters = listOf(
                SwiftToolParamSpec("name", "string", "Saved macro name to execute", required = false)
            )
        ),
        SwiftToolSpec(
            name = "capture_app_state_snapshot",
            description = "Capture a unified real-time telemetry snapshot of foreground screen UI elements, battery, network, active notifications, active media track, histories, and paired devices."
        ),
        SwiftToolSpec(
            name = "compose_sms",
            description = "Open Android Messages pre-filled with a phone number and message draft for the user to review and send (zero background SMS permissions needed).",
            parameters = listOf(
                SwiftToolParamSpec("phone_number", "string", "Recipient phone number", required = false),
                SwiftToolParamSpec("message", "string", "Pre-filled SMS message body")
            )
        ),
        SwiftToolSpec(
            name = "dial_phone",
            description = "Open the Android Phone Dialer pre-filled with a phone number ready for the user to place a call safely.",
            parameters = listOf(
                SwiftToolParamSpec("phone_number", "string", "Phone number to dial")
            )
        ),
        SwiftToolSpec(
            name = "hand_over_to_user",
            description = "Pause autonomous UI execution and hand control to the user so they can enter passwords, 2FA codes, CAPTCHAs, or approve logins before resuming.",
            parameters = listOf(
                SwiftToolParamSpec("surface", "string", "Target surface being handed to user", enumValues = listOf("phone_ui", "browser", "desktop")),
                SwiftToolParamSpec("reason", "string", "Clear instruction telling the user what to complete before tapping Done")
            )
        )
    )

    fun geminiFunctionDeclarations(): List<FunctionDeclaration> {
        return allToolSpecs().map { spec ->
            val paramMap = spec.parameters.associate { p ->
                val nullable = !p.required
                val schema = when {
                    p.enumValues.isNotEmpty() -> Schema.enumeration(p.enumValues, p.description, nullable = nullable)
                    p.jsonType == "boolean" -> Schema.boolean(p.description, nullable = nullable)
                    p.jsonType == "integer" -> Schema.integer(p.description, nullable = nullable)
                    p.jsonType == "number" -> Schema.double(p.description, nullable = nullable)
                    else -> Schema.string(p.description, nullable = nullable)
                }
                p.name to schema
            }
            val optionalList = spec.parameters.filter { !it.required }.map { it.name }
            FunctionDeclaration(
                name = spec.name,
                description = spec.description,
                parameters = paramMap,
                optionalParameters = optionalList
            )
        }
    }

    fun geminiTool(): Tool = Tool.functionDeclarations(geminiFunctionDeclarations())

    suspend fun executeFunctionCall(
        context: Context,
        name: String,
        rawArgs: Map<String, JsonElement>,
        uiBridge: DeviceToolUiBridge? = null
    ): DeviceToolCallOutcome {
        val args = rawArgs.mapValues { (_, v) ->
            when (v) {
                is JsonPrimitive -> v.content
                else -> v.toString()
            }
        }
        return executeByStringArgs(context, name, args, uiBridge)
    }

    suspend fun executeByStringArgs(
        context: Context,
        name: String,
        args: Map<String, String>,
        uiBridge: DeviceToolUiBridge? = null
    ): DeviceToolCallOutcome = withContext(Dispatchers.IO) {
        val targetArg = args["app_name"] ?: args["target"] ?: args["url"] ?: args["goal"] ?: args["file_name"] ?: "*"
        val explicitlyConfirmed = args["confirmed"]?.toBooleanStrictOrNull() ?: false
        val sentinel = SwiftSentinelGate.evaluate(
            toolId = name,
            target = targetArg,
            explicitlyConfirmed = explicitlyConfirmed
        )
        if (sentinel.decision != SentinelDecision.ALLOW) {
            SwiftSentinelGate.recordAudit(name, targetArg, sentinel.risk, sentinel.decision, sentinel.reason)
            return@withContext if (sentinel.decision == SentinelDecision.NEED_APPROVAL) {
                consentOutcome(name, "SENTINEL_CAPABILITY_APPROVAL", sentinel.reason)
            } else {
                outcomeOf(name, false, sentinel.reason)
            }
        }
        val outcome = when (name) {
            "open_app" -> {
                val appName = args["app_name"].orEmpty().trim()
                val res = withContext(Dispatchers.Main) {
                    AppIntegrationManager.launchAppByName(context, appName)
                }
                if (res.success) {
                    SwiftActionHistoryStore.updateAppOpened(res.appName)
                }
                outcomeOf(name, res.success, res.message)
            }

            "close_app" -> {
                val appName = args["app_name"].orEmpty().trim()
                val msg = SwiftToolRegistry.executeTool(context, "close_app", mapOf("app_name" to appName))
                val isOverlay = appName.contains("swift", true) || appName.contains("overlay", true)
                outcomeOf(name, isOverlay, msg)
            }

            "list_installed_apps" -> {
                val msg = SwiftToolRegistry.executeTool(context, "list_installed_apps", args)
                outcomeOf(name, true, msg)
            }

            "take_screenshot" -> {
                val analyzeAfter = args["analyze_after"]?.toBooleanStrictOrNull() ?: false
                val a11ySvc = SwiftAccessibilityService.activeService()
                if (a11ySvc != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val bmp = suspendCancellableCoroutine { cont ->
                        a11ySvc.captureScreenshotBitmap { bitmap ->
                            if (cont.isActive) cont.resume(bitmap)
                        }
                    }
                    if (bmp != null) {
                        val artifact = SwiftScreenCaptureService.persistCapturedBitmap(context, bmp, analyzeAfter)
                        bmp.recycle()
                        val chatImg = ChatImageItem(
                            id = artifact.id,
                            title = "Screenshot (${artifact.width}×${artifact.height})",
                            localCachePath = artifact.filePath,
                            sourceName = "Device Screen Capture"
                        )
                        SwiftActionHistoryStore.updateImageContext(chatImg)
                        SwiftActionHistoryStore.updateFileContext(File(artifact.filePath).name, artifact.filePath)
                        DeviceToolCallOutcome(
                            toolName = name,
                            ok = true,
                            message = "Screenshot captured (${artifact.width}×${artifact.height}) and saved to Pictures/SWIFT Screenshots (${artifact.filePath}).",
                            responseJson = buildJsonObject {
                                put("ok", true)
                                put("saved_path", artifact.filePath)
                                artifact.galleryUri?.let { put("gallery_uri", it) }
                                put("width", artifact.width)
                                put("height", artifact.height)
                            },
                            producedImage = chatImg
                        )
                    } else {
                        uiBridge?.requestScreenshotConsent(analyzeAfter)
                        consentOutcome(
                            name = name,
                            consentKind = "MEDIA_PROJECTION_SCREENSHOT",
                            message = "Direct Accessibility capture failed; prompting user for Android MediaProjection screen capture consent."
                        )
                    }
                } else {
                    uiBridge?.requestScreenshotConsent(analyzeAfter)
                    consentOutcome(
                        name = name,
                        consentKind = "MEDIA_PROJECTION_SCREENSHOT",
                        message = "Requested Android MediaProjection system consent dialog from user to capture screenshot."
                    )
                }
            }

            "start_screen_recording" -> {
                if (SwiftScreenCaptureService.captureStatus.value.isRecording) {
                    outcomeOf(name, true, "Screen recording is already active.")
                } else {
                    uiBridge?.requestScreenRecordingConsent()
                    consentOutcome(
                        name = name,
                        consentKind = "MEDIA_PROJECTION_RECORDING",
                        message = "Prompted user for Android MediaProjection consent to begin real MP4 screen recording."
                    )
                }
            }

            "stop_screen_recording" -> {
                val res = AppIntegrationManager.stopScreenRecording(context)
                outcomeOf(name, res.success, res.message)
            }

            "capture_photo" -> {
                val hasCam = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
                if (!hasCam) {
                    uiBridge?.requestRuntimePermission(Manifest.permission.CAMERA, "capture_photo")
                    consentOutcome(
                        name = name,
                        consentKind = "RUNTIME_PERMISSION_CAMERA",
                        message = "Camera permission is not granted. Requesting Android CAMERA permission from user."
                    )
                } else if (uiBridge != null) {
                    uiBridge.requestCameraPhotoConsent()
                    consentOutcome(
                        name = name,
                        consentKind = "CAMERA_TAKE_PICTURE",
                        message = "Opened Android Camera photo capture flow."
                    )
                } else {
                    val launched = withContext(Dispatchers.Main) { AppIntegrationManager.launchCamera(context) }
                    outcomeOf(name, launched, if (launched) "Launched device camera." else "Unable to launch camera.")
                }
            }

            "record_audio" -> {
                val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                if (!hasMic) {
                    uiBridge?.requestRuntimePermission(Manifest.permission.RECORD_AUDIO, "record audio")
                    consentOutcome(
                        name = name,
                        consentKind = "RUNTIME_PERMISSION_MICROPHONE",
                        message = "Microphone permission (RECORD_AUDIO) is required. Requesting permission now."
                    )
                } else {
                    val (ok, msg) = SwiftAudioRecorderManager.startRecording(context)
                    outcomeOf(name, ok, msg)
                }
            }

            "stop_audio_recording" -> {
                val (ok, msg) = SwiftAudioRecorderManager.stopRecording(context)
                outcomeOf(name, ok, msg)
            }

            "find_file" -> {
                val msg = SwiftToolRegistry.executeTool(context, "find_file", args)
                outcomeOf(name, !msg.startsWith("No accessible"), msg)
            }

            "read_file" -> {
                val target = args["file_id"] ?: args["path"] ?: args["query"] ?: ""
                val (ok, content) = SwiftFileManager.readFileContent(context, target)
                outcomeOf(name, ok, content)
            }

            "save_file" -> {
                val fileName = args["file_name"] ?: "swift_note_${System.currentTimeMillis()}.txt"
                val content = args["file_data"] ?: args["content"] ?: ""
                val (ok, summary) = SwiftFileManager.saveTextFile(context, fileName, content)
                val msg = if (ok && summary != null) {
                    SwiftActionHistoryStore.updateFileContext(summary.name, summary.path)
                    "Saved ${summary.name} (${summary.sizeBytes} bytes) to Downloads/SWIFT (${summary.path})."
                } else {
                    "Failed saving $fileName."
                }
                outcomeOf(name, ok, msg)
            }

            "open_settings" -> {
                val setting = args["setting_name"] ?: args["page"] ?: "main"
                val res = withContext(Dispatchers.Main) {
                    AppIntegrationManager.openSystemSettingsPage(context, setting)
                }
                outcomeOf(name, res.success, res.message)
            }

            "scroll_screen" -> {
                val svc = SwiftAccessibilityService.activeService()
                if (svc == null) {
                    uiBridge?.requestSpecialSetting("accessibility", "Enable SWIFT Accessibility Control")
                    consentOutcome(
                        name = name,
                        consentKind = "ACCESSIBILITY_SERVICE_REQUIRED",
                        message = "Accessibility UI Control is disabled. The user must enable SWIFT Accessibility Control in Android Settings before scrolling."
                    )
                } else {
                    val dir = args["direction"] ?: "down"
                    val ok = svc.scroll(dir)
                    outcomeOf(name, ok, if (ok) "Scrolled screen $dir." else "Scroll gesture could not be dispatched.")
                }
            }

            "tap_screen" -> {
                val svc = SwiftAccessibilityService.activeService()
                if (svc == null) {
                    uiBridge?.requestSpecialSetting("accessibility", "Enable SWIFT Accessibility Control")
                    consentOutcome(
                        name = name,
                        consentKind = "ACCESSIBILITY_SERVICE_REQUIRED",
                        message = "Accessibility UI Control is disabled. The user must enable SWIFT Accessibility Control in Android Settings."
                    )
                } else {
                    val x = args["x"]?.toFloatOrNull() ?: 540f
                    val y = args["y"]?.toFloatOrNull() ?: 960f
                    val ok = svc.tapAt(x, y)
                    outcomeOf(name, ok, if (ok) "Tapped at (${x.toInt()}, ${y.toInt()})." else "Tap gesture cancelled.")
                }
            }

            "type_text" -> {
                val svc = SwiftAccessibilityService.activeService()
                if (svc == null) {
                    uiBridge?.requestSpecialSetting("accessibility", "Enable SWIFT Accessibility Control")
                    consentOutcome(
                        name = name,
                        consentKind = "ACCESSIBILITY_SERVICE_REQUIRED",
                        message = "Accessibility UI Control is disabled. The user must enable SWIFT Accessibility Control in Android Settings."
                    )
                } else {
                    val text = args["text"] ?: ""
                    val target = args["target"]
                    val submit = args["submit"]?.toBooleanStrictOrNull() ?: false
                    val ok = svc.typeIntoField(target, text, pressEnter = submit)
                    outcomeOf(name, ok, if (ok) "Typed text into active input field." else "No editable field found on screen.")
                }
            }

            "inspect_ui_tree" -> {
                val svc = SwiftAccessibilityService.activeService()
                if (svc == null) {
                    uiBridge?.requestSpecialSetting("accessibility", "Enable SWIFT Accessibility Control")
                    consentOutcome(
                        name = name,
                        consentKind = "ACCESSIBILITY_SERVICE_REQUIRED",
                        message = "Accessibility UI Control is disabled. Enable SWIFT Accessibility Control in Android Settings to inspect UI nodes."
                    )
                } else {
                    outcomeOf(name, true, svc.formatTreeForAgent())
                }
            }

            "click_element" -> {
                val svc = SwiftAccessibilityService.activeService()
                if (svc == null) {
                    uiBridge?.requestSpecialSetting("accessibility", "Enable SWIFT Accessibility Control")
                    consentOutcome(
                        name = name,
                        consentKind = "ACCESSIBILITY_SERVICE_REQUIRED",
                        message = "Accessibility UI Control is disabled. Enable SWIFT Accessibility Control in Android Settings."
                    )
                } else {
                    val nodeIdx = args["node_index"]?.toIntOrNull()
                    val target = args["target"].orEmpty()
                    val ok = when {
                        nodeIdx != null && nodeIdx >= 0 -> svc.clickNodeByIndex(nodeIdx)
                        target.isNotBlank() -> svc.scrollAndFindAndClick(target, maxSwipes = 3)
                        else -> false
                    }
                    outcomeOf(name, ok, if (ok) "Clicked \"$target\"." else "Could not locate \"$target\" on current screen.")
                }
            }

            "navigate_system" -> {
                val target = args["target"] ?: "back"
                val svc = SwiftAccessibilityService.activeService()
                if (svc == null) {
                    uiBridge?.requestSpecialSetting("accessibility", "Enable SWIFT Accessibility Control")
                    consentOutcome(
                        name = name,
                        consentKind = "ACCESSIBILITY_SERVICE_REQUIRED",
                        message = "Accessibility UI Control is disabled. Enable SWIFT Accessibility Control in Android Settings."
                    )
                } else {
                    val ok = svc.performSystemNavigation(target)
                    outcomeOf(name, ok, if (ok) "Performed system navigation: $target." else "System navigation $target failed.")
                }
            }

            "uninstall_app" -> {
                val appQuery = args["app_name"] ?: args["target"] ?: ""
                val res = SwiftAutonomousUiAgent.uninstallAppAutonomously(
                    context = context,
                    packageName = null,
                    displayName = appQuery
                )
                if (res.pendingConsentKind != null) {
                    val mappedConsent = if (res.pendingConsentDetail == "accessibility") {
                        "ACCESSIBILITY_SERVICE_REQUIRED"
                    } else {
                        res.pendingConsentKind
                    }
                    uiBridge?.requestSpecialSetting("accessibility", "Enable SWIFT Accessibility Control")
                    consentOutcome(name, mappedConsent, res.message)
                } else {
                    outcomeOf(name, res.status == ActionExecutionStatus.SUCCEEDED, res.message)
                }
            }

            "run_autonomous_ui_task" -> {
                val goal = args["goal"] ?: ""
                val res = SwiftAutonomousUiAgent.executeAutonomousGoal(context, goal, args)
                if (res.pendingConsentKind != null) {
                    val mappedConsent = if (res.pendingConsentDetail == "accessibility") {
                        "ACCESSIBILITY_SERVICE_REQUIRED"
                    } else {
                        res.pendingConsentKind
                    }
                    uiBridge?.requestSpecialSetting("accessibility", "Enable SWIFT Accessibility Control")
                    consentOutcome(name, mappedConsent, res.message)
                } else {
                    outcomeOf(name, res.status == ActionExecutionStatus.SUCCEEDED, res.message)
                }
            }

            "get_battery_status" -> {
                outcomeOf(name, true, SwiftDeviceCapabilities.getBatteryReport(context))
            }

            "get_device_information" -> {
                outcomeOf(name, true, SwiftDeviceCapabilities.getDeviceInformationReport(context))
            }

            "get_location" -> {
                val hasLoc = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                if (!hasLoc) {
                    uiBridge?.requestRuntimePermission(Manifest.permission.ACCESS_FINE_LOCATION, "get location")
                    consentOutcome(
                        name = name,
                        consentKind = "RUNTIME_PERMISSION_LOCATION",
                        message = "Location permission is not granted yet. Requesting Location permission from user."
                    )
                } else {
                    val (ok, report) = SwiftDeviceCapabilities.getLocationReport(context)
                    outcomeOf(name, ok, report)
                }
            }

            "get_notifications" -> {
                if (!SwiftNotificationListenerService.isEnabled(context)) {
                    uiBridge?.requestSpecialSetting("notification_listener", "Enable SWIFT Notification Access")
                    consentOutcome(
                        name = name,
                        consentKind = "NOTIFICATION_LISTENER_REQUIRED",
                        message = "Notification Listener access is disabled. The user must enable SWIFT in Notification Access settings."
                    )
                } else {
                    val items = SwiftNotificationListenerService.getActiveSummaries(context)
                    val msg = if (items.isEmpty()) "No active notifications right now."
                    else items.joinToString("\n") { "• [${it.appLabel}] ${it.title}: ${it.text}".trim() }
                    outcomeOf(name, true, msg)
                }
            }

            "dismiss_notification" -> {
                if (!SwiftNotificationListenerService.isEnabled(context)) {
                    uiBridge?.requestSpecialSetting("notification_listener", "Enable SWIFT Notification Access")
                    consentOutcome(
                        name = name,
                        consentKind = "NOTIFICATION_LISTENER_REQUIRED",
                        message = "Notification Listener access is disabled. Enable SWIFT in Notification Access settings first."
                    )
                } else {
                    val q = args["query"] ?: "all"
                    val count = SwiftNotificationListenerService.dismissNotifications(q)
                    outcomeOf(name, count >= 0, if (count >= 0) "Dismissed $count notification(s)." else "Could not dismiss notifications.")
                }
            }

            "read_clipboard" -> {
                val (ok, msg) = SwiftDeviceCapabilities.readClipboardText(context)
                outcomeOf(name, ok, msg)
            }

            "write_clipboard" -> {
                val (ok, msg) = SwiftDeviceCapabilities.writeClipboardText(context, args["text"] ?: "")
                outcomeOf(name, ok, msg)
            }

            "toggle_flashlight" -> {
                val enable = args["enable"]?.toBooleanStrictOrNull() ?: true
                val msg = AppIntegrationManager.toggleFlashlight(context, enable)
                val ok = !msg.contains("failed", true) && !msg.contains("not available", true)
                outcomeOf(name, ok, msg)
            }

            "control_volume" -> {
                val msg = SwiftToolRegistry.executeTool(context, "control_volume", args)
                outcomeOf(name, true, msg)
            }

            "control_media" -> {
                val cmd = args["command"] ?: args["cmd"] ?: "play_pause"
                val (ok, msg) = SwiftNotificationListenerService.controlMediaSession(context, cmd)
                outcomeOf(name, ok, msg)
            }

            "wake_phone" -> {
                val reason = args["reason"] ?: "AI Tool Call"
                val (ok, msg) = SwiftLockStateCoordinator.wakeScreen(context, reason)
                outcomeOf(name, ok, msg)
            }

            "control_paired_phones" -> {
                val targetQuery = args["target_query"] ?: "all phones"
                val action = args["action"] ?: "battery"
                val arg = args["arg"] ?: ""
                val cm = SwiftConnectManager.getInstance(context)
                val targets = cm.resolveTargetDevices(targetQuery, platformFilter = "android")
                if (targets.isEmpty()) {
                    outcomeOf(name, false, "No paired Android phones matched \"$targetQuery\". Open SWIFT Connect to pair phones first.")
                } else {
                    val summary = cm.executeMultiDeviceCommand(targets, action, arg)
                    outcomeOf(name, summary.succeededCount > 0, summary.toReadableReport())
                }
            }

            "fetch_webpage" -> {
                val url = args["url"].orEmpty()
                val maxChars = args["max_chars"]?.toIntOrNull()?.coerceIn(500, 12_000) ?: 5500
                val (ok, msg) = SwiftScannerAndWebEngine.fetchWebpage(url, maxChars)
                outcomeOf(name, ok, msg)
            }

            "list_directory" -> {
                val path = args["path"].orEmpty().ifBlank { "downloads" }
                val (ok, msg) = SwiftScannerAndWebEngine.listDirectory(context, path)
                outcomeOf(name, ok, msg)
            }

            "scan_wifi_networks" -> {
                val res = SwiftScannerAndWebEngine.scanWifiNetworks(context)
                if (!res.ok && res.missingPermission != null) {
                    uiBridge?.requestRuntimePermission(res.missingPermission, "scan wifi networks")
                    consentOutcome(name, "RUNTIME_PERMISSION_LOCATION", res.message)
                } else {
                    outcomeOf(name, res.ok, res.message)
                }
            }

            "scan_bluetooth_devices" -> {
                val res = SwiftScannerAndWebEngine.scanBluetoothDevices(context)
                if (!res.ok && res.missingPermission != null) {
                    val consent = if (res.missingPermission == Manifest.permission.ACCESS_FINE_LOCATION) {
                        "RUNTIME_PERMISSION_LOCATION"
                    } else {
                        "RUNTIME_PERMISSION_BLUETOOTH"
                    }
                    uiBridge?.requestRuntimePermission(res.missingPermission, "scan bluetooth devices")
                    consentOutcome(name, consent, res.message)
                } else {
                    outcomeOf(name, res.ok, res.message)
                }
            }

            "get_clipboard_history" -> {
                val limit = args["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 15
                outcomeOf(name, true, SwiftClipboardLocationAndMacroStore.formatClipboardHistoryReport(context, limit))
            }

            "clear_clipboard_history" -> {
                SwiftClipboardLocationAndMacroStore.clearClipboardHistory(context)
                outcomeOf(name, true, "Cleared SWIFT clipboard history.")
            }

            "get_location_history" -> {
                val limit = args["limit"]?.toIntOrNull()?.coerceIn(1, 100) ?: 15
                outcomeOf(name, true, SwiftClipboardLocationAndMacroStore.formatLocationHistoryReport(context, limit))
            }

            "run_sandbox_script" -> {
                val lang = args["language"] ?: "expr"
                val script = args["script"].orEmpty()
                val (ok, msg) = SwiftScannerAndWebEngine.runSandboxScript(lang, script)
                outcomeOf(name, ok, msg)
            }

            "save_macro" -> {
                val macroName = args["name"].orEmpty()
                val cmds = args["commands"].orEmpty()
                if (cmds.isBlank()) {
                    outcomeOf(name, false, "Provide macro commands to save.")
                } else {
                    val saved = SwiftClipboardLocationAndMacroStore.saveMacro(context, macroName, cmds)
                    outcomeOf(name, true, "Saved macro '${saved.name}' with workflow: ${saved.commandsRaw}")
                }
            }

            "run_macro" -> {
                val q = args["name"].orEmpty().trim()
                if (q.isBlank()) {
                    val all = SwiftClipboardLocationAndMacroStore.listMacros(context)
                    val msg = if (all.isEmpty()) "No macros saved yet. Use save_macro(name, commands) to create one."
                    else "Saved Macros (${all.size}):\n" + all.joinToString("\n") { "• ${it.name} -> ${it.commandsRaw} (runs: ${it.runCount})" }
                    outcomeOf(name, true, msg)
                } else {
                    val macro = SwiftClipboardLocationAndMacroStore.getMacro(context, q)
                    if (macro == null) {
                        outcomeOf(name, false, "No saved macro named \"$q\".")
                    } else {
                        val plan = SwiftUniversalPlanner.planActions(macro.commandsRaw)
                        if (!plan.isExecutableAction) {
                            outcomeOf(name, false, "Saved macro '${macro.name}' had no recognizable executable steps (${macro.commandsRaw}).")
                        } else {
                            val report = SwiftActionExecutor.executePlan(
                                context = context,
                                plan = plan,
                                callbacks = object : SwiftActionCallbacks {
                                    override suspend fun createNote(title: String, content: String): String = content
                                    override suspend fun createCodeProject(prompt: String, languageHint: String?) = "macro" to "Created"
                                    override suspend fun fixCodeWithAi(codeContext: String, instruction: String): String = instruction
                                    override suspend fun runAiTask(prompt: String): String = prompt
                                }
                            )
                            SwiftClipboardLocationAndMacroStore.recordMacroRun(context, macro.name)
                            outcomeOf(name, report.overallStatus == ActionExecutionStatus.SUCCEEDED, "Macro '${macro.name}':\n${report.summaryText}")
                        }
                    }
                }
            }

            "capture_app_state_snapshot" -> {
                outcomeOf(name, true, SwiftScannerAndWebEngine.captureAppStateSnapshot(context))
            }

            "compose_sms" -> {
                val number = args["phone_number"].orEmpty()
                val msgBody = args["message"].orEmpty()
                val (ok, msg) = withContext(Dispatchers.Main) {
                    SwiftScannerAndWebEngine.composeSms(context, number, msgBody)
                }
                outcomeOf(name, ok, msg)
            }

            "dial_phone" -> {
                val number = args["phone_number"].orEmpty()
                val (ok, msg) = withContext(Dispatchers.Main) {
                    SwiftScannerAndWebEngine.dialPhone(context, number)
                }
                outcomeOf(name, ok, msg)
            }

            "hand_over_to_user" -> {
                val surfStr = args["surface"].orEmpty().uppercase()
                val surface = when {
                    surfStr.contains("DESKTOP") || surfStr.contains("PC") -> HoldSurface.DESKTOP
                    surfStr.contains("BROWSER") || surfStr.contains("WEB") -> HoldSurface.BROWSER
                    else -> HoldSurface.PHONE_UI
                }
                val reason = args["reason"].orEmpty().ifBlank {
                    "Please finish signing in or verifying, then tap Done · Resume SWIFT."
                }
                val hold = SwiftHoldCoordinator.requestAgentHold("default", surface, reason)
                outcomeOf(name, true, "Handed ${surface.label} to user (hold ${hold.id}): $reason")
            }

            else -> outcomeOf(name, false, "Unknown tool function: $name")
        }

        val (redactedMsg, _) = SwiftSentinelGate.redactSecrets(outcome.message)
        val safeOutcome = if (redactedMsg == outcome.message) outcome else outcome.copy(message = redactedMsg)
        SwiftSentinelGate.consumeGrantIfOnce(sentinel.matchedGrant)
        SwiftSentinelGate.recordAudit(
            toolId = name,
            target = targetArg,
            risk = sentinel.risk,
            decision = if (safeOutcome.ok) SentinelDecision.ALLOW else SentinelDecision.NEED_APPROVAL,
            rawOutcome = safeOutcome.message
        )

        SwiftActionHistoryStore.recordExecution(
            ActionExecutionRecord(
                id = UUID.randomUUID().toString(),
                intent = "ToolCall:$name",
                resolvedTarget = args.entries.joinToString(", ") { "${it.key}=${it.value}" }.ifBlank { name },
                environment = ActionEnvironment.ANDROID_PHONE,
                selectedCapability = "AI Tool Bridge",
                status = when {
                    safeOutcome.ok -> ActionExecutionStatus.SUCCEEDED
                    safeOutcome.requiresUserConsent -> ActionExecutionStatus.PERMISSION_REQUIRED
                    else -> ActionExecutionStatus.FAILED
                },
                verificationResult = safeOutcome.message
            )
        )
        safeOutcome
    }

    private fun outcomeOf(name: String, ok: Boolean, message: String): DeviceToolCallOutcome {
        return DeviceToolCallOutcome(
            toolName = name,
            ok = ok,
            message = message,
            responseJson = buildJsonObject {
                put("ok", ok)
                put("message", message)
            }
        )
    }

    private fun consentOutcome(name: String, consentKind: String, message: String): DeviceToolCallOutcome {
        return DeviceToolCallOutcome(
            toolName = name,
            ok = false,
            message = message,
            requiresUserConsent = true,
            consentKind = consentKind,
            responseJson = buildJsonObject {
                put("ok", false)
                put("consent_required", consentKind)
                put("message", message)
            }
        )
    }
}
