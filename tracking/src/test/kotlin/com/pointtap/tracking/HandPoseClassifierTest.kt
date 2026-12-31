package com.pointtap.tracking

import com.pointtap.core.model.HandLandmark
import com.pointtap.core.model.HandLandmarkIndex
import com.pointtap.core.model.NormalizedPoint
import com.pointtap.core.model.PoseClassification
import org.junit.Assert.assertEquals
import org.junit.Test

class HandPoseClassifierTest {

    @Test
    fun emptyLandmarksReturnsNoHand() {
        assertEquals(PoseClassification.NO_HAND, HandPoseClassifier.classify(emptyList()))
    }

    @Test
    fun indexExtendedOthersCurledReturnsPointing() {
        val hand = buildSyntheticHand(
            indexExtended = true,
            middleExtended = false,
            ringExtended = false,
            pinkyExtended = false,
        )
        assertEquals(PoseClassification.POINTING, HandPoseClassifier.classify(hand))
    }

    @Test
    fun openPalmReturnsNotPointing() {
        val hand = buildSyntheticHand(
            indexExtended = true,
            middleExtended = true,
            ringExtended = true,
            pinkyExtended = true,
        )
        assertEquals(PoseClassification.NOT_POINTING, HandPoseClassifier.classify(hand))
    }

    @Test
    fun peaceSignReturnsNotPointing() {
        val hand = buildSyntheticHand(
            indexExtended = true,
            middleExtended = true,
            ringExtended = false,
            pinkyExtended = false,
        )
        assertEquals(PoseClassification.NOT_POINTING, HandPoseClassifier.classify(hand))
    }

    @Test
    fun closedFistReturnsNotPointing() {
        val hand = buildSyntheticHand(
            indexExtended = false,
            middleExtended = false,
            ringExtended = false,
            pinkyExtended = false,
        )
        assertEquals(PoseClassification.NOT_POINTING, HandPoseClassifier.classify(hand))
    }

    @Test
    fun hornsGestureReturnsNotPointing() {
        val hand = buildSyntheticHand(
            indexExtended = true,
            middleExtended = false,
            ringExtended = false,
            pinkyExtended = true,
        )
        assertEquals(PoseClassification.NOT_POINTING, HandPoseClassifier.classify(hand))
    }

    @Test
    fun fillCenterMapsNormalizedPointWithCropOffset() {
        // Portrait viewport 1080x2400 with 480x640 (3:4) upright frame -> scale by height 3.75
        // Scaled frame width = 1800, offsetX = (1080 - 1800) / 2 = -360
        val center = CoordinateTransformer.mapNormalizedToViewport(
            point = NormalizedPoint(0.5f, 0.5f),
            frameWidth = 480,
            frameHeight = 640,
            viewportWidth = 1080f,
            viewportHeight = 2400f,
            scaleMode = CoordinateTransformer.ScaleMode.FILL_CENTER,
        )
        assertEquals(540f, center.x, 0.5f)
        assertEquals(1200f, center.y, 0.5f)

        val leftFrameEdge = CoordinateTransformer.mapNormalizedToViewport(
            point = NormalizedPoint(0f, 0f),
            frameWidth = 480,
            frameHeight = 640,
            viewportWidth = 1080f,
            viewportHeight = 2400f,
            scaleMode = CoordinateTransformer.ScaleMode.FILL_CENTER,
        )
        assertEquals(-360f, leftFrameEdge.x, 0.5f)
        assertEquals(0f, leftFrameEdge.y, 0.5f)
    }

    private fun buildSyntheticHand(
        indexExtended: Boolean,
        middleExtended: Boolean,
        ringExtended: Boolean,
        pinkyExtended: Boolean,
    ): List<HandLandmark> {
        val points = MutableList(HandLandmarkIndex.LANDMARK_COUNT) { idx ->
            HandLandmark(idx, 0.5f, 0.7f, 0f)
        }
        // Wrist
        points[HandLandmarkIndex.WRIST] = HandLandmark(0, 0.5f, 0.8f, 0f)
        // Thumb tucked comfortably beside palm
        points[HandLandmarkIndex.THUMB_CMC] = HandLandmark(1, 0.44f, 0.74f, 0f)
        points[HandLandmarkIndex.THUMB_MCP] = HandLandmark(2, 0.40f, 0.67f, 0f)
        points[HandLandmarkIndex.THUMB_IP] = HandLandmark(3, 0.42f, 0.60f, 0f)
        points[HandLandmarkIndex.THUMB_TIP] = HandLandmark(4, 0.46f, 0.58f, 0f)

        fun setFinger(mcpIdx: Int, x: Float, extended: Boolean) {
            points[mcpIdx] = HandLandmark(mcpIdx, x, 0.58f, 0f)
            if (extended) {
                points[mcpIdx + 1] = HandLandmark(mcpIdx + 1, x, 0.46f, 0f)
                points[mcpIdx + 2] = HandLandmark(mcpIdx + 2, x, 0.36f, 0f)
                points[mcpIdx + 3] = HandLandmark(mcpIdx + 3, x, 0.27f, 0f)
            } else {
                points[mcpIdx + 1] = HandLandmark(mcpIdx + 1, x, 0.53f, -0.02f)
                points[mcpIdx + 2] = HandLandmark(mcpIdx + 2, x, 0.59f, -0.06f)
                points[mcpIdx + 3] = HandLandmark(mcpIdx + 3, x, 0.63f, -0.05f)
            }
        }

        setFinger(HandLandmarkIndex.INDEX_MCP, 0.42f, indexExtended)
        setFinger(HandLandmarkIndex.MIDDLE_MCP, 0.49f, middleExtended)
        setFinger(HandLandmarkIndex.RING_MCP, 0.56f, ringExtended)
        setFinger(HandLandmarkIndex.PINKY_MCP, 0.62f, pinkyExtended)

        return points
    }
}
