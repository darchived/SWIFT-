package com.example.system

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.ai.AiResponseResult
import com.example.data.ai.ResponseSource
import com.example.data.ai.SwiftAiService
import com.example.data.ai.UserIntent
import com.example.data.chat.SwiftChatHistoryStore
import com.example.data.model.ChatMessage
import com.example.data.model.ChatThread
import com.example.util.SwiftVoiceEngine
import com.example.util.configureAppCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

enum class AssistantOverlayState {
    IDLE,
    WAKE_DETECTED,
    LISTENING,
    PROCESSING,
    SPEAKING,
    ERROR
}

/**
 * Foreground Service maintaining SWIFT's Floating Assistant Bubble, Interaction Console HUD,
 * and unified voice coordination via [SwiftMicrophoneManager] and [SwiftFloatingPreferences].
 */
class SwiftFloatingOverlayService : Service() {

    companion object {
        private const val TAG = "SwiftOverlayService"
        const val CHANNEL_ID = "swift_overlay_channel"
        const val NOTIFICATION_ID = 2026
        const val ACTION_START = "com.example.system.ACTION_START_OVERLAY"
        const val ACTION_STOP = "com.example.system.ACTION_STOP_OVERLAY"
        const val ACTION_POWER_OFF = "com.example.system.ACTION_POWER_OFF"
        const val ACTION_TRIGGER_VOICE = "com.example.system.ACTION_TRIGGER_VOICE"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _isWakeWordListening = MutableStateFlow(false)
        val isWakeWordListening: StateFlow<Boolean> = _isWakeWordListening.asStateFlow()

        private val _overlayState = MutableStateFlow(AssistantOverlayState.IDLE)
        val overlayState: StateFlow<AssistantOverlayState> = _overlayState.asStateFlow()

        fun start(context: Context) {
            if (Settings.canDrawOverlays(context)) {
                val intent = Intent(context, SwiftFloatingOverlayService::class.java).apply {
                    action = ACTION_START
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } else {
                AppIntegrationManager.openOverlaySettings(context)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, SwiftFloatingOverlayService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }

    private lateinit var windowManager: WindowManager
    private lateinit var powerManager: PowerManager
    private var wakeLock: PowerManager.WakeLock? = null

    private var bubbleView: FrameLayout? = null
    private var bubbleBgDrawable: GradientDrawable? = null
    private var bubbleLogoTextView: TextView? = null

    private var hudOverlayView: LinearLayout? = null
    private var hudBgDrawable: GradientDrawable? = null
    private var hudHeaderTitleText: TextView? = null
    private var hudMessagesScroll: ScrollView? = null
    private var hudMessagesContainer: LinearLayout? = null
    private var hudStatusText: TextView? = null
    private var hudInputEditText: EditText? = null
    private var hudMicButton: Button? = null
    private var hudSendButton: Button? = null
    private var hudRetryButton: Button? = null
    private var scrollChipsView: HorizontalScrollView? = null
    private var isRecordingActive = false

    private lateinit var bubbleParams: WindowManager.LayoutParams
    private lateinit var hudParams: WindowManager.LayoutParams

    private var voiceEngine: SwiftVoiceEngine? = null
    private val micManager by lazy { SwiftMicrophoneManager.getInstance(this) }
    private val aiService by lazy { SwiftAiService(this) }
    private val chatStore by lazy { SwiftChatHistoryStore.getInstance(this) }
    private var wakeWordDetector: SwiftWakeWordDetector? = null

    private val serviceScope = CoroutineScope(Dispatchers.Main + Job())
    private var activeAiJob: Job? = null
    private var isAiProcessing = false
    private var lastFailedHudPrompt: String? = null
    private var isHudVisible = false
    private var currentSettings = FloatingCustomizationSettings()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        configureAppCheck(this, null)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        voiceEngine = SwiftVoiceEngine(this)
        createNotificationChannel()

        // Initialize Floating Customization & Power Preferences
        SwiftFloatingPreferences.init(this)
        SwiftAssistantPowerPrefs.init(this)
        currentSettings = SwiftFloatingPreferences.loadSettings(this)

        // Acquire partial wake lock to allow keyword spotting when device screen is turned off
        try {
            wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Swift::WakeLockServiceTag").apply {
                setReferenceCounted(false)
            }
            wakeLock?.acquire(24 * 60 * 60 * 1000L)
        } catch (e: Exception) {
            Log.e(TAG, "Error acquiring wake lock: ${e.message}")
        }

        // Initialize Continuous Wake Word Detector for 'Swift' / 'Swifty'
        wakeWordDetector = SwiftWakeWordDetector(this) { utterance, wakeWord ->
            onWakeWordTriggered(utterance, wakeWord)
        }

        // Observe preference updates and dynamically apply to real floating overlay
        serviceScope.launch {
            SwiftFloatingPreferences.settingsFlow.collect { settings ->
                currentSettings = settings
                applyCustomization(settings)
            }
        }

        // Keep floating HUD synced with persistent shared conversation threads
        serviceScope.launch(Dispatchers.Main) {
            chatStore.activeThread.collect { thread ->
                renderHudThread(thread)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_POWER_OFF -> {
                SwiftAssistantPowerPrefs.setEnabled(this, false)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TRIGGER_VOICE -> {
                SwiftAssistantPowerPrefs.setEnabled(this, true)
                startVoiceRecognition(openBarOnResult = false)
            }
            else -> {
                SwiftAssistantPowerPrefs.setEnabled(this, true)
                startForegroundSafely()
                _isRunning.value = true

                if (bubbleView == null) {
                    initFloatingBubble()
                    initHudOverlay()
                    applyCustomization(currentSettings)
                }

                // Start continuous background wake word listening
                wakeWordDetector?.start()
                _isWakeWordListening.value = true
            }
        }
        return START_STICKY
    }

    private fun startForegroundSafely() {
        val notification = buildForegroundNotification()
        val hasMicPermission = androidx.core.content.ContextCompat.checkSelfPermission(
            this,
            android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                if (hasMicPermission) {
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                if (hasMicPermission) {
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Fallback in startForegroundSafely: ${e.message}", e)
            try {
                startForeground(NOTIFICATION_ID, notification)
            } catch (e2: Exception) {
                Log.e(TAG, "Critical startForeground fallback failed: ${e2.message}", e2)
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "SWIFT Universal Assistant",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps SWIFT voice wake active and available over all apps"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildForegroundNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        val voiceIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, SwiftFloatingOverlayService::class.java).apply { action = ACTION_TRIGGER_VOICE },
            PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, SwiftFloatingOverlayService::class.java).apply { action = ACTION_POWER_OFF },
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("SWIFT Voice Assistant is Active")
            .setContentText("Say \"Swift\" or \"Swifty\" · Tap mic or bubble to interact")
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .addAction(R.drawable.ic_launcher_foreground, "🎙️ Talk", voiceIntent)
            .addAction(R.drawable.ic_launcher_foreground, "✖ Close", stopIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun updateBubbleStateAppearance(state: AssistantOverlayState) {
        _overlayState.value = state
        val strokeColorHex = when (state) {
            AssistantOverlayState.IDLE -> currentSettings.idleOutlineColor
            AssistantOverlayState.WAKE_DETECTED -> currentSettings.wakeDetectedOutlineColor
            AssistantOverlayState.LISTENING -> currentSettings.listeningOutlineColor
            AssistantOverlayState.PROCESSING -> currentSettings.processingOutlineColor
            AssistantOverlayState.SPEAKING -> currentSettings.speakingOutlineColor
            AssistantOverlayState.ERROR -> currentSettings.errorOutlineColor
        }

        try {
            val strokeColor = Color.parseColor(strokeColorHex)
            if (currentSettings.outlineEnabled) {
                if (currentSettings.outlineDashed) {
                    bubbleBgDrawable?.setStroke(
                        dpToPx(currentSettings.outlineThicknessDp),
                        strokeColor,
                        dpToPx(6).toFloat(),
                        dpToPx(4).toFloat()
                    )
                } else {
                    bubbleBgDrawable?.setStroke(dpToPx(currentSettings.outlineThicknessDp), strokeColor)
                }
            }
            bubbleView?.invalidate()
        } catch (e: Exception) {
            Log.w(TAG, "Error updating state color: ${e.message}")
        }
    }

    private fun onWakeWordTriggered(rawUtterance: String, matchedWakeWord: String) {
        serviceScope.launch(Dispatchers.Main) {
            updateBubbleStateAppearance(AssistantOverlayState.WAKE_DETECTED)
            val clean = rawUtterance.lowercase(Locale.ROOT).trim()
            Log.i(TAG, "onWakeWordTriggered: utterance='$clean', matchedWakeWord='$matchedWakeWord'")

            // 1. Gentle non-blocking haptic acknowledgment (never steals audio focus)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val vibratorManager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                    vibratorManager?.defaultVibrator?.vibrate(
                        VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE)
                    )
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    @Suppress("DEPRECATION")
                    val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                    vibrator?.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(60)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Vibration error: ${e.message}")
            }

            // Extract the command portion using word-boundary wake-word removal
            val command = SwiftMicrophoneManager.extractCommandAfterWakeWord(rawUtterance)
            val lowerCommand = command.lowercase(Locale.ROOT)

            // CRITICAL RULE 1: SAYING "SWIFT" ALONE -> LISTEN IMMEDIATELY (do NOT disconnect mic for TTS)
            if (command.isBlank()) {
                Log.i(TAG, "Pure assistant name detected. Transitioning directly to user listening.")
                startVoiceRecognition(openBarOnResult = false)
                return@launch
            }

            // CRITICAL RULE 2: OPEN BAR COMMAND -> "Swift open bar", "Hey Swift open bar", "open bar"
            if (lowerCommand == "open bar" || lowerCommand == "open the bar" ||
                lowerCommand.contains("open bar") || lowerCommand.contains("open console")
            ) {
                Log.i(TAG, "Explicit Open Bar command recognized. Opening Interaction Console HUD silently.")
                showHud()
                hudStatusText?.text = "Say \"Swift\" or type below."
                updateBubbleStateAppearance(AssistantOverlayState.IDLE)
                micManager.resumeWakeWordListening()
                return@launch
            }

            // CRITICAL RULE 3: DIRECT REQUEST WITH WAKE WORD -> Execute automatically without verbal chatter
            Log.i(TAG, "Direct request detected with wake word: '$command'")
            updateBubbleStateAppearance(AssistantOverlayState.PROCESSING)
            executeUserPrompt(command, fromVoice = true)
        }
    }

    private fun initFloatingBubble() {
        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "Overlay permission not granted; skipping view inflation.")
            return
        }

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        bubbleParams = WindowManager.LayoutParams(
            dpToPx(currentSettings.imageSizeDp),
            dpToPx(currentSettings.imageSizeDp),
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 350
        }

        bubbleView = FrameLayout(this).apply {
            bubbleLogoTextView = TextView(context).apply {
                text = currentSettings.customIconName.ifBlank { "SW" }
                setTextColor(Color.WHITE)
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            }
            val lp = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ).apply {
                gravity = Gravity.CENTER
            }
            addView(bubbleLogoTextView, lp)
        }

        var initialX = 0
        var initialY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var isDragging = false

        bubbleView?.setOnTouchListener { _, event ->
            val sensitivity = currentSettings.dragSensitivity.coerceIn(0.5f, 2.0f)
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = bubbleParams.x
                    initialY = bubbleParams.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val deltaX = ((event.rawX - touchStartX) * sensitivity).toInt()
                    val deltaY = ((event.rawY - touchStartY) * sensitivity).toInt()
                    if (Math.abs(deltaX) > 10 || Math.abs(deltaY) > 10) {
                        isDragging = true
                        bubbleParams.x = initialX + deltaX
                        bubbleParams.y = initialY + deltaY
                        try {
                            windowManager.updateViewLayout(bubbleView, bubbleParams)
                        } catch (e: Exception) {
                            Log.w(TAG, "Bubble drag update failed: ${e.message}")
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDragging) {
                        toggleHud()
                    }
                    true
                }
                else -> false
            }
        }

        try {
            windowManager.addView(bubbleView, bubbleParams)
        } catch (e: Exception) {
            Log.e(TAG, "Error adding bubble view", e)
        }
    }

    private fun initHudOverlay() {
        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val displayMetrics = resources.displayMetrics
        val width = (displayMetrics.widthPixels * currentSettings.panelWidthPercent).toInt()

        hudParams = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
            y = dpToPx(120)
        }

        hudOverlayView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpToPx(18), dpToPx(16), dpToPx(18), dpToPx(16))

            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_OUTSIDE) {
                    hideHud()
                    true
                } else {
                    false
                }
            }

            // HEADER
            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val titleText = TextView(context).apply {
                text = "⚡ SWIFT Assistant"
                setTextColor(Color.WHITE)
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            hudHeaderTitleText = titleText
            headerRow.addView(titleText)

            val newChatBtn = Button(context).apply {
                text = "+ New"
                setTextColor(Color.parseColor("#38BDF8"))
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                val btnBg = GradientDrawable().apply {
                    cornerRadius = dpToPx(8).toFloat()
                    setColor(Color.parseColor("#1E2430"))
                    setStroke(dpToPx(1), Color.parseColor("#334155"))
                }
                background = btnBg
                setPadding(dpToPx(10), dpToPx(2), dpToPx(10), dpToPx(2))
                setOnClickListener {
                    if (isAiProcessing) {
                        cancelHudAiRequest()
                    }
                    chatStore.createNewThread(source = "bar")
                    hudRetryButton?.visibility = View.GONE
                    hudStatusText?.text = "Started a new chat thread."
                }
            }
            val newChatLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dpToPx(30)
            ).apply {
                marginEnd = dpToPx(6)
            }
            headerRow.addView(newChatBtn, newChatLp)

            val openHistoryBtn = Button(context).apply {
                text = "History"
                setTextColor(Color.parseColor("#E2E8F0"))
                textSize = 11f
                val btnBg = GradientDrawable().apply {
                    cornerRadius = dpToPx(8).toFloat()
                    setColor(Color.parseColor("#1E2430"))
                    setStroke(dpToPx(1), Color.parseColor("#334155"))
                }
                background = btnBg
                setPadding(dpToPx(10), dpToPx(2), dpToPx(10), dpToPx(2))
                setOnClickListener {
                    val appIntent = Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        putExtra("open_assistant_history", true)
                    }
                    context.startActivity(appIntent)
                    hideHud()
                }
            }
            val historyLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dpToPx(30)
            ).apply {
                marginEnd = dpToPx(4)
            }
            headerRow.addView(openHistoryBtn, historyLp)

            val closeBtn = Button(context).apply {
                text = "✕"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 14f
                background = null
                setPadding(dpToPx(6), 0, dpToPx(6), 0)
                setOnClickListener { hideHud() }
            }
            headerRow.addView(closeBtn)
            addView(headerRow)

            // PERSISTENT SCROLLABLE CHAT HISTORY TRANSCRIPT (NEVER DELETED ON BAR CLOSE)
            hudMessagesContainer = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dpToPx(4), 0, dpToPx(4))
            }
            hudMessagesScroll = ScrollView(context).apply {
                isVerticalScrollBarEnabled = true
                addView(
                    hudMessagesContainer,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            val scrollLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dpToPx(200)
            ).apply {
                topMargin = dpToPx(8)
                bottomMargin = dpToPx(4)
            }
            addView(hudMessagesScroll, scrollLp)

            // COMPACT LIVE STATUS LINE (Listening / Streaming indicator)
            hudStatusText = TextView(context).apply {
                text = "Say \"Swift\" or type below — chat history is saved automatically."
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 11f
                setPadding(0, dpToPx(2), 0, dpToPx(4))
            }
            addView(hudStatusText)

            renderHudThread(chatStore.getActiveThread())

            // CONTEXTUAL RETRY BUTTON (shown ONLY after an AI failure)
            hudRetryButton = Button(context).apply {
                text = "↻ Retry Request"
                textSize = 11f
                setTextColor(Color.WHITE)
                visibility = View.GONE
                val retryBg = GradientDrawable().apply {
                    cornerRadius = dpToPx(10).toFloat()
                    setColor(Color.parseColor("#B91C1C"))
                }
                background = retryBg
                setPadding(dpToPx(12), dpToPx(4), dpToPx(12), dpToPx(4))
                setOnClickListener {
                    val promptToRetry = lastFailedHudPrompt
                    if (!promptToRetry.isNullOrBlank() && !isAiProcessing) {
                        visibility = View.GONE
                        executeUserPrompt(promptToRetry, fromVoice = false)
                    }
                }
            }
            val retryLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dpToPx(34)
            ).apply {
                bottomMargin = dpToPx(6)
            }
            addView(hudRetryButton, retryLp)

            // QUICK ACTION HORIZONTAL CHIPS
            val scrollChips = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                visibility = View.GONE
            }
            scrollChipsView = scrollChips
            val chipsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            val actions = listOf(
                "🎙️ Voice Command" to { startVoiceRecognition() },
                "📱 Open App" to { handleQuickAction("Say any application name to launch...") { startVoiceRecognition() } },
                "📷 Camera" to { handleQuickAction("Launching camera...") { AppIntegrationManager.launchCamera(context) } },
                "📁 Files" to { handleQuickAction("Opening file access...") { AppIntegrationManager.openAllFilesAccessSettings(context) } },
                "🏠 Home" to { AppIntegrationManager.performHome(context) },
                "⚡ Open SWIFT App" to {
                    val appIntent = Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(appIntent)
                    hideHud()
                }
            )

            actions.forEach { (label, action) ->
                val btn = Button(context).apply {
                    text = label
                    textSize = 11f
                    setTextColor(Color.WHITE)
                    val btnBg = GradientDrawable().apply {
                        cornerRadius = dpToPx(12).toFloat()
                        setColor(Color.parseColor("#1E2430"))
                        setStroke(dpToPx(1), Color.parseColor("#334155"))
                    }
                    background = btnBg
                    setPadding(dpToPx(12), dpToPx(4), dpToPx(12), dpToPx(4))
                    setOnClickListener { action.invoke() }
                }
                val chipLp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dpToPx(38)
                ).apply {
                    marginEnd = dpToPx(8)
                }
                chipsRow.addView(btn, chipLp)
            }
            scrollChips.addView(chipsRow)
            addView(scrollChips)

            // INPUT & SEND ROW
            val inputRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dpToPx(10), 0, 0)
            }

            hudInputEditText = EditText(context).apply {
                hint = "Type prompt or task..."
                setHintTextColor(Color.parseColor("#64748B"))
                setTextColor(Color.WHITE)
                textSize = 13f
                val inputBg = GradientDrawable().apply {
                    cornerRadius = dpToPx(12).toFloat()
                    setColor(Color.parseColor("#151821"))
                    setStroke(dpToPx(1), Color.parseColor("#263238"))
                }
                background = inputBg
                setPadding(dpToPx(12), dpToPx(8), dpToPx(12), dpToPx(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dpToPx(8)
                }
            }
            inputRow.addView(hudInputEditText)

            hudMicButton = Button(context).apply {
                text = "🎙️"
                textSize = 14f
                setTextColor(Color.BLACK)
                setPadding(dpToPx(12), dpToPx(6), dpToPx(12), dpToPx(6))
                setOnClickListener { startVoiceRecognition() }
            }
            val micLp = LinearLayout.LayoutParams(dpToPx(44), dpToPx(40)).apply {
                marginEnd = dpToPx(6)
            }
            inputRow.addView(hudMicButton, micLp)

            hudSendButton = Button(context).apply {
                text = "➤"
                textSize = 14f
                setTextColor(Color.BLACK)
                setPadding(dpToPx(12), dpToPx(6), dpToPx(12), dpToPx(6))
                setOnClickListener {
                    if (isAiProcessing) {
                        cancelHudAiRequest()
                    } else {
                        val prompt = hudInputEditText?.text?.toString()?.trim() ?: ""
                        if (prompt.isNotEmpty()) {
                            hudRetryButton?.visibility = View.GONE
                            executeUserPrompt(prompt, fromVoice = false)
                            hudInputEditText?.setText("")
                        }
                    }
                }
            }
            val sendLp = LinearLayout.LayoutParams(dpToPx(44), dpToPx(40))
            inputRow.addView(hudSendButton, sendLp)

            addView(inputRow)
        }
    }

    /**
     * Dynamically applies [FloatingCustomizationSettings] to both the floating bubble
     * and the Interaction Console HUD in real time.
     */
    fun applyCustomization(settings: FloatingCustomizationSettings) {
        currentSettings = settings

        // 1. Update Bubble View
        bubbleView?.let { bubble ->
            val bg = GradientDrawable().apply {
                when (settings.bubbleShape.uppercase()) {
                    "CIRCLE" -> shape = GradientDrawable.OVAL
                    "ROUNDED_SQUARE", "SQUIRCLE" -> {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dpToPx(settings.bubbleCornerRadiusDp).toFloat()
                    }
                    else -> {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 0f
                    }
                }

                val bgColorInt = try {
                    val base = Color.parseColor(settings.bubbleBgColor)
                    val alpha = (settings.bubbleBgOpacity * 255).toInt().coerceIn(0, 255)
                    Color.argb(alpha, Color.red(base), Color.green(base), Color.blue(base))
                } catch (e: Exception) {
                    Color.parseColor("#0F1115")
                }

                if (settings.useGradient) {
                    val start = try { Color.parseColor(settings.gradientStartColor) } catch (e: Exception) { Color.parseColor("#0F1115") }
                    val end = try { Color.parseColor(settings.gradientEndColor) } catch (e: Exception) { Color.parseColor("#1E2430") }
                    colors = intArrayOf(start, end)
                    orientation = when (settings.gradientDirection.uppercase()) {
                        "HORIZONTAL" -> GradientDrawable.Orientation.LEFT_RIGHT
                        "DIAGONAL" -> GradientDrawable.Orientation.TL_BR
                        else -> GradientDrawable.Orientation.TOP_BOTTOM
                    }
                } else {
                    setColor(bgColorInt)
                }

                if (settings.outlineEnabled) {
                    val strokeColor = try { Color.parseColor(settings.outlineColor) } catch (e: Exception) { Color.parseColor("#38BDF8") }
                    if (settings.outlineDashed) {
                        setStroke(dpToPx(settings.outlineThicknessDp), strokeColor, dpToPx(6).toFloat(), dpToPx(4).toFloat())
                    } else {
                        setStroke(dpToPx(settings.outlineThicknessDp), strokeColor)
                    }
                } else {
                    setStroke(0, Color.TRANSPARENT)
                }
            }

            bubble.background = bg
            bubbleBgDrawable = bg
            bubble.elevation = dpToPx((settings.panelShadowElevationDp / 2).coerceAtLeast(4)).toFloat()

            bubbleLogoTextView?.apply {
                text = settings.customIconName.ifBlank { "SW" }
                setTextColor(try { Color.parseColor(settings.textColor) } catch (e: Exception) { Color.WHITE })
                textSize = (15f * settings.fontScale).coerceIn(10f, 26f)
                alpha = settings.imageOpacity
                scaleX = settings.imageScale
                scaleY = settings.imageScale
            }

            bubbleParams.width = dpToPx(settings.imageSizeDp)
            bubbleParams.height = dpToPx(settings.imageSizeDp)
            try {
                windowManager.updateViewLayout(bubble, bubbleParams)
            } catch (e: Exception) {
                Log.w(TAG, "Failed updating bubble view layout: ${e.message}")
            }
        }

        // 2. Update HUD Overlay View
        hudOverlayView?.let { hud ->
            val hudBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(settings.panelCornerRadiusDp).toFloat()
                val baseColor = try { Color.parseColor(settings.panelBgColor) } catch (e: Exception) { Color.parseColor("#0D0F14") }
                val alpha = (settings.panelBgOpacity * 255).toInt().coerceIn(0, 255)
                setColor(Color.argb(alpha, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor)))
                if (settings.panelOutlineEnabled) {
                    val strokeCol = try { Color.parseColor(settings.panelOutlineColor) } catch (e: Exception) { Color.parseColor("#263238") }
                    setStroke(dpToPx(settings.panelOutlineThicknessDp), strokeCol)
                } else {
                    setStroke(0, Color.TRANSPARENT)
                }
            }
            hud.background = hudBg
            hudBgDrawable = hudBg
            hud.elevation = dpToPx(settings.panelShadowElevationDp).toFloat()

            hudMicButton?.apply {
                val micBg = GradientDrawable().apply {
                    cornerRadius = dpToPx(settings.buttonCornerRadiusDp).toFloat()
                    setColor(try { Color.parseColor(settings.micButtonColor) } catch (e: Exception) { Color.parseColor("#38BDF8") })
                }
                background = micBg
            }

            hudSendButton?.apply {
                val sendBg = GradientDrawable().apply {
                    cornerRadius = dpToPx(settings.buttonCornerRadiusDp).toFloat()
                    setColor(try { Color.parseColor(settings.sendButtonColor) } catch (e: Exception) { Color.parseColor("#22C55E") })
                }
                background = sendBg
            }

            val displayMetrics = resources.displayMetrics
            hudParams.width = (displayMetrics.widthPixels * settings.panelWidthPercent).toInt()
            try {
                if (isHudVisible) {
                    windowManager.updateViewLayout(hud, hudParams)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed updating HUD view layout: ${e.message}")
            }
        }
    }

    private fun handleQuickAction(statusPrompt: String, action: () -> Unit) {
        hudStatusText?.text = statusPrompt
        serviceScope.launch {
            delay(400)
            action.invoke()
        }
    }

    private fun toggleHud() {
        if (isHudVisible) {
            hideHud()
        } else {
            showHud()
        }
    }

    private fun renderHudThread(thread: ChatThread) {
        val container = hudMessagesContainer ?: return
        hudHeaderTitleText?.text = if (thread.title == "New Chat") {
            "⚡ SWIFT Assistant"
        } else {
            "⚡ ${thread.title}"
        }

        container.removeAllViews()
        val recent = thread.messages.takeLast(30)
        recent.forEach { msg ->
            val isUser = msg.sender == "user"
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = if (isUser) Gravity.END else Gravity.START
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dpToPx(6)
                }
            }

            if (!isUser && !msg.sourceLabel.isNullOrBlank()) {
                val badgeView = TextView(this).apply {
                    text = msg.sourceLabel
                    textSize = 9.5f
                    setTextColor(
                        if (msg.isError) Color.parseColor("#FCA5A5")
                        else Color.parseColor("#38BDF8")
                    )
                    setPadding(dpToPx(2), 0, dpToPx(2), dpToPx(2))
                }
                row.addView(badgeView)
            }

            val bubble = TextView(this).apply {
                text = msg.text
                textSize = 12.5f
                setTextColor(if (isUser) Color.WHITE else Color.parseColor("#E2E8F0"))
                val bubbleBg = GradientDrawable().apply {
                    cornerRadius = dpToPx(12).toFloat()
                    setColor(
                        when {
                            isUser -> Color.parseColor("#1D4ED8")
                            msg.isError -> Color.parseColor("#3F1D22")
                            else -> Color.parseColor("#1E2430")
                        }
                    )
                    if (!isUser) {
                        setStroke(
                            dpToPx(1),
                            if (msg.isError) Color.parseColor("#EF4444") else Color.parseColor("#334155")
                        )
                    }
                }
                background = bubbleBg
                setPadding(dpToPx(10), dpToPx(7), dpToPx(10), dpToPx(7))
                maxWidth = dpToPx(260)
            }
            row.addView(bubble)
            container.addView(row)
        }

        hudMessagesScroll?.post {
            hudMessagesScroll?.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun showHud() {
        if (!isHudVisible && hudOverlayView != null) {
            try {
                windowManager.addView(hudOverlayView, hudParams)
                isHudVisible = true
                // Restore persistent chat thread without clearing or deleting previous messages
                renderHudThread(chatStore.getActiveThread())
            } catch (e: Exception) {
                Log.e(TAG, "Error displaying HUD overlay", e)
            }
        }
    }

    private fun hideHud() {
        if (isHudVisible && hudOverlayView != null) {
            try {
                windowManager.removeView(hudOverlayView)
                isHudVisible = false
            } catch (e: Exception) {
                Log.e(TAG, "Error removing HUD overlay", e)
            }
        }
    }

    private fun startVoiceRecognition(openBarOnResult: Boolean = false) {
        updateBubbleStateAppearance(AssistantOverlayState.LISTENING)
        hudStatusText?.text = "🎙️ Listening... Speak your command now."
        voiceEngine?.setListening()

        micManager.startListeningToUser(
            owner = "InteractiveConsole",
            onResult = { text ->
                if (text.isNotBlank()) {
                    val clean = text.lowercase(Locale.ROOT).trim()
                    if (clean == "open bar" || clean.contains("open bar") || clean.contains("open console")) {
                        showHud()
                        hudStatusText?.text = "Interaction Console opened."
                        voiceEngine?.setIdle()
                        updateBubbleStateAppearance(AssistantOverlayState.IDLE)
                        micManager.resumeWakeWordListening()
                    } else {
                        if (openBarOnResult) {
                            showHud()
                        }
                        updateBubbleStateAppearance(AssistantOverlayState.PROCESSING)
                        executeUserPrompt(text, fromVoice = true)
                    }
                } else {
                    voiceEngine?.setIdle()
                    updateBubbleStateAppearance(AssistantOverlayState.IDLE)
                    micManager.resumeWakeWordListening()
                }
            },
            onError = { errorMsg ->
                hudStatusText?.text = "Listening paused: $errorMsg. Say \"Swift\" or tap mic to speak."
                voiceEngine?.setIdle()
                updateBubbleStateAppearance(AssistantOverlayState.IDLE)
                micManager.resumeWakeWordListening()
            }
        )
    }

    private fun setHudProcessingState(processing: Boolean) {
        isAiProcessing = processing
        hudSendButton?.text = if (processing) "■" else "➤"
    }

    private fun cancelHudAiRequest() {
        activeAiJob?.cancel()
        activeAiJob = null
        setHudProcessingState(false)
        val active = chatStore.getActiveThread()
        val pending = active.messages.lastOrNull { it.sender == "swift" && it.sourceLabel == "Streaming..." }
        if (pending != null) {
            val finalText = if (pending.text == "Thinking..." || pending.text.isBlank()) {
                "Request cancelled."
            } else {
                "${pending.text}\n\n[Cancelled]"
            }
            chatStore.updateMessage(active.id, pending.id, persistToDisk = true) { prev ->
                prev.copy(text = finalText, isError = false, sourceLabel = "Cancelled")
            }
        }
        hudStatusText?.text = "Request cancelled."
        voiceEngine?.setIdle()
        updateBubbleStateAppearance(AssistantOverlayState.IDLE)
    }

    private fun executeUserPrompt(prompt: String, fromVoice: Boolean = false) {
        val clean = prompt.trim()
            .replace(Regex("\\b(\\w+)\\s+\\1\\b", RegexOption.IGNORE_CASE), "$1")

        if (clean.isBlank()) return

        if (isAiProcessing) {
            hudStatusText?.text = "Still processing previous request — tap ■ to cancel."
            return
        }

        val intent = com.example.data.ai.SwiftIntentRouter.classify(clean)
        Log.i(TAG, "executeUserPrompt: prompt='$clean' -> classified as $intent")

        if (intent is UserIntent.WakeAcknowledge) {
            hudRetryButton?.visibility = View.GONE
            if (fromVoice) {
                startVoiceRecognition(openBarOnResult = false)
            } else {
                val targetThreadId = chatStore.getActiveThread().id
                chatStore.appendMessage(targetThreadId, ChatMessage(sender = "user", text = clean))
                chatStore.appendMessage(
                    targetThreadId,
                    ChatMessage(
                        sender = "swift",
                        text = "I'm here! Ask me anything or give a command.",
                        isLocalFallback = true,
                        sourceLabel = "Ready"
                    )
                )
                hudStatusText?.text = "Ready."
                updateBubbleStateAppearance(AssistantOverlayState.IDLE)
            }
            return
        }

        val targetThreadId = chatStore.getActiveThread().id
        chatStore.appendMessage(targetThreadId, ChatMessage(sender = "user", text = clean))

        when (intent) {
            is UserIntent.WakeAcknowledge -> Unit
            is UserIntent.LaunchApp -> {
                hideHud()
                val launchRes = AppIntegrationManager.launchAppByName(this, intent.appQuery)
                val reply = if (launchRes.success && intent.friendlyConfirmation.isNotBlank()) {
                    intent.friendlyConfirmation
                } else {
                    launchRes.message
                }
                chatStore.appendMessage(
                    targetThreadId,
                    ChatMessage(sender = "swift", text = reply, isLocalFallback = true, sourceLabel = "Device Control")
                )
                hudStatusText?.text = reply
                voiceEngine?.setIdle()
                updateBubbleStateAppearance(AssistantOverlayState.IDLE)
                if (fromVoice || _isWakeWordListening.value) {
                    micManager.resumeWakeWordListening()
                }
            }
            is UserIntent.ToggleFlashlight -> {
                val msg = AppIntegrationManager.toggleFlashlight(this, intent.turnOn)
                chatStore.appendMessage(
                    targetThreadId,
                    ChatMessage(sender = "swift", text = msg, isLocalFallback = true, sourceLabel = "Device Control")
                )
                hudStatusText?.text = msg
                voiceEngine?.setIdle()
                updateBubbleStateAppearance(AssistantOverlayState.IDLE)
                if (fromVoice || _isWakeWordListening.value) {
                    micManager.resumeWakeWordListening()
                }
            }
            is UserIntent.StartRecording -> {
                val msg = if (!isRecordingActive) {
                    val res = AppIntegrationManager.startScreenRecording(this)
                    isRecordingActive = true
                    res.message
                } else {
                    "Screen recording is already active."
                }
                chatStore.appendMessage(
                    targetThreadId,
                    ChatMessage(sender = "swift", text = "🎥 $msg", isLocalFallback = true, sourceLabel = "Device Control")
                )
                hudStatusText?.text = msg
                voiceEngine?.setIdle()
                updateBubbleStateAppearance(AssistantOverlayState.IDLE)
                if (fromVoice || _isWakeWordListening.value) {
                    micManager.resumeWakeWordListening()
                }
            }
            is UserIntent.StopRecording -> {
                val msg = if (isRecordingActive) {
                    val res = AppIntegrationManager.stopScreenRecording(this)
                    isRecordingActive = false
                    res.message
                } else {
                    "No active screen recording."
                }
                chatStore.appendMessage(
                    targetThreadId,
                    ChatMessage(sender = "swift", text = "✅ $msg", isLocalFallback = true, sourceLabel = "Device Control")
                )
                hudStatusText?.text = msg
                voiceEngine?.setIdle()
                updateBubbleStateAppearance(AssistantOverlayState.IDLE)
                if (fromVoice || _isWakeWordListening.value) {
                    micManager.resumeWakeWordListening()
                }
            }
            is UserIntent.OpenBar -> {
                showHud()
                hudRetryButton?.visibility = View.GONE
                chatStore.appendMessage(
                    targetThreadId,
                    ChatMessage(sender = "swift", text = "Interaction Console is open.", isLocalFallback = true, sourceLabel = "Console")
                )
                hudStatusText?.text = "Interaction Console ready."
                voiceEngine?.setIdle()
                updateBubbleStateAppearance(AssistantOverlayState.IDLE)
                if (fromVoice || _isWakeWordListening.value) {
                    micManager.resumeWakeWordListening()
                }
            }
            is UserIntent.SystemHome -> {
                AppIntegrationManager.performHome(this)
                chatStore.appendMessage(
                    targetThreadId,
                    ChatMessage(sender = "swift", text = "Returned to home screen.", isLocalFallback = true, sourceLabel = "Device Control")
                )
                voiceEngine?.setIdle()
                updateBubbleStateAppearance(AssistantOverlayState.IDLE)
                if (fromVoice || _isWakeWordListening.value) {
                    micManager.resumeWakeWordListening()
                }
            }
            is UserIntent.NoteAction -> {
                val msg = "Opening Notes for: ${intent.content}"
                chatStore.appendMessage(
                    targetThreadId,
                    ChatMessage(sender = "swift", text = msg, isLocalFallback = true, sourceLabel = "Notes")
                )
                hudStatusText?.text = msg
                AppIntegrationManager.launchAppByName(this, "Notes")
                voiceEngine?.setIdle()
                updateBubbleStateAppearance(AssistantOverlayState.IDLE)
                if (fromVoice || _isWakeWordListening.value) {
                    micManager.resumeWakeWordListening()
                }
            }
            is UserIntent.Conversation -> {
                if (fromVoice && !isHudVisible) {
                    showHud()
                }
                hudRetryButton?.visibility = View.GONE
                hudStatusText?.text = "⚡ Streaming response from Gemini AI..."
                setHudProcessingState(true)
                updateBubbleStateAppearance(AssistantOverlayState.PROCESSING)

                val placeholderId = java.util.UUID.randomUUID().toString()
                chatStore.appendMessage(
                    targetThreadId,
                    ChatMessage(
                        id = placeholderId,
                        sender = "swift",
                        text = "Thinking...",
                        sourceLabel = "Streaming..."
                    )
                )

                activeAiJob?.cancel()
                activeAiJob = serviceScope.launch {
                    try {
                        val result = aiService.sendMessageDetailed(intent.query) { partial ->
                            serviceScope.launch(Dispatchers.Main) {
                                chatStore.updateMessage(targetThreadId, placeholderId, persistToDisk = false) { prev ->
                                    prev.copy(text = partial, sourceLabel = "Streaming...")
                                }
                            }
                        }

                        when (result) {
                            is AiResponseResult.Success -> {
                                lastFailedHudPrompt = null
                                hudRetryButton?.visibility = View.GONE
                                chatStore.updateMessage(targetThreadId, placeholderId, persistToDisk = true) { prev ->
                                    prev.copy(
                                        text = result.text,
                                        isError = false,
                                        isLocalFallback = result.source != ResponseSource.GEMINI_CLOUD,
                                        sourceLabel = if (result.source == ResponseSource.GEMINI_CLOUD) {
                                            "Gemini AI · ${result.modelUsed}"
                                        } else {
                                            result.source.badge
                                        },
                                        retryPrompt = null
                                    )
                                }
                                hudStatusText?.text = "Saved to chat history."
                                voiceEngine?.setIdle()
                                updateBubbleStateAppearance(AssistantOverlayState.IDLE)
                            }
                            is AiResponseResult.Error -> {
                                lastFailedHudPrompt = intent.query
                                hudRetryButton?.visibility = if (result.canRetry) View.VISIBLE else View.GONE
                                chatStore.updateMessage(targetThreadId, placeholderId, persistToDisk = true) { prev ->
                                    prev.copy(
                                        text = result.userMessage,
                                        isError = true,
                                        isLocalFallback = false,
                                        sourceLabel = result.errorType.label,
                                        retryPrompt = if (result.canRetry) intent.query else null
                                    )
                                }
                                hudStatusText?.text = "${result.errorType.label} — tap Retry or try again."
                                voiceEngine?.setIdle()
                                updateBubbleStateAppearance(AssistantOverlayState.ERROR)
                            }
                        }
                    } catch (e: CancellationException) {
                        voiceEngine?.setIdle()
                        updateBubbleStateAppearance(AssistantOverlayState.IDLE)
                        throw e
                    } catch (e: Exception) {
                        lastFailedHudPrompt = intent.query
                        hudRetryButton?.visibility = View.VISIBLE
                        chatStore.updateMessage(targetThreadId, placeholderId, persistToDisk = true) { prev ->
                            prev.copy(
                                text = "Couldn't complete that request (${e.message ?: "Unexpected error"}).",
                                isError = true,
                                sourceLabel = "Error",
                                retryPrompt = intent.query
                            )
                        }
                        hudStatusText?.text = "Error — tap Retry."
                        voiceEngine?.setIdle()
                        updateBubbleStateAppearance(AssistantOverlayState.ERROR)
                    } finally {
                        setHudProcessingState(false)
                        if (fromVoice || _isWakeWordListening.value) {
                            micManager.resumeWakeWordListening()
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        activeAiJob?.cancel()
        _isRunning.value = false
        _isWakeWordListening.value = false
        _overlayState.value = AssistantOverlayState.IDLE

        wakeWordDetector?.stop()
        wakeWordDetector = null

        micManager.stopListening()

        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (e: Exception) {}
        wakeLock = null

        voiceEngine?.destroy()
        voiceEngine = null

        if (bubbleView != null) {
            try { windowManager.removeView(bubbleView) } catch (e: Exception) {}
            bubbleView = null
        }
        if (hudOverlayView != null && isHudVisible) {
            try { windowManager.removeView(hudOverlayView) } catch (e: Exception) {}
        }
        hudOverlayView = null
        isHudVisible = false
    }
}
