package com.delata.nohands.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.delata.nohands.vision.HandLandmarkerHelper
import com.delata.nohands.vision.TrackingStateHolder
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue

/**
 * CameraX ImageAnalysis.Analyzer that converts RGBA_8888 ImageProxy to an upright,
 * mirrored Bitmap and feeds it to HandLandmarkerHelper.
 *
 * Uses a bounded reusable Bitmap pool (zero per-frame native allocation churn),
 * drops frames when MediaPipe already has work queued, caps background active tracking
 * at ~15 fps, and throttles idle background polling (~4.5 fps) after 2.5 seconds
 * without a hand.
 */
class CameraAnalyzer(
    initialHelper: HandLandmarkerHelper?,
    private val trackingStateHolder: TrackingStateHolder
) : ImageAnalysis.Analyzer {

    companion object {
        private const val IDLE_TIMEOUT_MS = 2500L
        private const val IDLE_FRAME_INTERVAL_MS = 220L
        private const val ACTIVE_BG_FRAME_INTERVAL_MS = 66L
        private const val PREVIEW_FRAME_INTERVAL_MS = 50L
        private const val MAX_PENDING_INFERENCE = 2
        private const val BITMAP_POOL_CAPACITY = 4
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

    private val transformedPool = ArrayBlockingQueue<Bitmap>(BITMAP_POOL_CAPACITY)
    private val transformCanvas = Canvas()
    private val cachedMatrix = Matrix()
    private var cachedMatrixKey: Triple<Int, Int, Int>? = null
    @Volatile private var poolWidth: Int = 0
    @Volatile private var poolHeight: Int = 0

    private fun acquireTransformedBitmap(w: Int, h: Int): Bitmap {
        if (poolWidth != w || poolHeight != h) {
            poolWidth = w
            poolHeight = h
            while (true) {
                val stale = transformedPool.poll() ?: break
                try {
                    if (!stale.isRecycled) stale.recycle()
                } catch (_: Exception) {}
            }
        }
        while (true) {
            val candidate = transformedPool.poll() ?: break
            if (!candidate.isRecycled && candidate.width == w && candidate.height == h) {
                return candidate
            }
            try {
                if (!candidate.isRecycled) candidate.recycle()
            } catch (_: Exception) {}
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    }

    private fun releaseTransformedBitmap(bitmap: Bitmap) {
        if (bitmap.isRecycled) return
        if (bitmap.width == poolWidth && bitmap.height == poolHeight && transformedPool.offer(bitmap)) {
            return
        }
        try {
            bitmap.recycle()
        } catch (_: Exception) {}
    }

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
            }

            if (currentHelper.pendingFrameCount >= MAX_PENDING_INFERENCE) {
                return
            }

            val minIntervalMs = when {
                isPreviewVisible -> PREVIEW_FRAME_INTERVAL_MS
                adaptiveIdleEnabled && (now - lastHandSeenMs > IDLE_TIMEOUT_MS) -> IDLE_FRAME_INTERVAL_MS
                else -> ACTIVE_BG_FRAME_INTERVAL_MS
            }
            if (lastSubmitMs != 0L && (now - lastSubmitMs < minIntervalMs)) {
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

            val isRotated = (rotationDegrees == 90 || rotationDegrees == 270)
            val rotatedW = if (isRotated) height else width
            val rotatedH = if (isRotated) width else height

            val matrixKey = Triple(width, height, rotationDegrees)
            if (cachedMatrixKey != matrixKey) {
                cachedMatrixKey = matrixKey
                cachedMatrix.reset()
                cachedMatrix.postTranslate(-width / 2f, -height / 2f)
                cachedMatrix.postRotate(rotationDegrees.toFloat())
                cachedMatrix.postScale(-1f, 1f)
                cachedMatrix.postTranslate(rotatedW / 2f, rotatedH / 2f)
            }

            val transformedBitmap = acquireTransformedBitmap(rotatedW, rotatedH)
            transformCanvas.setBitmap(transformedBitmap)
            transformCanvas.drawBitmap(bitmap, cachedMatrix, null)
            transformCanvas.setBitmap(null)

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
                framesAnalyzed = framesAnalyzedCount,
                onBitmapReleased = ::releaseTransformedBitmap
            )
        } finally {
            imageProxy.close()
        }
    }
}
