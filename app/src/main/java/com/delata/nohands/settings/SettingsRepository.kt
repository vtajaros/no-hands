package com.delata.nohands.settings

import android.content.Context
import android.content.SharedPreferences
import com.delata.nohands.engine.TrackingEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-scoped repository persisting [UserSettings] in SharedPreferences and propagating
 * updates to [TrackingEngine].
 */
object SettingsRepository {
    private const val PREFS_NAME = "nohands_settings"
    private const val KEY_SENSITIVITY = "sensitivity"
    private const val KEY_COOLDOWN_MS = "cooldown_ms"
    private const val KEY_HAPTIC_FEEDBACK = "haptic_feedback"
    private const val KEY_INVERT_DIRECTION = "invert_direction"
    private const val KEY_SHOW_DEBUG_HUD = "show_debug_hud"
    private const val KEY_ADAPTIVE_IDLE_FPS = "adaptive_idle_fps"
    private const val KEY_AUTO_PAUSE_SCREEN_OFF = "auto_pause_screen_off"
    private const val KEY_AUTO_DISMISS_TIKTOK_REWARDS = "auto_dismiss_tiktok_rewards"

    private val lock = Any()
    @Volatile
    private var prefs: SharedPreferences? = null

    private val _settings = MutableStateFlow(UserSettings())
    val settings: StateFlow<UserSettings> = _settings.asStateFlow()

    /**
     * Initializes SharedPreferences backing and loads saved settings. Safe to call repeatedly.
     */
    fun init(context: Context) {
        synchronized(lock) {
            if (prefs != null) return
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            val defaults = UserSettings()
            val loaded = UserSettings(
                sensitivity = sp.getFloat(KEY_SENSITIVITY, defaults.sensitivity).coerceIn(0f, 1f),
                cooldownMs = sp.getLong(KEY_COOLDOWN_MS, defaults.cooldownMs).coerceIn(300L, 1000L),
                hapticFeedback = sp.getBoolean(KEY_HAPTIC_FEEDBACK, defaults.hapticFeedback),
                invertDirection = sp.getBoolean(KEY_INVERT_DIRECTION, defaults.invertDirection),
                showDebugHud = sp.getBoolean(KEY_SHOW_DEBUG_HUD, defaults.showDebugHud),
                adaptiveIdleFps = sp.getBoolean(KEY_ADAPTIVE_IDLE_FPS, defaults.adaptiveIdleFps),
                autoPauseOnScreenOff = sp.getBoolean(KEY_AUTO_PAUSE_SCREEN_OFF, defaults.autoPauseOnScreenOff),
                autoDismissTikTokRewards = sp.getBoolean(
                    KEY_AUTO_DISMISS_TIKTOK_REWARDS,
                    defaults.autoDismissTikTokRewards
                )
            )
            _settings.value = loaded
            TrackingEngine.applySettings(loaded)
        }
    }

    /**
     * Updates settings atomically, persists them, and applies them to [TrackingEngine].
     */
    fun update(transform: (UserSettings) -> UserSettings) {
        val updated: UserSettings
        synchronized(lock) {
            val next = transform(_settings.value)
            updated = next.copy(
                sensitivity = next.sensitivity.coerceIn(0f, 1f),
                cooldownMs = next.cooldownMs.coerceIn(300L, 1000L)
            )
            _settings.value = updated
            prefs?.edit()?.apply {
                putFloat(KEY_SENSITIVITY, updated.sensitivity)
                putLong(KEY_COOLDOWN_MS, updated.cooldownMs)
                putBoolean(KEY_HAPTIC_FEEDBACK, updated.hapticFeedback)
                putBoolean(KEY_INVERT_DIRECTION, updated.invertDirection)
                putBoolean(KEY_SHOW_DEBUG_HUD, updated.showDebugHud)
                putBoolean(KEY_ADAPTIVE_IDLE_FPS, updated.adaptiveIdleFps)
                putBoolean(KEY_AUTO_PAUSE_SCREEN_OFF, updated.autoPauseOnScreenOff)
                putBoolean(KEY_AUTO_DISMISS_TIKTOK_REWARDS, updated.autoDismissTikTokRewards)
                apply()
            }
        }
        TrackingEngine.applySettings(updated)
    }

    /**
     * Restores all settings to factory defaults.
     */
    fun resetToDefaults() {
        update { UserSettings() }
    }
}
