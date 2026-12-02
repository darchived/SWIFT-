package com.example.system

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.BuildConfig
import com.example.data.tools.SwiftAiToolBridge
import java.util.Locale

data class SwiftDeviceCapabilitySnapshot(
    val micGranted: Boolean,
    val cameraGranted: Boolean,
    val locationGranted: Boolean,
    val bluetoothGranted: Boolean,
    val postNotificationsGranted: Boolean,
    val overlayGranted: Boolean,
    val allFilesGranted: Boolean,
    val accessibilityEnabled: Boolean,
    val notificationListenerEnabled: Boolean,
    val isScreenRecording: Boolean,
    val isAudioRecording: Boolean,
    val pairedPcName: String?,
    val apiLevel: Int,
    val deviceModel: String
)

/**
 * Live Android Device Capability Inspector & Direct Hardware/OS Helpers
 * (Battery, Device Info, Location, Clipboard).
 */
object SwiftDeviceCapabilities {

    fun inspect(context: Context): SwiftDeviceCapabilitySnapshot {
        val mic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val cam = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val loc = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
        val overlay = Settings.canDrawOverlays(context)
        val allFiles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try { Environment.isExternalStorageManager() } catch (_: Throwable) { false }
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
        val a11y = SwiftAccessibilityService.isEnabled(context)
        val notifListener = SwiftNotificationListenerService.isEnabled(context)
        val screenRec = SwiftScreenCaptureService.captureStatus.value.isRecording
        val audioRec = SwiftAudioRecorderManager.state.value.isRecording
        val bt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED
        }
        val pairedPc = runCatching {
            SwiftConnectManager.getInstance(context).devices.value.firstOrNull { it.isOnline }?.deviceName
                ?: SwiftConnectManager.getInstance(context).devices.value.firstOrNull()?.deviceName
        }.getOrNull()

        return SwiftDeviceCapabilitySnapshot(
            micGranted = mic,
            cameraGranted = cam,
            locationGranted = loc,
            bluetoothGranted = bt,
            postNotificationsGranted = notif,
            overlayGranted = overlay,
            allFilesGranted = allFiles,
            accessibilityEnabled = a11y,
            notificationListenerEnabled = notifListener,
            isScreenRecording = screenRec,
            isAudioRecording = audioRec,
            pairedPcName = pairedPc,
            apiLevel = Build.VERSION.SDK_INT,
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        )
    }

    fun buildAiCapabilityContextBlock(context: Context): String {
        val s = inspect(context)
        val toolNames = SwiftAiToolBridge.allToolSpecs().joinToString(", ") { it.name }
        val clipHistCount = SwiftClipboardLocationAndMacroStore.getClipboardHistory(context, 50).size
        val locHistCount = SwiftClipboardLocationAndMacroStore.getLocationHistory(context, 50).size
        val macroCount = SwiftClipboardLocationAndMacroStore.listMacros(context).size
        return buildString {
            appendLine("LIVE ANDROID DEVICE STATUS — SWIFT v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE}) on ${s.deviceModel} (Android API ${s.apiLevel}):")
            appendLine("- Registered Callable Device Tools (${SwiftAiToolBridge.allToolSpecs().size}): $toolNames.")
            appendLine("- Mic: ${if (s.micGranted) "GRANTED" else "NEEDS_PERMISSION"}, Camera: ${if (s.cameraGranted) "GRANTED" else "NEEDS_PERMISSION"}, Location/Wi-Fi Scan: ${if (s.locationGranted) "GRANTED" else "NEEDS_PERMISSION"}, Bluetooth Scan: ${if (s.bluetoothGranted) "GRANTED" else "NEEDS_PERMISSION"}, Overlay: ${if (s.overlayGranted) "GRANTED" else "NEEDS_PERMISSION"}, AllFiles: ${if (s.allFilesGranted) "GRANTED" else "SAF/MEDIASTORE_ONLY"}.")
            appendLine("- Accessibility UI Automation Service: ${if (s.accessibilityEnabled) "ENABLED (tap/scroll/type/click/uninstall/API30 screenshot ready)" else "DISABLED (user must enable in Accessibility Settings)"}.")
            appendLine("- Notification Listener & MediaSession Access: ${if (s.notificationListenerEnabled) "ENABLED" else "DISABLED (user must enable Notification Access in Settings)"}.")
            appendLine("- Histories & Automation: Clipboard History ($clipHistCount item(s)), Location History ($locHistCount fix(es)), Saved Macros ($macroCount).")
            appendLine("- Screen Recording Active: ${s.isScreenRecording}, Audio Recording Active: ${s.isAudioRecording}, Paired Device: ${s.pairedPcName ?: "None"}.")
        }.trim()
    }

    fun getBatteryReport(context: Context): String {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val pctFromBm = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
        val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pctFromIntent = if (level >= 0 && scale > 0) (level * 100) / scale else null
        val pct = pctFromBm ?: pctFromIntent ?: 0
        val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val chargeSource = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            else -> "Battery"
        }
        val isCharging = bm?.isCharging ?: (plugged != 0)
        val tempTenths = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val tempStr = if (tempTenths > 0) String.format(Locale.US, ", %.1f°C", tempTenths / 10.0f) else ""
        return "Battery is at $pct% (${if (isCharging) "Charging via $chargeSource" else "Discharging"}$tempStr)."
    }

    fun getDeviceInformationReport(context: Context): String {
        val snap = inspect(context)
        val stat = StatFs(Environment.getDataDirectory().path)
        val freeBytes = stat.blockSizeLong * stat.availableBlocksLong
        val totalBytes = stat.blockSizeLong * stat.blockCountLong
        val freeGb = String.format(Locale.US, "%.2f", freeBytes.toDouble() / (1024 * 1024 * 1024))
        val totalGb = String.format(Locale.US, "%.2f", totalBytes.toDouble() / (1024 * 1024 * 1024))
        val appCount = AppIntegrationManager.getAllInstalledLaunchableApps(context).size
        return "Device: ${snap.deviceModel} (Android ${Build.VERSION.RELEASE}, SDK ${snap.apiLevel}) | " +
            "${getBatteryReport(context)} | Storage: $freeGb GB free / $totalGb GB total | " +
            "Launchable apps visible: $appCount | Accessibility: ${if (snap.accessibilityEnabled) "On" else "Off"} | " +
            "Notification Access: ${if (snap.notificationListenerEnabled) "On" else "Off"}."
    }

    fun getLocationReport(context: Context): Pair<Boolean, String> {
        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) {
            return false to "Location permission (ACCESS_FINE_LOCATION) is not granted yet."
        }
        return try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                ?: return false to "Location service unavailable on this device."
            val providers = listOfNotNull(
                if (hasFine && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER else null,
                if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) LocationManager.NETWORK_PROVIDER else null,
                LocationManager.PASSIVE_PROVIDER
            )
            var best: Location? = null
            for (provider in providers) {
                val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
                if (loc != null && (best == null || loc.accuracy < best.accuracy)) {
                    best = loc
                }
            }
            if (best == null) {
                return false to "Location permission is granted, but no GPS/network fix is cached yet. Ensure device Location is enabled and try again."
            }
            val geoLabel = runCatching {
                @Suppress("DEPRECATION")
                val addresses = Geocoder(context, Locale.getDefault()).getFromLocation(best.latitude, best.longitude, 1)
                addresses?.firstOrNull()?.let { a ->
                    listOfNotNull(a.locality, a.adminArea, a.countryName).joinToString(", ")
                }.orEmpty()
            }.getOrDefault("")
            SwiftClipboardLocationAndMacroStore.recordLocation(
                context = context,
                latitude = best.latitude,
                longitude = best.longitude,
                accuracyMeters = best.accuracy,
                label = geoLabel
            )
            val coords = String.format(Locale.US, "%.5f, %.5f (±%.0fm)", best.latitude, best.longitude, best.accuracy)
            val msg = if (geoLabel.isNotBlank()) {
                "Current location: $geoLabel ($coords)."
            } else {
                "Current coordinates: $coords."
            }
            true to msg
        } catch (e: SecurityException) {
            false to "Location permission required: ${e.message}"
        } catch (e: Exception) {
            false to "Unable to retrieve location: ${e.message}"
        }
    }

    fun readClipboardText(context: Context): Pair<Boolean, String> {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return false to "Clipboard service unavailable."
            val clip = cm.primaryClip
            if (clip == null || clip.itemCount == 0) {
                false to "Clipboard is empty (note: Android 10+ blocks background apps from reading the clipboard unless SWIFT is in focus)."
            } else {
                val itemText = clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
                if (itemText.isBlank()) {
                    false to "Clipboard contains no readable text."
                } else {
                    SwiftClipboardLocationAndMacroStore.recordClipboardText(context, itemText, "Clipboard Read")
                    true to "Clipboard text: \"$itemText\""
                }
            }
        } catch (e: Exception) {
            false to "Clipboard read blocked by OS: ${e.message}"
        }
    }

    fun writeClipboardText(context: Context, text: String): Pair<Boolean, String> {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return false to "Clipboard service unavailable."
            cm.setPrimaryClip(ClipData.newPlainText("SWIFT", text))
            SwiftClipboardLocationAndMacroStore.recordClipboardText(context, text, "SWIFT Copy")
            true to "Copied to Android clipboard: \"${text.take(80)}${if (text.length > 80) "…" else ""}\""
        } catch (e: Exception) {
            false to "Failed writing clipboard: ${e.message}"
        }
    }
}
