package com.delata.nohands.vision

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.delata.nohands.gesture.GestureStateHolder
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Helper to manage MediaPipe HandLandmarker in LIVE_STREAM mode.
 * Supports dynamic CPU / GPU delegates and diagnostic logging.
 */
class HandLandmarkerHelper(
    private val context: Context,
    private val trackingStateHolder: TrackingStateHolder,
    private val gestureStateHolder: GestureStateHolder,
    val delegate: Delegate = Delegate.CPU
) {
    companion object {
        private const val TAG = "NoHands"
        private const val MODEL_NAME = "hand_landmarker.task"

        private const val MIN_HAND_DETECTION_CONFIDENCE = 0.5f
        private const val MIN_HAND_PRESENCE_CONFIDENCE = 0.5f
        private const val MIN_TRACKING_CONFIDENCE = 0.5f

        // Plausible 3D world-landmark geometry ranges (meters / ratios relative to palm)
        private const val PALM_MIN_M = 0.06f
        private const val PALM_MAX_M = 0.14f
        private const val KNUCKLE_MIN_RATIO = 0.28f
        private const val KNUCKLE_MAX_RATIO = 1.5f
        private const val MCP_MIN_RATIO = 0.55f
        private const val MCP_MAX_RATIO = 1.35f
        private const val DIAG_MIN_RATIO = 1.15f
        private const val DIAG_MAX_RATIO = 3.8f
    }

    private val closeLock = Any()
    private var handLandmarker: HandLandmarker? = null
    @Volatile private var isClosed = false
    private var hasLoggedFirstResult = false
    private val frameStartTimes = ConcurrentHashMap<Long, Long>()
    private val frameBitmaps = ConcurrentHashMap<Long, Bitmap>()
    private val bitmapReleaseCallbacks = ConcurrentHashMap<Long, (Bitmap) -> Unit>()
    private val framesSubmitted = AtomicLong(0L)
    private val resultsReceived = AtomicLong(0L)
    private val resultTimestamps = ArrayDeque<Long>()

    val pendingFrameCount: Int
        get() = frameBitmaps.size

    private var lastLogTimeMs = 0L
    private var lastPruneLogTimeMs = 0L
    private var lastHandqLogTimeMs = 0L
    private var lastImplausibleHandqLogTimeMs = 0L
    @Volatile private var latestRotationDegrees = 0
    @Volatile private var latestRotatedWidth = 0
    @Volatile private var latestRotatedHeight = 0
    @Volatile private var latestAnalysisRes = "N/A"
    @Volatile private var latestFramesAnalyzed = 0L

    @Volatile var overlaySizePx: String = "N/A"
    @Volatile var previewViewSizePx: String = "N/A"
    @Volatile var previewResolution: String = "N/A"

    init {
        setupHandLandmarker()
    }

    private fun setupHandLandmarker() {
        val startTime = SystemClock.uptimeMillis()
        Log.d(
            TAG,
            "helper create start delegate=${delegate.name} thread=${Thread.currentThread().name} conf=[det=$MIN_HAND_DETECTION_CONFIDENCE,pres=$MIN_HAND_PRESENCE_CONFIDENCE,track=$MIN_TRACKING_CONFIDENCE]"
        )
        try {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath(MODEL_NAME)
                .setDelegate(delegate)
                .build()

            val options = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.LIVE_STREAM)
                .setNumHands(1)
                .setMinHandDetectionConfidence(MIN_HAND_DETECTION_CONFIDENCE)
                .setMinHandPresenceConfidence(MIN_HAND_PRESENCE_CONFIDENCE)
                .setMinTrackingConfidence(MIN_TRACKING_CONFIDENCE)
                .setResultListener { result: HandLandmarkerResult, input: MPImage ->
                    val timestampMs = result.timestampMs()
                    try {
                        if (!isClosed) {
                            handleResult(result)
                        }
                    } finally {
                        try {
                            input.close()
                        } catch (_: Exception) {}
                        releaseFrameResourcesUpTo(timestampMs)
                    }
                }
                .setErrorListener { error: RuntimeException ->
                    if (!isClosed) {
                        Log.d(TAG, "onError: HandLandmarker runtime error: ${error.message}")
                        trackingStateHolder.updateResults(
                            isHandPresent = false,
                            landmarks = emptyList(),
                            inferenceTimeMs = 0L
                        )
                        gestureStateHolder.onFrame(SystemClock.uptimeMillis(), null)
                    }
                }
                .build()

            handLandmarker = HandLandmarker.createFromOptions(context, options)
            val tookMs = SystemClock.uptimeMillis() - startTime
            Log.d(
                TAG,
                "helper create done delegate=${delegate.name} thread=${Thread.currentThread().name} took=${tookMs}ms"
            )
        } catch (e: Exception) {
            val tookMs = SystemClock.uptimeMillis() - startTime
            if (delegate == Delegate.GPU) {
                // Rethrow so caller can catch, log "GPU delegate failed: <message>", and fall back to CPU
                throw e
            } else {
                Log.d(TAG, "onError: Failed to create HandLandmarker (took=${tookMs}ms): ${e.message}")
            }
        }
    }

    /**
     * Submits an already-rotated, upright, mirrored bitmap to MediaPipe asynchronously
     * without ImageProcessingOptions. Safe against concurrent or post-close calls.
     */
    fun detectAsync(
        bitmap: Bitmap,
        rotationDegrees: Int,
        analysisRes: String,
        timestampMs: Long,
        framesAnalyzed: Long,
        onBitmapReleased: ((Bitmap) -> Unit)? = null
    ) {
        synchronized(closeLock) {
            if (isClosed) {
                if (onBitmapReleased != null) {
                    try { onBitmapReleased(bitmap) } catch (_: Exception) { recycleBitmapSafely(bitmap) }
                } else {
                    recycleBitmapSafely(bitmap)
                }
                return
            }

            val landmarker = handLandmarker
            if (landmarker == null) {
                if (onBitmapReleased != null) {
                    try { onBitmapReleased(bitmap) } catch (_: Exception) { recycleBitmapSafely(bitmap) }
                } else {
                    recycleBitmapSafely(bitmap)
                }
                return
            }

            latestRotationDegrees = rotationDegrees
            latestRotatedWidth = bitmap.width
            latestRotatedHeight = bitmap.height
            latestAnalysisRes = analysisRes
            latestFramesAnalyzed = framesAnalyzed

            try {
                frameStartTimes[timestampMs] = SystemClock.uptimeMillis()
                frameBitmaps[timestampMs] = bitmap
                if (onBitmapReleased != null) {
                    bitmapReleaseCallbacks[timestampMs] = onBitmapReleased
                }

                if (frameBitmaps.size > 8) {
                    var pruned = false
                    for (oldestTs in frameBitmaps.keys.toList().sorted()) {
                        if (frameBitmaps.size <= 8) break
                        frameStartTimes.remove(oldestTs)
                        frameBitmaps.remove(oldestTs)?.let { bm ->
                            releaseBitmapFor(oldestTs, bm)
                            pruned = true
                        }
                    }
                    if (pruned) {
                        val now = SystemClock.uptimeMillis()
                        if (now - lastPruneLogTimeMs >= 1000L) {
                            lastPruneLogTimeMs = now
                            Log.d(TAG, "NH_MEM pruned")
                        }
                    }
                }

                val mpImage = BitmapImageBuilder(bitmap).build()
                // Detect asynchronously WITHOUT ImageProcessingOptions
                framesSubmitted.incrementAndGet()
                landmarker.detectAsync(mpImage, timestampMs)
            } catch (e: Exception) {
                frameStartTimes.remove(timestampMs)
                frameBitmaps.remove(timestampMs)?.let { bm ->
                    releaseBitmapFor(timestampMs, bm)
                } ?: bitmapReleaseCallbacks.remove(timestampMs)
                if (!isClosed) {
                    Log.d(TAG, "onError: Error in detectAsync: ${e.message}")
                    trackingStateHolder.updateResults(
                        isHandPresent = false,
                        landmarks = emptyList(),
                        inferenceTimeMs = 0L
                    )
                    gestureStateHolder.onFrame(timestampMs, null)
                }
            }
        }
    }

    private fun recycleBitmapSafely(bitmap: Bitmap) {
        try {
            if (!bitmap.isRecycled) bitmap.recycle()
        } catch (_: Exception) {}
    }

    private fun releaseBitmapFor(timestampMs: Long, bitmap: Bitmap) {
        val callback = bitmapReleaseCallbacks.remove(timestampMs)
        if (callback != null) {
            try {
                callback(bitmap)
            } catch (_: Exception) {
                recycleBitmapSafely(bitmap)
            }
        } else {
            recycleBitmapSafely(bitmap)
        }
    }

    private fun releaseFrameResourcesUpTo(timestampMs: Long) {
        frameBitmaps.remove(timestampMs)?.let { bm ->
            releaseBitmapFor(timestampMs, bm)
        }
        val staleStartKeys = frameStartTimes.keys.filter { it <= timestampMs }
        for (staleTs in staleStartKeys) {
            frameStartTimes.remove(staleTs)
        }
        val staleBitmapKeys = frameBitmaps.keys.filter { it <= timestampMs }
        for (staleTs in staleBitmapKeys) {
            frameBitmaps.remove(staleTs)?.let { bm ->
                releaseBitmapFor(staleTs, bm)
            }
        }
    }

    private fun handleResult(result: HandLandmarkerResult) {
        if (isClosed) return
        val timestampMs = result.timestampMs()
        resultsReceived.incrementAndGet()
        val startTime = frameStartTimes.remove(timestampMs)
        val inferenceTimeMs = if (startTime != null) {
            SystemClock.uptimeMillis() - startTime
        } else {
            0L
        }

        if (isClosed) return

        // Calculate result FPS (results per second) over rolling 1-second window
        val now = SystemClock.uptimeMillis()
        resultTimestamps.addLast(now)
        while (resultTimestamps.isNotEmpty() && now - resultTimestamps.first() > 1000L) {
            resultTimestamps.removeFirst()
        }
        val resultFps = resultTimestamps.size
        trackingStateHolder.updateFps(resultFps)

        val allLandmarks = result.landmarks()
        val isHandPresent = allLandmarks.isNotEmpty()

        if (!hasLoggedFirstResult) {
            hasLoggedFirstResult = true
            Log.d(TAG, "first result: handPresent=$isHandPresent, inference=${inferenceTimeMs}ms")
        }

        val normalizedPoints = if (isHandPresent) {
            allLandmarks[0].map { landmark ->
                NormalizedPoint(x = landmark.x(), y = landmark.y())
            }
        } else {
            emptyList()
        }

        val allWorldLandmarks = result.worldLandmarks()
        val worldPoints = if (isHandPresent && allWorldLandmarks.isNotEmpty() && allWorldLandmarks[0].isNotEmpty()) {
            allWorldLandmarks[0].map { landmark ->
                Point3D(x = landmark.x(), y = landmark.y(), z = landmark.z())
            }
        } else {
            emptyList()
        }

        trackingStateHolder.updateResults(
            isHandPresent = isHandPresent,
            landmarks = normalizedPoints,
            worldLandmarks = worldPoints,
            inferenceTimeMs = inferenceTimeMs
        )

        val aspect = if (latestRotatedHeight > 0 && latestRotatedWidth > 0) {
            latestRotatedWidth.toFloat() / latestRotatedHeight.toFloat()
        } else {
            0.75f
        }

        // Feed landmarks into motion detector on the analyzer/result thread
        gestureStateHolder.onFrame(
            timestampMs = timestampMs,
            landmarks = if (isHandPresent) normalizedPoints else null,
            worldLandmarks = if (isHandPresent && worldPoints.isNotEmpty()) worldPoints else null,
            aspect = aspect
        )

        if (isHandPresent && worldPoints.size >= 21) {
            logHandQualityMetrics(result, worldPoints, now)
        }

        // Once per second, log required diagnostic metrics
        if (now - lastLogTimeMs >= 1000L) {
            lastLogTimeMs = now
            val lm0Str = if (normalizedPoints.isNotEmpty()) {
                String.format(Locale.US, "(%.3f, %.3f)", normalizedPoints[0].x, normalizedPoints[0].y)
            } else {
                "None"
            }
            Log.d(
                TAG,
                "delegate=${delegate.name}, overlaySize=${overlaySizePx}, previewViewSize=${previewViewSizePx}, analysisRes=${latestAnalysisRes}, previewRes=${previewResolution}, rotationDegrees=$latestRotationDegrees, rotatedSize=${latestRotatedWidth}x${latestRotatedHeight}, landmark0=$lm0Str, resultFPS=$resultFps, inferenceMs=${inferenceTimeMs}ms, framesAnalyzed=$latestFramesAnalyzed, submitted=${framesSubmitted.get()}, received=${resultsReceived.get()}, pending=${frameBitmaps.size}"
            )
        }
    }

    private fun dist3D(a: Point3D, b: Point3D): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun logHandQualityMetrics(
        result: HandLandmarkerResult,
        worldPoints: List<Point3D>,
        nowMs: Long
    ) {
        val score = result.handedness().firstOrNull()?.firstOrNull()?.score() ?: 0f
        val wrist = worldPoints[0]
        val palm = dist3D(wrist, worldPoints[9])

        val knuckle: Float
        val mcpMin: Float
        val mcpMax: Float
        val diag: Float
        val plausible: Boolean

        if (palm > 1e-6f) {
            knuckle = dist3D(worldPoints[5], worldPoints[17]) / palm
            var minRatio = Float.POSITIVE_INFINITY
            var maxRatio = 0f
            for (mcp in intArrayOf(5, 9, 13, 17)) {
                val r = dist3D(wrist, worldPoints[mcp]) / palm
                minRatio = min(minRatio, r)
                maxRatio = max(maxRatio, r)
            }
            mcpMin = minRatio
            mcpMax = maxRatio

            var maxPairDist = 0f
            val n = worldPoints.size
            for (i in 0 until n) {
                val pi = worldPoints[i]
                for (j in i + 1 until n) {
                    val d = dist3D(pi, worldPoints[j])
                    if (d > maxPairDist) maxPairDist = d
                }
            }
            diag = maxPairDist / palm

            plausible = (palm in PALM_MIN_M..PALM_MAX_M) &&
                (knuckle in KNUCKLE_MIN_RATIO..KNUCKLE_MAX_RATIO) &&
                (mcpMin >= MCP_MIN_RATIO && mcpMax <= MCP_MAX_RATIO) &&
                (diag in DIAG_MIN_RATIO..DIAG_MAX_RATIO)
        } else {
            knuckle = 0f
            mcpMin = 0f
            mcpMax = 0f
            diag = 0f
            plausible = false
        }

        val periodicDue = (nowMs - lastHandqLogTimeMs >= 1000L)
        val implausibleDue = !plausible && (nowMs - lastImplausibleHandqLogTimeMs >= 300L)
        if (periodicDue || implausibleDue) {
            if (periodicDue) lastHandqLogTimeMs = nowMs
            if (implausibleDue) lastImplausibleHandqLogTimeMs = nowMs
            Log.d(
                TAG,
                String.format(
                    Locale.US,
                    "HANDQ score=%.2f palm=%.3f knuckle=%.2f mcpMin=%.2f mcpMax=%.2f diag=%.2f plausible=%b",
                    score, palm, knuckle, mcpMin, mcpMax, diag, plausible
                )
            )
        }
    }

    /**
     * Safely and idempotently closes the landmarker and cleans up all pending frames.
     */
    fun close() {
        val landmarkerToClose: HandLandmarker?
        synchronized(closeLock) {
            if (isClosed) {
                return
            }
            isClosed = true
            landmarkerToClose = handLandmarker
            handLandmarker = null
        }

        bitmapReleaseCallbacks.clear()
        frameStartTimes.clear()
        val bitmaps = frameBitmaps.values.toList()
        frameBitmaps.clear()
        for (bitmap in bitmaps) {
            try {
                if (!bitmap.isRecycled) {
                    bitmap.recycle()
                }
            } catch (_: Exception) {}
        }

        try {
            landmarkerToClose?.close()
        } catch (e: Exception) {
            Log.d(TAG, "onError: Error closing HandLandmarker: ${e.message}")
        }
    }
}
