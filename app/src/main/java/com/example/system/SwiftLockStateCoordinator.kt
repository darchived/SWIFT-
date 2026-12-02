package com.example.system

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

data class SwiftDeviceLockSnapshot(
    val isScreenOn: Boolean = true,
    val isDeviceLocked: Boolean = false,
    val isKeyguardSecure: Boolean = false,
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val pendingUnlockTaskCount: Int = 0,
    val lastUnlockResumeMessage: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class PendingPostUnlockTask(
    val id: String = UUID.randomUUID().toString(),
    val description: String,
    val sourceDeviceName: String = "Remote",
    val action: suspend (Context) -> String
)

/**
 * Legitimate Lock-Screen, Wake-Screen & Post-Unlock Task Resumption Coordinator.
 * - Detects screen interactive state via [PowerManager] and lock state via [KeyguardManager].
 * - Legitimately wakes the screen so the user can authenticate with PIN/pattern/biometrics
 *   (NEVER bypasses or circumvents Android OS lock screens).
 * - Queues requested actions while locked and automatically resumes them when
 *   [Intent.ACTION_USER_PRESENT] is received after real user unlock.
 */
object SwiftLockStateCoordinator {

    private const val TAG = "SwiftLockCoordinator"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val pendingTasks = CopyOnWriteArrayList<PendingPostUnlockTask>()
    @Volatile
    private var registeredAppContextIdentity: Int = 0

    private val _state = MutableStateFlow(SwiftDeviceLockSnapshot())
    val state: StateFlow<SwiftDeviceLockSnapshot> = _state.asStateFlow()

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_USER_PRESENT,
                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_SCREEN_OFF -> {
                    val snap = refreshState(context)
                    if (intent.action == Intent.ACTION_USER_PRESENT || !snap.isDeviceLocked) {
                        drainPendingTasks(context.applicationContext)
                    }
                }
            }
        }
    }

    fun ensureReceiverRegistered(context: Context) {
        val appCtx = context.applicationContext
        val ctxId = System.identityHashCode(appCtx)
        synchronized(this) {
            if (registeredAppContextIdentity == ctxId) return
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appCtx.registerReceiver(unlockReceiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    appCtx.registerReceiver(unlockReceiver, filter)
                }
                registeredAppContextIdentity = ctxId
            } catch (e: Exception) {
                registeredAppContextIdentity = 0
                Log.w(TAG, "Receiver registration warning: ${e.message}")
            }
        }
        refreshState(appCtx)
    }

    fun refreshState(context: Context): SwiftDeviceLockSnapshot {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val sticky = runCatching { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()

        val isScreenOn = pm?.isInteractive ?: true
        val isLocked = km?.isKeyguardLocked ?: false
        val isSecure = km?.isKeyguardSecure ?: false

        val pctFromBm = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pctFromIntent = if (level >= 0 && scale > 0) (level * 100) / scale else null
        val pct = pctFromBm ?: pctFromIntent ?: _state.value.batteryPercent
        val isCharging = bm?.isCharging ?: ((sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0)

        val next = _state.value.copy(
            isScreenOn = isScreenOn,
            isDeviceLocked = isLocked,
            isKeyguardSecure = isSecure,
            batteryPercent = pct,
            isCharging = isCharging,
            pendingUnlockTaskCount = pendingTasks.size,
            updatedAtMs = System.currentTimeMillis()
        )
        _state.value = next
        return next
    }

    /**
     * Legitimately wakes the screen so the user can see and unlock their lock screen.
     */
    fun wakeScreen(context: Context, reason: String = "Remote SWIFT request"): Pair<Boolean, String> {
        ensureReceiverRegistered(context)
        val snap = refreshState(context)
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return false to "PowerManager unavailable on this device."

        return try {
            @Suppress("DEPRECATION")
            val wakeLock = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "swift:WakeScreenLock"
            )
            wakeLock.acquire(3_000L)
            if (wakeLock.isHeld) {
                runCatching { wakeLock.release() }
            }
            val updated = refreshState(context)
            val lockNote = if (updated.isDeviceLocked) {
                "Screen woken ($reason). Phone is locked — unlock with your PIN/pattern/biometrics to continue."
            } else {
                "Screen is awake and unlocked ($reason)."
            }
            true to lockNote
        } catch (e: Exception) {
            val status = if (snap.isDeviceLocked) "Device is locked." else "Screen wake failed: ${e.message}"
            false to status
        }
    }

    /**
     * Queues a task to resume immediately once the user unlocks their Android device.
     */
    fun queueUntilUnlocked(
        context: Context,
        description: String,
        sourceDeviceName: String = "Remote",
        wakeDisplayFirst: Boolean = true,
        action: suspend (Context) -> String
    ): PendingPostUnlockTask {
        ensureReceiverRegistered(context)
        if (wakeDisplayFirst) {
            wakeScreen(context, description)
        }
        val task = PendingPostUnlockTask(
            description = description,
            sourceDeviceName = sourceDeviceName,
            action = action
        )
        pendingTasks.add(task)
        _state.value = _state.value.copy(
            pendingUnlockTaskCount = pendingTasks.size,
            updatedAtMs = System.currentTimeMillis()
        )
        return task
    }

    fun getPendingTaskDescriptions(): List<String> = pendingTasks.map { it.description }

    fun clearPendingTasksForTesting() {
        pendingTasks.clear()
        _state.value = _state.value.copy(
            pendingUnlockTaskCount = 0,
            lastUnlockResumeMessage = null
        )
    }

    private fun drainPendingTasks(appContext: Context) {
        if (pendingTasks.isEmpty()) return
        val snapshot = pendingTasks.toList()
        pendingTasks.clear()
        _state.value = _state.value.copy(pendingUnlockTaskCount = 0)

        scope.launch {
            val summaries = mutableListOf<String>()
            for (task in snapshot) {
                val res = runCatching { task.action(appContext) }
                    .getOrElse { err -> "Failed after unlock (${task.description}): ${err.message}" }
                summaries.add("${task.description}: $res")
            }
            val combined = summaries.joinToString(" | ")
            _state.value = _state.value.copy(
                lastUnlockResumeMessage = combined,
                pendingUnlockTaskCount = pendingTasks.size,
                updatedAtMs = System.currentTimeMillis()
            )
            Log.i(TAG, "Resumed ${snapshot.size} task(s) after unlock: $combined")
        }
    }
}
