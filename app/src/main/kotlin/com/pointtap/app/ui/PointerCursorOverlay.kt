package com.pointtap.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pointtap.app.ui.theme.PointTapAccent
import com.pointtap.app.ui.theme.PointTapSurfaceDark
import com.pointtap.app.ui.theme.PointTapTextDark
import com.pointtap.core.model.NormalizedPoint
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Calibration test guide targets (64 dp each) shown in Milestone 2's Cursor Test view
 * so users can verify reachability and stability at the corners and center before Milestone 3.
 */
val CURSOR_TEST_TARGETS: List<Pair<String, NormalizedPoint>> = listOf(
    "TL" to NormalizedPoint(0.16f, 0.22f),
    "TR" to NormalizedPoint(0.84f, 0.22f),
    "C" to NormalizedPoint(0.50f, 0.48f),
    "BL" to NormalizedPoint(0.16f, 0.74f),
    "BR" to NormalizedPoint(0.84f, 0.74f),
)

/**
 * Floating-style in-app cursor matching the PointTap specification:
 * 32 dp white ring (scalable via [cursorSizeDp]) with dark outline, center dot, and mode chip.
 * Fades out smoothly after the hand is lost for 0.3 s.
 */
@Composable
fun PointerCursorOverlay(
    cursorNormalized: NormalizedPoint?,
    isVisible: Boolean,
    isPointing: Boolean,
    cursorSizeDp: Float,
    modeChipText: String?,
    showTestTargets: Boolean,
    modifier: Modifier = Modifier,
) {
    val alpha by animateFloatAsState(
        targetValue = if (isVisible && cursorNormalized != null) 1f else 0f,
        animationSpec = tween(durationMillis = 150),
        label = "cursorAlpha",
    )

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val cursorPx = cursorNormalized?.let { Offset(it.x * widthPx, it.y * heightPx) }
        val targetRadiusPx = with(density) { 32.dp.toPx() } // 64 dp diameter target

        Canvas(modifier = Modifier.fillMaxSize()) {
            if (showTestTargets) {
                for ((_, pt) in CURSOR_TEST_TARGETS) {
                    val center = Offset(pt.x * size.width, pt.y * size.height)
                    val hovering = alpha > 0.2f && cursorPx != null &&
                        hypot(cursorPx.x - center.x, cursorPx.y - center.y) <= targetRadiusPx

                    drawCircle(
                        color = if (hovering) PointTapAccent.copy(alpha = 0.22f) else Color(0x28F4F6F8),
                        radius = targetRadiusPx,
                        center = center,
                    )
                    drawCircle(
                        color = if (hovering) PointTapAccent else Color(0x80F4F6F8),
                        radius = targetRadiusPx,
                        center = center,
                        style = Stroke(width = if (hovering) 3.dp.toPx() else 1.5.dp.toPx()),
                    )
                    drawCircle(
                        color = if (hovering) PointTapAccent else Color(0x99F4F6F8),
                        radius = 4.dp.toPx(),
                        center = center,
                    )
                }
            }

            if (alpha > 0.01f && cursorPx != null) {
                val radius = (cursorSizeDp / 2f).dp.toPx()
                val ringColor = if (isPointing) Color.White else Color(0xFFFFB020)
                val outlineColor = Color(0xE60E1116).copy(alpha = alpha)

                // Dark outer outline for high contrast on both dark and light apps.
                drawCircle(
                    color = outlineColor,
                    radius = radius,
                    center = cursorPx,
                    style = Stroke(width = 7.dp.toPx()),
                )
                // Crisp white ring.
                drawCircle(
                    color = ringColor.copy(alpha = alpha),
                    radius = radius,
                    center = cursorPx,
                    style = Stroke(width = 3.dp.toPx()),
                )
                // Center dot with dark halo.
                drawCircle(
                    color = outlineColor,
                    radius = 5.dp.toPx(),
                    center = cursorPx,
                )
                drawCircle(
                    color = (if (isPointing) PointTapAccent else Color.White).copy(alpha = alpha),
                    radius = 3.dp.toPx(),
                    center = cursorPx,
                )
            }
        }

        // Mode chip beside cursor.
        if (alpha > 0.1f && cursorPx != null && !modeChipText.isNullOrBlank()) {
            val offsetX = with(density) {
                val preferRight = cursorPx.x + (cursorSizeDp / 2f + 10f).dp.toPx()
                val maxLeft = (widthPx - 96.dp.toPx()).coerceAtLeast(8.dp.toPx())
                if (preferRight > maxLeft) {
                    (cursorPx.x - 86.dp.toPx()).coerceAtLeast(8.dp.toPx())
                } else {
                    preferRight
                }
            }
            val offsetY = with(density) {
                (cursorPx.y - 12.dp.toPx())
                    .coerceIn(8.dp.toPx(), (heightPx - 36.dp.toPx()).coerceAtLeast(8.dp.toPx()))
            }

            Surface(
                modifier = Modifier.offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) },
                shape = RoundedCornerShape(10.dp),
                color = PointTapSurfaceDark.copy(alpha = 0.88f * alpha),
            ) {
                Text(
                    text = modeChipText,
                    fontSize = 11.sp,
                    color = PointTapTextDark.copy(alpha = alpha),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}
