package com.delata.nohands.action

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.delata.nohands.gesture.SwipeDirection

/**
 * Provides subtle, direction-distinct haptic confirmation when a gesture triggers.
 */
object HapticHelper {

    @Suppress("DEPRECATION")
    fun performSwipeHaptic(context: Context, direction: SwipeDirection) {
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                manager?.defaultVibrator
            } else {
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }

            if (vibrator == null || !vibrator.hasVibrator()) return

            val isNextPulse = direction == SwipeDirection.UP

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val effectId = if (isNextPulse) {
                    VibrationEffect.EFFECT_CLICK
                } else {
                    VibrationEffect.EFFECT_DOUBLE_CLICK
                }
                vibrator.vibrate(VibrationEffect.createPredefined(effectId))
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (isNextPulse) {
                    vibrator.vibrate(
                        VibrationEffect.createOneShot(18L, VibrationEffect.DEFAULT_AMPLITUDE)
                    )
                } else {
                    vibrator.vibrate(
                        VibrationEffect.createWaveform(longArrayOf(0L, 18L, 45L, 18L), -1)
                    )
                }
            } else {
                if (isNextPulse) {
                    vibrator.vibrate(18L)
                } else {
                    vibrator.vibrate(longArrayOf(0L, 18L, 45L, 18L), -1)
                }
            }
        } catch (_: Exception) {
            // Best-effort feedback; ignore if device lacks vibrator or permission.
        }
    }
}
