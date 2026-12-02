package com.example.system

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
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
        const val ID_ACCESSIBILITY = "accessibility"
        const val ID_NOTIFICATION_LISTENER = "notification_listener"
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
        val a11yGranted = SwiftAccessibilityService.isEnabled(context)
        val notifListenerGranted = SwiftNotificationListenerService.isEnabled(context)
        val list = mutableListOf(
            SwiftPermissionItem(
                id = ID_MICROPHONE,
                name = "Microphone",
                category = "Microphone",
                manifestPermission = Manifest.permission.RECORD_AUDIO,
                description = "Required for voice commands, wake-word spotting, and speech recognition.",
                whyNeeded = "SWIFT listens for your spoken instructions (\"Swift\" or \"Swifty\") and converts speech to text. Never records without your knowledge.",
                swiftModule = "Voice Assistant & Audio Recorder",
                isOptional = false,
                isGranted = isPermissionGranted(Manifest.permission.RECORD_AUDIO),
                statusText = if (isPermissionGranted(Manifest.permission.RECORD_AUDIO)) "Allowed only while in use" else "Not allowed"
            ),
            SwiftPermissionItem(
                id = ID_CAMERA,
                name = "Camera",
                category = "Camera",
                manifestPermission = Manifest.permission.CAMERA,
                description = "Used when capturing photos for visual AI analysis, flashlight torch control, and troubleshooting.",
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
                whyNeeded = "Enables SWIFT to provide local forecasts, coordinates, and geographic context when you ask location-specific questions.",
                swiftModule = "Location Assistant",
                isOptional = true,
                isGranted = isPermissionGranted(Manifest.permission.ACCESS_FINE_LOCATION) || isPermissionGranted(Manifest.permission.ACCESS_COARSE_LOCATION),
                statusText = if (isPermissionGranted(Manifest.permission.ACCESS_FINE_LOCATION)) "Allowed (Precise)" else if (isPermissionGranted(Manifest.permission.ACCESS_COARSE_LOCATION)) "Allowed (Approximate)" else "Not allowed"
            ),
            SwiftPermissionItem(
                id = ID_PHOTOS_VIDEOS,
                name = "Photos and videos",
                category = "Photos and videos",
                manifestPermission = null,
                description = "Used to pick media for AI editing, avatars, floating icons, and wallpapers.",
                whyNeeded = "SWIFT uses Android's zero-permission Photo Picker so no broad media library permission is required.",
                swiftModule = "AI Editor, Avatar & Wallpaper",
                isOptional = true,
                isGranted = true,
                statusText = "Managed via Photo Picker"
            ),
            SwiftPermissionItem(
                id = ID_FILES_DOCS,
                name = "All Files & Documents Access",
                category = "Files and media",
                manifestPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Manifest.permission.MANAGE_EXTERNAL_STORAGE
                } else {
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                },
                isSpecialSetting = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R,
                description = "Allows SWIFT to read, organize, and manage files, downloads, and documents across device folders.",
                whyNeeded = "Required by Universal File Explorer and direct document workflows on Android 11+ (All files access toggle).",
                swiftModule = "Universal File Explorer",
                isOptional = true,
                isGranted = hasAllFilesAccess(),
                statusText = if (hasAllFilesAccess()) "Allowed (All files access)" else "Not allowed"
            ),
            SwiftPermissionItem(
                id = ID_NOTIFICATIONS,
                name = "Notifications",
                category = "Notifications",
                manifestPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.POST_NOTIFICATIONS else null,
                description = "Used for reminders, task alerts, screen recording status, and background assistant status.",
                whyNeeded = "Shows a persistent notification when the floating assistant or screen capture service is active, and alerts you for reminders.",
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
                name = "Nearby devices (Bluetooth & Wi-Fi)",
                category = "Nearby devices",
                manifestPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Manifest.permission.BLUETOOTH_CONNECT else null,
                description = "Used to scan nearby Bluetooth & Wi-Fi devices and connect audio or IoT accessories.",
                whyNeeded = "Allows SWIFT to scan nearby Bluetooth LE/Classic devices, Wi-Fi networks, and route audio.",
                swiftModule = "Bluetooth & Wi-Fi Scanner",
                isOptional = true,
                isGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    isPermissionGranted(Manifest.permission.BLUETOOTH_CONNECT) &&
                        isPermissionGranted(Manifest.permission.BLUETOOTH_SCAN)
                } else true,
                statusText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (isPermissionGranted(Manifest.permission.BLUETOOTH_CONNECT) &&
                        isPermissionGranted(Manifest.permission.BLUETOOTH_SCAN)
                    ) "Allowed (Connect & Scan)" else "Not allowed"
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
            ),
            SwiftPermissionItem(
                id = ID_ACCESSIBILITY,
                name = "Accessibility UI Control",
                category = "Special permissions",
                manifestPermission = null,
                isSpecialSetting = true,
                description = "Authorizes SWIFT to tap buttons, scroll pages, type text, press Home/Back, and take instant screenshots (Android 11+).",
                whyNeeded = "Android requires explicit Accessibility Service enablement for hands-free UI gestures and direct screenshots without extra popups.",
                swiftModule = "Hands-Free UI Interaction",
                isOptional = true,
                isGranted = a11yGranted,
                statusText = if (a11yGranted) "Enabled in Accessibility Settings" else "Off (Tap to enable)"
            ),
            SwiftPermissionItem(
                id = ID_NOTIFICATION_LISTENER,
                name = "Notification & Media Session Access",
                category = "Special permissions",
                manifestPermission = null,
                isSpecialSetting = true,
                description = "Lets SWIFT read active phone notifications, dismiss alerts when asked, and inspect playing track metadata.",
                whyNeeded = "Required by Android to read incoming notifications and read/control active Spotify or YouTube MediaSessions.",
                swiftModule = "Notification & Media Controller",
                isOptional = true,
                isGranted = notifListenerGranted,
                statusText = if (notifListenerGranted) "Enabled in Notification Access" else "Off (Tap to enable)"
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
    fun hasAllFilesAccess(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Environment.isExternalStorageManager()
            } else {
                isPermissionGranted(Manifest.permission.READ_EXTERNAL_STORAGE) &&
                    isPermissionGranted(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        } catch (_: Throwable) {
            false
        }
    }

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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (!isPermissionGranted(Manifest.permission.BLUETOOTH_CONNECT)) {
                needed.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (!isPermissionGranted(Manifest.permission.BLUETOOTH_SCAN)) {
                needed.add(Manifest.permission.BLUETOOTH_SCAN)
            }
        }
        return needed
    }

    fun getNearbyScanPermissions(): List<String> {
        val list = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list.add(Manifest.permission.BLUETOOTH_CONNECT)
            list.add(Manifest.permission.BLUETOOTH_SCAN)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }
        return list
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
     * Opens official Android All Files Access settings screen for SWIFT so the user can toggle the switch ON.
     */
    fun openAllFilesAccessSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                return
            } catch (_: Exception) {
            }
            try {
                val fallback = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallback)
                return
            } catch (_: Exception) {
            }
        }
        openAppSettings()
    }

    /**
     * Opens official Android Downloads / Files viewer.
     */
    fun openFilesViewer() {
        try {
            val intent = Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            openAppSettings()
        }
    }

    fun openAccessibilitySettings() {
        if (!SwiftAccessibilityService.openAccessibilitySettings(context)) {
            openAppSettings()
        }
    }

    fun openNotificationListenerSettings() {
        if (!SwiftNotificationListenerService.openNotificationListenerSettings(context)) {
            openAppSettings()
        }
    }
}
