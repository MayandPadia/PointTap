package com.pointtap.core.model

/**
 * 2D/3D normalized point in [0, 1] image coordinates after rotation and horizontal mirroring.
 */
data class NormalizedPoint(
    val x: Float,
    val y: Float,
    val z: Float = 0f,
)

/**
 * A single hand landmark in upright, mirrored normalized coordinates.
 */
data class HandLandmark(
    val index: Int,
    val x: Float,
    val y: Float,
    val z: Float = 0f,
) {
    fun toNormalizedPoint(): NormalizedPoint = NormalizedPoint(x, y, z)
}

/**
 * Standard MediaPipe 21-point hand landmark indices and skeleton connections.
 */
object HandLandmarkIndex {
    const val WRIST = 0
    const val THUMB_CMC = 1
    const val THUMB_MCP = 2
    const val THUMB_IP = 3
    const val THUMB_TIP = 4
    const val INDEX_MCP = 5
    const val INDEX_PIP = 6
    const val INDEX_DIP = 7
    const val INDEX_TIP = 8
    const val MIDDLE_MCP = 9
    const val MIDDLE_PIP = 10
    const val MIDDLE_DIP = 11
    const val MIDDLE_TIP = 12
    const val RING_MCP = 13
    const val RING_PIP = 14
    const val RING_DIP = 15
    const val RING_TIP = 16
    const val PINKY_MCP = 17
    const val PINKY_PIP = 18
    const val PINKY_DIP = 19
    const val PINKY_TIP = 20

    const val LANDMARK_COUNT = 21

    val HAND_CONNECTIONS: List<Pair<Int, Int>> = listOf(
        // Thumb
        WRIST to THUMB_CMC,
        THUMB_CMC to THUMB_MCP,
        THUMB_MCP to THUMB_IP,
        THUMB_IP to THUMB_TIP,
        // Index
        WRIST to INDEX_MCP,
        INDEX_MCP to INDEX_PIP,
        INDEX_PIP to INDEX_DIP,
        INDEX_DIP to INDEX_TIP,
        // Middle
        WRIST to MIDDLE_MCP,
        MIDDLE_MCP to MIDDLE_PIP,
        MIDDLE_PIP to MIDDLE_DIP,
        MIDDLE_DIP to MIDDLE_TIP,
        // Ring
        WRIST to RING_MCP,
        RING_MCP to RING_PIP,
        RING_PIP to RING_DIP,
        RING_DIP to RING_TIP,
        // Pinky
        WRIST to PINKY_MCP,
        PINKY_MCP to PINKY_PIP,
        PINKY_PIP to PINKY_DIP,
        PINKY_DIP to PINKY_TIP,
        // Palm bridge
        INDEX_MCP to MIDDLE_MCP,
        MIDDLE_MCP to RING_MCP,
        RING_MCP to PINKY_MCP,
    )
}

enum class Handedness {
    LEFT,
    RIGHT,
    UNKNOWN,
}

enum class PoseClassification {
    NO_HAND,
    POINTING,
    NOT_POINTING,
}

enum class TrackingHint {
    NONE,
    SHOW_HAND,
    POINT_WITH_INDEX,
    MOVE_CLOSER,
    MOVE_BACK,
    MORE_LIGHT,
    LOW_POWER_IDLE,
    TWO_HANDS_USING_FIRST,
}

enum class DelegateType {
    GPU,
    CPU,
    UNINITIALIZED,
}

enum class FrameRateMode {
    NORMAL,
    LOW_POWER_IDLE,
}

enum class GestureState {
    IDLE,
    POINTING,
    HOLDING,
    FIRED,
    DRAGGING,
    SCROLLING,
    PAUSED,
}

enum class PointerMode {
    TAP,
    LONG_PRESS,
    SCROLL,
    DRAG,
}

enum class DockAction {
    TAP,
    LONG_PRESS,
    SCROLL,
    DRAG,
    BACK,
    HOME,
    RECENTS,
    PAUSE,
}

enum class DockSide {
    LEFT,
    RIGHT,
}

enum class TrackingCameraState {
    STOPPED,
    STARTING,
    ACTIVE,
    CAMERA_IN_USE,
    PERMISSION_DENIED,
    ERROR,
}

/**
 * One detected hand in the frame. Exactly one hand is marked [isPrimary] for cursor control.
 */
data class DetectedHand(
    val landmarks: List<HandLandmark>,
    val handedness: Handedness,
    val pose: PoseClassification,
    val indexTip: NormalizedPoint?,
    val handSpan: Float,
    val isPrimary: Boolean,
) {
    val hasValidLandmarks: Boolean get() = landmarks.size == HandLandmarkIndex.LANDMARK_COUNT
    val isPointing: Boolean get() = pose == PoseClassification.POINTING && indexTip != null
}

/**
 * Lightweight face landmark payload (normalized upright mirrored coordinates).
 */
data class FaceMeshData(
    val landmarks: List<NormalizedPoint>,
    val frameWidth: Int,
    val frameHeight: Int,
    val latencyMs: Long,
    val delegate: DelegateType,
)

data class HandTrackingFrame(
    val timestampMs: Long = 0L,
    val hands: List<DetectedHand> = emptyList(),
    val face: FaceMeshData? = null,
    val averageLuma: Float = 128f,
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
    val fps: Float = 0f,
    val inferenceLatencyMs: Long = 0L,
    val faceLatencyMs: Long = 0L,
    val delegate: DelegateType = DelegateType.UNINITIALIZED,
    val frameRateMode: FrameRateMode = FrameRateMode.NORMAL,
    val hint: TrackingHint = TrackingHint.SHOW_HAND,
) {
    val primaryHand: DetectedHand? get() = hands.firstOrNull { it.isPrimary } ?: hands.firstOrNull()
    val landmarks: List<HandLandmark> get() = primaryHand?.landmarks ?: emptyList()
    val handedness: Handedness get() = primaryHand?.handedness ?: Handedness.UNKNOWN
    val pose: PoseClassification get() = primaryHand?.pose ?: PoseClassification.NO_HAND
    val indexTip: NormalizedPoint? get() = primaryHand?.indexTip
    val handSpan: Float get() = primaryHand?.handSpan ?: 0f
    val hasHand: Boolean get() = primaryHand?.hasValidLandmarks == true
    val hasFace: Boolean get() = face != null && face.landmarks.isNotEmpty()
    val twoHandsDetected: Boolean get() = hands.size >= 2
    val isPointing: Boolean get() = primaryHand?.isPointing == true
}
