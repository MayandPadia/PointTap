package com.pointtap.app.ui

import androidx.compose.animation.core.Animatable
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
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
 * Calibration test guide targets (64 dp each) shown in the Cursor Test view.
 */
val CURSOR_TEST_TARGETS: List<Pair<String, NormalizedPoint>> = listOf(
    "TL" to NormalizedPoint(0.16f, 0.22f),
    "TR" to NormalizedPoint(0.84f, 0.22f),
    "C" to NormalizedPoint(0.50f, 0.48f),
    "BL" to NormalizedPoint(0.16f, 0.74f),
    "BR" to NormalizedPoint(0.84f, 0.74f),
)

/**
 * Floating-style cursor overlay matching the PointTap design:
 * - 32 dp white ring (scalable via [cursorSizeDp]) with dark outline & center dot
 * - Clockwise accent arc while holding
 * - Short confirmation ripple (< 200 ms) when an action fires
 * - Optional scroll anchor marker and 80 dp trigger ring
 * - Optional mode chip beside cursor
 * - Fades smoothly after hand is lost for 0.3 s
 */
@Composable
fun PointerCursorOverlay(
    cursorNormalized: NormalizedPoint?,
    isVisible: Boolean,
    isPointing: Boolean,
    cursorSizeDp: Float,
    modeChipText: String?,
    showTestTargets: Boolean,
    holdProgress: Float = 0f,
    needsRearmMove: Boolean = false,
    scrollAnchor: NormalizedPoint? = null,
    rippleCounter: Int = 0,
    ripplePoint: NormalizedPoint? = null,
    tappedTargetIds: Set<String> = emptySet(),
    modifier: Modifier = Modifier,
) {
    val alpha by animateFloatAsState(
        targetValue = if (isVisible && cursorNormalized != null) 1f else 0f,
        animationSpec = tween(durationMillis = 150),
        label = "cursorAlpha",
    )

    val rippleProgress = remember { Animatable(1f) }
    LaunchedEffect(rippleCounter) {
        if (rippleCounter > 0) {
            rippleProgress.snapTo(0f)
            rippleProgress.animateTo(1f, animationSpec = tween(durationMillis = 190))
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val cursorPx = cursorNormalized?.let { Offset(it.x * widthPx, it.y * heightPx) }
        val targetRadiusPx = with(density) { 32.dp.toPx() } // 64 dp diameter target

        Canvas(modifier = Modifier.fillMaxSize()) {
            // Optional 5 test rings in Cursor Test view.
            if (showTestTargets) {
                for ((id, pt) in CURSOR_TEST_TARGETS) {
                    val center = Offset(pt.x * size.width, pt.y * size.height)
                    val hovering = alpha > 0.2f && cursorPx != null &&
                        hypot(cursorPx.x - center.x, cursorPx.y - center.y) <= targetRadiusPx
                    val wasTapped = id in tappedTargetIds

                    drawCircle(
                        color = when {
                            hovering -> PointTapAccent.copy(alpha = 0.24f)
                            wasTapped -> PointTapAccent.copy(alpha = 0.14f)
                            else -> Color(0x28F4F6F8)
                        },
                        radius = targetRadiusPx,
                        center = center,
                    )
                    drawCircle(
                        color = when {
                            hovering -> PointTapAccent
                            wasTapped -> PointTapAccent.copy(alpha = 0.8f)
                            else -> Color(0x80F4F6F8)
                        },
                        radius = targetRadiusPx,
                        center = center,
                        style = Stroke(width = if (hovering) 3.dp.toPx() else 1.5.dp.toPx()),
                    )
                    drawCircle(
                        color = if (hovering || wasTapped) PointTapAccent else Color(0x99F4F6F8),
                        radius = 4.dp.toPx(),
                        center = center,
                    )
                }
            }

            // Scroll anchor + 80 dp trigger ring.
            if (scrollAnchor != null) {
                val anchorPx = Offset(scrollAnchor.x * size.width, scrollAnchor.y * size.height)
                val triggerRadiusPx = 80.dp.toPx()
                drawCircle(
                    color = PointTapAccent.copy(alpha = 0.1f),
                    radius = triggerRadiusPx,
                    center = anchorPx,
                )
                drawCircle(
                    color = PointTapAccent.copy(alpha = 0.55f),
                    radius = triggerRadiusPx,
                    center = anchorPx,
                    style = Stroke(
                        width = 2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f),
                    ),
                )
                drawCircle(
                    color = Color(0xEE0E1116),
                    radius = 10.dp.toPx(),
                    center = anchorPx,
                )
                drawCircle(
                    color = PointTapAccent,
                    radius = 6.dp.toPx(),
                    center = anchorPx,
                )
                if (cursorPx != null && alpha > 0.1f) {
                    drawLine(
                        color = PointTapAccent.copy(alpha = 0.7f * alpha),
                        start = anchorPx,
                        end = cursorPx,
                        strokeWidth = 2.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }

            // Fired confirmation ripple (< 200 ms).
            val rp = rippleProgress.value
            val rPt = ripplePoint ?: cursorNormalized
            if (rp < 0.99f && rPt != null) {
                val rCenter = Offset(rPt.x * size.width, rPt.y * size.height)
                val baseR = (cursorSizeDp / 2f).dp.toPx()
                val rippleR = baseR + rp * 34.dp.toPx()
                val rippleAlpha = (1f - rp).coerceIn(0f, 1f)
                drawCircle(
                    color = PointTapAccent.copy(alpha = 0.25f * rippleAlpha),
                    radius = rippleR,
                    center = rCenter,
                )
                drawCircle(
                    color = PointTapAccent.copy(alpha = rippleAlpha),
                    radius = rippleR,
                    center = rCenter,
                    style = Stroke(width = 4.dp.toPx() * (1f - rp * 0.5f)),
                )
            }

            // Primary cursor ring.
            if (alpha > 0.01f && cursorPx != null) {
                val radius = (cursorSizeDp / 2f).dp.toPx()
                val ringColor = when {
                    !isPointing -> Color(0xFFFFB020)
                    needsRearmMove -> Color(0xFFD0D7E0)
                    else -> Color.White
                }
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

                // Clockwise accent arc while holding.
                if (holdProgress > 0.01f) {
                    val arcRadius = radius + 5.dp.toPx()
                    drawArc(
                        color = PointTapAccent.copy(alpha = alpha),
                        startAngle = -90f,
                        sweepAngle = 360f * holdProgress.coerceIn(0f, 1f),
                        useCenter = false,
                        topLeft = Offset(cursorPx.x - arcRadius, cursorPx.y - arcRadius),
                        size = Size(arcRadius * 2f, arcRadius * 2f),
                        style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round),
                    )
                }

                // Center dot with dark halo.
                drawCircle(
                    color = outlineColor,
                    radius = 5.dp.toPx(),
                    center = cursorPx,
                )
                drawCircle(
                    color = (if (isPointing && !needsRearmMove) PointTapAccent else Color.White).copy(alpha = alpha),
                    radius = 3.dp.toPx(),
                    center = cursorPx,
                )
            }
        }

        // Mode chip beside cursor.
        if (alpha > 0.1f && cursorPx != null && !modeChipText.isNullOrBlank()) {
            val offsetX = with(density) {
                val preferRight = cursorPx.x + (cursorSizeDp / 2f + 12f).dp.toPx()
                val maxLeft = (widthPx - 108.dp.toPx()).coerceAtLeast(8.dp.toPx())
                if (preferRight > maxLeft) {
                    (cursorPx.x - 96.dp.toPx()).coerceAtLeast(8.dp.toPx())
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
                color = PointTapSurfaceDark.copy(alpha = 0.9f * alpha),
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
