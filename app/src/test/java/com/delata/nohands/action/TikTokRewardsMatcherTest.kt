package com.delata.nohands.action

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TikTokRewardsMatcherTest {

    @Test
    fun acceptsRealCapturedCloseButtonInsideRewardsPendant() {
        // Real bounds captured from com.ss.android.ugc.trill:id/touchpoint_normal_pendant
        // Pendant: [0,186][172,358], Close X (r6t): [116,186][164,234]
        assertTrue(
            NoHandsAccessibilityService.isPendantCloseCandidate(
                pendantLeft = 0,
                pendantTop = 186,
                pendantRight = 172,
                pendantBottom = 358,
                childLeft = 116,
                childTop = 186,
                childRight = 164,
                childBottom = 234
            )
        )
    }

    @Test
    fun rejectsFullPendantContainerAndMainGiftIcon() {
        // Full pendant bounds [0,186][172,358]
        assertFalse(
            NoHandsAccessibilityService.isPendantCloseCandidate(
                pendantLeft = 0,
                pendantTop = 186,
                pendantRight = 172,
                pendantBottom = 358,
                childLeft = 0,
                childTop = 186,
                childRight = 172,
                childBottom = 358
            )
        )

        // Main gift icon (cdg) bounds [12,218][132,338] (> 60% width/height)
        assertFalse(
            NoHandsAccessibilityService.isPendantCloseCandidate(
                pendantLeft = 0,
                pendantTop = 186,
                pendantRight = 172,
                pendantBottom = 358,
                childLeft = 12,
                childTop = 218,
                childRight = 132,
                childBottom = 338
            )
        )
    }

    @Test
    fun rejectsBottomHalfOrEmptyBounds() {
        // Bottom-half small badge
        assertFalse(
            NoHandsAccessibilityService.isPendantCloseCandidate(
                pendantLeft = 0,
                pendantTop = 186,
                pendantRight = 172,
                pendantBottom = 358,
                childLeft = 116,
                childTop = 300,
                childRight = 164,
                childBottom = 348
            )
        )

        // Empty bounds
        assertFalse(
            NoHandsAccessibilityService.isPendantCloseCandidate(
                pendantLeft = 0,
                pendantTop = 186,
                pendantRight = 172,
                pendantBottom = 358,
                childLeft = 120,
                childTop = 190,
                childRight = 120,
                childBottom = 220
            )
        )
    }
}
