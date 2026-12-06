package com.delata.nohands.gesture

import com.delata.nohands.settings.UserSettings
import com.delata.nohands.vision.NormalizedPoint
import com.delata.nohands.vision.Point3D
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class IndexFlickDetectorTest {

    private val aspect = 0.75f
    private val frameMs = 33L // ~30 fps

    private data class HandSample(
        val landmarks2d: List<NormalizedPoint>,
        val world3d: List<Point3D>?
    )

    private fun makeHand(
        wristX: Float = 0.375f,
        wristY: Float = 0.72f,
        handScale: Float = 0.22f,
        tipOffsetX: Float = 0f,
        tipOffsetY: Float = 0.90f,
        indexCurlDeg: Float = 15f,
        othersCurlDeg: Float = 145f,
        include3d: Boolean = true
    ): HandSample {
        fun pt2d(ax: Float, ay: Float): NormalizedPoint {
            return NormalizedPoint(ax / aspect, ay)
        }

        val pts2d = MutableList(21) { pt2d(wristX, wristY) }
        pts2d[0] = pt2d(wristX, wristY)
        pts2d[5] = pt2d(wristX - 0.16f * handScale, wristY - 0.85f * handScale)
        pts2d[9] = pt2d(wristX, wristY - handScale)
        pts2d[13] = pt2d(wristX + 0.15f * handScale, wristY - 0.92f * handScale)
        pts2d[17] = pt2d(wristX + 0.30f * handScale, wristY - 0.80f * handScale)

        // Thumb
        pts2d[1] = pt2d(wristX - 0.15f * handScale, wristY - 0.30f * handScale)
        pts2d[2] = pt2d(wristX - 0.25f * handScale, wristY - 0.55f * handScale)
        pts2d[3] = pt2d(wristX - 0.28f * handScale, wristY - 0.75f * handScale)
        pts2d[4] = pt2d(wristX - 0.22f * handScale, wristY - 0.85f * handScale)

        // Index finger (5..8)
        val tipAx = wristX + tipOffsetX * handScale
        val tipAy = wristY - tipOffsetY * handScale
        val pipScale = if (indexCurlDeg > 90f) 1.10f else 0.62f
        val dipScale = if (indexCurlDeg > 90f) 1.05f else 0.82f
        pts2d[6] = pt2d(wristX + tipOffsetX * handScale * pipScale, wristY - tipOffsetY * handScale * pipScale)
        pts2d[7] = pt2d(wristX + tipOffsetX * handScale * dipScale, wristY - tipOffsetY * handScale * dipScale)
        pts2d[8] = pt2d(tipAx, tipAy)

        // Middle (9..12), Ring (13..16), Pinky (17..20)
        val otherMcpX = floatArrayOf(0f, 0.15f, 0.30f)
        val otherMcpIndices = intArrayOf(9, 13, 17)
        val otherCurled = othersCurlDeg >= 60f
        for (i in 0 until 3) {
            val base = otherMcpIndices[i]
            val mx = wristX + otherMcpX[i] * handScale
            if (otherCurled) {
                pts2d[base + 1] = pt2d(mx, wristY - 0.85f * handScale)
                pts2d[base + 2] = pt2d(mx, wristY - 0.65f * handScale)
                pts2d[base + 3] = pt2d(mx, wristY - 0.50f * handScale)
            } else {
                pts2d[base + 1] = pt2d(mx, wristY - 1.15f * handScale)
                pts2d[base + 2] = pt2d(mx, wristY - 1.40f * handScale)
                pts2d[base + 3] = pt2d(mx, wristY - 1.60f * handScale)
            }
        }

        val world3d = if (!include3d) {
            null
        } else {
            val w3 = MutableList(21) { Point3D(0f, 0f, 0f) }
            val mcpXOffsets = floatArrayOf(-0.02f, 0f, 0.02f, 0.04f)
            val mcpIndices = intArrayOf(5, 9, 13, 17)
            for (f in 0 until 4) {
                val curl = if (f == 0) indexCurlDeg else othersCurlDeg
                val theta1 = Math.toRadians((curl * 0.45f).toDouble())
                val theta2 = Math.toRadians(curl.toDouble())

                val mx = mcpXOffsets[f]
                val my = -0.09f
                val mcp = Point3D(mx, my, 0f)

                // Direction from wrist (0,0,0) to mcp is (mx, my, 0). Use local pure-Y rotation for exact curl.
                val wristAlignedMcp = Point3D(0f, -0.09f, 0f)
                w3[mcpIndices[f]] = if (f == 0) wristAlignedMcp else mcp

                val baseX = w3[mcpIndices[f]].x
                val pip = Point3D(
                    baseX,
                    my - 0.035f * cos(theta1).toFloat(),
                    0.035f * sin(theta1).toFloat()
                )
                val dip = Point3D(
                    baseX,
                    pip.y - 0.025f * cos(theta2).toFloat(),
                    pip.z + 0.025f * sin(theta2).toFloat()
                )
                val tip = Point3D(
                    baseX,
                    dip.y - 0.020f * cos(theta2).toFloat(),
                    dip.z + 0.020f * sin(theta2).toFloat()
                )
                w3[mcpIndices[f] + 1] = pip
                w3[mcpIndices[f] + 2] = dip
                w3[mcpIndices[f] + 3] = tip
            }
            w3
        }

        return HandSample(pts2d, world3d)
    }

    private fun runSequence(
        detector: IndexFlickDetector,
        startT: Long,
        frames: Int,
        stepMs: Long = frameMs,
        builder: (i: Int) -> HandSample?
    ): Pair<Long, List<SwipeEvent>> {
        val events = mutableListOf<SwipeEvent>()
        var t = startT
        for (i in 0 until frames) {
            val sample = builder(i)
            val ev = detector.onFrame(t, sample?.landmarks2d, sample?.world3d, aspect)
            if (ev != null) events.add(ev)
            t += stepMs
        }
        return t to events
    }

    @Test
    fun crispIndexFlickUpEmitsUp() {
        val detector = IndexFlickDetector()
        var t = 0L

        // Settle 180ms
        val (t1, settleEvents) = runSequence(detector, t, 6) {
            makeHand(tipOffsetY = 0.70f, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        assertTrue(settleEvents.isEmpty())
        t = t1

        // Crisp flick UP over 6 frames (~198ms), total travel +1.15 hand-units (peak ~5.81), then hold 10 frames
        val (t2, eFlick) = runSequence(detector, t, 6) { i ->
            val frac = (i + 1) / 6f
            makeHand(tipOffsetY = 0.70f + 1.15f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        val (_, eHold) = runSequence(detector, t2, 10) {
            makeHand(tipOffsetY = 1.85f, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        val flickEvents = eFlick + eHold
        assertEquals(1, flickEvents.size)
        assertEquals(SwipeDirection.UP, flickEvents[0].direction)
    }

    @Test
    fun crispIndexFlickDownEmitsDown() {
        val detector = IndexFlickDetector()
        var t = 0L

        // Settle with index extended at top
        val (t1, settleEvents) = runSequence(detector, t, 6) {
            makeHand(tipOffsetY = 1.80f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        assertTrue(settleEvents.isEmpty())
        t = t1

        // Crisp flick DOWN (index curls down, -1.35 over 6 frames = ~6.82 peak) then hold 10 frames
        val (t2, eFlick) = runSequence(detector, t, 6) { i ->
            val frac = (i + 1) / 6f
            makeHand(
                tipOffsetY = 1.80f - 1.35f * frac,
                indexCurlDeg = 15f + 95f * frac,
                othersCurlDeg = 145f
            )
        }
        val (_, eHold) = runSequence(detector, t2, 10) {
            makeHand(tipOffsetY = 0.45f, indexCurlDeg = 110f, othersCurlDeg = 145f)
        }
        val flickEvents = eFlick + eHold
        assertEquals(1, flickEvents.size)
        assertEquals(SwipeDirection.DOWN, flickEvents[0].direction)
    }

    @Test
    fun upFlickFollowedByImmediateReturnDownEmitsOnlyUp() {
        val detector = IndexFlickDetector()
        var t = 0L

        val (t1, _) = runSequence(detector, t, 6) {
            makeHand(tipOffsetY = 0.70f, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        t = t1

        // Flick UP (+1.15 over 6 frames), then hold 10 frames before immediate return
        val (t2, eUp1) = runSequence(detector, t, 6) { i ->
            val frac = (i + 1) / 6f
            makeHand(tipOffsetY = 0.70f + 1.15f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        val (t3, eUp2) = runSequence(detector, t2, 10) {
            makeHand(tipOffsetY = 1.85f, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        val upEvents = eUp1 + eUp2
        t = t3

        // Immediate fast return DOWN within cooldown
        val (_, returnEvents) = runSequence(detector, t, 7) { i ->
            val frac = (i + 1) / 7f
            makeHand(tipOffsetY = 1.85f - 1.15f * frac, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }

        assertEquals(1, upEvents.size)
        assertEquals(SwipeDirection.UP, upEvents[0].direction)
        assertTrue("Return stroke must be suppressed", returnEvents.isEmpty())
    }

    @Test
    fun downFlickFollowedByImmediateReturnUpEmitsOnlyDown() {
        val detector = IndexFlickDetector()
        var t = 0L

        val (t1, _) = runSequence(detector, t, 6) {
            makeHand(tipOffsetY = 1.80f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        t = t1

        // Flick DOWN (-1.35 over 6 frames), then hold 10 frames so DOWN confirms
        val (t2, eDown1) = runSequence(detector, t, 6) { i ->
            val frac = (i + 1) / 6f
            makeHand(
                tipOffsetY = 1.80f - 1.35f * frac,
                indexCurlDeg = 15f + 90f * frac,
                othersCurlDeg = 145f
            )
        }
        val (t3, eDown2) = runSequence(detector, t2, 10) {
            makeHand(tipOffsetY = 0.45f, indexCurlDeg = 105f, othersCurlDeg = 145f)
        }
        val downEvents = eDown1 + eDown2
        t = t3

        // Immediate return UP within cooldown
        val (_, returnEvents) = runSequence(detector, t, 7) { i ->
            val frac = (i + 1) / 7f
            makeHand(
                tipOffsetY = 0.45f + 1.35f * frac,
                indexCurlDeg = 90f - 75f * frac,
                othersCurlDeg = 145f
            )
        }

        assertEquals(1, downEvents.size)
        assertEquals(SwipeDirection.DOWN, downEvents[0].direction)
        assertTrue("Return stroke UP must be suppressed", returnEvents.isEmpty())
    }

    @Test
    fun downFlickFollowedBySlowReturnUpEmitsOnlyDown() {
        val detector = IndexFlickDetector()
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 6) {
            makeHand(tipOffsetY = 1.80f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        val (t2, e2) = runSequence(detector, t, 6) { i ->
            val frac = (i + 1) / 6f
            makeHand(
                tipOffsetY = 1.80f - 1.35f * frac,
                indexCurlDeg = 15f + 90f * frac,
                othersCurlDeg = 145f
            )
        }
        allEvents.addAll(e2); t = t2

        val (t3, e3) = runSequence(detector, t, 10) {
            makeHand(tipOffsetY = 0.45f, indexCurlDeg = 105f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e3); t = t3

        // Slow return UP over 900ms (below strokeStartSpeed)
        val (_, e4) = runSequence(detector, t, 28) { i ->
            val frac = (i + 1) / 28f
            makeHand(
                tipOffsetY = 0.45f + 1.35f * frac,
                indexCurlDeg = 105f - 90f * frac,
                othersCurlDeg = 145f
            )
        }
        allEvents.addAll(e4)

        assertEquals(listOf(SwipeDirection.DOWN), allEvents.map { it.direction })
    }

    @Test
    fun rapidConsecutiveUpFlicksEmitTwiceWithoutFalseDown() {
        val detector = IndexFlickDetector()
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 6) {
            makeHand(tipOffsetY = 0.70f, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // First UP flick
        val (t2, e2) = runSequence(detector, t, 6) { i ->
            val frac = (i + 1) / 6f
            makeHand(tipOffsetY = 0.70f + 1.15f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e2); t = t2

        // Return down slowly over ~500ms
        val (t3, e3) = runSequence(detector, t, 15) { i ->
            val frac = (i + 1) / 15f
            makeHand(tipOffsetY = 1.85f - 1.15f * frac, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e3); t = t3

        // Brief pause (~165ms, past cooldownMs)
        val (t4, e4) = runSequence(detector, t, 5) {
            makeHand(tipOffsetY = 0.70f, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e4); t = t4

        // Second UP flick + hold 10 frames
        val (t5, e5) = runSequence(detector, t, 6) { i ->
            val frac = (i + 1) / 6f
            makeHand(tipOffsetY = 0.70f + 1.15f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e5)
        val (_, e6) = runSequence(detector, t5, 10) {
            makeHand(tipOffsetY = 1.85f, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e6)

        assertEquals(2, allEvents.size)
        assertEquals(SwipeDirection.UP, allEvents[0].direction)
        assertEquals(SwipeDirection.UP, allEvents[1].direction)
    }

    @Test
    fun intentionalReversalAfterLockoutAndSettleEmitsUpThenDown() {
        val detector = IndexFlickDetector()
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 6) {
            makeHand(tipOffsetY = 0.70f, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // UP flick
        val (t2, e2) = runSequence(detector, t, 6) { i ->
            val frac = (i + 1) / 6f
            makeHand(tipOffsetY = 0.70f + 1.15f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e2); t = t2

        // Hold still at top for 50 frames (~1650ms, well past postUpReturnGuardMs 1500ms)
        val (t3, e3) = runSequence(detector, t, 50) {
            makeHand(tipOffsetY = 1.85f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e3); t = t3

        // Crisp DOWN flick (-1.35 over 6 frames) + hold 10 frames
        val (t4, e4) = runSequence(detector, t, 6) { i ->
            val frac = (i + 1) / 6f
            makeHand(
                tipOffsetY = 1.85f - 1.35f * frac,
                indexCurlDeg = 15f + 90f * frac,
                othersCurlDeg = 145f
            )
        }
        allEvents.addAll(e4)
        val (_, e5) = runSequence(detector, t4, 10) {
            makeHand(tipOffsetY = 0.50f, indexCurlDeg = 105f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e5)

        assertEquals(2, allEvents.size)
        assertEquals(SwipeDirection.UP, allEvents[0].direction)
        assertEquals(SwipeDirection.DOWN, allEvents[1].direction)
    }

    @Test
    fun openPalmWaveUpAndDownEmitsNothing() {
        val detector = IndexFlickDetector()
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 6) {
            makeHand(tipOffsetY = 0.90f, indexCurlDeg = 10f, othersCurlDeg = 15f)
        }
        allEvents.addAll(e1); t = t1

        val (t2, e2) = runSequence(detector, t, 6) { i ->
            val frac = (i + 1) / 6f
            makeHand(tipOffsetY = 0.90f + 0.80f * frac, indexCurlDeg = 10f, othersCurlDeg = 15f)
        }
        allEvents.addAll(e2); t = t2

        val (_, e3) = runSequence(detector, t, 6) { i ->
            val frac = (i + 1) / 6f
            makeHand(tipOffsetY = 1.70f - 0.80f * frac, indexCurlDeg = 10f, othersCurlDeg = 15f)
        }
        allEvents.addAll(e3)

        assertTrue("Open palm waves must not trigger", allEvents.isEmpty())
    }

    @Test
    fun closedFistBobbingEmitsNothing() {
        val detector = IndexFlickDetector()
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 6) {
            makeHand(tipOffsetY = 0.60f, indexCurlDeg = 150f, othersCurlDeg = 150f)
        }
        allEvents.addAll(e1); t = t1

        val (_, e2) = runSequence(detector, t, 7) { i ->
            val frac = (i + 1) / 7f
            makeHand(
                wristY = 0.72f - 0.16f * frac,
                tipOffsetY = 0.60f,
                indexCurlDeg = 150f,
                othersCurlDeg = 150f
            )
        }
        allEvents.addAll(e2)

        assertTrue("Closed fist bobbing must not trigger", allEvents.isEmpty())
    }

    @Test
    fun rigidWholeArmLiftWithZeroFingerMotionEmitsNothing() {
        val detector = IndexFlickDetector()
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 6) {
            makeHand(wristY = 0.80f, tipOffsetY = 0.90f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // Entire arm lifts rigidly upward: wrist moves up, tipOffsetY stays constant (dRelY == 0)
        val (_, e2) = runSequence(detector, t, 7) { i ->
            val frac = (i + 1) / 7f
            makeHand(
                wristY = 0.80f - 0.25f * frac,
                tipOffsetY = 0.90f,
                indexCurlDeg = 15f,
                othersCurlDeg = 145f
            )
        }
        allEvents.addAll(e2)

        assertTrue("Rigid whole-arm lift must be rejected by minRelativeDisp", allEvents.isEmpty())
    }

    @Test
    fun slowVerticalDriftEmitsNothing() {
        val detector = IndexFlickDetector()
        var t = 0L

        val (t1, _) = runSequence(detector, t, 6) {
            makeHand(tipOffsetY = 0.70f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        t = t1

        // Very slow drift over 1.2s (36 frames)
        val (_, events) = runSequence(detector, t, 36) { i ->
            val frac = (i + 1) / 36f
            makeHand(tipOffsetY = 0.70f + 0.75f * frac, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        assertTrue("Slow drift must not emit", events.isEmpty())
    }

    @Test
    fun sidewaysHorizontalIndexWaveEmitsNothing() {
        val detector = IndexFlickDetector()
        var t = 0L

        val (t1, _) = runSequence(detector, t, 6) {
            makeHand(tipOffsetX = -0.35f, tipOffsetY = 0.95f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        t = t1

        val (t2, eRight) = runSequence(detector, t, 7) { i ->
            val frac = (i + 1) / 7f
            makeHand(
                tipOffsetX = -0.35f + 0.90f * frac,
                tipOffsetY = 0.95f + 0.12f * frac,
                indexCurlDeg = 15f,
                othersCurlDeg = 145f
            )
        }
        val (_, eHold) = runSequence(detector, t2, 10) {
            makeHand(tipOffsetX = 0.55f, tipOffsetY = 1.07f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        assertTrue("Sideways horizontal motion must not emit vertical swipe", (eRight + eHold).isEmpty())
    }

    @Test
    fun handLossGraceBridgesShortDropoutAndResetsLongDropout() {
        val detector = IndexFlickDetector()
        var t = 0L

        // Settle
        val (t1, _) = runSequence(detector, t, 6) {
            makeHand(tipOffsetY = 0.70f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        t = t1

        // Start UP flick (2 frames)
        val (t2, _) = runSequence(detector, t, 2) { i ->
            makeHand(tipOffsetY = 0.70f + 0.15f * (i + 1), indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        t = t2

        // Brief 100ms dropout (< 400ms grace)
        val (t3, _) = runSequence(detector, t, 3) { null }
        t = t3

        // Resume and finish flick + hold 10 frames
        val (t4, eBridge1) = runSequence(detector, t, 5) { i ->
            makeHand(tipOffsetY = 1.00f + 0.15f * (i + 1), indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        val (t4b, eBridge2) = runSequence(detector, t4, 10) {
            makeHand(tipOffsetY = 1.75f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        val bridgedEvents = eBridge1 + eBridge2
        assertEquals("Short dropout should bridge and emit UP", 1, bridgedEvents.size)
        assertEquals(SwipeDirection.UP, bridgedEvents[0].direction)
        t = t4b

        // Long dropout (> 400ms) resets state back to SETTLING
        val (t5, _) = runSequence(detector, t, 15) { null }
        t = t5

        // Immediate fast motion right on re-acquire should be gated by initialSettleMs
        val (_, postResetEvents) = runSequence(detector, t, 3) { i ->
            makeHand(tipOffsetY = 0.70f + 0.25f * i, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        assertTrue("After long loss, initial settle should prevent instant trigger", postResetEvents.isEmpty())
    }

    @Test
    fun highSensitivityCatchesGentlerFlickThatStrictRejects() {
        val gentleConfigStrict = UserSettings(sensitivity = 0.0f).toFlickConfig()
        val gentleConfigSensitive = UserSettings(sensitivity = 1.0f).toFlickConfig()

        val strictDetector = IndexFlickDetector(gentleConfigStrict)
        val sensitiveDetector = IndexFlickDetector(gentleConfigSensitive)

        fun feedGentleFlick(det: IndexFlickDetector): List<SwipeEvent> {
            val out = mutableListOf<SwipeEvent>()
            var t = 0L
            val (t1, e1) = runSequence(det, t, 6) {
                makeHand(tipOffsetY = 0.80f, indexCurlDeg = 18f, othersCurlDeg = 145f)
            }
            out.addAll(e1); t = t1

            // Gentle flick: +0.72 hand-units over ~198ms (vy ~ 3.64, between Sensitive 3.00 and Strict 6.50)
            val (t2, e2) = runSequence(det, t, 6) { i ->
                val frac = (i + 1) / 6f
                makeHand(tipOffsetY = 0.80f + 0.72f * frac, indexCurlDeg = 18f, othersCurlDeg = 145f)
            }
            out.addAll(e2)
            val (_, e3) = runSequence(det, t2, 10) {
                makeHand(tipOffsetY = 1.52f, indexCurlDeg = 18f, othersCurlDeg = 145f)
            }
            out.addAll(e3)
            return out
        }

        val strictEvents = feedGentleFlick(strictDetector)
        val sensitiveEvents = feedGentleFlick(sensitiveDetector)

        assertTrue("Strict should reject gentle small flick", strictEvents.isEmpty())
        assertEquals("Sensitive should catch gentle small flick", 1, sensitiveEvents.size)
        assertEquals(SwipeDirection.UP, sensitiveEvents[0].direction)
    }

    @Test
    fun twoDFallbackDetectsUpAndDownWhenWorldLandmarksAbsent() {
        val detector = IndexFlickDetector()
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, _) = runSequence(detector, t, 6) {
            makeHand(tipOffsetY = 0.70f, indexCurlDeg = 15f, othersCurlDeg = 145f, include3d = false)
        }
        t = t1

        val (t2, eUp) = runSequence(detector, t, 6) { i ->
            val frac = (i + 1) / 6f
            makeHand(
                tipOffsetY = 0.70f + 1.15f * frac,
                indexCurlDeg = 15f,
                othersCurlDeg = 145f,
                include3d = false
            )
        }
        allEvents.addAll(eUp); t = t2

        // Hold past postUpReturnGuardMs (1500ms)
        val (t3, eUpHold) = runSequence(detector, t, 50) {
            makeHand(tipOffsetY = 1.85f, indexCurlDeg = 15f, othersCurlDeg = 145f, include3d = false)
        }
        allEvents.addAll(eUpHold); t = t3

        val (t4, eDown) = runSequence(detector, t, 6) { i ->
            val frac = (i + 1) / 6f
            makeHand(
                tipOffsetY = 1.85f - 1.35f * frac,
                indexCurlDeg = 15f + 85f * frac,
                othersCurlDeg = 145f,
                include3d = false
            )
        }
        allEvents.addAll(eDown)
        val (_, eDownHold) = runSequence(detector, t4, 10) {
            makeHand(
                tipOffsetY = 0.50f,
                indexCurlDeg = 100f,
                othersCurlDeg = 145f,
                include3d = false
            )
        }
        allEvents.addAll(eDownHold)

        assertEquals(2, allEvents.size)
        assertEquals(SwipeDirection.UP, allEvents[0].direction)
        assertEquals(SwipeDirection.DOWN, allEvents[1].direction)
    }

    @Test
    fun initialRaiseIntoFrameDuringSettleWindowDoesNotTrigger() {
        val detector = IndexFlickDetector()
        val (_, events) = runSequence(detector, 0L, 4) { i ->
            makeHand(tipOffsetY = 0.50f + 0.30f * i, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        assertTrue("Moving immediately upon entering frame must not emit", events.isEmpty())
    }

    @Test
    fun windUpDipDownFollowedByCrispUpFlickAt15FpsEmitsUpNotDown() {
        val detector = IndexFlickDetector()
        val dt = 65L
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        // Settle with index extended at top (~195ms)
        val (t1, e1) = runSequence(detector, t, 4, stepMs = dt) {
            makeHand(tipOffsetY = 1.35f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // Gentle wind-up dip DOWN (-0.50 over 4 frames)
        val (t2, e2) = runSequence(detector, t, 4, stepMs = dt) { i ->
            val frac = (i + 1) / 4f
            makeHand(tipOffsetY = 1.35f - 0.50f * frac, indexCurlDeg = 25f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e2); t = t2

        // Immediate crisp UP flick (+1.00 over 3 frames)
        val (t3, e3) = runSequence(detector, t, 3, stepMs = dt) { i ->
            val frac = (i + 1) / 3f
            makeHand(tipOffsetY = 0.85f + 1.00f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e3); t = t3

        // Hold 6 frames
        val (_, e4) = runSequence(detector, t, 6, stepMs = dt) {
            makeHand(tipOffsetY = 1.85f, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e4)

        assertEquals(listOf(SwipeDirection.UP), allEvents.map { it.direction })
    }

    @Test
    fun repeatedWindUpUpFlicksAt15FpsDoNotLockIntoDownLoop() {
        val detector = IndexFlickDetector()
        val dt = 65L
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t0, e0) = runSequence(detector, t, 4, stepMs = dt) {
            makeHand(tipOffsetY = 1.35f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e0); t = t0

        repeat(3) {
            // Gentle wind-up dip down (-0.50 over 4 frames)
            val (tDip, eDip) = runSequence(detector, t, 4, stepMs = dt) { i ->
                val frac = (i + 1) / 4f
                makeHand(tipOffsetY = 1.35f - 0.50f * frac, indexCurlDeg = 25f, othersCurlDeg = 145f)
            }
            allEvents.addAll(eDip); t = tDip

            // Crisp UP flick (+1.00 over 3 frames)
            val (tUp, eUp) = runSequence(detector, t, 3, stepMs = dt) { i ->
                val frac = (i + 1) / 3f
                makeHand(tipOffsetY = 0.85f + 1.00f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
            }
            allEvents.addAll(eUp); t = tUp

            // Pause ~585ms (total ~1040ms per cycle)
            val (tHold, eHold) = runSequence(detector, t, 9, stepMs = dt) {
                makeHand(tipOffsetY = 1.35f, indexCurlDeg = 15f, othersCurlDeg = 145f)
            }
            allEvents.addAll(eHold); t = tHold
        }

        assertEquals(
            listOf(SwipeDirection.UP, SwipeDirection.UP, SwipeDirection.UP),
            allEvents.map { it.direction }
        )
    }

    @Test
    fun downEmitFollowedByTremorDoesNotLockOutOppositeUp() {
        val detector = IndexFlickDetector()
        val dt = 65L
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 4, stepMs = dt) {
            makeHand(tipOffsetY = 1.70f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // Clean DOWN flick (-1.30 over 3 frames = 195ms, speed ~6.67) + hold (390ms)
        val (t2, e2) = runSequence(detector, t, 3, stepMs = dt) { i ->
            val frac = (i + 1) / 3f
            makeHand(
                tipOffsetY = 1.70f - 1.30f * frac,
                indexCurlDeg = 15f + 90f * frac,
                othersCurlDeg = 145f
            )
        }
        allEvents.addAll(e2); t = t2

        val (t3, e3) = runSequence(detector, t, 6, stepMs = dt) {
            makeHand(tipOffsetY = 0.40f, indexCurlDeg = 95f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e3); t = t3

        // Wait 715ms with realistic +/-0.055 tremor
        val (t4, e4) = runSequence(detector, t, 11, stepMs = dt) { i ->
            val jitter = if (i % 2 == 0) 0.055f else -0.055f
            makeHand(tipOffsetY = 0.40f + jitter, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e4); t = t4

        // Crisp UP flick (+1.30 over 4 frames, speed ~5.00) + hold 7 frames
        val (t5, e5) = runSequence(detector, t, 4, stepMs = dt) { i ->
            val frac = (i + 1) / 4f
            makeHand(tipOffsetY = 0.40f + 1.30f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e5)
        val (_, e6) = runSequence(detector, t5, 7, stepMs = dt) {
            makeHand(tipOffsetY = 1.70f, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e6)

        assertEquals(
            listOf(SwipeDirection.DOWN, SwipeDirection.UP),
            allEvents.map { it.direction }
        )
    }

    @Test
    fun strongDownFlickFollowedByWeakerUpReturnAt15FpsEmitsDownNotUp() {
        val detector = IndexFlickDetector()
        val dt = 65L
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 4, stepMs = dt) {
            makeHand(tipOffsetY = 1.60f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // Crisp DOWN flick (-1.40 over 3 frames = ~195ms, high peak)
        val (t2, e2) = runSequence(detector, t, 3, stepMs = dt) { i ->
            val frac = (i + 1) / 3f
            makeHand(
                tipOffsetY = 1.60f - 1.40f * frac,
                indexCurlDeg = 15f + 90f * frac,
                othersCurlDeg = 145f
            )
        }
        allEvents.addAll(e2); t = t2

        // Immediate weaker UP return (+0.65 over 3 frames = ~195ms, still much smaller than DOWN -1.40)
        val (t3, e3) = runSequence(detector, t, 3, stepMs = dt) { i ->
            val frac = (i + 1) / 3f
            makeHand(
                tipOffsetY = 0.20f + 0.65f * frac,
                indexCurlDeg = 105f - 75f * frac,
                othersCurlDeg = 145f
            )
        }
        allEvents.addAll(e3); t = t3

        val (_, e4) = runSequence(detector, t, 4, stepMs = dt) {
            makeHand(tipOffsetY = 0.85f, indexCurlDeg = 30f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e4)

        assertEquals(listOf(SwipeDirection.DOWN), allEvents.map { it.direction })
    }

    @Test
    fun gentleUpWindUpFollowedByStrongerDownFlickAt15FpsEmitsDownNotUp() {
        val detector = IndexFlickDetector()
        val dt = 65L
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 4, stepMs = dt) {
            makeHand(tipOffsetY = 1.00f, indexCurlDeg = 25f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // Soft UP wind-up (+0.45 over 4 frames)
        val (t2, e2) = runSequence(detector, t, 4, stepMs = dt) { i ->
            val frac = (i + 1) / 4f
            makeHand(tipOffsetY = 1.00f + 0.45f * frac, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e2); t = t2

        // Strong DOWN flick (-1.40 over 3 frames = ~195ms, speed ~7.18 > 6.08)
        val (t3, e3) = runSequence(detector, t, 3, stepMs = dt) { i ->
            val frac = (i + 1) / 3f
            makeHand(
                tipOffsetY = 1.45f - 1.40f * frac,
                indexCurlDeg = 15f + 90f * frac,
                othersCurlDeg = 145f
            )
        }
        allEvents.addAll(e3); t = t3

        val (_, e4) = runSequence(detector, t, 7, stepMs = dt) {
            makeHand(tipOffsetY = 0.05f, indexCurlDeg = 105f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e4)

        assertEquals(listOf(SwipeDirection.DOWN), allEvents.map { it.direction })
    }

    @Test
    fun strongUpFlickFollowedByWeakerDownReturnAt15FpsEmitsUpNotDown() {
        val detector = IndexFlickDetector()
        val dt = 65L
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 4, stepMs = dt) {
            makeHand(tipOffsetY = 0.55f, indexCurlDeg = 25f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // Crisp UP flick (+1.10 over 3 frames)
        val (t2, e2) = runSequence(detector, t, 3, stepMs = dt) { i ->
            val frac = (i + 1) / 3f
            makeHand(tipOffsetY = 0.55f + 1.10f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e2); t = t2

        // Weaker DOWN return (-0.55 over 4 frames)
        val (t3, e3) = runSequence(detector, t, 4, stepMs = dt) { i ->
            val frac = (i + 1) / 4f
            makeHand(tipOffsetY = 1.65f - 0.55f * frac, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e3); t = t3

        val (_, e4) = runSequence(detector, t, 4, stepMs = dt) {
            makeHand(tipOffsetY = 1.10f, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e4)

        assertEquals(listOf(SwipeDirection.UP), allEvents.map { it.direction })
    }

    @Test
    fun backToBackPrevThenNextAt500msDoesNotDoubleFirePrev() {
        val detector = IndexFlickDetector()
        val dt = 65L
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 4, stepMs = dt) {
            makeHand(tipOffsetY = 1.70f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // Crisp DOWN flick (-1.30 over 3 frames, speed ~6.67) + hold 5 frames so DOWN confirms
        val (t2, e2) = runSequence(detector, t, 3, stepMs = dt) { i ->
            val frac = (i + 1) / 3f
            makeHand(
                tipOffsetY = 1.70f - 1.30f * frac,
                indexCurlDeg = 15f + 90f * frac,
                othersCurlDeg = 145f
            )
        }
        allEvents.addAll(e2); t = t2

        val (t3, e3) = runSequence(detector, t, 6, stepMs = dt) {
            makeHand(tipOffsetY = 0.40f, indexCurlDeg = 105f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e3); t = t3

        // Brief pause (6 frames = 390ms, so next flick starts past cooldownMs)
        val (t4, e4) = runSequence(detector, t, 6, stepMs = dt) {
            makeHand(tipOffsetY = 0.40f, indexCurlDeg = 30f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e4); t = t4

        // Crisp UP flick (+1.30 over 3 frames, speed ~6.67) + hold 6 frames
        val (t5, e5) = runSequence(detector, t, 3, stepMs = dt) { i ->
            val frac = (i + 1) / 3f
            makeHand(tipOffsetY = 0.40f + 1.30f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e5); t = t5

        val (_, e6) = runSequence(detector, t, 6, stepMs = dt) {
            makeHand(tipOffsetY = 1.70f, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e6)

        assertEquals(
            listOf(SwipeDirection.DOWN, SwipeDirection.UP),
            allEvents.map { it.direction }
        )
    }

    @Test
    fun anchorNetDeltaCapturesRampUpFromRestingPosition() {
        val detector = IndexFlickDetector()
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 6) {
            makeHand(tipOffsetY = 0.75f, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // 1 gentle pre-flick frame (+0.05, vy ~ 1.52 < strokeStartSpeed 1.80)
        val (t2, e2) = runSequence(detector, t, 1) {
            makeHand(tipOffsetY = 0.80f, indexCurlDeg = 18f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e2); t = t2

        // Snap UP (+0.65 over 3 frames, vy ~ 6.57) -> net displacement from 0.75 is +0.70
        val (t3, e3) = runSequence(detector, t, 3) { i ->
            val frac = (i + 1) / 3f
            makeHand(tipOffsetY = 0.80f + 0.65f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e3); t = t3

        val (_, e4) = runSequence(detector, t, 10) {
            makeHand(tipOffsetY = 1.45f, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e4)

        assertEquals(listOf(SwipeDirection.UP), allEvents.map { it.direction })
    }

    @Test
    fun smoothFingerResetAtModerateSpeedDoesNotTrigger() {
        val detector = IndexFlickDetector()
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 6) {
            makeHand(tipOffsetY = 0.65f, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // Smooth reset UP (+0.65 over 10 frames = 330ms, vy ~ 1.97 < minPeakSpeed 3.20)
        val (t2, e2) = runSequence(detector, t, 10) { i ->
            val frac = (i + 1) / 10f
            makeHand(tipOffsetY = 0.65f + 0.65f * frac, indexCurlDeg = 18f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e2); t = t2

        val (_, e3) = runSequence(detector, t, 10) {
            makeHand(tipOffsetY = 1.30f, indexCurlDeg = 18f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e3)

        assertTrue("Moderate-speed finger reset must not emit", allEvents.isEmpty())
    }

    @Test
    fun wholeHandRepositionWithSlightFingerWobbleDoesNotTrigger() {
        val detector = IndexFlickDetector()
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 6) {
            makeHand(wristY = 0.60f, tipOffsetY = 1.10f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // Whole hand drops down quickly (wrist moves +0.18 in screen coords = ~0.82 hand-units)
        // while finger only bends -0.25 relative to wrist (finger share ~23% < 60%)
        val (t2, e2) = runSequence(detector, t, 6) { i ->
            val frac = (i + 1) / 6f
            makeHand(
                wristY = 0.60f + 0.18f * frac,
                tipOffsetY = 1.10f - 0.25f * frac,
                indexCurlDeg = 15f + 30f * frac,
                othersCurlDeg = 145f
            )
        }
        allEvents.addAll(e2); t = t2

        val (_, e3) = runSequence(detector, t, 10) {
            makeHand(wristY = 0.78f, tipOffsetY = 0.85f, indexCurlDeg = 45f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e3)

        assertTrue("Whole-hand reposition must be rejected by finger-dominance gate", allEvents.isEmpty())
    }

    @Test
    fun resetHandBetweenOppositeFlicksDoesNotFalseTrigger() {
        val detector = IndexFlickDetector()
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 6) {
            makeHand(tipOffsetY = 1.80f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // Crisp DOWN flick (-1.35 over 6 frames)
        val (t2, e2) = runSequence(detector, t, 6) { i ->
            val frac = (i + 1) / 6f
            makeHand(
                tipOffsetY = 1.80f - 1.35f * frac,
                indexCurlDeg = 15f + 90f * frac,
                othersCurlDeg = 145f
            )
        }
        allEvents.addAll(e2); t = t2

        val (t3, e3) = runSequence(detector, t, 10) {
            makeHand(tipOffsetY = 0.45f, indexCurlDeg = 105f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e3); t = t3

        // Moderate reset UP (+1.30 over 15 frames ~495ms, vy ~ 2.63 < minPeakSpeed 4.50) to re-prepare
        val (t4, e4) = runSequence(detector, t, 15) { i ->
            val frac = (i + 1) / 15f
            makeHand(
                tipOffsetY = 0.45f + 1.30f * frac,
                indexCurlDeg = 105f - 90f * frac,
                othersCurlDeg = 145f
            )
        }
        allEvents.addAll(e4); t = t4

        val (t5, e5) = runSequence(detector, t, 10) {
            makeHand(tipOffsetY = 1.75f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e5); t = t5

        // Second crisp DOWN flick (-1.35 over 6 frames)
        val (t6, e6) = runSequence(detector, t, 6) { i ->
            val frac = (i + 1) / 6f
            makeHand(
                tipOffsetY = 1.75f - 1.35f * frac,
                indexCurlDeg = 15f + 90f * frac,
                othersCurlDeg = 145f
            )
        }
        allEvents.addAll(e6); t = t6

        val (_, e7) = runSequence(detector, t, 10) {
            makeHand(tipOffsetY = 0.40f, indexCurlDeg = 105f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e7)

        assertEquals(
            listOf(SwipeDirection.DOWN, SwipeDirection.DOWN),
            allEvents.map { it.direction }
        )
    }

    @Test
    fun slowDownwardRelaxOver400msIsRejectedAndCrispDownEmits() {
        val detector = IndexFlickDetector()
        val dt = 65L
        val relaxEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 4, stepMs = dt) {
            makeHand(tipOffsetY = 1.50f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        relaxEvents.addAll(e1); t = t1

        // Slow 5-frame downward relax (~455ms total dur > downMaxStrokeMs 400ms, peak ~3.85 < 6.08)
        val (t2, e2) = runSequence(detector, t, 5, stepMs = dt) { i ->
            val frac = (i + 1) / 5f
            makeHand(
                tipOffsetY = 1.50f - 1.25f * frac,
                indexCurlDeg = 15f + 90f * frac,
                othersCurlDeg = 145f
            )
        }
        relaxEvents.addAll(e2); t = t2

        val (t3, e3) = runSequence(detector, t, 7, stepMs = dt) {
            makeHand(tipOffsetY = 0.25f, indexCurlDeg = 105f, othersCurlDeg = 145f)
        }
        relaxEvents.addAll(e3)
        assertTrue("Slow >400ms downward relax must be rejected", relaxEvents.isEmpty())

        // Smoothly raise back up over ~1s (below strokeStartSpeed) then settle before crisp DOWN
        val (t3b, e3b) = runSequence(detector, t3, 15, stepMs = dt) { i ->
            val frac = (i + 1) / 15f
            makeHand(
                tipOffsetY = 0.25f + 1.45f * frac,
                indexCurlDeg = 105f - 90f * frac,
                othersCurlDeg = 145f
            )
        }
        assertTrue("Slow upward reset must not trigger UP", e3b.isEmpty())
        val (t4, e4) = runSequence(detector, t3b, 5, stepMs = dt) {
            makeHand(tipOffsetY = 1.70f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        assertTrue(e4.isEmpty())
        val crispEvents = mutableListOf<SwipeEvent>()
        val (t5, e5) = runSequence(detector, t4, 3, stepMs = dt) { i ->
            val frac = (i + 1) / 3f
            makeHand(
                tipOffsetY = 1.70f - 1.35f * frac,
                indexCurlDeg = 15f + 90f * frac,
                othersCurlDeg = 145f
            )
        }
        crispEvents.addAll(e5)
        val (_, e6) = runSequence(detector, t5, 7, stepMs = dt) {
            makeHand(tipOffsetY = 0.35f, indexCurlDeg = 105f, othersCurlDeg = 145f)
        }
        crispEvents.addAll(e6)
        assertEquals(listOf(SwipeDirection.DOWN), crispEvents.map { it.direction })
    }

    @Test
    fun weakUpDriftAt295PeakIsRejectedWhileCrispGentleUpEmits() {
        val detector = IndexFlickDetector()
        val dt = 50L
        val weakEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 5, stepMs = dt) {
            makeHand(tipOffsetY = 0.70f, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        weakEvents.addAll(e1); t = t1

        // Weak +0.49 over 3 frames (150ms, peak ~2.95 < minPeakSpeed 4.50)
        val (t2, e2) = runSequence(detector, t, 3, stepMs = dt) { i ->
            val frac = (i + 1) / 3f
            makeHand(tipOffsetY = 0.70f + 0.49f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        weakEvents.addAll(e2); t = t2

        val (t3, e3) = runSequence(detector, t, 8, stepMs = dt) {
            makeHand(tipOffsetY = 1.19f, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        weakEvents.addAll(e3)
        assertTrue("Weak 2.95 drift must be rejected at Balanced", weakEvents.isEmpty())

        // Crisp gentle UP (+0.85 over 3 frames = 150ms, peak ~5.1+) emits
        val crispEvents = mutableListOf<SwipeEvent>()
        val (t4, _) = runSequence(detector, t3, 8, stepMs = dt) {
            makeHand(tipOffsetY = 0.70f, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        val (t5, e5) = runSequence(detector, t4, 3, stepMs = dt) { i ->
            val frac = (i + 1) / 3f
            makeHand(tipOffsetY = 0.70f + 0.85f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        crispEvents.addAll(e5)
        val (_, e6) = runSequence(detector, t5, 6, stepMs = dt) {
            makeHand(tipOffsetY = 1.55f, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        crispEvents.addAll(e6)
        assertEquals(listOf(SwipeDirection.UP), crispEvents.map { it.direction })
    }

    @Test
    fun upFlickFollowedByFasterDownReturnNeverFlipsToDown() {
        val detector = IndexFlickDetector()
        val dt = 55L
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 5, stepMs = dt) {
            makeHand(tipOffsetY = 0.50f, indexCurlDeg = 25f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // Valid UP flick (+1.35 over 4 frames = 220ms, peak ~6.13)
        val (t2, e2) = runSequence(detector, t, 4, stepMs = dt) { i ->
            val frac = (i + 1) / 4f
            makeHand(tipOffsetY = 0.50f + 1.35f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e2); t = t2

        // Immediate slightly faster & larger DOWN return (-1.50 over 4 frames = 220ms, peak ~6.82 < 1.25x UP)
        val (t3, e3) = runSequence(detector, t, 4, stepMs = dt) { i ->
            val frac = (i + 1) / 4f
            makeHand(tipOffsetY = 1.85f - 1.50f * frac, indexCurlDeg = 25f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e3); t = t3

        val (_, e4) = runSequence(detector, t, 6, stepMs = dt) {
            makeHand(tipOffsetY = 0.35f, indexCurlDeg = 25f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e4)

        assertEquals(listOf(SwipeDirection.UP), allEvents.map { it.direction })
    }

    @Test
    fun upFlickFollowedByDelayedRelaxDownAfterCooldownSuppressed() {
        val detector = IndexFlickDetector()
        val dt = 55L
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 5, stepMs = dt) {
            makeHand(tipOffsetY = 0.55f, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // Crisp UP flick (+1.50 over 4 frames)
        val (t2, e2) = runSequence(detector, t, 4, stepMs = dt) { i ->
            val frac = (i + 1) / 4f
            makeHand(tipOffsetY = 0.55f + 1.50f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e2); t = t2

        // Pause ~715ms (> 450ms cooldown, still within 1500ms postUpReturnGuardMs)
        val (t3, e3) = runSequence(detector, t, 13, stepMs = dt) {
            makeHand(tipOffsetY = 2.05f, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e3); t = t3

        // Relax finger back down aggressively (-1.60 over 4 frames)
        val (t4, e4) = runSequence(detector, t, 4, stepMs = dt) { i ->
            val frac = (i + 1) / 4f
            makeHand(tipOffsetY = 2.05f - 1.60f * frac, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e4); t = t4

        val (_, e5) = runSequence(detector, t, 6, stepMs = dt) {
            makeHand(tipOffsetY = 0.45f, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e5)

        assertEquals(listOf(SwipeDirection.UP), allEvents.map { it.direction })
    }

    @Test
    fun upFlickThenReturnSettleThenIntentionalDownEmitsBoth() {
        val detector = IndexFlickDetector()
        val dt = 55L
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 5, stepMs = dt) {
            makeHand(tipOffsetY = 0.60f, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // UP flick
        val (t2, e2) = runSequence(detector, t, 4, stepMs = dt) { i ->
            val frac = (i + 1) / 4f
            makeHand(tipOffsetY = 0.60f + 1.40f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e2); t = t2

        // Immediate return back down (suppressed by postUpReturnGuard)
        val (t3, e3) = runSequence(detector, t, 4, stepMs = dt) { i ->
            val frac = (i + 1) / 4f
            makeHand(tipOffsetY = 2.00f - 1.20f * frac, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e3); t = t3

        // Settle & slowly raise back up to prepare for intentional DOWN
        val (t4, e4) = runSequence(detector, t, 14, stepMs = dt) { i ->
            val frac = (i + 1) / 14f
            makeHand(tipOffsetY = 0.80f + 1.00f * frac, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e4); t = t4

        val (t5, e5) = runSequence(detector, t, 5, stepMs = dt) {
            makeHand(tipOffsetY = 1.80f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e5); t = t5

        // Crisp intentional DOWN (-1.45 over 4 frames = 220ms, peak ~6.59)
        val (t6, e6) = runSequence(detector, t, 4, stepMs = dt) { i ->
            val frac = (i + 1) / 4f
            makeHand(
                tipOffsetY = 1.80f - 1.45f * frac,
                indexCurlDeg = 15f + 90f * frac,
                othersCurlDeg = 145f
            )
        }
        allEvents.addAll(e6); t = t6

        val (_, e7) = runSequence(detector, t, 7, stepMs = dt) {
            makeHand(tipOffsetY = 0.35f, indexCurlDeg = 105f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e7)

        assertEquals(listOf(SwipeDirection.UP, SwipeDirection.DOWN), allEvents.map { it.direction })
    }

    @Test
    fun relaxedIndexFlickWithNaturalWristMotionEmitsUp() {
        val detector = IndexFlickDetector()
        val dt = 50L
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 5, stepMs = dt) {
            makeHand(wristY = 0.78f, tipOffsetY = 0.80f, indexCurlDeg = 20f, othersCurlDeg = 135f)
        }
        allEvents.addAll(e1); t = t1

        // Wrist rises 0.14 screen units (~0.64 hand-units) while finger extends +0.85 relative (~57% finger dominance)
        val (t2, e2) = runSequence(detector, t, 4, stepMs = dt) { i ->
            val frac = (i + 1) / 4f
            makeHand(
                wristY = 0.78f - 0.14f * frac,
                tipOffsetY = 0.80f + 0.85f * frac,
                indexCurlDeg = 12f,
                othersCurlDeg = 135f
            )
        }
        allEvents.addAll(e2); t = t2

        val (_, e3) = runSequence(detector, t, 6, stepMs = dt) {
            makeHand(wristY = 0.64f, tipOffsetY = 1.65f, indexCurlDeg = 12f, othersCurlDeg = 135f)
        }
        allEvents.addAll(e3)

        assertEquals(listOf(SwipeDirection.UP), allEvents.map { it.direction })
    }

    @Test
    fun restingMicroTwitchAt41msIsRejected() {
        val detector = IndexFlickDetector()
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 6, stepMs = 41L) {
            makeHand(tipOffsetY = 0.90f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // Single-frame 41ms micro-twitch (+0.21 hand-units, ~5.12 speed) then hold
        val (t2, e2) = runSequence(detector, t, 1, stepMs = 41L) {
            makeHand(tipOffsetY = 1.11f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e2); t = t2

        val (_, e3) = runSequence(detector, t, 8, stepMs = 41L) {
            makeHand(tipOffsetY = 1.11f, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e3)

        assertTrue("41ms resting micro-twitch must be rejected", allEvents.isEmpty())
    }

    @Test
    fun lowFps12FpsTikTokPlaybackDetectsUpAndDown() {
        val detector = IndexFlickDetector()
        val dt = 83L // ~12 fps during TikTok video playback
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 4, stepMs = dt) {
            makeHand(tipOffsetY = 0.60f, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // Gentle DOWN wind-up (-0.35 over 2 frames) then crisp UP (+1.55 over 3 frames)
        val (t2, e2) = runSequence(detector, t, 2, stepMs = dt) { i ->
            val frac = (i + 1) / 2f
            makeHand(tipOffsetY = 0.60f - 0.35f * frac, indexCurlDeg = 25f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e2); t = t2

        val (t3, e3) = runSequence(detector, t, 3, stepMs = dt) { i ->
            val frac = (i + 1) / 3f
            makeHand(tipOffsetY = 0.25f + 1.55f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e3); t = t3

        // Return down + settle past postUpReturnGuardMs (>1500ms)
        val (t4, e4) = runSequence(detector, t, 4, stepMs = dt) { i ->
            val frac = (i + 1) / 4f
            makeHand(tipOffsetY = 1.80f - 1.10f * frac, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e4); t = t4

        val (t5, e5) = runSequence(detector, t, 18, stepMs = dt) { i ->
            val frac = (i + 1) / 18f
            makeHand(tipOffsetY = 0.70f + 1.10f * frac, indexCurlDeg = 15f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e5); t = t5

        // Crisp DOWN at 12 fps (-1.65 over 3 frames = 249ms)
        val (t6, e6) = runSequence(detector, t, 3, stepMs = dt) { i ->
            val frac = (i + 1) / 3f
            makeHand(
                tipOffsetY = 1.80f - 1.65f * frac,
                indexCurlDeg = 15f + 90f * frac,
                othersCurlDeg = 145f
            )
        }
        allEvents.addAll(e6); t = t6

        val (_, e7) = runSequence(detector, t, 6, stepMs = dt) {
            makeHand(tipOffsetY = 0.15f, indexCurlDeg = 105f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e7)

        assertEquals(listOf(SwipeDirection.UP, SwipeDirection.DOWN), allEvents.map { it.direction })
    }

    @Test
    fun upFlicksThenImmediateRapidRepeatedDownFlicksDoNotLoopIntoUp() {
        val detector = IndexFlickDetector()
        val dt = 55L
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t0, e0) = runSequence(detector, t, 5, stepMs = dt) {
            makeHand(tipOffsetY = 0.55f, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e0); t = t0

        // 2 consecutive UP flicks (each with moderate return down + brief settle)
        repeat(2) {
            val (tu, eu) = runSequence(detector, t, 4, stepMs = dt) { i ->
                val frac = (i + 1) / 4f
                makeHand(tipOffsetY = 0.55f + 1.40f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
            }
            allEvents.addAll(eu); t = tu

            val (tr, er) = runSequence(detector, t, 5, stepMs = dt) { i ->
                val frac = (i + 1) / 5f
                makeHand(tipOffsetY = 1.95f - 1.40f * frac, indexCurlDeg = 20f, othersCurlDeg = 145f)
            }
            allEvents.addAll(er); t = tr

            val (tp, ep) = runSequence(detector, t, 5, stepMs = dt) {
                makeHand(tipOffsetY = 0.55f, indexCurlDeg = 20f, othersCurlDeg = 145f)
            }
            allEvents.addAll(ep); t = tp
        }

        // Now immediately reverse without resting: 3 consecutive [moderate reset UP] -> [strong DOWN]
        repeat(3) { iter ->
            val startY = if (iter == 0) 0.55f else 0.25f
            val travelUp = 1.90f - startY
            val (tup, eup) = runSequence(detector, t, 5, stepMs = dt) { i ->
                val frac = (i + 1) / 5f
                makeHand(tipOffsetY = startY + travelUp * frac, indexCurlDeg = 15f, othersCurlDeg = 145f)
            }
            allEvents.addAll(eup); t = tup

            // Strong DOWN right away (no long pause)
            val (tdn, edn) = runSequence(detector, t, 3, stepMs = dt) { i ->
                val frac = (i + 1) / 3f
                makeHand(
                    tipOffsetY = 1.90f - 1.65f * frac,
                    indexCurlDeg = 15f + 90f * frac,
                    othersCurlDeg = 145f
                )
            }
            allEvents.addAll(edn); t = tdn

            val (thold, ehold) = runSequence(detector, t, 8, stepMs = dt) {
                makeHand(tipOffsetY = 0.25f, indexCurlDeg = 105f, othersCurlDeg = 145f)
            }
            allEvents.addAll(ehold); t = thold
        }

        assertEquals(
            listOf(
                SwipeDirection.UP,
                SwipeDirection.UP,
                SwipeDirection.DOWN,
                SwipeDirection.DOWN,
                SwipeDirection.DOWN
            ),
            allEvents.map { it.direction }
        )
    }

    @Test
    fun upFlickFollowedBySharpDeliberateDownAfterCooldownEmitsDown() {
        val detector = IndexFlickDetector()
        val dt = 55L
        val allEvents = mutableListOf<SwipeEvent>()
        var t = 0L

        val (t1, e1) = runSequence(detector, t, 5, stepMs = dt) {
            makeHand(tipOffsetY = 0.55f, indexCurlDeg = 20f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e1); t = t1

        // Crisp UP flick
        val (t2, e2) = runSequence(detector, t, 4, stepMs = dt) { i ->
            val frac = (i + 1) / 4f
            makeHand(tipOffsetY = 0.55f + 1.45f * frac, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e2); t = t2

        // Pause ~660ms (>450ms cooldown, still inside 1200ms soft guard)
        val (t3, e3) = runSequence(detector, t, 12, stepMs = dt) {
            makeHand(tipOffsetY = 2.00f, indexCurlDeg = 12f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e3); t = t3

        // Sharp deliberate DOWN (-1.85 over 3 frames = 165ms, peak ~11.2 >= 6.08 * 1.45)
        val (t4, e4) = runSequence(detector, t, 3, stepMs = dt) { i ->
            val frac = (i + 1) / 3f
            makeHand(
                tipOffsetY = 2.00f - 1.85f * frac,
                indexCurlDeg = 12f + 95f * frac,
                othersCurlDeg = 145f
            )
        }
        allEvents.addAll(e4); t = t4

        val (_, e5) = runSequence(detector, t, 7, stepMs = dt) {
            makeHand(tipOffsetY = 0.15f, indexCurlDeg = 107f, othersCurlDeg = 145f)
        }
        allEvents.addAll(e5)

        assertEquals(listOf(SwipeDirection.UP, SwipeDirection.DOWN), allEvents.map { it.direction })
    }
}
