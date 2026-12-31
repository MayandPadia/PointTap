package com.pointtap.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.pointtap.app.ui.theme.PointTapAccent
import com.pointtap.app.ui.theme.PointTapWarning
import com.pointtap.core.model.HandLandmarkIndex
import com.pointtap.core.model.HandTrackingFrame
import com.pointtap.core.model.PoseClassification
import com.pointtap.tracking.CoordinateTransformer

/**
 * Renders the 21 MediaPipe hand landmarks, skeleton connections, and a prominent
 * reticle at the index fingertip (landmark 8), aligned to the mirrored PreviewView.
 */
@Composable
fun HandLandmarksOverlay(
    frame: HandTrackingFrame,
    modifier: Modifier = Modifier,
) {
    val activeColor = when (frame.pose) {
        PoseClassification.POINTING -> PointTapAccent
        PoseClassification.NOT_POINTING -> PointTapWarning
        PoseClassification.NO_HAND -> Color.White
    }
    val darkOutline = Color(0xDD0E1116)

    Canvas(modifier = modifier) {
        if (!frame.hasHand || frame.frameWidth <= 0 || frame.frameHeight <= 0) {
            return@Canvas
        }

        val viewportW = size.width
        val viewportH = size.height
        val mappedPoints = frame.landmarks.map { lm ->
            val px = CoordinateTransformer.mapNormalizedToViewport(
                point = lm.toNormalizedPoint(),
                frameWidth = frame.frameWidth,
                frameHeight = frame.frameHeight,
                viewportWidth = viewportW,
                viewportHeight = viewportH,
                scaleMode = CoordinateTransformer.ScaleMode.FILL_CENTER,
            )
            Offset(px.x, px.y)
        }

        val indexBonePairs = setOf(
            HandLandmarkIndex.INDEX_MCP to HandLandmarkIndex.INDEX_PIP,
            HandLandmarkIndex.INDEX_PIP to HandLandmarkIndex.INDEX_DIP,
            HandLandmarkIndex.INDEX_DIP to HandLandmarkIndex.INDEX_TIP,
        )

        val baseBoneStroke = 3.dp.toPx()
        val outlineBoneStroke = 6.dp.toPx()

        for ((startIdx, endIdx) in HandLandmarkIndex.HAND_CONNECTIONS) {
            val start = mappedPoints[startIdx]
            val end = mappedPoints[endIdx]
            val isIndexBone = (startIdx to endIdx) in indexBonePairs
            drawLine(
                color = darkOutline,
                start = start,
                end = end,
                strokeWidth = if (isIndexBone) outlineBoneStroke + 2f else outlineBoneStroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = if (isIndexBone) activeColor else Color(0xF0F4F6F8),
                start = start,
                end = end,
                strokeWidth = if (isIndexBone) baseBoneStroke + 1.5f else baseBoneStroke,
                cap = StrokeCap.Round,
            )
        }

        val jointOuterRadius = 5.5.dp.toPx()
        val jointInnerRadius = 3.5.dp.toPx()
        for (i in mappedPoints.indices) {
            if (i == HandLandmarkIndex.INDEX_TIP) continue
            val pt = mappedPoints[i]
            drawCircle(color = darkOutline, radius = jointOuterRadius, center = pt)
            val isIndexJoint = i in HandLandmarkIndex.INDEX_MCP..HandLandmarkIndex.INDEX_DIP
            drawCircle(
                color = if (isIndexJoint) activeColor else Color(0xFFF4F6F8),
                radius = jointInnerRadius,
                center = pt,
            )
        }

        // Index fingertip (landmark 8): 32 dp white ring preview with dark outline and center dot.
        val tip = mappedPoints[HandLandmarkIndex.INDEX_TIP]
        val tipRadius = 16.dp.toPx()
        drawCircle(
            color = darkOutline,
            radius = tipRadius,
            center = tip,
            style = Stroke(width = 7.dp.toPx()),
        )
        drawCircle(
            color = if (frame.isPointing) activeColor else Color.White,
            radius = tipRadius,
            center = tip,
            style = Stroke(width = 3.5.dp.toPx()),
        )
        drawCircle(
            color = darkOutline,
            radius = 5.dp.toPx(),
            center = tip,
        )
        drawCircle(
            color = activeColor,
            radius = 3.dp.toPx(),
            center = tip,
        )
    }
}
