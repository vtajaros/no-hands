package com.delata.nohands.gesture

import com.delata.nohands.vision.NormalizedPoint
import com.delata.nohands.vision.Point3D
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Pure Kotlin finger flick detector with zero Android dependencies.
 * Uses 3D finger curl angles (thetaMcp + thetaPip) to recognize quick finger flicks
 * invariant to wrist translation, hand rotation, and camera distance.
 */
@Deprecated("Replaced by PointingSwipeDetector")
class FingerFlickDetector(
    private val config: FlickConfig = FlickConfig(),
    private val log: (String) -> Unit = {}
) {
    companion object {
        // MediaPipe hand landmark indices
        const val WRIST = 0
        val FINGER_MCPS = intArrayOf(5, 9, 13, 17)
        val FINGER_PIPS = intArrayOf(6, 10, 14, 18)
        val FINGER_DIPS = intArrayOf(7, 11, 15, 19)
        val FINGER_TIPS = intArrayOf(8, 12, 16, 20)
    }

    private class ActiveStroke(
        val startTimeMs: Long,
        val startC: Float,
        val direction: SwipeDirection,
        val wristStartX: Float,
        val wristStartY: Float,
        val handSizeAtStart: Float,
        initialOmega: Float,
        initialAgreeing: Int
    ) {
        var lastActiveTimeMs: Long = startTimeMs
        var lastActiveC: Float = startC
        var peakOmega: Float = initialOmega
        var slowerFrames: Int = 0
        var maxFingersAgreeing: Int = initialAgreeing
        var maxWristTravel: Float = 0f
    }

    private var state: DetectorState = DetectorState.SETTLING
    private var isHandTracked: Boolean = false
    private var consecutiveFrames: Int = 0
    private var lastHandTimestampMs: Long? = null
    private var hasResetForCurrentLoss: Boolean = false

    private var prevTimestampMs: Long = 0L
    private var prevC: Float = 0f
    private var prevOmega: Float = 0f
    private var prevWristSpeed: Float = 0f
    private var prevWristX: Float = 0f
    private var prevWristY: Float = 0f
    private val prevCurls = FloatArray(4)
    private var isFirstSampleOfHand: Boolean = true

    private var activeStroke: ActiveStroke? = null
    private var cooldownStartTimestampMs: Long = 0L
    private var settleStartTimestampMs: Long? = null

    // For HUD debug snapshot
    private var currentC: Float = 0f
    private var currentOmega: Float = 0f
    private var currentDeltaC: Float = 0f

    private fun transitionTo(newState: DetectorState, timestampMs: Long) {
        if (state != newState) {
            val oldState = state
            state = newState
            log("FLICK STATE $oldState->$newState t=$timestampMs")
        }
    }

    /**
     * Resets detector state (e.g., when tracking is paused, stopped, or delegate toggled).
     */
    fun reset() {
        state = DetectorState.SETTLING
        activeStroke = null
        isHandTracked = false
        consecutiveFrames = 0
        lastHandTimestampMs = null
        hasResetForCurrentLoss = false
        prevTimestampMs = 0L
        prevC = 0f
        prevOmega = 0f
        prevWristSpeed = 0f
        prevWristX = 0f
        prevWristY = 0f
        isFirstSampleOfHand = true
        settleStartTimestampMs = null
        cooldownStartTimestampMs = 0L
        currentC = 0f
        currentOmega = 0f
        currentDeltaC = 0f
    }

    /**
     * Returns a debug snapshot for HUD and diagnostics.
     */
    fun getDebugSnapshot(): GestureDebug {
        return GestureDebug(
            state = state,
            windowedDy = currentDeltaC,
            speed = abs(currentOmega),
            palmOpen = true,
            curlDeg = currentC,
            omegaDegPerSec = currentOmega
        )
    }

    /**
     * Computes the angle in degrees between vector (B - A) and vector (C - B).
     */
    private fun angleDeg(
        ax: Float, ay: Float, az: Float,
        bx: Float, by: Float, bz: Float,
        cx: Float, cy: Float, cz: Float
    ): Float {
        val ux = bx - ax
        val uy = by - ay
        val uz = bz - az
        val vx = cx - bx
        val vy = cy - by
        val vz = cz - bz
        val lu = sqrt(ux * ux + uy * uy + uz * uz)
        val lv = sqrt(vx * vx + vy * vy + vz * vz)
        if (lu < 1e-6f || lv < 1e-6f) return 0f
        val dot = ux * vx + uy * vy + uz * vz
        val cosTheta = (dot / (lu * lv)).coerceIn(-1f, 1f)
        return (Math.acos(cosTheta.toDouble()) * (180.0 / Math.PI)).toFloat()
    }

    private fun directionForOmega(omega: Float): SwipeDirection {
        return if (omega < 0f) {
            if (config.flexionIsDown) SwipeDirection.UP else SwipeDirection.DOWN
        } else {
            if (config.flexionIsDown) SwipeDirection.DOWN else SwipeDirection.UP
        }
    }

    /**
     * Processes one frame of tracking data.
     *
     * @param timestampMs Monotonically increasing timestamp in milliseconds.
     * @param landmarks Normalized 2D landmarks for the hand (at least 21 points), or null if lost.
     * @param worldLandmarks Metric 3D world landmarks for the hand (at least 21 points), or null if unavailable.
     * @param aspect Aspect ratio (width / height) of the upright analysis bitmap (default 0.75).
     * @return A [SwipeEvent] if a valid flick was completed and recognized on this frame, null otherwise.
     */
    fun onFrame(
        timestampMs: Long,
        landmarks: List<NormalizedPoint>?,
        worldLandmarks: List<Point3D>? = null,
        aspect: Float = config.defaultAspect
    ): SwipeEvent? {
        val has2d = landmarks != null && landmarks.size >= 21
        val has3d = worldLandmarks != null && worldLandmarks.size >= 21

        // 1. Hand missing
        if (!has2d && !has3d) {
            if (isHandTracked) {
                val frames = consecutiveFrames
                isHandTracked = false
                isFirstSampleOfHand = true
                log("FLICK HAND LOST after $frames frames")
            }
            handleHandLost(timestampMs)
            return null
        }

        // 2. Check if hand loss exceeded grace period before this frame
        val lastSeen = lastHandTimestampMs
        if (lastSeen != null && !hasResetForCurrentLoss && (timestampMs - lastSeen > config.handLostGraceMs)) {
            val gap = timestampMs - lastSeen
            hasResetForCurrentLoss = true
            log("FLICK RESET loss exceeded grace period (${gap}ms > ${config.handLostGraceMs}ms)")
            triggerHandLossReset(timestampMs)
        }

        if (!isHandTracked) {
            isHandTracked = true
            hasResetForCurrentLoss = false
            log("FLICK HAND ACQUIRED")
        }

        lastHandTimestampMs = timestampMs
        consecutiveFrames++

        // Extract 3D points (preferring metric worldLandmarks, fallback to 2D with aspect correction)
        val p3d = if (has3d) {
            worldLandmarks!!
        } else {
            landmarks!!.map { pt -> Point3D(pt.x * aspect, pt.y, 0f) }
        }

        // Compute 2D wrist position and hand size for wrist gate tracking
        val wrist2d = if (has2d) {
            NormalizedPoint(landmarks!![0].x * aspect, landmarks[0].y)
        } else {
            NormalizedPoint(p3d[0].x, p3d[0].y)
        }
        val mcp9_2d = if (has2d) {
            NormalizedPoint(landmarks!![9].x * aspect, landmarks[9].y)
        } else {
            NormalizedPoint(p3d[9].x, p3d[9].y)
        }
        val rawHandSize = sqrt(
            (mcp9_2d.x - wrist2d.x) * (mcp9_2d.x - wrist2d.x) +
            (mcp9_2d.y - wrist2d.y) * (mcp9_2d.y - wrist2d.y)
        )
        val safeHandSize = if (rawHandSize < 0.05f) 0.05f else rawHandSize

        // 3. Compute curl angles for each finger
        val curls = FloatArray(4)
        var sumCurl = 0f
        val w = p3d[WRIST]

        for (f in 0 until 4) {
            val m = p3d[FINGER_MCPS[f]]
            val p = p3d[FINGER_PIPS[f]]
            val d = p3d[FINGER_DIPS[f]]

            val thetaMcp = angleDeg(w.x, w.y, w.z, m.x, m.y, m.z, p.x, p.y, p.z)
            val thetaPip = angleDeg(m.x, m.y, m.z, p.x, p.y, p.z, d.x, d.y, d.z)
            val curl = thetaMcp + thetaPip
            curls[f] = curl
            sumCurl += curl
        }

        val c = sumCurl / 4f

        // First sample of tracking
        if (isFirstSampleOfHand) {
            isFirstSampleOfHand = false
            if (prevTimestampMs == 0L) {
                prevTimestampMs = timestampMs
                prevC = c
                prevOmega = 0f
                prevWristSpeed = 0f
                prevWristX = wrist2d.x
                prevWristY = wrist2d.y
                for (f in 0 until 4) prevCurls[f] = curls[f]
                currentC = c
                currentOmega = 0f
                currentDeltaC = 0f
                return null
            }
        }

        val dtMs = timestampMs - prevTimestampMs
        if (dtMs <= 0L) {
            return null
        }
        val dtSec = dtMs / 1000f

        // 4. Compute angular velocity omega (dC/dt) and wrist speed
        val rawOmega = (c - prevC) / dtSec
        val omega = config.emaAlpha * rawOmega + (1f - config.emaAlpha) * prevOmega

        val dxWrist = (wrist2d.x - prevWristX) / safeHandSize
        val dyWrist = (wrist2d.y - prevWristY) / safeHandSize
        val rawWristSpeed = sqrt(dxWrist * dxWrist + dyWrist * dyWrist) / dtSec
        val wristSpeed = 0.5f * rawWristSpeed + 0.5f * prevWristSpeed

        // Count fingers agreeing with the direction of omega
        var agreeingCount = 0
        if (abs(omega) > 0.01f) {
            for (f in 0 until 4) {
                val dCurl = curls[f] - prevCurls[f]
                if (omega < 0f && dCurl < -0.01f) {
                    agreeingCount++
                } else if (omega > 0f && dCurl > 0.01f) {
                    agreeingCount++
                }
            }
        }

        currentC = c
        currentOmega = omega
        currentDeltaC = c - prevC

        // 5. Throttled per-frame diagnostic log line
        val stroke = activeStroke
        if (abs(omega) >= config.flickKeepDegPerSec || stroke != null) {
            log(
                String.format(
                    Locale.US,
                    "FLICK SIG t=%d C=%.1f omega=%.1f wristSpeed=%.2f curls=[%.1f,%.1f,%.1f,%.1f] agreeing=%d/4",
                    timestampMs, c, omega, wristSpeed,
                    curls[0], curls[1], curls[2], curls[3],
                    agreeingCount
                )
            )
        }

        var emittedEvent: SwipeEvent? = null

        // 6. State machine transitions
        if (state == DetectorState.COOLDOWN) {
            if (timestampMs - cooldownStartTimestampMs >= config.refractoryMs) {
                transitionTo(DetectorState.SETTLING, timestampMs)
                settleStartTimestampMs = null
            }
        }

        if (state == DetectorState.SETTLING) {
            if (abs(omega) < config.settleOmega && wristSpeed < config.maxWristSpeed) {
                val settleStart = settleStartTimestampMs
                if (settleStart == null) {
                    settleStartTimestampMs = timestampMs
                } else if (timestampMs - settleStart >= config.settleMs) {
                    transitionTo(DetectorState.ARMED, timestampMs)
                    settleStartTimestampMs = null
                }
            } else {
                settleStartTimestampMs = null
            }
        }

        // 7. Flick stroke detection while ARMED
        if (state == DetectorState.ARMED) {
            val currentStroke = activeStroke
            if (currentStroke == null) {
                // Check if a new flick stroke starts
                if (abs(omega) >= config.flickStartDegPerSec &&
                    agreeingCount >= config.minFingersAgreeing &&
                    wristSpeed <= config.maxWristSpeed
                ) {
                    val flickDir = directionForOmega(omega)
                    activeStroke = ActiveStroke(
                        startTimeMs = prevTimestampMs,
                        startC = prevC,
                        direction = flickDir,
                        wristStartX = prevWristX,
                        wristStartY = prevWristY,
                        handSizeAtStart = safeHandSize,
                        initialOmega = abs(omega),
                        initialAgreeing = agreeingCount
                    ).apply {
                        lastActiveTimeMs = timestampMs
                        lastActiveC = c
                    }
                }
            } else {
                // Active stroke continuation and metrics update
                currentStroke.peakOmega = max(currentStroke.peakOmega, abs(omega))
                currentStroke.maxFingersAgreeing = max(currentStroke.maxFingersAgreeing, agreeingCount)

                val dxFromStart = (wrist2d.x - currentStroke.wristStartX) / currentStroke.handSizeAtStart
                val dyFromStart = (wrist2d.y - currentStroke.wristStartY) / currentStroke.handSizeAtStart
                val wristDistFromStart = sqrt(dxFromStart * dxFromStart + dyFromStart * dyFromStart)
                currentStroke.maxWristTravel = max(currentStroke.maxWristTravel, wristDistFromStart)

                val currentDir = directionForOmega(omega)
                val signReversed = (currentDir != currentStroke.direction)
                val speedDropped = (abs(omega) < config.flickKeepDegPerSec)

                var shouldEvaluate = false

                if (!signReversed && !speedDropped) {
                    currentStroke.slowerFrames = 0
                    currentStroke.lastActiveTimeMs = timestampMs
                    currentStroke.lastActiveC = c
                } else if (!signReversed && speedDropped) {
                    currentStroke.slowerFrames++
                    if (currentStroke.slowerFrames <= 2) {
                        currentStroke.lastActiveTimeMs = timestampMs
                        currentStroke.lastActiveC = c
                    } else {
                        shouldEvaluate = true
                    }
                } else {
                    // Sign reversed
                    shouldEvaluate = true
                }

                if (shouldEvaluate) {
                    emittedEvent = evaluateStroke(currentStroke, timestampMs)
                    activeStroke = null
                    if (emittedEvent != null) {
                        transitionTo(DetectorState.COOLDOWN, timestampMs)
                        cooldownStartTimestampMs = timestampMs
                    }
                }
            }
        }

        // Store state for next frame
        prevTimestampMs = timestampMs
        prevC = c
        prevOmega = omega
        prevWristSpeed = wristSpeed
        prevWristX = wrist2d.x
        prevWristY = wrist2d.y
        for (f in 0 until 4) prevCurls[f] = curls[f]

        return emittedEvent
    }

    private fun evaluateStroke(stroke: ActiveStroke, currentTimestampMs: Long): SwipeEvent? {
        val duration = stroke.lastActiveTimeMs - stroke.startTimeMs
        val deltaC = abs(stroke.lastActiveC - stroke.startC)

        val fails = mutableListOf<String>()
        if (duration < config.minDurationMs || duration > config.maxDurationMs) {
            fails.add("duration")
        }
        if (deltaC < config.minFlickDeltaDeg) {
            fails.add("deltaC")
        }
        if (stroke.peakOmega < config.minPeakDegPerSec) {
            fails.add("speed")
        }
        if (stroke.maxWristTravel > config.maxWristTravel) {
            fails.add("wrist")
        }
        val isEnabled = if (stroke.direction == SwipeDirection.UP) config.enableUp else config.enableDown
        if (!isEnabled) {
            fails.add("disabled")
        }

        val verdict = if (fails.isEmpty()) "EMIT" else "REJECT"
        val failsStr = if (fails.isEmpty()) "none" else fails.joinToString(",")

        log(
            String.format(
                Locale.US,
                "FLICK STROKE dir=%s deltaC=%.1f dur=%d peakOmega=%.1f wristTravel=%.2f fingers=%d/4 verdict=%s fails=[%s]",
                stroke.direction.name,
                deltaC,
                duration,
                stroke.peakOmega,
                stroke.maxWristTravel,
                stroke.maxFingersAgreeing,
                verdict,
                failsStr
            )
        )

        return if (fails.isEmpty()) {
            SwipeEvent(
                direction = stroke.direction,
                timestampMs = currentTimestampMs,
                displacement = deltaC,
                peakSpeed = stroke.peakOmega,
                durationMs = duration
            )
        } else {
            null
        }
    }

    private fun handleHandLost(timestampMs: Long) {
        val lastSeen = lastHandTimestampMs ?: return
        val elapsedSinceLoss = timestampMs - lastSeen

        if (elapsedSinceLoss > config.handLostGraceMs) {
            if (!hasResetForCurrentLoss) {
                hasResetForCurrentLoss = true
                log("FLICK RESET loss exceeded grace period (${elapsedSinceLoss}ms > ${config.handLostGraceMs}ms)")
                triggerHandLossReset(timestampMs)
            }
        }
    }

    private fun triggerHandLossReset(timestampMs: Long) {
        activeStroke = null
        transitionTo(DetectorState.SETTLING, timestampMs)
        settleStartTimestampMs = null
        consecutiveFrames = 0
        prevTimestampMs = 0L
        prevOmega = 0f
        prevWristSpeed = 0f
        currentC = 0f
        currentOmega = 0f
        currentDeltaC = 0f
    }
}
