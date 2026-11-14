package com.example.util

import android.content.Context
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.example.data.model.SwiftVoicePreferences
import com.example.data.supabase.OkHttpSupabaseTransport
import com.example.data.supabase.SupabaseConfigProvider
import com.example.data.supabase.SupabaseHttpTransport
import com.example.data.supabase.SwiftSecureStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class AssistantVoiceState {
    IDLE,
    LISTENING,
    PROCESSING,
    SPEAKING
}

data class ElevenLabsVoicePreset(
    val voiceId: String,
    val name: String,
    val gender: String,
    val accent: String,
    val style: String
)

/**
 * Unified Voice Synthesis Engine supporting full Voice Personalization:
 * - Gender, style, speed, pitch, volume, language/accent
 * - Android system TTS voice discovery & selection
 * - Optional real ElevenLabs Neural TTS API playback with automatic offline fallback to Android TTS
 */
class SwiftVoiceEngine(
    context: Context,
    private val transport: SupabaseHttpTransport = OkHttpSupabaseTransport()
) : TextToSpeech.OnInitListener {

    companion object {
        private const val TAG = "SwiftVoiceEngine"
        const val DEFAULT_MALE_PITCH = 0.58f
        const val DEFAULT_SPEECH_RATE = 1.00f

        val ELEVENLABS_PRESETS = listOf(
            ElevenLabsVoicePreset("pNInz6obpgDQGcFmaJgB", "Adam (Deep Narrative)", "male", "US English", "Authoritative"),
            ElevenLabsVoicePreset("ErXwobaYiN019PkySvjV", "Antoni (Warm Conversational)", "male", "US English", "Friendly"),
            ElevenLabsVoicePreset("VR6AewLTigWG4xSOukaG", "Arnold (Crisp Direct)", "male", "US English", "Direct"),
            ElevenLabsVoicePreset("21m00Tcm4TlvDq8ikWAM", "Rachel (Clear Studio)", "female", "US English", "Calm"),
            ElevenLabsVoicePreset("EXAVITQu4vr4xnSDxMaL", "Bella (Soft Natural)", "female", "US English", "Warm"),
            ElevenLabsVoicePreset("AZnzlk1XvdvUeBnXmlld", "Domi (Energetic)", "female", "US English", "Bright"),
            ElevenLabsVoicePreset("JBFqnCBsd6RMkjVDRZzb", "George (British Classic)", "male", "UK English", "Formal")
        )

        val SUPPORTED_LANGUAGES = listOf(
            "en-US" to "US English",
            "en-GB" to "UK English",
            "en-AU" to "Australian English",
            "es-ES" to "Spanish",
            "fr-FR" to "French",
            "de-DE" to "German",
            "ja-JP" to "Japanese"
        )

        val VOICE_STYLES = listOf("Natural", "Friendly", "Authoritative", "Calm", "Concise")
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val secureStore = SwiftSecureStore(appContext)
    private val utteranceCounter = AtomicLong(1L)
    private val pendingCallbacks = ConcurrentHashMap<String, () -> Unit>()
    private var pendingEarlySpeech: Pair<String, () -> Unit>? = null

    private var tts: TextToSpeech? = try {
        TextToSpeech(appContext, this)
    } catch (e: Exception) {
        Log.w(TAG, "TextToSpeech construction warning: ${e.message}")
        null
    }
    private var mediaPlayer: MediaPlayer? = null
    private var isInitialized = false

    private val _voiceState = MutableStateFlow(AssistantVoiceState.IDLE)
    val voiceState: StateFlow<AssistantVoiceState> = _voiceState.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _preferences = MutableStateFlow(SwiftVoicePreferences())
    val preferences: StateFlow<SwiftVoicePreferences> = _preferences.asStateFlow()

    private val _currentPitch = MutableStateFlow(DEFAULT_MALE_PITCH)
    val currentPitch: StateFlow<Float> = _currentPitch.asStateFlow()

    private val _currentSpeechRate = MutableStateFlow(DEFAULT_SPEECH_RATE)
    val currentSpeechRate: StateFlow<Float> = _currentSpeechRate.asStateFlow()

    private val _selectedVoiceName = MutableStateFlow<String?>("Deep Masculine Default")
    val selectedVoiceName: StateFlow<String?> = _selectedVoiceName.asStateFlow()

    private val _availableVoices = MutableStateFlow<List<String>>(emptyList())
    val availableVoices: StateFlow<List<String>> = _availableVoices.asStateFlow()

    private val _maleVoicesList = MutableStateFlow<List<String>>(emptyList())
    val maleVoicesList: StateFlow<List<String>> = _maleVoicesList.asStateFlow()

    init {
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                _voiceState.value = AssistantVoiceState.SPEAKING
            }

            override fun onDone(utteranceId: String?) {
                _voiceState.value = AssistantVoiceState.IDLE
                notifyCallback(utteranceId)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                _voiceState.value = AssistantVoiceState.IDLE
                notifyCallback(utteranceId)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                _voiceState.value = AssistantVoiceState.IDLE
                notifyCallback(utteranceId)
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                _voiceState.value = AssistantVoiceState.IDLE
                notifyCallback(utteranceId)
            }
        })
    }

    private fun notifyCallback(utteranceId: String?) {
        if (utteranceId == null) return
        val cb = pendingCallbacks.remove(utteranceId) ?: return
        mainHandler.post { cb.invoke() }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isInitialized = true
            discoverVoices()
            applyPreferences(_preferences.value)
            val queued = pendingEarlySpeech
            pendingEarlySpeech = null
            if (queued != null) {
                speak(queued.first, queued.second)
            }
        } else {
            Log.e(TAG, "TextToSpeech initialization failed with status: $status")
            val queued = pendingEarlySpeech
            pendingEarlySpeech = null
            queued?.second?.let { cb -> mainHandler.post { cb.invoke() } }
        }
    }

    private fun discoverVoices() {
        try {
            val voices: Set<Voice> = tts?.voices ?: return
            val allNames = voices.map { it.name }.sorted()
            _availableVoices.value = allNames
            val maleMarkers = listOf("male", "man", "boy", "baritone", "deep", "tpd", "iom", "iol", "rjs", "gbb", "aub", "guy")
            val femaleBlacklist = listOf("female", "woman", "girl", "sfg", "iob", "samantha", "victoria", "zira", "eva", "jenny", "linda", "karen")
            val maleNames = voices.filter { v ->
                val lower = v.name.lowercase(Locale.ROOT)
                femaleBlacklist.none { lower.contains(it) } && maleMarkers.any { lower.contains(it) }
            }.map { it.name }
            _maleVoicesList.value = maleNames
        } catch (e: Exception) {
            Log.w(TAG, "Voice scan error: ${e.message}")
        }
    }

    fun applyPreferences(prefs: SwiftVoicePreferences) {
        val clampedPitch = prefs.pitch.coerceIn(0.4f, 1.6f)
        val clampedSpeed = prefs.speed.coerceIn(0.5f, 2.0f)
        val clampedVolume = prefs.volume.coerceIn(0.1f, 1.0f)
        val sanitized = prefs.copy(
            pitch = clampedPitch,
            speed = clampedSpeed,
            volume = clampedVolume
        )
        _preferences.value = sanitized
        _currentPitch.value = clampedPitch
        _currentSpeechRate.value = clampedSpeed
        _selectedVoiceName.value = sanitized.voiceName

        if (!isInitialized) return
        try {
            val parts = sanitized.languageCode.split("-", "_")
            val locale = if (parts.size >= 2) Locale(parts[0], parts[1]) else Locale(parts.firstOrNull() ?: "en")
            val langResult = tts?.setLanguage(locale)
            if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.setLanguage(Locale.US)
            }

            val voices = tts?.voices
            if (!voices.isNullOrEmpty()) {
                val explicit = voices.firstOrNull { it.name == sanitized.voiceId || it.name == sanitized.voiceName }
                val genderMatched = explicit ?: pickBestVoiceForGender(voices, sanitized.gender, locale.language)
                if (genderMatched != null) {
                    tts?.voice = genderMatched
                }
            }
            tts?.setPitch(clampedPitch)
            tts?.setSpeechRate(clampedSpeed)
        } catch (e: Exception) {
            Log.w(TAG, "Could not apply all TTS preferences: ${e.message}")
        }
    }

    private fun pickBestVoiceForGender(voices: Set<Voice>, gender: String, language: String): Voice? {
        val filtered = voices.filter { it.locale.language.equals(language, ignoreCase = true) }.ifEmpty { voices.toList() }
        val maleMarkers = listOf("male", "man", "baritone", "tpd", "iom", "iol", "rjs", "gbb", "aub")
        val femaleMarkers = listOf("female", "woman", "girl", "sfg", "iob", "samantha", "victoria", "zira", "eva", "jenny", "linda", "karen")
        return when (gender.lowercase(Locale.ROOT)) {
            "female" -> filtered.firstOrNull { v -> femaleMarkers.any { v.name.lowercase(Locale.ROOT).contains(it) } }
            "male" -> filtered.firstOrNull { v ->
                val n = v.name.lowercase(Locale.ROOT)
                femaleMarkers.none { n.contains(it) } && maleMarkers.any { n.contains(it) }
            }
            else -> filtered.firstOrNull()
        } ?: filtered.firstOrNull()
    }

    fun resetToDefault(): SwiftVoicePreferences {
        val defaults = SwiftVoicePreferences()
        applyPreferences(defaults)
        return defaults
    }

    fun setPitch(pitch: Float) = applyPreferences(_preferences.value.copy(pitch = pitch))

    fun setSpeechRate(rate: Float) = applyPreferences(_preferences.value.copy(speed = rate))

    fun selectVoiceByName(voiceName: String) {
        applyPreferences(_preferences.value.copy(voiceId = voiceName, voiceName = voiceName))
    }

    fun speak(text: String, onDone: () -> Unit = {}) {
        if (_isMuted.value || text.isBlank()) {
            mainHandler.post { onDone() }
            return
        }

        val prefs = _preferences.value
        val elevenKey = SupabaseConfigProvider.getElevenLabsKey(secureStore)
        if (prefs.provider == "elevenlabs" && elevenKey.isNotBlank()) {
            speakViaElevenLabs(text, elevenKey, prefs, onDone)
            return
        }
        speakViaAndroidTts(text, prefs, onDone)
    }

    private fun speakViaElevenLabs(
        text: String,
        apiKey: String,
        prefs: SwiftVoicePreferences,
        onDone: () -> Unit
    ) {
        _voiceState.value = AssistantVoiceState.SPEAKING
        scope.launch {
            val payload = JSONObject().apply {
                put("text", text)
                put("model_id", "eleven_multilingual_v2")
                put("voice_settings", JSONObject().apply {
                    put("stability", if (prefs.style == "Authoritative" || prefs.style == "Calm") 0.72 else 0.5)
                    put("similarity_boost", 0.78)
                    put("speed", prefs.speed.coerceIn(0.7f, 1.2f).toDouble())
                })
            }
            val res = transport.execute(
                method = "POST",
                url = "https://api.elevenlabs.io/v1/text-to-speech/${prefs.elevenLabsVoiceId}",
                headers = mapOf(
                    "xi-api-key" to apiKey,
                    "Accept" to "audio/mpeg",
                    "Content-Type" to "application/json"
                ),
                bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
            )
            if (res.isSuccessful && res.bytes.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    playAudioBytes(res.bytes, prefs.volume, onDone)
                }
            } else {
                Log.w(TAG, "ElevenLabs TTS unavailable (code=${res.code}); falling back to Android TTS")
                withContext(Dispatchers.Main) {
                    speakViaAndroidTts(text, prefs, onDone)
                }
            }
        }
    }

    private fun playAudioBytes(bytes: ByteArray, volume: Float, onDone: () -> Unit) {
        try {
            mediaPlayer?.release()
            val tmp = File(appContext.cacheDir, "swift_tts_${System.currentTimeMillis()}.mp3")
            tmp.writeBytes(bytes)
            mediaPlayer = MediaPlayer().apply {
                setDataSource(tmp.absolutePath)
                setVolume(volume.coerceIn(0.1f, 1.0f), volume.coerceIn(0.1f, 1.0f))
                setOnCompletionListener {
                    tmp.delete()
                    _voiceState.value = AssistantVoiceState.IDLE
                    onDone()
                }
                setOnErrorListener { _, _, _ ->
                    tmp.delete()
                    _voiceState.value = AssistantVoiceState.IDLE
                    onDone()
                    true
                }
                prepare()
                start()
            }
        } catch (e: Exception) {
            Log.w(TAG, "MediaPlayer playback failed: ${e.message}")
            _voiceState.value = AssistantVoiceState.IDLE
            speakViaAndroidTts("Audio playback unavailable.", _preferences.value, onDone)
        }
    }

    private fun speakViaAndroidTts(
        text: String,
        prefs: SwiftVoicePreferences,
        onDone: () -> Unit
    ) {
        if (!isInitialized) {
            val previous = pendingEarlySpeech
            pendingEarlySpeech = Pair(text, onDone)
            previous?.second?.let { cb -> mainHandler.post { cb.invoke() } }
            return
        }
        applyPreferences(prefs)
        _voiceState.value = AssistantVoiceState.SPEAKING
        val utteranceId = "swift_utterance_${utteranceCounter.incrementAndGet()}"
        pendingCallbacks[utteranceId] = onDone
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, prefs.volume.coerceIn(0.1f, 1.0f))
        }
        val status = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
        if (status != TextToSpeech.SUCCESS) {
            pendingCallbacks.remove(utteranceId)
            _voiceState.value = AssistantVoiceState.IDLE
            mainHandler.post { onDone() }
        }
    }

    fun previewCurrentVoice() {
        val prefs = _preferences.value
        val providerLabel = if (prefs.provider == "elevenlabs") "ElevenLabs neural voice" else "device voice"
        speak("Hello! I am SWIFT using ${prefs.voiceName} in ${prefs.accentLabel} via $providerLabel.")
    }

    fun previewMaleVoice() = previewCurrentVoice()

    fun stop() {
        pendingEarlySpeech = null
        pendingCallbacks.clear()
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
        tts?.stop()
        _voiceState.value = AssistantVoiceState.IDLE
    }

    fun setListening() {
        stop()
        _voiceState.value = AssistantVoiceState.LISTENING
    }

    fun setProcessing() {
        _voiceState.value = AssistantVoiceState.PROCESSING
    }

    fun setIdle() {
        _voiceState.value = AssistantVoiceState.IDLE
    }

    fun toggleMute() {
        _isMuted.value = !_isMuted.value
        if (_isMuted.value) stop()
    }

    fun destroy() {
        stop()
        scope.cancel()
        tts?.shutdown()
        tts = null
    }
}
