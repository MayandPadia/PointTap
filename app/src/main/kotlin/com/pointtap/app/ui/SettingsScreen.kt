package com.pointtap.app.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pointtap.app.ui.theme.LocalPointTapColors
import com.pointtap.app.ui.theme.PointTapAccent
import com.pointtap.app.ui.theme.PointTapError
import com.pointtap.app.ui.theme.PointTapOnAccent
import com.pointtap.core.model.DockSide
import com.pointtap.core.model.Handedness
import com.pointtap.core.model.PointerTuning
import com.pointtap.settings.PointTapPreferences
import kotlin.math.roundToInt

/**
 * Full PointTap Settings screen covering every requested preference:
 * hold time (0.4 to 1.5 s), cursor size, sensitivity, smoothing, left/right hand,
 * dock side, sound, vibration, theme, calibration reset, and onboarding replay.
 */
@Composable
fun SettingsScreen(
    preferences: PointTapPreferences,
    onUpdateHoldDurationMs: (Long) -> Unit,
    onUpdateTuning: (PointerTuning) -> Unit,
    onSetPreferredHand: (Handedness) -> Unit,
    onSetDockSide: (DockSide) -> Unit,
    onSetSoundEnabled: (Boolean) -> Unit,
    onSetVibrationEnabled: (Boolean) -> Unit,
    onSetDarkTheme: (Boolean) -> Unit,
    onSetShowFaceOverlay: (Boolean) -> Unit,
    onSetShowLandmarks: (Boolean) -> Unit,
    onSetShowStats: (Boolean) -> Unit,
    onResetCalibration: () -> Unit,
    onReplayOnboarding: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalPointTapColors.current
    val tuning = preferences.tuning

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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Settings",
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    OutlinedButton(
                        onClick = onBack,
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, semantic.outlineSubtle),
                    ) {
                        Text("Done", color = MaterialTheme.colorScheme.onSurface)
                    }
                }

                // Timing & Cursor section.
                SettingsCard("Pointer & Dwell") {
                    SettingsSlider(
                        title = "Hold time",
                        valueLabel = "%.1f s".format(preferences.holdDurationMs / 1000f),
                        value = preferences.holdDurationMs.toFloat(),
                        range = 400f..1500f,
                        onChange = { onUpdateHoldDurationMs(((it / 100f).roundToInt() * 100L).coerceIn(400L, 1_500L)) },
                    )
                    SettingsSlider(
                        title = "Cursor size",
                        valueLabel = "${tuning.cursorSizeDp.roundToInt()} dp",
                        value = tuning.cursorSizeDp,
                        range = 24f..48f,
                        onChange = { onUpdateTuning(tuning.copy(cursorSizeDp = it)) },
                    )
                    SettingsSlider(
                        title = "Sensitivity",
                        valueLabel = "%.2fx".format(tuning.sensitivity),
                        value = tuning.sensitivity,
                        range = 0.6f..1.8f,
                        onChange = { onUpdateTuning(tuning.copy(sensitivity = it)) },
                    )
                    SettingsSlider(
                        title = "Smoothing (One Euro)",
                        valueLabel = "${(tuning.smoothing * 100).roundToInt()}%",
                        value = tuning.smoothing,
                        range = 0f..1f,
                        onChange = { onUpdateTuning(tuning.copy(smoothing = it)) },
                    )
                }

                // Hand & Dock placement section.
                SettingsCard("Hand & Dock") {
                    Text("Preferred hand", style = MaterialTheme.typography.bodyLarge)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ChoicePill(
                            label = "Left hand",
                            selected = preferences.preferredHand == Handedness.LEFT,
                            onClick = { onSetPreferredHand(Handedness.LEFT) },
                            modifier = Modifier.weight(1f),
                        )
                        ChoicePill(
                            label = "Right hand",
                            selected = preferences.preferredHand == Handedness.RIGHT,
                            onClick = { onSetPreferredHand(Handedness.RIGHT) },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Dock side", style = MaterialTheme.typography.bodyLarge)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ChoicePill(
                            label = "Left edge",
                            selected = preferences.dockSide == DockSide.LEFT,
                            onClick = { onSetDockSide(DockSide.LEFT) },
                            modifier = Modifier.weight(1f),
                        )
                        ChoicePill(
                            label = "Right edge",
                            selected = preferences.dockSide == DockSide.RIGHT,
                            onClick = { onSetDockSide(DockSide.RIGHT) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // Feedback & Appearance section.
                SettingsCard("Feedback & Display") {
                    SettingsSwitchRow("Sound feedback", preferences.soundEnabled, onSetSoundEnabled)
                    SettingsSwitchRow("Vibration feedback", preferences.vibrationEnabled, onSetVibrationEnabled)
                    SettingsSwitchRow("Dark theme", preferences.isDarkTheme, onSetDarkTheme)
                    SettingsSwitchRow("Face mesh in Preview", preferences.showFaceOverlay, onSetShowFaceOverlay)
                    SettingsSwitchRow("Hand skeletons in Preview", preferences.showLandmarks, onSetShowLandmarks)
                    SettingsSwitchRow("FPS & latency readout", preferences.showStats, onSetShowStats)
                }

                // Setup helpers section.
                SettingsCard("Setup") {
                    OutlinedButton(
                        onClick = onReplayOnboarding,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, semantic.outlineSubtle),
                    ) {
                        Text("Replay first-run setup", color = MaterialTheme.colorScheme.onSurface)
                    }

                    if (preferences.calibration.isCustomCalibrated) {
                        OutlinedButton(
                            onClick = onResetCalibration,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, PointTapError.copy(alpha = 0.7f)),
                        ) {
                            Text("Reset calibration to default", color = PointTapError)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit,
) {
    val semantic = LocalPointTapColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, semantic.outlineSubtle),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = PointTapAccent,
            )
            content()
        }
    }
}

@Composable
private fun SettingsSlider(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
private fun ChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalPointTapColors.current
    Button(
        onClick = onClick,
        modifier = modifier
            .heightIn(min = 52.dp)
            .semantics { contentDescription = label },
        shape = RoundedCornerShape(12.dp),
        colors = if (selected) {
            ButtonDefaults.buttonColors(
                containerColor = PointTapAccent,
                contentColor = PointTapOnAccent,
            )
        } else {
            ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurface,
            )
        },
        border = if (selected) null else BorderStroke(1.dp, semantic.outlineSubtle),
    ) {
        Text(
            text = label,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

@Composable
private fun SettingsSwitchRow(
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
