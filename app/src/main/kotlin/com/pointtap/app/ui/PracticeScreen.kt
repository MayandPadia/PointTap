package com.pointtap.app.ui

import android.os.SystemClock
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.pointtap.app.ui.theme.LocalPointTapColors
import com.pointtap.app.ui.theme.PointTapAccent
import com.pointtap.app.ui.theme.PointTapOnAccent
import com.pointtap.app.ui.theme.PointTapWarning
import com.pointtap.core.model.GestureState
import com.pointtap.core.model.HandTrackingFrame
import com.pointtap.core.model.NormalizedPoint
import com.pointtap.core.model.PointerMode
import com.pointtap.gesture.GestureConfig
import com.pointtap.gesture.GestureEvent
import com.pointtap.gesture.GestureSnapshot
import com.pointtap.gesture.GestureStateMachine
import com.pointtap.gesture.SwipeDirection
import com.pointtap.settings.PointTapPreferences
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

private enum class PracticeStage {
    TAP_TARGETS,
    SCROLL_LIST,
    DRAG_CARD,
    COMPLETE,
}

private data class PracticeTarget(
    val id: Int,
    val label: String,
    val position: NormalizedPoint,
)

private val PRACTICE_TARGETS = listOf(
    PracticeTarget(1, "1", NormalizedPoint(0.20f, 0.28f)),
    PracticeTarget(2, "2", NormalizedPoint(0.80f, 0.28f)),
    PracticeTarget(3, "3", NormalizedPoint(0.50f, 0.49f)),
    PracticeTarget(4, "4", NormalizedPoint(0.20f, 0.68f)),
    PracticeTarget(5, "5", NormalizedPoint(0.80f, 0.68f)),
)

private val PRACTICE_LIST_ITEMS = listOf(
    "1 · Kitchen timer",
    "2 · Music play / pause",
    "3 · Read a recipe step",
    "4 · Answer a message",
    "5 · Check weather",
    "6 · Scroll photo gallery",
    "7 · Turn down brightness",
    "8 · Open calculator",
    "9 · Bookmark an article",
    "10 · Next podcast episode",
    "11 · Check grocery list",
    "12 · Back to home screen",
)

/**
 * Interactive 3-step Practice screen driven by the real [GestureStateMachine]:
 * 1. Tap 5 targets (64 dp each) with hold-to-tap + 24 dp re-arm
 * 2. Scroll a list using the anchor + 80 dp directional swipe gesture
 * 3. Drag a card into a drop zone (cancel safely if hand is lost)
 *
 * Normal touch always keeps working, and the user may skip any step or the whole practice.
 */
@Composable
fun PracticeScreen(
    frame: HandTrackingFrame,
    cursorNormalized: NormalizedPoint?,
    preferences: PointTapPreferences,
    onPreviewViewReady: (PreviewView) -> Unit,
    onFinish: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalPointTapColors.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var stage by remember { mutableStateOf(PracticeStage.TAP_TARGETS) }
    val tappedIds = remember { mutableStateListOf<Int>() }
    val listState = rememberLazyListState()
    var scrollSwipeCount by remember { mutableIntStateOf(0) }
    var dragSuccess by remember { mutableStateOf(false) }
    var dragStatusNote by remember { mutableStateOf<String?>(null) }

    val cardHomePos = remember { NormalizedPoint(0.28f, 0.50f) }
    val dropZoneCenter = remember { NormalizedPoint(0.73f, 0.50f) }
    var cardPos by remember { mutableStateOf(cardHomePos) }
    var cardGrabbed by remember { mutableStateOf(false) }

    var rippleCounter by remember { mutableIntStateOf(0) }
    var ripplePoint by remember { mutableStateOf<NormalizedPoint?>(null) }
    var snapshot by remember { mutableStateOf(GestureSnapshot()) }

    val stateMachine = remember {
        GestureStateMachine(GestureConfig(holdDurationMs = preferences.holdDurationMs))
    }

    LaunchedEffect(preferences.holdDurationMs) {
        stateMachine.updateConfig(GestureConfig(holdDurationMs = preferences.holdDurationMs))
    }

    LaunchedEffect(stage) {
        stateMachine.reset()
        when (stage) {
            PracticeStage.TAP_TARGETS -> stateMachine.setMode(PointerMode.TAP)
            PracticeStage.SCROLL_LIST -> stateMachine.setMode(PointerMode.SCROLL)
            PracticeStage.DRAG_CARD -> {
                cardPos = cardHomePos
                cardGrabbed = false
                dragSuccess = false
                dragStatusNote = null
                stateMachine.setMode(PointerMode.DRAG)
            }
            PracticeStage.COMPLETE -> Unit
        }
    }

    val latestFrame by rememberUpdatedState(frame)
    val latestCursor by rememberUpdatedState(cursorNormalized)
    val latestStage by rememberUpdatedState(stage)
    val latestCardPos by rememberUpdatedState(cardPos)

    fun resetPractice() {
        tappedIds.clear()
        scrollSwipeCount = 0
        dragSuccess = false
        dragStatusNote = null
        cardPos = cardHomePos
        cardGrabbed = false
        stage = PracticeStage.TAP_TARGETS
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        val density = LocalDensity.current
        val widthDp = maxWidth.value
        val heightDp = maxHeight.value
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }

        // Keep CameraX bound behind a dim scrim so tracking stays active throughout practice.
        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).apply {
                    implementationMode = PreviewView.ImplementationMode.PERFORMANCE
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    keepScreenOn = true
                    onPreviewViewReady(this)
                }
            },
            update = { view -> onPreviewViewReady(view) },
            modifier = Modifier.fillMaxSize(),
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.86f)),
        )

        // Drive GestureStateMachine at ~40 Hz for smooth arc progress and exact timeouts.
        LaunchedEffect(widthDp, heightDp) {
            while (true) {
                if (latestStage != PracticeStage.COMPLETE) {
                    val now = SystemClock.uptimeMillis()
                    val snap = stateMachine.step(
                        timestampMs = now,
                        isPointing = latestFrame.isPointing,
                        cursor = latestCursor,
                        viewportWidthDp = widthDp,
                        viewportHeightDp = heightDp,
                    )
                    snapshot = snap

                    for (event in snap.events) {
                        when (event) {
                            is GestureEvent.Tap -> {
                                ripplePoint = event.point
                                rippleCounter++
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (latestStage == PracticeStage.TAP_TARGETS) {
                                    val hit = PRACTICE_TARGETS.firstOrNull { target ->
                                        target.id !in tappedIds &&
                                            hypot(
                                                (event.point.x - target.position.x) * widthDp,
                                                (event.point.y - target.position.y) * heightDp,
                                            ) <= 38f // 64 dp target radius (32 dp) + slight tolerance
                                    }
                                    if (hit != null) {
                                        tappedIds.add(hit.id)
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        if (tappedIds.size == PRACTICE_TARGETS.size) {
                                            delay(260L)
                                            stage = PracticeStage.SCROLL_LIST
                                        }
                                    }
                                }
                            }
                            is GestureEvent.ScrollAnchorSet -> {
                                ripplePoint = event.anchor
                                rippleCounter++
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                            is GestureEvent.Swipe -> {
                                if (latestStage == PracticeStage.SCROLL_LIST) {
                                    val deltaItems = when (event.direction) {
                                        SwipeDirection.DOWN -> 2
                                        SwipeDirection.UP -> -2
                                        else -> 0
                                    }
                                    if (deltaItems != 0) {
                                        val nextIdx = (listState.firstVisibleItemIndex + deltaItems)
                                            .coerceIn(0, PRACTICE_LIST_ITEMS.lastIndex)
                                        scope.launch {
                                            listState.animateScrollToItem(nextIdx)
                                        }
                                        scrollSwipeCount++
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                            }
                            GestureEvent.ScrollExit -> {
                                if (latestStage == PracticeStage.SCROLL_LIST) {
                                    // Keep user in Scroll mode during this practice step unless they tap Next.
                                    stateMachine.setMode(PointerMode.SCROLL)
                                }
                            }
                            is GestureEvent.DragStart -> {
                                if (latestStage == PracticeStage.DRAG_CARD) {
                                    val onCard = hypot(
                                        (event.point.x - latestCardPos.x) * widthDp,
                                        (event.point.y - latestCardPos.y) * heightDp,
                                    ) <= 68f
                                    if (onCard) {
                                        cardGrabbed = true
                                        dragStatusNote = "Grabbed! Move to the drop zone and hold to drop."
                                        ripplePoint = event.point
                                        rippleCounter++
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    } else {
                                        // Release drag if user held away from the card.
                                        stateMachine.reset()
                                        stateMachine.setMode(PointerMode.DRAG)
                                        dragStatusNote = "Hold directly over the card to grab it."
                                    }
                                }
                            }
                            is GestureEvent.DragMove -> {
                                if (latestStage == PracticeStage.DRAG_CARD && cardGrabbed) {
                                    cardPos = NormalizedPoint(
                                        x = event.point.x.coerceIn(0.14f, 0.86f),
                                        y = event.point.y.coerceIn(0.28f, 0.72f),
                                    )
                                }
                            }
                            is GestureEvent.DragEnd -> {
                                if (latestStage == PracticeStage.DRAG_CARD && cardGrabbed) {
                                    cardGrabbed = false
                                    val inDrop = hypot(
                                        (event.point.x - dropZoneCenter.x) * widthDp,
                                        (event.point.y - dropZoneCenter.y) * heightDp,
                                    ) <= 78f
                                    ripplePoint = event.point
                                    rippleCounter++
                                    if (inDrop) {
                                        cardPos = dropZoneCenter
                                        dragSuccess = true
                                        dragStatusNote = "Card dropped!"
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        delay(320L)
                                        stage = PracticeStage.COMPLETE
                                    } else {
                                        cardPos = cardHomePos
                                        dragStatusNote = "Missed the drop zone — try again."
                                        stateMachine.setMode(PointerMode.DRAG)
                                    }
                                }
                            }
                            GestureEvent.DragCancel -> {
                                if (latestStage == PracticeStage.DRAG_CARD && cardGrabbed) {
                                    cardGrabbed = false
                                    cardPos = cardHomePos
                                    dragStatusNote = "Hand lost — drag cancelled safely."
                                    stateMachine.setMode(PointerMode.DRAG)
                                }
                            }
                            else -> Unit
                        }
                    }
                }
                delay(25L)
            }
        }

        // Stage-specific interactive canvas/content layer.
        when (stage) {
            PracticeStage.TAP_TARGETS -> {
                TapTargetsContent(
                    tappedIds = tappedIds,
                    cursor = if (snapshot.isCursorVisible) snapshot.cursor else null,
                    widthPx = widthPx,
                    heightPx = heightPx,
                    onTouchTap = { id ->
                        if (id !in tappedIds) {
                            tappedIds.add(id)
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (tappedIds.size == PRACTICE_TARGETS.size) {
                                scope.launch {
                                    delay(220L)
                                    stage = PracticeStage.SCROLL_LIST
                                }
                            }
                        }
                    },
                )
            }

            PracticeStage.SCROLL_LIST -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(top = 128.dp, bottom = 104.dp, start = 24.dp, end = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 520.dp),
                        contentPadding = PaddingValues(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(PRACTICE_LIST_ITEMS) { item ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, semantic.outlineSubtle),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 64.dp),
                            ) {
                                Box(
                                    contentAlignment = Alignment.CenterStart,
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                                ) {
                                    Text(
                                        text = item,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            PracticeStage.DRAG_CARD -> {
                DragCardContent(
                    cardPos = cardPos,
                    dropZoneCenter = dropZoneCenter,
                    isGrabbed = cardGrabbed,
                    isSuccess = dragSuccess,
                    widthPx = widthPx,
                    heightPx = heightPx,
                    onTouchDrag = { deltaNorm ->
                        cardPos = NormalizedPoint(
                            x = (cardPos.x + deltaNorm.x).coerceIn(0.14f, 0.86f),
                            y = (cardPos.y + deltaNorm.y).coerceIn(0.28f, 0.72f),
                        )
                    },
                    onTouchDragEnd = {
                        val inDrop = hypot(
                            (cardPos.x - dropZoneCenter.x) * widthDp,
                            (cardPos.y - dropZoneCenter.y) * heightDp,
                        ) <= 78f
                        if (inDrop) {
                            cardPos = dropZoneCenter
                            dragSuccess = true
                            scope.launch {
                                delay(260L)
                                stage = PracticeStage.COMPLETE
                            }
                        } else {
                            cardPos = cardHomePos
                        }
                    },
                )
            }

            PracticeStage.COMPLETE -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 460.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, PointTapAccent.copy(alpha = 0.7f)),
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = "✓ Practice complete",
                                style = MaterialTheme.typography.headlineSmall,
                                color = PointTapAccent,
                            )
                            Text(
                                text = "Tapped ${tappedIds.size}/5 targets · $scrollSwipeCount scroll swipes · Card ${if (dragSuccess) "dropped" else "skipped"}.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Button(
                                onClick = onFinish,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 64.dp),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = PointTapAccent,
                                    contentColor = PointTapOnAccent,
                                ),
                            ) {
                                Text("Done", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
                            }
                            OutlinedButton(
                                onClick = { resetPractice() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp),
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, semantic.outlineSubtle),
                            ) {
                                Text("Practice again", color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }
        }

        // Floating HUD top instructions & bottom Skip / Next controls.
        if (stage != PracticeStage.COMPLETE) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(16.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    border = BorderStroke(
                        1.dp,
                        if (snapshot.state == GestureState.HOLDING || snapshot.state == GestureState.DRAGGING || snapshot.state == GestureState.SCROLLING) {
                            PointTapAccent.copy(alpha = 0.7f)
                        } else {
                            semantic.outlineSubtle
                        },
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { liveRegion = LiveRegionMode.Polite },
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = when (stage) {
                                    PracticeStage.TAP_TARGETS -> "Practice 1/3 · Tap ${tappedIds.size}/5 targets"
                                    PracticeStage.SCROLL_LIST -> "Practice 2/3 · Scroll ($scrollSwipeCount swipes)"
                                    PracticeStage.DRAG_CARD -> "Practice 3/3 · Drag card"
                                    PracticeStage.COMPLETE -> ""
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Hold %.1f s".format(preferences.holdDurationMs / 1000f),
                                style = MaterialTheme.typography.labelMedium,
                                color = PointTapAccent,
                            )
                        }
                        Text(
                            text = when {
                                !frame.isPointing -> "Extend index finger and curl the other 3 fingers."
                                stage == PracticeStage.TAP_TARGETS && snapshot.needsRearmMove -> "Tapped! Move at least 24 dp away to arm the next tap."
                                stage == PracticeStage.TAP_TARGETS -> "Hold still on each glowing 64 dp ring to tap it."
                                stage == PracticeStage.SCROLL_LIST && snapshot.state == GestureState.SCROLLING -> "Anchor set! Move 80 dp down or up to scroll. Hold at anchor to exit."
                                stage == PracticeStage.SCROLL_LIST -> "Hold anywhere still to drop the scroll anchor."
                                stage == PracticeStage.DRAG_CARD -> dragStatusNote ?: "Hold on the card to grab, move to the dashed box, hold to drop."
                                else -> ""
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (!frame.isPointing) PointTapWarning else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onSkip,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 64.dp)
                            .semantics { contentDescription = "Skip practice and return" },
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        border = BorderStroke(1.dp, semantic.outlineSubtle),
                    ) {
                        Text("Skip practice", style = MaterialTheme.typography.labelLarge)
                    }

                    Button(
                        onClick = {
                            stage = when (stage) {
                                PracticeStage.TAP_TARGETS -> PracticeStage.SCROLL_LIST
                                PracticeStage.SCROLL_LIST -> PracticeStage.DRAG_CARD
                                PracticeStage.DRAG_CARD -> PracticeStage.COMPLETE
                                PracticeStage.COMPLETE -> PracticeStage.COMPLETE
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 64.dp)
                            .semantics { contentDescription = "Go to next practice step" },
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (
                                (stage == PracticeStage.SCROLL_LIST && scrollSwipeCount >= 2) ||
                                (stage == PracticeStage.TAP_TARGETS && tappedIds.size >= 5) ||
                                (stage == PracticeStage.DRAG_CARD && dragSuccess)
                            ) {
                                PointTapAccent
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            contentColor = if (
                                (stage == PracticeStage.SCROLL_LIST && scrollSwipeCount >= 2) ||
                                (stage == PracticeStage.TAP_TARGETS && tappedIds.size >= 5) ||
                                (stage == PracticeStage.DRAG_CARD && dragSuccess)
                            ) {
                                PointTapOnAccent
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        ),
                    ) {
                        Text(
                            text = if (stage == PracticeStage.DRAG_CARD) "Finish" else "Next step",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        )
                    }
                }
            }

            // Cursor overlay drawn above practice UI (non-touchable).
            PointerCursorOverlay(
                cursorNormalized = snapshot.cursor,
                isVisible = snapshot.isCursorVisible,
                isPointing = frame.isPointing,
                cursorSizeDp = preferences.tuning.cursorSizeDp,
                modeChipText = when {
                    snapshot.state == GestureState.DRAGGING -> "Drag"
                    snapshot.state == GestureState.SCROLLING -> "Scroll"
                    snapshot.needsRearmMove -> "Move 24 dp"
                    stage == PracticeStage.SCROLL_LIST -> "Scroll"
                    stage == PracticeStage.DRAG_CARD -> "Drag"
                    else -> "Tap"
                },
                showTestTargets = false,
                holdProgress = snapshot.holdProgress,
                needsRearmMove = snapshot.needsRearmMove,
                scrollAnchor = if (stage == PracticeStage.SCROLL_LIST) snapshot.scrollAnchor else null,
                rippleCounter = rippleCounter,
                ripplePoint = ripplePoint,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun TapTargetsContent(
    tappedIds: List<Int>,
    cursor: NormalizedPoint?,
    widthPx: Float,
    heightPx: Float,
    onTouchTap: (Int) -> Unit,
) {
    val density = LocalDensity.current
    val nextId = PRACTICE_TARGETS.firstOrNull { it.id !in tappedIds }?.id

    Box(modifier = Modifier.fillMaxSize()) {
        PRACTICE_TARGETS.forEach { target ->
            val isTapped = target.id in tappedIds
            val isNext = target.id == nextId
            val cx = target.position.x * widthPx
            val cy = target.position.y * heightPx
            val sizePx = with(density) { 72.dp.toPx() }
            val hovering = cursor != null &&
                hypot(cursor.x * widthPx - cx, cursor.y * heightPx - cy) <= sizePx * 0.52f

            Surface(
                modifier = Modifier
                    .offset {
                        IntOffset((cx - sizePx / 2f).roundToInt(), (cy - sizePx / 2f).roundToInt())
                    }
                    .size(72.dp)
                    .clickable { onTouchTap(target.id) }
                    .semantics {
                        contentDescription = if (isTapped) {
                            "Target ${target.label} tapped"
                        } else {
                            "Tap target ${target.label}"
                        }
                    },
                shape = RoundedCornerShape(36.dp),
                color = when {
                    isTapped -> PointTapAccent.copy(alpha = 0.25f)
                    hovering -> PointTapAccent.copy(alpha = 0.28f)
                    isNext -> MaterialTheme.colorScheme.surface
                    else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)
                },
                border = BorderStroke(
                    width = if (isNext || hovering) 3.dp else 1.5.dp,
                    color = when {
                        isTapped -> PointTapAccent
                        hovering -> PointTapAccent
                        isNext -> Color.White
                        else -> Color(0x88F4F6F8)
                    },
                ),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = if (isTapped) "✓" else target.label,
                        style = MaterialTheme.typography.headlineSmall,
                        color = if (isTapped || hovering) PointTapAccent else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun DragCardContent(
    cardPos: NormalizedPoint,
    dropZoneCenter: NormalizedPoint,
    isGrabbed: Boolean,
    isSuccess: Boolean,
    widthPx: Float,
    heightPx: Float,
    onTouchDrag: (NormalizedPoint) -> Unit,
    onTouchDragEnd: () -> Unit,
) {
    val density = LocalDensity.current
    val cardW = 128.dp
    val cardH = 128.dp
    val cardWPx = with(density) { cardW.toPx() }
    val cardHPx = with(density) { cardH.toPx() }

    Box(modifier = Modifier.fillMaxSize()) {
        // Dashed drop zone.
        val dropX = dropZoneCenter.x * widthPx
        val dropY = dropZoneCenter.y * heightPx
        Canvas(modifier = Modifier.fillMaxSize()) {
            val zW = 148.dp.toPx()
            val zH = 148.dp.toPx()
            drawRoundRect(
                color = if (isSuccess) PointTapAccent.copy(alpha = 0.22f) else PointTapAccent.copy(alpha = 0.08f),
                topLeft = Offset(dropX - zW / 2f, dropY - zH / 2f),
                size = androidx.compose.ui.geometry.Size(zW, zH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(16.dp.toPx()),
            )
            drawRoundRect(
                color = PointTapAccent,
                topLeft = Offset(dropX - zW / 2f, dropY - zH / 2f),
                size = androidx.compose.ui.geometry.Size(zW, zH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(16.dp.toPx()),
                style = Stroke(
                    width = if (isGrabbed) 3.5.dp.toPx() else 2.5.dp.toPx(),
                    pathEffect = if (isSuccess) null else PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f),
                ),
            )
        }

        Box(
            modifier = Modifier
                .offset {
                    IntOffset((dropX - with(density) { 60.dp.toPx() }).roundToInt(), (dropY + with(density) { 82.dp.toPx() }).roundToInt())
                }
                .width(120.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (isSuccess) "✓ Dropped" else "Drop zone",
                style = MaterialTheme.typography.labelLarge,
                color = PointTapAccent,
                textAlign = TextAlign.Center,
            )
        }

        // Draggable card.
        val cx = cardPos.x * widthPx
        val cy = cardPos.y * heightPx
        Surface(
            modifier = Modifier
                .offset {
                    IntOffset((cx - cardWPx / 2f).roundToInt(), (cy - cardHPx / 2f).roundToInt())
                }
                .size(cardW, cardH)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDrag = { change, dragAmount ->
                            change.consume()
                            if (widthPx > 0f && heightPx > 0f) {
                                onTouchDrag(NormalizedPoint(dragAmount.x / widthPx, dragAmount.y / heightPx))
                            }
                        },
                        onDragEnd = { onTouchDragEnd() },
                        onDragCancel = { onTouchDragEnd() },
                    )
                }
                .semantics { contentDescription = "Draggable practice card" },
            shape = RoundedCornerShape(16.dp),
            color = if (isGrabbed) PointTapAccent else MaterialTheme.colorScheme.surface,
            border = BorderStroke(if (isGrabbed) 3.dp else 2.dp, PointTapAccent),
            shadowElevation = if (isGrabbed) 8.dp else 2.dp,
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = if (isGrabbed) "Moving…" else "Drag me",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = if (isGrabbed) PointTapOnAccent else MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (isGrabbed) "Hold to drop" else "Hold to grab",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isGrabbed) PointTapOnAccent.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
