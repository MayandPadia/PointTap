package com.pointtap.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import com.pointtap.core.model.DockAction
import com.pointtap.core.model.DockSide
import com.pointtap.core.model.NormalizedPoint
import com.pointtap.core.model.PointerMode

data class OverlayCursorState(
    val visible: Boolean = false,
    val cursor: NormalizedPoint? = null,
    val isPointing: Boolean = false,
    val cursorSizeDp: Float = 32f,
    val holdProgress: Float = 0f,
    val needsRearmMove: Boolean = false,
    val modeChipText: String? = null,
    val activeMode: PointerMode = PointerMode.TAP,
    val rippleSequence: Int = 0,
    val ripplePoint: NormalizedPoint? = null,
    val scrollAnchor: NormalizedPoint? = null,
    val dragOrigin: NormalizedPoint? = null,
    val isPaused: Boolean = false,
    val pauseResumeProgress: Float = 0f,
    val dockSide: DockSide = DockSide.RIGHT,
    val dockExpanded: Boolean = false,
    val hoveredDockTab: Boolean = false,
    val hoveredDockAction: DockAction? = null,
    val dockHoldProgress: Float = 0f,
)

/**
 * Lightweight non-touchable Canvas view drawn in a `TYPE_ACCESSIBILITY_OVERLAY` window.
 *
 * Renders:
 * - Cursor ring (32 dp default) with dark outline, centre dot, clockwise accent arc, ripple (< 200 ms), mode chip
 * - Edge dock tab (64 dp) expanding to a 2x4 grid of 72 dp action buttons
 * - Small grey Paused badge (only element visible while paused) with 1.5 s resume ring
 * - Scroll anchor + 80 dp dashed trigger circle and Drag rubber-band line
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
    private val surfaceFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#EB171C23")
    }
    private val accentFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#3DDC97")
    }
    private val pausedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#CC3B434E")
    }
    private val borderStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#66F4F6F8")
    }
    private val labelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F4F6F8")
        textSize = sp(12f)
        textAlign = Paint.Align.CENTER
    }
    private val chipTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F4F6F8")
        textSize = sp(11f)
    }
    private val glyphStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val glyphFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
        color = Color.parseColor("#993DDC97")
        pathEffect = DashPathEffect(floatArrayOf(dp(10f), dp(8f)), 0f)
    }

    private val rectBuf = RectF()
    private val glyphPath = Path()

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
        val density = resources.displayMetrics.density.coerceAtLeast(0.5f)
        val widthDp = w / density
        val heightDp = h / density

        val now = SystemClock.uptimeMillis()
        val dt = if (lastDrawAtMs == 0L) 16L else (now - lastDrawAtMs).coerceIn(1L, 100L)
        lastDrawAtMs = now

        // Paused state: show ONLY the small grey badge with resume progress ring.
        if (state.isPaused) {
            drawPausedBadge(canvas, widthDp, heightDp, density)
            return
        }

        val targetAlpha = if (state.visible && state.cursor != null) 1f else 0f
        val step = dt / 150f
        lastVisibleAlpha = if (targetAlpha > lastVisibleAlpha) {
            (lastVisibleAlpha + step).coerceAtMost(targetAlpha)
        } else {
            (lastVisibleAlpha - step).coerceAtLeast(targetAlpha)
        }

        var needsMoreFrames = (lastVisibleAlpha != targetAlpha)

        // Draw dock tab OR expanded 2x4 button grid.
        if (state.dockExpanded) {
            drawExpandedDock(canvas, widthDp, heightDp, density)
        } else {
            drawDockTab(canvas, widthDp, heightDp, density)
        }

        // Draw scroll anchor + 80 dp trigger ring.
        val anchor = state.scrollAnchor
        if (anchor != null) {
            val ax = anchor.x * w
            val ay = anchor.y * h
            val r80 = dp(80f)
            rippleFillPaint.alpha = 26
            canvas.drawCircle(ax, ay, r80, rippleFillPaint)
            canvas.drawCircle(ax, ay, r80, dashPaint)
            dotOutlinePaint.alpha = 230
            canvas.drawCircle(ax, ay, dp(10f), dotOutlinePaint)
            dotPaint.color = Color.parseColor("#3DDC97")
            dotPaint.alpha = 255
            canvas.drawCircle(ax, ay, dp(6f), dotPaint)
            state.cursor?.let { cur ->
                if (lastVisibleAlpha > 0.1f) {
                    arcPaint.alpha = (lastVisibleAlpha * 180).toInt()
                    arcPaint.strokeWidth = dp(2.5f)
                    canvas.drawLine(ax, ay, cur.x * w, cur.y * h, arcPaint)
                }
            }
        }

        // Draw drag rubber-band line.
        val dragOrigin = state.dragOrigin
        if (dragOrigin != null && state.cursor != null) {
            val ox = dragOrigin.x * w
            val oy = dragOrigin.y * h
            val tx = state.cursor!!.x * w
            val ty = state.cursor!!.y * h
            canvas.drawLine(ox, oy, tx, ty, dashPaint)
            dotOutlinePaint.alpha = 230
            canvas.drawCircle(ox, oy, dp(9f), dotOutlinePaint)
            dotPaint.color = Color.parseColor("#3DDC97")
            dotPaint.alpha = 255
            canvas.drawCircle(ox, oy, dp(5f), dotPaint)
        }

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

        // Draw cursor ring last so it stays above the dock buttons when aiming.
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

            val showProgress = when {
                state.dockHoldProgress > 0.01f -> state.dockHoldProgress
                else -> state.holdProgress
            }
            if (showProgress > 0.01f) {
                val arcR = radius + dp(5f)
                rectBuf.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
                arcPaint.alpha = alphaInt
                arcPaint.strokeWidth = dp(4.5f)
                canvas.drawArc(rectBuf, -90f, 360f * showProgress.coerceIn(0f, 1f), false, arcPaint)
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
                val chipW = textW + padH * 2f
                val chipH = dp(22f)
                val preferLeft = cx + radius + dp(10f)
                val left = if (preferLeft + chipW > w - dp(8f)) {
                    (cx - radius - dp(10f) - chipW).coerceAtLeast(dp(8f))
                } else {
                    preferLeft
                }
                val top = (cy - chipH / 2f).coerceIn(dp(8f), (h - chipH - dp(8f)).coerceAtLeast(dp(8f)))
                rectBuf.set(left, top, left + chipW, top + chipH)

                surfaceFillPaint.alpha = (alphaInt * 0.9f).toInt()
                canvas.drawRoundRect(rectBuf, dp(10f), dp(10f), surfaceFillPaint)

                chipTextPaint.alpha = alphaInt
                val textBaseline = top + chipH / 2f - (chipTextPaint.descent() + chipTextPaint.ascent()) / 2f
                canvas.drawText(chip, left + padH, textBaseline, chipTextPaint)
            }
        }

        if (needsMoreFrames) {
            postInvalidateOnAnimation()
        }
    }

    private fun drawPausedBadge(canvas: Canvas, widthDp: Float, heightDp: Float, density: Float) {
        val badge = DockLayout.pausedBadgeRect(widthDp, heightDp, state.dockSide)
        rectBuf.set(badge.left * density, badge.top * density, badge.right * density, badge.bottom * density)
        val corner = dp(16f)
        canvas.drawRoundRect(rectBuf, corner, corner, pausedFillPaint)
        borderStrokePaint.color = Color.parseColor("#AA9AA4B2")
        borderStrokePaint.strokeWidth = dp(1.5f)
        canvas.drawRoundRect(rectBuf, corner, corner, borderStrokePaint)

        // Pause bars glyph.
        val cx = rectBuf.centerX()
        val cy = rectBuf.centerY() - dp(7f)
        glyphFillPaint.color = Color.parseColor("#F4F6F8")
        canvas.drawRect(cx - dp(7f), cy - dp(8f), cx - dp(2.5f), cy + dp(8f), glyphFillPaint)
        canvas.drawRect(cx + dp(2.5f), cy - dp(8f), cx + dp(7f), cy + dp(8f), glyphFillPaint)

        labelTextPaint.color = Color.parseColor("#F4F6F8")
        labelTextPaint.textSize = sp(11f)
        canvas.drawText("Paused", cx, rectBuf.bottom - dp(12f), labelTextPaint)

        if (state.pauseResumeProgress > 0.01f) {
            val pad = dp(4f)
            rectBuf.inset(-pad, -pad)
            arcPaint.alpha = 255
            arcPaint.strokeWidth = dp(4.5f)
            canvas.drawArc(rectBuf, -90f, 360f * state.pauseResumeProgress.coerceIn(0f, 1f), false, arcPaint)
        }
    }

    private fun drawDockTab(canvas: Canvas, widthDp: Float, heightDp: Float, density: Float) {
        val tab = DockLayout.tabRect(widthDp, heightDp, state.dockSide)
        rectBuf.set(tab.left * density, tab.top * density, tab.right * density, tab.bottom * density)
        val corner = dp(16f)
        surfaceFillPaint.alpha = 232
        canvas.drawRoundRect(rectBuf, corner, corner, surfaceFillPaint)

        borderStrokePaint.color = if (state.hoveredDockTab) {
            Color.parseColor("#3DDC97")
        } else {
            Color.parseColor("#66F4F6F8")
        }
        borderStrokePaint.strokeWidth = if (state.hoveredDockTab) dp(2.5f) else dp(1.2f)
        canvas.drawRoundRect(rectBuf, corner, corner, borderStrokePaint)

        // 2x4 tiny grip dots glyph.
        val cx = rectBuf.centerX()
        val cy = rectBuf.centerY() - dp(7f)
        glyphFillPaint.color = if (state.hoveredDockTab) Color.parseColor("#3DDC97") else Color.parseColor("#F4F6F8")
        for (r in 0..1) {
            for (c in -1..1) {
                canvas.drawCircle(cx + c * dp(7f), cy + (r - 0.5f) * dp(7f), dp(2.2f), glyphFillPaint)
            }
        }

        labelTextPaint.color = Color.parseColor("#F4F6F8")
        labelTextPaint.textSize = sp(11f)
        canvas.drawText("Dock", cx, rectBuf.bottom - dp(11f), labelTextPaint)

        if (state.hoveredDockTab && state.dockHoldProgress > 0.01f) {
            rectBuf.inset(-dp(3f), -dp(3f))
            arcPaint.alpha = 255
            arcPaint.strokeWidth = dp(4f)
            canvas.drawArc(rectBuf, -90f, 360f * state.dockHoldProgress.coerceIn(0f, 1f), false, arcPaint)
        }
    }

    private fun drawExpandedDock(canvas: Canvas, widthDp: Float, heightDp: Float, density: Float) {
        val panel = DockLayout.panelRect(widthDp, heightDp, state.dockSide)
        rectBuf.set(panel.left * density, panel.top * density, panel.right * density, panel.bottom * density)
        surfaceFillPaint.alpha = 240
        canvas.drawRoundRect(rectBuf, dp(16f), dp(16f), surfaceFillPaint)
        borderStrokePaint.color = Color.parseColor("#55F4F6F8")
        borderStrokePaint.strokeWidth = dp(1.2f)
        canvas.drawRoundRect(rectBuf, dp(16f), dp(16f), borderStrokePaint)

        val buttons = DockLayout.gridButtons(widthDp, heightDp, state.dockSide)
        for (btn in buttons) {
            val isActiveMode = (btn.action == DockAction.TAP && state.activeMode == PointerMode.TAP) ||
                (btn.action == DockAction.LONG_PRESS && state.activeMode == PointerMode.LONG_PRESS) ||
                (btn.action == DockAction.SCROLL && state.activeMode == PointerMode.SCROLL) ||
                (btn.action == DockAction.DRAG && state.activeMode == PointerMode.DRAG)
            val isHovered = state.hoveredDockAction == btn.action

            rectBuf.set(btn.rect.left * density, btn.rect.top * density, btn.rect.right * density, btn.rect.bottom * density)
            val bg = when {
                isActiveMode -> accentFillPaint
                else -> surfaceFillPaint
            }
            if (!isActiveMode) bg.color = if (isHovered) Color.parseColor("#FF28313D") else Color.parseColor("#FF202731")
            canvas.drawRoundRect(rectBuf, dp(14f), dp(14f), bg)
            surfaceFillPaint.color = Color.parseColor("#EB171C23")

            borderStrokePaint.color = when {
                isHovered -> Color.parseColor("#3DDC97")
                isActiveMode -> Color.parseColor("#3DDC97")
                else -> Color.parseColor("#44F4F6F8")
            }
            borderStrokePaint.strokeWidth = if (isHovered) dp(2.5f) else dp(1f)
            canvas.drawRoundRect(rectBuf, dp(14f), dp(14f), borderStrokePaint)

            val fg = if (isActiveMode) Color.parseColor("#081710") else Color.parseColor("#F4F6F8")
            drawDockActionGlyph(canvas, btn.action, rectBuf.centerX(), rectBuf.centerY() - dp(9f), fg)

            labelTextPaint.color = fg
            labelTextPaint.textSize = sp(11.5f)
            canvas.drawText(btn.label, rectBuf.centerX(), rectBuf.bottom - dp(12f), labelTextPaint)

            if (isHovered && state.dockHoldProgress > 0.01f) {
                rectBuf.inset(dp(2f), dp(2f))
                arcPaint.alpha = 255
                arcPaint.strokeWidth = dp(4f)
                canvas.drawArc(rectBuf, -90f, 360f * state.dockHoldProgress.coerceIn(0f, 1f), false, arcPaint)
            }
        }
    }

    private fun drawDockActionGlyph(canvas: Canvas, action: DockAction, cx: Float, cy: Float, color: Int) {
        glyphStrokePaint.color = color
        glyphStrokePaint.strokeWidth = dp(2.2f)
        glyphFillPaint.color = color
        val s = dp(9f)

        when (action) {
            DockAction.TAP -> {
                canvas.drawCircle(cx, cy, s, glyphStrokePaint)
                canvas.drawCircle(cx, cy, dp(3f), glyphFillPaint)
            }
            DockAction.LONG_PRESS -> {
                canvas.drawCircle(cx, cy, s, glyphStrokePaint)
                canvas.drawCircle(cx, cy, dp(5f), glyphStrokePaint)
                canvas.drawCircle(cx, cy, dp(2f), glyphFillPaint)
            }
            DockAction.SCROLL -> {
                glyphPath.reset()
                glyphPath.moveTo(cx - dp(5f), cy - dp(4f))
                glyphPath.lineTo(cx, cy - dp(9f))
                glyphPath.lineTo(cx + dp(5f), cy - dp(4f))
                glyphPath.moveTo(cx - dp(5f), cy + dp(4f))
                glyphPath.lineTo(cx, cy + dp(9f))
                glyphPath.lineTo(cx + dp(5f), cy + dp(4f))
                canvas.drawPath(glyphPath, glyphStrokePaint)
            }
            DockAction.DRAG -> {
                canvas.drawLine(cx - s, cy, cx + s, cy, glyphStrokePaint)
                canvas.drawLine(cx, cy - s, cx, cy + s, glyphStrokePaint)
                canvas.drawCircle(cx, cy, dp(3f), glyphFillPaint)
            }
            DockAction.BACK -> {
                glyphPath.reset()
                glyphPath.moveTo(cx + dp(5f), cy - dp(7f))
                glyphPath.lineTo(cx - dp(5f), cy)
                glyphPath.lineTo(cx + dp(5f), cy + dp(7f))
                canvas.drawPath(glyphPath, glyphStrokePaint)
            }
            DockAction.HOME -> {
                glyphPath.reset()
                glyphPath.moveTo(cx - s, cy)
                glyphPath.lineTo(cx, cy - s)
                glyphPath.lineTo(cx + s, cy)
                glyphPath.moveTo(cx - dp(6f), cy + dp(1f))
                glyphPath.lineTo(cx - dp(6f), cy + dp(8f))
                glyphPath.lineTo(cx + dp(6f), cy + dp(8f))
                glyphPath.lineTo(cx + dp(6f), cy + dp(1f))
                canvas.drawPath(glyphPath, glyphStrokePaint)
            }
            DockAction.RECENTS -> {
                rectBuf.set(cx - dp(7f), cy - dp(7f), cx + dp(7f), cy + dp(7f))
                canvas.drawRoundRect(rectBuf, dp(2f), dp(2f), glyphStrokePaint)
            }
            DockAction.PAUSE -> {
                canvas.drawRect(cx - dp(6f), cy - dp(7f), cx - dp(2f), cy + dp(7f), glyphFillPaint)
                canvas.drawRect(cx + dp(2f), cy - dp(7f), cx + dp(6f), cy + dp(7f), glyphFillPaint)
            }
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
