package com.delata.nohands.action

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.delata.nohands.gesture.SwipeDirection
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AccessibilityService that injects cross-app vertical swipe gestures via dispatchGesture.
 */
class NoHandsAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "NH_ACTION"
        private const val SWIPE_DURATION_MS = 220L

        @Volatile
        var instance: NoHandsAccessibilityService? = null
            private set
    }

    private val gestureInFlight = AtomicBoolean(false)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.d(TAG, "accessibility service connected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) {
            instance = null
        }
        gestureInFlight.set(false)
        Log.d(TAG, "accessibility service unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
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
     * Dispatches a vertical swipe gesture at x = 50% of screen width.
     * UP (NEXT) moves finger from 72% to 28% height; DOWN (PREV) moves from 28% to 72% height.
     * Drops the request if another gesture is already in flight.
     */
    fun performSwipe(direction: SwipeDirection) {
        if (!gestureInFlight.compareAndSet(false, true)) {
            Log.d(TAG, "gesture dropped (in flight) dir=$direction")
            return
        }

        val dm = resources.displayMetrics
        val x = dm.widthPixels * 0.5f
        val (startY, endY) = when (direction) {
            SwipeDirection.UP -> (dm.heightPixels * 0.72f) to (dm.heightPixels * 0.28f)
            SwipeDirection.DOWN -> (dm.heightPixels * 0.28f) to (dm.heightPixels * 0.72f)
        }

        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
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
        if (!dispatched) {
            gestureInFlight.set(false)
            Log.d(TAG, "dispatchGesture returned false dir=$direction")
        }
    }
}
