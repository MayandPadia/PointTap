package com.pointtap.app.ui

import android.os.SystemClock
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.camera.view.PreviewView
import com.pointtap.app.ui.theme.LocalPointTapColors
import com.pointtap.app.ui.theme.PointTapAccent
import com.pointtap.app.ui.theme.PointTapWarning
import com.pointtap.core.model.CalibrationMapper
import com.pointtap.core.model.CalibrationProfile
import com.pointtap.core.model.HandTrackingFrame
import com.pointtap.core.model.NormalizedPoint
import com.pointtap.core.model.TrackingHint
import kotlinx.coroutines.delay
import kotlin.math.hypot

private data class CalibrationDot(
    val label: String,
    val position: NormalizedPoint,
)

private val CALIBRATION_DOTS = listOf(
    CalibrationDot("Top left", NormalizedPoint(0.16f, 0.22f)),
    CalibrationDot("Top right", NormalizedPoint(0.84f, 0.22f)),
    CalibrationDot("Bottom right", NormalizedPoint(0.84f, 0.74f)),
    CalibrationDot("Bottom left", NormalizedPoint(0.16f, 0.74f)),
)

private const val CALIBRATION_HOLD_MS = 1_000L
private const val STEADY_THRESHOLD_NORM = 0.055f

/**
 * Four-dot calibration flow: point comfortably at each corner dot and hold steady for 1 s.
 * Captures the averaged fingertip position for each corner and builds a homography profile
 * mapping that comfortable hand area to the full screen.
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
    var stepIndex by remember { mutableIntStateOf(0) }
    val capturedPoints = remember { mutableStateListOf<NormalizedPoint>() }
    var holdProgress by remember { mutableFloatStateOf(0f) }
    var holdStartedAtMs by remember { mutableStateOf<Long?>(null) }
    var holdAnchorTip by remember { mutableStateOf<NormalizedPoint?>(null) }
    val samples = remember { mutableStateListOf<Pair<Long, NormalizedPoint>>() }
    var errorNote by remember { mutableStateOf<String?>(null) }

    val latestFrame by rememberUpdatedState(frame)
    val latestOnComplete by rememberUpdatedState(onComplete)

    // Advance 1 s dwell timer smoothly while pointing steadily.
    LaunchedEffect(stepIndex, frame.timestampMs, frame.isPointing, frame.indexTip) {
        if (stepIndex >= CALIBRATION_DOTS.size) return@LaunchedEffect
        val tip = frame.indexTip
        if (!frame.isPointing || tip == null) {
            holdStartedAtMs = null
            holdAnchorTip = null
            samples.clear()
            holdProgress = 0f
            return@LaunchedEffect
        }

        val now = SystemClock.uptimeMillis()
        val anchor = holdAnchorTip
        if (anchor == null || hypot(tip.x - anchor.x, tip.y - anchor.y) > STEADY_THRESHOLD_NORM) {
            holdAnchorTip = tip
            holdStartedAtMs = now
            samples.clear()
            samples.add(now to tip)
            holdProgress = 0f
            return@LaunchedEffect
        }

        // Smooth anchor gently while adding samples.
        samples.add(now to tip)
        samples.removeAll { (t, _) -> now - t > 600L }
    }

    LaunchedEffect(stepIndex) {
        while (stepIndex < CALIBRATION_DOTS.size) {
            val started = holdStartedAtMs
            if (started != null && latestFrame.isPointing) {
                val elapsed = (SystemClock.uptimeMillis() - started).coerceAtLeast(0L)
                holdProgress = (elapsed.toFloat() / CALIBRATION_HOLD_MS).coerceIn(0f, 1f)
                if (elapsed >= CALIBRATION_HOLD_MS && samples.isNotEmpty()) {
                    val avgX = samples.map { it.second.x }.average().toFloat()
                    val avgY = samples.map { it.second.y }.average().toFloat()
                    capturedPoints.add(NormalizedPoint(avgX, avgY))
                    holdStartedAtMs = null
                    holdAnchorTip = null
                    samples.clear()
                    holdProgress = 0f
                    errorNote = null

                    if (capturedPoints.size == 4) {
                        val tl = capturedPoints[0]
                        val tr = capturedPoints[1]
                        val br = capturedPoints[2]
                        val bl = capturedPoints[3]
                        if (CalibrationMapper.isValidQuad(tl, tr, br, bl)) {
                            latestOnComplete(
                                CalibrationProfile(
                                    topLeft = tl,
                                    topRight = tr,
                                    bottomRight = br,
                                    bottomLeft = bl,
                                    targetLeft = CALIBRATION_DOTS[0].position.x,
                                    targetTop = CALIBRATION_DOTS[0].position.y,
                                    targetRight = CALIBRATION_DOTS[1].position.x,
                                    targetBottom = CALIBRATION_DOTS[2].position.y,
                                    calibratedAtMs = System.currentTimeMillis(),
                                ),
                            )
                            return@LaunchedEffect
                        } else {
                            errorNote = "Area was too small or crossed. Try pointing farther apart toward each corner."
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

    val currentDot = CALIBRATION_DOTS.getOrNull(stepIndex)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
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

        // Slight dark scrim so the 4 dots and arc pop crisply over the live preview.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x5A0E1116)),
        )

        HandLandmarksOverlay(
            frame = frame,
            showFaceOverlay = showFaceOverlay,
            showHandSkeleton = true,
            calibrationZone = null,
            modifier = Modifier.fillMaxSize(),
        )

        // Draw all 4 dots; active dot fills clockwise with accent arc over 1 s.
        Canvas(modifier = Modifier.fillMaxSize()) {
            val dotRadius = 32.dp.toPx() // 64 dp target
            CALIBRATION_DOTS.forEachIndexed { idx, dot ->
                val center = Offset(dot.position.x * size.width, dot.position.y * size.height)
                val isCompleted = idx < capturedPoints.size
                val isActive = idx == stepIndex

                when {
                    isCompleted -> {
                        drawCircle(color = PointTapAccent.copy(alpha = 0.25f), radius = dotRadius, center = center)
                        drawCircle(color = PointTapAccent, radius = dotRadius, center = center, style = Stroke(width = 3.dp.toPx()))
                        drawCircle(color = PointTapAccent, radius = 8.dp.toPx(), center = center)
                    }
                    isActive -> {
                        drawCircle(color = Color(0x88171C23), radius = dotRadius, center = center)
                        drawCircle(color = Color.White, radius = dotRadius, center = center, style = Stroke(width = 2.5.dp.toPx()))
                        drawCircle(color = Color.White, radius = 6.dp.toPx(), center = center)
                        if (holdProgress > 0f) {
                            drawArc(
                                color = PointTapAccent,
                                startAngle = -90f,
                                sweepAngle = 360f * holdProgress,
                                useCenter = false,
                                topLeft = Offset(center.x - dotRadius - 6.dp.toPx(), center.y - dotRadius - 6.dp.toPx()),
                                size = Size((dotRadius + 6.dp.toPx()) * 2f, (dotRadius + 6.dp.toPx()) * 2f),
                                style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round),
                            )
                        }
                    }
                    else -> {
                        drawCircle(color = Color(0x33F4F6F8), radius = 14.dp.toPx(), center = center)
                        drawCircle(color = Color(0x88F4F6F8), radius = 14.dp.toPx(), center = center, style = Stroke(width = 2.dp.toPx()))
                    }
                }
            }
        }

        // Instruction banner centered between the dots.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, semantic.outlineSubtle),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "Calibrate ${stepIndex + 1} of 4 · ${currentDot?.label.orEmpty()}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = errorNote ?: when {
                            frame.hint == TrackingHint.MORE_LIGHT -> "More light will help lock your fingertip."
                            frame.hint == TrackingHint.MOVE_CLOSER -> "Move closer to the camera."
                            frame.hint == TrackingHint.MOVE_BACK -> "Move slightly back from the camera."
                            !frame.hasHand -> "Raise your hand in front of the camera."
                            !frame.isPointing -> "Extend your index finger and curl the other 3."
                            holdProgress > 0.05f -> "Hold steady… ${(holdProgress * 100).toInt()}%"
                            else -> "Point comfortably toward the glowing dot and hold 1 s."
                        },
                        fontSize = 13.sp,
                        color = if (errorNote != null || frame.hint == TrackingHint.MORE_LIGHT) {
                            PointTapWarning
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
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
                        .semantics { contentDescription = "Cancel calibration and return" },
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
                    onClick = {
                        capturedPoints.clear()
                        stepIndex = 0
                        holdStartedAtMs = null
                        holdAnchorTip = null
                        samples.clear()
                        holdProgress = 0f
                        errorNote = null
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 64.dp)
                        .semantics { contentDescription = "Restart 4-dot calibration" },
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
