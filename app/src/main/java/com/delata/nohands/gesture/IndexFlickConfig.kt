package com.delata.nohands.gesture

/**
 * Tuning parameters for index-finger vertical flick detection (UP = Next, DOWN = Previous).
 * All normalized displacements and velocities are expressed in smoothed palm-scale units.
 */
data class IndexFlickConfig(
    val emaAlpha: Float = 0.72f,
    val scaleEmaAlpha: Float = 0.25f,
    val relWeight: Float = 0.25f,
    val strokeStartSpeed: Float = 1.80f,
    val strokeKeepSpeed: Float = 0.75f,
    val minPeakSpeed: Float = 4.50f,
    val downPeakMultiplier: Float = 1.35f,
    val minDisplacement: Float = 0.55f,
    val downDispMultiplier: Float = 1.20f,
    val minRelativeDisp: Float = 0.10f,
    val minFingerDominance: Float = 0.20f,
    val verticalDominance: Float = 1.35f,
    val minStrokeMs: Long = 60L,
    val maxStrokeMs: Long = 520L,
    val downMaxStrokeMs: Long = 400L,
    val maxSlowFrames: Int = 2,
    val maxSlowDurationMs: Long = 130L,
    val confirmWindowMs: Long = 220L,
    val overrideScoreRatio: Float = 0.90f,
    val overridePeakRatio: Float = 0.95f,
    val downOverrideScoreRatio: Float = 1.35f,
    val downOverridePeakRatio: Float = 1.25f,
    val postUpReturnGuardMs: Long = 1200L,
    val postUpDownDeliberatePeakMultiplier: Float = 1.45f,
    val postUpDownDeliberateMaxMs: Long = 320L,
    val restAnchorMaxAgeMs: Long = 300L,
    val otherCurledMinDeg: Float = 55f,
    val indexExtendedMaxDeg: Float = 72f,
    val minOtherCurledCount: Int = 2,
    val otherCurled2dMaxRatio: Float = 1.05f,
    val indexExtended2dMinRatio: Float = 1.08f,
    val cooldownMs: Long = 450L,
    val initialSettleMs: Long = 120L,
    val settleSpeed: Float = 0.75f,
    val handLostGraceMs: Long = 400L,
    val defaultAspect: Float = 0.75f
)
