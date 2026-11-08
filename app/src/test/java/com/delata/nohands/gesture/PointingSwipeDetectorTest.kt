package com.delata.nohands.gesture

import com.delata.nohands.vision.NormalizedPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class PointingSwipeDetectorTest {

    private lateinit var config: PointingSwipeConfig
    private lateinit var detector: PointingSwipeDetector
    private val logOutput = mutableListOf<String>()

    @Before
    fun setUp() {
        config = PointingSwipeConfig()
        logOutput.clear()
        detector = PointingSwipeDetector(config = config, log = { logOutput.add(it) })
    }

    /**
     * Synthesizes a 21-landmark hand centered at [wristPos].
     *
     * The index finger direction is defined by [angleDeg]:
     * - 0 deg: pointing UP on screen (dx = 0, dy < 0)
     * - 90 deg: pointing RIGHT (dx > 0, dy = 0)
     * - 180 deg: pointing DOWN (dx = 0, dy > 0)
     * - 270 deg: pointing LEFT (dx < 0, dy = 0)
     *
     * When [isIndexExtended] is true, dist(tip8, wrist) / dist(pip6, wrist) >= 1.15.
     * When [areOthersCurled] is true, dist(tip, wrist) / dist(pip, wrist) < 1.0 for fingers 12, 16, 20.
     * When [areOthersCurled] is false, others are extended (open palm).
     */
    private fun createSyntheticHand(
        angleDeg: Float,
        isIndexExtended: Boolean = true,
        areOthersCurled: Boolean = true,
        wristPos: NormalizedPoint = NormalizedPoint(0.5f, 0.5f),
        scale: Float = 0.2f
    ): List<NormalizedPoint> {
        val rad = Math.toRadians(angleDeg.toDouble())
        // Unit vector in finger direction (y is positive DOWN in normalized coordinates)
        val dirX = sin(rad).toFloat()
        val dirY = -cos(rad).toFloat()

        val wrist = wristPos
        val mcp5 = NormalizedPoint(wrist.x + dirX * scale * 0.45f, wrist.y + dirY * scale * 0.45f)
        val pip6 = NormalizedPoint(wrist.x + dirX * scale * 0.70f, wrist.y + dirY * scale * 0.70f)
        val tip8 = if (isIndexExtended) {
            // Extended: tip is farther from wrist than pip
            NormalizedPoint(wrist.x + dirX * scale * 1.25f, wrist.y + dirY * scale * 1.25f)
        } else {
            // Curled: tip is closer to wrist than pip
            NormalizedPoint(wrist.x + dirX * scale * 0.50f, wrist.y + dirY * scale * 0.50f)
        }

        // Finger 12 (middle), 16 (ring), 20 (pinky)
        fun otherFinger(idx: Int, mcpDist: Float, pipDist: Float, tipDistExt: Float, tipDistCurl: Float): Triple<NormalizedPoint, NormalizedPoint, NormalizedPoint> {
            val perpX = -dirY * 0.04f * idx
            val perpY = dirX * 0.04f * idx
            val m = NormalizedPoint(wrist.x + dirX * scale * mcpDist + perpX, wrist.y + dirY * scale * mcpDist + perpY)
            val p = NormalizedPoint(wrist.x + dirX * scale * pipDist + perpX, wrist.y + dirY * scale * pipDist + perpY)
            val tDist = if (areOthersCurled) tipDistCurl else tipDistExt
            val t = NormalizedPoint(wrist.x + dirX * scale * tDist + perpX, wrist.y + dirY * scale * tDist + perpY)
            return Triple(m, p, t)
        }

        val (mcp9, pip10, tip12) = otherFinger(1, 0.45f, 0.70f, 1.25f, 0.50f)
        val (mcp13, pip14, tip16) = otherFinger(2, 0.43f, 0.67f, 1.20f, 0.48f)
        val (mcp17, pip18, tip20) = otherFinger(3, 0.40f, 0.62f, 1.10f, 0.45f)

        val landmarks = ArrayList<NormalizedPoint>(21)
        for (i in 0..20) {
            when (i) {
                0 -> landmarks.add(wrist)
                5 -> landmarks.add(mcp5)
                6 -> landmarks.add(pip6)
                8 -> landmarks.add(tip8)
                9 -> landmarks.add(mcp9)
                10 -> landmarks.add(pip10)
                12 -> landmarks.add(tip12)
                13 -> landmarks.add(mcp13)
                14 -> landmarks.add(pip14)
                16 -> landmarks.add(tip16)
                17 -> landmarks.add(mcp17)
                18 -> landmarks.add(pip18)
                20 -> landmarks.add(tip20)
                else -> landmarks.add(NormalizedPoint(wrist.x, wrist.y))
            }
        }
        return landmarks
    }

    private fun stabilizeInZone(
        det: PointingSwipeDetector,
        angleDeg: Float,
        isIndexExtended: Boolean = true,
        areOthersCurled: Boolean = true,
        startT: Long = 0L,
        frames: Int = 10,
        dt: Long = 30L
    ): Long {
        var t = startT
        for (i in 0 until frames) {
            det.onFrame(t, createSyntheticHand(angleDeg, isIndexExtended, areOthersCurled))
            t += dt
        }
        return t
    }

    // -------------------------------------------------------------------------
    // Test (a): DOWN-to-UP transit of 300 ms -> no event (fails=[slow])
    // -------------------------------------------------------------------------
    @Test
    fun downToUp_transit300ms_emitsNoEvent_failsSlow() {
        val events = mutableListOf<SwipeEvent>()
        var t = stabilizeInZone(detector, angleDeg = 180f, areOthersCurled = false)

        // Rotate from DOWN (180 deg) to UP (0 deg) over 30 frames * 30 ms = 900 ms
        // The transit duration between leaving DOWN and entering UP is ~300 ms (> 220 ms maxTransitMs)
        val frames = 30
        for (i in 1..frames) {
            val angle = 180f - (180f * (i.toFloat() / frames))
            val curled = (i >= 25)
            detector.onFrame(t, createSyntheticHand(angle, areOthersCurled = curled))?.let { events.add(it) }
            t += 30L
        }

        for (i in 0 until 5) {
            detector.onFrame(t, createSyntheticHand(0f, areOthersCurled = true))?.let { events.add(it) }
            t += 30L
        }

        assertTrue("300 ms transit must be rejected as slow", events.isEmpty())
        assertTrue("Log must record fails=[slow]", logOutput.any { it.contains("fails=[slow]") })
    }

    // -------------------------------------------------------------------------
    // Test (b): UP transit of 100 ms followed by a 400 ms return down -> exactly one UP
    // -------------------------------------------------------------------------
    @Test
    fun upTransit100ms_followedBy400msReturnDown_emitsExactlyOneUp() {
        val events = mutableListOf<SwipeEvent>()
        var t = stabilizeInZone(detector, angleDeg = 180f, areOthersCurled = false)

        // 1. Fast UP transit: 180 to 0 deg in 100 ms (5 frames * 20 ms)
        for (i in 1..5) {
            val angle = 180f - (180f * (i.toFloat() / 5))
            val curled = (i >= 4)
            detector.onFrame(t, createSyntheticHand(angle, areOthersCurled = curled))?.let { events.add(it) }
            t += 20L
        }
        for (i in 0 until 2) {
            detector.onFrame(t, createSyntheticHand(0f, areOthersCurled = true))?.let { events.add(it) }
            t += 20L
        }

        assertEquals("Expected exactly one UP swipe", 1, events.size)
        assertEquals(SwipeDirection.UP, events.first().direction)

        // Settle at top past lock (1500 ms > 1200 ms postSwipeLockMs)
        for (i in 0 until 50) {
            detector.onFrame(t, createSyntheticHand(0f, areOthersCurled = true))?.let { events.add(it) }
            t += 30L
        }

        // 2. Slow return down: 0 to 180 deg over 30 frames * 40 ms = 1200 ms (transit time ~400 ms > 220 ms)
        val returnFrames = 30
        for (i in 1..returnFrames) {
            val angle = 0f + (180f * (i.toFloat() / returnFrames))
            val curled = (i <= 10) // leaves UP zone around frame 10 (60 deg)
            detector.onFrame(t, createSyntheticHand(angle, areOthersCurled = curled))?.let { events.add(it) }
            t += 40L
        }

        for (i in 0 until 5) {
            detector.onFrame(t, createSyntheticHand(180f, areOthersCurled = false))?.let { events.add(it) }
            t += 40L
        }

        assertEquals("Relaxed slow return of 400 ms must not emit DOWN event", 1, events.size)
        assertTrue("Return must log fails=[slow]", logOutput.any { it.contains("dir=DOWN") && it.contains("fails=[slow]") })
    }

    // -------------------------------------------------------------------------
    // Test (c): UP transit of 100 ms followed by a 100 ms down transit after 1500 ms (past the lock) -> UP then DOWN
    // -------------------------------------------------------------------------
    @Test
    fun upTransit100ms_followedBy100msDownTransitAfter1500ms_emitsUpThenDown() {
        val events = mutableListOf<SwipeEvent>()
        var t = stabilizeInZone(detector, angleDeg = 180f, areOthersCurled = false)

        // 1. Fast UP transit in 100 ms
        for (i in 1..5) {
            val angle = 180f - (180f * (i.toFloat() / 5))
            val curled = (i >= 4)
            detector.onFrame(t, createSyntheticHand(angle, areOthersCurled = curled))?.let { events.add(it) }
            t += 20L
        }
        for (i in 0 until 2) {
            detector.onFrame(t, createSyntheticHand(0f, areOthersCurled = true))?.let { events.add(it) }
            t += 20L
        }

        assertEquals("Expected first event to be UP", 1, events.size)
        assertEquals(SwipeDirection.UP, events.first().direction)

        // 2. Hold at 0 deg pointing pose for 1500 ms (> 1200 ms postSwipeLockMs)
        for (i in 0 until 50) {
            detector.onFrame(t, createSyntheticHand(0f, areOthersCurled = true))?.let { events.add(it) }
            t += 30L
        }

        // 3. Fast deliberate DOWN transit in 100 ms (5 frames * 20 ms)
        for (i in 1..5) {
            val angle = 0f + (180f * (i.toFloat() / 5))
            val curled = (i <= 2)
            detector.onFrame(t, createSyntheticHand(angle, areOthersCurled = curled))?.let { events.add(it) }
            t += 20L
        }
        for (i in 0 until 3) {
            detector.onFrame(t, createSyntheticHand(180f, areOthersCurled = false))?.let { events.add(it) }
            t += 20L
        }

        assertEquals("Expected two events: UP then DOWN", 2, events.size)
        assertEquals(SwipeDirection.UP, events[0].direction)
        assertEquals(SwipeDirection.DOWN, events[1].direction)

        // Verify sinceLastEmitMs >= 1500 in DOWN emit log
        val downEmitLog = logOutput.find { it.contains("dir=DOWN") && it.contains("verdict=EMIT") }
        assertNotNull("DOWN emit log should exist", downEmitLog)
        assertTrue("sinceLastEmitMs should reflect >= 1500 ms", downEmitLog!!.contains("sinceLastEmitMs=") &&
                !downEmitLog.contains("sinceLastEmitMs=-1"))
    }

    // -------------------------------------------------------------------------
    // Test (d): transit with uStart=-1.0, uEnd=-0.99 -> no event (fails=[travel])
    // -------------------------------------------------------------------------
    @Test
    fun transitWithNoTravel_emitsNoEvent_failsTravel() {
        // Direct evaluateTransit evaluation test
        val event = detector.evaluateTransit(
            dir = SwipeDirection.DOWN,
            transitMs = 100L,
            uStart = -1.0f,
            uEnd = -0.99f,
            hadBadPose = false,
            currentTimestampMs = 1000L
        )

        assertNull("Transit without required travel must return null", event)
        assertTrue("Log must record fails=[travel]", logOutput.any { it.contains("fails=[travel]") })

        // End-to-end onFrame test with small jitter in DOWN zone
        detector.reset()
        logOutput.clear()
        val events = mutableListOf<SwipeEvent>()
        var t = stabilizeInZone(detector, angleDeg = 180f, areOthersCurled = false)
        for (i in 0 until 10) {
            detector.onFrame(t, createSyntheticHand(angleDeg = 179f, areOthersCurled = false))?.let { events.add(it) }
            t += 30L
        }
        assertTrue("Jitter within DOWN zone must not emit", events.isEmpty())
    }

    // -------------------------------------------------------------------------
    // Upgraded standard tests using tightened maxTransitMs (220 ms)
    // -------------------------------------------------------------------------
    @Test
    fun openPalmFingersDown_sweepToUpWithPose_emitsExactlyOneUp() {
        val events = mutableListOf<SwipeEvent>()
        var t = stabilizeInZone(detector, angleDeg = 180f, areOthersCurled = false)

        // Fast rotate from DOWN (180 deg) to UP (0 deg) in 100 ms (5 frames * 20 ms)
        for (i in 1..5) {
            val angle = 180f - (180f * (i.toFloat() / 5))
            val curled = (i >= 4)
            detector.onFrame(t, createSyntheticHand(angle, areOthersCurled = curled))?.let { events.add(it) }
            t += 20L
        }

        for (i in 0 until 5) {
            detector.onFrame(t, createSyntheticHand(0f, areOthersCurled = true))?.let { events.add(it) }
            t += 20L
        }

        assertEquals("Expected exactly one UP swipe event", 1, events.size)
        val event = events.first()
        assertEquals(SwipeDirection.UP, event.direction)
        assertTrue("Duration should be within bounds", event.durationMs in 40L..220L)
        assertTrue("Log should include PT ARM zone=DOWN", logOutput.any { it.contains("PT ARM zone=DOWN") })
    }

    @Test
    fun pointingPoseAtTop_sweepDownToOpenPalm_emitsExactlyOneDown() {
        val events = mutableListOf<SwipeEvent>()
        var t = stabilizeInZone(detector, angleDeg = 0f, areOthersCurled = true)

        // Fast rotate from UP (0 deg) to DOWN (180 deg) in 100 ms (5 frames * 20 ms)
        for (i in 1..5) {
            val angle = 0f + (180f * (i.toFloat() / 5))
            val curled = (i <= 2)
            detector.onFrame(t, createSyntheticHand(angle, areOthersCurled = curled))?.let { events.add(it) }
            t += 20L
        }

        for (i in 0 until 5) {
            detector.onFrame(t, createSyntheticHand(180f, areOthersCurled = false))?.let { events.add(it) }
            t += 20L
        }

        assertEquals("Expected exactly one DOWN swipe event", 1, events.size)
        val event = events.first()
        assertEquals(SwipeDirection.DOWN, event.direction)
        assertTrue("Duration should be within bounds", event.durationMs in 40L..220L)
        assertTrue("Log should include PT ARM zone=UP", logOutput.any { it.contains("PT ARM zone=UP") })
    }

    @Test
    fun upSwipe_followedByFastResetWithin1200ms_emitsOnlyOneUp() {
        val events = mutableListOf<SwipeEvent>()
        var t = stabilizeInZone(detector, angleDeg = 180f, areOthersCurled = false)

        // 1. Swipe DOWN to UP (100 ms)
        for (i in 1..5) {
            val angle = 180f - (180f * (i.toFloat() / 5))
            val curled = (i >= 4)
            detector.onFrame(t, createSyntheticHand(angle, areOthersCurled = curled))?.let { events.add(it) }
            t += 20L
        }
        for (i in 0 until 2) {
            detector.onFrame(t, createSyntheticHand(0f, areOthersCurled = true))?.let { events.add(it) }
            t += 20L
        }

        assertEquals("Should have emitted UP", 1, events.size)
        assertEquals(SwipeDirection.UP, events.first().direction)

        // 2. Fast reset back to DOWN (180 deg) in 100 ms (5 frames * 20 ms) within 1200 ms lock
        for (i in 1..5) {
            val angle = 0f + (180f * (i.toFloat() / 5))
            detector.onFrame(t, createSyntheticHand(angle, areOthersCurled = false))?.let { events.add(it) }
            t += 20L
        }

        // Settle in DOWN for 5 frames (total time since emit ~200 ms < 1200 ms)
        for (i in 0 until 5) {
            detector.onFrame(t, createSyntheticHand(180f, areOthersCurled = false))?.let { events.add(it) }
            t += 20L
        }

        assertEquals("Fast reset within 1200 ms lock must not emit DOWN event", 1, events.size)
        assertTrue("Reset transit during lock should log fails=[lock]", logOutput.any { it.contains("fails=[lock]") })
    }

    @Test
    fun sweepUp_poseNeverArrivesWithin200ms_emitsNoEvent() {
        val events = mutableListOf<SwipeEvent>()
        var t = stabilizeInZone(detector, angleDeg = 180f, areOthersCurled = false)

        // Fast sweep from DOWN to UP over 100 ms (5 frames * 20 ms) with open palm (pose never true)
        for (i in 1..5) {
            val angle = 180f - (180f * (i.toFloat() / 5))
            detector.onFrame(t, createSyntheticHand(angle, areOthersCurled = false))?.let { events.add(it) }
            t += 20L
        }

        // Remain at UP (0 deg) with open palm for 300 ms (> 200 ms poseConfirmMs)
        for (i in 0 until 10) {
            detector.onFrame(t, createSyntheticHand(0f, areOthersCurled = false))?.let { events.add(it) }
            t += 30L
        }

        assertTrue("Sweep up without pose must not emit", events.isEmpty())
        assertTrue("Log must record rejection with fails=[pose]", logOutput.any { it.contains("fails=[pose]") })
    }

    @Test
    fun openPalmPointingUpClosingIntoPointingPose_emitsNoEvent() {
        val events = mutableListOf<SwipeEvent>()
        var t = 0L

        // Open palm at 0 deg (pointing UP on screen) for 10 frames (300 ms)
        for (i in 0 until 10) {
            detector.onFrame(t, createSyntheticHand(angleDeg = 0f, areOthersCurled = false))?.let { events.add(it) }
            t += 30L
        }

        // Fingers curl into pointing pose while u stays high (0 deg) for 10 frames (300 ms)
        for (i in 0 until 10) {
            detector.onFrame(t, createSyntheticHand(angleDeg = 0f, areOthersCurled = true))?.let { events.add(it) }
            t += 30L
        }

        assertTrue("Closing into pointing pose without zone change must never emit", events.isEmpty())
    }

    @Test
    fun wholeHandTranslation_withFixedU_emitsNoEvent() {
        val events = mutableListOf<SwipeEvent>()
        var t = stabilizeInZone(detector, angleDeg = 180f, areOthersCurled = false)

        // Hand translates up on screen from y=0.70 to y=0.45 while index finger remains pointing DOWN
        val frames = 15
        for (i in 1..frames) {
            val wristY = 0.70f - (0.25f * (i.toFloat() / frames))
            val hand = createSyntheticHand(
                angleDeg = 180f,
                areOthersCurled = false,
                wristPos = NormalizedPoint(0.5f, wristY)
            )
            detector.onFrame(t, hand)?.let { events.add(it) }
            t += 30L
        }

        for (i in 0 until 5) {
            val hand = createSyntheticHand(
                angleDeg = 180f,
                areOthersCurled = false,
                wristPos = NormalizedPoint(0.5f, 0.45f)
            )
            detector.onFrame(t, hand)?.let { events.add(it) }
            t += 30L
        }

        assertTrue("Whole-hand translation with index direction constant must not emit", events.isEmpty())
    }

    @Test
    fun closedFistWithFastMotion_emitsNoEvent() {
        val events = mutableListOf<SwipeEvent>()
        var t = 0L

        // Settle closed fist (index not extended)
        for (i in 0 until 10) {
            detector.onFrame(t, createSyntheticHand(angleDeg = 180f, isIndexExtended = false, areOthersCurled = true))?.let { events.add(it) }
            t += 30L
        }

        // Fast motion from 180 to 0 in 100 ms (5 frames * 20 ms) with closed fist
        for (i in 1..5) {
            val angle = 180f - (180f * (i.toFloat() / 5))
            detector.onFrame(t, createSyntheticHand(angle, isIndexExtended = false, areOthersCurled = true))?.let { events.add(it) }
            t += 20L
        }

        for (i in 0 until 10) {
            detector.onFrame(t, createSyntheticHand(0f, isIndexExtended = false, areOthersCurled = true))?.let { events.add(it) }
            t += 30L
        }

        assertTrue("Fist with fast motion must not emit", events.isEmpty())
    }

    @Test
    fun handLostUnder400ms_midTransit_stillEmits() {
        val events = mutableListOf<SwipeEvent>()
        var t = stabilizeInZone(detector, angleDeg = 180f, areOthersCurled = false)

        // First 2 frames of fast rotation (40 ms): 180 down to ~108 deg
        for (i in 1..2) {
            val angle = 180f - (180f * (i.toFloat() / 5))
            detector.onFrame(t, createSyntheticHand(angle, areOthersCurled = false))?.let { events.add(it) }
            t += 20L
        }

        // Hand lost for 3 frames (60 ms < 400 ms grace)
        for (i in 1..3) {
            detector.onFrame(t, null)?.let { events.add(it) }
            t += 20L
        }

        // Hand re-acquired: continues rotation to 0 deg UP (remaining 3 frames)
        for (i in 3..5) {
            val angle = 180f - (180f * (i.toFloat() / 5))
            val curled = (i >= 4)
            detector.onFrame(t, createSyntheticHand(angle, areOthersCurled = curled))?.let { events.add(it) }
            t += 20L
        }

        for (i in 0 until 5) {
            detector.onFrame(t, createSyntheticHand(0f, areOthersCurled = true))?.let { events.add(it) }
            t += 20L
        }

        assertEquals("Tracking dropout < 400 ms mid-transit must still emit", 1, events.size)
        assertEquals(SwipeDirection.UP, events.first().direction)
    }

    @Test
    fun handLostOver400ms_clearsLockImmediately() {
        val events = mutableListOf<SwipeEvent>()
        var t = stabilizeInZone(detector, angleDeg = 180f, areOthersCurled = false)

        // 1. Fast swipe DOWN to UP in 100 ms -> emits UP
        for (i in 1..5) {
            val angle = 180f - (180f * (i.toFloat() / 5))
            val curled = (i >= 4)
            detector.onFrame(t, createSyntheticHand(angle, areOthersCurled = curled))?.let { events.add(it) }
            t += 20L
        }
        for (i in 0 until 2) {
            detector.onFrame(t, createSyntheticHand(0f, areOthersCurled = true))?.let { events.add(it) }
            t += 20L
        }
        assertEquals("Initial UP should emit", 1, events.size)

        // Lock is active for 1200 ms.
        // Hand is now lost for 500 ms (> 400 ms handLostGraceMs)
        t += 30L
        detector.onFrame(t, null)
        t += 500L
        detector.onFrame(t, null)

        // Hand returns at DOWN (180 deg). Lock must be cleared!
        t = stabilizeInZone(detector, angleDeg = 180f, areOthersCurled = false, startT = t + 30L)

        // Perform second swipe UP in 100 ms
        for (i in 1..5) {
            val angle = 180f - (180f * (i.toFloat() / 5))
            val curled = (i >= 4)
            detector.onFrame(t, createSyntheticHand(angle, areOthersCurled = curled))?.let { events.add(it) }
            t += 20L
        }

        for (i in 0 until 5) {
            detector.onFrame(t, createSyntheticHand(0f, areOthersCurled = true))?.let { events.add(it) }
            t += 20L
        }

        assertEquals("Second UP swipe after hand loss reset must emit (lock was cleared)", 2, events.size)
    }
}
