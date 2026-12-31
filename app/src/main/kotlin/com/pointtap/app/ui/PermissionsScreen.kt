package com.pointtap.app.ui

import android.os.Build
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pointtap.app.ui.theme.LocalPointTapColors
import com.pointtap.app.ui.theme.PointTapAccent
import com.pointtap.app.ui.theme.PointTapOnAccent
import com.pointtap.app.ui.theme.PointTapWarning

/**
 * Permissions setup screen with one card each for Camera, Notifications, and Accessibility.
 * Displays the required prominent Accessibility disclosure before opening system settings,
 * plus Android 13+ restricted-settings help if the toggle is greyed out.
 */
@Composable
fun PermissionsScreen(
    hasCamera: Boolean,
    hasNotifications: Boolean,
    hasAccessibility: Boolean,
    cameraPermanentlyDenied: Boolean,
    onRequestCamera: () -> Unit,
    onRequestNotifications: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalPointTapColors.current
    var showA11yDisclosure by rememberSaveable { mutableStateOf(false) }

    val requiredReady = hasCamera && hasAccessibility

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
                Text(
                    text = "Permissions",
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "PointTap processes everything on your device. No internet permission and no saved camera frames.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(modifier = Modifier.height(4.dp))

                PermissionCard(
                    title = "Camera",
                    reason = "Tracks your index finger locally using the front camera.",
                    granted = hasCamera,
                    actionLabel = if (cameraPermanentlyDenied) "App info" else "Allow",
                    onAction = if (cameraPermanentlyDenied) onOpenAppInfo else onRequestCamera,
                )

                PermissionCard(
                    title = "Notifications",
                    reason = "Shows the always-available Stop button while tracking.",
                    granted = hasNotifications,
                    actionLabel = "Allow",
                    onAction = onRequestNotifications,
                    note = if (!hasNotifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        "Recommended so you can stop tracking from any app."
                    } else null,
                )

                PermissionCard(
                    title = "Accessibility",
                    reason = "Lets PointTap tap and swipe for you in other apps.",
                    granted = hasAccessibility,
                    actionLabel = "Enable",
                    onAction = { showA11yDisclosure = true },
                    extraContent = if (!hasAccessibility) {
                        {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = "Greyed-out toggle on Android 13 or later?",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = PointTapWarning,
                                    )
                                    Text(
                                        text = "Open App info → tap the ⋮ menu → Allow restricted settings, then return to Accessibility.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    TextButton(
                                        onClick = onOpenAppInfo,
                                        modifier = Modifier.semantics {
                                            contentDescription = "Open PointTap App info for restricted settings"
                                        },
                                    ) {
                                        Text("Open App info", color = PointTapAccent)
                                    }
                                }
                            }
                        }
                    } else null,
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onContinue,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .semantics { contentDescription = "Continue to PointTap" },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (requiredReady) PointTapAccent else MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = if (requiredReady) PointTapOnAccent else MaterialTheme.colorScheme.onSurface,
                    ),
                ) {
                    Text(
                        text = if (requiredReady) "Continue" else "Back to PointTap",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    )
                }
            }
        }
    }

    if (showA11yDisclosure) {
        AlertDialog(
            onDismissRequest = { showA11yDisclosure = false },
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = {
                Text("Accessibility disclosure", style = MaterialTheme.typography.headlineSmall)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "PointTap uses this to tap and swipe for you. It does not read your screen.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Do you consent to turn on PointTap in Accessibility settings?",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = "If the toggle is greyed out on Android 13+: App info → menu (⋮) → Allow restricted settings.",
                        style = MaterialTheme.typography.labelMedium,
                        color = semantic.warning,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showA11yDisclosure = false
                        onOpenAccessibilitySettings()
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PointTapAccent,
                        contentColor = PointTapOnAccent,
                    ),
                ) {
                    Text("Agree & open", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showA11yDisclosure = false }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurface)
                }
            },
        )
    }
}

@Composable
private fun PermissionCard(
    title: String,
    reason: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    note: String? = null,
    extraContent: (@Composable () -> Unit)? = null,
) {
    val semantic = LocalPointTapColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (granted) PointTapAccent.copy(alpha = 0.65f) else semantic.outlineSubtle,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (granted) "✓ $title" else title,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (granted) PointTapAccent else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = reason,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (granted) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = PointTapAccent.copy(alpha = 0.16f),
                    ) {
                        Text(
                            text = "On",
                            style = MaterialTheme.typography.labelLarge,
                            color = PointTapAccent,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                } else {
                    OutlinedButton(
                        onClick = onAction,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .semantics { contentDescription = "$actionLabel $title permission" },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, PointTapAccent),
                    ) {
                        Text(actionLabel, color = PointTapAccent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (note != null) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.labelMedium,
                    color = semantic.mutedText,
                )
            }

            extraContent?.invoke()
        }
    }
}
