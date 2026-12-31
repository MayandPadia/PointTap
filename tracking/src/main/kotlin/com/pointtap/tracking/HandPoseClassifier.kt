package com.pointtap.tracking

import com.pointtap.core.model.HandLandmark
import com.pointtap.core.model.HandLandmarkIndex
import com.pointtap.core.model.NormalizedPoint
import com.pointtap.core.model.PoseClassification
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Classifies whether a 21-point hand skeleton is in the PointTap pointing pose:
 * index finger extended, while middle, ring, and little fingers are curled.
 *
 * Uses scale-invariant wrist distance ratios combined with 3D joint angles so
 * classification remains reliable across hand distances and rotations.
 */
object HandPoseClassifier {

    private const val INDEX_EXTENDED_TIP_OVER_PIP = 1.12f
    private const val INDEX_EXTENDED_TIP_OVER_MCP = 1.38f
    private const val INDEX_MIN_ANGLE_DEG = 135f

    private const val CURLED_TIP_OVER_PIP = 1.08f
    private const val CURLED_TIP_OVER_MCP = 1.28f
    private const val CURLED_MAX_ANGLE_DEG = 128f

    const val MIN_RECOMMENDED_HAND_SPAN = 0.16f
    const val MAX_RECOMMENDED_HAND_SPAN = 0.78f

    fun classify(landmarks: List<HandLandmark>): PoseClassification {
        if (landmarks.size != HandLandmarkIndex.LANDMARK_COUNT) {
            return PoseClassification.NO_HAND
        }

        val wrist = landmarks[HandLandmarkIndex.WRIST]

        val indexExtended = isIndexExtended(
            wrist = wrist,
            mcp = landmarks[HandLandmarkIndex.INDEX_MCP],
            pip = landmarks[HandLandmarkIndex.INDEX_PIP],
            dip = landmarks[HandLandmarkIndex.INDEX_DIP],
            tip = landmarks[HandLandmarkIndex.INDEX_TIP],
        )

        val middleCurled = isFingerCurled(
            wrist = wrist,
            mcp = landmarks[HandLandmarkIndex.MIDDLE_MCP],
            pip = landmarks[HandLandmarkIndex.MIDDLE_PIP],
            dip = landmarks[HandLandmarkIndex.MIDDLE_DIP],
            tip = landmarks[HandLandmarkIndex.MIDDLE_TIP],
        )

        val ringCurled = isFingerCurled(
            wrist = wrist,
            mcp = landmarks[HandLandmarkIndex.RING_MCP],
            pip = landmarks[HandLandmarkIndex.RING_PIP],
            dip = landmarks[HandLandmarkIndex.RING_DIP],
            tip = landmarks[HandLandmarkIndex.RING_TIP],
        )

        val pinkyCurled = isFingerCurled(
            wrist = wrist,
            mcp = landmarks[HandLandmarkIndex.PINKY_MCP],
            pip = landmarks[HandLandmarkIndex.PINKY_PIP],
            dip = landmarks[HandLandmarkIndex.PINKY_DIP],
            tip = landmarks[HandLandmarkIndex.PINKY_TIP],
        )

        return if (indexExtended && middleCurled && ringCurled && pinkyCurled) {
            PoseClassification.POINTING
        } else {
            PoseClassification.NOT_POINTING
        }
    }

    /**
     * Computes the normalized bounding-box span (max of width or height) of the detected hand.
     */
    fun computeHandSpan(landmarks: List<HandLandmark>): Float {
        if (landmarks.isEmpty()) return 0f
        var minX = Float.MAX_VALUE
        var maxX = Float.MIN_VALUE
        var minY = Float.MAX_VALUE
        var maxY = Float.MIN_VALUE
        for (lm in landmarks) {
            minX = min(minX, lm.x)
            maxX = max(maxX, lm.x)
            minY = min(minY, lm.y)
            maxY = max(maxY, lm.y)
        }
        return max(maxX - minX, maxY - minY)
    }

    private fun isIndexExtended(
        wrist: HandLandmark,
        mcp: HandLandmark,
        pip: HandLandmark,
        dip: HandLandmark,
        tip: HandLandmark,
    ): Boolean {
        val tipToWrist = distance2D(wrist, tip)
        val pipToWrist = distance2D(wrist, pip).coerceAtLeast(1e-4f)
        val mcpToWrist = distance2D(wrist, mcp).coerceAtLeast(1e-4f)
        val pipAngle = angleDegrees(mcp, pip, dip)
        val dipAngle = angleDegrees(pip, dip, tip)

        val reachesOut = tipToWrist >= pipToWrist * INDEX_EXTENDED_TIP_OVER_PIP &&
            tipToWrist >= mcpToWrist * INDEX_EXTENDED_TIP_OVER_MCP
        val straightEnough = pipAngle >= INDEX_MIN_ANGLE_DEG && dipAngle >= INDEX_MIN_ANGLE_DEG - 10f
        return reachesOut && straightEnough
    }

    private fun isFingerCurled(
        wrist: HandLandmark,
        mcp: HandLandmark,
        pip: HandLandmark,
        dip: HandLandmark,
        tip: HandLandmark,
    ): Boolean {
        val tipToWrist = distance2D(wrist, tip)
        val pipToWrist = distance2D(wrist, pip).coerceAtLeast(1e-4f)
        val mcpToWrist = distance2D(wrist, mcp).coerceAtLeast(1e-4f)
        val pipAngle = angleDegrees(mcp, pip, dip)
        val tipToMcp = distance2D(tip, mcp)
        val pipToMcp = distance2D(pip, mcp).coerceAtLeast(1e-4f)

        val tipTuckedNearWrist = tipToWrist <= pipToWrist * CURLED_TIP_OVER_PIP
        val tipTuckedNearPalm = tipToWrist <= mcpToWrist * CURLED_TIP_OVER_MCP
        val tipNearKnuckle = tipToMcp <= pipToMcp * 1.15f
        val bentAtPip = pipAngle <= CURLED_MAX_ANGLE_DEG

        return tipTuckedNearWrist || tipTuckedNearPalm || tipNearKnuckle || bentAtPip
    }

    private fun distance2D(a: HandLandmark, b: HandLandmark): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        return sqrt(dx * dx + dy * dy)
    }

    private fun angleDegrees(a: HandLandmark, vertex: HandLandmark, c: HandLandmark): Float {
        val v1x = a.x - vertex.x
        val v1y = a.y - vertex.y
        val v1z = a.z - vertex.z
        val v2x = c.x - vertex.x
        val v2y = c.y - vertex.y
        val v2z = c.z - vertex.z

        val mag1 = sqrt(v1x * v1x + v1y * v1y + v1z * v1z)
        val mag2 = sqrt(v2x * v2x + v2y * v2y + v2z * v2z)
        if (mag1 < 1e-5f || mag2 < 1e-5f) return 180f

        val dot = v1x * v2x + v1y * v2y + v1z * v2z
        val cosTheta = (dot / (mag1 * mag2)).coerceIn(-1f, 1f)
        return Math.toDegrees(acos(cosTheta.toDouble())).toFloat()
    }
}

/**
 * Maps upright normalized coordinates [0, 1] into viewport pixels matching CameraX PreviewView scaling.
 */
object CoordinateTransformer {

    enum class ScaleMode {
        FILL_CENTER,
        FIT_CENTER,
    }

    data class PixelPoint(val x: Float, val y: Float)

    fun mapNormalizedToViewport(
        point: NormalizedPoint,
        frameWidth: Int,
        frameHeight: Int,
        viewportWidth: Float,
        viewportHeight: Float,
        scaleMode: ScaleMode = ScaleMode.FILL_CENTER,
    ): PixelPoint {
        if (frameWidth <= 0 || frameHeight <= 0 || viewportWidth <= 0f || viewportHeight <= 0f) {
            return PixelPoint(point.x * viewportWidth, point.y * viewportHeight)
        }

        val scaleX = viewportWidth / frameWidth.toFloat()
        val scaleY = viewportHeight / frameHeight.toFloat()
        val scale = when (scaleMode) {
            ScaleMode.FILL_CENTER -> max(scaleX, scaleY)
            ScaleMode.FIT_CENTER -> min(scaleX, scaleY)
        }

        val scaledWidth = frameWidth * scale
        val scaledHeight = frameHeight * scale
        val offsetX = (viewportWidth - scaledWidth) / 2f
        val offsetY = (viewportHeight - scaledHeight) / 2f

        return PixelPoint(
            x = point.x * scaledWidth + offsetX,
            y = point.y * scaledHeight + offsetY,
        )
    }
}
