package com.pointtap.app.ui

import android.os.SystemClock
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.pointtap.app.ui.theme.LocalPointTapColors
import com.pointtap.app.ui.theme.PointTapAccent
import com.pointtap.app.ui.theme.PointTapOnAccent
import com.pointtap.app.ui.theme.PointTapSurfaceDark
import com.pointtap.app.ui.theme.PointTapTextDark
import com.pointtap.app.ui.theme.PointTapWarning
import com.pointtap.core.model.CalibrationMapper
import com.pointtap.core.model.CalibrationProfile
import com.pointtap.core.model.HandTrackingFrame
import com.pointtap.core.model.NormalizedPoint
import com.pointtap.core.model.TrackingHint
import com.pointtap.tracking.CoordinateTransformer
import kotlinx.coroutines.delay
import kotlin.math.hypot
import kotlin.math.roundToInt

private enum class CalibrationStage {
    INTRO,
    CAPTURING,
    SUMMARY,
}

private data class CalibrationDot(
    val title: String,
    val directionCue: String,
    val arrowDx: Float,
    val arrowDy: Float,
    val position: NormalizedPoint,
)

private val CALIBRATION_DOTS = listOf(
    CalibrationDot("Top left", "Aim hand comfortably up & left", -1f, -1f, NormalizedPoint(0.16f, 0.24f)),
    CalibrationDot("Top right", "Aim hand comfortably up & right", 1f, -1f, NormalizedPoint(0.84f, 0.24f)),
    CalibrationDot("Bottom right", "Aim hand comfortably down & right", 1f, 1f, NormalizedPoint(0.84f, 0.72f)),
    CalibrationDot("Bottom left", "Aim hand comfortably down & left", -1f, 1f, NormalizedPoint(0.16f, 0.72f)),
)

private const val CALIBRATION_HOLD_MS = 1_000L
private const val STEADY_THRESHOLD_NORM = 0.055f

/**
 * Guided 4-dot calibration flow:
 * 1. Intro explains *why* calibration matters (small comfortable hand box -> full phone screen)
 *    with a visual diagram and plain 3-step instructions.
 * 2. Capture guides the user corner by corner (1 s hold per corner), clearly separating the
 *    target corner marker from their live hand position and drawing the box as corners lock in.
 * 3. Summary plots the captured comfortable box so the user sees what will map to the screen.
 */
@Composable
fun CalibrationScreen(
    frame: HandTrackingFrame,
    showFaceOverlay: Boolean,
    onPreviewViewReady: (PreviewView) -> Unit,
    onComplete: (CalibrationProfile) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalPointTapColors.current
    val haptics = LocalHapticFeedback.current

    var stage by remember { mutableStateOf(CalibrationStage.INTRO) }
    var stepIndex by remember { mutableIntStateOf(0) }
    val capturedPoints = remember { mutableStateListOf<NormalizedPoint>() }
    var pendingProfile by remember { mutableStateOf<CalibrationProfile?>(null) }

    var holdProgress by remember { mutableFloatStateOf(0f) }
    var holdStartedAtMs by remember { mutableStateOf<Long?>(null) }
    var holdAnchorTip by remember { mutableStateOf<NormalizedPoint?>(null) }
    var movedWhileHolding by remember { mutableStateOf(false) }
    val samples = remember { mutableStateListOf<Pair<Long, NormalizedPoint>>() }
    var errorNote by remember { mutableStateOf<String?>(null) }

    val latestFrame by rememberUpdatedState(frame)

    fun resetCapture() {
        capturedPoints.clear()
        pendingProfile = null
        stepIndex = 0
        holdStartedAtMs = null
        holdAnchorTip = null
        movedWhileHolding = false
        samples.clear()
        holdProgress = 0f
        errorNote = null
    }

    // Track finger steadiness while pointing during CAPTURING stage.
    LaunchedEffect(stage, stepIndex, frame.timestampMs, frame.isPointing, frame.indexTip) {
        if (stage != CalibrationStage.CAPTURING || stepIndex >= CALIBRATION_DOTS.size) {
            return@LaunchedEffect
        }
        val tip = frame.indexTip
        if (!frame.isPointing || tip == null) {
            holdStartedAtMs = null
            holdAnchorTip = null
            movedWhileHolding = false
            samples.clear()
            holdProgress = 0f
            return@LaunchedEffect
        }

        val now = SystemClock.uptimeMillis()
        val anchor = holdAnchorTip
        if (anchor == null) {
            holdAnchorTip = tip
            holdStartedAtMs = now
            movedWhileHolding = false
            samples.clear()
            samples.add(now to tip)
            holdProgress = 0f
            return@LaunchedEffect
        }

        if (hypot(tip.x - anchor.x, tip.y - anchor.y) > STEADY_THRESHOLD_NORM) {
            movedWhileHolding = true
            holdAnchorTip = tip
            holdStartedAtMs = now
            samples.clear()
            samples.add(now to tip)
            holdProgress = 0f
            return@LaunchedEffect
        }

        movedWhileHolding = false
        samples.add(now to tip)
        samples.removeAll { (t, _) -> now - t > 600L }
    }

    // Smooth 1 s hold timer while CAPTURING.
    LaunchedEffect(stage, stepIndex) {
        if (stage != CalibrationStage.CAPTURING) return@LaunchedEffect

        while (stage == CalibrationStage.CAPTURING && stepIndex < CALIBRATION_DOTS.size) {
            val started = holdStartedAtMs
            if (started != null && latestFrame.isPointing) {
                val elapsed = (SystemClock.uptimeMillis() - started).coerceAtLeast(0L)
                holdProgress = (elapsed.toFloat() / CALIBRATION_HOLD_MS).coerceIn(0f, 1f)
                if (elapsed >= CALIBRATION_HOLD_MS && samples.isNotEmpty()) {
                    val avgX = samples.map { it.second.x }.average().toFloat()
                    val avgY = samples.map { it.second.y }.average().toFloat()
                    capturedPoints.add(NormalizedPoint(avgX, avgY))
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)

                    holdStartedAtMs = null
                    holdAnchorTip = null
                    movedWhileHolding = false
                    samples.clear()
                    holdProgress = 0f
                    errorNote = null

                    if (capturedPoints.size == 4) {
                        val tl = capturedPoints[0]
                        val tr = capturedPoints[1]
                        val br = capturedPoints[2]
                        val bl = capturedPoints[3]
                        if (CalibrationMapper.isValidQuad(tl, tr, br, bl)) {
                            pendingProfile = CalibrationProfile(
                                topLeft = tl,
                                topRight = tr,
                                bottomRight = br,
                                bottomLeft = bl,
                                targetLeft = CALIBRATION_DOTS[0].position.x,
                                targetTop = CALIBRATION_DOTS[0].position.y,
                                targetRight = CALIBRATION_DOTS[1].position.x,
                                targetBottom = CALIBRATION_DOTS[2].position.y,
                                calibratedAtMs = System.currentTimeMillis(),
                            )
                            stage = CalibrationStage.SUMMARY
                            return@LaunchedEffect
                        } else {
                            errorNote = "Those 4 points were too close together or crossed. Spread your hand slightly wider between corners and try again."
                            capturedPoints.clear()
                            stepIndex = 0
                        }
                    } else {
                        stepIndex++
                    }
                }
            } else {
                holdProgress = 0f
            }
            delay(25L)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // Keep the live front camera preview running throughout so users can position themselves comfortably.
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

        val scrimAlpha = when (stage) {
            CalibrationStage.INTRO -> 0.72f
            CalibrationStage.CAPTURING -> 0.38f
            CalibrationStage.SUMMARY -> 0.78f
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0E1116).copy(alpha = scrimAlpha)),
        )

        if (stage == CalibrationStage.CAPTURING) {
            HandLandmarksOverlay(
                frame = frame,
                showFaceOverlay = showFaceOverlay,
                showHandSkeleton = true,
                calibrationZone = null,
                modifier = Modifier.fillMaxSize(),
            )
        }

        when (stage) {
            CalibrationStage.INTRO -> CalibrationIntroOverlay(
                onStart = {
                    resetCapture()
                    stage = CalibrationStage.CAPTURING
                },
                onSkip = onCancel,
                modifier = Modifier.fillMaxSize(),
            )

            CalibrationStage.CAPTURING -> CalibrationCaptureOverlay(
                frame = frame,
                stepIndex = stepIndex,
                capturedPoints = capturedPoints,
                holdProgress = holdProgress,
                movedWhileHolding = movedWhileHolding,
                errorNote = errorNote,
                onCancel = onCancel,
                onRestart = { resetCapture() },
                modifier = Modifier.fillMaxSize(),
            )

            CalibrationStage.SUMMARY -> {
                val profile = pendingProfile
                if (profile != null) {
                    CalibrationSummaryOverlay(
                        profile = profile,
                        onDone = { onComplete(profile) },
                        onRedo = {
                            resetCapture()
                            stage = CalibrationStage.CAPTURING
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun CalibrationIntroOverlay(
    onStart: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalPointTapColors.current
    Column(
        modifier = modifier
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(20.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(modifier = Modifier.height(8.dp))

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 480.dp),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
            border = BorderStroke(1.dp, semantic.outlineSubtle),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = "Set your comfortable reach",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                Text(
                    text = "Without calibration, you have to wave your arm to the edge of the camera to tap corner icons. Calibration maps a small, relaxed hand area to your entire screen.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // Clear diagram: small hand box in camera -> full phone screen.
                CalibrationConceptDiagram(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(132.dp),
                )

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    IntroStepRow("1", "Hold your phone how you normally use it.")
                    IntroStepRow("2", "Make the pointing pose (index finger up, other 3 curled) and reach comfortably toward each glowing corner. You do not need to touch or line up with the dot.")
                    IntroStepRow("3", "Hold still for 1 second as the green ring fills.")
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 480.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = onStart,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .semantics { contentDescription = "Start 4-dot calibration" },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PointTapAccent,
                    contentColor = PointTapOnAccent,
                ),
            ) {
                Text(
                    text = "Start calibration",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                )
            }
            OutlinedButton(
                onClick = onSkip,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .semantics { contentDescription = "Skip calibration and keep default area" },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                border = BorderStroke(1.dp, semantic.outlineSubtle),
            ) {
                Text("Not now (use default area)", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun IntroStepRow(number: String, text: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = PointTapAccent.copy(alpha = 0.18f),
        ) {
            Text(
                text = number,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = PointTapAccent,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun CalibrationConceptDiagram(modifier: Modifier = Modifier) {
    val bgColor = MaterialTheme.colorScheme.surfaceVariant
    val textMuted = MaterialTheme.colorScheme.onSurfaceVariant
    val outline = MaterialTheme.colorScheme.outline

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = bgColor,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            // Left: Small comfortable hand zone inside camera view.
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Canvas(modifier = Modifier.size(width = 76.dp, height = 84.dp)) {
                    drawRoundRect(
                        color = outline,
                        cornerRadius = CornerRadius(10.dp.toPx()),
                        style = Stroke(width = 2.dp.toPx()),
                    )
                    val insetX = size.width * 0.24f
                    val insetY = size.height * 0.24f
                    val boxW = size.width - insetX * 2f
                    val boxH = size.height - insetY * 2f
                    drawRect(
                        color = PointTapAccent.copy(alpha = 0.2f),
                        topLeft = Offset(insetX, insetY),
                        size = Size(boxW, boxH),
                    )
                    drawRect(
                        color = PointTapAccent,
                        topLeft = Offset(insetX, insetY),
                        size = Size(boxW, boxH),
                        style = Stroke(
                            width = 2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f),
                        ),
                    )
                    val pts = listOf(
                        Offset(insetX, insetY),
                        Offset(insetX + boxW, insetY),
                        Offset(insetX + boxW, insetY + boxH),
                        Offset(insetX, insetY + boxH),
                    )
                    pts.forEach { pt ->
                        drawCircle(color = PointTapAccent, radius = 4.dp.toPx(), center = pt)
                    }
                }
                Text("Small hand move", style = MaterialTheme.typography.labelMedium, color = textMuted)
            }

            // Center arrow.
            Text(
                text = "→",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = PointTapAccent,
            )

            // Right: Covers full phone screen.
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Canvas(modifier = Modifier.size(width = 76.dp, height = 84.dp)) {
                    val pad = 4.dp.toPx()
                    drawRoundRect(
                        color = PointTapAccent.copy(alpha = 0.16f),
                        topLeft = Offset(pad, pad),
                        size = Size(size.width - pad * 2f, size.height - pad * 2f),
                        cornerRadius = CornerRadius(10.dp.toPx()),
                    )
                    drawRoundRect(
                        color = PointTapAccent,
                        topLeft = Offset(pad, pad),
                        size = Size(size.width - pad * 2f, size.height - pad * 2f),
                        cornerRadius = CornerRadius(10.dp.toPx()),
                        style = Stroke(width = 2.5.dp.toPx()),
                    )
                    val corners = listOf(
                        Offset(pad + 6.dp.toPx(), pad + 6.dp.toPx()),
                        Offset(size.width - pad - 6.dp.toPx(), pad + 6.dp.toPx()),
                        Offset(size.width - pad - 6.dp.toPx(), size.height - pad - 6.dp.toPx()),
                        Offset(pad + 6.dp.toPx(), size.height - pad - 6.dp.toPx()),
                    )
                    corners.forEach { pt ->
                        drawCircle(color = PointTapAccent, radius = 4.dp.toPx(), center = pt)
                    }
                }
                Text("Full screen", style = MaterialTheme.typography.labelMedium, color = textMuted)
            }
        }
    }
}

@Composable
private fun CalibrationCaptureOverlay(
    frame: HandTrackingFrame,
    stepIndex: Int,
    capturedPoints: List<NormalizedPoint>,
    holdProgress: Float,
    movedWhileHolding: Boolean,
    errorNote: String?,
    onCancel: () -> Unit,
    onRestart: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalPointTapColors.current
    val currentDot = CALIBRATION_DOTS.getOrNull(stepIndex)
    val density = LocalDensity.current

    BoxWithConstraints(modifier = modifier) {
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }

        // Draw target dots, directional cue arrow, AND the user's real captured hand-box polygon.
        Canvas(modifier = Modifier.fillMaxSize()) {
            val dotRadius = 32.dp.toPx() // 64 dp target

            // Draw real captured hand corners in camera coordinates so the box builds visibly.
            if (capturedPoints.isNotEmpty() && frame.frameWidth > 0 && frame.frameHeight > 0) {
                val mappedCaptured = capturedPoints.map { pt ->
                    val px = CoordinateTransformer.mapNormalizedToViewport(
                        point = pt,
                        frameWidth = frame.frameWidth,
                        frameHeight = frame.frameHeight,
                        viewportWidth = size.width,
                        viewportHeight = size.height,
                        scaleMode = CoordinateTransformer.ScaleMode.FILL_CENTER,
                    )
                    Offset(px.x, px.y)
                }
                if (mappedCaptured.size >= 2) {
                    val path = Path().apply {
                        moveTo(mappedCaptured[0].x, mappedCaptured[0].y)
                        for (i in 1 until mappedCaptured.size) {
                            lineTo(mappedCaptured[i].x, mappedCaptured[i].y)
                        }
                    }
                    drawPath(
                        path = path,
                        color = PointTapAccent.copy(alpha = 0.85f),
                        style = Stroke(
                            width = 2.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f),
                        ),
                    )
                }
                mappedCaptured.forEachIndexed { idx, pt ->
                    drawCircle(color = Color(0xEE0E1116), radius = 10.dp.toPx(), center = pt)
                    drawCircle(color = PointTapAccent, radius = 7.dp.toPx(), center = pt)
                    // Small subtle outer ring connecting capture order.
                    if (idx == mappedCaptured.lastIndex) {
                        drawCircle(color = PointTapAccent.copy(alpha = 0.5f), radius = 14.dp.toPx(), center = pt, style = Stroke(width = 2.dp.toPx()))
                    }
                }
            }

            // Draw the 4 screen-corner guide dots.
            CALIBRATION_DOTS.forEachIndexed { idx, dot ->
                val center = Offset(dot.position.x * size.width, dot.position.y * size.height)
                val isCompleted = idx < capturedPoints.size
                val isActive = idx == stepIndex

                when {
                    isCompleted -> {
                        drawCircle(color = PointTapAccent.copy(alpha = 0.25f), radius = dotRadius, center = center)
                        drawCircle(color = PointTapAccent, radius = dotRadius, center = center, style = Stroke(width = 3.dp.toPx()))
                        // Checkmark glyph (never colour alone).
                        val check = Path().apply {
                            moveTo(center.x - 10.dp.toPx(), center.y + 1.dp.toPx())
                            lineTo(center.x - 2.dp.toPx(), center.y + 9.dp.toPx())
                            lineTo(center.x + 12.dp.toPx(), center.y - 8.dp.toPx())
                        }
                        drawPath(check, color = PointTapAccent, style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round))
                    }
                    isActive -> {
                        drawCircle(color = Color(0xB3171C23), radius = dotRadius, center = center)
                        drawCircle(color = Color.White, radius = dotRadius, center = center, style = Stroke(width = 3.dp.toPx()))
                        // Directional arrow pointing toward this corner inside the dot.
                        val tipOffset = Offset(
                            center.x + dot.arrowDx * 11.dp.toPx(),
                            center.y + dot.arrowDy * 11.dp.toPx(),
                        )
                        val tailOffset = Offset(
                            center.x - dot.arrowDx * 11.dp.toPx(),
                            center.y - dot.arrowDy * 11.dp.toPx(),
                        )
                        drawLine(
                            color = PointTapAccent,
                            start = tailOffset,
                            end = tipOffset,
                            strokeWidth = 3.5.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                        // Small arrowhead fins.
                        drawLine(
                            color = PointTapAccent,
                            start = tipOffset,
                            end = Offset(tipOffset.x - dot.arrowDx * 9.dp.toPx(), tipOffset.y),
                            strokeWidth = 3.5.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                        drawLine(
                            color = PointTapAccent,
                            start = tipOffset,
                            end = Offset(tipOffset.x, tipOffset.y - dot.arrowDy * 9.dp.toPx()),
                            strokeWidth = 3.5.dp.toPx(),
                            cap = StrokeCap.Round,
                        )

                        if (holdProgress > 0f) {
                            drawArc(
                                color = PointTapAccent,
                                startAngle = -90f,
                                sweepAngle = 360f * holdProgress,
                                useCenter = false,
                                topLeft = Offset(center.x - dotRadius - 7.dp.toPx(), center.y - dotRadius - 7.dp.toPx()),
                                size = Size((dotRadius + 7.dp.toPx()) * 2f, (dotRadius + 7.dp.toPx()) * 2f),
                                style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round),
                            )
                        }
                    }
                    else -> {
                        drawCircle(color = Color(0x44171C23), radius = 14.dp.toPx(), center = center)
                        drawCircle(color = Color(0x88F4F6F8), radius = 14.dp.toPx(), center = center, style = Stroke(width = 2.dp.toPx()))
                    }
                }
            }
        }

        // Small chip near active corner dot so eyes never leave the corner.
        if (currentDot != null) {
            val dotX = currentDot.position.x * widthPx
            val dotY = currentDot.position.y * heightPx
            val labelX = with(density) {
                if (currentDot.position.x < 0.5f) {
                    (dotX - 36.dp.toPx()).coerceAtLeast(12.dp.toPx())
                } else {
                    (dotX - 88.dp.toPx()).coerceAtMost(widthPx - 128.dp.toPx())
                }
            }
            val labelY = with(density) {
                if (currentDot.position.y < 0.5f) {
                    dotY + 44.dp.toPx()
                } else {
                    dotY - 74.dp.toPx()
                }
            }
            Surface(
                modifier = Modifier.offset { IntOffset(labelX.roundToInt(), labelY.roundToInt()) },
                shape = RoundedCornerShape(10.dp),
                color = PointTapSurfaceDark.copy(alpha = 0.9f),
                border = BorderStroke(1.dp, PointTapAccent.copy(alpha = 0.65f)),
            ) {
                Text(
                    text = "${stepIndex + 1}/4 ${currentDot.title}",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = PointTapTextDark,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }

        // Live instruction card centered safely in the middle where corners never collide.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(modifier = Modifier.height(4.dp))

            AnimatedVisibility(
                visible = true,
                enter = fadeIn(tween(150)),
                exit = fadeOut(tween(150)),
            ) {
                Surface(
                    modifier = Modifier
                        .widthIn(max = 360.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    border = BorderStroke(
                        1.dp,
                        when {
                            errorNote != null || frame.hint == TrackingHint.MORE_LIGHT -> PointTapWarning
                            holdProgress > 0.05f -> PointTapAccent
                            else -> semantic.outlineSubtle
                        },
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val remainingSec = ((1f - holdProgress) * (CALIBRATION_HOLD_MS / 1000f)).coerceAtLeast(0f)
                        Text(
                            text = when {
                                errorNote != null -> "Let's try again"
                                holdProgress > 0.05f -> "Hold still… %.1f s".format(remainingSec)
                                else -> "Corner ${stepIndex + 1} of 4 · ${currentDot?.title.orEmpty()}"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = if (holdProgress > 0.05f) PointTapAccent else MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                        )

                        Text(
                            text = errorNote ?: when {
                                frame.hint == TrackingHint.MORE_LIGHT -> "More light will help lock your fingertip."
                                frame.hint == TrackingHint.MOVE_CLOSER -> "Move closer to the camera."
                                frame.hint == TrackingHint.MOVE_BACK -> "Move slightly back from the camera."
                                !frame.hasHand -> "Raise one hand in front of the camera."
                                !frame.isPointing -> "Curl middle, ring and little fingers (only index up)."
                                movedWhileHolding -> "Slow down slightly and hold your fingertip still."
                                else -> "${currentDot?.directionCue.orEmpty()}, then hold 1 s.\nNo need to touch the dot."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (errorNote != null || frame.hint == TrackingHint.MORE_LIGHT || (!frame.isPointing && frame.hasHand)) {
                                PointTapWarning
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            textAlign = TextAlign.Center,
                        )

                        LinearProgressIndicator(
                            progress = { holdProgress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp),
                            color = PointTapAccent,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 64.dp)
                        .semantics { contentDescription = "Cancel calibration" },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    border = BorderStroke(1.dp, semantic.outlineSubtle),
                ) {
                    Text("Cancel", style = MaterialTheme.typography.labelLarge)
                }

                OutlinedButton(
                    onClick = onRestart,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 64.dp)
                        .semantics { contentDescription = "Restart calibration from corner 1" },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    border = BorderStroke(1.dp, PointTapAccent.copy(alpha = 0.6f)),
                ) {
                    Text(
                        "Restart",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
            }
        }
    }
}

@Composable
private fun CalibrationSummaryOverlay(
    profile: CalibrationProfile,
    onDone: () -> Unit,
    onRedo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalPointTapColors.current
    Column(
        modifier = modifier
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(20.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(modifier = Modifier.height(8.dp))

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 460.dp),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
            border = BorderStroke(1.dp, PointTapAccent.copy(alpha = 0.6f)),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = "✓ Reach calibrated",
                    style = MaterialTheme.typography.headlineSmall,
                    color = PointTapAccent,
                )

                Text(
                    text = "This comfortable box inside your camera view now maps to your full screen. Move slightly past these corners to reach the screen edges.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                // Plot the user's actual captured quadrilateral inside the camera frame.
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    val outline = MaterialTheme.colorScheme.outline
                    Canvas(
                        modifier = Modifier
                            .size(width = 180.dp, height = 210.dp)
                            .padding(12.dp),
                    ) {
                        drawRoundRect(
                            color = outline,
                            cornerRadius = CornerRadius(10.dp.toPx()),
                            style = Stroke(width = 2.dp.toPx()),
                        )
                        val pts = profile.corners().map { Offset(it.x * size.width, it.y * size.height) }
                        val quad = Path().apply {
                            moveTo(pts[0].x, pts[0].y)
                            lineTo(pts[1].x, pts[1].y)
                            lineTo(pts[2].x, pts[2].y)
                            lineTo(pts[3].x, pts[3].y)
                            close()
                        }
                        drawPath(quad, color = PointTapAccent.copy(alpha = 0.2f))
                        drawPath(quad, color = PointTapAccent, style = Stroke(width = 3.dp.toPx()))
                        pts.forEach { pt ->
                            drawCircle(color = Color(0xFF0E1116), radius = 6.dp.toPx(), center = pt)
                            drawCircle(color = PointTapAccent, radius = 4.dp.toPx(), center = pt)
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 460.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = onDone,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .semantics { contentDescription = "Save calibration and try cursor" },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PointTapAccent,
                    contentColor = PointTapOnAccent,
                ),
            ) {
                Text(
                    "Done — try cursor",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                )
            }
            OutlinedButton(
                onClick = onRedo,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .semantics { contentDescription = "Redo calibration" },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                border = BorderStroke(1.dp, semantic.outlineSubtle),
            ) {
                Text("Redo", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
