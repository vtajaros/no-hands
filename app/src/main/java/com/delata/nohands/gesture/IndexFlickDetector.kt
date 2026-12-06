package com.delata.nohands.gesture

import com.delata.nohands.vision.NormalizedPoint
import com.delata.nohands.vision.Point3D
import java.util.ArrayDeque
import java.util.Locale
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.sqrt

private fun SwipeDirection.opposite(): SwipeDirection {
    return when (this) {
        SwipeDirection.UP -> SwipeDirection.DOWN
        SwipeDirection.DOWN -> SwipeDirection.UP
    }
}

/**
 * Pure Kotlin index-finger vertical flick detector (UP = Next, DOWN = Previous) with zero Android dependencies.
 *
 * Tracks a resting starting anchor before each flick and computes net start-to-end displacement
 * (blending fingertip displacement and wrist-relative fingertip displacement) in hand-scale-normalized
 * coordinates, gated by 3D joint-angle pose, finger-over-wrist dominance, a symmetric impulse arbiter
 * against wind-up dips, and a symmetric cooldown.
 */
class IndexFlickDetector(
    initialConfig: IndexFlickConfig = IndexFlickConfig(),
    private val log: (String) -> Unit = {}
) {
    companion object {
        private const val WRIST = 0
        private val FINGER_MCPS = intArrayOf(5, 9, 13, 17)
        private val FINGER_PIPS = intArrayOf(6, 10, 14, 18)
        private val FINGER_DIPS = intArrayOf(7, 11, 15, 19)
        private val FINGER_TIPS = intArrayOf(8, 12, 16, 20)
    }

    private class ActiveStroke(
        val startTimeMs: Long,
        val direction: SwipeDirection,
        val startTipX: Float,
        val startTipY: Float,
        val startWristX: Float,
        val startWristY: Float,
        val startHandScale: Float,
        initialTucked: Boolean,
        initialIndexExt: Boolean
    ) {
        var netEffDy: Float = 0f
        var netEffDx: Float = 0f
        var netRelDy: Float = 0f
        var netRelDx: Float = 0f
        var netTipDy: Float = 0f
        var netTipDx: Float = 0f
        var peakSpeed: Float = 0f
        var totalFrames: Int = 1
        var tuckedFrames: Int = if (initialTucked) 1 else 0
        var indexExtendedFrames: Int = if (initialIndexExt) 1 else 0
        var slowFrames: Int = 0

        var lastActiveTimeMs: Long = startTimeMs
        var lastActiveNetEffDy: Float = 0f
        var lastActiveNetEffDx: Float = 0f
        var lastActiveNetRelDy: Float = 0f
        var lastActiveNetRelDx: Float = 0f
        var lastActiveNetTipDy: Float = 0f
        var lastActiveNetTipDx: Float = 0f
        var lastActiveTotalFrames: Int = 1
        var lastActiveTuckedFrames: Int = tuckedFrames
        var lastActiveIndexExtendedFrames: Int = indexExtendedFrames
        var lastActivePeakSpeed: Float = 0f

        fun snapshotActive(timestampMs: Long) {
            lastActiveTimeMs = timestampMs
            lastActiveNetEffDy = netEffDy
            lastActiveNetEffDx = netEffDx
            lastActiveNetRelDy = netRelDy
            lastActiveNetRelDx = netRelDx
            lastActiveNetTipDy = netTipDy
            lastActiveNetTipDx = netTipDx
            lastActiveTotalFrames = totalFrames
            lastActiveTuckedFrames = tuckedFrames
            lastActiveIndexExtendedFrames = indexExtendedFrames
            lastActivePeakSpeed = peakSpeed
        }
    }

    private data class AxisMetrics(
        val dirEff: Float,
        val dirRel: Float,
        val dirTip: Float,
        val absCross: Float
    )

    private data class PendingStroke(
        val event: SwipeEvent,
        val score: Float,
        val confirmAtMs: Long
    )

    private data class PoseEval(
        val otherTucked: Boolean,
        val indexExtended: Boolean,
        val curlsDeg: List<Float>
    )

    @Volatile
    private var config: IndexFlickConfig = initialConfig

    private var isHandTracked: Boolean = false
    private var lastHandTimestampMs: Long? = null
    private var isFirstSample: Boolean = true

    private var smoothedTipX: Float = 0f
    private var smoothedTipY: Float = 0f
    private var smoothedWristX: Float = 0f
    private var smoothedWristY: Float = 0f
    private var smoothedHandScale: Float = 0.2f

    private var prevTimestampMs: Long = 0L
    private var prevTipX: Float = 0f
    private var prevTipY: Float = 0f
    private var prevWristX: Float = 0f
    private var prevWristY: Float = 0f
    private var prevTucked: Boolean = false
    private var prevIndexExt: Boolean = false

    // Resting starting anchor updated whenever the hand is calm and idle
    private var restTipX: Float = 0f
    private var restTipY: Float = 0f
    private var restWristX: Float = 0f
    private var restWristY: Float = 0f
    private var restHandScale: Float = 0.2f
    private var restAnchorTimeMs: Long? = null

    private val recentTucked = ArrayDeque<Boolean>()
    private var currentPoseReady: Boolean = false
    private var currentPoseHint: String = "Show hand"
    private var currentVy: Float = 0f
    private var currentCurlsDeg: List<Float> = emptyList()
    private var lastRejectReason: String = ""

    private var initialSettled: Boolean = false
    private var initialSettleStartMs: Long? = null

    private var lastEmitTimeMs: Long? = null
    private var lastEmitDir: SwipeDirection? = null
    private var needsFreshStartAfterEmit: Boolean = false
    private var ignoringReturnDir: SwipeDirection? = null
    private var awaitingPostUpReturn: Boolean = false
    private var pendingStroke: PendingStroke? = null
    private var lastBlockedLogMs: Long = 0L

    private var activeStroke: ActiveStroke? = null

    fun updateConfig(newConfig: IndexFlickConfig) {
        config = newConfig
    }

    fun reset() {
        isHandTracked = false
        lastHandTimestampMs = null
        isFirstSample = true
        smoothedTipX = 0f
        smoothedTipY = 0f
        smoothedWristX = 0f
        smoothedWristY = 0f
        smoothedHandScale = 0.2f
        prevTimestampMs = 0L
        prevTipX = 0f
        prevTipY = 0f
        prevWristX = 0f
        prevWristY = 0f
        prevTucked = false
        prevIndexExt = false
        restTipX = 0f
        restTipY = 0f
        restWristX = 0f
        restWristY = 0f
        restHandScale = 0.2f
        restAnchorTimeMs = null
        recentTucked.clear()
        currentPoseReady = false
        currentPoseHint = "Show hand"
        currentVy = 0f
        currentCurlsDeg = emptyList()
        lastRejectReason = ""
        initialSettled = false
        initialSettleStartMs = null
        lastEmitTimeMs = null
        lastEmitDir = null
        needsFreshStartAfterEmit = false
        ignoringReturnDir = null
        awaitingPostUpReturn = false
        pendingStroke = null
        lastBlockedLogMs = 0L
        activeStroke = null
    }

    fun getDebugSnapshot(): GestureDebug {
        val cfg = config
        val now = lastHandTimestampMs ?: 0L
        val emitTime = lastEmitTimeMs
        val inCooldown = emitTime != null && (
            needsFreshStartAfterEmit || (now - emitTime < cfg.cooldownMs)
        )

        val stroke = activeStroke
        val pending = pendingStroke
        val flickState = when {
            !isHandTracked -> "SETTLING"
            stroke != null -> "TRACKING_${stroke.direction.name}"
            pending != null -> "CONFIRMING_${pending.event.direction.name}"
            !initialSettled -> "SETTLING"
            inCooldown -> "LOCKED"
            else -> "ARMED"
        }

        val detectorState = when {
            !isHandTracked || !initialSettled -> DetectorState.SETTLING
            inCooldown -> DetectorState.COOLDOWN
            else -> DetectorState.ARMED
        }

        val hint = if (!isHandTracked) "No hand" else currentPoseHint
        val strokeDisp = stroke?.netEffDy ?: 0f

        return GestureDebug(
            state = detectorState,
            flickState = flickState,
            poseReady = currentPoseReady,
            poseHint = hint,
            effectiveVy = currentVy,
            strokeDisp = strokeDisp,
            triggerThresholdSpeed = cfg.minPeakSpeed,
            curlsDeg = currentCurlsDeg,
            lastRejectReason = lastRejectReason
        )
    }

    fun onFrame(
        timestampMs: Long,
        landmarks: List<NormalizedPoint>?,
        worldLandmarks: List<Point3D>? = null,
        aspect: Float = config.defaultAspect
    ): SwipeEvent? {
        val cfg = config

        // 1. Hand missing check
        if (landmarks == null || landmarks.size < 21) {
            if (isHandTracked) {
                isHandTracked = false
                currentVy = 0f
                currentPoseReady = false
                currentPoseHint = "No hand"
                currentCurlsDeg = emptyList()
            }
            val lastSeen = lastHandTimestampMs
            if (lastSeen != null && (timestampMs - lastSeen > cfg.handLostGraceMs)) {
                triggerHandLossReset()
            }
            return null
        }

        val lastSeen = lastHandTimestampMs
        if (lastSeen != null && (timestampMs - lastSeen > cfg.handLostGraceMs)) {
            triggerHandLossReset()
        }

        isHandTracked = true
        lastHandTimestampMs = timestampMs

        // 2. Aspect-corrected 2D coordinates
        val pts = landmarks.map { pt -> NormalizedPoint(pt.x * aspect, pt.y) }
        val wristRaw = pts[WRIST]
        val tipRaw = pts[8]

        val rawScale = maxOf(
            dist2D(pts[WRIST], pts[9]),
            dist2D(pts[5], pts[17]) * 1.15f,
            0.05f
        )

        // 3. Evaluate finger pose (3D curl angles preferred, 2D ratio fallback)
        val pose = evaluatePose(cfg, pts, worldLandmarks)
        currentCurlsDeg = pose.curlsDeg

        recentTucked.addLast(pose.otherTucked)
        while (recentTucked.size > 3) {
            recentTucked.removeFirst()
        }
        val minTrue = if (recentTucked.size >= 3) 2 else 1
        val smoothedTucked = recentTucked.count { it } >= minTrue

        currentPoseReady = smoothedTucked && pose.indexExtended
        currentPoseHint = when {
            !smoothedTucked -> "Tuck other fingers"
            !pose.indexExtended -> "Extend index"
            else -> "Index ready"
        }

        // 4. First sample initialization
        if (isFirstSample) {
            isFirstSample = false
            smoothedHandScale = rawScale
            smoothedTipX = tipRaw.x
            smoothedTipY = tipRaw.y
            smoothedWristX = wristRaw.x
            smoothedWristY = wristRaw.y

            prevTimestampMs = timestampMs
            prevTipX = smoothedTipX
            prevTipY = smoothedTipY
            prevWristX = smoothedWristX
            prevWristY = smoothedWristY
            prevTucked = smoothedTucked
            prevIndexExt = pose.indexExtended

            updateRestAnchor(timestampMs, smoothedHandScale)

            initialSettled = false
            initialSettleStartMs = timestampMs
            currentVy = 0f
            return null
        }

        // 5. Smooth hand scale and positions
        smoothedHandScale = cfg.scaleEmaAlpha * rawScale + (1f - cfg.scaleEmaAlpha) * smoothedHandScale
        val handScale = max(smoothedHandScale, 0.05f)

        smoothedTipX = cfg.emaAlpha * tipRaw.x + (1f - cfg.emaAlpha) * smoothedTipX
        smoothedTipY = cfg.emaAlpha * tipRaw.y + (1f - cfg.emaAlpha) * smoothedTipY
        smoothedWristX = cfg.emaAlpha * wristRaw.x + (1f - cfg.emaAlpha) * smoothedWristX
        smoothedWristY = cfg.emaAlpha * wristRaw.y + (1f - cfg.emaAlpha) * smoothedWristY

        val dtMs = timestampMs - prevTimestampMs
        if (dtMs <= 0L) {
            return null
        }
        val dtSec = dtMs / 1000f

        val dTipY = (prevTipY - smoothedTipY) / handScale
        val dTipX = (smoothedTipX - prevTipX) / handScale
        val dWristY = (prevWristY - smoothedWristY) / handScale
        val dWristX = (smoothedWristX - prevWristX) / handScale

        val dRelY = dTipY - dWristY
        val dRelX = dTipX - dWristX

        val effDy = (1f - cfg.relWeight) * dTipY + cfg.relWeight * dRelY
        val effDx = (1f - cfg.relWeight) * dTipX + cfg.relWeight * dRelX

        val vy = effDy / dtSec
        val vx = effDx / dtSec
        val absVy = abs(vy)
        val totalSpeed = absVy
        currentVy = vy

        // 6. Initial settle gate
        if (!initialSettled) {
            if (totalSpeed < cfg.settleSpeed) {
                val start = initialSettleStartMs
                if (start == null) {
                    initialSettleStartMs = timestampMs
                } else if (timestampMs - start >= cfg.initialSettleMs) {
                    initialSettled = true
                    initialSettleStartMs = null
                }
            } else {
                initialSettleStartMs = null
            }
        }

        // 7. Update post-emit fresh-start, return-stroke suppression, and post-UP return guard tracking
        val emitTime = lastEmitTimeMs
        val emitDir = lastEmitDir
        if (emitTime != null && emitDir != null) {
            if (needsFreshStartAfterEmit) {
                val slowed = totalSpeed < cfg.settleSpeed
                val reversed = isVelocityOpposite(emitDir, vy, cfg.strokeKeepSpeed)
                if (slowed || reversed) {
                    needsFreshStartAfterEmit = false
                }
            }

            val elapsed = timestampMs - emitTime
            val oppDir = emitDir.opposite()
            if (elapsed < cfg.cooldownMs) {
                if (isVelocityAlong(oppDir, vy, cfg.strokeStartSpeed)) {
                    ignoringReturnDir = oppDir
                }
            } else if (ignoringReturnDir != null) {
                val igDir = ignoringReturnDir!!
                val stoppedOrReversed = totalSpeed < cfg.settleSpeed ||
                    isVelocityOpposite(igDir, vy, cfg.strokeKeepSpeed)
                if (stoppedOrReversed) {
                    ignoringReturnDir = null
                }
            }

            if (awaitingPostUpReturn && elapsed > cfg.postUpReturnGuardMs) {
                awaitingPostUpReturn = false
            }
        }

        // Keep resting starting anchor fresh whenever idle and calm
        if (activeStroke == null && totalSpeed < cfg.settleSpeed) {
            updateRestAnchor(timestampMs, handScale)
        }

        var emittedEvent: SwipeEvent? = null
        val stroke = activeStroke

        if (stroke == null) {
            val candDir = if (initialSettled) pickCandidateDirection(cfg, vy, vx) else null
            if (candDir != null) {
                if (canStartDirection(cfg, candDir, timestampMs)) {
                    val created = createStroke(
                        cfg = cfg,
                        prevTimestampMs = prevTimestampMs,
                        timestampMs = timestampMs,
                        direction = candDir,
                        handScale = handScale,
                        absPrimaryV = absVy,
                        prevTucked = prevTucked,
                        currTucked = smoothedTucked,
                        prevIndexExt = prevIndexExt,
                        currIndexExt = pose.indexExtended,
                        useRestAnchor = true
                    )
                    activeStroke = created
                    emittedEvent = resolveCompetingPendingStroke(cfg, created, timestampMs)
                } else if (timestampMs - lastBlockedLogMs >= 200L) {
                    lastBlockedLogMs = timestampMs
                    val elapsed = lastEmitTimeMs?.let { timestampMs - it } ?: -1L
                    log(
                        String.format(
                            Locale.US,
                            "IFLICK BLOCKED dir=%s vy=%.2f elapsed=%d ignoring=%s postUpGuard=%b",
                            candDir.name, vy, elapsed, ignoringReturnDir?.name ?: "none", awaitingPostUpReturn
                        )
                    )
                }
            }
        } else {
            val absPrimaryV = absVy
            val reversed = isVelocityOpposite(stroke.direction, vy, 0.05f)
            val dur = timestampMs - stroke.startTimeMs

            if (reversed) {
                val finished = evaluateFinishedStroke(cfg, stroke, timestampMs)
                activeStroke = null
                if (finished != null) {
                    emittedEvent = acceptCompletedStroke(
                        cfg = cfg,
                        event = finished,
                        lastActiveTimeMs = stroke.lastActiveTimeMs,
                        finishedByReversal = true,
                        timestampMs = timestampMs
                    )
                }
                val candDir = if (emittedEvent == null && initialSettled) {
                    pickCandidateDirection(cfg, vy, vx)
                } else {
                    null
                }
                if (candDir != null && canStartDirection(cfg, candDir, timestampMs)) {
                    val created = createStroke(
                        cfg = cfg,
                        prevTimestampMs = prevTimestampMs,
                        timestampMs = timestampMs,
                        direction = candDir,
                        handScale = handScale,
                        absPrimaryV = absVy,
                        prevTucked = prevTucked,
                        currTucked = smoothedTucked,
                        prevIndexExt = prevIndexExt,
                        currIndexExt = pose.indexExtended,
                        useRestAnchor = false
                    )
                    activeStroke = created
                    emittedEvent = resolveCompetingPendingStroke(cfg, created, timestampMs)
                }
            } else {
                updateStrokeNetDeltas(cfg, stroke)
                stroke.totalFrames++
                if (smoothedTucked) stroke.tuckedFrames++
                if (pose.indexExtended) stroke.indexExtendedFrames++
                if (absPrimaryV > stroke.peakSpeed) stroke.peakSpeed = absPrimaryV

                if (absPrimaryV >= cfg.strokeKeepSpeed) {
                    stroke.slowFrames = 0
                    stroke.snapshotActive(timestampMs)
                    emittedEvent = resolveCompetingPendingStroke(cfg, stroke, timestampMs)
                } else {
                    stroke.slowFrames++
                    if (pendingStroke != null && timestampMs >= pendingStroke!!.confirmAtMs) {
                        emittedEvent = resolveCompetingPendingStroke(cfg, stroke, timestampMs)
                    }
                }

                val slowDur = timestampMs - stroke.lastActiveTimeMs
                val maxDur = maxStrokeMsFor(cfg, stroke.direction)
                if (emittedEvent == null &&
                    activeStroke != null &&
                    (stroke.slowFrames > cfg.maxSlowFrames ||
                        (stroke.slowFrames >= 1 && slowDur >= cfg.maxSlowDurationMs) ||
                        dur > maxDur)
                ) {
                    val finished = evaluateFinishedStroke(cfg, stroke, timestampMs)
                    activeStroke = null
                    if (finished != null) {
                        emittedEvent = acceptCompletedStroke(
                            cfg = cfg,
                            event = finished,
                            lastActiveTimeMs = stroke.lastActiveTimeMs,
                            finishedByReversal = false,
                            timestampMs = timestampMs
                        )
                    }
                }
            }
        }

        // 8. Resolve pending stroke once hand stops/settles past confirmWindowMs
        if (emittedEvent == null && pendingStroke != null && activeStroke == null) {
            val ps = pendingStroke!!
            if (timestampMs >= ps.confirmAtMs) {
                pendingStroke = null
                val winner = ps.event.copy(timestampMs = timestampMs)
                onStrokeEmitted(winner, timestampMs)
                emittedEvent = winner
                log(
                    String.format(
                        Locale.US,
                        "IFLICK CONFIRM_WINNER dir=%s disp=%.2f peak=%.2f score=%.2f",
                        winner.direction.name,
                        winner.displacement,
                        winner.peakSpeed,
                        ps.score
                    )
                )
            }
        }

        prevTimestampMs = timestampMs
        prevTipX = smoothedTipX
        prevTipY = smoothedTipY
        prevWristX = smoothedWristX
        prevWristY = smoothedWristY
        prevTucked = smoothedTucked
        prevIndexExt = pose.indexExtended

        return emittedEvent
    }

    private fun pickCandidateDirection(
        cfg: IndexFlickConfig,
        vy: Float,
        vx: Float
    ): SwipeDirection? {
        val absVy = abs(vy)
        val absVx = abs(vx)
        return if (absVy >= cfg.strokeStartSpeed && absVy >= cfg.verticalDominance * absVx) {
            if (vy > 0f) SwipeDirection.UP else SwipeDirection.DOWN
        } else {
            null
        }
    }

    private fun isVelocityAlong(
        dir: SwipeDirection,
        vy: Float,
        minSpeed: Float
    ): Boolean {
        return when (dir) {
            SwipeDirection.UP -> vy >= minSpeed
            SwipeDirection.DOWN -> vy <= -minSpeed
        }
    }

    private fun isVelocityOpposite(
        dir: SwipeDirection,
        vy: Float,
        minSpeed: Float
    ): Boolean {
        return when (dir) {
            SwipeDirection.UP -> vy < -minSpeed
            SwipeDirection.DOWN -> vy > minSpeed
        }
    }

    private fun axisMetrics(
        dir: SwipeDirection,
        effDy: Float,
        effDx: Float,
        relDy: Float,
        tipDy: Float
    ): AxisMetrics {
        return when (dir) {
            SwipeDirection.UP -> AxisMetrics(effDy, relDy, tipDy, abs(effDx))
            SwipeDirection.DOWN -> AxisMetrics(-effDy, -relDy, -tipDy, abs(effDx))
        }
    }

    private fun updateRestAnchor(timestampMs: Long, handScale: Float) {
        restTipX = smoothedTipX
        restTipY = smoothedTipY
        restWristX = smoothedWristX
        restWristY = smoothedWristY
        restHandScale = handScale
        restAnchorTimeMs = timestampMs
    }

    private fun updateStrokeNetDeltas(cfg: IndexFlickConfig, stroke: ActiveStroke) {
        val s = max(stroke.startHandScale, 0.05f)
        val netTipDy = (stroke.startTipY - smoothedTipY) / s
        val netTipDx = (smoothedTipX - stroke.startTipX) / s
        val netWristDy = (stroke.startWristY - smoothedWristY) / s
        val netWristDx = (smoothedWristX - stroke.startWristX) / s

        val netRelDy = netTipDy - netWristDy
        val netRelDx = netTipDx - netWristDx

        stroke.netEffDy = (1f - cfg.relWeight) * netTipDy + cfg.relWeight * netRelDy
        stroke.netEffDx = (1f - cfg.relWeight) * netTipDx + cfg.relWeight * netRelDx
        stroke.netRelDy = netRelDy
        stroke.netRelDx = netRelDx
        stroke.netTipDy = netTipDy
        stroke.netTipDx = netTipDx
    }

    private fun impulseScore(peakSpeed: Float, displacement: Float): Float {
        return peakSpeed * (0.4f + displacement)
    }

    private fun beatsPending(
        cfg: IndexFlickConfig,
        candDir: SwipeDirection,
        candPeak: Float,
        candDisp: Float,
        pending: PendingStroke
    ): Boolean {
        val candScore = impulseScore(candPeak, candDisp)
        val (scoreRatio, peakRatio) = if (candDir == SwipeDirection.DOWN) {
            cfg.downOverrideScoreRatio to cfg.downOverridePeakRatio
        } else {
            cfg.overrideScoreRatio to cfg.overridePeakRatio
        }
        return candScore >= pending.score * scoreRatio &&
            candPeak >= pending.event.peakSpeed * peakRatio
    }

    private fun minPeakFor(cfg: IndexFlickConfig, dir: SwipeDirection): Float {
        return if (dir == SwipeDirection.DOWN) cfg.minPeakSpeed * cfg.downPeakMultiplier else cfg.minPeakSpeed
    }

    private fun minDispFor(cfg: IndexFlickConfig, dir: SwipeDirection): Float {
        return if (dir == SwipeDirection.DOWN) cfg.minDisplacement * cfg.downDispMultiplier else cfg.minDisplacement
    }

    private fun maxStrokeMsFor(cfg: IndexFlickConfig, dir: SwipeDirection): Long {
        return if (dir == SwipeDirection.DOWN) cfg.downMaxStrokeMs else cfg.maxStrokeMs
    }

    private fun resolveCompetingPendingStroke(
        cfg: IndexFlickConfig,
        stroke: ActiveStroke,
        timestampMs: Long
    ): SwipeEvent? {
        val pending = pendingStroke ?: return null
        if (stroke.direction != pending.event.direction.opposite()) return null

        val dur = timestampMs - stroke.startTimeMs
        val m = axisMetrics(
            dir = stroke.direction,
            effDy = stroke.netEffDy,
            effDx = stroke.netEffDx,
            relDy = stroke.netRelDy,
            tipDy = stroke.netTipDy
        )
        val tuckedRatio = stroke.tuckedFrames.toFloat() / max(stroke.totalFrames, 1)
        val fingerDominant = m.dirTip > 1e-4f && m.dirRel >= cfg.minFingerDominance * m.dirTip

        val validSoFar = dur in cfg.minStrokeMs..maxStrokeMsFor(cfg, stroke.direction) &&
            m.dirEff >= minDispFor(cfg, stroke.direction) &&
            m.dirRel >= cfg.minRelativeDisp &&
            fingerDominant &&
            stroke.peakSpeed >= minPeakFor(cfg, stroke.direction) &&
            m.dirEff >= cfg.verticalDominance * m.absCross &&
            tuckedRatio >= 0.6f &&
            stroke.indexExtendedFrames >= 1

        if (validSoFar && beatsPending(cfg, stroke.direction, stroke.peakSpeed, m.dirEff, pending)) {
            val candScore = impulseScore(stroke.peakSpeed, m.dirEff)
            val overrideEvent = SwipeEvent(
                direction = stroke.direction,
                timestampMs = timestampMs,
                displacement = m.dirEff,
                peakSpeed = stroke.peakSpeed,
                durationMs = dur
            )
            pendingStroke = null
            onStrokeEmitted(overrideEvent, timestampMs)
            lastRejectReason = ""
            log(
                String.format(
                    Locale.US,
                    "IFLICK OVERRIDE_WINDUP winner=%s score=%.2f vs=%.2f disp=%.2f peak=%.2f dur=%d",
                    overrideEvent.direction.name,
                    candScore,
                    pending.score,
                    m.dirEff,
                    stroke.peakSpeed,
                    dur
                )
            )
            return overrideEvent
        }

        val positiveDisp = max(m.dirEff, 0f)
        if (timestampMs >= pending.confirmAtMs && !beatsPending(cfg, stroke.direction, stroke.peakSpeed, positiveDisp, pending)) {
            val candScore = impulseScore(stroke.peakSpeed, positiveDisp)
            val winner = pending.event.copy(timestampMs = timestampMs)
            val returnDir = stroke.direction
            pendingStroke = null
            onStrokeEmitted(winner, timestampMs)
            ignoringReturnDir = returnDir
            log(
                String.format(
                    Locale.US,
                    "IFLICK CONFIRM_WINNER dir=%s score=%.2f beat=%.2f",
                    winner.direction.name,
                    pending.score,
                    candScore
                )
            )
            return winner
        }

        return null
    }

    private fun acceptCompletedStroke(
        cfg: IndexFlickConfig,
        event: SwipeEvent,
        lastActiveTimeMs: Long,
        finishedByReversal: Boolean,
        timestampMs: Long
    ): SwipeEvent? {
        val candScore = impulseScore(event.peakSpeed, event.displacement)
        val existing = pendingStroke

        if (existing != null && existing.event.direction == event.direction.opposite()) {
            if (beatsPending(cfg, event.direction, event.peakSpeed, event.displacement, existing)) {
                pendingStroke = null
                onStrokeEmitted(event, timestampMs)
                log(
                    String.format(
                        Locale.US,
                        "IFLICK OVERRIDE_WINDUP winner=%s score=%.2f vs=%.2f",
                        event.direction.name,
                        candScore,
                        existing.score
                    )
                )
                return event
            } else {
                val winner = existing.event.copy(timestampMs = timestampMs)
                pendingStroke = null
                onStrokeEmitted(winner, timestampMs)
                ignoringReturnDir = event.direction
                log(
                    String.format(
                        Locale.US,
                        "IFLICK CONFIRM_WINNER dir=%s score=%.2f beat=%.2f",
                        winner.direction.name,
                        existing.score,
                        candScore
                    )
                )
                return winner
            }
        }

        if (event.direction == SwipeDirection.UP && !finishedByReversal) {
            onStrokeEmitted(event, timestampMs)
            return event
        }

        val confirmAt = lastActiveTimeMs + cfg.confirmWindowMs
        return if (finishedByReversal || timestampMs < confirmAt) {
            pendingStroke = PendingStroke(event = event, score = candScore, confirmAtMs = confirmAt)
            activeStroke = null
            log(
                String.format(
                    Locale.US,
                    "IFLICK PENDING dir=%s score=%.2f confirmIn=%dms reversed=%b",
                    event.direction.name,
                    candScore,
                    (confirmAt - timestampMs).coerceAtLeast(0L),
                    finishedByReversal
                )
            )
            null
        } else {
            onStrokeEmitted(event, timestampMs)
            event
        }
    }

    private fun canStartDirection(
        cfg: IndexFlickConfig,
        dir: SwipeDirection,
        timestampMs: Long
    ): Boolean {
        val emitTime = lastEmitTimeMs ?: return true
        val emitDir = lastEmitDir ?: return true
        val elapsed = timestampMs - emitTime
        return if (dir == emitDir) {
            !needsFreshStartAfterEmit && elapsed >= cfg.cooldownMs
        } else {
            elapsed >= cfg.cooldownMs && ignoringReturnDir != dir
        }
    }

    private fun createStroke(
        cfg: IndexFlickConfig,
        prevTimestampMs: Long,
        timestampMs: Long,
        direction: SwipeDirection,
        handScale: Float,
        absPrimaryV: Float,
        prevTucked: Boolean,
        currTucked: Boolean,
        prevIndexExt: Boolean,
        currIndexExt: Boolean,
        useRestAnchor: Boolean
    ): ActiveStroke {
        val anchorFresh = useRestAnchor &&
            restAnchorTimeMs != null &&
            (timestampMs - restAnchorTimeMs!! <= cfg.restAnchorMaxAgeMs)

        val startTipX = if (anchorFresh) restTipX else prevTipX
        val startTipY = if (anchorFresh) restTipY else prevTipY
        val startWristX = if (anchorFresh) restWristX else prevWristX
        val startWristY = if (anchorFresh) restWristY else prevWristY
        val startScale = if (anchorFresh) restHandScale else handScale

        return ActiveStroke(
            startTimeMs = prevTimestampMs,
            direction = direction,
            startTipX = startTipX,
            startTipY = startTipY,
            startWristX = startWristX,
            startWristY = startWristY,
            startHandScale = startScale,
            initialTucked = prevTucked,
            initialIndexExt = prevIndexExt
        ).apply {
            updateStrokeNetDeltas(cfg, this)
            peakSpeed = absPrimaryV
            totalFrames = 2
            tuckedFrames = (if (prevTucked) 1 else 0) + (if (currTucked) 1 else 0)
            indexExtendedFrames = (if (prevIndexExt) 1 else 0) + (if (currIndexExt) 1 else 0)
            snapshotActive(timestampMs)
        }
    }

    private fun evaluateFinishedStroke(
        cfg: IndexFlickConfig,
        stroke: ActiveStroke,
        currentTimestampMs: Long
    ): SwipeEvent? {
        val dur = stroke.lastActiveTimeMs - stroke.startTimeMs
        val m = axisMetrics(
            dir = stroke.direction,
            effDy = stroke.lastActiveNetEffDy,
            effDx = stroke.lastActiveNetEffDx,
            relDy = stroke.lastActiveNetRelDy,
            tipDy = stroke.lastActiveNetTipDy
        )
        val tuckedRatio = stroke.lastActiveTuckedFrames.toFloat() / max(stroke.lastActiveTotalFrames, 1)
        val fingerDominant = m.dirTip > 1e-4f && m.dirRel >= cfg.minFingerDominance * m.dirTip

        val fails = mutableListOf<String>()
        if (dur < cfg.minStrokeMs) fails.add("fast")
        if (dur > maxStrokeMsFor(cfg, stroke.direction)) fails.add("slow")
        if (m.dirEff < minDispFor(cfg, stroke.direction)) fails.add("disp")
        if (m.dirRel < cfg.minRelativeDisp) fails.add("relDisp")
        if (!fingerDominant) fails.add("wrist")
        if (stroke.lastActivePeakSpeed < minPeakFor(cfg, stroke.direction)) fails.add("speed")
        if (m.dirEff < cfg.verticalDominance * m.absCross) fails.add("vertical")
        if (tuckedRatio < 0.6f) fails.add("tuck")
        if (stroke.lastActiveIndexExtendedFrames < 1) fails.add("indexExt")

        val emitTime = lastEmitTimeMs
        if (stroke.direction == SwipeDirection.DOWN &&
            awaitingPostUpReturn &&
            emitTime != null &&
            (stroke.startTimeMs - emitTime) <= cfg.postUpReturnGuardMs
        ) {
            awaitingPostUpReturn = false
            val deliberate = stroke.lastActivePeakSpeed >=
                minPeakFor(cfg, SwipeDirection.DOWN) * cfg.postUpDownDeliberatePeakMultiplier &&
                dur <= cfg.postUpDownDeliberateMaxMs
            if (!deliberate) {
                fails.add("postUpReturn")
            }
        }

        val verdict = if (fails.isEmpty()) "EMIT" else "REJECT"
        val failsStr = if (fails.isEmpty()) "none" else fails.joinToString(",")

        if (abs(m.dirEff) >= 0.10f || fails.isEmpty()) {
            log(
                String.format(
                    Locale.US,
                    "IFLICK STROKE dir=%s disp=%.2f relDisp=%.2f peak=%.2f dur=%d tucked=%.0f%% idxExt=%d verdict=%s fails=[%s]",
                    stroke.direction.name,
                    m.dirEff,
                    m.dirRel,
                    stroke.lastActivePeakSpeed,
                    dur,
                    tuckedRatio * 100f,
                    stroke.lastActiveIndexExtendedFrames,
                    verdict,
                    failsStr
                )
            )
        }

        if (fails.isNotEmpty()) {
            lastRejectReason = failsStr
            return null
        }

        lastRejectReason = ""
        return SwipeEvent(
            direction = stroke.direction,
            timestampMs = currentTimestampMs,
            displacement = m.dirEff,
            peakSpeed = stroke.lastActivePeakSpeed,
            durationMs = dur
        )
    }

    private fun onStrokeEmitted(event: SwipeEvent, timestampMs: Long) {
        activeStroke = null
        lastEmitTimeMs = timestampMs
        lastEmitDir = event.direction
        needsFreshStartAfterEmit = true
        ignoringReturnDir = null
        awaitingPostUpReturn = (event.direction == SwipeDirection.UP)
    }

    private fun evaluatePose(
        cfg: IndexFlickConfig,
        pts2d: List<NormalizedPoint>,
        worldLandmarks: List<Point3D>?
    ): PoseEval {
        if (worldLandmarks != null && worldLandmarks.size >= 21) {
            val w = worldLandmarks[WRIST]
            val curls = FloatArray(4)
            for (f in 0 until 4) {
                val m = worldLandmarks[FINGER_MCPS[f]]
                val p = worldLandmarks[FINGER_PIPS[f]]
                val d = worldLandmarks[FINGER_DIPS[f]]
                val thetaMcp = angleDeg3D(w, m, p)
                val thetaPip = angleDeg3D(m, p, d)
                curls[f] = thetaMcp + thetaPip
            }

            var otherCurledCount = 0
            var curledSum = 0f
            for (f in 1 until 4) {
                if (curls[f] >= cfg.otherCurledMinDeg) {
                    otherCurledCount++
                    curledSum += curls[f]
                }
            }
            val otherTucked = otherCurledCount >= cfg.minOtherCurledCount
            val avgCurledOther = if (otherCurledCount > 0) curledSum / otherCurledCount else 0f
            val indexExtended = (curls[0] <= cfg.indexExtendedMaxDeg) ||
                (otherTucked && otherCurledCount > 0 && curls[0] + 22f <= avgCurledOther)

            return PoseEval(
                otherTucked = otherTucked,
                indexExtended = indexExtended,
                curlsDeg = curls.toList()
            )
        }

        // 2D ratio fallback when worldLandmarks are absent
        val wrist = pts2d[WRIST]
        val ratios = FloatArray(4)
        for (f in 0 until 4) {
            val tipDist = dist2D(pts2d[FINGER_TIPS[f]], wrist)
            val pipDist = max(dist2D(pts2d[FINGER_PIPS[f]], wrist), 1e-4f)
            ratios[f] = tipDist / pipDist
        }

        var otherCurledCount = 0
        var maxOtherRatio = 0f
        for (f in 1 until 4) {
            if (ratios[f] < cfg.otherCurled2dMaxRatio) {
                otherCurledCount++
            }
            if (ratios[f] > maxOtherRatio) {
                maxOtherRatio = ratios[f]
            }
        }
        val otherTucked = otherCurledCount >= cfg.minOtherCurledCount
        val indexExtended = (ratios[0] >= cfg.indexExtended2dMinRatio) ||
            (otherTucked && ratios[0] > maxOtherRatio + 0.12f)

        return PoseEval(
            otherTucked = otherTucked,
            indexExtended = indexExtended,
            curlsDeg = emptyList()
        )
    }

    private fun angleDeg3D(a: Point3D, b: Point3D, c: Point3D): Float {
        val ux = b.x - a.x
        val uy = b.y - a.y
        val uz = b.z - a.z
        val vx = c.x - b.x
        val vy = c.y - b.y
        val vz = c.z - b.z
        val lu = sqrt(ux * ux + uy * uy + uz * uz)
        val lv = sqrt(vx * vx + vy * vy + vz * vz)
        if (lu < 1e-6f || lv < 1e-6f) return 0f
        val dot = ux * vx + uy * vy + uz * vz
        val cosTheta = (dot / (lu * lv)).coerceIn(-1f, 1f)
        return (acos(cosTheta.toDouble()) * (180.0 / Math.PI)).toFloat()
    }

    private fun dist2D(a: NormalizedPoint, b: NormalizedPoint): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        return sqrt(dx * dx + dy * dy)
    }

    private fun triggerHandLossReset() {
        isHandTracked = false
        lastHandTimestampMs = null
        isFirstSample = true
        restAnchorTimeMs = null
        recentTucked.clear()
        currentPoseReady = false
        currentPoseHint = "No hand"
        currentVy = 0f
        currentCurlsDeg = emptyList()
        initialSettled = false
        initialSettleStartMs = null
        lastEmitTimeMs = null
        lastEmitDir = null
        needsFreshStartAfterEmit = false
        ignoringReturnDir = null
        awaitingPostUpReturn = false
        pendingStroke = null
        lastBlockedLogMs = 0L
        activeStroke = null
    }
}
