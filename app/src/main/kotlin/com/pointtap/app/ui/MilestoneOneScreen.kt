package com.pointtap.app.ui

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.camera.view.PreviewView
import com.pointtap.app.ui.theme.LocalPointTapColors
import com.pointtap.app.ui.theme.PointTapAccent
import com.pointtap.app.ui.theme.PointTapError
import com.pointtap.app.ui.theme.PointTapOnAccent
import com.pointtap.app.ui.theme.PointTapWarning
import com.pointtap.core.model.DelegateType
import com.pointtap.core.model.FrameRateMode
import com.pointtap.core.model.HandTrackingFrame
import com.pointtap.core.model.PoseClassification
import com.pointtap.core.model.TrackingCameraState
import com.pointtap.core.model.TrackingHint
import kotlin.math.roundToInt

private enum class StatusGlyph {
    SOLID_DOT,
    HALF_RING,
    HOLLOW_RING,
    SQUARE,
    PAUSE_BARS,
    TRIANGLE,
    CROSS,
}

private data class StatusPresentation(
    val label: String,
    val detail: String,
    val color: Color,
    val glyph: StatusGlyph,
)

@Composable
fun CameraPermissionScreen(
    permanentlyDenied: Boolean,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalPointTapColors.current
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(24.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, semantic.outlineSubtle),
                ) {
                    Text(
                        text = "PointTap · Milestone 1",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }

                ThemeToggleButton(
                    isDarkTheme = isDarkTheme,
                    onToggle = onToggleTheme,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, semantic.outlineSubtle),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            StatusGlyphIcon(
                                glyph = StatusGlyph.HOLLOW_RING,
                                color = PointTapAccent,
                                modifier = Modifier.size(24.dp),
                            )
                            Text(
                                text = "Camera needed",
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }

                        Text(
                            text = "PointTap uses your front camera to detect your hand landmarks and highlight your index fingertip.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Text(
                                text = "100% on-device. PointTap has no internet permission and never saves camera frames.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(16.dp),
                            )
                        }

                        if (permanentlyDenied) {
                            Text(
                                text = "Camera access was denied. Open App info → Permissions → Camera to allow it.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = semantic.warning,
                            )
                        }
                    }
                }
            }

            Button(
                onClick = if (permanentlyDenied) onOpenSettings else onRequestPermission,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .semantics {
                        contentDescription = if (permanentlyDenied) {
                            "Open app settings to enable camera permission"
                        } else {
                            "Allow camera permission for hand landmark preview"
                        }
                    },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PointTapAccent,
                    contentColor = PointTapOnAccent,
                ),
            ) {
                Text(
                    text = if (permanentlyDenied) "Open app settings" else "Allow camera",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}

@Composable
fun LandmarkPreviewScreen(
    cameraState: TrackingCameraState,
    frame: HandTrackingFrame,
    errorMessage: String?,
    isUserStopped: Boolean,
    showLandmarks: Boolean,
    showStats: Boolean,
    isDarkTheme: Boolean,
    onPreviewViewReady: (PreviewView) -> Unit,
    onToggleRunning: () -> Unit,
    onToggleLandmarks: () -> Unit,
    onToggleStats: () -> Unit,
    onToggleTheme: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalPointTapColors.current
    val status = buildStatusPresentation(
        cameraState = cameraState,
        frame = frame,
        isUserStopped = isUserStopped,
        mutedColor = semantic.mutedText,
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // Full-bleed mirrored front camera preview.
        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).apply {
                    implementationMode = PreviewView.ImplementationMode.PERFORMANCE
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    keepScreenOn = true
                    onPreviewViewReady(this)
                }
            },
            update = { view ->
                onPreviewViewReady(view)
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Landmark skeleton + index fingertip reticle (landmark 8).
        AnimatedVisibility(
            visible = showLandmarks && cameraState == TrackingCameraState.ACTIVE && !isUserStopped,
            enter = fadeIn(animationSpec = tween(150)),
            exit = fadeOut(animationSpec = tween(150)),
            modifier = Modifier.fillMaxSize(),
        ) {
            HandLandmarksOverlay(
                frame = frame,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Camera stopped / unavailable scrim so state is unmistakable.
        val showOverlayCard = isUserStopped ||
            cameraState == TrackingCameraState.CAMERA_IN_USE ||
            cameraState == TrackingCameraState.ERROR
        AnimatedVisibility(
            visible = showOverlayCard,
            enter = fadeIn(animationSpec = tween(160)),
            exit = fadeOut(animationSpec = tween(160)),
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
                        StatusGlyphIcon(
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

        // Safe-area HUD chrome (top status + bottom controls).
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top bar: Status pill + quick actions.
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
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        StatusGlyphIcon(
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
                            if (showStats && cameraState == TrackingCameraState.ACTIVE && !isUserStopped) {
                                val fpsText = if (frame.fps > 0f) "${frame.fps.roundToInt()} fps" else "-- fps"
                                val latencyText = if (frame.inferenceLatencyMs > 0L) {
                                    "${frame.inferenceLatencyMs} ms"
                                } else {
                                    "-- ms"
                                }
                                val delegateText = when (frame.delegate) {
                                    DelegateType.GPU -> "GPU"
                                    DelegateType.CPU -> "CPU"
                                    DelegateType.UNINITIALIZED -> "..."
                                }
                                Text(
                                    text = "$fpsText · $latencyText · $delegateText",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            } else {
                                Text(
                                    text = status.detail,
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
                    CompactHudChip(
                        label = if (showStats) "Stats" else "No stats",
                        active = showStats,
                        contentDescription = if (showStats) {
                            "Hide frame rate and latency readout"
                        } else {
                            "Show frame rate and latency readout"
                        },
                        onClick = onToggleStats,
                    )
                    ThemeToggleButton(
                        isDarkTheme = isDarkTheme,
                        onToggle = onToggleTheme,
                    )
                }
            }

            // Bottom section: Contextual hint + 64 dp controls.
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val hintText = if (cameraState == TrackingCameraState.ACTIVE && !isUserStopped) {
                    hintToMessage(frame.hint)
                } else {
                    null
                }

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
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = hintText.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            val tip = frame.indexTip
                            if (showStats && tip != null) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Tip %.2f, %.2f".format(tip.x, tip.y),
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
                    // Primary Stop / Start control (at least 64 dp high).
                    Button(
                        onClick = onToggleRunning,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 64.dp)
                            .semantics {
                                contentDescription = if (isUserStopped) {
                                    "Start camera preview and hand tracking"
                                } else {
                                    "Stop camera preview and hand tracking"
                                }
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
                        border = if (isUserStopped) {
                            null
                        } else {
                            BorderStroke(1.5.dp, PointTapError)
                        },
                    ) {
                        StatusGlyphIcon(
                            glyph = if (isUserStopped) StatusGlyph.SOLID_DOT else StatusGlyph.SQUARE,
                            color = if (isUserStopped) PointTapOnAccent else PointTapError,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = if (isUserStopped) "Start camera" else "Stop",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        )
                    }

                    // Landmark overlay toggle (at least 64 dp high).
                    OutlinedButton(
                        onClick = onToggleLandmarks,
                        modifier = Modifier
                            .heightIn(min = 64.dp)
                            .widthIn(min = 128.dp)
                            .semantics {
                                contentDescription = if (showLandmarks) {
                                    "Hide hand landmark skeleton"
                                } else {
                                    "Show hand landmark skeleton"
                                }
                            },
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (showLandmarks) PointTapAccent else semantic.outlineSubtle,
                        ),
                    ) {
                        Text(
                            text = if (showLandmarks) "Skeleton on" else "Skeleton off",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactHudChip(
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
            color = if (active) PointTapAccent.copy(alpha = 0.7f) else semantic.outlineSubtle,
        ),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .semantics { this.contentDescription = contentDescription },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun ThemeToggleButton(
    isDarkTheme: Boolean,
    onToggle: () -> Unit,
) {
    CompactHudChip(
        label = if (isDarkTheme) "Light" else "Dark",
        active = false,
        contentDescription = if (isDarkTheme) {
            "Switch to light theme"
        } else {
            "Switch to dark theme"
        },
        onClick = onToggle,
    )
}

@Composable
private fun StatusGlyphIcon(
    glyph: StatusGlyph,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val r = (minOf(w, h) / 2f)
        val center = Offset(w / 2f, h / 2f)
        val stroke = Stroke(width = (r * 0.34f).coerceAtLeast(2f), cap = StrokeCap.Round)

        when (glyph) {
            StatusGlyph.SOLID_DOT -> {
                drawCircle(color = color, radius = r * 0.85f, center = center)
            }
            StatusGlyph.HALF_RING -> {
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
            StatusGlyph.HOLLOW_RING -> {
                drawCircle(color = color, radius = r * 0.8f, center = center, style = stroke)
            }
            StatusGlyph.SQUARE -> {
                drawRect(
                    color = color,
                    topLeft = Offset(w * 0.16f, h * 0.16f),
                    size = Size(w * 0.68f, h * 0.68f),
                )
            }
            StatusGlyph.PAUSE_BARS -> {
                val barW = w * 0.24f
                drawRect(color = color, topLeft = Offset(w * 0.2f, h * 0.15f), size = Size(barW, h * 0.7f))
                drawRect(color = color, topLeft = Offset(w * 0.56f, h * 0.15f), size = Size(barW, h * 0.7f))
            }
            StatusGlyph.TRIANGLE -> {
                val path = Path().apply {
                    moveTo(w / 2f, h * 0.1f)
                    lineTo(w * 0.92f, h * 0.88f)
                    lineTo(w * 0.08f, h * 0.88f)
                    close()
                }
                drawPath(path = path, color = color, style = stroke)
            }
            StatusGlyph.CROSS -> {
                drawLine(
                    color = color,
                    start = Offset(w * 0.2f, h * 0.2f),
                    end = Offset(w * 0.8f, h * 0.8f),
                    strokeWidth = stroke.width,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = color,
                    start = Offset(w * 0.8f, h * 0.2f),
                    end = Offset(w * 0.2f, h * 0.8f),
                    strokeWidth = stroke.width,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

private fun buildStatusPresentation(
    cameraState: TrackingCameraState,
    frame: HandTrackingFrame,
    isUserStopped: Boolean,
    mutedColor: Color,
): StatusPresentation = when {
    isUserStopped -> StatusPresentation(
        label = "Camera stopped",
        detail = "Tap Start camera to resume preview.",
        color = mutedColor,
        glyph = StatusGlyph.SQUARE,
    )
    cameraState == TrackingCameraState.CAMERA_IN_USE -> StatusPresentation(
        label = "Camera in use",
        detail = "Another app is using the camera. Close it to resume.",
        color = PointTapWarning,
        glyph = StatusGlyph.TRIANGLE,
    )
    cameraState == TrackingCameraState.ERROR -> StatusPresentation(
        label = "Camera error",
        detail = "Could not start hand tracking.",
        color = PointTapError,
        glyph = StatusGlyph.CROSS,
    )
    cameraState == TrackingCameraState.STARTING || cameraState == TrackingCameraState.STOPPED -> StatusPresentation(
        label = "Starting camera",
        detail = "Loading on-device hand model",
        color = mutedColor,
        glyph = StatusGlyph.HOLLOW_RING,
    )
    frame.pose == PoseClassification.POINTING -> StatusPresentation(
        label = "Pointing",
        detail = "Landmark 8 tracking active",
        color = PointTapAccent,
        glyph = StatusGlyph.SOLID_DOT,
    )
    frame.pose == PoseClassification.NOT_POINTING -> StatusPresentation(
        label = "Hand seen",
        detail = "Curl middle, ring and little fingers",
        color = PointTapWarning,
        glyph = StatusGlyph.HALF_RING,
    )
    frame.frameRateMode == FrameRateMode.LOW_POWER_IDLE -> StatusPresentation(
        label = "Power saving",
        detail = "No hand for 10 s · 5 fps",
        color = mutedColor,
        glyph = StatusGlyph.PAUSE_BARS,
    )
    else -> StatusPresentation(
        label = "No hand",
        detail = "Show your hand to the camera",
        color = mutedColor,
        glyph = StatusGlyph.HOLLOW_RING,
    )
}

private fun hintToMessage(hint: TrackingHint): String? = when (hint) {
    TrackingHint.NONE -> null
    TrackingHint.SHOW_HAND -> "Raise one hand in front of the camera to verify landmarks."
    TrackingHint.POINT_WITH_INDEX -> "Extend your index finger and curl middle, ring and little fingers."
    TrackingHint.MOVE_CLOSER -> "Move closer so your hand fills more of the view."
    TrackingHint.MOVE_BACK -> "Move slightly back so all 21 landmarks fit on screen."
    TrackingHint.MORE_LIGHT -> "More light will improve tracking stability."
    TrackingHint.LOW_POWER_IDLE -> "No hand for 10 s — lowered frame rate to save battery."
    TrackingHint.TWO_HANDS_USING_FIRST -> "Two hands detected — following your first hand."
}
