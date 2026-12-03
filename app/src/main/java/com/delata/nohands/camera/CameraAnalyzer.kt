package com.delata.nohands.camera

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.delata.nohands.vision.HandLandmarkerHelper
import com.delata.nohands.vision.TrackingStateHolder
import java.nio.ByteBuffer

/**
 * CameraX ImageAnalysis.Analyzer that converts RGBA_8888 ImageProxy to an upright,
 * mirrored Bitmap and feeds it to HandLandmarkerHelper.
 *
 * Includes adaptive idle throttling (~8–9 fps) when no hand has been seen for 4 seconds
 * and no in-app camera preview is visible.
 */
class CameraAnalyzer(
    initialHelper: HandLandmarkerHelper?,
    private val trackingStateHolder: TrackingStateHolder
) : ImageAnalysis.Analyzer {

    companion object {
        private const val IDLE_TIMEOUT_MS = 4000L
        private const val IDLE_FRAME_INTERVAL_MS = 115L
    }

    @Volatile
    private var helper: HandLandmarkerHelper? = initialHelper

    @Volatile
    var adaptiveIdleEnabled: Boolean = true

    @Volatile
    var isPreviewVisible: Boolean = false

    @Volatile
    private var lastHandSeenMs: Long = 0L

    private var lastSubmitMs: Long = 0L

    private var bitmapBuffer: Bitmap? = null
    private var rowScratchBuffer: ByteArray? = null
    private var strideDirectBuffer: ByteBuffer? = null
    private var lastTimestampMs: Long = 0L
    private var framesAnalyzedCount: Long = 0L

    /**
     * Safely updates the helper instance (e.g., when switching between CPU and GPU delegates).
     * Accepts null when waiting for helper creation or during delegate switching.
     */
    fun setHelper(newHelper: HandLandmarkerHelper?) {
        this.helper = newHelper
    }

    fun resetIdleTimer() {
        lastHandSeenMs = SystemClock.uptimeMillis()
    }

    override fun analyze(imageProxy: ImageProxy) {
        try {
            val currentHelper = helper ?: return

            val stateSnap = trackingStateHolder.state.value
            if (!stateSnap.isTrackingActive) {
                return
            }

            val now = SystemClock.uptimeMillis()
            if (stateSnap.isHandPresent || lastHandSeenMs == 0L) {
                lastHandSeenMs = now
            } else if (
                adaptiveIdleEnabled &&
                !isPreviewVisible &&
                (now - lastHandSeenMs > IDLE_TIMEOUT_MS) &&
                (now - lastSubmitMs < IDLE_FRAME_INTERVAL_MS)
            ) {
                return
            }

            val width = imageProxy.width
            val height = imageProxy.height
            val rotationDegrees = imageProxy.imageInfo.rotationDegrees

            var bitmap = bitmapBuffer
            if (bitmap == null || bitmap.width != width || bitmap.height != height) {
                bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmapBuffer = bitmap
            }

            val plane = imageProxy.planes[0]
            val buffer = plane.buffer
            buffer.rewind()

            if (plane.rowStride == width * 4) {
                bitmap.copyPixelsFromBuffer(buffer)
            } else {
                val rowStride = plane.rowStride
                val widthBytes = width * 4
                var rowBuffer = rowScratchBuffer
                if (rowBuffer == null || rowBuffer.size != widthBytes) {
                    rowBuffer = ByteArray(widthBytes)
                    rowScratchBuffer = rowBuffer
                }
                val neededCapacity = widthBytes * height
                var tempBuffer = strideDirectBuffer
                if (tempBuffer == null || tempBuffer.capacity() != neededCapacity) {
                    tempBuffer = ByteBuffer.allocateDirect(neededCapacity)
                    strideDirectBuffer = tempBuffer
                }
                tempBuffer.clear()
                for (row in 0 until height) {
                    buffer.position(row * rowStride)
                    buffer.get(rowBuffer, 0, widthBytes)
                    tempBuffer.put(rowBuffer)
                }
                tempBuffer.rewind()
                bitmap.copyPixelsFromBuffer(tempBuffer)
            }

            val rotDegFloat = rotationDegrees.toFloat()
            val isRotated = (rotationDegrees == 90 || rotationDegrees == 270)
            val rotatedW = if (isRotated) height else width
            val rotatedH = if (isRotated) width else height

            val matrix = Matrix().apply {
                postRotate(rotDegFloat)
                postScale(-1f, 1f, rotatedW / 2f, rotatedH / 2f)
            }

            val transformedBitmap = Bitmap.createBitmap(
                bitmap,
                0,
                0,
                width,
                height,
                matrix,
                false
            )

            trackingStateHolder.updateImageDimensions(
                transformedBitmap.width,
                transformedBitmap.height
            )

            framesAnalyzedCount++

            val timestampMs = if (now <= lastTimestampMs) lastTimestampMs + 1 else now
            lastTimestampMs = timestampMs
            lastSubmitMs = now

            currentHelper.detectAsync(
                bitmap = transformedBitmap,
                rotationDegrees = rotationDegrees,
                analysisRes = "${width}x${height}",
                timestampMs = timestampMs,
                framesAnalyzed = framesAnalyzedCount
            )
        } finally {
            imageProxy.close()
        }
    }
}
