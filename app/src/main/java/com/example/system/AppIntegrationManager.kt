package com.example.system

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast

/**
 * Intelligent App Integration & Task Execution Engine
 * Selects the optimal external application (CapCut, DaVinci, Code Editor, Camera)
 * and dispatches intents and automation workflows.
 */
object AppIntegrationManager {

    // Known video editing packages
    const val PKG_CAPCUT_GLOBAL = "com.lemon.lvoverseas"
    const val PKG_CAPCUT_CN = "com.lemon.kdp"
    const val PKG_KINEMASTER = "com.nexstreaming.app.kinemasterfree"
    const val PKG_PREMIERE_RUSH = "com.adobe.premiererush.videoeditor"
    const val PKG_VN_EDITOR = "com.frontrow.vlog"

    // Coding packages
    const val PKG_CODE_ON_THE_GO = "org.codeonthego.android"
    const val PKG_ACODE = "com.foxdebug.acode"
    const val PKG_TERMUX = "com.termux"

    data class AppTarget(
        val name: String,
        val packageName: String,
        val category: String,
        val isInstalled: Boolean
    )

    fun isPackageInstalled(context: Context, packageName: String): Boolean {
        return try {
            context.packageManager.getPackageInfo(packageName, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun getInstalledVideoEditors(context: Context): List<AppTarget> {
        val candidates = listOf(
            AppTarget("CapCut Global", PKG_CAPCUT_GLOBAL, "Video Editing", isPackageInstalled(context, PKG_CAPCUT_GLOBAL)),
            AppTarget("CapCut", PKG_CAPCUT_CN, "Video Editing", isPackageInstalled(context, PKG_CAPCUT_CN)),
            AppTarget("VN Editor", PKG_VN_EDITOR, "Video Editing", isPackageInstalled(context, PKG_VN_EDITOR)),
            AppTarget("KineMaster", PKG_KINEMASTER, "Video Editing", isPackageInstalled(context, PKG_KINEMASTER)),
            AppTarget("Premiere Rush", PKG_PREMIERE_RUSH, "Video Editing", isPackageInstalled(context, PKG_PREMIERE_RUSH))
        )
        return candidates
    }

    /**
     * Intelligently launches CapCut (or best available editor) with an optional video file to edit.
     */
    fun launchVideoEditor(context: Context, videoUri: Uri? = null): String {
        val pm = context.packageManager

        // Prefer CapCut
        val targetPackage = when {
            isPackageInstalled(context, PKG_CAPCUT_GLOBAL) -> PKG_CAPCUT_GLOBAL
            isPackageInstalled(context, PKG_CAPCUT_CN) -> PKG_CAPCUT_CN
            isPackageInstalled(context, PKG_VN_EDITOR) -> PKG_VN_EDITOR
            isPackageInstalled(context, PKG_KINEMASTER) -> PKG_KINEMASTER
            else -> null
        }

        return if (targetPackage != null) {
            val intent = if (videoUri != null) {
                Intent(Intent.ACTION_SEND).apply {
                    type = "video/*"
                    putExtra(Intent.EXTRA_STREAM, videoUri)
                    setPackage(targetPackage)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } else {
                pm.getLaunchIntentForPackage(targetPackage)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }

            if (intent != null) {
                try {
                    context.startActivity(intent)
                    "Launched $targetPackage successfully"
                } catch (e: Exception) {
                    "Failed to launch editor: ${e.message}"
                }
            } else {
                "Unable to create launch intent for $targetPackage"
            }
        } else {
            // Open Play Store or Gallery if no editor is installed
            val storeIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$PKG_CAPCUT_GLOBAL")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(storeIntent)
                "CapCut is not installed. Opening Google Play Store to install CapCut."
            } catch (e: Exception) {
                // Browser fallback
                val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$PKG_CAPCUT_GLOBAL")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(webIntent)
                "CapCut is not installed. Opening download link in browser."
            }
        }
    }

    /**
     * Launches the phone's default Camera app.
     */
    fun launchCamera(context: Context): Boolean {
        return try {
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Opens the device system settings directly to Accessibility to enable SWIFT.
     */
    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    /**
     * Opens Overlay / Draw Over Other Apps permission setting with direct package URI and fallback.
     */
    fun openOverlaySettings(context: Context) {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            ).apply {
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
     * Checks whether full All Files Access (MANAGE_EXTERNAL_STORAGE on API 30+, or WRITE_EXTERNAL_STORAGE on API <= 29) is granted.
     */
    fun hasAllFilesAccess(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.os.Environment.isExternalStorageManager()
            } else {
                androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Opens official Android All Files Access settings screen for SWIFT so user can toggle it on.
     */
    fun openAllFilesAccessSettings(context: Context) {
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
        val appSettings = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(appSettings)
    }

    /**
     * Opens Android Downloads / Files viewer safely without requiring restricted All Files Access.
     */
    fun openFilesViewer(context: Context) {
        try {
            val intent = Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            val appSettings = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(appSettings)
        }
    }

    /**
     * Navigates to the phone's Home screen using the standard Android Intent.
     */
    fun performHome(context: Context): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Opens Ignore Battery Optimization settings so SWIFT is never killed in the background.
     */
    fun openBatteryOptimizationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    data class AppLaunchResult(
        val success: Boolean,
        val appName: String,
        val message: String
    )

    data class LaunchableApp(
        val name: String,
        val packageName: String
    )

    /**
     * Dynamically queries all launchable applications installed on the Android device.
     */
    fun getAllInstalledLaunchableApps(context: Context): List<LaunchableApp> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveList = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }

        return resolveList.mapNotNull { resolveInfo ->
            val label = resolveInfo.loadLabel(pm)?.toString()
            val pkg = resolveInfo.activityInfo?.packageName
            if (!label.isNullOrBlank() && !pkg.isNullOrBlank()) {
                LaunchableApp(name = label, packageName = pkg)
            } else null
        }.sortedBy { it.name.lowercase() }
    }

    /**
     * UNIVERSAL APPLICATION LAUNCHER & DEVICE CONTROLLER:
     * Resolves and launches ANY installed Android application requested by user (Roblox, CapCut, Chrome, Notes, SWIFT, etc.)
     * Includes fuzzy typo correction ("row blocks" -> Roblox, "youtub" -> YouTube, "opn roblox" -> Roblox)
     * and hardware device controls (Flashlight, Wallpaper settings, Downloads).
     */
    fun launchAppByName(context: Context, appQuery: String): AppLaunchResult {
        var cleanQuery = appQuery.trim()
            .replace(Regex("^(swift|swifty|hey swift|hey swifty)[,\\s]+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^(open|launch|start|run|bring up|can you open|please open|op3n|take me to)\\s+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+(app|application|please|now)$", RegexOption.IGNORE_CASE), "")
            .trim(' ', '.', '!', '?')

        if (cleanQuery.isBlank()) {
            return AppLaunchResult(false, "", "No application or target specified.")
        }

        var lowerQuery = com.example.data.ai.SwiftSemanticDictionary.normalizeAppQuery(cleanQuery)

        // 1. Device Controls & System Targets
        if (lowerQuery.contains("flashlight") || lowerQuery.contains("torch")) {
            val turnOff = lowerQuery.contains("off") || lowerQuery.contains("disable")
            val msg = toggleFlashlight(context, !turnOff)
            return AppLaunchResult(true, "Flashlight", msg)
        }

        if (lowerQuery.contains("wallpaper")) {
            return try {
                val intent = Intent(Intent.ACTION_SET_WALLPAPER).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                AppLaunchResult(true, "Wallpaper", "Opening Wallpaper settings.")
            } catch (e: Exception) {
                try {
                    val intent = Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    context.startActivity(intent)
                    AppLaunchResult(true, "Settings", "Opened Settings for Wallpaper.")
                } catch (e2: Exception) {
                    AppLaunchResult(false, "Wallpaper", "Could not open wallpaper settings: ${e2.message}")
                }
            }
        }

        if (lowerQuery.contains("download")) {
            return try {
                val intent = Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                AppLaunchResult(true, "Downloads", "Opening Downloads folder.")
            } catch (e: Exception) {
                AppLaunchResult(false, "Downloads", "Failed to open Downloads: ${e.message}")
            }
        }

        if (lowerQuery == "swift" || lowerQuery == "swift assistant" || lowerQuery == "this app" || lowerQuery == "yourself") {
            return try {
                val intent = Intent(context, com.example.MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                }
                context.startActivity(intent)
                AppLaunchResult(true, "SWIFT", "Bringing SWIFT to the foreground.")
            } catch (e: Exception) {
                AppLaunchResult(false, "SWIFT", "Could not bring SWIFT to foreground: ${e.message}")
            }
        }

        if (lowerQuery == "settings" || lowerQuery == "system settings") {
            return try {
                val intent = Intent(Settings.ACTION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                AppLaunchResult(true, "Settings", "Opening Android Settings.")
            } catch (e: Exception) {
                AppLaunchResult(false, "Settings", "Failed to open Settings: ${e.message}")
            }
        }

        if (lowerQuery == "camera") {
            val opened = launchCamera(context)
            return if (opened) {
                AppLaunchResult(true, "Camera", "Opening camera.")
            } else {
                AppLaunchResult(false, "Camera", "Camera could not be launched.")
            }
        }

        // 2. Dynamic Installed Application Resolution via PackageManager + Fuzzy Matching
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveList = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }

        // Check exact match on app label
        var match = resolveList.firstOrNull {
            it.loadLabel(pm).toString().trim().equals(cleanQuery, ignoreCase = true) ||
            it.loadLabel(pm).toString().trim().equals(lowerQuery, ignoreCase = true)
        }

        // Check contains / words match on app label
        if (match == null) {
            match = resolveList.firstOrNull {
                it.loadLabel(pm).toString().lowercase().contains(lowerQuery)
            }
        }

        // Check package name match
        if (match == null) {
            match = resolveList.firstOrNull {
                it.activityInfo.packageName.lowercase().contains(lowerQuery)
            }
        }

        // High-confidence fuzzy match across installed launchable apps
        if (match == null) {
            val candidates = resolveList.map {
                com.example.data.ai.FuzzyCandidate(
                    displayName = it.loadLabel(pm).toString().trim(),
                    identifier = it.activityInfo.packageName,
                    resourceType = "installed_app",
                    score = 0.0
                )
            }
            val fuzzy = com.example.data.ai.SwiftSemanticDictionary.fuzzyMatch(lowerQuery, candidates)
            if (fuzzy.confidence == com.example.data.ai.FuzzyMatchConfidence.HIGH && fuzzy.bestMatch != null) {
                val pkgTarget = fuzzy.bestMatch.identifier
                match = resolveList.firstOrNull { it.activityInfo.packageName == pkgTarget }
            }
        }

        // Common category fallbacks (e.g. "notes", "browser")
        if (match == null && lowerQuery.contains("note")) {
            match = resolveList.firstOrNull {
                val pkg = it.activityInfo.packageName.lowercase()
                val lbl = it.loadLabel(pm).toString().lowercase()
                pkg.contains("note") || pkg.contains("keep") || lbl.contains("note") || lbl.contains("memo")
            }
        }
        if (match == null && (lowerQuery == "browser" || lowerQuery == "web")) {
            match = resolveList.firstOrNull {
                val pkg = it.activityInfo.packageName.lowercase()
                pkg.contains("chrome") || pkg.contains("browser") || pkg.contains("brave")
            }
        }

        // 3. Launch if found
        if (match != null) {
            val pkg = match.activityInfo.packageName
            val label = match.loadLabel(pm).toString()
            val launchIntent = pm.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launchIntent != null) {
                return try {
                    context.startActivity(launchIntent)
                    AppLaunchResult(true, label, "Opening $label.")
                } catch (e: Exception) {
                    AppLaunchResult(false, label, "Failed to launch $label: ${e.message}")
                }
            }
        }

        // 4. Honest reporting if app not installed (Never defaults to CapCut!)
        return AppLaunchResult(
            false,
            cleanQuery,
            "$cleanQuery is not installed on this device."
        )
    }

    /**
     * Controls hardware flashlight via Android CameraManager
     */
    fun toggleFlashlight(context: Context, turnOn: Boolean): String {
        return try {
            val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? android.hardware.camera2.CameraManager
            val cameraId = cameraManager?.cameraIdList?.firstOrNull()
            if (cameraId != null) {
                cameraManager.setTorchMode(cameraId, turnOn)
                if (turnOn) "Flashlight turned on." else "Flashlight turned off."
            } else {
                "Flashlight hardware not available on this device."
            }
        } catch (e: Exception) {
            "Flashlight control failed: ${e.message}"
        }
    }

    data class ActionResult(
        val success: Boolean,
        val message: String,
        val requiresMediaProjectionConsent: Boolean = false
    )

    fun returnToSwiftApp(context: Context): Boolean {
        return try {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            if (launchIntent != null) {
                context.startActivity(launchIntent)
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun openSystemSettingsPage(context: Context, settingName: String): ActionResult {
        val clean = settingName.lowercase().trim()
        val intent = when {
            clean.contains("wifi") || clean.contains("wi-fi") -> Intent(Settings.ACTION_WIFI_SETTINGS)
            clean.contains("bluetooth") || clean.contains("bt") -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            clean.contains("display") || clean.contains("brightness") || clean.contains("screen") -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            clean.contains("sound") || clean.contains("volume") || clean.contains("audio") -> Intent(Settings.ACTION_SOUND_SETTINGS)
            clean.contains("location") || clean.contains("gps") -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            clean.contains("battery") || clean.contains("power") -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            clean.contains("notification listener") || clean.contains("notification access") -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            clean.contains("notification") -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
            clean.contains("accessibility") -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            clean.contains("overlay") || clean.contains("draw over") -> Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            clean.contains("all files") || clean.contains("storage") -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
                } else {
                    Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
                }
            }
            clean.contains("app") || clean.contains("details") -> Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            )
            clean.contains("security") || clean.contains("privacy") -> Intent(Settings.ACTION_SECURITY_SETTINGS)
            clean.contains("date") || clean.contains("time") -> Intent(Settings.ACTION_DATE_SETTINGS)
            else -> Intent(Settings.ACTION_SETTINGS)
        }.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

        return try {
            context.startActivity(intent)
            ActionResult(true, "Opened ${settingName.ifBlank { "Android System" }} settings.")
        } catch (e: Exception) {
            try {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                ActionResult(true, "Opened general Android settings.")
            } catch (_: Exception) {
                ActionResult(false, "Unable to open settings: ${e.message}")
            }
        }
    }

    fun startScreenRecording(context: Context): ActionResult {
        if (SwiftScreenCaptureService.captureStatus.value.isRecording) {
            return ActionResult(
                success = true,
                message = "Screen recording is already running (${SwiftScreenCaptureService.captureStatus.value.statusMessage})."
            )
        }
        return ActionResult(
            success = false,
            message = "Android requires MediaProjection screen capture consent before starting screen recording.",
            requiresMediaProjectionConsent = true
        )
    }

    fun stopScreenRecording(context: Context): ActionResult {
        val stopped = SwiftScreenCaptureService.stopScreenRecording(context)
        return if (stopped) {
            val savedPath = SwiftScreenCaptureService.captureStatus.value.lastSavedRecordingPath
            ActionResult(
                success = true,
                message = if (savedPath != null) "Screen recording stopped and saved to Movies/SWIFT Recordings ($savedPath)."
                else "Stopping screen recording and saving MP4 to Movies/SWIFT Recordings."
            )
        } else {
            ActionResult(
                success = false,
                message = "No active SWIFT screen recording is running."
            )
        }
    }
}
