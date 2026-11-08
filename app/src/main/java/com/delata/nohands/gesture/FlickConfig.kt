package com.delata.nohands.gesture

/**
 * Tunable constants and operational thresholds for 3D finger curl flick gesture recognition.
 */
data class FlickConfig(
    val flickStartDegPerSec: Float = 150f,      // Min |omega| (deg/s) to start a flick candidate
    val flickKeepDegPerSec: Float = 60f,        // Min |omega| (deg/s) to sustain flick before stopping
    val minFingersAgreeing: Int = 2,            // At least 2 of 4 fingers moving in flick direction
    val maxWristSpeed: Float = 2.0f,            // Wrist speed (hand sizes/s) ceiling at flick start
    val minDurationMs: Long = 40L,              // Min stroke duration in ms
    val maxDurationMs: Long = 450L,             // Max stroke duration in ms
    val minFlickDeltaDeg: Float = 20f,          // Min |delta C| in degrees
    val minPeakDegPerSec: Float = 200f,         // Min peak |omega| in deg/s
    val maxWristTravel: Float = 0.6f,           // Max wrist travel during flick (hand sizes)
    val refractoryMs: Long = 350L,              // Cooldown/refractory period after emit (ms)
    val settleOmega: Float = 60f,               // |omega| threshold for settling (deg/s)
    val settleMs: Long = 150L,                  // Settle duration required before arming
    val handLostGraceMs: Long = 400L,           // Hand loss grace bridging
    val emaAlpha: Float = 0.7f,                 // EMA smoothing factor for omega (dC/dt)
    val flexionIsDown: Boolean = true,          // true: extension=UP, flexion=DOWN; false: reversed
    val enableUp: Boolean = true,
    val enableDown: Boolean = true,
    val defaultAspect: Float = 0.75f
)
