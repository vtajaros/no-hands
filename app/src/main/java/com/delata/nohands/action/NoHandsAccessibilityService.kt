package com.delata.nohands.action

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.delata.nohands.gesture.SwipeDirection
import com.delata.nohands.settings.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AccessibilityService that injects cross-app vertical swipe gestures via dispatchGesture.
 */
class NoHandsAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "NH_ACTION"
        private const val SWIPE_DURATION_MS = 220L
        private val TIKTOK_PACKAGES = setOf(
            "com.ss.android.ugc.trill",
            "com.zhiliaoapp.musically",
            "com.zhiliaoapp.musically.go",
            "com.ss.android.ugc.trill.go"
        )
        private const val REWARDS_PENDANT_ID_SUFFIX = ":id/touchpoint_normal_pendant"
        private const val REWARDS_CHECK_MIN_INTERVAL_MS = 1000L
        private const val REWARDS_SESSION_WINDOW_MS = 15_000L
        private const val REWARDS_REENTRY_GAP_MS = 5000L
        private const val PENDANT_MAX_DEPTH = 6

        @Volatile
        var instance: NoHandsAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        /**
         * Returns true when [child*] bounds represent a compact clickable close (`X`) button
         * in the upper half of the floating TikTok rewards pendant (never the pendant container
         * or main gift icon).
         */
        internal fun isPendantCloseCandidate(
            pendantLeft: Int,
            pendantTop: Int,
            pendantRight: Int,
            pendantBottom: Int,
            childLeft: Int,
            childTop: Int,
            childRight: Int,
            childBottom: Int
        ): Boolean {
            val pendantW = pendantRight - pendantLeft
            val pendantH = pendantBottom - pendantTop
            val childW = childRight - childLeft
            val childH = childBottom - childTop
            if (pendantW <= 0 || pendantH <= 0 || childW <= 0 || childH <= 0) {
                return false
            }
            if (childW > pendantW * 0.60f || childH > pendantH * 0.60f) {
                return false
            }
            val childCenterY = (childTop + childBottom) * 0.5f
            val pendantCenterY = (pendantTop + pendantBottom) * 0.5f
            return childCenterY <= pendantCenterY
        }
    }

    private val gestureInFlight = AtomicBoolean(false)
    private var activeTikTokPkg: String? = null
    private var rewardsWindowStartMs: Long = 0L
    private var lastTikTokEventMs: Long = 0L
    private var lastRewardsCheckMs: Long = 0L
    private var rewardsDismissedInSession: Boolean = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        SettingsRepository.init(applicationContext)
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
        if (event == null) return
        if (!SettingsRepository.settings.value.autoDismissTikTokRewards) return

        val pkg = event.packageName?.toString() ?: return
        if (pkg !in TIKTOK_PACKAGES) return

        val now = SystemClock.uptimeMillis()
        val isNewSession = pkg != activeTikTokPkg ||
            (now - lastTikTokEventMs > REWARDS_REENTRY_GAP_MS) ||
            (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                event.className?.toString()?.contains("MainActivity", ignoreCase = true) == true)
        if (isNewSession) {
            activeTikTokPkg = pkg
            rewardsWindowStartMs = now
            rewardsDismissedInSession = false
        }
        lastTikTokEventMs = now

        if (rewardsDismissedInSession || (now - rewardsWindowStartMs > REWARDS_SESSION_WINDOW_MS)) {
            return
        }
        if (now - lastRewardsCheckMs < REWARDS_CHECK_MIN_INTERVAL_MS) {
            return
        }
        lastRewardsCheckMs = now
        if (tryDismissTikTokRewardsPendant(pkg)) {
            rewardsDismissedInSession = true
        }
    }

    private fun tryDismissTikTokRewardsPendant(pkg: String): Boolean {
        val root = rootInActiveWindow ?: return false
        try {
            val pendants = root.findAccessibilityNodeInfosByViewId(pkg + REWARDS_PENDANT_ID_SUFFIX)
            if (pendants.isNullOrEmpty()) return false

            var dismissed = false
            try {
                for (pendant in pendants) {
                    if (dismissed) break
                    val pendantRect = Rect()
                    pendant.getBoundsInScreen(pendantRect)
                    if (pendantRect.width() <= 0 || pendantRect.height() <= 0) continue

                    val bestClose = findPendantCloseButton(pendant, pendantRect)
                    if (bestClose != null) {
                        val (closeNode, closeRect) = bestClose
                        try {
                            val clicked = closeNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                            if (clicked) {
                                dismissed = true
                            }
                            Log.d(
                                TAG,
                                "auto-dismissed TikTok rewards pendant pkg=$pkg clicked=$clicked bounds=$closeRect"
                            )
                        } finally {
                            safeRecycle(closeNode)
                        }
                    }
                }
            } finally {
                for (pendant in pendants) {
                    safeRecycle(pendant)
                }
            }
            return dismissed
        } catch (e: Exception) {
            Log.d(TAG, "rewards pendant check error: ${e.message}")
            return false
        } finally {
            safeRecycle(root)
        }
    }

    private fun findPendantCloseButton(
        pendant: AccessibilityNodeInfo,
        pendantRect: Rect
    ): Pair<AccessibilityNodeInfo, Rect>? {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.addLast(pendant to 0)

        var bestNode: AccessibilityNodeInfo? = null
        var bestRect: Rect? = null
        var bestRight = Int.MIN_VALUE

        try {
            while (queue.isNotEmpty()) {
                val (node, depth) = queue.removeFirst()
                var keptAsBest = false

                if (depth > 0 && node.isVisibleToUser && node.isEnabled && node.isClickable) {
                    val childRect = Rect()
                    node.getBoundsInScreen(childRect)
                    if (isPendantCloseCandidate(
                            pendantLeft = pendantRect.left,
                            pendantTop = pendantRect.top,
                            pendantRight = pendantRect.right,
                            pendantBottom = pendantRect.bottom,
                            childLeft = childRect.left,
                            childTop = childRect.top,
                            childRight = childRect.right,
                            childBottom = childRect.bottom
                        ) && childRect.right > bestRight
                    ) {
                        bestNode?.let { safeRecycle(it) }
                        bestNode = node
                        bestRect = childRect
                        bestRight = childRect.right
                        keptAsBest = true
                    }
                }

                if (depth < PENDANT_MAX_DEPTH) {
                    val count = node.childCount
                    for (i in 0 until count) {
                        val child = node.getChild(i)
                        if (child != null) {
                            queue.addLast(child to (depth + 1))
                        }
                    }
                }

                if (depth > 0 && !keptAsBest) {
                    safeRecycle(node)
                }
            }
        } catch (e: Exception) {
            bestNode?.let { safeRecycle(it) }
            bestNode = null
            bestRect = null
            throw e
        } finally {
            while (queue.isNotEmpty()) {
                val (rem, remDepth) = queue.removeFirst()
                if (remDepth > 0 && rem !== bestNode) {
                    safeRecycle(rem)
                }
            }
        }

        val node = bestNode ?: return null
        val rect = bestRect ?: run {
            safeRecycle(node)
            return null
        }
        return node to rect
    }

    @Suppress("DEPRECATION")
    private fun safeRecycle(node: AccessibilityNodeInfo) {
        try {
            node.recycle()
        } catch (_: Exception) {}
    }

    override fun onInterrupt() {
        // No ongoing feedback to interrupt.
    }

    /**
     * Dispatches a vertical swipe gesture across the clean center canvas of the physical screen,
     * tuned for TikTok (avoiding bottom caption/seekbar/nav bar and top tabs/right action buttons).
     *
     * - UP (NEXT video): (50% w, 68% h) -> (50% w, 22% h), 220 ms
     * - DOWN (PREV video): (50% w, 28% h) -> (50% w, 74% h), 220 ms
     *
     * Drops the request if another gesture is already in flight.
     */
    fun performSwipe(direction: SwipeDirection) {
        if (!gestureInFlight.compareAndSet(false, true)) {
            Log.d(TAG, "gesture dropped (in flight) dir=$direction")
            return
        }

        val (w, h) = getRealScreenSize()
        val x = w * 0.50f
        val (startY, endY) = when (direction) {
            SwipeDirection.UP -> (h * 0.68f) to (h * 0.22f)
            SwipeDirection.DOWN -> (h * 0.28f) to (h * 0.74f)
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
