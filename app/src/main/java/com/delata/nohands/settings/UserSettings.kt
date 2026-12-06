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
    val autoPauseOnScreenOff: Boolean = true,
    val autoDismissTikTokRewards: Boolean = true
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
            strokeStartSpeed = lerp(2.40f, 1.80f, 1.25f),
            strokeKeepSpeed = lerp(0.95f, 0.75f, 0.55f),
            minPeakSpeed = lerp(6.50f, 4.50f, 3.00f),
            minDisplacement = lerp(0.80f, 0.55f, 0.36f),
            minRelativeDisp = lerp(0.14f, 0.10f, 0.07f),
            cooldownMs = cooldownMs.coerceIn(300L, 1000L)
        )
    }
}
