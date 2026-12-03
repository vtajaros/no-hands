package com.delata.nohands.action

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.delata.nohands.gesture.SwipeDirection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AccessibilityService that injects cross-app vertical swipe gestures via dispatchGesture.
 */
class NoHandsAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "NH_ACTION"
        private const val SWIPE_DURATION_MS = 140L

        @Volatile
        var instance: NoHandsAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()
    }

    private val gestureInFlight = AtomicBoolean(false)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
        Log.d(TAG, "accessibility service connected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) {
            instance = null
            _isConnected.value = false
        }
        gestureInFlight.set(false)
        Log.d(TAG, "accessibility service unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            _isConnected.value = false
        }
        gestureInFlight.set(false)
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // No event types subscribed; nothing to handle.
    }

    override fun onInterrupt() {
        // No ongoing feedback to interrupt.
    }

    /**
     * Dispatches a vertical swipe gesture across the center region of the physical screen.
     *
     * - UP (NEXT video): (45% w, 78% h) -> (45% w, 12% h)
     * - DOWN (PREV video): (45% w, 22% h) -> (45% w, 82% h)
     *
     * Drops the request if another gesture is already in flight.
     */
    fun performSwipe(direction: SwipeDirection) {
        if (!gestureInFlight.compareAndSet(false, true)) {
            Log.d(TAG, "gesture dropped (in flight) dir=$direction")
            return
        }

        val (w, h) = getRealScreenSize()
        val x = w * 0.45f
        val (startY, endY) = when (direction) {
            SwipeDirection.UP -> (h * 0.78f) to (h * 0.12f)
            SwipeDirection.DOWN -> (h * 0.22f) to (h * 0.82f)
        }
        val startX = x
        val endX = x

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }

        val stroke = GestureDescription.StrokeDescription(path, 0L, SWIPE_DURATION_MS)
        val gesture = GestureDescription.Builder()
            .addStroke(stroke)
            .build()

        val callback = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                gestureInFlight.set(false)
                Log.d(TAG, "gesture completed dir=$direction")
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                gestureInFlight.set(false)
                Log.d(TAG, "gesture cancelled dir=$direction")
            }
        }

        val dispatched = dispatchGesture(gesture, callback, null)
        if (dispatched) {
            Log.d(
                TAG,
                "gesture dispatched dir=$direction screen=${w.toInt()}x${h.toInt()} (${startX.toInt()},${startY.toInt()})->(${endX.toInt()},${endY.toInt()}) dur=${SWIPE_DURATION_MS}ms"
            )
        } else {
            gestureInFlight.set(false)
            Log.d(TAG, "dispatchGesture returned false dir=$direction")
        }
    }

    private fun getRealScreenSize(): Pair<Float, Float> {
        val wm = getSystemService(WindowManager::class.java)
        if (wm != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = wm.maximumWindowMetrics.bounds
                if (bounds.width() > 0 && bounds.height() > 0) {
                    return bounds.width().toFloat() to bounds.height().toFloat()
                }
            } else {
                @Suppress("DEPRECATION")
                val realDm = DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay?.getRealMetrics(realDm)
                if (realDm.widthPixels > 0 && realDm.heightPixels > 0) {
                    return realDm.widthPixels.toFloat() to realDm.heightPixels.toFloat()
                }
            }
        }
        val dm = resources.displayMetrics
        return dm.widthPixels.toFloat() to dm.heightPixels.toFloat()
    }
}
