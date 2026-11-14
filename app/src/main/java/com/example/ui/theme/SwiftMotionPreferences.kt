package com.example.ui.theme

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AnimationIntensity {
    SUBTLE,
    NORMAL,
    EXPRESSIVE
}

enum class AnimationSpeed {
    SLOW,
    NORMAL,
    FAST
}

/**
 * Global persistent animation & motion settings manager for SWIFT.
 * Controls motion curves, duration scaling, and accessibility reduced-motion overrides.
 */
class SwiftMotionPreferences(context: Context) {

    companion object {
        private const val PREFS_NAME = "swift_motion_prefs"
        private const val KEY_INTENSITY = "motion_intensity"
        private const val KEY_SPEED = "motion_speed"
        private const val KEY_REDUCED_MOTION = "motion_reduced"
        private const val KEY_PAGE_TRANSITIONS = "anim_page_transitions"
        private const val KEY_BUTTON_ANIMS = "anim_buttons"
        private const val KEY_ASSISTANT_ANIMS = "anim_assistant"
        private const val KEY_WAVEFORM_ANIMS = "anim_waveform"
        private const val KEY_CARD_ANIMS = "anim_cards"
        private const val KEY_LOADING_ANIMS = "anim_loading"
        private const val KEY_HAPTICS = "anim_haptics"
    }

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _intensity = MutableStateFlow(
        AnimationIntensity.valueOf(prefs.getString(KEY_INTENSITY, AnimationIntensity.NORMAL.name) ?: AnimationIntensity.NORMAL.name)
    )
    val intensity: StateFlow<AnimationIntensity> = _intensity.asStateFlow()

    private val _speed = MutableStateFlow(
        AnimationSpeed.valueOf(prefs.getString(KEY_SPEED, AnimationSpeed.NORMAL.name) ?: AnimationSpeed.NORMAL.name)
    )
    val speed: StateFlow<AnimationSpeed> = _speed.asStateFlow()

    private val _reducedMotion = MutableStateFlow(prefs.getBoolean(KEY_REDUCED_MOTION, false))
    val reducedMotion: StateFlow<Boolean> = _reducedMotion.asStateFlow()

    private val _pageTransitions = MutableStateFlow(prefs.getBoolean(KEY_PAGE_TRANSITIONS, true))
    val pageTransitions: StateFlow<Boolean> = _pageTransitions.asStateFlow()

    private val _buttonAnims = MutableStateFlow(prefs.getBoolean(KEY_BUTTON_ANIMS, true))
    val buttonAnims: StateFlow<Boolean> = _buttonAnims.asStateFlow()

    private val _assistantAnims = MutableStateFlow(prefs.getBoolean(KEY_ASSISTANT_ANIMS, true))
    val assistantAnims: StateFlow<Boolean> = _assistantAnims.asStateFlow()

    private val _waveformAnims = MutableStateFlow(prefs.getBoolean(KEY_WAVEFORM_ANIMS, true))
    val waveformAnims: StateFlow<Boolean> = _waveformAnims.asStateFlow()

    private val _cardAnims = MutableStateFlow(prefs.getBoolean(KEY_CARD_ANIMS, true))
    val cardAnims: StateFlow<Boolean> = _cardAnims.asStateFlow()

    private val _loadingAnims = MutableStateFlow(prefs.getBoolean(KEY_LOADING_ANIMS, true))
    val loadingAnims: StateFlow<Boolean> = _loadingAnims.asStateFlow()

    private val _haptics = MutableStateFlow(prefs.getBoolean(KEY_HAPTICS, true))
    val haptics: StateFlow<Boolean> = _haptics.asStateFlow()

    fun setIntensity(newIntensity: AnimationIntensity) {
        _intensity.value = newIntensity
        prefs.edit().putString(KEY_INTENSITY, newIntensity.name).apply()
    }

    fun setSpeed(newSpeed: AnimationSpeed) {
        _speed.value = newSpeed
        prefs.edit().putString(KEY_SPEED, newSpeed.name).apply()
    }

    fun setReducedMotion(enabled: Boolean) {
        _reducedMotion.value = enabled
        prefs.edit().putBoolean(KEY_REDUCED_MOTION, enabled).apply()
    }

    fun setToggle(key: String, enabled: Boolean) {
        when (key) {
            "pageTransitions" -> {
                _pageTransitions.value = enabled
                prefs.edit().putBoolean(KEY_PAGE_TRANSITIONS, enabled).apply()
            }
            "buttonAnims" -> {
                _buttonAnims.value = enabled
                prefs.edit().putBoolean(KEY_BUTTON_ANIMS, enabled).apply()
            }
            "assistantAnims" -> {
                _assistantAnims.value = enabled
                prefs.edit().putBoolean(KEY_ASSISTANT_ANIMS, enabled).apply()
            }
            "waveformAnims" -> {
                _waveformAnims.value = enabled
                prefs.edit().putBoolean(KEY_WAVEFORM_ANIMS, enabled).apply()
            }
            "cardAnims" -> {
                _cardAnims.value = enabled
                prefs.edit().putBoolean(KEY_CARD_ANIMS, enabled).apply()
            }
            "loadingAnims" -> {
                _loadingAnims.value = enabled
                prefs.edit().putBoolean(KEY_LOADING_ANIMS, enabled).apply()
            }
            "haptics" -> {
                _haptics.value = enabled
                prefs.edit().putBoolean(KEY_HAPTICS, enabled).apply()
            }
        }
    }

    fun resetDefaults() {
        setIntensity(AnimationIntensity.NORMAL)
        setSpeed(AnimationSpeed.NORMAL)
        setReducedMotion(false)
        setToggle("pageTransitions", true)
        setToggle("buttonAnims", true)
        setToggle("assistantAnims", true)
        setToggle("waveformAnims", true)
        setToggle("cardAnims", true)
        setToggle("loadingAnims", true)
        setToggle("haptics", true)
    }

    fun getDurationMultiplier(): Float {
        if (_reducedMotion.value) return 0.01f
        return when (_speed.value) {
            AnimationSpeed.FAST -> 0.65f
            AnimationSpeed.NORMAL -> 1.0f
            AnimationSpeed.SLOW -> 1.5f
        }
    }
}
