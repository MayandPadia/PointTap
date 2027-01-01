package com.pointtap.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pointtap.app.ui.theme.LocalPointTapColors
import com.pointtap.app.ui.theme.PointTapAccent
import com.pointtap.app.ui.theme.PointTapOnAccent

/**
 * First-run Welcome screen: headline, brief plain explanation, and a single "Set up" button.
 */
@Composable
fun WelcomeScreen(
    onSetUp: () -> Unit,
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
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(modifier = Modifier.height(16.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, semantic.outlineSubtle),
                ) {
                    Canvas(
                        modifier = Modifier
                            .size(96.dp)
                            .padding(18.dp),
                    ) {
                        val r = size.minDimension / 2f
                        drawCircle(
                            color = PointTapAccent,
                            radius = r,
                            style = Stroke(width = 6.dp.toPx()),
                        )
                        drawCircle(
                            color = Color.White,
                            radius = r * 0.56f,
                            style = Stroke(width = 3.5.dp.toPx()),
                        )
                        drawCircle(
                            color = PointTapAccent,
                            radius = r * 0.2f,
                        )
                    }
                }

                Text(
                    text = "Control your phone with one finger",
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                )

                Text(
                    text = "Point in front of the front camera to tap, long press, scroll, and drag—great when your hands are wet, dirty, or busy. Everything stays on your device with no internet permission.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }

            Button(
                onClick = onSetUp,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp)
                    .heightIn(min = 64.dp)
                    .semantics { contentDescription = "Set up PointTap permissions, calibration, and practice" },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PointTapAccent,
                    contentColor = PointTapOnAccent,
                ),
            ) {
                Text(
                    text = "Set up",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}
