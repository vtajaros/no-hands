package com.delata.nohands.gesture

enum class SwipeDirection {
    UP,
    DOWN
}

data class SwipeEvent(
    val direction: SwipeDirection,
    val timestampMs: Long,
    val displacement: Float,
    val peakSpeed: Float,
    val durationMs: Long
)

enum class DetectorState {
    ARMED,
    COOLDOWN,
    SETTLING
}

data class GestureDebug(
    val state: DetectorState = DetectorState.SETTLING,
    val flickState: String = "SETTLING",
    val poseReady: Boolean = false,
    val poseHint: String = "Show hand",
    val effectiveVy: Float = 0f,
    val strokeDisp: Float = 0f,
    val triggerThresholdSpeed: Float = 2.80f,
    val curlsDeg: List<Float> = emptyList(),
    val lastRejectReason: String = ""
)
