package com.example.system

import android.content.Context
import kotlinx.coroutines.flow.StateFlow

/**
 * Resilient Continuous Keyword Spotting Engine for "Swift" / "Swifty".
 *
 * Integrates directly with the centralized [SwiftMicrophoneManager] to ensure
 * single-owner microphone hardware coordination without duplicate sessions or
 * privacy indicator flickering.
 */
class SwiftWakeWordDetector(
    private val context: Context,
    private val onWakeWordDetected: (utterance: String, wakeWord: String) -> Unit
) {
    private val micManager = SwiftMicrophoneManager.getInstance(context)

    val isDetecting: StateFlow<Boolean>
        get() = kotlinx.coroutines.flow.MutableStateFlow(
            micManager.state.value == MicrophoneState.WAKE_WORD_LISTENING
        )

    fun start() {
        micManager.startWakeWordListening(owner = "WakeWordDetector") { utterance, wakeWord ->
            onWakeWordDetected(utterance, wakeWord)
        }
    }

    fun stop() {
        micManager.stopListening()
    }

    fun pause() {
        micManager.pauseListening("Paused for user interaction")
    }

    fun resume() {
        micManager.resumeWakeWordListening()
    }
}
