package com.delata.nohands.gesture

import android.util.Log
import com.delata.nohands.vision.NormalizedPoint
import com.delata.nohands.vision.Point3D
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Thread-safe holder for gesture recognition state, exposing a StateFlow of debug metrics,
 * session swipe count, and a SharedFlow of emitted swipe events.
 *
 * Synchronizes [detector] calls because MediaPipe LIVE_STREAM delivers results across worker threads.
 */
class GestureStateHolder(
    private val detector: IndexFlickDetector = IndexFlickDetector(
        log = { Log.d(TAG, it) }
    )
) {
    companion object {
        private const val TAG = "NoHands"
    }

    private val lock = Any()
    private var lastTimestampMs: Long = Long.MIN_VALUE

    private val _debugState = MutableStateFlow(GestureDebug())
    val debugState: StateFlow<GestureDebug> = _debugState.asStateFlow()

    private val _swipeEvents = MutableSharedFlow<SwipeEvent>(extraBufferCapacity = 64)
    val swipeEvents: SharedFlow<SwipeEvent> = _swipeEvents.asSharedFlow()

    private val _sessionSwipeCount = MutableStateFlow(0)
    val sessionSwipeCount: StateFlow<Int> = _sessionSwipeCount.asStateFlow()

    fun updateConfig(config: IndexFlickConfig) {
        synchronized(lock) {
            detector.updateConfig(config)
        }
    }

    /**
     * Processes landmark results from MediaPipe result threads.
     * Drops out-of-order frames so velocity and state machine remain monotonic.
     */
    fun onFrame(
        timestampMs: Long,
        landmarks: List<NormalizedPoint>?,
        worldLandmarks: List<Point3D>? = null,
        aspect: Float = 0.75f
    ) {
        val event: SwipeEvent?
        val snapshot: GestureDebug
        synchronized(lock) {
            if (timestampMs <= lastTimestampMs) {
                return
            }
            lastTimestampMs = timestampMs
            event = detector.onFrame(timestampMs, landmarks, worldLandmarks, aspect)
            snapshot = detector.getDebugSnapshot()
        }
        _debugState.value = snapshot

        if (event != null) {
            Log.d(
                TAG,
                String.format(
                    Locale.US,
                    "SWIPE %s disp=%.2f peak=%.2f dur=%dms",
                    event.direction.name,
                    event.displacement,
                    event.peakSpeed,
                    event.durationMs
                )
            )
            _sessionSwipeCount.value = _sessionSwipeCount.value + 1
            _swipeEvents.tryEmit(event)
        }
    }

    /**
     * Resets detector state (e.g., when tracking is paused, stopped, or delegate toggled).
     */
    fun reset() {
        val snapshot: GestureDebug
        synchronized(lock) {
            lastTimestampMs = Long.MIN_VALUE
            detector.reset()
            snapshot = detector.getDebugSnapshot()
        }
        _debugState.value = snapshot
    }

    fun resetSessionCount() {
        _sessionSwipeCount.value = 0
    }
}
