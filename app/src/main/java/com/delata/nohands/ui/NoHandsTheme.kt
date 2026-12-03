package com.delata.nohands.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object NoHandsColors {
    val Background = Color(0xFF0F1115)
    val Surface = Color(0xFF191D24)
    val SurfaceElevated = Color(0xFF222832)
    val Primary = Color(0xFF38BDF8)
    val ActiveGreen = Color(0xFF00E676)
    val WarningAmber = Color(0xFFFFB300)
    val ErrorRed = Color(0xFFFF5252)
    val TextPrimary = Color(0xFFF3F6FA)
    val TextSecondary = Color(0xFF9AA4B2)
    val Outline = Color(0xFF2E3642)
}

private val NoHandsDarkScheme = darkColorScheme(
    primary = NoHandsColors.Primary,
    onPrimary = Color(0xFF061621),
    secondary = NoHandsColors.ActiveGreen,
    onSecondary = Color(0xFF032111),
    background = NoHandsColors.Background,
    onBackground = NoHandsColors.TextPrimary,
    surface = NoHandsColors.Surface,
    onSurface = NoHandsColors.TextPrimary,
    surfaceVariant = NoHandsColors.SurfaceElevated,
    onSurfaceVariant = NoHandsColors.TextSecondary,
    outline = NoHandsColors.Outline,
    error = NoHandsColors.ErrorRed,
    onError = Color.White,
    inverseSurface = Color(0xFFF3F6FA),
    inverseOnSurface = Color(0xFF0F1115)
)

@Composable
fun NoHandsTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NoHandsDarkScheme,
        content = content
    )
}
