package com.delata.nohands.gesture

/**
 * Tunable constants and thresholds for pointing-direction swipe detection.
 */
data class PointingSwipeConfig(
    val upZoneThreshold: Float = 0.5f,          // u >= +0.5 is UP_ZONE
    val downZoneThreshold: Float = -0.5f,       // u <= -0.5 is DOWN_ZONE
    val minTransitMs: Long = 40L,               // min transit duration in ms (was 60L)
    val maxTransitMs: Long = 220L,              // max transit duration in ms (tightened from 600L)
    val minTravel: Float = 1.0f,                // require |uEnd - uStart| >= 1.0
    val settleMs: Long = 120L,                  // settle duration in zone to arm (ms)
    val postSwipeLockMs: Long = 1200L,          // lockout duration after emit (ms)
    val poseConfirmMs: Long = 200L,             // max wait for pointing pose after reaching UP zone (ms)
    val poseConfirmWindowFrames: Int = 3,       // window size for pose confirmation at UP zone
    val poseConfirmMinTrue: Int = 2,            // min true frames in confirmation window (>= 2 of last 3)
    val handLostGraceMs: Long = 400L,           // tracking dropout bridging (ms)
    val indexExtendedRatio: Float = 1.15f,      // dist(tip8, wrist0) / dist(pip6, wrist0) >= 1.15
    val otherCurledRatio: Float = 1.0f,         // dist(tip, wrist) / dist(pip, wrist) < 1.0
    val minCurledFingers: Int = 2,              // at least 2 of {middle, ring, pinky} curled
    val poseHysteresisFrames: Int = 4,          // window size for pose hysteresis (arming in UP)
    val poseHysteresisMinTrue: Int = 3,         // min true frames in hysteresis window (arming in UP)
    val emaAlpha: Float = 0.6f,                 // EMA smoothing for u
    val defaultAspect: Float = 0.75f            // upright bitmap aspect ratio
)
