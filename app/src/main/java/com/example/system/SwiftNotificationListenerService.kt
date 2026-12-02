package com.example.system

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import android.view.KeyEvent
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

data class SwiftNotificationSummary(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val postTime: Long,
    val isClearable: Boolean
)

/**
 * Real Android NotificationListenerService providing user-authorized access to
 * active notifications (read & dismiss) and active MediaSession playback inspection/control.
 */
class SwiftNotificationListenerService : NotificationListenerService() {

    companion object {
        private const val TAG = "SwiftNotifListener"
        private var activeRef: WeakReference<SwiftNotificationListenerService>? = null

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun componentName(context: Context): ComponentName =
            ComponentName(context, SwiftNotificationListenerService::class.java)

        fun isEnabled(context: Context): Boolean {
            return try {
                NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
            } catch (_: Throwable) {
                activeRef?.get() != null
            }
        }

        fun openNotificationListenerSettings(context: Context): Boolean {
            return try {
                val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            } catch (e: Exception) {
                Log.w(TAG, "Failed opening notification listener settings: ${e.message}")
                false
            }
        }

        fun getActiveSummaries(context: Context, limit: Int = 12): List<SwiftNotificationSummary> {
            val svc = activeRef?.get() ?: return emptyList()
            val pm = context.packageManager
            return try {
                svc.activeNotifications.orEmpty()
                    .filter { it.packageName != context.packageName }
                    .sortedByDescending { it.postTime }
                    .take(limit)
                    .map { sbn: StatusBarNotification ->
                        val extras = sbn.notification?.extras
                        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                        val body = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                            ?: extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
                        val appLabel = try {
                            val appInfo = pm.getApplicationInfo(sbn.packageName, 0)
                            pm.getApplicationLabel(appInfo).toString()
                        } catch (_: Exception) {
                            sbn.packageName
                        }
                        SwiftNotificationSummary(
                            key = sbn.key,
                            packageName = sbn.packageName,
                            appLabel = appLabel,
                            title = title,
                            text = body,
                            postTime = sbn.postTime,
                            isClearable = sbn.isClearable
                        )
                    }
            } catch (e: Exception) {
                Log.w(TAG, "Error reading notifications: ${e.message}")
                emptyList()
            }
        }

        fun dismissNotifications(query: String): Int {
            val svc = activeRef?.get() ?: return -1
            val q = query.trim().lowercase()
            return try {
                val list = svc.activeNotifications.orEmpty().filter { it.isClearable }
                if (q.isBlank() || q == "all") {
                    svc.cancelAllNotifications()
                    list.size
                } else {
                    val matches = list.filter { sbn ->
                        val extras = sbn.notification?.extras
                        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().lowercase()
                        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().lowercase()
                        sbn.key.equals(query, true) ||
                            sbn.packageName.lowercase().contains(q) ||
                            title.contains(q) ||
                            text.contains(q)
                    }
                    matches.forEach { svc.cancelNotification(it.key) }
                    matches.size
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error dismissing notifications: ${e.message}")
                -1
            }
        }

        fun controlMediaSession(context: Context, command: String): Pair<Boolean, String> {
            val cmd = command.lowercase().trim()
            if (isEnabled(context)) {
                try {
                    val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                    val sessions = msm?.getActiveSessions(componentName(context)).orEmpty()
                    val controller = sessions.firstOrNull()
                    if (controller != null) {
                        val controls = controller.transportControls
                        val title = controller.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
                        val artist = controller.metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
                        val trackLabel = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" — ")
                        when (cmd) {
                            "next", "skip" -> controls.skipToNext()
                            "prev", "previous", "back" -> controls.skipToPrevious()
                            "pause" -> controls.pause()
                            "play", "resume" -> controls.play()
                            "stop" -> controls.stop()
                            "status", "now_playing", "info" -> {
                                val summary = if (trackLabel.isNotBlank()) "Now playing: $trackLabel" else "Active media session (${controller.packageName})."
                                return true to summary
                            }
                            else -> {
                                val playing = controller.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING
                                if (playing) controls.pause() else controls.play()
                            }
                        }
                        val suffix = if (trackLabel.isNotBlank()) " ($trackLabel)" else ""
                        return true to "Media command '$cmd' applied to active session$suffix."
                    }
                } catch (e: SecurityException) {
                    Log.w(TAG, "MediaSession security exception: ${e.message}")
                } catch (e: Exception) {
                    Log.w(TAG, "MediaSession control error: ${e.message}")
                }
            }

            // Standard Android fallback: dispatch media key event to active audio focus holder
            return try {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val keyCode = when (cmd) {
                    "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT
                    "prev", "previous", "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                    "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
                    "play", "resume" -> KeyEvent.KEYCODE_MEDIA_PLAY
                    "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
                    "status", "now_playing", "info" -> {
                        val active = am.isMusicActive
                        return true to if (active) {
                            "Media audio is currently playing (enable Notification Access for track title & full session control)."
                        } else {
                            "No media audio is currently playing."
                        }
                    }
                    else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                }
                am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
                true to "Dispatched media key '$cmd' to system audio controller."
            } catch (e: Exception) {
                false to "Media control failed: ${e.message}"
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeRef = WeakReference(this)
        _isRunning.value = true
        Log.i(TAG, "NotificationListenerService connected")
    }

    override fun onListenerDisconnected() {
        if (activeRef?.get() === this) activeRef = null
        _isRunning.value = false
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (activeRef?.get() === this) activeRef = null
        _isRunning.value = false
        super.onDestroy()
    }
}
