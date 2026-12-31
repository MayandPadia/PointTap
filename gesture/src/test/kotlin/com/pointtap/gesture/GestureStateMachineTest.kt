package com.pointtap.gesture

import com.pointtap.core.model.GestureState
import com.pointtap.core.model.NormalizedPoint
import com.pointtap.core.model.PointerMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureStateMachineTest {

    private val widthDp = 400f
    private val heightDp = 800f

    @Test
    fun tapFiresAfterDefaultHoldAndRequires24DpRearm() {
        val sm = GestureStateMachine()
        val target = NormalizedPoint(0.5f, 0.5f)

        val s0 = sm.step(0L, true, target, widthDp, heightDp)
        assertEquals(GestureState.HOLDING, s0.state)
        assertEquals(0f, s0.holdProgress, 1e-4f)

        val sMid = sm.step(400L, true, target, widthDp, heightDp)
        assertEquals(GestureState.HOLDING, sMid.state)
        assertEquals(0.5f, sMid.holdProgress, 0.01f)
        assertTrue(sMid.events.isEmpty())

        val sFire = sm.step(800L, true, target, widthDp, heightDp)
        assertEquals(GestureState.FIRED, sFire.state)
        assertTrue(sFire.needsRearmMove)
        assertEquals(listOf(GestureEvent.Tap(target)), sFire.events)

        // Staying within 24 dp (10 dp move) must NOT re-arm or fire again.
        val near = NormalizedPoint(target.x + 10f / widthDp, target.y)
        val sNear = sm.step(2_000L, true, near, widthDp, heightDp)
        assertEquals(GestureState.FIRED, sNear.state)
        assertTrue(sNear.events.isEmpty())

        // Moving 30 dp away re-arms and allows a second tap after holding again.
        val far = NormalizedPoint(target.x + 30f / widthDp, target.y)
        val sRearm = sm.step(2_050L, true, far, widthDp, heightDp)
        assertEquals(GestureState.HOLDING, sRearm.state)
        assertFalse(sRearm.needsRearmMove)

        val sFire2 = sm.step(2_850L, true, far, widthDp, heightDp)
        assertEquals(GestureState.FIRED, sFire2.state)
        assertEquals(listOf(GestureEvent.Tap(far)), sFire2.events)
    }

    @Test
    fun noActionsFireDuringTwoMinutesWithoutPointingPose() {
        val sm = GestureStateMachine()
        val emitted = mutableListOf<GestureEvent>()
        var t = 0L
        while (t <= 120_000L) {
            val x = ((t / 33L) % 100) / 100f
            val y = ((t / 50L) % 100) / 100f
            val snap = sm.step(t, isPointing = false, cursor = NormalizedPoint(x, y), widthDp, heightDp)
            emitted.addAll(snap.events)
            t += 33L
        }
        assertTrue("Expected zero actions without pointing pose, got $emitted", emitted.isEmpty())
        assertEquals(GestureState.IDLE, sm.state)
    }

    @Test
    fun breakingPoseMidHoldCancelsWithoutFiring() {
        val sm = GestureStateMachine()
        val pt = NormalizedPoint(0.5f, 0.5f)
        sm.step(0L, true, pt, widthDp, heightDp)
        sm.step(700L, true, pt, widthDp, heightDp)
        val broken = sm.step(730L, false, pt, widthDp, heightDp)
        assertTrue(broken.events.isEmpty())
        assertEquals(GestureState.POINTING, broken.state)
        val hidden = sm.step(1_050L, false, null, widthDp, heightDp)
        assertFalse(hidden.isCursorVisible)
        assertEquals(GestureState.IDLE, hidden.state)
    }

    @Test
    fun longPressFiresOnceAndReturnsToTapMode() {
        val sm = GestureStateMachine(GestureConfig(holdDurationMs = 600L))
        sm.setMode(PointerMode.LONG_PRESS)
        val pt = NormalizedPoint(0.4f, 0.4f)
        sm.step(0L, true, pt, widthDp, heightDp)
        val fired = sm.step(600L, true, pt, widthDp, heightDp)
        assertEquals(listOf(GestureEvent.LongPress(pt)), fired.events)
        assertEquals(PointerMode.TAP, sm.mode)
    }

    @Test
    fun dragGrabsMovesDropsAndReturnsToTap() {
        val sm = GestureStateMachine(GestureConfig(holdDurationMs = 500L))
        sm.setMode(PointerMode.DRAG)
        val start = NormalizedPoint(0.2f, 0.5f)
        val dest = NormalizedPoint(0.8f, 0.5f)

        sm.step(0L, true, start, widthDp, heightDp)
        val grabbed = sm.step(500L, true, start, widthDp, heightDp)
        assertEquals(GestureState.DRAGGING, grabbed.state)
        assertEquals(listOf(GestureEvent.DragStart(start)), grabbed.events)

        val moving = sm.step(600L, true, dest, widthDp, heightDp)
        assertEquals(GestureState.DRAGGING, moving.state)
        assertTrue(moving.events.contains(GestureEvent.DragMove(dest)))

        val dropped = sm.step(1_100L, true, dest, widthDp, heightDp)
        assertEquals(GestureState.FIRED, dropped.state)
        assertTrue(dropped.events.contains(GestureEvent.DragEnd(dest)))
        assertEquals(PointerMode.TAP, sm.mode)
    }

    @Test
    fun dragCancelsSafelyIfHandLostFor300Ms() {
        val sm = GestureStateMachine(GestureConfig(holdDurationMs = 400L))
        sm.setMode(PointerMode.DRAG)
        val start = NormalizedPoint(0.2f, 0.5f)
        sm.step(0L, true, start, widthDp, heightDp)
        sm.step(400L, true, start, widthDp, heightDp)
        assertEquals(GestureState.DRAGGING, sm.state)

        // Brief 150 ms blip keeps drag alive.
        val blip = sm.step(550L, false, null, widthDp, heightDp)
        assertEquals(GestureState.DRAGGING, blip.state)
        assertTrue(blip.events.isEmpty())

        // Missing >= 300 ms cancels drag safely and returns to Tap.
        val lost = sm.step(710L, false, null, widthDp, heightDp)
        assertEquals(GestureState.IDLE, lost.state)
        assertEquals(listOf(GestureEvent.DragCancel), lost.events)
        assertEquals(PointerMode.TAP, sm.mode)
    }

    @Test
    fun scrollSetsAnchorEmitsDirectionalRepeatsAndExitsAtAnchor() {
        val sm = GestureStateMachine(
            GestureConfig(
                holdDurationMs = 500L,
                scrollTriggerDistanceDp = 80f,
                scrollRepeatIntervalMs = 400L,
            ),
        )
        sm.setMode(PointerMode.SCROLL)
        val anchor = NormalizedPoint(0.5f, 0.5f)
        val down90dp = NormalizedPoint(0.5f, 0.5f + 90f / heightDp)

        sm.step(0L, true, anchor, widthDp, heightDp)
        val anchored = sm.step(500L, true, anchor, widthDp, heightDp)
        assertEquals(GestureState.SCROLLING, anchored.state)
        assertEquals(listOf(GestureEvent.ScrollAnchorSet(anchor)), anchored.events)

        val swipe1 = sm.step(600L, true, down90dp, widthDp, heightDp)
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.DOWN, anchor)), swipe1.events)

        val waiting = sm.step(850L, true, down90dp, widthDp, heightDp)
        assertTrue(waiting.events.isEmpty())

        val swipe2 = sm.step(1_000L, true, down90dp, widthDp, heightDp)
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.DOWN, anchor)), swipe2.events)

        // Return to anchor and hold to exit Scroll mode.
        sm.step(1_100L, true, anchor, widthDp, heightDp)
        val exited = sm.step(1_600L, true, anchor, widthDp, heightDp)
        assertEquals(listOf(GestureEvent.ScrollExit), exited.events)
        assertEquals(PointerMode.TAP, sm.mode)
        assertEquals(GestureState.FIRED, exited.state)
    }

    @Test
    fun pauseIgnoresNormalHoldsAndResumesAfter1500MsOnBadge() {
        val sm = GestureStateMachine()
        sm.pause()
        assertEquals(GestureState.PAUSED, sm.state)

        val pt = NormalizedPoint(0.5f, 0.5f)
        val ignored = sm.step(1_000L, true, pt, widthDp, heightDp, onPausedBadge = false)
        assertEquals(GestureState.PAUSED, ignored.state)
        assertTrue(ignored.events.isEmpty())

        sm.step(2_000L, true, pt, widthDp, heightDp, onPausedBadge = true)
        val partial = sm.step(3_000L, true, pt, widthDp, heightDp, onPausedBadge = true)
        assertEquals(GestureState.PAUSED, partial.state)
        assertTrue(partial.holdProgress > 0.6f)
        assertTrue(partial.events.isEmpty())

        val resumed = sm.step(3_500L, true, pt, widthDp, heightDp, onPausedBadge = true)
        assertEquals(listOf(GestureEvent.Resumed), resumed.events)
        assertEquals(GestureState.FIRED, resumed.state)
    }
}
