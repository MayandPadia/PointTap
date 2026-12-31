package com.pointtap.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import com.pointtap.core.model.NormalizedPoint

data class OverlayCursorState(
    val visible: Boolean = false,
    val cursor: NormalizedPoint? = null,
    val isPointing: Boolean = false,
    val cursorSizeDp: Float = 32f,
    val holdProgress: Float = 0f,
    val needsRearmMove: Boolean = false,
    val modeChipText: String? = null,
    val rippleSequence: Int = 0,
    val ripplePoint: NormalizedPoint? = null,
)

/**
 * Lightweight non-touchable Canvas view drawn in a `TYPE_ACCESSIBILITY_OVERLAY` window.
 * Renders the 32 dp white ring with dark outline, centre dot, clockwise accent hold arc,
 * confirmation ripple (< 200 ms), and compact mode chip.
 */
internal class PointerCursorView(context: Context) : View(context) {

    private var state = OverlayCursorState()
    private var lastRippleSequence = 0
    private var rippleStartMs = 0L
    private var rippleOrigin: NormalizedPoint? = null

    private var lastVisibleAlpha = 0f
    private var lastDrawAtMs = 0L

    private val darkOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#E60E1116")
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#3DDC97")
    }
    private val dotOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#E60E1116")
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#3DDC97")
    }
    private val rippleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#3DDC97")
    }
    private val rippleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#3DDC97")
    }
    private val chipBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#E6171C23")
    }
    private val chipTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F4F6F8")
        textSize = sp(11f)
    }

    private val arcBounds = RectF()
    private val chipBounds = RectF()

    fun update(newState: OverlayCursorState) {
        if (newState.rippleSequence != lastRippleSequence) {
            lastRippleSequence = newState.rippleSequence
            rippleStartMs = SystemClock.uptimeMillis()
            rippleOrigin = newState.ripplePoint ?: newState.cursor
        }
        state = newState
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val now = SystemClock.uptimeMillis()
        val dt = if (lastDrawAtMs == 0L) 16L else (now - lastDrawAtMs).coerceIn(1L, 100L)
        lastDrawAtMs = now

        val targetAlpha = if (state.visible && state.cursor != null) 1f else 0f
        val step = dt / 150f
        lastVisibleAlpha = if (targetAlpha > lastVisibleAlpha) {
            (lastVisibleAlpha + step).coerceAtMost(targetAlpha)
        } else {
            (lastVisibleAlpha - step).coerceAtLeast(targetAlpha)
        }

        var needsMoreFrames = (lastVisibleAlpha != targetAlpha)

        // Draw confirmation ripple (< 200 ms).
        val rOrigin = rippleOrigin
        val rippleElapsed = if (rippleStartMs > 0L) now - rippleStartMs else Long.MAX_VALUE
        if (rOrigin != null && rippleElapsed in 0..RIPPLE_DURATION_MS) {
            val p = (rippleElapsed.toFloat() / RIPPLE_DURATION_MS).coerceIn(0f, 1f)
            val rx = rOrigin.x * w
            val ry = rOrigin.y * h
            val baseR = dp(state.cursorSizeDp / 2f)
            val radius = baseR + p * dp(32f)
            val alphaInt = ((1f - p) * 255f).toInt().coerceIn(0, 255)

            rippleFillPaint.alpha = (alphaInt * 0.25f).toInt()
            canvas.drawCircle(rx, ry, radius, rippleFillPaint)

            rippleStrokePaint.alpha = alphaInt
            rippleStrokePaint.strokeWidth = dp(4f * (1f - p * 0.5f))
            canvas.drawCircle(rx, ry, radius, rippleStrokePaint)
            needsMoreFrames = true
        }

        val cursor = state.cursor
        if (lastVisibleAlpha > 0.01f && cursor != null) {
            val cx = cursor.x * w
            val cy = cursor.y * h
            val alphaInt = (lastVisibleAlpha * 255f).toInt().coerceIn(0, 255)
            val radius = dp(state.cursorSizeDp / 2f)

            darkOutlinePaint.alpha = (alphaInt * 0.9f).toInt()
            darkOutlinePaint.strokeWidth = dp(7f)
            canvas.drawCircle(cx, cy, radius, darkOutlinePaint)

            ringPaint.color = when {
                !state.isPointing -> Color.parseColor("#FFB020")
                state.needsRearmMove -> Color.parseColor("#D0D7E0")
                else -> Color.WHITE
            }
            ringPaint.alpha = alphaInt
            ringPaint.strokeWidth = dp(3f)
            canvas.drawCircle(cx, cy, radius, ringPaint)

            if (state.holdProgress > 0.01f) {
                val arcR = radius + dp(5f)
                arcBounds.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
                arcPaint.alpha = alphaInt
                arcPaint.strokeWidth = dp(4.5f)
                canvas.drawArc(arcBounds, -90f, 360f * state.holdProgress.coerceIn(0f, 1f), false, arcPaint)
            }

            dotOutlinePaint.alpha = (alphaInt * 0.9f).toInt()
            canvas.drawCircle(cx, cy, dp(5f), dotOutlinePaint)

            dotPaint.color = if (state.isPointing && !state.needsRearmMove) {
                Color.parseColor("#3DDC97")
            } else {
                Color.WHITE
            }
            dotPaint.alpha = alphaInt
            canvas.drawCircle(cx, cy, dp(3f), dotPaint)

            val chip = state.modeChipText
            if (!chip.isNullOrBlank() && lastVisibleAlpha > 0.12f) {
                val textW = chipTextPaint.measureText(chip)
                val padH = dp(8f)
                val padV = dp(4f)
                val chipW = textW + padH * 2f
                val chipH = dp(22f)
                val preferLeft = cx + radius + dp(10f)
                val left = if (preferLeft + chipW > w - dp(8f)) {
                    (cx - radius - dp(10f) - chipW).coerceAtLeast(dp(8f))
                } else {
                    preferLeft
                }
                val top = (cy - chipH / 2f).coerceIn(dp(8f), (h - chipH - dp(8f)).coerceAtLeast(dp(8f)))
                chipBounds.set(left, top, left + chipW, top + chipH)

                chipBgPaint.alpha = (alphaInt * 0.9f).toInt()
                canvas.drawRoundRect(chipBounds, dp(10f), dp(10f), chipBgPaint)

                chipTextPaint.alpha = alphaInt
                val textBaseline = top + chipH / 2f - (chipTextPaint.descent() + chipTextPaint.ascent()) / 2f
                canvas.drawText(chip, left + padH, textBaseline, chipTextPaint)
            }
        }

        if (needsMoreFrames) {
            postInvalidateOnAnimation()
        }
    }

    private fun dp(value: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value,
        resources.displayMetrics,
    )

    private fun sp(value: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        value,
        resources.displayMetrics,
    )

    private companion object {
        const val RIPPLE_DURATION_MS = 190L
    }
}
