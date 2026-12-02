package com.example.system

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Valid microphone state machine states.
 */
enum class MicrophoneState {
    IDLE,
    WAKE_WORD_LISTENING,
    STARTING_RECOGNITION,
    LISTENING_TO_USER,
    PROCESSING_SPEECH,
    SPEAKING_RESPONSE,
    PAUSED,
    STOPPING,
    ERROR
}

/**
 * Diagnostic data snapshot for developer and telemetry inspection.
 */
data class MicrophoneDiagnostics(
    val state: MicrophoneState = MicrophoneState.IDLE,
    val owner: String = "None",
    val activeSessionId: Long = 0L,
    val sessionStartTime: Long = 0L,
    val sessionStopTime: Long = 0L,
    val restartCount: Int = 0,
    val errorCount: Int = 0,
    val lastError: String = "None",
    val lastErrorTime: Long = 0L,
    val isWakeWordActive: Boolean = false,
    val isUserListeningActive: Boolean = false
)

/**
 * Centralized, Single-Owner Microphone Session Manager for SWIFT.
 *
 * Guarantees:
 * 1. Only ONE component owns active microphone capture at a time.
 * 2. Voice recognition cannot accidentally create duplicate sessions.
 * 3. Wake-word detection and normal conversation listening coordinate safely.
 * 4. Obsolete callbacks from destroyed sessions are rejected using monotonically increasing session IDs.
 * 5. Strict state machine prevents rapid restart/re-entrancy loops that cause the green mic indicator to flicker.
 * 6. Audio resources are completely released during TTS speaking or speech processing.
 */
class SwiftMicrophoneManager private constructor(private val appContext: Context) {

    companion object {
        private const val TAG = "SwiftMicManager"

        val WAKE_WORDS = listOf(
            "hey swifty", "hey swiftie", "hey swiftty", "hey swift",
            "hi swifty", "hi swift", "ok swift", "okay swift",
            "swiftty", "swifttie", "swiftyy", "swiftey",
            "swifty", "swiftie", "swiftee", "swiftt", "swift",
            "swept", "swif"
        )

        private val BAR_WAKE_COMMANDS = listOf(
            "open the bar", "open bar", "open interaction console", "open console"
        )

        private const val WAKE_TOKEN_GROUP =
            "(?:hey\\s+swiftty|hey\\s+swifty|hey\\s+swiftie|hey\\s+swift|hi\\s+swifty|hi\\s+swift|okay\\s+swift|ok\\s+swift|swiftty|swifttie|swiftyy|swiftey|swifty|swiftie|swiftee|swiftt|swift|swept|swif)"

        private val LEADING_WAKE_WORD_REGEX_LIST = WAKE_WORDS.map { phrase ->
            phrase to Regex("^${Regex.escape(phrase)}(?:\\b|[\\s,.:!?-])", RegexOption.IGNORE_CASE)
        }

        private val STANDALONE_OR_VOCATIVE_REGEX = Regex(
            "(?:^(?:yo|hi|hey|hello)?[\\s,]*(${WAKE_TOKEN_GROUP})[\\s,!?.]*$|,\\s*(${WAKE_TOKEN_GROUP})[\\s!?.]*$)",
            RegexOption.IGNORE_CASE
        )

        private val LEADING_WAKE_PREFIX_REGEX = Regex(
            "^${WAKE_TOKEN_GROUP}(?:\\s*[,.:!?-]+\\s*|\\s+|$)",
            RegexOption.IGNORE_CASE
        )

        private val TRAILING_VOCATIVE_SUFFIX_REGEX = Regex(
            "(?:,\\s*${WAKE_TOKEN_GROUP}|(?<=^(?:yo|hi|hey|hello))\\s+${WAKE_TOKEN_GROUP})[\\s,!?.]*$",
            RegexOption.IGNORE_CASE
        )

        private fun levenshteinDistance(a: String, b: String): Int {
            if (a == b) return 0
            if (a.isEmpty()) return b.length
            if (b.isEmpty()) return a.length
            val dp = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                var prev = dp[0]
                dp[0] = i
                for (j in 1..b.length) {
                    val temp = dp[j]
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + cost)
                    prev = temp
                }
            }
            return dp[b.length]
        }

        internal fun isFuzzyWakeToken(token: String): Boolean {
            val t = token.lowercase(Locale.ROOT).trim(' ', ',', '.', '!', '?')
            if (t.length !in 4..10) return false
            if (t in WAKE_WORDS) return true
            if (!t.startsWith("sw")) return false
            return levenshteinDistance(t, "swift") <= 1 ||
                levenshteinDistance(t, "swifty") <= 1 ||
                levenshteinDistance(t, "swiftie") <= 1
        }

        /**
         * Matches supported wake words ONLY when spoken/typed standalone, as a leading prefix,
         * as an explicit comma/greeting vocative (e.g. "Yo Swift", "Open Roblox, Swift"),
         * as a short typo/ASR variant (e.g. "swiftty"),
         * or as an explicit console bar open command.
         * Does NOT false-trigger on "Tell me about Taylor Swift" or "Is Swift fast?".
         */
        fun matchWakeWord(rawText: String): String? {
            val clean = rawText.lowercase(Locale.ROOT).trim()
            if (clean.isBlank()) return null

            for ((phrase, regex) in LEADING_WAKE_WORD_REGEX_LIST) {
                if (regex.containsMatchIn(clean)) {
                    return phrase
                }
            }

            val vocativeMatch = STANDALONE_OR_VOCATIVE_REGEX.find(clean)
            if (vocativeMatch != null) {
                val matched = (vocativeMatch.groupValues.drop(1).firstOrNull { it.isNotBlank() } ?: "swift").trim()
                if (WAKE_WORDS.contains(matched)) {
                    return matched
                }
            }

            val strippedGreeting = clean
                .replace(Regex("^(?:hey|hi|ok|okay|yo|hello)[\\s,]+"), "")
                .trim(' ', ',', '.', '!', '?')
            if (strippedGreeting.isNotBlank() && !strippedGreeting.contains(' ') && isFuzzyWakeToken(strippedGreeting)) {
                return strippedGreeting
            }

            for (barCmd in BAR_WAKE_COMMANDS) {
                if (clean.contains(barCmd)) {
                    return barCmd
                }
            }
            return null
        }

        /**
         * Strips only the leading assistant wake-word prefix (or explicit trailing vocative like
         * "Yo Swift" / "Open Roblox, Swift") while preserving words inside ordinary sentences
         * like "Tell me about Taylor Swift".
         */
        fun extractCommandAfterWakeWord(rawText: String): String {
            var trimmed = rawText.trim()
            if (trimmed.isBlank()) return ""

            // If the entire text is just a standalone wake word (with optional hey/hi/ok/okay/hello + punctuation), return ""
            if (Regex("^(?:hey|hi|ok|okay|hello)?[\\s,]*${WAKE_TOKEN_GROUP}[\\s,!?.]*$", RegexOption.IGNORE_CASE).matches(trimmed)) {
                return ""
            }
            val singleCandidate = trimmed.lowercase(Locale.ROOT)
                .replace(Regex("^(?:hey|hi|ok|okay|hello)[\\s,]+"), "")
                .trim(' ', ',', '.', '!', '?')
            if (!singleCandidate.contains(' ') && isFuzzyWakeToken(singleCandidate)) {
                return ""
            }

            trimmed = trimmed.replace(LEADING_WAKE_PREFIX_REGEX, "")
            trimmed = trimmed.replace(TRAILING_VOCATIVE_SUFFIX_REGEX, "")

            return trimmed
                .replace(Regex("\\s+"), " ")
                .trim(' ', ',', '.', '!', '?')
        }

        // Strict backoff & handoff timing to prevent microphone flapping and binder busy errors
        private const val TIMEOUT_RETRY_DELAY_MS = 450L
        private const val ERROR_RETRY_DELAY_MS = 1100L
        private const val MIN_WAKE_RECREATE_GAP_MS = 280L
        private const val MIN_USER_HANDOFF_GAP_MS = 420L
        private const val STANDALONE_WAKE_DEBOUNCE_MS = 1450L
        private const val COMMAND_WAKE_DEBOUNCE_MS = 1650L
        private const val MAX_USER_HANDOFF_RETRIES = 3
        private const val WATCHDOG_CHECK_INTERVAL_MS = 3000L
        private const val AUDIO_STALL_THRESHOLD_MS = 12000L
        private const val POST_EOS_STALL_THRESHOLD_MS = 4500L
        private const val READY_STALL_THRESHOLD_MS = 4200L

        fun isSpeechRecognitionSupported(context: Context): Boolean {
            if (SpeechRecognizer.isRecognitionAvailable(context)) return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                return try {
                    SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
                } catch (_: Exception) {
                    false
                }
            }
            return false
        }

        private fun createBestSpeechRecognizer(context: Context): SpeechRecognizer {
            return if (SpeechRecognizer.isRecognitionAvailable(context)) {
                SpeechRecognizer.createSpeechRecognizer(context)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
            ) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
        }

        @Volatile
        private var instance: SwiftMicrophoneManager? = null

        fun getInstance(context: Context): SwiftMicrophoneManager {
            return instance ?: synchronized(this) {
                instance ?: SwiftMicrophoneManager(context.applicationContext).also { instance = it }
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sessionCounter = AtomicLong(1L)

    private var speechRecognizer: SpeechRecognizer? = null
    private var activeSessionId: Long = 0L
    private var currentOwner: String = "None"
    private var wakeWordOwner: String = "WakeWordDetector"
    private var lastAudioActiveTime: Long = 0L
    private var endOfSpeechTime: Long = 0L
    private var lastRecognizerDestroyedAtMs: Long = 0L
    private var isReadyForSpeech: Boolean = false
    private var currentUserRetryAttempt: Int = 0
    private var activeSpeechLanguageTag: String = "en-US"

    private fun resolveRecognitionLanguageTag(): String {
        val configured = com.example.util.SwiftVoicePrefsStore.getCurrent(appContext).languageCode
        return com.example.data.model.SwiftLanguageCatalog.findByCode(configured).code
            .ifBlank { Locale.getDefault().toLanguageTag() }
    }

    // Partial wake-word debounce state
    private var pendingPartialUtterance: String? = null
    private var pendingPartialWakeWord: String? = null
    private var partialDebounceRunnable: Runnable? = null

    // User speech partial fallback state
    private var pendingUserPartial: String? = null

    // Metrics & Diagnostics
    private var sessionStartTime: Long = 0L
    private var sessionStopTime: Long = 0L
    private var restartCount: Int = 0
    private var errorCount: Int = 0
    private var lastErrorStr: String = "None"
    private var lastErrorTimestamp: Long = 0L

    private val _state = MutableStateFlow(MicrophoneState.IDLE)
    val state: StateFlow<MicrophoneState> = _state.asStateFlow()

    private val _diagnostics = MutableStateFlow(MicrophoneDiagnostics())
    val diagnostics: StateFlow<MicrophoneDiagnostics> = _diagnostics.asStateFlow()

    // Callbacks
    private var wakeWordCallback: ((utterance: String, wakeWord: String) -> Unit)? = null
    private var userSpeechCallback: ((resultText: String) -> Unit)? = null
    private var userSpeechErrorCallback: ((errorMsg: String) -> Unit)? = null

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    // Watchdog runnable: ensures microphone does not silently stall without killing active speech results
    private val watchdogRunnable = object : Runnable {
        override fun run() {
            val currentState = _state.value
            val now = System.currentTimeMillis()

            if (currentState == MicrophoneState.WAKE_WORD_LISTENING) {
                if (endOfSpeechTime > 0 && (now - endOfSpeechTime) > POST_EOS_STALL_THRESHOLD_MS) {
                    Log.w(TAG, "Watchdog: No onResults/onError ${now - endOfSpeechTime}ms after onEndOfSpeech. Recycling.")
                    endOfSpeechTime = 0L
                    restartCount++
                    scheduleWakeWordListen(MIN_WAKE_RECREATE_GAP_MS)
                } else {
                    val timeSinceLastAudio = now - lastAudioActiveTime
                    if (timeSinceLastAudio > AUDIO_STALL_THRESHOLD_MS && lastAudioActiveTime > 0) {
                        Log.w(TAG, "Watchdog: Audio capture stalled for ${timeSinceLastAudio}ms. Safely recycling session.")
                        restartCount++
                        scheduleWakeWordListen(MIN_WAKE_RECREATE_GAP_MS)
                    }
                }
            } else if (currentState == MicrophoneState.LISTENING_TO_USER &&
                !isReadyForSpeech &&
                sessionStartTime > 0L &&
                (now - sessionStartTime) > READY_STALL_THRESHOLD_MS
            ) {
                Log.w(TAG, "Watchdog: Recognizer never called onReadyForSpeech after ${now - sessionStartTime}ms.")
                if (currentUserRetryAttempt < MAX_USER_HANDOFF_RETRIES) {
                    restartCount++
                    sessionStartTime = now
                    scheduleUserSpeechListen(currentUserRetryAttempt + 1)
                } else {
                    cleanUpCurrentRecognizer()
                    _state.value = MicrophoneState.ERROR
                    errorCount++
                    lastErrorStr = "Microphone service did not respond"
                    lastErrorTimestamp = now
                    updateDiagnostics()
                    userSpeechErrorCallback?.invoke("Microphone service did not respond")
                }
            } else if ((currentState == MicrophoneState.LISTENING_TO_USER ||
                    (currentState == MicrophoneState.PROCESSING_SPEECH && speechRecognizer != null)) &&
                endOfSpeechTime > 0 && (now - endOfSpeechTime) > POST_EOS_STALL_THRESHOLD_MS
            ) {
                Log.w(TAG, "Watchdog: User speech stalled ${now - endOfSpeechTime}ms after onEndOfSpeech.")
                val partialFallback = pendingUserPartial?.trim().orEmpty()
                cleanUpCurrentRecognizer()
                if (partialFallback.isNotBlank()) {
                    _state.value = MicrophoneState.PROCESSING_SPEECH
                    updateDiagnostics()
                    userSpeechCallback?.invoke(partialFallback)
                } else {
                    _state.value = MicrophoneState.ERROR
                    lastErrorStr = "Speech result timeout"
                    lastErrorTimestamp = now
                    updateDiagnostics()
                    userSpeechErrorCallback?.invoke("Speech recognition timed out")
                }
            }

            val nextState = _state.value
            if (nextState == MicrophoneState.WAKE_WORD_LISTENING ||
                nextState == MicrophoneState.LISTENING_TO_USER ||
                nextState == MicrophoneState.STARTING_RECOGNITION
            ) {
                mainHandler.postDelayed(this, WATCHDOG_CHECK_INTERVAL_MS)
            }
        }
    }

    private fun updateDiagnostics() {
        _diagnostics.value = MicrophoneDiagnostics(
            state = _state.value,
            owner = currentOwner,
            activeSessionId = activeSessionId,
            sessionStartTime = sessionStartTime,
            sessionStopTime = sessionStopTime,
            restartCount = restartCount,
            errorCount = errorCount,
            lastError = lastErrorStr,
            lastErrorTime = lastErrorTimestamp,
            isWakeWordActive = _state.value == MicrophoneState.WAKE_WORD_LISTENING,
            isUserListeningActive = _state.value == MicrophoneState.LISTENING_TO_USER || _state.value == MicrophoneState.STARTING_RECOGNITION
        )
    }

    private fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            android.Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Start continuous wake-word listening ("Swift" / "Swifty").
     * Safe to call multiple times; will not re-instantiate if already listening for wake words.
     */
    @Synchronized
    fun startWakeWordListening(
        owner: String = "WakeWordDetector",
        onWakeWord: (utterance: String, wakeWord: String) -> Unit
    ) {
        if (!hasMicPermission()) {
            Log.e(TAG, "Cannot start wake word listening: RECORD_AUDIO permission missing.")
            _state.value = MicrophoneState.ERROR
            lastErrorStr = "Missing RECORD_AUDIO permission"
            lastErrorTimestamp = System.currentTimeMillis()
            updateDiagnostics()
            return
        }

        if (!isSpeechRecognitionSupported(appContext)) {
            Log.e(TAG, "Speech recognition unavailable on this Android system.")
            _state.value = MicrophoneState.ERROR
            lastErrorStr = "SpeechRecognizer service unavailable"
            lastErrorTimestamp = System.currentTimeMillis()
            updateDiagnostics()
            return
        }

        val requestedLang = resolveRecognitionLanguageTag()
        // If already listening for wake word with the same owner & language & active recognizer, update callback cleanly
        if (_state.value == MicrophoneState.WAKE_WORD_LISTENING &&
            currentOwner == owner &&
            speechRecognizer != null &&
            activeSpeechLanguageTag.equals(requestedLang, ignoreCase = true)
        ) {
            this.wakeWordOwner = owner
            this.wakeWordCallback = onWakeWord
            return
        }

        runOnMain {
            mainHandler.removeCallbacksAndMessages(null)
            cleanUpCurrentRecognizer()

            this.activeSpeechLanguageTag = requestedLang
            this.currentOwner = owner
            this.wakeWordOwner = owner
            this.wakeWordCallback = onWakeWord
            this.sessionStartTime = System.currentTimeMillis()
            this.lastAudioActiveTime = sessionStartTime
            this.endOfSpeechTime = 0L

            val sinceDestroy = System.currentTimeMillis() - lastRecognizerDestroyedAtMs
            val startGap = if (lastRecognizerDestroyedAtMs > 0L && sinceDestroy < MIN_WAKE_RECREATE_GAP_MS) {
                MIN_WAKE_RECREATE_GAP_MS - sinceDestroy
            } else {
                0L
            }
            scheduleWakeWordListen(startGap)
        }
    }

    /**
     * Start listening for user command (opened HUD or after wake-word).
     * Automatically takes exclusive ownership of the microphone.
     */
    @Synchronized
    fun startListeningToUser(
        owner: String = "InteractiveConsole",
        onResult: (text: String) -> Unit,
        onError: (errorMsg: String) -> Unit
    ) {
        if (!hasMicPermission()) {
            Log.e(TAG, "Cannot listen to user: RECORD_AUDIO permission missing.")
            _state.value = MicrophoneState.ERROR
            lastErrorStr = "Missing RECORD_AUDIO permission"
            lastErrorTimestamp = System.currentTimeMillis()
            updateDiagnostics()
            onError("Microphone permission not granted.")
            return
        }

        if (!isSpeechRecognitionSupported(appContext)) {
            Log.e(TAG, "SpeechRecognizer unavailable.")
            _state.value = MicrophoneState.ERROR
            lastErrorStr = "SpeechRecognizer unavailable"
            lastErrorTimestamp = System.currentTimeMillis()
            updateDiagnostics()
            onError("Speech recognition service not available.")
            return
        }

        runOnMain {
            mainHandler.removeCallbacksAndMessages(null)
            cleanUpCurrentRecognizer()

            this.currentOwner = owner
            this.userSpeechCallback = onResult
            this.userSpeechErrorCallback = onError
            this.pendingUserPartial = null
            this.sessionStartTime = System.currentTimeMillis()
            this.lastAudioActiveTime = sessionStartTime
            this.endOfSpeechTime = 0L

            _state.value = MicrophoneState.STARTING_RECOGNITION
            updateDiagnostics()

            scheduleUserSpeechListen(retryAttempt = 0)
        }
    }

    /**
     * Pause listening (e.g., when SWIFT is speaking or processing).
     * Completely releases microphone hardware so green privacy dot disappears.
     */
    @Synchronized
    fun pauseListening(reason: String = "Speaking or processing") {
        Log.d(TAG, "pauseListening called: reason='$reason'")
        _state.value = MicrophoneState.PAUSED
        updateDiagnostics()
        runOnMain {
            mainHandler.removeCallbacksAndMessages(null)
            cancelPartialDebounce()
            cleanUpCurrentRecognizer()
        }
    }

    /**
     * Set state to speaking response. Microphone is held closed.
     */
    @Synchronized
    fun onAssistantSpeaking() {
        Log.d(TAG, "onAssistantSpeaking: releasing mic session")
        _state.value = MicrophoneState.SPEAKING_RESPONSE
        updateDiagnostics()
        runOnMain {
            mainHandler.removeCallbacksAndMessages(null)
            cancelPartialDebounce()
            cleanUpCurrentRecognizer()
        }
    }

    /**
     * Set state to processing speech. Microphone is held closed.
     */
    @Synchronized
    fun onAssistantProcessing() {
        Log.d(TAG, "onAssistantProcessing: releasing mic session")
        _state.value = MicrophoneState.PROCESSING_SPEECH
        updateDiagnostics()
        runOnMain {
            mainHandler.removeCallbacksAndMessages(null)
            cancelPartialDebounce()
            cleanUpCurrentRecognizer()
        }
    }

    /**
     * Resume wake-word listening after speaking or processing finishes.
     */
    @Synchronized
    fun resumeWakeWordListening() {
        val cb = wakeWordCallback
        if (cb != null && hasMicPermission()) {
            val targetOwner = wakeWordOwner.ifBlank { "WakeWordDetector" }
            Log.d(TAG, "resumeWakeWordListening: restoring wake word detection for $targetOwner")
            startWakeWordListening(targetOwner, cb)
        } else {
            stopListening()
        }
    }

    /**
     * Stop all microphone activity completely and release hardware.
     */
    @Synchronized
    fun stopListening() {
        Log.i(TAG, "stopListening: stopping all microphone activity")
        currentOwner = "None"
        sessionStopTime = System.currentTimeMillis()
        _state.value = MicrophoneState.IDLE
        updateDiagnostics()
        runOnMain {
            mainHandler.removeCallbacksAndMessages(null)
            cancelPartialDebounce()
            cleanUpCurrentRecognizer()
        }
    }

    private fun cancelPartialDebounce() {
        partialDebounceRunnable?.let { mainHandler.removeCallbacks(it) }
        partialDebounceRunnable = null
        pendingPartialUtterance = null
        pendingPartialWakeWord = null
    }

    private fun cleanUpCurrentRecognizer() {
        cancelPartialDebounce()
        pendingUserPartial = null
        endOfSpeechTime = 0L
        isReadyForSpeech = false
        if (speechRecognizer != null) {
            lastRecognizerDestroyedAtMs = System.currentTimeMillis()
        }
        try {
            speechRecognizer?.setRecognitionListener(null)
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (e: Exception) {
            Log.w(TAG, "Error cleaning up SpeechRecognizer: ${e.message}")
        }
        speechRecognizer = null
        activeSessionId = sessionCounter.incrementAndGet()
    }

    /**
     * Schedules a single clean wake-word listening session on the main thread.
     * Always destroys any prior recognizer BEFORE the backoff delay so Android unbinds cleanly.
     */
    private fun scheduleWakeWordListen(delayMs: Long) {
        cleanUpCurrentRecognizer()
        val sessionId = sessionCounter.incrementAndGet()
        activeSessionId = sessionId

        val elapsedSinceDestroy = System.currentTimeMillis() - lastRecognizerDestroyedAtMs
        val effectiveDelay = if (lastRecognizerDestroyedAtMs > 0L) {
            maxOf(delayMs, (MIN_WAKE_RECREATE_GAP_MS - elapsedSinceDestroy).coerceAtLeast(0L))
        } else {
            delayMs
        }

        mainHandler.postDelayed({
            if (activeSessionId != sessionId) {
                Log.d(TAG, "Dropping obsolete wake-word listen runnable for session $sessionId")
                return@postDelayed
            }

            try {
                isReadyForSpeech = false
                _state.value = MicrophoneState.WAKE_WORD_LISTENING
                updateDiagnostics()

                val langTag = resolveRecognitionLanguageTag()
                activeSpeechLanguageTag = langTag

                speechRecognizer = createBestSpeechRecognizer(appContext).apply {
                    setRecognitionListener(createWakeWordListener(sessionId))
                }

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, langTag)
                    putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2100L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1600L)
                }

                speechRecognizer?.startListening(intent)
                lastAudioActiveTime = System.currentTimeMillis()
                endOfSpeechTime = 0L
                Log.d(TAG, "Wake-word recognition listening started [Session: $sessionId]")

                mainHandler.removeCallbacks(watchdogRunnable)
                mainHandler.postDelayed(watchdogRunnable, WATCHDOG_CHECK_INTERVAL_MS)
            } catch (e: Exception) {
                Log.e(TAG, "Error starting wake-word recognition: ${e.message}", e)
                errorCount++
                lastErrorStr = e.message ?: "Startup exception"
                lastErrorTimestamp = System.currentTimeMillis()
                _state.value = MicrophoneState.ERROR
                updateDiagnostics()

                mainHandler.postDelayed({
                    if (activeSessionId == sessionId && _state.value == MicrophoneState.ERROR) {
                        scheduleWakeWordListen(ERROR_RETRY_DELAY_MS)
                    }
                }, ERROR_RETRY_DELAY_MS)
            }
        }, effectiveDelay)
    }

    /**
     * Schedules user command recognition with clean binder-teardown spacing
     * and automatic retry on transient handoff busy errors.
     */
    private fun scheduleUserSpeechListen(retryAttempt: Int = 0, forceDefaultLocale: Boolean = false) {
        cleanUpCurrentRecognizer()
        val sessionId = sessionCounter.incrementAndGet()
        activeSessionId = sessionId

        val elapsedSinceDestroy = System.currentTimeMillis() - lastRecognizerDestroyedAtMs
        val targetGap = if (retryAttempt == 0) MIN_USER_HANDOFF_GAP_MS else (280L * retryAttempt)
        val delayMs = maxOf(targetGap - elapsedSinceDestroy, 140L)
        currentUserRetryAttempt = retryAttempt

        mainHandler.postDelayed({
            if (activeSessionId != sessionId) return@postDelayed

            try {
                isReadyForSpeech = false
                sessionStartTime = System.currentTimeMillis()
                _state.value = MicrophoneState.LISTENING_TO_USER
                updateDiagnostics()

                val langTag = if (forceDefaultLocale) {
                    Locale.getDefault().toLanguageTag()
                } else {
                    resolveRecognitionLanguageTag()
                }
                activeSpeechLanguageTag = langTag

                speechRecognizer = createBestSpeechRecognizer(appContext).apply {
                    setRecognitionListener(createUserSpeechListener(sessionId, retryAttempt))
                }

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, langTag)
                    putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
                }

                speechRecognizer?.startListening(intent)
                lastAudioActiveTime = System.currentTimeMillis()
                endOfSpeechTime = 0L
                Log.d(TAG, "User speech recognition listening started [Session: $sessionId, attempt: $retryAttempt]")

                mainHandler.removeCallbacks(watchdogRunnable)
                mainHandler.postDelayed(watchdogRunnable, WATCHDOG_CHECK_INTERVAL_MS)
            } catch (e: Exception) {
                Log.e(TAG, "Error starting user speech recognition: ${e.message}", e)
                if (retryAttempt < MAX_USER_HANDOFF_RETRIES) {
                    restartCount++
                    scheduleUserSpeechListen(retryAttempt + 1)
                } else {
                    errorCount++
                    lastErrorStr = e.message ?: "User recognition error"
                    lastErrorTimestamp = System.currentTimeMillis()
                    _state.value = MicrophoneState.ERROR
                    updateDiagnostics()
                    userSpeechErrorCallback?.invoke("Could not start speech recognition: ${e.message}")
                }
            }
        }, delayMs)
    }

    private fun triggerWakeWordOnce(sessionId: Long, utterance: String, wakeWord: String) {
        if (activeSessionId != sessionId) return
        Log.i(TAG, "Wake word triggered! utterance='$utterance', wakeWord='$wakeWord'")
        cleanUpCurrentRecognizer()
        _state.value = MicrophoneState.PROCESSING_SPEECH
        updateDiagnostics()
        wakeWordCallback?.invoke(utterance, wakeWord)
    }

    private fun createWakeWordListener(sessionId: Long) = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (activeSessionId != sessionId) return
            isReadyForSpeech = true
            lastAudioActiveTime = System.currentTimeMillis()
        }

        override fun onBeginningOfSpeech() {
            if (activeSessionId != sessionId) return
            lastAudioActiveTime = System.currentTimeMillis()
            endOfSpeechTime = 0L
        }

        override fun onRmsChanged(rmsdB: Float) {
            if (activeSessionId != sessionId) return
            lastAudioActiveTime = System.currentTimeMillis()
        }

        override fun onBufferReceived(buffer: ByteArray?) {
            if (activeSessionId != sessionId) return
            lastAudioActiveTime = System.currentTimeMillis()
        }

        override fun onEndOfSpeech() {
            if (activeSessionId != sessionId) return
            val now = System.currentTimeMillis()
            lastAudioActiveTime = now
            endOfSpeechTime = now
            // CRITICAL: Do NOT invalidate sessionId or destroy recognizer here!
            // Android delivers onResults() AFTER onEndOfSpeech(). Wait for onResults() or onError().
        }

        override fun onError(error: Int) {
            if (activeSessionId != sessionId) return
            lastAudioActiveTime = System.currentTimeMillis()

            // If we already captured a pending partial wake word before recognizer timed out/ended, deliver it!
            val bufferedUtterance = pendingPartialUtterance
            val bufferedWakeWord = pendingPartialWakeWord
            if (bufferedUtterance != null && bufferedWakeWord != null) {
                triggerWakeWordOnce(sessionId, bufferedUtterance, bufferedWakeWord)
                return
            }

            val isTimeout = error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT

            val delay = if (isTimeout) TIMEOUT_RETRY_DELAY_MS else ERROR_RETRY_DELAY_MS
            if (!isTimeout) {
                errorCount++
                lastErrorStr = getErrorMessage(error)
                lastErrorTimestamp = System.currentTimeMillis()
                updateDiagnostics()
            }

            scheduleWakeWordListen(delay)
        }

        override fun onResults(results: Bundle?) {
            if (activeSessionId != sessionId) return
            lastAudioActiveTime = System.currentTimeMillis()
            cancelPartialDebounce()

            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            if (!matches.isNullOrEmpty()) {
                var bestUtterance: String? = null
                var bestWakeWord: String? = null

                for (text in matches) {
                    val matched = matchWakeWord(text)
                    if (matched != null) {
                        if (bestUtterance == null || text.length > bestUtterance.length) {
                            bestUtterance = text
                            bestWakeWord = matched
                        }
                    }
                }

                if (bestUtterance != null && bestWakeWord != null) {
                    triggerWakeWordOnce(sessionId, bestUtterance, bestWakeWord)
                    return
                }
            }

            // Not a wake word -> cleanly recycle for next listen
            scheduleWakeWordListen(TIMEOUT_RETRY_DELAY_MS)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (activeSessionId != sessionId) return
            lastAudioActiveTime = System.currentTimeMillis()

            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return
            for (text in matches) {
                val matched = matchWakeWord(text) ?: continue

                // Instant trigger for explicit open-bar command
                val clean = text.lowercase(Locale.ROOT)
                if (BAR_WAKE_COMMANDS.any { clean.contains(it) }) {
                    triggerWakeWordOnce(sessionId, text, matched)
                    return
                }

                // Debounce standalone / ongoing partial results generously so "Swift <request>"
                // finishes in a single utterance instead of cutting the mic off prematurely at "Swift".
                pendingPartialUtterance = text
                pendingPartialWakeWord = matched
                partialDebounceRunnable?.let { mainHandler.removeCallbacks(it) }

                val afterWake = extractCommandAfterWakeWord(text)
                val waitMs = if (afterWake.isBlank()) STANDALONE_WAKE_DEBOUNCE_MS else COMMAND_WAKE_DEBOUNCE_MS
                val runnable = Runnable {
                    if (activeSessionId == sessionId && pendingPartialUtterance != null && pendingPartialWakeWord != null) {
                        triggerWakeWordOnce(sessionId, pendingPartialUtterance!!, pendingPartialWakeWord!!)
                    }
                }
                partialDebounceRunnable = runnable
                mainHandler.postDelayed(runnable, waitMs)
                return
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun createUserSpeechListener(sessionId: Long, retryAttempt: Int) = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (activeSessionId != sessionId) return
            isReadyForSpeech = true
            lastAudioActiveTime = System.currentTimeMillis()
        }

        override fun onBeginningOfSpeech() {
            if (activeSessionId != sessionId) return
            lastAudioActiveTime = System.currentTimeMillis()
            endOfSpeechTime = 0L
        }

        override fun onRmsChanged(rmsdB: Float) {
            if (activeSessionId != sessionId) return
            lastAudioActiveTime = System.currentTimeMillis()
        }

        override fun onBufferReceived(buffer: ByteArray?) {
            if (activeSessionId != sessionId) return
            lastAudioActiveTime = System.currentTimeMillis()
        }

        override fun onEndOfSpeech() {
            if (activeSessionId != sessionId) return
            val now = System.currentTimeMillis()
            lastAudioActiveTime = now
            endOfSpeechTime = now
            _state.value = MicrophoneState.PROCESSING_SPEECH
            updateDiagnostics()
        }

        override fun onError(error: Int) {
            if (activeSessionId != sessionId) return
            val bufferedPartial = pendingUserPartial?.trim().orEmpty()
            val languageFallbackNeeded = (error == 12 || error == 13) && retryAttempt == 0
            val transientBusyError = error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                error == SpeechRecognizer.ERROR_CLIENT ||
                error == SpeechRecognizer.ERROR_AUDIO ||
                error == 11 || // ERROR_SERVER_DISCONNECTED
                languageFallbackNeeded

            if (transientBusyError && bufferedPartial.isBlank() && retryAttempt < MAX_USER_HANDOFF_RETRIES) {
                if (languageFallbackNeeded) {
                    activeSpeechLanguageTag = Locale.getDefault().toLanguageTag()
                }
                Log.w(TAG, "Transient handoff error (${getErrorMessage(error)}); retrying user listen (${retryAttempt + 1})")
                restartCount++
                scheduleUserSpeechListen(retryAttempt + 1, forceDefaultLocale = languageFallbackNeeded)
                return
            }

            if ((error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) &&
                !isReadyForSpeech && bufferedPartial.isBlank() && retryAttempt == 0
            ) {
                Log.w(TAG, "Recognizer ended before ready; retrying user listen once cleanly")
                restartCount++
                scheduleUserSpeechListen(1)
                return
            }

            cleanUpCurrentRecognizer()

            if ((error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) &&
                bufferedPartial.isNotBlank()
            ) {
                _state.value = MicrophoneState.PROCESSING_SPEECH
                updateDiagnostics()
                userSpeechCallback?.invoke(bufferedPartial)
                return
            }

            _state.value = MicrophoneState.ERROR
            errorCount++
            lastErrorStr = getErrorMessage(error)
            lastErrorTimestamp = System.currentTimeMillis()
            updateDiagnostics()
            userSpeechErrorCallback?.invoke(getErrorMessage(error))
        }

        override fun onResults(results: Bundle?) {
            if (activeSessionId != sessionId) return
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val text = matches?.firstOrNull()?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: pendingUserPartial?.trim().orEmpty()
            cleanUpCurrentRecognizer()
            _state.value = MicrophoneState.PROCESSING_SPEECH
            updateDiagnostics()
            userSpeechCallback?.invoke(text)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (activeSessionId != sessionId) return
            lastAudioActiveTime = System.currentTimeMillis()
            val candidate = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
            if (!candidate.isNullOrBlank()) {
                pendingUserPartial = candidate
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun getErrorMessage(error: Int): String {
        return when (error) {
            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
            SpeechRecognizer.ERROR_CLIENT -> "Client error"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Insufficient permissions"
            SpeechRecognizer.ERROR_NETWORK -> "Network error"
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network timeout"
            SpeechRecognizer.ERROR_NO_MATCH -> "No speech match"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognizer busy"
            SpeechRecognizer.ERROR_SERVER -> "Server error"
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Speech timeout (no voice input)"
            else -> "Speech error $error"
        }
    }
}
