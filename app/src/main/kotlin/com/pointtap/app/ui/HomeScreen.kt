package com.pointtap.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pointtap.app.service.ServiceRuntimeStatus
import com.pointtap.app.service.ServiceStopReason
import com.pointtap.app.ui.theme.LocalPointTapColors
import com.pointtap.app.ui.theme.PointTapAccent
import com.pointtap.app.ui.theme.PointTapError
import com.pointtap.app.ui.theme.PointTapOnAccent
import com.pointtap.app.ui.theme.PointTapWarning
import kotlin.math.roundToInt

/**
 * Main PointTap Home hub (Milestone 4+):
 * Large Start/Stop control for system-wide tracking, clear status line, and links to
 * Permissions, Calibrate, Practice, and Preview & Tune.
 */
@Composable
fun HomeScreen(
    serviceStatus: ServiceRuntimeStatus,
    hasCamera: Boolean,
    hasNotifications: Boolean,
    hasAccessibility: Boolean,
    isCalibrated: Boolean,
    isDarkTheme: Boolean,
    onToggleTracking: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenCalibrate: () -> Unit,
    onOpenPractice: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPreview: () -> Unit,
    onToggleTheme: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalPointTapColors.current
    val readyToStart = hasCamera && hasAccessibility
    val isTracking = serviceStatus.isRunning

    val permCount = listOf(hasCamera, hasNotifications, hasAccessibility).count { it }

    val (statusTitle, statusDetail, statusColor) = when {
        isTracking && serviceStatus.isPausedForCameraInUse -> Triple(
            "Paused — camera in use",
            "Close the other camera app to resume automatically.",
            PointTapWarning,
        )
        isTracking && serviceStatus.isUserPaused -> Triple(
            "Paused",
            "Hold your pointing pose on the grey edge badge for 1.5 s to resume.",
            PointTapWarning,
        )
        isTracking -> Triple(
            "Tracking",
            "Hold on the edge Dock tab for Long press, Scroll, Drag, Back, Home, Recents, or Pause.",
            PointTapAccent,
        )
        serviceStatus.stopReason == ServiceStopReason.SCREEN_LOCKED -> Triple(
            "Stopped after screen lock",
            "Android requires restarting camera tracking from inside the app.",
            PointTapWarning,
        )
        serviceStatus.stopReason == ServiceStopReason.ACCESSIBILITY_TURNED_OFF -> Triple(
            "Accessibility turned off",
            "Re-enable PointTap in Permissions to tap in other apps.",
            PointTapError,
        )
        serviceStatus.stopReason == ServiceStopReason.CAMERA_ERROR -> Triple(
            "Camera error",
            serviceStatus.statusMessage,
            PointTapError,
        )
        !readyToStart -> Triple(
            "Needs permission",
            "Enable Camera and Accessibility to control other apps.",
            PointTapWarning,
        )
        else -> Triple(
            "Ready",
            "Tap Start everywhere to show the cursor and dock in any app.",
            PointTapAccent,
        )
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(20.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Header row.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "PointTap",
                            style = MaterialTheme.typography.headlineLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = "On-device · No internet permission",
                            style = MaterialTheme.typography.labelMedium,
                            color = semantic.mutedText,
                        )
                    }
                    OutlinedButton(
                        onClick = onToggleTheme,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, semantic.outlineSubtle),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = if (isDarkTheme) "Light" else "Dark",
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                // Live Status card.
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, if (isTracking) PointTapAccent.copy(alpha = 0.7f) else semantic.outlineSubtle),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            HomeStatusGlyph(isTracking = isTracking, color = statusColor)
                            Text(
                                text = statusTitle,
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Text(
                            text = statusDetail,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (isTracking) {
                            val fpsStr = if (serviceStatus.fps > 0f) "${serviceStatus.fps.roundToInt()} fps" else "-- fps"
                            val msStr = if (serviceStatus.handLatencyMs > 0L) "${serviceStatus.handLatencyMs} ms" else "-- ms"
                            val modeName = serviceStatus.activeMode.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
                            Text(
                                text = "$modeName · ${serviceStatus.handsCount} hand(s) · $fpsStr · $msStr · ${serviceStatus.actionsDispatched} action(s)",
                                style = MaterialTheme.typography.labelMedium,
                                color = PointTapAccent,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                // Navigation cards (each >= 64 dp tall).
                HomeNavRow(
                    title = "Calibrate",
                    subtitle = if (isCalibrated) "Custom reach box saved · tap to recalibrate" else "Map a small comfortable hand area to the full screen",
                    accentHighlight = false,
                    onClick = onOpenCalibrate,
                )
                HomeNavRow(
                    title = "Practice",
                    subtitle = "Tap 5 targets, scroll a list and drag a card",
                    accentHighlight = false,
                    onClick = onOpenPractice,
                )
                HomeNavRow(
                    title = "Settings",
                    subtitle = "Hold time, cursor size, hand, dock side, sound & vibration",
                    accentHighlight = false,
                    onClick = onOpenSettings,
                )
                HomeNavRow(
                    title = "Permissions",
                    subtitle = if (permCount == 3) "3/3 enabled" else "$permCount/3 enabled — Camera, Notifications, Accessibility",
                    accentHighlight = !readyToStart,
                    onClick = onOpenPermissions,
                )
                HomeNavRow(
                    title = "Camera Preview",
                    subtitle = "Inspect both hands and face mesh live",
                    accentHighlight = false,
                    onClick = onOpenPreview,
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Primary 72 dp Start / Stop button.
            Button(
                onClick = if (isTracking || readyToStart) onToggleTracking else onOpenPermissions,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .heightIn(min = 72.dp)
                    .semantics {
                        contentDescription = when {
                            isTracking -> "Stop system-wide tracking"
                            readyToStart -> "Start system-wide tracking in other apps"
                            else -> "Open permissions to enable PointTap"
                        }
                    },
                shape = RoundedCornerShape(16.dp),
                colors = when {
                    isTracking -> ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    )
                    else -> ButtonDefaults.buttonColors(
                        containerColor = PointTapAccent,
                        contentColor = PointTapOnAccent,
                    )
                },
                border = if (isTracking) BorderStroke(2.dp, PointTapError) else null,
            ) {
                if (isTracking) {
                    Canvas(modifier = Modifier.size(16.dp)) {
                        drawRect(color = PointTapError, topLeft = Offset(2f, 2f), size = Size(size.width - 4f, size.height - 4f))
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Stop tracking",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    )
                } else {
                    Text(
                        text = if (readyToStart) "Start everywhere" else "Set up permissions",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    )
                }
            }
        }
    }
}

private fun onOpenPreviewThen(action: () -> Unit): () -> Unit = action

@Composable
private fun HomeNavRow(
    title: String,
    subtitle: String,
    accentHighlight: Boolean,
    onClick: () -> Unit,
) {
    val semantic = LocalPointTapColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (accentHighlight) PointTapWarning.copy(alpha = 0.8f) else semantic.outlineSubtle,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .semantics { contentDescription = "$title. $subtitle" },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = "›",
                style = MaterialTheme.typography.headlineSmall,
                color = if (accentHighlight) PointTapWarning else PointTapAccent,
            )
        }
    }
}

@Composable
private fun HomeStatusGlyph(
    isTracking: Boolean,
    color: Color,
) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val r = size.minDimension / 2f
        if (isTracking) {
            drawCircle(color = color, radius = r * 0.85f)
        } else {
            drawCircle(
                color = color,
                radius = r * 0.78f,
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}
