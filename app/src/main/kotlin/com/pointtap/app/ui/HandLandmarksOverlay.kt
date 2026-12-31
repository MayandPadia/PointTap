package com.pointtap.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.pointtap.app.ui.theme.PointTapAccent
import com.pointtap.app.ui.theme.PointTapWarning
import com.pointtap.core.model.CalibrationProfile
import com.pointtap.core.model.DetectedHand
import com.pointtap.core.model.FaceMeshData
import com.pointtap.core.model.HandLandmarkIndex
import com.pointtap.core.model.HandTrackingFrame
import com.pointtap.core.model.PoseClassification
import com.pointtap.tracking.CoordinateTransformer
import com.pointtap.tracking.FaceMeshConnections

private val FaceContourColor = Color(0xCC7CD7FF)
private val FaceFeatureColor = Color(0xFFEAF6FF)
private val SecondaryHandColor = Color(0xCC9EB2C8)

/**
 * Renders simultaneous face contours, calibrated pointing bounds, and up to two hand skeletons.
 * The primary pointer hand is highlighted with accent/warning colour and landmark 8 reticle;
 * the secondary hand is drawn in a muted tone so it is clear which hand drives the cursor.
 */
@Composable
fun HandLandmarksOverlay(
    frame: HandTrackingFrame,
    showFaceOverlay: Boolean = true,
    showHandSkeleton: Boolean = true,
    calibrationZone: CalibrationProfile? = null,
    modifier: Modifier = Modifier,
) {
    val darkOutline = Color(0xDD0E1116)

    Canvas(modifier = modifier) {
        val viewportW = size.width
        val viewportH = size.height

        if (showHandSkeleton && frame.frameWidth > 0 && frame.frameHeight > 0 && calibrationZone != null) {
            drawCalibrationZone(
                profile = calibrationZone,
                frameWidth = frame.frameWidth,
                frameHeight = frame.frameHeight,
                viewportW = viewportW,
                viewportH = viewportH,
            )
        }

        if (showFaceOverlay && frame.face != null) {
            drawFaceContours(
                face = frame.face!!,
                viewportW = viewportW,
                viewportH = viewportH,
                darkOutline = darkOutline,
            )
        }

        if (showHandSkeleton && frame.frameWidth > 0 && frame.frameHeight > 0) {
            // Draw secondary hand first so the primary hand always sits cleanly on top.
            val orderedHands = frame.hands.sortedBy { it.isPrimary }
            for (hand in orderedHands) {
                if (!hand.hasValidLandmarks) continue
                drawSingleHand(
                    hand = hand,
                    frameWidth = frame.frameWidth,
                    frameHeight = frame.frameHeight,
                    viewportW = viewportW,
                    viewportH = viewportH,
                    darkOutline = darkOutline,
                )
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCalibrationZone(
    profile: CalibrationProfile,
    frameWidth: Int,
    frameHeight: Int,
    viewportW: Float,
    viewportH: Float,
) {
    val pts = profile.corners().map { corner ->
        val px = CoordinateTransformer.mapNormalizedToViewport(
            point = corner,
            frameWidth = frameWidth,
            frameHeight = frameHeight,
            viewportWidth = viewportW,
            viewportHeight = viewportH,
            scaleMode = CoordinateTransformer.ScaleMode.FILL_CENTER,
        )
        Offset(px.x, px.y)
    }
    if (pts.size != 4) return

    val path = Path().apply {
        moveTo(pts[0].x, pts[0].y)
        lineTo(pts[1].x, pts[1].y)
        lineTo(pts[2].x, pts[2].y)
        lineTo(pts[3].x, pts[3].y)
        close()
    }
    drawPath(
        path = path,
        color = PointTapAccent.copy(alpha = 0.08f),
    )
    drawPath(
        path = path,
        color = PointTapAccent.copy(alpha = 0.55f),
        style = Stroke(
            width = 2.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f),
        ),
    )
    for (pt in pts) {
        drawCircle(color = PointTapAccent.copy(alpha = 0.8f), radius = 4.dp.toPx(), center = pt)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFaceContours(
    face: FaceMeshData,
    viewportW: Float,
    viewportH: Float,
    darkOutline: Color,
) {
    val lm = face.landmarks
    if (lm.isEmpty() || face.frameWidth <= 0 || face.frameHeight <= 0) return

    fun mapIdx(index: Int): Offset? {
        val pt = lm.getOrNull(index) ?: return null
        val px = CoordinateTransformer.mapNormalizedToViewport(
            point = pt,
            frameWidth = face.frameWidth,
            frameHeight = face.frameHeight,
            viewportWidth = viewportW,
            viewportHeight = viewportH,
            scaleMode = CoordinateTransformer.ScaleMode.FILL_CENTER,
        )
        return Offset(px.x, px.y)
    }

    fun drawEdges(edges: List<Pair<Int, Int>>, color: Color, strokeDp: Float) {
        val width = strokeDp.dp.toPx()
        for ((a, b) in edges) {
            val start = mapIdx(a) ?: continue
            val end = mapIdx(b) ?: continue
            drawLine(
                color = darkOutline.copy(alpha = 0.45f),
                start = start,
                end = end,
                strokeWidth = width + 2f,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = start,
                end = end,
                strokeWidth = width,
                cap = StrokeCap.Round,
            )
        }
    }

    drawEdges(FaceMeshConnections.FACE_OVAL, FaceContourColor, 2.0f)
    drawEdges(FaceMeshConnections.LEFT_EYEBROW, FaceFeatureColor.copy(alpha = 0.8f), 1.6f)
    drawEdges(FaceMeshConnections.RIGHT_EYEBROW, FaceFeatureColor.copy(alpha = 0.8f), 1.6f)
    drawEdges(FaceMeshConnections.LEFT_EYE, FaceFeatureColor, 1.8f)
    drawEdges(FaceMeshConnections.RIGHT_EYE, FaceFeatureColor, 1.8f)
    drawEdges(FaceMeshConnections.LEFT_IRIS, FaceContourColor, 1.4f)
    drawEdges(FaceMeshConnections.RIGHT_IRIS, FaceContourColor, 1.4f)
    drawEdges(FaceMeshConnections.LIPS, FaceContourColor.copy(alpha = 0.9f), 1.8f)

    mapIdx(FaceMeshConnections.NOSE_TIP_INDEX)?.let { nose ->
        drawCircle(color = darkOutline, radius = 4.dp.toPx(), center = nose)
        drawCircle(color = FaceFeatureColor, radius = 2.5.dp.toPx(), center = nose)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSingleHand(
    hand: DetectedHand,
    frameWidth: Int,
    frameHeight: Int,
    viewportW: Float,
    viewportH: Float,
    darkOutline: Color,
) {
    val mappedPoints = hand.landmarks.map { lm ->
        val px = CoordinateTransformer.mapNormalizedToViewport(
            point = lm.toNormalizedPoint(),
            frameWidth = frameWidth,
            frameHeight = frameHeight,
            viewportWidth = viewportW,
            viewportHeight = viewportH,
            scaleMode = CoordinateTransformer.ScaleMode.FILL_CENTER,
        )
        Offset(px.x, px.y)
    }

    val activeColor = if (!hand.isPrimary) {
        SecondaryHandColor
    } else when (hand.pose) {
        PoseClassification.POINTING -> PointTapAccent
        PoseClassification.NOT_POINTING -> PointTapWarning
        PoseClassification.NO_HAND -> Color.White
    }

    val indexBonePairs = setOf(
        HandLandmarkIndex.INDEX_MCP to HandLandmarkIndex.INDEX_PIP,
        HandLandmarkIndex.INDEX_PIP to HandLandmarkIndex.INDEX_DIP,
        HandLandmarkIndex.INDEX_DIP to HandLandmarkIndex.INDEX_TIP,
    )

    val baseBoneStroke = if (hand.isPrimary) 3.dp.toPx() else 2.dp.toPx()
    val outlineBoneStroke = if (hand.isPrimary) 6.dp.toPx() else 4.dp.toPx()

    for ((startIdx, endIdx) in HandLandmarkIndex.HAND_CONNECTIONS) {
        val start = mappedPoints[startIdx]
        val end = mappedPoints[endIdx]
        val isIndexBone = (startIdx to endIdx) in indexBonePairs
        drawLine(
            color = if (hand.isPrimary) darkOutline else darkOutline.copy(alpha = 0.65f),
            start = start,
            end = end,
            strokeWidth = if (isIndexBone && hand.isPrimary) outlineBoneStroke + 2f else outlineBoneStroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = when {
                !hand.isPrimary -> SecondaryHandColor
                isIndexBone -> activeColor
                else -> Color(0xF0F4F6F8)
            },
            start = start,
            end = end,
            strokeWidth = if (isIndexBone && hand.isPrimary) baseBoneStroke + 1.5f else baseBoneStroke,
            cap = StrokeCap.Round,
        )
    }

    val jointOuterRadius = if (hand.isPrimary) 5.5.dp.toPx() else 4.dp.toPx()
    val jointInnerRadius = if (hand.isPrimary) 3.5.dp.toPx() else 2.5.dp.toPx()
    for (i in mappedPoints.indices) {
        if (i == HandLandmarkIndex.INDEX_TIP) continue
        val pt = mappedPoints[i]
        drawCircle(color = darkOutline, radius = jointOuterRadius, center = pt)
        val isIndexJoint = i in HandLandmarkIndex.INDEX_MCP..HandLandmarkIndex.INDEX_DIP
        drawCircle(
            color = when {
                !hand.isPrimary -> SecondaryHandColor
                isIndexJoint -> activeColor
                else -> Color(0xFFF4F6F8)
            },
            radius = jointInnerRadius,
            center = pt,
        )
    }

    val tip = mappedPoints[HandLandmarkIndex.INDEX_TIP]
    if (hand.isPrimary) {
        // Primary index fingertip (landmark 8): 32 dp ring preview with dark outline and center dot.
        val tipRadius = 16.dp.toPx()
        drawCircle(
            color = darkOutline,
            radius = tipRadius,
            center = tip,
            style = Stroke(width = 7.dp.toPx()),
        )
        drawCircle(
            color = if (hand.isPointing) activeColor else Color.White,
            radius = tipRadius,
            center = tip,
            style = Stroke(width = 3.5.dp.toPx()),
        )
        drawCircle(color = darkOutline, radius = 5.dp.toPx(), center = tip)
        drawCircle(color = activeColor, radius = 3.dp.toPx(), center = tip)
    } else {
        // Secondary hand fingertip: subtle hollow muted ring so primary cursor remains unmistakable.
        val tipRadius = 10.dp.toPx()
        drawCircle(
            color = darkOutline.copy(alpha = 0.7f),
            radius = tipRadius,
            center = tip,
            style = Stroke(width = 4.dp.toPx()),
        )
        drawCircle(
            color = SecondaryHandColor,
            radius = tipRadius,
            center = tip,
            style = Stroke(width = 2.dp.toPx()),
        )
    }
}
