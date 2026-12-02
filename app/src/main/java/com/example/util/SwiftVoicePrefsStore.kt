package com.example.util

import android.content.Context
import com.example.data.model.SwiftLanguageCatalog
import com.example.data.model.SwiftVoicePreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Process-wide persisted runtime bridge for Voice, Language, Auto-Speak, and fetched ElevenLabs voices.
 * Ensures MainActivity (ViewModel), SwiftFloatingOverlayService, SwiftMicrophoneManager, and SwiftAiService
 * stay synchronized immediately even across service boundaries or offline sessions.
 */
object SwiftVoicePrefsStore {

    private const val PREFS_NAME = "swift_voice_runtime_prefs_v1"
    private const val KEY_PROVIDER = "provider"
    private const val KEY_VOICE_ID = "voice_id"
    private const val KEY_VOICE_NAME = "voice_name"
    private const val KEY_GENDER = "gender"
    private const val KEY_STYLE = "style"
    private const val KEY_SPEED = "speed"
    private const val KEY_PITCH = "pitch"
    private const val KEY_VOLUME = "volume"
    private const val KEY_LANGUAGE_CODE = "language_code"
    private const val KEY_ACCENT_LABEL = "accent_label"
    private const val KEY_ELEVENLABS_VOICE_ID = "elevenlabs_voice_id"
    private const val KEY_AUTO_SPEAK = "auto_speak_responses"
    private const val KEY_ELEVENLABS_CUSTOM_VOICES = "elevenlabs_fetched_voices_json"

    @Volatile
    private var loadedFromDisk = false

    private val _prefsFlow = MutableStateFlow(SwiftVoicePreferences())
    val prefsFlow: StateFlow<SwiftVoicePreferences> = _prefsFlow.asStateFlow()

    private val _autoSpeakFlow = MutableStateFlow(true)
    val autoSpeakFlow: StateFlow<Boolean> = _autoSpeakFlow.asStateFlow()

    private val _elevenLabsVoicesFlow = MutableStateFlow<List<ElevenLabsVoicePreset>>(emptyList())
    val elevenLabsVoicesFlow: StateFlow<List<ElevenLabsVoicePreset>> = _elevenLabsVoicesFlow.asStateFlow()

    fun init(context: Context): SwiftVoicePreferences {
        if (loadedFromDisk) return _prefsFlow.value
        synchronized(this) {
            if (loadedFromDisk) return _prefsFlow.value
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val langCode = prefs.getString(KEY_LANGUAGE_CODE, SwiftLanguageCatalog.DEFAULT_LANGUAGE_CODE)
                ?: SwiftLanguageCatalog.DEFAULT_LANGUAGE_CODE
            val spec = SwiftLanguageCatalog.findByCode(langCode)
            val loaded = SwiftVoicePreferences(
                provider = prefs.getString(KEY_PROVIDER, "android_tts") ?: "android_tts",
                voiceId = prefs.getString(KEY_VOICE_ID, "default_male") ?: "default_male",
                voiceName = prefs.getString(KEY_VOICE_NAME, "Deep Masculine Default") ?: "Deep Masculine Default",
                gender = prefs.getString(KEY_GENDER, "male") ?: "male",
                style = prefs.getString(KEY_STYLE, "Natural") ?: "Natural",
                speed = prefs.getFloat(KEY_SPEED, 1.0f).coerceIn(0.5f, 2.0f),
                pitch = prefs.getFloat(KEY_PITCH, SwiftVoiceEngine.DEFAULT_MALE_PITCH).coerceIn(0.4f, 1.6f),
                volume = prefs.getFloat(KEY_VOLUME, 1.0f).coerceIn(0.1f, 1.0f),
                languageCode = spec.code,
                accentLabel = prefs.getString(KEY_ACCENT_LABEL, spec.label) ?: spec.label,
                elevenLabsVoiceId = prefs.getString(KEY_ELEVENLABS_VOICE_ID, "pNInz6obpgDQGcFmaJgB")
                    ?: "pNInz6obpgDQGcFmaJgB"
            )
            _prefsFlow.value = loaded
            _autoSpeakFlow.value = prefs.getBoolean(KEY_AUTO_SPEAK, true)
            _elevenLabsVoicesFlow.value = parseVoicesJson(prefs.getString(KEY_ELEVENLABS_CUSTOM_VOICES, null))
            loadedFromDisk = true
            return loaded
        }
    }

    fun getCurrent(context: Context? = null): SwiftVoicePreferences {
        if (!loadedFromDisk && context != null) {
            return init(context)
        }
        return _prefsFlow.value
    }

    fun save(context: Context, preferences: SwiftVoicePreferences): SwiftVoicePreferences {
        val spec = SwiftLanguageCatalog.findByCode(preferences.languageCode)
        val sanitized = preferences.copy(
            speed = preferences.speed.coerceIn(0.5f, 2.0f),
            pitch = preferences.pitch.coerceIn(0.4f, 1.6f),
            volume = preferences.volume.coerceIn(0.1f, 1.0f),
            languageCode = spec.code,
            accentLabel = preferences.accentLabel.ifBlank { spec.label }
        )
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        sp.edit()
            .putString(KEY_PROVIDER, sanitized.provider)
            .putString(KEY_VOICE_ID, sanitized.voiceId)
            .putString(KEY_VOICE_NAME, sanitized.voiceName)
            .putString(KEY_GENDER, sanitized.gender)
            .putString(KEY_STYLE, sanitized.style)
            .putFloat(KEY_SPEED, sanitized.speed)
            .putFloat(KEY_PITCH, sanitized.pitch)
            .putFloat(KEY_VOLUME, sanitized.volume)
            .putString(KEY_LANGUAGE_CODE, sanitized.languageCode)
            .putString(KEY_ACCENT_LABEL, sanitized.accentLabel)
            .putString(KEY_ELEVENLABS_VOICE_ID, sanitized.elevenLabsVoiceId)
            .apply()
        loadedFromDisk = true
        _prefsFlow.value = sanitized
        return sanitized
    }

    fun setAutoSpeak(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_SPEAK, enabled)
            .apply()
        _autoSpeakFlow.value = enabled
    }

    fun isAutoSpeakEnabled(context: Context? = null): Boolean {
        if (!loadedFromDisk && context != null) init(context)
        return _autoSpeakFlow.value
    }

    fun saveFetchedElevenLabsVoices(context: Context, voices: List<ElevenLabsVoicePreset>) {
        val merged = mergeWithPresets(voices)
        val arr = JSONArray()
        voices.forEach { v ->
            arr.put(
                JSONObject().apply {
                    put("voiceId", v.voiceId)
                    put("name", v.name)
                    put("gender", v.gender)
                    put("accent", v.accent)
                    put("style", v.style)
                }
            )
        }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ELEVENLABS_CUSTOM_VOICES, arr.toString())
            .apply()
        _elevenLabsVoicesFlow.value = merged
    }

    fun clearFetchedElevenLabsVoices(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_ELEVENLABS_CUSTOM_VOICES)
            .apply()
        _elevenLabsVoicesFlow.value = emptyList()
    }

    fun availableElevenLabsCatalog(): List<ElevenLabsVoicePreset> {
        return mergeWithPresets(_elevenLabsVoicesFlow.value)
    }

    private fun mergeWithPresets(fetched: List<ElevenLabsVoicePreset>): List<ElevenLabsVoicePreset> {
        val combined = LinkedHashMap<String, ElevenLabsVoicePreset>()
        fetched.forEach { combined[it.voiceId] = it }
        SwiftVoiceEngine.ELEVENLABS_PRESETS.forEach { preset ->
            combined.putIfAbsent(preset.voiceId, preset)
        }
        return combined.values.toList()
    }

    private fun parseVoicesJson(raw: String?): List<ElevenLabsVoicePreset> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<ElevenLabsVoicePreset>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("voiceId", "").trim()
                val name = obj.optString("name", "").trim()
                if (id.isNotBlank() && name.isNotBlank()) {
                    list.add(
                        ElevenLabsVoicePreset(
                            voiceId = id,
                            name = name,
                            gender = obj.optString("gender", "neutral").ifBlank { "neutral" },
                            accent = obj.optString("accent", "Global").ifBlank { "Global" },
                            style = obj.optString("style", "Natural").ifBlank { "Natural" }
                        )
                    )
                }
            }
            mergeWithPresets(list)
        } catch (_: Exception) {
            emptyList()
        }
    }
}
