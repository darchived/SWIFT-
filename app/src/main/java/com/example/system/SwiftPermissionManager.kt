package com.example.system

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Standard Android Permission Definition mapped to SWIFT features.
 */
data class SwiftPermissionItem(
    val id: String,
    val name: String,
    val category: String,
    val manifestPermission: String?,
    val isSpecialSetting: Boolean = false,
    val description: String,
    val whyNeeded: String,
    val swiftModule: String,
    val isOptional: Boolean = true,
    var isGranted: Boolean = false,
    var statusText: String = "Not granted"
)

/**
 * Centralized Permission Manager for SWIFT.
 * Monitors Android runtime permissions, handles rationale flows,
 * provides mappings to modules, and navigates to official Android settings.
 */
class SwiftPermissionManager(private val context: Context) {

    companion object {
        const val ID_MICROPHONE = "microphone"
        const val ID_CAMERA = "camera"
        const val ID_LOCATION = "location"
        const val ID_PHOTOS_VIDEOS = "photos_videos"
        const val ID_FILES_DOCS = "files_docs"
        const val ID_NOTIFICATIONS = "notifications"
        const val ID_NEARBY_DEVICES = "nearby_devices"
        const val ID_OVERLAY = "overlay"
    }

    private val _permissions = MutableStateFlow<List<SwiftPermissionItem>>(emptyList())
    val permissions: StateFlow<List<SwiftPermissionItem>> = _permissions.asStateFlow()

    // State for pending in-app rationale dialog before requesting native dialog
    private val _pendingRationale = MutableStateFlow<SwiftPermissionItem?>(null)
    val pendingRationale: StateFlow<SwiftPermissionItem?> = _pendingRationale.asStateFlow()

    init {
        refreshAll()
    }

    fun refreshAll() {
        val list = mutableListOf(
            SwiftPermissionItem(
                id = ID_MICROPHONE,
                name = "Microphone",
                category = "Microphone",
                manifestPermission = Manifest.permission.RECORD_AUDIO,
                description = "Required for voice commands, wake-word spotting, and speech recognition.",
                whyNeeded = "SWIFT listens for your spoken instructions (\"Swift\" or \"Swifty\") and converts speech to text. Never records without your knowledge.",
                swiftModule = "Voice Assistant",
                isOptional = false,
                isGranted = isPermissionGranted(Manifest.permission.RECORD_AUDIO),
                statusText = if (isPermissionGranted(Manifest.permission.RECORD_AUDIO)) "Allowed only while in use" else "Not allowed"
            ),
            SwiftPermissionItem(
                id = ID_CAMERA,
                name = "Camera",
                category = "Camera",
                manifestPermission = Manifest.permission.CAMERA,
                description = "Used when capturing photos for visual AI analysis and troubleshooting.",
                whyNeeded = "Allows you to snap photos of documents, error screens, or objects to ask SWIFT questions about them.",
                swiftModule = "Visual Assistant & Camera",
                isOptional = true,
                isGranted = isPermissionGranted(Manifest.permission.CAMERA),
                statusText = if (isPermissionGranted(Manifest.permission.CAMERA)) "Allowed only while in use" else "Not allowed"
            ),
            SwiftPermissionItem(
                id = ID_LOCATION,
                name = "Location",
                category = "Location",
                manifestPermission = Manifest.permission.ACCESS_FINE_LOCATION,
                description = "Used for location-dependent queries, local recommendations, and weather.",
                whyNeeded = "Enables SWIFT to provide local forecasts, directions, and geographic context when you ask location-specific questions.",
                swiftModule = "Location Assistant",
                isOptional = true,
                isGranted = isPermissionGranted(Manifest.permission.ACCESS_FINE_LOCATION) || isPermissionGranted(Manifest.permission.ACCESS_COARSE_LOCATION),
                statusText = if (isPermissionGranted(Manifest.permission.ACCESS_FINE_LOCATION)) "Allowed (Precise)" else if (isPermissionGranted(Manifest.permission.ACCESS_COARSE_LOCATION)) "Allowed (Approximate)" else "Not allowed"
            ),
            SwiftPermissionItem(
                id = ID_PHOTOS_VIDEOS,
                name = "Photos and videos",
                category = "Photos and videos",
                manifestPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_IMAGES else null,
                description = "Used to pick media for AI editing, wallpapers, and image explanation.",
                whyNeeded = "SWIFT prefers Android's zero-permission Photo Picker. Granting read access allows browsing recent device gallery items.",
                swiftModule = "AI Editor & Wallpaper",
                isOptional = true,
                isGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    isPermissionGranted(Manifest.permission.READ_MEDIA_IMAGES)
                } else {
                    true // Uses Photo Picker / SAF
                },
                statusText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && isPermissionGranted(Manifest.permission.READ_MEDIA_IMAGES)) "Allowed" else "Managed via Photo Picker"
            ),
            SwiftPermissionItem(
                id = ID_FILES_DOCS,
                name = "Files and all storage access",
                category = "Files and media",
                manifestPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) null else Manifest.permission.READ_EXTERNAL_STORAGE,
                isSpecialSetting = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R,
                description = "Used to search, read, edit, and organize files, scripts, and documents on your phone.",
                whyNeeded = "Allows SWIFT to find downloaded files, read PDFs/scripts, inspect code errors, and save summaries.",
                swiftModule = "File Assistant",
                isOptional = false,
                isGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    android.os.Environment.isExternalStorageManager()
                } else {
                    isPermissionGranted(Manifest.permission.READ_EXTERNAL_STORAGE)
                },
                statusText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    if (android.os.Environment.isExternalStorageManager()) "Allowed (All Files)" else "Not allowed"
                } else {
                    if (isPermissionGranted(Manifest.permission.READ_EXTERNAL_STORAGE)) "Allowed" else "Not allowed"
                }
            ),
            SwiftPermissionItem(
                id = ID_NOTIFICATIONS,
                name = "Notifications",
                category = "Notifications",
                manifestPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.POST_NOTIFICATIONS else null,
                description = "Used for reminders, task alerts, and background assistant status.",
                whyNeeded = "Shows a persistent notification when the floating assistant or voice wake service is active, and alerts you for reminders.",
                swiftModule = "Notifications & Reminders",
                isOptional = true,
                isGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    isPermissionGranted(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    true
                },
                statusText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    if (isPermissionGranted(Manifest.permission.POST_NOTIFICATIONS)) "Allowed" else "Not allowed"
                } else "Allowed"
            ),
            SwiftPermissionItem(
                id = ID_NEARBY_DEVICES,
                name = "Nearby devices",
                category = "Nearby devices",
                manifestPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Manifest.permission.BLUETOOTH_CONNECT else null,
                description = "Used to connect to supported Bluetooth audio or IoT accessories.",
                whyNeeded = "Allows SWIFT to route audio to Bluetooth headsets and interact with external device controls.",
                swiftModule = "Bluetooth Integration",
                isOptional = true,
                isGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    isPermissionGranted(Manifest.permission.BLUETOOTH_CONNECT)
                } else true,
                statusText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (isPermissionGranted(Manifest.permission.BLUETOOTH_CONNECT)) "Allowed" else "Not allowed"
                } else "Allowed"
            ),
            SwiftPermissionItem(
                id = ID_OVERLAY,
                name = "Display over other apps",
                category = "Special permissions",
                manifestPermission = Manifest.permission.SYSTEM_ALERT_WINDOW,
                isSpecialSetting = true,
                description = "Required for the floating assistant bubble and HUD overlay over other apps.",
                whyNeeded = "Enables SWIFT to float on top of CapCut, YouTube, Chrome, or any application so you can summon it anywhere.",
                swiftModule = "Floating Assistant",
                isOptional = false,
                isGranted = Settings.canDrawOverlays(context),
                statusText = if (Settings.canDrawOverlays(context)) "Allowed" else "Not allowed"
            )
        )
        _permissions.value = list
    }

    fun isPermissionGranted(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    fun isMicGranted(): Boolean = isPermissionGranted(Manifest.permission.RECORD_AUDIO)
    fun isCameraGranted(): Boolean = isPermissionGranted(Manifest.permission.CAMERA)
    fun isLocationGranted(): Boolean = isPermissionGranted(Manifest.permission.ACCESS_FINE_LOCATION) || isPermissionGranted(Manifest.permission.ACCESS_COARSE_LOCATION)
    fun isOverlayGranted(): Boolean = Settings.canDrawOverlays(context)

    fun getCoreUngrantedPermissions(): List<String> {
        val needed = mutableListOf<String>()
        if (!isPermissionGranted(Manifest.permission.RECORD_AUDIO)) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (!isPermissionGranted(Manifest.permission.CAMERA)) {
            needed.add(Manifest.permission.CAMERA)
        }
        if (!isPermissionGranted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !isPermissionGranted(Manifest.permission.POST_NOTIFICATIONS)) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return needed
    }

    fun showRationale(item: SwiftPermissionItem) {
        _pendingRationale.value = item
    }

    fun clearRationale() {
        _pendingRationale.value = null
    }

    /**
     * Opens official Android App Details Settings screen where the user can manage all permissions.
     */
    fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    /**
     * Opens official Android Overlay Settings screen with direct package URI and fallback.
     */
    fun openOverlaySettings() {
        try {
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            val fallback = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(fallback)
        }
    }

    /**
     * Opens official Android All Files Access Settings for Android 11+ (API 30+)
     */
    fun openAllFilesAccessSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (e: Exception) {
                try {
                    val fallback = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(fallback)
                } catch (e2: Exception) {
                    openAppSettings()
                }
            }
        } else {
            openAppSettings()
        }
    }
}
