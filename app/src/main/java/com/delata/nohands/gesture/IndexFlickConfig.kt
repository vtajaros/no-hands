package com.delata.nohands.gesture

/**
 * Tuning parameters for index-finger vertical flick detection (UP = Next, DOWN = Previous).
 * All normalized displacements and velocities are expressed in smoothed palm-scale units.
 */
data class IndexFlickConfig(
    val emaAlpha: Float = 0.55f,
    val scaleEmaAlpha: Float = 0.25f,
    val relWeight: Float = 0.50f,
    val strokeStartSpeed: Float = 1.45f,
    val strokeKeepSpeed: Float = 0.60f,
    val minPeakSpeed: Float = 2.80f,
    val minDisplacement: Float = 0.32f,
    val minRelativeDisp: Float = 0.22f,
    val minFingerDominance: Float = 0.60f,
    val verticalDominance: Float = 1.35f,
    val minStrokeMs: Long = 35L,
    val maxStrokeMs: Long = 520L,
    val maxSlowFrames: Int = 2,
    val confirmWindowMs: Long = 200L,
    val overrideScoreRatio: Float = 1.10f,
    val overridePeakRatio: Float = 1.05f,
    val restAnchorMaxAgeMs: Long = 150L,
    val otherCurledMinDeg: Float = 60f,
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
