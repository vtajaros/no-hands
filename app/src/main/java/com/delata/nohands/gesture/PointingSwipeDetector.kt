package com.delata.nohands.gesture

import com.delata.nohands.vision.NormalizedPoint
import com.delata.nohands.vision.Point3D
import java.util.ArrayDeque
import java.util.Locale
import kotlin.math.max
import kotlin.math.sqrt

enum class PointingZone {
    UP,
    DOWN,
    MID
}

enum class PointingDetectorState {
    IDLE,
    ARMED_UP,
    ARMED_DOWN,
    TRANSIT_UP,
    TRANSIT_DOWN,
    CONFIRMING_UP
}

/**
 * Pure Kotlin pointing-direction swipe detector with zero Android dependencies.
 *
 * Recognizes deliberate swipes made by rotating the index finger vector from DOWN to UP
 * (or UP to DOWN).
 *
 * Asymmetry & Travel:
 * - DOWN end is an open palm (pointing DOWN): arming in DOWN zone does not require pointing pose.
 * - UP end requires pointing pose (index extended, at least 2 of {mid, ring, pinky} curled).
 *   Arming in UP zone requires pointing pose (>= 3 of last 4 frames).
 *   UP swipe emit requires pointing pose confirmed in >= 2 of last 3 frames within 200 ms of reaching UP zone.
 * - DOWN swipe emit has no pose requirement at the DOWN end.
 * - Travel check: UP transit requires uStart <= -0.5, uEnd >= +0.5, |uEnd - uStart| >= 1.0.
 *   DOWN transit requires uStart >= +0.5, uEnd <= -0.5, |uEnd - uStart| >= 1.0.
 *   uStart is captured as the unsmoothed u when leaving the armed zone.
 */
class PointingSwipeDetector(
    private val config: PointingSwipeConfig = PointingSwipeConfig(),
    private val log: (String) -> Unit = {}
) {
    private var state: PointingDetectorState = PointingDetectorState.IDLE
    private var isHandTracked: Boolean = false
    private var lastHandTimestampMs: Long? = null
    private var isFirstSample: Boolean = true

    private var smoothedU: Float = 0f
    private var prevU: Float = 0f
    private var prevTimestampMs: Long = 0L
    private var prevZone: PointingZone = PointingZone.MID

    // Pose hysteresis window (last 4 frames, >= 3 for general pointing / arming UP)
    private val recentPoseHistory = ArrayDeque<Boolean>()
    private var isPointingPose: Boolean = false

    // Pose confirmation window at UP zone (last 3 frames, >= 2 for UP emit)
    private val recent3FramesPose = ArrayDeque<Boolean>()

    // Settle tracking for arming in IDLE
    private var currentSettlingZone: PointingZone? = null
    private var settleStartTimeMs: Long? = null

    // Armed zone raw u tracking (to ensure uStart is exact unsmoothed value upon leaving armed zone)
    private var lastArmedURaw: Float? = null
    private var lastArmedTimestampMs: Long? = null

    // Transit tracking
    private var transitStartTimeMs: Long = 0L
    private var transitStartU: Float = 0f
    private var transitStartedDuringLock: Boolean = false

    // UP zone arrival & pose confirmation tracking
    private var upZoneReachedTimeMs: Long? = null
    private var completedTransitMs: Long = 0L
    private var completedTransitEndU: Float = 0f

    // Post-swipe lockout (cleared only by timer or hand loss > grace)
    private var lockUntilMs: Long = 0L

    // Time of last swipe emit (to log sinceLastEmitMs)
    private var lastEmitTimestampMs: Long? = null

    /**
     * Resets detector state.
     */
    fun reset() {
        state = PointingDetectorState.IDLE
        isHandTracked = false
        lastHandTimestampMs = null
        isFirstSample = true
        smoothedU = 0f
        prevU = 0f
        prevTimestampMs = 0L
        prevZone = PointingZone.MID
        recentPoseHistory.clear()
        recent3FramesPose.clear()
        isPointingPose = false
        currentSettlingZone = null
        settleStartTimeMs = null
        lastArmedURaw = null
        lastArmedTimestampMs = null
        transitStartTimeMs = 0L
        transitStartU = 0f
        transitStartedDuringLock = false
        upZoneReachedTimeMs = null
        completedTransitMs = 0L
        completedTransitEndU = 0f
        lockUntilMs = 0L
        lastEmitTimestampMs = null
    }

    /**
     * Returns a debug snapshot for HUD and diagnostics.
     */
    fun getDebugSnapshot(): GestureDebug {
        val now = lastHandTimestampMs ?: 0L
        val isLocked = (now < lockUntilMs)
        return GestureDebug(
            state = when {
                isLocked -> DetectorState.COOLDOWN
                state == PointingDetectorState.IDLE -> DetectorState.SETTLING
                else -> DetectorState.ARMED
            },
            windowedDy = smoothedU,
            speed = 0f,
            palmOpen = isPointingPose,
            ptState = if (isLocked &&
                state != PointingDetectorState.TRANSIT_UP &&
                state != PointingDetectorState.TRANSIT_DOWN &&
                state != PointingDetectorState.CONFIRMING_UP) {
                "LOCKED"
            } else {
                state.name
            },
            ptU = smoothedU,
            ptPoseOk = isPointingPose
        )
    }

    private fun zoneForU(u: Float): PointingZone {
        return when {
            u >= config.upZoneThreshold -> PointingZone.UP
            u <= config.downZoneThreshold -> PointingZone.DOWN
            else -> PointingZone.MID
        }
    }

    private fun dist(p1: NormalizedPoint, p2: NormalizedPoint): Float {
        val dx = p1.x - p2.x
        val dy = p1.y - p2.y
        return sqrt(dx * dx + dy * dy)
    }

    private fun arm(zone: PointingZone, pose: Boolean, uRaw: Float, r0: Float, r1: Float, r2: Float, r3: Float, timestampMs: Long) {
        state = if (zone == PointingZone.UP) PointingDetectorState.ARMED_UP else PointingDetectorState.ARMED_DOWN
        lastArmedURaw = uRaw
        lastArmedTimestampMs = timestampMs
        log(
            String.format(
                Locale.US,
                "PT ARM zone=%s pose=%b ratios=[%.2f,%.2f,%.2f,%.2f] u=%.2f",
                zone.name, pose, r0, r1, r2, r3, smoothedU
            )
        )
    }

    /**
     * Processes one frame of tracking data.
     *
     * @param timestampMs Monotonically increasing timestamp in milliseconds.
     * @param landmarks Normalized 2D landmarks for the hand (must contain at least 21 points), or null if lost.
     * @param worldLandmarks Optional metric 3D world landmarks (unused for pointing direction, supported for compatibility).
     * @param aspect Upright bitmap aspect ratio (default 0.75).
     * @return A [SwipeEvent] if a valid pointing swipe completed on this frame, null otherwise.
     */
    fun onFrame(
        timestampMs: Long,
        landmarks: List<NormalizedPoint>?,
        worldLandmarks: List<Point3D>? = null,
        aspect: Float = config.defaultAspect
    ): SwipeEvent? {
        // 1. Hand missing check
        if (landmarks == null || landmarks.size < 21) {
            if (isHandTracked) {
                isHandTracked = false
                isFirstSample = true
            }
            handleHandLost(timestampMs)
            return null
        }

        // Check if hand loss exceeded grace period
        val lastSeen = lastHandTimestampMs
        if (lastSeen != null && (timestampMs - lastSeen > config.handLostGraceMs)) {
            triggerHandLossReset()
        }

        isHandTracked = true
        lastHandTimestampMs = timestampMs

        // 2. Aspect-corrected coordinates: x' = x * aspect, y' = y
        val pts = landmarks.map { pt -> NormalizedPoint(pt.x * aspect, pt.y) }
        val wrist = pts[0]

        // 3. Pose gate:
        // Index: tip 8, pip 6
        // Middle: tip 12, pip 10
        // Ring: tip 16, pip 14
        // Pinky: tip 20, pip 18
        val r0 = dist(pts[8], wrist) / max(dist(pts[6], wrist), 1e-4f)
        val r1 = dist(pts[12], wrist) / max(dist(pts[10], wrist), 1e-4f)
        val r2 = dist(pts[16], wrist) / max(dist(pts[14], wrist), 1e-4f)
        val r3 = dist(pts[20], wrist) / max(dist(pts[18], wrist), 1e-4f)

        val indexExtended = (r0 >= config.indexExtendedRatio)
        var curledCount = 0
        if (r1 < config.otherCurledRatio) curledCount++
        if (r2 < config.otherCurledRatio) curledCount++
        if (r3 < config.otherCurledRatio) curledCount++
        val othersCurled = (curledCount >= config.minCurledFingers)

        val framePointing = indexExtended && othersCurled

        // Update 4-frame hysteresis window for general pointing pose
        recentPoseHistory.addLast(framePointing)
        while (recentPoseHistory.size > config.poseHysteresisFrames) {
            recentPoseHistory.removeFirst()
        }
        val pointing = recentPoseHistory.count { it } >= config.poseHysteresisMinTrue
        isPointingPose = pointing

        // Update 3-frame confirmation window for UP emit
        recent3FramesPose.addLast(framePointing)
        while (recent3FramesPose.size > config.poseConfirmWindowFrames) {
            recent3FramesPose.removeFirst()
        }

        // 4. Signal u = -(tip8.y - mcp5.y) / |tip8 - mcp5|
        val mcp5 = pts[5]
        val tip8 = pts[8]
        val dx = tip8.x - mcp5.x
        val dy = tip8.y - mcp5.y
        val len = sqrt(dx * dx + dy * dy)
        val uRaw = (-dy / max(len, 1e-4f)).coerceIn(-1f, 1f)

        if (isFirstSample) {
            isFirstSample = false
            smoothedU = uRaw
            prevU = uRaw
            prevTimestampMs = timestampMs
            prevZone = zoneForU(uRaw)
            return null
        }

        smoothedU = config.emaAlpha * uRaw + (1f - config.emaAlpha) * smoothedU
        val currentZone = zoneForU(smoothedU)
        val zoneChanged = (currentZone != prevZone)
        val isInTransit = (state == PointingDetectorState.TRANSIT_UP ||
                state == PointingDetectorState.TRANSIT_DOWN ||
                state == PointingDetectorState.CONFIRMING_UP)

        // Diagnostic log: only while in transit or on zone changes
        if (isInTransit || zoneChanged) {
            log(
                String.format(
                    Locale.US,
                    "PT SIG t=%d u=%.2f zone=%s state=%s pose=%s ratios=[%.2f,%.2f,%.2f,%.2f]",
                    timestampMs, smoothedU, currentZone.name, state.name, pointing.toString(),
                    r0, r1, r2, r3
                )
            )
        }

        var emittedEvent: SwipeEvent? = null

        // 5. State Machine execution
        when (state) {
            PointingDetectorState.IDLE -> {
                if (currentZone == PointingZone.DOWN) {
                    // Arming in DOWN zone does NOT require pointing pose
                    if (currentSettlingZone != PointingZone.DOWN) {
                        currentSettlingZone = PointingZone.DOWN
                        settleStartTimeMs = timestampMs
                    } else {
                        val settledMs = timestampMs - (settleStartTimeMs ?: timestampMs)
                        if (settledMs >= config.settleMs) {
                            arm(PointingZone.DOWN, pointing, uRaw, r0, r1, r2, r3, timestampMs)
                            settleStartTimeMs = null
                            currentSettlingZone = null
                        }
                    }
                } else if (currentZone == PointingZone.UP) {
                    // Arming in UP zone REQUIRES pointing pose (>= 3 of last 4 frames)
                    if (pointing) {
                        if (currentSettlingZone != PointingZone.UP) {
                            currentSettlingZone = PointingZone.UP
                            settleStartTimeMs = timestampMs
                        } else {
                            val settledMs = timestampMs - (settleStartTimeMs ?: timestampMs)
                            if (settledMs >= config.settleMs) {
                                arm(PointingZone.UP, pointing, uRaw, r0, r1, r2, r3, timestampMs)
                                settleStartTimeMs = null
                                currentSettlingZone = null
                            }
                        }
                    } else {
                        currentSettlingZone = null
                        settleStartTimeMs = null
                    }
                } else {
                    currentSettlingZone = null
                    settleStartTimeMs = null
                }
            }

            PointingDetectorState.ARMED_DOWN -> {
                if (uRaw <= config.downZoneThreshold) {
                    // Update latest unsmoothed u while still inside armed zone
                    lastArmedURaw = uRaw
                    lastArmedTimestampMs = timestampMs
                }
                if (currentZone != PointingZone.DOWN) {
                    // Left DOWN_ZONE!
                    val armedU = lastArmedURaw
                    if (armedU != null && armedU <= config.downZoneThreshold) {
                        state = PointingDetectorState.TRANSIT_UP
                        transitStartTimeMs = lastArmedTimestampMs ?: prevTimestampMs
                        transitStartU = armedU
                        transitStartedDuringLock = (transitStartTimeMs < lockUntilMs)
                        upZoneReachedTimeMs = null
                        lastArmedURaw = null
                        lastArmedTimestampMs = null

                        // If it already reached UP in this single frame
                        if (currentZone == PointingZone.UP) {
                            emittedEvent = handleUpZoneReached(timestampMs, uRaw, r0, r1, r2, r3)
                        }
                    } else {
                        // Hand was not legitimately in DOWN zone when leaving; disarm to IDLE
                        state = PointingDetectorState.IDLE
                        lastArmedURaw = null
                        lastArmedTimestampMs = null
                    }
                }
            }

            PointingDetectorState.ARMED_UP -> {
                if (uRaw >= config.upZoneThreshold) {
                    // Update latest unsmoothed u while still inside armed zone
                    lastArmedURaw = uRaw
                    lastArmedTimestampMs = timestampMs
                }
                if (currentZone != PointingZone.UP) {
                    // Left UP_ZONE!
                    val armedU = lastArmedURaw
                    if (armedU != null && armedU >= config.upZoneThreshold) {
                        state = PointingDetectorState.TRANSIT_DOWN
                        transitStartTimeMs = lastArmedTimestampMs ?: prevTimestampMs
                        transitStartU = armedU
                        transitStartedDuringLock = (transitStartTimeMs < lockUntilMs)
                        lastArmedURaw = null
                        lastArmedTimestampMs = null

                        // If it already reached DOWN in this single frame
                        if (currentZone == PointingZone.DOWN) {
                            emittedEvent = handleDownZoneReached(timestampMs, uRaw, r0, r1, r2, r3)
                        }
                    } else {
                        // Hand was not legitimately in UP zone when leaving; disarm to IDLE
                        state = PointingDetectorState.IDLE
                        lastArmedURaw = null
                        lastArmedTimestampMs = null
                    }
                } else if (!pointing && timestampMs >= lockUntilMs) {
                    // Relaxing hand while not locked disarms to IDLE
                    state = PointingDetectorState.IDLE
                    lastArmedURaw = null
                    lastArmedTimestampMs = null
                }
            }

            PointingDetectorState.TRANSIT_UP -> {
                val transitElapsed = timestampMs - transitStartTimeMs

                if (currentZone == PointingZone.UP) {
                    // Target reached!
                    emittedEvent = handleUpZoneReached(timestampMs, uRaw, r0, r1, r2, r3)
                } else if (currentZone == PointingZone.DOWN && transitElapsed > config.minTransitMs) {
                    // Reversed back into DOWN zone
                    evaluateTransit(
                        dir = SwipeDirection.UP,
                        transitMs = transitElapsed,
                        uStart = transitStartU,
                        uEnd = uRaw,
                        hadBadPose = false,
                        extraFail = "reversed",
                        currentTimestampMs = timestampMs
                    )
                    arm(PointingZone.DOWN, pointing, uRaw, r0, r1, r2, r3, timestampMs)
                } else if (transitElapsed > config.maxTransitMs) {
                    // Slow timeout mid-transit
                    evaluateTransit(
                        dir = SwipeDirection.UP,
                        transitMs = transitElapsed,
                        uStart = transitStartU,
                        uEnd = uRaw,
                        hadBadPose = false,
                        isTimeout = true,
                        currentTimestampMs = timestampMs
                    )
                    state = PointingDetectorState.IDLE
                }
            }

            PointingDetectorState.CONFIRMING_UP -> {
                val elapsedSinceUp = timestampMs - (upZoneReachedTimeMs ?: timestampMs)
                val poseConfirmed = recent3FramesPose.count { it } >= config.poseConfirmMinTrue

                if (currentZone != PointingZone.UP) {
                    // Left UP zone without confirming pose within window!
                    evaluateTransit(
                        dir = SwipeDirection.UP,
                        transitMs = completedTransitMs,
                        uStart = transitStartU,
                        uEnd = completedTransitEndU,
                        hadBadPose = true,
                        currentTimestampMs = timestampMs
                    )
                    state = PointingDetectorState.IDLE
                    upZoneReachedTimeMs = null
                } else if (poseConfirmed) {
                    // Pose confirmed within poseConfirmMs!
                    val event = evaluateTransit(
                        dir = SwipeDirection.UP,
                        transitMs = completedTransitMs,
                        uStart = transitStartU,
                        uEnd = completedTransitEndU,
                        hadBadPose = false,
                        currentTimestampMs = timestampMs
                    )
                    if (event != null) {
                        lockUntilMs = timestampMs + config.postSwipeLockMs
                        arm(PointingZone.UP, isPointingPose, uRaw, r0, r1, r2, r3, timestampMs)
                        emittedEvent = event
                    } else {
                        state = PointingDetectorState.IDLE
                    }
                    upZoneReachedTimeMs = null
                } else if (elapsedSinceUp >= config.poseConfirmMs) {
                    // Timed out waiting for pose!
                    evaluateTransit(
                        dir = SwipeDirection.UP,
                        transitMs = completedTransitMs,
                        uStart = transitStartU,
                        uEnd = completedTransitEndU,
                        hadBadPose = true,
                        currentTimestampMs = timestampMs
                    )
                    state = PointingDetectorState.IDLE
                    upZoneReachedTimeMs = null
                }
            }

            PointingDetectorState.TRANSIT_DOWN -> {
                val transitElapsed = timestampMs - transitStartTimeMs

                if (currentZone == PointingZone.DOWN) {
                    // Target reached! DOWN emit has no pose requirement at the end.
                    emittedEvent = handleDownZoneReached(timestampMs, uRaw, r0, r1, r2, r3)
                } else if (currentZone == PointingZone.UP && transitElapsed > config.minTransitMs) {
                    // Reversed back into UP zone
                    evaluateTransit(
                        dir = SwipeDirection.DOWN,
                        transitMs = transitElapsed,
                        uStart = transitStartU,
                        uEnd = uRaw,
                        hadBadPose = false,
                        extraFail = "reversed",
                        currentTimestampMs = timestampMs
                    )
                    if (pointing) {
                        arm(PointingZone.UP, pointing, uRaw, r0, r1, r2, r3, timestampMs)
                    } else {
                        state = PointingDetectorState.IDLE
                    }
                } else if (transitElapsed > config.maxTransitMs) {
                    // Slow timeout mid-transit
                    evaluateTransit(
                        dir = SwipeDirection.DOWN,
                        transitMs = transitElapsed,
                        uStart = transitStartU,
                        uEnd = uRaw,
                        hadBadPose = false,
                        isTimeout = true,
                        currentTimestampMs = timestampMs
                    )
                    state = PointingDetectorState.IDLE
                }
            }
        }

        prevU = smoothedU
        prevTimestampMs = timestampMs
        prevZone = currentZone

        return emittedEvent
    }

    private fun handleUpZoneReached(
        timestampMs: Long,
        uRaw: Float,
        r0: Float,
        r1: Float,
        r2: Float,
        r3: Float
    ): SwipeEvent? {
        completedTransitMs = timestampMs - transitStartTimeMs
        completedTransitEndU = uRaw
        upZoneReachedTimeMs = timestampMs

        val poseConfirmed = recent3FramesPose.count { it } >= config.poseConfirmMinTrue
        return if (poseConfirmed) {
            val event = evaluateTransit(
                dir = SwipeDirection.UP,
                transitMs = completedTransitMs,
                uStart = transitStartU,
                uEnd = completedTransitEndU,
                hadBadPose = false,
                currentTimestampMs = timestampMs
            )
            if (event != null) {
                lockUntilMs = timestampMs + config.postSwipeLockMs
                arm(PointingZone.UP, isPointingPose, uRaw, r0, r1, r2, r3, timestampMs)
            } else {
                state = PointingDetectorState.IDLE
            }
            upZoneReachedTimeMs = null
            event
        } else {
            state = PointingDetectorState.CONFIRMING_UP
            null
        }
    }

    private fun handleDownZoneReached(
        timestampMs: Long,
        uRaw: Float,
        r0: Float,
        r1: Float,
        r2: Float,
        r3: Float
    ): SwipeEvent? {
        val transitElapsed = timestampMs - transitStartTimeMs
        val event = evaluateTransit(
            dir = SwipeDirection.DOWN,
            transitMs = transitElapsed,
            uStart = transitStartU,
            uEnd = uRaw,
            hadBadPose = false,
            currentTimestampMs = timestampMs
        )
        if (event != null) {
            lockUntilMs = timestampMs + config.postSwipeLockMs
            arm(PointingZone.DOWN, isPointingPose, uRaw, r0, r1, r2, r3, timestampMs)
        } else {
            state = PointingDetectorState.IDLE
        }
        return event
    }

    internal fun evaluateTransit(
        dir: SwipeDirection,
        transitMs: Long,
        uStart: Float,
        uEnd: Float,
        hadBadPose: Boolean,
        extraFail: String? = null,
        isTimeout: Boolean = false,
        currentTimestampMs: Long = 0L
    ): SwipeEvent? {
        val fails = mutableListOf<String>()

        if (transitMs > config.maxTransitMs || isTimeout) fails.add("slow")
        if (!isTimeout && transitMs < config.minTransitMs) fails.add("fast")
        if (hadBadPose) fails.add("pose")
        val wasLocked = transitStartedDuringLock || (currentTimestampMs < lockUntilMs)
        if (wasLocked) fails.add("lock")

        // Travel check: required travel across zones and minimum displacement of minTravel
        if (!isTimeout && extraFail != "reversed") {
            val travelValid = when (dir) {
                SwipeDirection.UP -> (uStart <= config.downZoneThreshold && uEnd >= config.upZoneThreshold)
                SwipeDirection.DOWN -> (uStart >= config.upZoneThreshold && uEnd <= config.downZoneThreshold)
            } && kotlin.math.abs(uEnd - uStart) >= config.minTravel

            if (!travelValid) {
                fails.add("travel")
            }
        }

        if (extraFail != null) fails.add(extraFail)

        val verdict = if (fails.isEmpty()) "EMIT" else "REJECT"
        val failsStr = if (fails.isEmpty()) "none" else fails.joinToString(",")

        val sinceLastEmitMs = if (lastEmitTimestampMs != null) {
            currentTimestampMs - lastEmitTimestampMs!!
        } else {
            -1L
        }

        log(
            String.format(
                Locale.US,
                "PT SWIPE dir=%s transitMs=%d uStart=%.2f uEnd=%.2f verdict=%s fails=[%s] sinceLastEmitMs=%d",
                dir.name, transitMs, uStart, uEnd, verdict, failsStr, sinceLastEmitMs
            )
        )

        return if (fails.isEmpty()) {
            lastEmitTimestampMs = currentTimestampMs
            SwipeEvent(
                direction = dir,
                timestampMs = currentTimestampMs,
                displacement = kotlin.math.abs(uEnd - uStart),
                peakSpeed = 0f,
                durationMs = transitMs
            )
        } else {
            null
        }
    }

    private fun handleHandLost(timestampMs: Long) {
        val lastSeen = lastHandTimestampMs ?: return
        if (timestampMs - lastSeen > config.handLostGraceMs) {
            triggerHandLossReset()
        }
    }

    private fun triggerHandLossReset() {
        state = PointingDetectorState.IDLE
        recentPoseHistory.clear()
        recent3FramesPose.clear()
        isPointingPose = false
        currentSettlingZone = null
        settleStartTimeMs = null
        lastArmedURaw = null
        lastArmedTimestampMs = null
        transitStartTimeMs = 0L
        transitStartedDuringLock = false
        upZoneReachedTimeMs = null
        completedTransitMs = 0L
        completedTransitEndU = 0f
        lockUntilMs = 0L
    }
}
