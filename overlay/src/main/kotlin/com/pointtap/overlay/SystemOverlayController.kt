package com.pointtap.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import com.pointtap.actions.OverlayHost
import com.pointtap.actions.PointTapAccessibilityService

/**
 * Manages a full-display, non-touchable `TYPE_ACCESSIBILITY_OVERLAY` window anchored to
 * the [PointTapAccessibilityService] token so injected taps pass straight through.
 */
object SystemOverlayController : OverlayHost {

    private const val TAG = "SystemOverlayController"
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var attachedService: PointTapAccessibilityService? = null

    private var windowManager: WindowManager? = null
    private var cursorView: PointerCursorView? = null
    private var isAdded = false
    private var latestState = OverlayCursorState()

    override fun attach(service: PointTapAccessibilityService) {
        runOnMain {
            if (attachedService === service && isAdded) return@runOnMain
            detachInternal()
            attachedService = service
            windowManager = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            showInternal()
        }
    }

    override fun detach() {
        runOnMain {
            detachInternal()
        }
    }

    fun updateCursor(state: OverlayCursorState) {
        latestState = state
        runOnMain {
            if (!isAdded && attachedService != null && (state.visible || state.rippleSequence > 0)) {
                showInternal()
            }
            cursorView?.update(state)
        }
    }

    fun hideCursor() {
        latestState = OverlayCursorState(visible = false)
        runOnMain {
            cursorView?.update(latestState)
        }
    }

    fun refreshBounds() {
        runOnMain {
            val wm = windowManager ?: return@runOnMain
            val view = cursorView ?: return@runOnMain
            if (!isAdded || !view.isAttachedToWindow) return@runOnMain
            try {
                val lp = buildLayoutParams(wm)
                wm.updateViewLayout(view, lp)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to update overlay layout on rotation", t)
            }
        }
    }

    /**
     * Returns the full physical display size in pixels matching `dispatchGesture` coordinate space.
     */
    fun getDisplayBoundsPx(fallbackContext: Context): Pair<Int, Int> {
        val wm = windowManager ?: fallbackContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            bounds.width().coerceAtLeast(1) to bounds.height().coerceAtLeast(1)
        } else {
            val point = Point()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealSize(point)
            point.x.coerceAtLeast(1) to point.y.coerceAtLeast(1)
        }
    }

    private fun showInternal() {
        val service = attachedService ?: return
        val wm = windowManager ?: return
        if (isAdded) return
        try {
            val view = PointerCursorView(service).also { it.update(latestState) }
            val lp = buildLayoutParams(wm)
            wm.addView(view, lp)
            cursorView = view
            isAdded = true
            Log.i(TAG, "Accessibility overlay window added (${lp.width}x${lp.height})")
        } catch (t: Throwable) {
            Log.e(TAG, "Could not add TYPE_ACCESSIBILITY_OVERLAY", t)
            cursorView = null
            isAdded = false
        }
    }

    private fun detachInternal() {
        val view = cursorView
        val wm = windowManager
        if (isAdded && view != null && wm != null) {
            try {
                if (view.isAttachedToWindow) {
                    wm.removeViewImmediate(view)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Error removing overlay view", t)
            }
        }
        cursorView = null
        windowManager = null
        attachedService = null
        isAdded = false
    }

    private fun buildLayoutParams(wm: WindowManager): WindowManager.LayoutParams {
        val (w, h) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val p = Point()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealSize(p)
            p.x to p.y
        }

        val flags = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        return WindowManager.LayoutParams(
            w,
            h,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}
