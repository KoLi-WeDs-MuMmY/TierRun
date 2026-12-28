package com.tierrun.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object TierColors {
    val Background = Color(0xFF0B1220)
    val Surface = Color(0xFF111B2E)
    val SurfaceHigh = Color(0xFF18243A)
    val SurfaceHigher = Color(0xFF20304A)
    val Teal = Color(0xFF2DD4BF)
    val TealDark = Color(0xFF0F766E)
    val Sky = Color(0xFF38BDF8)
    val Text = Color(0xFFE6EDF7)
    val TextMuted = Color(0xFF9FB0C8)
    val TextFaint = Color(0xFF7387A3)
    val Green = Color(0xFF4ADE80)
    val Amber = Color(0xFFFBBF24)
    val Red = Color(0xFFF87171)
    val Divider = Color(0xFF24344F)
}

private val TierScheme = darkColorScheme(
    primary = TierColors.Teal,
    onPrimary = Color(0xFF042F2E),
    primaryContainer = TierColors.TealDark,
    onPrimaryContainer = Color(0xFFCCFBF1),
    secondary = TierColors.Sky,
    onSecondary = Color(0xFF082F49),
    secondaryContainer = Color(0xFF0C4A6E),
    onSecondaryContainer = Color(0xFFE0F2FE),
    background = TierColors.Background,
    onBackground = TierColors.Text,
    surface = TierColors.Surface,
    onSurface = TierColors.Text,
    surfaceVariant = TierColors.SurfaceHigh,
    onSurfaceVariant = TierColors.TextMuted,
    outline = TierColors.Divider,
    outlineVariant = TierColors.Divider,
    error = TierColors.Red,
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF7F1D1D),
    onErrorContainer = Color(0xFFFEE2E2),
)

@Composable
fun TierRunTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = TierScheme, content = content)
}
