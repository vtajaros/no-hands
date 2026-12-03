package com.delata.nohands.settings

import com.delata.nohands.gesture.IndexFlickConfig

/**
 * User-configurable settings for No Hands gesture detection, feedback, and power management.
 */
data class UserSettings(
    val sensitivity: Float = 0.5f,
    val cooldownMs: Long = 450L,
    val hapticFeedback: Boolean = true,
    val invertDirection: Boolean = false,
    val showDebugHud: Boolean = false,
    val adaptiveIdleFps: Boolean = true,
    val autoPauseOnScreenOff: Boolean = true
) {
    /**
     * Converts high-level [sensitivity] (0f Strict .. 0.5f Balanced .. 1f Sensitive)
     * and [cooldownMs] into concrete [IndexFlickConfig] thresholds.
     */
    fun toFlickConfig(): IndexFlickConfig {
        val s = sensitivity.coerceIn(0f, 1f)
        fun lerp(strict: Float, balanced: Float, sensitive: Float): Float {
            return if (s <= 0.5f) {
                val t = s / 0.5f
                strict + (balanced - strict) * t
            } else {
                val t = (s - 0.5f) / 0.5f
                balanced + (sensitive - balanced) * t
            }
        }

        return IndexFlickConfig(
            strokeStartSpeed = lerp(1.95f, 1.45f, 1.00f),
            strokeKeepSpeed = lerp(0.80f, 0.60f, 0.42f),
            minPeakSpeed = lerp(4.00f, 2.80f, 1.85f),
            minDisplacement = lerp(0.42f, 0.32f, 0.22f),
            minRelativeDisp = lerp(0.30f, 0.22f, 0.15f),
            cooldownMs = cooldownMs.coerceIn(300L, 1000L)
        )
    }
}
