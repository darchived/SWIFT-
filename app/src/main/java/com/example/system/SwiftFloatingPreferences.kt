package com.example.system

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Data model for all Floating Assistant customizable attributes.
 */
data class FloatingCustomizationSettings(
    // 1. Bubble Image & Icon
    val iconMode: String = "GLYPH", // "GLYPH", "LOGO", "CUSTOM_IMAGE"
    val useCustomImage: Boolean = false,
    val customImageUri: String? = null,
    val customIconName: String = "SW", // "SW", "⚡", "🎙️", "⭐", "🤖", "🔥", "◈", "✦", "AI"
    val bubbleShape: String = "CIRCLE", // "CIRCLE", "ROUNDED_SQUARE", "SQUIRCLE", "SQUARE"
    val bubbleCornerRadiusDp: Int = 30,
    val imageSizeDp: Int = 60, // 40..100
    val imageOpacity: Float = 1.0f, // 0.1..1.0
    val imageScale: Float = 1.0f, // 0.5..2.0

    // 2. Bubble Background & Outline
    val bubbleBgColor: String = "#0F1115",
    val bubbleBgOpacity: Float = 1.0f,
    val useGradient: Boolean = false,
    val gradientStartColor: String = "#0F1115",
    val gradientEndColor: String = "#1E2430",
    val gradientDirection: String = "VERTICAL", // "VERTICAL", "HORIZONTAL", "DIAGONAL"
    val outlineEnabled: Boolean = true,
    val outlineColor: String = "#38BDF8",
    val outlineThicknessDp: Int = 2, // 1..8
    val outlineOpacity: Float = 1.0f,
    val outlineDashed: Boolean = false,

    // 3. State Colors
    val idleOutlineColor: String = "#38BDF8",
    val wakeDetectedOutlineColor: String = "#F59E0B",
    val listeningOutlineColor: String = "#22C55E",
    val processingOutlineColor: String = "#A855F7",
    val speakingOutlineColor: String = "#3B82F6",
    val errorOutlineColor: String = "#EF4444",

    // 4. Floating HUD / Panel
    val panelBgColor: String = "#0D0F14",
    val panelBgOpacity: Float = 0.94f,
    val panelCornerRadiusDp: Int = 24,
    val panelOutlineEnabled: Boolean = true,
    val panelOutlineColor: String = "#263238",
    val panelOutlineThicknessDp: Int = 1,
    val panelWidthPercent: Float = 0.92f, // 0.75..0.98
    val panelShadowElevationDp: Int = 24,
    val glowEnabled: Boolean = false,
    val glowColor: String = "#38BDF8",

    // 5. Buttons & Controls
    val micButtonColor: String = "#38BDF8",
    val sendButtonColor: String = "#22C55E",
    val buttonCornerRadiusDp: Int = 12,
    val textColor: String = "#FFFFFF",
    val fontScale: Float = 1.0f,
    val dragSensitivity: Float = 1.0f,
    val animationSpeed: String = "NORMAL", // "SLOW", "NORMAL", "FAST"
    val presetName: String = "Original SWIFT"
)

/**
 * Persistence manager and live broadcaster for Floating Assistant Studio settings.
 */
object SwiftFloatingPreferences {

    private const val TAG = "SwiftFloatingPrefs"
    private const val PREFS_NAME = "swift_floating_assistant_prefs"
    private const val KEY_SETTINGS_JSON = "customization_settings_json"

    private const val CUSTOM_ICON_DIR = "floating_icons"
    private const val CUSTOM_ICON_FILE = "custom_floating_icon.png"

    val FLOATING_ICON_OPTIONS = listOf("SW", "⚡", "🎙️", "⭐", "🤖", "🔥", "◈", "✦", "AI")

    private val _settingsFlow = MutableStateFlow(FloatingCustomizationSettings())
    val settingsFlow: StateFlow<FloatingCustomizationSettings> = _settingsFlow.asStateFlow()

    private var isInitialized = false

    fun init(context: Context) {
        if (isInitialized) return
        val loaded = loadSettings(context)
        _settingsFlow.value = loaded
        isInitialized = true
    }

    fun getCustomIconFile(context: Context): File {
        val dir = File(context.applicationContext.filesDir, CUSTOM_ICON_DIR)
        if (!dir.exists()) dir.mkdirs()
        return File(dir, CUSTOM_ICON_FILE)
    }

    fun loadCustomFloatingIconBitmap(context: Context, customPath: String? = null): Bitmap? {
        return try {
            val file = if (!customPath.isNullOrBlank()) File(customPath) else getCustomIconFile(context)
            if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
        } catch (_: Exception) {
            null
        }
    }

    fun decodeFloatingIconBitmapFromUri(context: Context, uri: Uri): Bitmap? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val raw = BitmapFactory.decodeStream(stream) ?: return null
                val size = minOf(raw.width, raw.height).coerceAtLeast(1)
                val xOffset = ((raw.width - size) / 2).coerceAtLeast(0)
                val yOffset = ((raw.height - size) / 2).coerceAtLeast(0)
                val square = Bitmap.createBitmap(raw, xOffset, yOffset, size, size)
                Bitmap.createScaledBitmap(square, 256, 256, true)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed decoding floating icon URI: ${e.message}")
            null
        }
    }

    fun saveCustomFloatingIconBitmap(context: Context, bitmap: Bitmap): Pair<String, String?>? {
        return try {
            val scaled = if (bitmap.width != 256 || bitmap.height != 256) {
                Bitmap.createScaledBitmap(bitmap, 256, 256, true)
            } else bitmap
            val outFile = getCustomIconFile(context)
            outFile.outputStream().use { fos ->
                scaled.compress(Bitmap.CompressFormat.PNG, 95, fos)
            }
            val thumbB64 = encodeIconBase64(scaled)
            outFile.absolutePath to thumbB64
        } catch (e: Exception) {
            Log.e(TAG, "Failed saving custom floating icon: ${e.message}", e)
            null
        }
    }

    fun encodeIconBase64(bitmap: Bitmap): String? {
        return try {
            val thumb = Bitmap.createScaledBitmap(bitmap, 128, 128, true)
            val baos = ByteArrayOutputStream()
            thumb.compress(Bitmap.CompressFormat.PNG, 90, baos)
            val bytes = baos.toByteArray()
            if (bytes.size > 160_000) null else Base64.encodeToString(bytes, Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    fun restoreCustomIconFromBase64IfMissing(context: Context, base64: String?): String? {
        if (base64.isNullOrBlank()) return null
        return try {
            val outFile = getCustomIconFile(context)
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            if (bytes.isNotEmpty()) {
                outFile.writeBytes(bytes)
                outFile.absolutePath
            } else null
        } catch (_: Exception) {
            null
        }
    }

    fun loadSettings(context: Context): FloatingCustomizationSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(KEY_SETTINGS_JSON, null)
        if (jsonStr.isNullOrBlank()) {
            return FloatingCustomizationSettings()
        }
        return fromJsonString(jsonStr)
    }

    fun fromJsonString(jsonStr: String): FloatingCustomizationSettings {
        return try {
            val json = JSONObject(jsonStr)
            val useCustom = json.optBoolean("useCustomImage", false)
            val iconModeRaw = json.optString("iconMode", "")
            val resolvedIconMode = when {
                iconModeRaw.isNotBlank() -> iconModeRaw
                useCustom -> "CUSTOM_IMAGE"
                else -> "GLYPH"
            }
            FloatingCustomizationSettings(
                iconMode = resolvedIconMode,
                useCustomImage = useCustom || resolvedIconMode == "CUSTOM_IMAGE",
                customImageUri = json.optString("customImageUri").takeIf { it.isNotBlank() },
                customIconName = json.optString("customIconName", "SW"),
                bubbleShape = json.optString("bubbleShape", "CIRCLE"),
                bubbleCornerRadiusDp = json.optInt("bubbleCornerRadiusDp", 30),
                imageSizeDp = json.optInt("imageSizeDp", 60),
                imageOpacity = json.optDouble("imageOpacity", 1.0).toFloat(),
                imageScale = json.optDouble("imageScale", 1.0).toFloat(),

                bubbleBgColor = json.optString("bubbleBgColor", "#0F1115"),
                bubbleBgOpacity = json.optDouble("bubbleBgOpacity", 1.0).toFloat(),
                useGradient = json.optBoolean("useGradient", false),
                gradientStartColor = json.optString("gradientStartColor", "#0F1115"),
                gradientEndColor = json.optString("gradientEndColor", "#1E2430"),
                gradientDirection = json.optString("gradientDirection", "VERTICAL"),
                outlineEnabled = json.optBoolean("outlineEnabled", true),
                outlineColor = json.optString("outlineColor", "#38BDF8"),
                outlineThicknessDp = json.optInt("outlineThicknessDp", 2),
                outlineOpacity = json.optDouble("outlineOpacity", 1.0).toFloat(),
                outlineDashed = json.optBoolean("outlineDashed", false),

                idleOutlineColor = json.optString("idleOutlineColor", "#38BDF8"),
                wakeDetectedOutlineColor = json.optString("wakeDetectedOutlineColor", "#F59E0B"),
                listeningOutlineColor = json.optString("listeningOutlineColor", "#22C55E"),
                processingOutlineColor = json.optString("processingOutlineColor", "#A855F7"),
                speakingOutlineColor = json.optString("speakingOutlineColor", "#3B82F6"),
                errorOutlineColor = json.optString("errorOutlineColor", "#EF4444"),

                panelBgColor = json.optString("panelBgColor", "#0D0F14"),
                panelBgOpacity = json.optDouble("panelBgOpacity", 0.94).toFloat(),
                panelCornerRadiusDp = json.optInt("panelCornerRadiusDp", 24),
                panelOutlineEnabled = json.optBoolean("panelOutlineEnabled", true),
                panelOutlineColor = json.optString("panelOutlineColor", "#263238"),
                panelOutlineThicknessDp = json.optInt("panelOutlineThicknessDp", 1),
                panelWidthPercent = json.optDouble("panelWidthPercent", 0.92).toFloat(),
                panelShadowElevationDp = json.optInt("panelShadowElevationDp", 24),
                glowEnabled = json.optBoolean("glowEnabled", false),
                glowColor = json.optString("glowColor", "#38BDF8"),

                micButtonColor = json.optString("micButtonColor", "#38BDF8"),
                sendButtonColor = json.optString("sendButtonColor", "#22C55E"),
                buttonCornerRadiusDp = json.optInt("buttonCornerRadiusDp", 12),
                textColor = json.optString("textColor", "#FFFFFF"),
                fontScale = json.optDouble("fontScale", 1.0).toFloat(),
                dragSensitivity = json.optDouble("dragSensitivity", 1.0).toFloat(),
                animationSpeed = json.optString("animationSpeed", "NORMAL"),
                presetName = json.optString("presetName", "Original SWIFT")
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing settings JSON, using default", e)
            FloatingCustomizationSettings()
        }
    }

    fun toJsonString(settings: FloatingCustomizationSettings): String {
        val json = JSONObject().apply {
            put("iconMode", settings.iconMode)
            put("useCustomImage", settings.useCustomImage || settings.iconMode == "CUSTOM_IMAGE")
            put("customImageUri", settings.customImageUri ?: "")
            put("customIconName", settings.customIconName)
            put("bubbleShape", settings.bubbleShape)
            put("bubbleCornerRadiusDp", settings.bubbleCornerRadiusDp)
            put("imageSizeDp", settings.imageSizeDp)
            put("imageOpacity", settings.imageOpacity.toDouble())
            put("imageScale", settings.imageScale.toDouble())

            put("bubbleBgColor", settings.bubbleBgColor)
            put("bubbleBgOpacity", settings.bubbleBgOpacity.toDouble())
            put("useGradient", settings.useGradient)
            put("gradientStartColor", settings.gradientStartColor)
            put("gradientEndColor", settings.gradientEndColor)
            put("gradientDirection", settings.gradientDirection)
            put("outlineEnabled", settings.outlineEnabled)
            put("outlineColor", settings.outlineColor)
            put("outlineThicknessDp", settings.outlineThicknessDp)
            put("outlineOpacity", settings.outlineOpacity.toDouble())
            put("outlineDashed", settings.outlineDashed)

            put("idleOutlineColor", settings.idleOutlineColor)
            put("wakeDetectedOutlineColor", settings.wakeDetectedOutlineColor)
            put("listeningOutlineColor", settings.listeningOutlineColor)
            put("processingOutlineColor", settings.processingOutlineColor)
            put("speakingOutlineColor", settings.speakingOutlineColor)
            put("errorOutlineColor", settings.errorOutlineColor)

            put("panelBgColor", settings.panelBgColor)
            put("panelBgOpacity", settings.panelBgOpacity.toDouble())
            put("panelCornerRadiusDp", settings.panelCornerRadiusDp)
            put("panelOutlineEnabled", settings.panelOutlineEnabled)
            put("panelOutlineColor", settings.panelOutlineColor)
            put("panelOutlineThicknessDp", settings.panelOutlineThicknessDp)
            put("panelWidthPercent", settings.panelWidthPercent.toDouble())
            put("panelShadowElevationDp", settings.panelShadowElevationDp)
            put("glowEnabled", settings.glowEnabled)
            put("glowColor", settings.glowColor)

            put("micButtonColor", settings.micButtonColor)
            put("sendButtonColor", settings.sendButtonColor)
            put("buttonCornerRadiusDp", settings.buttonCornerRadiusDp)
            put("textColor", settings.textColor)
            put("fontScale", settings.fontScale.toDouble())
            put("dragSensitivity", settings.dragSensitivity.toDouble())
            put("animationSpeed", settings.animationSpeed)
            put("presetName", settings.presetName)
        }
        return json.toString()
    }

    fun saveSettings(context: Context, settings: FloatingCustomizationSettings): Boolean {
        return try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_SETTINGS_JSON, toJsonString(settings)).apply()

            _settingsFlow.value = settings
            isInitialized = true
            Log.i(TAG, "Floating customization settings successfully saved: preset='${settings.presetName}', iconMode='${settings.iconMode}'")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error saving settings: ${e.message}", e)
            false
        }
    }

    /**
     * Returns clean default settings without mutating SharedPreferences on disk.
     */
    fun defaultSettings(): FloatingCustomizationSettings = FloatingCustomizationSettings()

    fun resetToDefaults(context: Context): FloatingCustomizationSettings {
        val def = FloatingCustomizationSettings()
        saveSettings(context, def)
        return def
    }

    /**
     * Ready-made presets defined according to the user specification.
     */
    fun getPreset(presetName: String): FloatingCustomizationSettings {
        return when (presetName.lowercase()) {
            "minimal" -> FloatingCustomizationSettings(
                presetName = "Minimal",
                bubbleShape = "ROUNDED_SQUARE",
                bubbleCornerRadiusDp = 16,
                imageSizeDp = 52,
                bubbleBgColor = "#000000",
                bubbleBgOpacity = 1.0f,
                outlineColor = "#334155",
                outlineThicknessDp = 1,
                idleOutlineColor = "#64748B",
                listeningOutlineColor = "#22C55E",
                panelBgColor = "#050507",
                panelCornerRadiusDp = 16,
                panelOutlineColor = "#1E293B",
                glowEnabled = false
            )
            "transparent" -> FloatingCustomizationSettings(
                presetName = "Transparent",
                bubbleShape = "SQUIRCLE",
                bubbleCornerRadiusDp = 22,
                imageSizeDp = 58,
                bubbleBgColor = "#0A0D14",
                bubbleBgOpacity = 0.45f,
                outlineColor = "#06B6D4",
                outlineThicknessDp = 1,
                outlineOpacity = 0.70f,
                idleOutlineColor = "#06B6D4",
                listeningOutlineColor = "#10B981",
                panelBgColor = "#030712",
                panelBgOpacity = 0.70f,
                panelCornerRadiusDp = 20,
                panelOutlineColor = "#0E7490",
                glowEnabled = false
            )
            "dark" -> FloatingCustomizationSettings(
                presetName = "Dark",
                bubbleShape = "CIRCLE",
                bubbleCornerRadiusDp = 30,
                imageSizeDp = 58,
                bubbleBgColor = "#121212",
                bubbleBgOpacity = 1.0f,
                outlineColor = "#E2E8F0",
                outlineThicknessDp = 1,
                idleOutlineColor = "#CBD5E1",
                listeningOutlineColor = "#4ADE80",
                panelBgColor = "#121212",
                panelBgOpacity = 0.95f,
                panelCornerRadiusDp = 22,
                panelOutlineColor = "#27272A",
                glowEnabled = false
            )
            "light" -> FloatingCustomizationSettings(
                presetName = "Light",
                bubbleShape = "CIRCLE",
                bubbleCornerRadiusDp = 30,
                imageSizeDp = 60,
                bubbleBgColor = "#F8FAFC",
                bubbleBgOpacity = 1.0f,
                textColor = "#0F172A",
                customIconName = "SW",
                outlineColor = "#0F172A",
                outlineThicknessDp = 2,
                idleOutlineColor = "#0F172A",
                listeningOutlineColor = "#16A34A",
                panelBgColor = "#FFFFFF",
                panelBgOpacity = 0.96f,
                panelCornerRadiusDp = 22,
                panelOutlineColor = "#CBD5E1",
                micButtonColor = "#0284C7",
                sendButtonColor = "#16A34A",
                glowEnabled = false
            )
            "glass" -> FloatingCustomizationSettings(
                presetName = "Glass",
                bubbleShape = "ROUNDED_SQUARE",
                bubbleCornerRadiusDp = 20,
                imageSizeDp = 62,
                bubbleBgColor = "#0F172A",
                bubbleBgOpacity = 0.78f,
                useGradient = true,
                gradientStartColor = "#1E293B",
                gradientEndColor = "#0F172A",
                outlineColor = "#38BDF8",
                outlineThicknessDp = 2,
                idleOutlineColor = "#38BDF8",
                listeningOutlineColor = "#34D399",
                panelBgColor = "#0B0F19",
                panelBgOpacity = 0.85f,
                panelCornerRadiusDp = 24,
                panelOutlineColor = "#38BDF8",
                glowEnabled = true,
                glowColor = "#38BDF8"
            )
            else -> FloatingCustomizationSettings(presetName = "Original SWIFT")
        }
    }
}

/**
 * Shared power-state persistence for toggling SWIFT Assistant ON/OFF
 * via the Home screen logo, Quick Actions, or notification controls.
 */
object SwiftAssistantPowerPrefs {
    private const val PREFS_NAME = "swift_assistant_power"
    private const val KEY_IS_ENABLED = "is_assistant_active"

    private val _isEnabledFlow = MutableStateFlow(true)
    val isEnabledFlow: StateFlow<Boolean> = _isEnabledFlow.asStateFlow()

    @Volatile
    private var initialized = false

    fun init(context: Context): Boolean {
        if (!initialized) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            _isEnabledFlow.value = prefs.getBoolean(KEY_IS_ENABLED, true)
            initialized = true
        }
        return _isEnabledFlow.value
    }

    fun isEnabled(context: Context): Boolean = init(context)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_IS_ENABLED, enabled)
            .apply()
        initialized = true
        _isEnabledFlow.value = enabled
    }
}

