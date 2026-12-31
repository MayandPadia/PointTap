package com.pointtap.gesture

import com.pointtap.core.model.GestureState
import com.pointtap.core.model.NormalizedPoint
import com.pointtap.core.model.PointerMode
import kotlin.math.abs
import kotlin.math.hypot

enum class SwipeDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT,
}

sealed interface GestureEvent {
    data class Tap(val point: NormalizedPoint) : GestureEvent
    data class LongPress(val point: NormalizedPoint) : GestureEvent
    data class DragStart(val point: NormalizedPoint) : GestureEvent
    data class DragMove(val point: NormalizedPoint) : GestureEvent
    data class DragEnd(val point: NormalizedPoint) : GestureEvent
    data object DragCancel : GestureEvent
    data class ScrollAnchorSet(val anchor: NormalizedPoint) : GestureEvent
    data class Swipe(val direction: SwipeDirection, val anchor: NormalizedPoint) : GestureEvent
    data object ScrollExit : GestureEvent
    data object Resumed : GestureEvent
}

data class GestureConfig(
    val holdDurationMs: Long = 800L,            // Configurable 400..1500 ms
    val resumeHoldDurationMs: Long = 1_500L,    // Fixed 1.5 s hold on paused badge
    val holdRadiusDp: Float = 22f,              // Allowed wobble while holding still
    val rearmDistanceDp: Float = 24f,           // Must move 24 dp away after Fired before re-arming
    val scrollTriggerDistanceDp: Float = 80f,   // Move 80 dp from anchor to swipe
    val scrollRepeatIntervalMs: Long = 450L,    // Repeat swipe while held past 80 dp
    val handLostTimeoutMs: Long = 300L,         // 0.3 s fade / safe cancel window
)

data class GestureSnapshot(
    val state: GestureState = GestureState.IDLE,
    val mode: PointerMode = PointerMode.TAP,
    val cursor: NormalizedPoint? = null,
    val holdProgress: Float = 0f,
    val scrollAnchor: NormalizedPoint? = null,
    val firedPoint: NormalizedPoint? = null,
    val needsRearmMove: Boolean = false,
    val isCursorVisible: Boolean = false,
    val activeSwipeDirection: SwipeDirection? = null,
    val events: List<GestureEvent> = emptyList(),
)

/**
 * Pure Kotlin state machine implementing PointTap's 7 gesture states:
 * IDLE, POINTING, HOLDING, FIRED, DRAGGING, SCROLLING, PAUSED.
 *
 * Safety invariant: never fires an action unless the user holds the pointing pose steadily.
 * Long press and Drag automatically revert to [PointerMode.TAP] after one completed or cancelled use.
 */
class GestureStateMachine(
    private var config: GestureConfig = GestureConfig(),
) {
    var state: GestureState = GestureState.IDLE
        private set

    var mode: PointerMode = PointerMode.TAP
        private set

    private var anchorPoint: NormalizedPoint? = null
    private var holdStartMs: Long = 0L
    private var firedPoint: NormalizedPoint? = null
    private var lastPointingMs: Long = -1L
    private var lastCursor: NormalizedPoint? = null
    private var scrollAnchor: NormalizedPoint? = null
    private var lastSwipeMs: Long = -1L
    private var activeSwipeDirection: SwipeDirection? = null
    private var wasOnPausedBadge: Boolean = false
    private var scrollExitArmed: Boolean = false

    fun updateConfig(newConfig: GestureConfig) {
        config = newConfig.copy(
            holdDurationMs = newConfig.holdDurationMs.coerceIn(400L, 1_500L),
            resumeHoldDurationMs = newConfig.resumeHoldDurationMs.coerceAtLeast(400L),
            holdRadiusDp = newConfig.holdRadiusDp.coerceAtLeast(4f),
            rearmDistanceDp = newConfig.rearmDistanceDp.coerceAtLeast(4f),
            scrollTriggerDistanceDp = newConfig.scrollTriggerDistanceDp.coerceAtLeast(24f),
        )
    }

    fun setMode(newMode: PointerMode) {
        val events = mutableListOf<GestureEvent>()
        if (state == GestureState.DRAGGING) {
            events.add(GestureEvent.DragCancel)
        }
        if (state == GestureState.SCROLLING) {
            events.add(GestureEvent.ScrollExit)
        }
        mode = newMode
        if (state != GestureState.PAUSED) {
            resetTransientState(keepCursor = true)
            state = if (lastCursor != null) GestureState.POINTING else GestureState.IDLE
        }
        // Note: callers switching mode normally consume explicit events via dedicated methods if needed.
    }

    fun pause(): List<GestureEvent> {
        val events = mutableListOf<GestureEvent>()
        if (state == GestureState.DRAGGING) {
            events.add(GestureEvent.DragCancel)
        }
        if (state == GestureState.SCROLLING) {
            events.add(GestureEvent.ScrollExit)
        }
        state = GestureState.PAUSED
        anchorPoint = null
        holdStartMs = 0L
        firedPoint = null
        scrollAnchor = null
        activeSwipeDirection = null
        scrollExitArmed = false
        wasOnPausedBadge = false
        return events
    }

    fun reset(): List<GestureEvent> {
        val events = mutableListOf<GestureEvent>()
        if (state == GestureState.DRAGGING) {
            events.add(GestureEvent.DragCancel)
        }
        mode = PointerMode.TAP
        state = GestureState.IDLE
        resetTransientState(keepCursor = false)
        lastPointingMs = -1L
        return events
    }

    /**
     * Advances the state machine by one frame.
     *
     * @param timestampMs monotonic millisecond clock
     * @param isPointing true iff primary hand is in the pointing pose
     * @param cursor normalized [0, 1] screen coordinate of smoothed index tip
     * @param viewportWidthDp screen width in dp (used for exact dp thresholds)
     * @param viewportHeightDp screen height in dp (used for exact dp thresholds)
     * @param onPausedBadge true when pointing at the floating paused badge
     */
    fun step(
        timestampMs: Long,
        isPointing: Boolean,
        cursor: NormalizedPoint?,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        onPausedBadge: Boolean = false,
    ): GestureSnapshot {
        val events = mutableListOf<GestureEvent>()
        val safeW = viewportWidthDp.coerceAtLeast(100f)
        val safeH = viewportHeightDp.coerceAtLeast(100f)

        // Handle PAUSED state independently: only holding on the paused badge for 1.5 s resumes.
        if (state == GestureState.PAUSED) {
            return handlePaused(
                timestampMs = timestampMs,
                isPointing = isPointing,
                cursor = cursor,
                onPausedBadge = onPausedBadge,
                events = events,
            )
        }

        // Handle missing hand or non-pointing pose safely: never fire by surprise.
        if (!isPointing || cursor == null) {
            val handLostElapsed = if (lastPointingMs < 0L) Long.MAX_VALUE else timestampMs - lastPointingMs
            val visible = lastCursor != null && handLostElapsed < config.handLostTimeoutMs

            if (state == GestureState.DRAGGING) {
                if (handLostElapsed >= config.handLostTimeoutMs) {
                    events.add(GestureEvent.DragCancel)
                    mode = PointerMode.TAP
                    state = GestureState.IDLE
                    resetTransientState(keepCursor = false)
                }
            } else if (state == GestureState.SCROLLING) {
                if (handLostElapsed >= config.handLostTimeoutMs) {
                    events.add(GestureEvent.ScrollExit)
                    state = GestureState.IDLE
                    resetTransientState(keepCursor = false)
                }
            } else {
                // Immediately drop any active hold when pointing pose breaks so nothing fires.
                anchorPoint = null
                holdStartMs = 0L
                if (!visible) {
                    firedPoint = null
                    lastCursor = null
                    state = GestureState.IDLE
                } else if (state == GestureState.HOLDING) {
                    state = GestureState.POINTING
                }
            }

            return GestureSnapshot(
                state = state,
                mode = mode,
                cursor = if (visible) lastCursor else null,
                holdProgress = 0f,
                scrollAnchor = scrollAnchor,
                firedPoint = firedPoint,
                needsRearmMove = state == GestureState.FIRED,
                isCursorVisible = visible,
                activeSwipeDirection = activeSwipeDirection,
                events = events,
            )
        }

        // Pointing pose active with valid cursor.
        lastPointingMs = timestampMs
        lastCursor = cursor

        return when (state) {
            GestureState.IDLE, GestureState.POINTING -> {
                anchorPoint = cursor
                holdStartMs = timestampMs
                state = GestureState.HOLDING
                snapshot(holdProgress = 0f, events = events)
            }

            GestureState.FIRED -> {
                val origin = firedPoint
                if (origin == null || distanceDp(cursor, origin, safeW, safeH) >= config.rearmDistanceDp) {
                    firedPoint = null
                    anchorPoint = cursor
                    holdStartMs = timestampMs
                    state = GestureState.HOLDING
                    snapshot(holdProgress = 0f, events = events)
                } else {
                    snapshot(holdProgress = 0f, events = events)
                }
            }

            GestureState.HOLDING -> {
                val anchor = anchorPoint ?: cursor.also {
                    anchorPoint = it
                    holdStartMs = timestampMs
                }
                if (distanceDp(cursor, anchor, safeW, safeH) > config.holdRadiusDp) {
                    // Moved beyond steady radius: reset hold at new spot.
                    anchorPoint = cursor
                    holdStartMs = timestampMs
                    snapshot(holdProgress = 0f, events = events)
                } else {
                    val elapsed = (timestampMs - holdStartMs).coerceAtLeast(0L)
                    val progress = (elapsed.toFloat() / config.holdDurationMs.toFloat()).coerceIn(0f, 1f)
                    if (elapsed >= config.holdDurationMs) {
                        handleHoldComplete(timestampMs, anchor, events)
                    } else {
                        snapshot(holdProgress = progress, events = events)
                    }
                }
            }

            GestureState.DRAGGING -> {
                events.add(GestureEvent.DragMove(cursor))
                val anchor = anchorPoint ?: cursor.also {
                    anchorPoint = it
                    holdStartMs = timestampMs
                }
                if (distanceDp(cursor, anchor, safeW, safeH) > config.holdRadiusDp) {
                    anchorPoint = cursor
                    holdStartMs = timestampMs
                    snapshot(holdProgress = 0f, events = events)
                } else {
                    val elapsed = (timestampMs - holdStartMs).coerceAtLeast(0L)
                    val progress = (elapsed.toFloat() / config.holdDurationMs.toFloat()).coerceIn(0f, 1f)
                    if (elapsed >= config.holdDurationMs) {
                        events.add(GestureEvent.DragEnd(cursor))
                        mode = PointerMode.TAP // Auto-return to Tap after one Drag use.
                        state = GestureState.FIRED
                        firedPoint = cursor
                        anchorPoint = null
                        holdStartMs = 0L
                        snapshot(holdProgress = 0f, events = events)
                    } else {
                        snapshot(holdProgress = progress, events = events)
                    }
                }
            }

            GestureState.SCROLLING -> {
                handleScrolling(timestampMs, cursor, safeW, safeH, events)
            }

            GestureState.PAUSED -> snapshot(holdProgress = 0f, events = events)
        }
    }

    private fun handleHoldComplete(
        timestampMs: Long,
        point: NormalizedPoint,
        events: MutableList<GestureEvent>,
    ): GestureSnapshot {
        return when (mode) {
            PointerMode.TAP -> {
                events.add(GestureEvent.Tap(point))
                state = GestureState.FIRED
                firedPoint = point
                anchorPoint = null
                holdStartMs = 0L
                snapshot(holdProgress = 0f, events = events)
            }

            PointerMode.LONG_PRESS -> {
                events.add(GestureEvent.LongPress(point))
                mode = PointerMode.TAP // Auto-return to Tap after one Long press use.
                state = GestureState.FIRED
                firedPoint = point
                anchorPoint = null
                holdStartMs = 0L
                snapshot(holdProgress = 0f, events = events)
            }

            PointerMode.DRAG -> {
                events.add(GestureEvent.DragStart(point))
                state = GestureState.DRAGGING
                anchorPoint = point
                holdStartMs = timestampMs
                firedPoint = null
                snapshot(holdProgress = 0f, events = events)
            }

            PointerMode.SCROLL -> {
                events.add(GestureEvent.ScrollAnchorSet(point))
                state = GestureState.SCROLLING
                scrollAnchor = point
                anchorPoint = point
                holdStartMs = timestampMs
                lastSwipeMs = -1L
                activeSwipeDirection = null
                // Require leaving the anchor before holding at the anchor exits scroll mode.
                scrollExitArmed = false
                snapshot(holdProgress = 0f, events = events)
            }
        }
    }

    private fun handleScrolling(
        timestampMs: Long,
        cursor: NormalizedPoint,
        widthDp: Float,
        heightDp: Float,
        events: MutableList<GestureEvent>,
    ): GestureSnapshot {
        val anchor = scrollAnchor ?: cursor.also { scrollAnchor = it }
        val dxDp = (cursor.x - anchor.x) * widthDp
        val dyDp = (cursor.y - anchor.y) * heightDp
        val distDp = hypot(dxDp, dyDp)

        if (distDp >= config.scrollTriggerDistanceDp) {
            scrollExitArmed = true
            holdStartMs = 0L
            anchorPoint = null
            val direction = if (abs(dxDp) >= abs(dyDp)) {
                if (dxDp > 0f) SwipeDirection.RIGHT else SwipeDirection.LEFT
            } else {
                if (dyDp > 0f) SwipeDirection.DOWN else SwipeDirection.UP
            }
            activeSwipeDirection = direction
            val shouldEmit = lastSwipeMs < 0L || timestampMs - lastSwipeMs >= config.scrollRepeatIntervalMs
            if (shouldEmit) {
                events.add(GestureEvent.Swipe(direction, anchor))
                lastSwipeMs = timestampMs
            }
            return snapshot(holdProgress = 0f, events = events)
        }

        // Inside trigger zone: clear repeat state so moving out again emits immediately.
        activeSwipeDirection = null
        lastSwipeMs = -1L

        if (distDp > config.holdRadiusDp) {
            scrollExitArmed = true
            holdStartMs = 0L
            anchorPoint = null
            return snapshot(holdProgress = 0f, events = events)
        }

        // Back at the anchor: hold still for holdDurationMs to exit Scroll mode cleanly.
        if (!scrollExitArmed) {
            return snapshot(holdProgress = 0f, events = events)
        }

        if (holdStartMs == 0L) {
            holdStartMs = timestampMs
            anchorPoint = anchor
        }
        val elapsed = (timestampMs - holdStartMs).coerceAtLeast(0L)
        val progress = (elapsed.toFloat() / config.holdDurationMs.toFloat()).coerceIn(0f, 1f)
        return if (elapsed >= config.holdDurationMs) {
            events.add(GestureEvent.ScrollExit)
            mode = PointerMode.TAP
            state = GestureState.FIRED
            firedPoint = anchor
            scrollAnchor = null
            scrollExitArmed = false
            anchorPoint = null
            holdStartMs = 0L
            snapshot(holdProgress = 0f, events = events)
        } else {
            snapshot(holdProgress = progress, events = events)
        }
    }

    private fun handlePaused(
        timestampMs: Long,
        isPointing: Boolean,
        cursor: NormalizedPoint?,
        onPausedBadge: Boolean,
        events: MutableList<GestureEvent>,
    ): GestureSnapshot {
        if (!isPointing || cursor == null || !onPausedBadge) {
            wasOnPausedBadge = false
            holdStartMs = 0L
            return GestureSnapshot(
                state = GestureState.PAUSED,
                mode = mode,
                cursor = if (isPointing) cursor else null,
                holdProgress = 0f,
                isCursorVisible = false,
                events = events,
            )
        }

        if (!wasOnPausedBadge) {
            wasOnPausedBadge = true
            holdStartMs = timestampMs
        }
        val elapsed = (timestampMs - holdStartMs).coerceAtLeast(0L)
        val progress = (elapsed.toFloat() / config.resumeHoldDurationMs.toFloat()).coerceIn(0f, 1f)
        return if (elapsed >= config.resumeHoldDurationMs) {
            events.add(GestureEvent.Resumed)
            wasOnPausedBadge = false
            holdStartMs = 0L
            state = GestureState.FIRED
            firedPoint = cursor
            lastCursor = cursor
            lastPointingMs = timestampMs
            snapshot(holdProgress = 0f, events = events)
        } else {
            GestureSnapshot(
                state = GestureState.PAUSED,
                mode = mode,
                cursor = cursor,
                holdProgress = progress,
                isCursorVisible = false,
                events = events,
            )
        }
    }

    private fun resetTransientState(keepCursor: Boolean) {
        anchorPoint = null
        holdStartMs = 0L
        firedPoint = null
        scrollAnchor = null
        activeSwipeDirection = null
        lastSwipeMs = -1L
        scrollExitArmed = false
        wasOnPausedBadge = false
        if (!keepCursor) {
            lastCursor = null
        }
    }

    private fun snapshot(
        holdProgress: Float,
        events: List<GestureEvent>,
    ): GestureSnapshot = GestureSnapshot(
        state = state,
        mode = mode,
        cursor = lastCursor,
        holdProgress = holdProgress,
        scrollAnchor = scrollAnchor,
        firedPoint = firedPoint,
        needsRearmMove = state == GestureState.FIRED,
        isCursorVisible = lastCursor != null,
        activeSwipeDirection = activeSwipeDirection,
        events = events,
    )

    private fun distanceDp(
        a: NormalizedPoint,
        b: NormalizedPoint,
        widthDp: Float,
        heightDp: Float,
    ): Float = hypot((a.x - b.x) * widthDp, (a.y - b.y) * heightDp)
}
