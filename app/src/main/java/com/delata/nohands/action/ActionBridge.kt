package com.delata.nohands.action

import android.util.Log
import com.delata.nohands.gesture.SwipeEvent

/**
 * Bridges recognized SwipeEvents to NoHandsAccessibilityService gesture execution.
 */
object ActionBridge {

    private const val TAG = "NH_ACTION"

    fun dispatch(event: SwipeEvent) {
        val service = NoHandsAccessibilityService.instance
        if (service == null) {
            Log.d(TAG, "NH_ACTION service not enabled")
            return
        }
        service.performSwipe(event.direction)
    }
}
