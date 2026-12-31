package com.pointtap.actions

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.util.Log
import android.view.accessibility.AccessibilityEvent

/**
 * Dispatches synthetic touch gestures and global actions without ever reading screen content.
 * Configured with `android:canRetrieveWindowContent="false"` and `android:canPerformGestures="true"`.
 */
class PointTapAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "PointTap AccessibilityService connected")
        AccessibilityServiceBridge.onServiceConnected(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally ignored: PointTap does not read screen content.
    }

    override fun onInterrupt() {
        // No continuous speech/feedback streams held.
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        Log.i(TAG, "PointTap AccessibilityService unbound")
        AccessibilityServiceBridge.onServiceDisconnected(this)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        AccessibilityServiceBridge.onServiceDisconnected(this)
        super.onDestroy()
    }

    fun dispatchTap(xPx: Float, yPx: Float, screenWidthPx: Float, screenHeightPx: Float): Boolean {
        val safeX = xPx.coerceIn(1f, (screenWidthPx - 1f).coerceAtLeast(1f))
        val safeY = yPx.coerceIn(1f, (screenHeightPx - 1f).coerceAtLeast(1f))
        val path = Path().apply {
            moveTo(safeX, safeY)
            lineTo(safeX, safeY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, TAP_DURATION_MS)
        return dispatchSafe(stroke)
    }

    fun dispatchLongPress(xPx: Float, yPx: Float, screenWidthPx: Float, screenHeightPx: Float): Boolean {
        val safeX = xPx.coerceIn(1f, (screenWidthPx - 1f).coerceAtLeast(1f))
        val safeY = yPx.coerceIn(1f, (screenHeightPx - 1f).coerceAtLeast(1f))
        val path = Path().apply {
            moveTo(safeX, safeY)
            lineTo(safeX, safeY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, LONG_PRESS_DURATION_MS)
        return dispatchSafe(stroke)
    }

    /**
     * Dispatches a directional swipe starting away from screen edges so Android system
     * navigation gestures (back edge swipe, home bar) are not accidentally triggered.
     */
    fun dispatchSwipe(
        dxSign: Int,
        dySign: Int,
        screenWidthPx: Float,
        screenHeightPx: Float,
        edgeMarginPx: Float,
    ): Boolean {
        val safeMarginX = edgeMarginPx.coerceAtMost(screenWidthPx * 0.22f)
        val safeMarginY = edgeMarginPx.coerceAtMost(screenHeightPx * 0.22f)
        val centerX = screenWidthPx / 2f
        val centerY = screenHeightPx / 2f
        val halfSpanX = (screenWidthPx * 0.26f).coerceAtMost((screenWidthPx / 2f) - safeMarginX).coerceAtLeast(40f)
        val halfSpanY = (screenHeightPx * 0.22f).coerceAtMost((screenHeightPx / 2f) - safeMarginY).coerceAtLeast(40f)

        // Note: scrolling down moves the finger UP across the screen (and vice versa).
        val startX: Float
        val endX: Float
        val startY: Float
        val endY: Float
        when {
            dySign > 0 -> { // Scroll down -> swipe finger upward
                startX = centerX
                endX = centerX
                startY = (centerY + halfSpanY).coerceIn(safeMarginY, screenHeightPx - safeMarginY)
                endY = (centerY - halfSpanY).coerceIn(safeMarginY, screenHeightPx - safeMarginY)
            }
            dySign < 0 -> { // Scroll up -> swipe finger downward
                startX = centerX
                endX = centerX
                startY = (centerY - halfSpanY).coerceIn(safeMarginY, screenHeightPx - safeMarginY)
                endY = (centerY + halfSpanY).coerceIn(safeMarginY, screenHeightPx - safeMarginY)
            }
            dxSign > 0 -> { // Swipe right -> move finger left-to-right or reveal right
                startX = (centerX + halfSpanX).coerceIn(safeMarginX, screenWidthPx - safeMarginX)
                endX = (centerX - halfSpanX).coerceIn(safeMarginX, screenWidthPx - safeMarginX)
                startY = centerY
                endY = centerY
            }
            else -> {
                startX = (centerX - halfSpanX).coerceIn(safeMarginX, screenWidthPx - safeMarginX)
                endX = (centerX + halfSpanX).coerceIn(safeMarginX, screenWidthPx - safeMarginX)
                startY = centerY
                endY = centerY
            }
        }

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, SWIPE_DURATION_MS)
        return dispatchSafe(stroke)
    }

    fun dispatchDragSegment(
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        screenWidthPx: Float,
        screenHeightPx: Float,
    ): Boolean {
        val sx = fromX.coerceIn(1f, (screenWidthPx - 1f).coerceAtLeast(1f))
        val sy = fromY.coerceIn(1f, (screenHeightPx - 1f).coerceAtLeast(1f))
        val ex = toX.coerceIn(1f, (screenWidthPx - 1f).coerceAtLeast(1f))
        val ey = toY.coerceIn(1f, (screenHeightPx - 1f).coerceAtLeast(1f))
        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, DRAG_DURATION_MS)
        return dispatchSafe(stroke)
    }

    fun performBackAction(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun performHomeAction(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun performRecentsAction(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)

    private fun dispatchSafe(stroke: GestureDescription.StrokeDescription): Boolean {
        return try {
            val gesture = GestureDescription.Builder()
                .addStroke(stroke)
                .build()
            dispatchGesture(gesture, null, null)
        } catch (t: Throwable) {
            Log.w(TAG, "dispatchGesture failed", t)
            false
        }
    }

    private companion object {
        const val TAG = "PointTapA11yService"
        const val TAP_DURATION_MS = 55L
        const val LONG_PRESS_DURATION_MS = 620L
        const val SWIPE_DURATION_MS = 260L
        const val DRAG_DURATION_MS = 380L
    }
}
