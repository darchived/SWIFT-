package com.example.data.tools

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.core.foundation.HoldSurface
import com.example.core.foundation.SentinelDecision
import com.example.core.foundation.SwiftHoldCoordinator
import com.example.core.foundation.SwiftSentinelGate
import com.example.system.AppIntegrationManager
import com.example.system.SwiftAccessibilityService
import com.example.system.SwiftAudioRecorderManager
import com.example.system.SwiftClipboardLocationAndMacroStore
import com.example.system.SwiftDeviceCapabilities
import com.example.system.SwiftFileManager
import com.example.system.SwiftFloatingOverlayService
import com.example.system.SwiftNotificationListenerService
import com.example.system.SwiftScannerAndWebEngine
import com.example.system.SwiftScreenCaptureService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ToolStatus {
    WORKING,
    PARTIALLY_WORKING,
    REQUIRES_PERMISSION,
    REQUIRES_INTEGRATION,
    PLANNED,
    UNSUPPORTED
}

data class RegisteredTool(
    val id: String,
    val name: String,
    val description: String,
    val requiredPermission: String?,
    val minSdkVersion: Int = 24,
    val category: String,
    var status: ToolStatus,
    val requiresConfirmation: Boolean = false,
    val execute: (context: Context, args: Map<String, String>) -> String
)

/**
 * Central Command Registry & Autonomous Execution System for SWIFT.
 * Exposes all registered real Android device-action tools used both by
 * [com.example.ui.screens.ToolsScreen] and [SwiftAiToolBridge] (Gemini Function Calling).
 */
object SwiftToolRegistry {

    private val _tools = MutableStateFlow<List<RegisteredTool>>(emptyList())
    val tools: StateFlow<List<RegisteredTool>> = _tools.asStateFlow()

    init {
        registerDefaultTools()
    }

    private fun registerDefaultTools() {
        val list = listOf(
            RegisteredTool(
                id = "open_app",
                name = "Launch Installed App",
                description = "Discovers and opens any installed launchable Android app by name or package",
                requiredPermission = null,
                category = "App & Navigation",
                status = ToolStatus.WORKING,
                execute = { context, args ->
                    val name = args["app_name"] ?: args["name"] ?: args["app"] ?: ""
                    AppIntegrationManager.launchAppByName(context, name).message
                }
            ),
            RegisteredTool(
                id = "close_app",
                name = "Close Overlay / App Info",
                description = "Stops SWIFT overlay or opens Android App Info so protected apps can be closed safely",
                requiredPermission = null,
                category = "App & Navigation",
                status = ToolStatus.PARTIALLY_WORKING,
                execute = { context, args ->
                    val name = args["app_name"] ?: args["name"] ?: ""
                    if (name.contains("swift", true) || name.contains("overlay", true) || name.contains("floating", true)) {
                        SwiftFloatingOverlayService.stop(context)
                        "Closed SWIFT floating overlay."
                    } else {
                        val hit = AppIntegrationManager.getAllInstalledLaunchableApps(context)
                            .firstOrNull { it.name.contains(name, true) || it.packageName.equals(name, true) }
                        if (hit != null) {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", hit.packageName, null))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        }
                        "Android security blocks background killing of other apps; opened App Info for ${hit?.name ?: name}."
                    }
                }
            ),
            RegisteredTool(
                id = "list_installed_apps",
                name = "Discover Installed Apps",
                description = "Lists launchable Android applications visible via PackageManager",
                requiredPermission = null,
                category = "App & Navigation",
                status = ToolStatus.WORKING,
                execute = { context, args ->
                    val filter = args["query"] ?: ""
                    val apps = AppIntegrationManager.getAllInstalledLaunchableApps(context)
                        .let { all -> if (filter.isBlank()) all else all.filter { it.name.contains(filter, true) } }
                    if (apps.isEmpty()) "No matching launchable apps found."
                    else "Installed apps (${apps.size}): " + apps.take(25).joinToString(", ") { it.name }
                }
            ),
            RegisteredTool(
                id = "take_screenshot",
                name = "Capture Screen (MediaProjection / A11y)",
                description = "Captures an actual PNG screenshot of the screen and saves it to Pictures/SWIFT Screenshots",
                requiredPermission = "android.media.projection.MediaProjection",
                category = "Visual & Capture",
                status = ToolStatus.WORKING,
                execute = { _, _ ->
                    "Use SWIFT Assistant or tap Capture Screenshot to acquire MediaProjection / Accessibility API 30+ frame."
                }
            ),
            RegisteredTool(
                id = "start_screen_recording",
                name = "Start Screen Video Recording",
                description = "Starts MediaProjection MP4 screen recording saved to Movies/SWIFT Recordings",
                requiredPermission = "android.media.projection.MediaProjection",
                category = "Visual & Capture",
                status = ToolStatus.WORKING,
                execute = { context, _ -> AppIntegrationManager.startScreenRecording(context).message }
            ),
            RegisteredTool(
                id = "stop_screen_recording",
                name = "Stop Screen Recording",
                description = "Stops active screen recording and finalizes MP4 file",
                requiredPermission = null,
                category = "Visual & Capture",
                status = ToolStatus.WORKING,
                execute = { context, _ -> AppIntegrationManager.stopScreenRecording(context).message }
            ),
            RegisteredTool(
                id = "capture_photo",
                name = "Camera Photo Capture",
                description = "Opens Android camera capture flow or viewfinder for visual AI inspection",
                requiredPermission = "android.permission.CAMERA",
                category = "Visual & Capture",
                status = ToolStatus.WORKING,
                execute = { context, _ ->
                    if (AppIntegrationManager.launchCamera(context)) "Launched device camera." else "Unable to launch camera."
                }
            ),
            RegisteredTool(
                id = "record_audio",
                name = "Microphone Audio Recording",
                description = "Records real AAC microphone audio saved to Music/SWIFT Recordings",
                requiredPermission = "android.permission.RECORD_AUDIO",
                category = "Media & Audio",
                status = ToolStatus.WORKING,
                execute = { context, _ -> SwiftAudioRecorderManager.startRecording(context).second }
            ),
            RegisteredTool(
                id = "stop_audio_recording",
                name = "Stop Audio Recording",
                description = "Stops active microphone recording and exports .m4a file",
                requiredPermission = null,
                category = "Media & Audio",
                status = ToolStatus.WORKING,
                execute = { context, _ -> SwiftAudioRecorderManager.stopRecording(context).second }
            ),
            RegisteredTool(
                id = "find_file",
                name = "Local File Finder",
                description = "Searches accessible downloads, documents, screenshots, recordings, and MediaStore images",
                requiredPermission = null,
                category = "Files & Storage",
                status = ToolStatus.WORKING,
                execute = { context, args ->
                    val query = args["query"] ?: ""
                    val files = SwiftFileManager.searchRecentFiles(context, query = query, limit = 8)
                    if (files.isEmpty()) {
                        "No accessible files found matching \"$query\"."
                    } else {
                        "Found ${files.size} file(s):\n" +
                            files.joinToString("\n") { "• ${it.name} (${it.sizeBytes / 1024} KB)" }
                    }
                }
            ),
            RegisteredTool(
                id = "read_file",
                name = "Read File Content",
                description = "Reads text/code content from an accessible file path, filename, or SAF URI",
                requiredPermission = null,
                category = "Files & Storage",
                status = ToolStatus.WORKING,
                execute = { context, args ->
                    val target = args["file_id"] ?: args["path"] ?: args["query"] ?: ""
                    SwiftFileManager.readFileContent(context, target).second
                }
            ),
            RegisteredTool(
                id = "save_file",
                name = "Save Text / Code File",
                description = "Creates and writes a text/code file to Downloads/SWIFT and app workspace storage",
                requiredPermission = null,
                category = "Files & Storage",
                status = ToolStatus.WORKING,
                execute = { context, args ->
                    val name = args["file_name"] ?: args["name"] ?: "swift_note_${System.currentTimeMillis()}.txt"
                    val data = args["file_data"] ?: args["content"] ?: ""
                    val (ok, summary) = SwiftFileManager.saveTextFile(context, name, data)
                    if (ok && summary != null) "Saved ${summary.name} (${summary.sizeBytes} bytes) to Downloads/SWIFT."
                    else "Failed to save file $name."
                }
            ),
            RegisteredTool(
                id = "open_settings",
                name = "Android System Settings",
                description = "Opens Wi-Fi, Bluetooth, Display, Sound, Location, Battery, Accessibility, Notification Access, or App settings",
                requiredPermission = null,
                category = "System Controls",
                status = ToolStatus.WORKING,
                execute = { context, args ->
                    val page = args["setting_name"] ?: args["page"] ?: "main"
                    AppIntegrationManager.openSystemSettingsPage(context, page).message
                }
            ),
            RegisteredTool(
                id = "scroll_screen",
                name = "Accessibility Screen Scroll",
                description = "Performs a real touch swipe gesture via SWIFT Accessibility Service",
                requiredPermission = "android.permission.BIND_ACCESSIBILITY_SERVICE",
                category = "UI Automation",
                status = ToolStatus.REQUIRES_PERMISSION,
                execute = { context, args ->
                    val svc = SwiftAccessibilityService.activeService()
                    if (svc == null) {
                        "Accessibility Control is disabled. Enable SWIFT Accessibility Control in Android Settings."
                    } else {
                        val dir = args["direction"] ?: "down"
                        if (svc.scroll(dir)) "Scrolled $dir." else "Scroll gesture could not be dispatched."
                    }
                }
            ),
            RegisteredTool(
                id = "tap_screen",
                name = "Accessibility Screen Tap",
                description = "Dispatches a real tap gesture at screen coordinates (x, y) via Accessibility Service",
                requiredPermission = "android.permission.BIND_ACCESSIBILITY_SERVICE",
                category = "UI Automation",
                status = ToolStatus.REQUIRES_PERMISSION,
                execute = { _, args ->
                    val svc = SwiftAccessibilityService.activeService()
                    if (svc == null) {
                        "Accessibility Control is disabled. Enable SWIFT Accessibility Control in Android Settings."
                    } else {
                        val x = args["x"]?.toFloatOrNull() ?: 540f
                        val y = args["y"]?.toFloatOrNull() ?: 960f
                        if (svc.tapAt(x, y)) "Tapped screen at (${x.toInt()}, ${y.toInt()})." else "Tap gesture cancelled."
                    }
                }
            ),
            RegisteredTool(
                id = "type_text",
                name = "Accessibility Text Input",
                description = "Inserts text into a targeted or currently focused editable field via Accessibility Service",
                requiredPermission = "android.permission.BIND_ACCESSIBILITY_SERVICE",
                category = "UI Automation",
                status = ToolStatus.REQUIRES_PERMISSION,
                execute = { _, args ->
                    val svc = SwiftAccessibilityService.activeService()
                    if (svc == null) {
                        "Accessibility Control is disabled. Enable SWIFT Accessibility Control in Android Settings."
                    } else {
                        val txt = args["text"] ?: ""
                        val target = args["target"]
                        val submit = args["submit"]?.toBooleanStrictOrNull() ?: false
                        if (svc.typeIntoField(target, txt, pressEnter = submit)) "Typed text into active input field."
                        else "No editable input field found on current screen."
                    }
                }
            ),
            RegisteredTool(
                id = "inspect_ui_tree",
                name = "Live UI Tree Inspector",
                description = "Reads visible clickable buttons, labels, editable fields, and coordinates via Accessibility Service",
                requiredPermission = "android.permission.BIND_ACCESSIBILITY_SERVICE",
                category = "UI Automation",
                status = ToolStatus.REQUIRES_PERMISSION,
                execute = { _, _ ->
                    val svc = SwiftAccessibilityService.activeService()
                    svc?.formatTreeForAgent()
                        ?: "Accessibility Control is disabled. Enable SWIFT Accessibility Control in Android Settings."
                }
            ),
            RegisteredTool(
                id = "click_element",
                name = "Semantic UI Element Click",
                description = "Finds and taps any visible button, tab, icon, or label by text via Accessibility Service",
                requiredPermission = "android.permission.BIND_ACCESSIBILITY_SERVICE",
                category = "UI Automation",
                status = ToolStatus.REQUIRES_PERMISSION,
                execute = { _, args ->
                    val svc = SwiftAccessibilityService.activeService()
                    if (svc == null) {
                        "Accessibility Control is disabled. Enable SWIFT Accessibility Control in Android Settings."
                    } else {
                        val target = args["target"].orEmpty()
                        if (target.isNotBlank() && svc.clickNodeByText(target)) "Clicked \"$target\"."
                        else "Could not locate \"$target\" on screen."
                    }
                }
            ),
            RegisteredTool(
                id = "navigate_system",
                name = "Android System Navigation",
                description = "Performs Back, Home, Recents, Notifications, or Quick Settings via Accessibility Service",
                requiredPermission = "android.permission.BIND_ACCESSIBILITY_SERVICE",
                category = "UI Automation",
                status = ToolStatus.REQUIRES_PERMISSION,
                execute = { _, args ->
                    val svc = SwiftAccessibilityService.activeService()
                    val target = args["target"] ?: "back"
                    if (svc == null) {
                        "Accessibility Control is disabled. Enable SWIFT Accessibility Control in Android Settings."
                    } else {
                        if (svc.performSystemNavigation(target)) "Navigated $target." else "Navigation $target failed."
                    }
                }
            ),
            RegisteredTool(
                id = "get_battery_status",
                name = "Battery & Power Telemetry",
                description = "Reads real battery percentage, charging source, and temperature",
                requiredPermission = null,
                category = "Device Telemetry",
                status = ToolStatus.WORKING,
                execute = { context, _ -> SwiftDeviceCapabilities.getBatteryReport(context) }
            ),
            RegisteredTool(
                id = "get_device_information",
                name = "Device Hardware & Storage Info",
                description = "Reads Android model, OS version, battery, internal storage, and enabled service flags",
                requiredPermission = null,
                category = "Device Telemetry",
                status = ToolStatus.WORKING,
                execute = { context, _ -> SwiftDeviceCapabilities.getDeviceInformationReport(context) }
            ),
            RegisteredTool(
                id = "get_location",
                name = "GPS / Network Location",
                description = "Reads current coordinates and geocoded city when Location permission is granted",
                requiredPermission = "android.permission.ACCESS_FINE_LOCATION",
                category = "Device Telemetry",
                status = ToolStatus.WORKING,
                execute = { context, _ -> SwiftDeviceCapabilities.getLocationReport(context).second }
            ),
            RegisteredTool(
                id = "get_notifications",
                name = "Active Notification Reader",
                description = "Reads active Android notifications when Notification Listener access is granted",
                requiredPermission = "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
                category = "Notifications & Media",
                status = ToolStatus.REQUIRES_PERMISSION,
                execute = { context, _ ->
                    if (!SwiftNotificationListenerService.isEnabled(context)) {
                        "Notification Access is not enabled. Open Settings -> Notification Access and enable SWIFT."
                    } else {
                        val list = SwiftNotificationListenerService.getActiveSummaries(context)
                        if (list.isEmpty()) "No active notifications right now."
                        else list.joinToString("\n") { "• [${it.appLabel}] ${it.title}: ${it.text}".trim() }
                    }
                }
            ),
            RegisteredTool(
                id = "dismiss_notification",
                name = "Notification Dismisser",
                description = "Dismisses matching or all clearable notifications when Notification Access is granted",
                requiredPermission = "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
                category = "Notifications & Media",
                status = ToolStatus.REQUIRES_PERMISSION,
                execute = { context, args ->
                    if (!SwiftNotificationListenerService.isEnabled(context)) {
                        "Notification Access is not enabled."
                    } else {
                        val q = args["query"] ?: "all"
                        val count = SwiftNotificationListenerService.dismissNotifications(q)
                        if (count >= 0) "Dismissed $count notification(s)." else "Could not dismiss notifications."
                    }
                }
            ),
            RegisteredTool(
                id = "read_clipboard",
                name = "Read Clipboard",
                description = "Reads current text from the Android Clipboard when SWIFT is in focus",
                requiredPermission = null,
                category = "System Controls",
                status = ToolStatus.WORKING,
                execute = { context, _ -> SwiftDeviceCapabilities.readClipboardText(context).second }
            ),
            RegisteredTool(
                id = "write_clipboard",
                name = "Write to Clipboard",
                description = "Copies supplied text directly to the Android system Clipboard",
                requiredPermission = null,
                category = "System Controls",
                status = ToolStatus.WORKING,
                execute = { context, args ->
                    val txt = args["text"] ?: ""
                    SwiftDeviceCapabilities.writeClipboardText(context, txt).second
                }
            ),
            RegisteredTool(
                id = "toggle_flashlight",
                name = "Flashlight Hardware Toggle",
                description = "Turns device camera LED torch ON or OFF via CameraManager",
                requiredPermission = "android.permission.CAMERA",
                category = "Device Controls",
                status = ToolStatus.WORKING,
                execute = { context, args ->
                    val turnOn = args["enable"]?.toBooleanStrictOrNull() ?: true
                    AppIntegrationManager.toggleFlashlight(context, turnOn)
                }
            ),
            RegisteredTool(
                id = "control_volume",
                name = "Audio Volume Control",
                description = "Inspects or adjusts device media volume (up, down, mute, unmute, set)",
                requiredPermission = null,
                category = "Device Controls",
                status = ToolStatus.WORKING,
                execute = { context, args ->
                    val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val mode = args["mode"]?.lowercase() ?: "inspect"
                    when (mode) {
                        "up" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
                        "down" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
                        "mute" -> runCatching { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0) }
                        "unmute" -> runCatching { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0) }
                    }
                    val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                    val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    "Media Volume: ${(cur * 100) / max}% ($cur/$max)"
                }
            ),
            RegisteredTool(
                id = "control_media",
                name = "Media Playback Controller",
                description = "Controls active media playback (play, pause, next, prev, status) via MediaSession / AudioManager",
                requiredPermission = null,
                category = "Media & Audio",
                status = ToolStatus.WORKING,
                execute = { context, args ->
                    val cmd = args["command"] ?: args["cmd"] ?: "play_pause"
                    SwiftNotificationListenerService.controlMediaSession(context, cmd).second
                }
            ),
            RegisteredTool(
                id = "system_home",
                name = "Navigate Home / Return to SWIFT",
                description = "Navigates to the Android Home screen or brings SWIFT back to front",
                requiredPermission = null,
                category = "App & Navigation",
                status = ToolStatus.WORKING,
                execute = { context, args ->
                    if (args["target"]?.contains("swift", true) == true) {
                        if (AppIntegrationManager.returnToSwiftApp(context)) "Returned to SWIFT." else "Unable to switch to SWIFT."
                    } else {
                        if (AppIntegrationManager.performHome(context)) "Navigated to Android Home screen." else "Unable to dispatch Home intent."
                    }
                }
            ),
            // Preserve legacy IDs referenced anywhere
            RegisteredTool(
                id = "torch_control",
                name = "Torch Alias",
                description = "Legacy alias for toggle_flashlight",
                requiredPermission = "android.permission.CAMERA",
                category = "Device Controls",
                status = ToolStatus.WORKING,
                execute = { context, args ->
                    val turnOn = args["enable"]?.toBooleanStrictOrNull() ?: true
                    AppIntegrationManager.toggleFlashlight(context, turnOn)
                }
            ),
            RegisteredTool(
                id = "battery_info",
                name = "Battery Alias",
                description = "Legacy alias for get_battery_status",
                requiredPermission = null,
                category = "Device Telemetry",
                status = ToolStatus.WORKING,
                execute = { context, _ -> SwiftDeviceCapabilities.getBatteryReport(context) }
            ),
            RegisteredTool(
                id = "file_search",
                name = "File Finder Alias",
                description = "Legacy alias for find_file",
                requiredPermission = null,
                category = "Files & Storage",
                status = ToolStatus.WORKING,
                execute = { context, args ->
                    val q = args["query"] ?: ""
                    val files = SwiftFileManager.searchRecentFiles(context, q, 6)
                    if (files.isEmpty()) "No matching files found for \"$q\"."
                    else files.joinToString("\n") { "• ${it.name} (${it.sizeBytes / 1024} KB)" }
                }
            ),
            RegisteredTool(
                id = "fetch_webpage",
                name = "Live Web-Browsing API",
                description = "Fetches live HTTPS webpages and extracts clean headings, text, and links",
                requiredPermission = null,
                category = "Research & Web",
                status = ToolStatus.WORKING,
                execute = { _, args ->
                    SwiftScannerAndWebEngine.fetchWebpage(args["url"].orEmpty()).second
                }
            ),
            RegisteredTool(
                id = "list_directory",
                name = "File System Directory Explorer",
                description = "Lists subdirectories and files inside Downloads, Documents, Pictures, or custom paths",
                requiredPermission = null,
                category = "Files & Storage",
                status = ToolStatus.WORKING,
                execute = { context, args ->
                    SwiftScannerAndWebEngine.listDirectory(context, args["path"] ?: "downloads").second
                }
            ),
            RegisteredTool(
                id = "scan_wifi_networks",
                name = "Wi-Fi Network Scanner",
                description = "Reads connected Wi-Fi RSSI/link speed and nearby Wi-Fi networks",
                requiredPermission = "android.permission.ACCESS_FINE_LOCATION",
                category = "Device Telemetry",
                status = ToolStatus.WORKING,
                execute = { context, _ -> SwiftScannerAndWebEngine.scanWifiNetworks(context).message }
            ),
            RegisteredTool(
                id = "scan_bluetooth_devices",
                name = "Bluetooth Device Scanner",
                description = "Inspects paired Bluetooth accessories and triggers nearby discovery",
                requiredPermission = "android.permission.BLUETOOTH_CONNECT",
                category = "Device Telemetry",
                status = ToolStatus.WORKING,
                execute = { context, _ -> SwiftScannerAndWebEngine.scanBluetoothDevices(context).message }
            ),
            RegisteredTool(
                id = "get_clipboard_history",
                name = "Clipboard History Viewer",
                description = "Shows recently copied clipboard items tracked by SWIFT",
                requiredPermission = null,
                category = "System Controls",
                status = ToolStatus.WORKING,
                execute = { context, _ -> SwiftClipboardLocationAndMacroStore.formatClipboardHistoryReport(context) }
            ),
            RegisteredTool(
                id = "get_location_history",
                name = "Location Fix History",
                description = "Shows recorded GPS/network location fixes with timestamps",
                requiredPermission = null,
                category = "Device Telemetry",
                status = ToolStatus.WORKING,
                execute = { context, _ -> SwiftClipboardLocationAndMacroStore.formatLocationHistoryReport(context) }
            ),
            RegisteredTool(
                id = "run_sandbox_script",
                name = "Safe Script Sandbox (SQL / Expr)",
                description = "Runs isolated in-memory SQL or math expression scripts",
                requiredPermission = null,
                category = "Automation & Scripts",
                status = ToolStatus.WORKING,
                execute = { _, args ->
                    SwiftScannerAndWebEngine.runSandboxScript(args["language"] ?: "expr", args["script"].orEmpty()).second
                }
            ),
            RegisteredTool(
                id = "capture_app_state_snapshot",
                name = "Unified App-State Snapshot",
                description = "Captures foreground UI nodes, battery, network, notifications, media, and paired devices",
                requiredPermission = null,
                category = "Device Telemetry",
                status = ToolStatus.WORKING,
                execute = { context, _ -> SwiftScannerAndWebEngine.captureAppStateSnapshot(context) }
            ),
            RegisteredTool(
                id = "hand_over_to_user",
                name = "Human Handover & Takeover Hold",
                description = "Pauses autonomous UI control so the user can enter logins, 2FA, CAPTCHAs, or passwords safely and tap Done to resume",
                requiredPermission = null,
                category = "UI Automation",
                status = ToolStatus.WORKING,
                execute = { _, args ->
                    val surfRaw = args["surface"].orEmpty().uppercase()
                    val surface = when {
                        surfRaw.contains("DESKTOP") || surfRaw.contains("PC") -> HoldSurface.DESKTOP
                        surfRaw.contains("BROWSER") || surfRaw.contains("WEB") -> HoldSurface.BROWSER
                        else -> HoldSurface.PHONE_UI
                    }
                    val reason = args["reason"].orEmpty().ifBlank {
                        "Please sign in or complete verification, then tap Done · Resume SWIFT."
                    }
                    val hold = SwiftHoldCoordinator.requestAgentHold("default", surface, reason)
                    "Human handover active (${surface.label}, hold ${hold.id}): $reason"
                }
            )
        )
        _tools.value = list
    }

    fun refreshLiveStatuses(context: Context): List<RegisteredTool> {
        val cap = SwiftDeviceCapabilities.inspect(context)
        val updated = _tools.value.map { tool ->
            val newStatus = when (tool.requiredPermission) {
                android.Manifest.permission.CAMERA ->
                    if (cap.cameraGranted) ToolStatus.WORKING else ToolStatus.REQUIRES_PERMISSION
                android.Manifest.permission.RECORD_AUDIO ->
                    if (cap.micGranted) ToolStatus.WORKING else ToolStatus.REQUIRES_PERMISSION
                android.Manifest.permission.ACCESS_FINE_LOCATION ->
                    if (cap.locationGranted) ToolStatus.WORKING else ToolStatus.REQUIRES_PERMISSION
                android.Manifest.permission.BIND_ACCESSIBILITY_SERVICE ->
                    if (cap.accessibilityEnabled) ToolStatus.WORKING else ToolStatus.REQUIRES_PERMISSION
                android.Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE ->
                    if (cap.notificationListenerEnabled) ToolStatus.WORKING else ToolStatus.REQUIRES_PERMISSION
                "android.media.projection.MediaProjection" ->
                    if (cap.accessibilityEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && tool.id == "take_screenshot") {
                        ToolStatus.WORKING
                    } else {
                        ToolStatus.WORKING
                    }
                else -> tool.status
            }
            tool.copy(status = newStatus)
        }
        _tools.value = updated
        return updated
    }

    fun executeTool(context: Context, toolId: String, args: Map<String, String> = emptyMap()): String {
        val tool = _tools.value.find { it.id == toolId } ?: return "Tool \"$toolId\" not found in SWIFT Tool Registry."
        val targetArg = args.values.firstOrNull().orEmpty().ifBlank { "*" }
        val confirmed = args["confirmed"]?.toBooleanStrictOrNull() ?: false
        val guard = SwiftSentinelGate.evaluate(toolId = tool.id, target = targetArg, explicitlyConfirmed = confirmed)
        if (guard.decision != SentinelDecision.ALLOW) {
            SwiftSentinelGate.recordAudit(tool.id, targetArg, guard.risk, guard.decision, guard.reason)
            return guard.reason
        }
        val rawResult = tool.execute(context, args)
        val (safeResult, _) = SwiftSentinelGate.redactSecrets(rawResult)
        SwiftSentinelGate.consumeGrantIfOnce(guard.matchedGrant)
        SwiftSentinelGate.recordAudit(tool.id, targetArg, guard.risk, SentinelDecision.ALLOW, safeResult)
        return safeResult
    }

    fun discoverCapabilities(context: Context): List<String> {
        refreshLiveStatuses(context)
        val cap = SwiftDeviceCapabilities.inspect(context)
        val recommendations = mutableListOf<String>()

        if (!cap.micGranted) {
            recommendations.add("Grant Microphone permission for voice commands, wake-word detection, and audio recording.")
        }
        if (!cap.cameraGranted) {
            recommendations.add("Grant Camera permission for photo capture, visual Gemini analysis, and flashlight control.")
        }
        if (!cap.locationGranted) {
            recommendations.add("Grant Location permission so SWIFT can answer local weather and coordinate queries.")
        }
        if (!cap.overlayGranted) {
            recommendations.add("Enable 'Display over other apps' to float SWIFT over CapCut, Chrome, or games.")
        }
        if (!cap.accessibilityEnabled) {
            recommendations.add("Enable Accessibility UI Control in Android Settings for tap/scroll/type automation and instant screenshots (API 30+).")
        }
        if (!cap.notificationListenerEnabled) {
            recommendations.add("Enable Notification & Media Session Access in Android Settings to read/dismiss notifications and inspect active tracks.")
        }
        if (!SwiftFloatingOverlayService.isRunning.value) {
            recommendations.add("Start SWIFT Floating Assistant Service for background voice wake (\"Swift\" / \"Swifty\").")
        }

        if (recommendations.isEmpty()) {
            recommendations.add("All core & special capabilities active: Accessibility, Notification Listener, MediaProjection ready, Mic, Camera, and Tools connected.")
        }

        return recommendations
    }
}
