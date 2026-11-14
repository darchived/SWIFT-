package com.example.data.tools

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.system.AppIntegrationManager
import com.example.system.SwiftFileManager
import com.example.system.SwiftFloatingOverlayService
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
 * Central Command Registry & Autonomous Execution System
 * Manages all registered system tools, multi-step task execution,
 * and proactive capability discovery.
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
                id = "torch_control",
                name = "Flashlight Hardware Toggle",
                description = "Toggles device torch hardware",
                requiredPermission = "android.permission.CAMERA",
                category = "Device Controls",
                status = ToolStatus.WORKING,
                execute = { context, args ->
                    val turnOn = args["enable"]?.toBoolean() ?: true
                    try {
                        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                        val cameraId = cameraManager.cameraIdList.firstOrNull() ?: return@RegisteredTool "No camera available"
                        cameraManager.setTorchMode(cameraId, turnOn)
                        "Flashlight ${if (turnOn) "turned ON" else "turned OFF"}"
                    } catch (e: Exception) {
                        "Flashlight operation failed: ${e.message}"
                    }
                }
            ),
            RegisteredTool(
                id = "battery_info",
                name = "Battery & Power Health",
                description = "Retrieves battery percentage and charging status",
                requiredPermission = null,
                category = "Device Controls",
                status = ToolStatus.WORKING,
                execute = { context, _ ->
                    val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                    val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    val isCharging = bm.isCharging
                    "Battery level: $level% (${if (isCharging) "Charging" else "Discharging"})"
                }
            ),
            RegisteredTool(
                id = "storage_info",
                name = "Storage Space Inspection",
                description = "Inspects available internal storage space",
                requiredPermission = null,
                category = "Device Controls",
                status = ToolStatus.WORKING,
                execute = { _, _ ->
                    val stat = StatFs(Environment.getDataDirectory().path)
                    val bytesAvailable = stat.blockSizeLong * stat.availableBlocksLong
                    val totalBytes = stat.blockSizeLong * stat.blockCountLong
                    val freeGb = String.format("%.2f", bytesAvailable.toDouble() / (1024 * 1024 * 1024))
                    val totalGb = String.format("%.2f", totalBytes.toDouble() / (1024 * 1024 * 1024))
                    "Internal Storage: $freeGb GB free of $totalGb GB"
                }
            ),
            RegisteredTool(
                id = "capcut_launch",
                name = "Video Editor Integration",
                description = "Dispatches video editing workflow directly into CapCut or VN Editor",
                requiredPermission = null,
                category = "Creative Agent",
                status = ToolStatus.WORKING,
                execute = { context, args ->
                    val videoUriStr = args["videoUri"]
                    val videoUri = if (videoUriStr != null) Uri.parse(videoUriStr) else null
                    AppIntegrationManager.launchVideoEditor(context, videoUri)
                }
            ),
            RegisteredTool(
                id = "system_home",
                name = "Navigate System Home",
                description = "Navigates to the Android Home screen via native Intent",
                requiredPermission = null,
                category = "System Controls",
                status = ToolStatus.WORKING,
                execute = { context, _ ->
                    val success = AppIntegrationManager.performHome(context)
                    if (success) "Navigated to Home Screen" else "Unable to dispatch home intent"
                }
            ),
            RegisteredTool(
                id = "camera_launch",
                name = "Launch Camera Viewfinder",
                description = "Opens device camera app to capture photos or video",
                requiredPermission = "android.permission.CAMERA",
                category = "Visual Assistant",
                status = ToolStatus.WORKING,
                execute = { context, _ ->
                    val success = AppIntegrationManager.launchCamera(context)
                    if (success) "Opened device camera app" else "Unable to launch camera"
                }
            ),
            RegisteredTool(
                id = "media_volume",
                name = "Audio Volume Inspection",
                description = "Checks and sets media sound level",
                requiredPermission = null,
                category = "Device Controls",
                status = ToolStatus.WORKING,
                execute = { context, _ ->
                    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                    val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    val pct = (current * 100) / max
                    "Media Volume: $pct% ($current/$max)"
                }
            ),
            RegisteredTool(
                id = "file_search",
                name = "Local File Finder",
                description = "Finds recent documents, PDFs, screenshots, and media",
                requiredPermission = null,
                category = "File Assistant",
                status = ToolStatus.WORKING,
                execute = { context, args ->
                    val query = args["query"] ?: ""
                    val files = SwiftFileManager.searchRecentFiles(context, query = query, limit = 6)

                    if (files.isEmpty()) {
                        "No matching files found for: \"$query\""
                    } else {
                        val sb = StringBuilder("Found ${files.size} accessible file(s):\n")
                        files.forEach {
                            sb.append("• ").append(it.name).append(" (").append(it.sizeBytes / 1024).append(" KB)\n")
                        }
                        sb.toString().trim()
                    }
                }
            ),
            RegisteredTool(
                id = "open_system_settings",
                name = "Android System Settings",
                description = "Launches Android system settings pages",
                requiredPermission = null,
                category = "System Controls",
                status = ToolStatus.WORKING,
                execute = { context, args ->
                    val setting = args["page"] ?: "main"
                    val intent = when (setting) {
                        "overlay" -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                        "battery" -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        "wifi" -> Intent(Settings.ACTION_WIFI_SETTINGS)
                        "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                        "app_details" -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                        else -> Intent(Settings.ACTION_SETTINGS)
                    }.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    try {
                        context.startActivity(intent)
                        "Opened $setting settings"
                    } catch (e: Exception) {
                        "Unable to open settings: ${e.message}"
                    }
                }
            )
        )
        _tools.value = list
    }

    /**
     * Executes a tool by ID
     */
    fun executeTool(context: Context, toolId: String, args: Map<String, String> = emptyMap()): String {
        val tool = _tools.value.find { it.id == toolId } ?: return "Tool \"$toolId\" not found in SWIFT Tool Registry."
        return tool.execute(context, args)
    }

    /**
     * Proactive Capability Discovery
     * Inspects active modules and returns recommendations for missing permissions or features.
     */
    fun discoverCapabilities(context: Context): List<String> {
        val recommendations = mutableListOf<String>()

        val hasMic = ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            recommendations.add("Enable Microphone permission to activate continuous voice assistant commands.")
        }

        val hasCamera = ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!hasCamera) {
            recommendations.add("Grant Camera permission to enable visual image troubleshooting with Gemini.")
        }

        if (!Settings.canDrawOverlays(context)) {
            recommendations.add("Enable 'Display over other apps' to allow SWIFT Floating Assistant bubble over CapCut & Chrome.")
        }

        if (!SwiftFloatingOverlayService.isRunning.value) {
            recommendations.add("Start SWIFT Floating Assistant Service for background voice wake (\"Swift\" / \"Swifty\").")
        }

        if (recommendations.isEmpty()) {
            recommendations.add("All core capabilities operational: Voice Engine active, AI Brain ready, Tools connected.")
        }

        return recommendations
    }
}
