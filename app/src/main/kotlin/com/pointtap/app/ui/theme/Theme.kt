package com.pointtap.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val PointTapBackgroundDark = Color(0xFF0E1116)
val PointTapSurfaceDark = Color(0xFF171C23)
val PointTapSurfaceVariantDark = Color(0xFF212832)
val PointTapTextDark = Color(0xFFF4F6F8)
val PointTapMutedDark = Color(0xFFA7B1BE)

val PointTapBackgroundLight = Color(0xFFF4F6F8)
val PointTapSurfaceLight = Color(0xFFFFFFFF)
val PointTapSurfaceVariantLight = Color(0xFFE7ECF2)
val PointTapTextLight = Color(0xFF0E1116)
val PointTapMutedLight = Color(0xFF4B5665)

val PointTapAccent = Color(0xFF3DDC97)
val PointTapOnAccent = Color(0xFF081710)
val PointTapWarning = Color(0xFFFFB020)
val PointTapOnWarning = Color(0xFF1F1400)
val PointTapError = Color(0xFFFF5D5D)
val PointTapOnError = Color(0xFF240505)

@Immutable
data class PointTapSemanticColors(
    val warning: Color,
    val onWarning: Color,
    val mutedText: Color,
    val scrim: Color,
    val outlineSubtle: Color,
)

val LocalPointTapColors = staticCompositionLocalOf {
    PointTapSemanticColors(
        warning = PointTapWarning,
        onWarning = PointTapOnWarning,
        mutedText = PointTapMutedDark,
        scrim = Color(0xC90E1116),
        outlineSubtle = Color(0x33F4F6F8),
    )
}

private val DarkColorScheme = darkColorScheme(
    primary = PointTapAccent,
    onPrimary = PointTapOnAccent,
    primaryContainer = Color(0xFF163829),
    onPrimaryContainer = PointTapAccent,
    secondary = Color(0xFF28313D),
    onSecondary = PointTapTextDark,
    background = PointTapBackgroundDark,
    onBackground = PointTapTextDark,
    surface = PointTapSurfaceDark,
    onSurface = PointTapTextDark,
    surfaceVariant = PointTapSurfaceVariantDark,
    onSurfaceVariant = PointTapMutedDark,
    error = PointTapError,
    onError = PointTapOnError,
    outline = Color(0xFF343E4C),
)

private val LightColorScheme = lightColorScheme(
    primary = PointTapAccent,
    onPrimary = PointTapOnAccent,
    primaryContainer = Color(0xFFD6F7E8),
    onPrimaryContainer = Color(0xFF084228),
    secondary = PointTapSurfaceVariantLight,
    onSecondary = PointTapTextLight,
    background = PointTapBackgroundLight,
    onBackground = PointTapTextLight,
    surface = PointTapSurfaceLight,
    onSurface = PointTapTextLight,
    surfaceVariant = PointTapSurfaceVariantLight,
    onSurfaceVariant = PointTapMutedLight,
    error = Color(0xFFD93838),
    onError = Color.White,
    outline = Color(0xFFCBD3DE),
)

private val PointTapShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

private val PointTapTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
)

@Composable
fun PointTapTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val semanticColors = if (darkTheme) {
        PointTapSemanticColors(
            warning = PointTapWarning,
            onWarning = PointTapOnWarning,
            mutedText = PointTapMutedDark,
            scrim = Color(0xCC0E1116),
            outlineSubtle = Color(0x2EF4F6F8),
        )
    } else {
        PointTapSemanticColors(
            warning = Color(0xFFB36B00),
            onWarning = Color.White,
            mutedText = PointTapMutedLight,
            scrim = Color(0xE6FFFFFF),
            outlineSubtle = Color(0x240E1116),
        )
    }

    CompositionLocalProvider(LocalPointTapColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = PointTapTypography,
            shapes = PointTapShapes,
            content = content,
        )
    }
}
