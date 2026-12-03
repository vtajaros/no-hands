package com.delata.nohands.vision

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp

/**
 * Control flag for debug visual aids (wrist in green, index fingertip in yellow).
 */
const val DEBUG_OVERLAY = true

/**
 * Standard 21 MediaPipe hand landmark connections.
 */
val HAND_CONNECTIONS: List<Pair<Int, Int>> = listOf(
    // Palm / wrist
    0 to 1, 0 to 5, 0 to 17, 5 to 9, 9 to 13, 13 to 17,
    // Thumb
    1 to 2, 2 to 3, 3 to 4,
    // Index finger
    5 to 6, 6 to 7, 7 to 8,
    // Middle finger
    9 to 10, 10 to 11, 11 to 12,
    // Ring finger
    13 to 14, 14 to 15, 15 to 16,
    // Pinky
    17 to 18, 18 to 19, 19 to 20
)

private val INDEX_SEGMENTS: Set<Pair<Int, Int>> = setOf(5 to 6, 6 to 7, 7 to 8)

/**
 * Canvas drawing the 21 hand landmarks and skeleton connections over the front camera preview.
 * Since the input image is already rotated and mirrored to match the preview, coordinates
 * are directly mapped to the FILL_CENTER scaled preview frame without an x-flip.
 */
@Composable
fun HandOverlay(
    trackingState: TrackingState,
    poseReady: Boolean = false,
    modifier: Modifier = Modifier,
    lineColor: Color = Color(0xFF00E5FF),
    pointColor: Color = Color(0xFFFF3D00)
) {
    if (!trackingState.isHandPresent ||
        trackingState.landmarks.isEmpty() ||
        !trackingState.isTrackingActive ||
        trackingState.imageWidth <= 0 ||
        trackingState.imageHeight <= 0
    ) {
        return
    }

    val landmarks = trackingState.landmarks
    val imgW = trackingState.imageWidth.toFloat()
    val imgH = trackingState.imageHeight.toFloat()

    Canvas(modifier = modifier) {
        val viewW = size.width
        val viewH = size.height

        if (viewW <= 0f || viewH <= 0f) return@Canvas

        val scale = maxOf(viewW / imgW, viewH / imgH)
        val scaledW = imgW * scale
        val scaledH = imgH * scale
        val offsetX = (viewW - scaledW) / 2f
        val offsetY = (viewH - scaledH) / 2f

        val screenPoints = landmarks.map { pt ->
            Offset(
                x = offsetX + (pt.x * scaledW),
                y = offsetY + (pt.y * scaledH)
            )
        }

        val strokeWidth = 3.dp.toPx()
        val indexStrokeWidth = if (poseReady) 5.dp.toPx() else 3.5.dp.toPx()
        val pointRadius = 4.5.dp.toPx()

        for (segment in HAND_CONNECTIONS) {
            val (startIdx, endIdx) = segment
            if (startIdx in screenPoints.indices && endIdx in screenPoints.indices) {
                val isIndex = segment in INDEX_SEGMENTS
                drawLine(
                    color = when {
                        isIndex && poseReady -> Color(0xFF00E676)
                        isIndex -> Color(0xFFFFEA00)
                        else -> lineColor.copy(alpha = 0.7f)
                    },
                    start = screenPoints[startIdx],
                    end = screenPoints[endIdx],
                    strokeWidth = if (isIndex) indexStrokeWidth else strokeWidth,
                    cap = StrokeCap.Round
                )
            }
        }

        for ((index, point) in screenPoints.withIndex()) {
            when {
                DEBUG_OVERLAY && index == 0 -> {
                    drawCircle(
                        color = Color(0xFF00E676),
                        radius = pointRadius * 1.6f,
                        center = point
                    )
                }
                DEBUG_OVERLAY && index == 8 -> {
                    drawCircle(
                        color = if (poseReady) Color(0xFF00E676) else Color(0xFFFFEA00),
                        radius = pointRadius * 2.0f,
                        center = point
                    )
                }
                else -> {
                    drawCircle(
                        color = pointColor,
                        radius = pointRadius,
                        center = point
                    )
                }
            }
        }
    }
}
