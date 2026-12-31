package com.pointtap.app.ui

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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.pointtap.app.ui.theme.LocalPointTapColors
import com.pointtap.app.ui.theme.PointTapAccent
import com.pointtap.app.ui.theme.PointTapError
import com.pointtap.app.ui.theme.PointTapOnAccent
import com.pointtap.app.ui.theme.PointTapWarning
import com.pointtap.core.model.CalibrationProfile
import com.pointtap.core.model.DelegateType
import com.pointtap.core.model.FrameRateMode
import com.pointtap.core.model.HandTrackingFrame
import com.pointtap.core.model.NormalizedPoint
import com.pointtap.core.model.PointerTuning
import com.pointtap.core.model.PoseClassification
import com.pointtap.core.model.TrackingCameraState
import com.pointtap.core.model.TrackingHint
import com.pointtap.settings.PointTapPreferences
import kotlin.math.roundToInt

enum class PreviewBackdrop {
    FULL,
    DIM,
    HIDDEN,
}

private enum class M2StatusGlyph {
    SOLID_DOT,
    HALF_RING,
    HOLLOW_RING,
    SQUARE,
    PAUSE_BARS,
    TRIANGLE,
    CROSS,
}

private data class M2StatusPresentation(
    val label: String,
    val detail: String,
    val color: Color,
    val glyph: M2StatusGlyph,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MilestoneTwoScreen(
    cameraState: TrackingCameraState,
    frame: HandTrackingFrame,
    cursorNormalized: NormalizedPoint?,
    isCursorVisible: Boolean,
    holdProgress: Float,
    needsRearmMove: Boolean,
    rippleCounter: Int,
    ripplePoint: NormalizedPoint?,
    tappedTargetIds: Set<String>,
    errorMessage: String?,
    isUserStopped: Boolean,
    preferences: PointTapPreferences,
    isCursorMode: Boolean,
    backdrop: PreviewBackdrop,
    onPreviewViewReady: (PreviewView) -> Unit,
    onToggleRunning: () -> Unit,
    onOpenCalibration: () -> Unit,
    onOpenPractice: () -> Unit,
    onToggleCursorMode: () -> Unit,
    onCycleBackdrop: () -> Unit,
    onUpdateTuning: (PointerTuning) -> Unit,
    onUpdateHoldDurationMs: (Long) -> Unit,
    onResetCalibration: () -> Unit,
    onToggleFace: (Boolean) -> Unit,
    onToggleLandmarks: (Boolean) -> Unit,
    onToggleStats: (Boolean) -> Unit,
    onToggleTheme: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalPointTapColors.current
    var showTuneSheet by rememberSaveable { mutableStateOf(false) }

    val status = buildM2Status(
        cameraState = cameraState,
        frame = frame,
        isUserStopped = isUserStopped,
        mutedColor = semantic.mutedText,
    )

    val effectiveBackdrop = if (isCursorMode) backdrop else PreviewBackdrop.FULL

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Keep PreviewView attached so CameraX stays bound seamlessly in all backdrop modes.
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

        // Backdrop dimming / solid cover for clear cursor visibility.
        val backdropAlpha = when (effectiveBackdrop) {
            PreviewBackdrop.FULL -> 0f
            PreviewBackdrop.DIM -> 0.72f
            PreviewBackdrop.HIDDEN -> 1f
        }
        if (backdropAlpha > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background.copy(alpha = backdropAlpha)),
            )
        }

        // Simultaneous face contours + both hand skeletons + calibrated box.
        AnimatedVisibility(
            visible = cameraState == TrackingCameraState.ACTIVE &&
                !isUserStopped &&
                effectiveBackdrop != PreviewBackdrop.HIDDEN &&
                (preferences.showLandmarks || preferences.showFaceOverlay),
            enter = fadeIn(animationSpec = tween(150)),
            exit = fadeOut(animationSpec = tween(150)),
            modifier = Modifier.fillMaxSize(),
        ) {
            HandLandmarksOverlay(
                frame = frame,
                showFaceOverlay = preferences.showFaceOverlay,
                showHandSkeleton = preferences.showLandmarks,
                calibrationZone = if (preferences.showLandmarks) preferences.calibration else null,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Smoothed One Euro cursor + 64 dp corner/center hold-to-tap test targets (Cursor view).
        if (isCursorMode && cameraState == TrackingCameraState.ACTIVE && !isUserStopped) {
            PointerCursorOverlay(
                cursorNormalized = cursorNormalized,
                isVisible = isCursorVisible,
                isPointing = frame.isPointing,
                cursorSizeDp = preferences.tuning.cursorSizeDp,
                modeChipText = when {
                    needsRearmMove -> "Move 24 dp"
                    frame.twoHandsDetected -> "Tap · 1st hand"
                    preferences.calibration.isCustomCalibrated -> "Tap"
                    else -> "Default"
                },
                showTestTargets = true,
                holdProgress = holdProgress,
                needsRearmMove = needsRearmMove,
                rippleCounter = rippleCounter,
                ripplePoint = ripplePoint,
                tappedTargetIds = tappedTargetIds,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Scrim when camera is stopped or unavailable.
        val showOverlayCard = isUserStopped ||
            cameraState == TrackingCameraState.CAMERA_IN_USE ||
            cameraState == TrackingCameraState.ERROR
        AnimatedVisibility(
            visible = showOverlayCard,
            enter = fadeIn(animationSpec = tween(150)),
            exit = fadeOut(animationSpec = tween(150)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(semantic.scrim),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier
                        .padding(horizontal = 24.dp)
                        .widthIn(max = 420.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, semantic.outlineSubtle),
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        M2StatusGlyphIcon(
                            glyph = status.glyph,
                            color = status.color,
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            text = status.label,
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = errorMessage ?: status.detail,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // HUD chrome (top status + bottom 64 dp bar).
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top bar.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    border = BorderStroke(1.dp, semantic.outlineSubtle),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .semantics {
                            liveRegion = LiveRegionMode.Polite
                            stateDescription = "${status.label}. ${status.detail}"
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        M2StatusGlyphIcon(
                            glyph = status.glyph,
                            color = status.color,
                            modifier = Modifier.size(16.dp),
                        )
                        Column {
                            Text(
                                text = status.label,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val countsText = buildCountsLine(frame)
                            if (preferences.showStats && cameraState == TrackingCameraState.ACTIVE && !isUserStopped) {
                                val fps = if (frame.fps > 0f) "${frame.fps.roundToInt()} fps" else "-- fps"
                                val handMs = if (frame.inferenceLatencyMs > 0L) "H:${frame.inferenceLatencyMs}ms" else "H:--"
                                val facePart = if (preferences.showFaceOverlay) {
                                    if (frame.faceLatencyMs > 0L) " · F:${frame.faceLatencyMs}ms" else " · F:--"
                                } else ""
                                val del = when (frame.delegate) {
                                    DelegateType.GPU -> "GPU"
                                    DelegateType.CPU -> "CPU"
                                    DelegateType.UNINITIALIZED -> "..."
                                }
                                Text(
                                    text = "$countsText · $fps · $handMs$facePart · $del",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            } else {
                                Text(
                                    text = countsText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isCursorMode) {
                        M2CompactChip(
                            label = when (backdrop) {
                                PreviewBackdrop.FULL -> "Cam"
                                PreviewBackdrop.DIM -> "Dim"
                                PreviewBackdrop.HIDDEN -> "Dark"
                            },
                            active = backdrop != PreviewBackdrop.FULL,
                            contentDescription = "Cycle camera preview backdrop",
                            onClick = onCycleBackdrop,
                        )
                    }
                    M2CompactChip(
                        label = "Tune",
                        active = showTuneSheet,
                        contentDescription = "Open cursor smoothing and overlay settings",
                        onClick = { showTuneSheet = true },
                    )
                }
            }

            // Bottom section: contextual hint + 3 primary 64 dp buttons.
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val hintText = if (cameraState == TrackingCameraState.ACTIVE && !isUserStopped) {
                    buildM2Hint(frame, preferences.calibration, isCursorMode)
                } else null

                AnimatedVisibility(
                    visible = hintText != null,
                    enter = fadeIn(animationSpec = tween(150)),
                    exit = fadeOut(animationSpec = tween(150)),
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (frame.hint == TrackingHint.MORE_LIGHT ||
                                frame.hint == TrackingHint.MOVE_CLOSER ||
                                frame.hint == TrackingHint.MOVE_BACK
                            ) {
                                PointTapWarning.copy(alpha = 0.7f)
                            } else {
                                semantic.outlineSubtle
                            },
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = hintText.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (preferences.showStats && cursorNormalized != null && isCursorVisible) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "%.2f, %.2f".format(cursorNormalized.x, cursorNormalized.y),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = PointTapAccent,
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Stop / Start (64 dp).
                    Button(
                        onClick = onToggleRunning,
                        modifier = Modifier
                            .weight(0.95f)
                            .heightIn(min = 64.dp)
                            .semantics {
                                contentDescription = if (isUserStopped) "Start camera tracking" else "Stop camera tracking"
                            },
                        shape = RoundedCornerShape(16.dp),
                        colors = if (isUserStopped) {
                            ButtonDefaults.buttonColors(
                                containerColor = PointTapAccent,
                                contentColor = PointTapOnAccent,
                            )
                        } else {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                                contentColor = MaterialTheme.colorScheme.onSurface,
                            )
                        },
                        border = if (isUserStopped) null else BorderStroke(1.5.dp, PointTapError),
                        contentPadding = PaddingValues(horizontal = 6.dp),
                    ) {
                        M2StatusGlyphIcon(
                            glyph = if (isUserStopped) M2StatusGlyph.SOLID_DOT else M2StatusGlyph.SQUARE,
                            color = if (isUserStopped) PointTapOnAccent else PointTapError,
                            modifier = Modifier.size(12.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isUserStopped) "Start" else "Stop",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                        )
                    }

                    // Practice (64 dp) — primary accent CTA once calibrated.
                    Button(
                        onClick = onOpenPractice,
                        modifier = Modifier
                            .weight(1.1f)
                            .heightIn(min = 64.dp)
                            .semantics { contentDescription = "Open interactive practice screen" },
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PointTapAccent,
                            contentColor = PointTapOnAccent,
                        ),
                        contentPadding = PaddingValues(horizontal = 6.dp),
                    ) {
                        Text(
                            text = "Practice",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                        )
                    }

                    // Calibrate (64 dp).
                    OutlinedButton(
                        onClick = onOpenCalibration,
                        enabled = cameraState == TrackingCameraState.ACTIVE || !isUserStopped,
                        modifier = Modifier
                            .weight(1.05f)
                            .heightIn(min = 64.dp)
                            .semantics { contentDescription = "Open four-dot calibration screen" },
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (!preferences.calibration.isCustomCalibrated) PointTapAccent else semantic.outlineSubtle,
                        ),
                        contentPadding = PaddingValues(horizontal = 6.dp),
                    ) {
                        Text(
                            text = "Calibrate",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                        )
                    }

                    // Cursor / Camera view switch (64 dp).
                    OutlinedButton(
                        onClick = onToggleCursorMode,
                        modifier = Modifier
                            .weight(0.95f)
                            .heightIn(min = 64.dp)
                            .semantics {
                                contentDescription = if (isCursorMode) {
                                    "Switch to full camera landmarks view"
                                } else {
                                    "Switch to cursor test view"
                                }
                            },
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isCursorMode) PointTapAccent else semantic.outlineSubtle,
                        ),
                        contentPadding = PaddingValues(horizontal = 6.dp),
                    ) {
                        Text(
                            text = if (isCursorMode) "Hands" else "Cursor",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }

    if (showTuneSheet) {
        ModalBottomSheet(
            onDismissRequest = { showTuneSheet = false },
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = "Cursor & Overlay",
                    style = MaterialTheme.typography.headlineSmall,
                )

                val tuning = preferences.tuning

                TuningSlider(
                    title = "Hold time to tap",
                    valueLabel = "%.1f s".format(preferences.holdDurationMs / 1000f),
                    value = preferences.holdDurationMs.toFloat(),
                    range = 400f..1500f,
                    onChange = { onUpdateHoldDurationMs(((it / 100f).roundToInt() * 100L).coerceIn(400L, 1_500L)) },
                )

                TuningSlider(
                    title = "Smoothing (One Euro)",
                    valueLabel = "${(tuning.smoothing * 100).roundToInt()}%",
                    value = tuning.smoothing,
                    range = 0f..1f,
                    onChange = { onUpdateTuning(tuning.copy(smoothing = it)) },
                )

                TuningSlider(
                    title = "Sensitivity",
                    valueLabel = "%.2fx".format(tuning.sensitivity),
                    value = tuning.sensitivity,
                    range = 0.6f..1.8f,
                    onChange = { onUpdateTuning(tuning.copy(sensitivity = it)) },
                )

                TuningSlider(
                    title = "Cursor size",
                    valueLabel = "${tuning.cursorSizeDp.roundToInt()} dp",
                    value = tuning.cursorSizeDp,
                    range = 24f..48f,
                    onChange = { onUpdateTuning(tuning.copy(cursorSizeDp = it)) },
                )

                ToggleRow("Face detection & mesh", preferences.showFaceOverlay, onToggleFace)
                ToggleRow("Hand skeletons & zone", preferences.showLandmarks, onToggleLandmarks)
                ToggleRow("Show FPS & latency stats", preferences.showStats, onToggleStats)
                ToggleRow("Dark theme", preferences.isDarkTheme, onToggleTheme)

                if (preferences.calibration.isCustomCalibrated) {
                    OutlinedButton(
                        onClick = onResetCalibration,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, PointTapError.copy(alpha = 0.7f)),
                    ) {
                        Text("Reset calibration to default", color = PointTapError)
                    }
                }
            }
        }
    }
}

@Composable
private fun TuningSlider(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(valueLabel, style = MaterialTheme.typography.labelLarge, color = PointTapAccent)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = PointTapAccent,
                activeTrackColor = PointTapAccent,
            ),
            modifier = Modifier.semantics { contentDescription = "$title $valueLabel" },
        )
    }
}

@Composable
private fun ToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.semantics { contentDescription = title },
        )
    }
}

@Composable
private fun M2CompactChip(
    label: String,
    active: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val semantic = LocalPointTapColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        border = BorderStroke(
            width = 1.dp,
            color = if (active) PointTapAccent.copy(alpha = 0.8f) else semantic.outlineSubtle,
        ),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .semantics { this.contentDescription = contentDescription },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun M2StatusGlyphIcon(
    glyph: M2StatusGlyph,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val r = minOf(w, h) / 2f
        val center = Offset(w / 2f, h / 2f)
        val stroke = Stroke(width = (r * 0.34f).coerceAtLeast(2f), cap = StrokeCap.Round)

        when (glyph) {
            M2StatusGlyph.SOLID_DOT -> drawCircle(color = color, radius = r * 0.85f, center = center)
            M2StatusGlyph.HALF_RING -> {
                drawCircle(color = color, radius = r * 0.8f, center = center, style = stroke)
                drawArc(
                    color = color,
                    startAngle = -90f,
                    sweepAngle = 180f,
                    useCenter = true,
                    topLeft = Offset(center.x - r * 0.8f, center.y - r * 0.8f),
                    size = Size(r * 1.6f, r * 1.6f),
                )
            }
            M2StatusGlyph.HOLLOW_RING -> drawCircle(color = color, radius = r * 0.8f, center = center, style = stroke)
            M2StatusGlyph.SQUARE -> drawRect(color = color, topLeft = Offset(w * 0.16f, h * 0.16f), size = Size(w * 0.68f, h * 0.68f))
            M2StatusGlyph.PAUSE_BARS -> {
                val barW = w * 0.24f
                drawRect(color = color, topLeft = Offset(w * 0.2f, h * 0.15f), size = Size(barW, h * 0.7f))
                drawRect(color = color, topLeft = Offset(w * 0.56f, h * 0.15f), size = Size(barW, h * 0.7f))
            }
            M2StatusGlyph.TRIANGLE -> {
                val path = Path().apply {
                    moveTo(w / 2f, h * 0.1f)
                    lineTo(w * 0.92f, h * 0.88f)
                    lineTo(w * 0.08f, h * 0.88f)
                    close()
                }
                drawPath(path = path, color = color, style = stroke)
            }
            M2StatusGlyph.CROSS -> {
                drawLine(color = color, start = Offset(w * 0.2f, h * 0.2f), end = Offset(w * 0.8f, h * 0.8f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(color = color, start = Offset(w * 0.8f, h * 0.2f), end = Offset(w * 0.2f, h * 0.8f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
        }
    }
}

private fun buildCountsLine(frame: HandTrackingFrame): String {
    val handsText = when (frame.hands.size) {
        0 -> "0 hands"
        1 -> "1 hand"
        else -> "2 hands"
    }
    return if (frame.hasFace) "$handsText · Face" else handsText
}

private fun buildM2Status(
    cameraState: TrackingCameraState,
    frame: HandTrackingFrame,
    isUserStopped: Boolean,
    mutedColor: Color,
): M2StatusPresentation = when {
    isUserStopped -> M2StatusPresentation("Camera stopped", "Tap Start to resume.", mutedColor, M2StatusGlyph.SQUARE)
    cameraState == TrackingCameraState.CAMERA_IN_USE -> M2StatusPresentation("Camera in use", "Another app is using the camera.", PointTapWarning, M2StatusGlyph.TRIANGLE)
    cameraState == TrackingCameraState.ERROR -> M2StatusPresentation("Camera error", "Could not start tracking.", PointTapError, M2StatusGlyph.CROSS)
    cameraState == TrackingCameraState.STARTING || cameraState == TrackingCameraState.STOPPED -> M2StatusPresentation("Starting camera", "Loading hand & face models…", mutedColor, M2StatusGlyph.HOLLOW_RING)
    frame.pose == PoseClassification.POINTING -> M2StatusPresentation("Pointing", "Cursor following index fingertip", PointTapAccent, M2StatusGlyph.SOLID_DOT)
    frame.pose == PoseClassification.NOT_POINTING -> M2StatusPresentation("Hand seen", "Curl middle, ring and little fingers", PointTapWarning, M2StatusGlyph.HALF_RING)
    frame.frameRateMode == FrameRateMode.LOW_POWER_IDLE -> M2StatusPresentation("Power saving", "No hand for 10 s · 5 fps", mutedColor, M2StatusGlyph.PAUSE_BARS)
    else -> M2StatusPresentation("No hand", "Raise hand to show cursor", mutedColor, M2StatusGlyph.HOLLOW_RING)
}

private fun buildM2Hint(
    frame: HandTrackingFrame,
    calibration: CalibrationProfile,
    isCursorMode: Boolean,
): String? = when {
    frame.hint == TrackingHint.MORE_LIGHT -> "More light will improve tracking stability."
    frame.hint == TrackingHint.MOVE_CLOSER -> "Move closer so your hand fills more of the view."
    frame.hint == TrackingHint.MOVE_BACK -> "Move slightly back so both hands stay in view."
    frame.hint == TrackingHint.LOW_POWER_IDLE -> "No hand for 10 s — lowered frame rate to save battery."
    frame.twoHandsDetected && frame.isPointing -> "Two hands detected — cursor follows your first hand."
    !frame.hasHand -> if (isCursorMode) "Point with your index finger to move the 32 dp cursor." else "Show one or both hands and your face to preview landmarks."
    !frame.isPointing -> "Extend index finger and curl middle, ring and little fingers."
    !calibration.isCustomCalibrated && isCursorMode -> "Tap Calibrate to map a small comfortable hand box to the full screen."
    isCursorMode -> "Move the cursor over the 5 rings to check corner reach and steadiness."
    else -> null
}
