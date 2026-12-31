package com.pointtap.tracking

import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker

/**
 * Cached edge pairs for drawing crisp, uncluttered MediaPipe face contours.
 */
object FaceMeshConnections {
    const val NOSE_TIP_INDEX = 1

    val FACE_OVAL: List<Pair<Int, Int>> by lazy {
        FaceLandmarker.FACE_LANDMARKS_FACE_OVAL.map { it.start() to it.end() }
    }

    val LEFT_EYE: List<Pair<Int, Int>> by lazy {
        FaceLandmarker.FACE_LANDMARKS_LEFT_EYE.map { it.start() to it.end() }
    }

    val RIGHT_EYE: List<Pair<Int, Int>> by lazy {
        FaceLandmarker.FACE_LANDMARKS_RIGHT_EYE.map { it.start() to it.end() }
    }

    val LEFT_EYEBROW: List<Pair<Int, Int>> by lazy {
        FaceLandmarker.FACE_LANDMARKS_LEFT_EYE_BROW.map { it.start() to it.end() }
    }

    val RIGHT_EYEBROW: List<Pair<Int, Int>> by lazy {
        FaceLandmarker.FACE_LANDMARKS_RIGHT_EYE_BROW.map { it.start() to it.end() }
    }

    val LIPS: List<Pair<Int, Int>> by lazy {
        FaceLandmarker.FACE_LANDMARKS_LIPS.map { it.start() to it.end() }
    }

    val LEFT_IRIS: List<Pair<Int, Int>> by lazy {
        FaceLandmarker.FACE_LANDMARKS_LEFT_IRIS.map { it.start() to it.end() }
    }

    val RIGHT_IRIS: List<Pair<Int, Int>> by lazy {
        FaceLandmarker.FACE_LANDMARKS_RIGHT_IRIS.map { it.start() to it.end() }
    }
}
