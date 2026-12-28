package com.tierrun.app.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Obsidian AMOLED look: true-black background, blue-black obsidian panels, thin glass borders,
 * violet and teal accents, and small monospace labels for the IDE feel.
 */
object TierColors {
    val Background = Color(0xFF000000)
    val Obsidian = Color(0xFF07080B)
    val Surface = Color(0xFF0C0E14)
    val SurfaceHigh = Color(0xFF131722)
    val SurfaceHigher = Color(0xFF1B2030)
    val Panel = Color(0xFF10131C)
    val Border = Color(0xFF232A3B)
    val BorderSoft = Color(0xFF161B28)
    val Teal = Color(0xFF3BE8C4)
    val TealDark = Color(0xFF0B5C50)
    val Sky = Color(0xFF56C8FF)
    val Violet = Color(0xFF9D8CFF)
    val VioletDark = Color(0xFF322A66)
    val Gold = Color(0xFFFFC66B)
    val Text = Color(0xFFEDF1FA)
    val TextMuted = Color(0xFF98A5BF)
    val TextFaint = Color(0xFF5F6C86)
    val Green = Color(0xFF58E58B)
    val Amber = Color(0xFFFFC857)
    val Red = Color(0xFFFF6B7A)
    val Divider = Color(0xFF1B2130)

    /** Soft glow placed behind cards and the chat header. */
    val ObsidianGlow = Brush.verticalGradient(
        colors = listOf(Color(0xFF12142A), Color(0xFF07080B), Color(0xFF000000)),
    )

    val AccentGlow = Brush.horizontalGradient(
        colors = listOf(Color(0xFF1A1440), Color(0xFF0B1A1C), Color(0xFF0C0E14)),
    )
}

private val TierScheme = darkColorScheme(
    primary = TierColors.Violet,
    onPrimary = Color(0xFF0B0820),
    primaryContainer = TierColors.VioletDark,
    onPrimaryContainer = Color(0xFFE4DEFF),
    secondary = TierColors.Teal,
    onSecondary = Color(0xFF00201B),
    secondaryContainer = TierColors.TealDark,
    onSecondaryContainer = Color(0xFFC7FFF4),
    tertiary = TierColors.Gold,
    background = TierColors.Background,
    onBackground = TierColors.Text,
    surface = TierColors.Surface,
    onSurface = TierColors.Text,
    surfaceVariant = TierColors.SurfaceHigh,
    onSurfaceVariant = TierColors.TextMuted,
    outline = TierColors.Border,
    outlineVariant = TierColors.BorderSoft,
    error = TierColors.Red,
    onError = Color(0xFF36060B),
    errorContainer = Color(0xFF4A0D15),
    onErrorContainer = Color(0xFFFFDDE0),
)

private val TierTypography = Typography().let { base ->
    base.copy(
        labelSmall = base.labelSmall.copy(
            fontFamily = FontFamily.Monospace,
            letterSpacing = 0.2.sp,
        ),
        labelMedium = base.labelMedium.copy(
            fontFamily = FontFamily.Monospace,
        ),
        labelLarge = base.labelLarge.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.3.sp,
        ),
        titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    )
}

private val TierShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun TierRunTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = TierScheme,
        typography = TierTypography,
        shapes = TierShapes,
        content = content,
    )
}
