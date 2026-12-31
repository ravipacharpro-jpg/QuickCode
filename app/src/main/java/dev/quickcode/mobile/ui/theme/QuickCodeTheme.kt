package dev.quickcode.mobile.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object QuickCodeColors {
    val Void = Color(0xFF0B0E14)
    val Obsidian = Color(0xFF10141D)
    val SurfaceCard = Color(0xFF151B26)
    val SurfaceElevated = Color(0xFF1E2636)
    val SurfaceBorder = Color(0xFF242D3F)
    val SurfaceBorderGlow = Color(0xFF3E5680)
    val Accent = Color(0xFF8AB4F8)
    val AccentDim = Color(0xFF1A2942)
    val Violet = Color(0xFFB49BFF)
    val Cyan = Color(0xFF4FD1C5)
    val CyanDim = Color(0xFF102A2E)
    val Emerald = Color(0xFF4ADE80)
    val Amber = Color(0xFFFBBF24)
    val Coral = Color(0xFFFB7185)
    val InkPrimary = Color(0xFFF3F6FC)
    val InkMuted = Color(0xFF9AA5B8)
}

object QuickCodeCardDefaults {
    val Border = BorderStroke(0.5.dp, QuickCodeColors.SurfaceBorder.copy(alpha = 0.7f))
    val GlowBorder = BorderStroke(0.75.dp, QuickCodeColors.SurfaceBorderGlow)
    val Shape = RoundedCornerShape(18.dp)
    val CompactShape = RoundedCornerShape(12.dp)
}

object QuickCodeSpace {
    val ScreenH = 16.dp
    val ScreenV = 12.dp
    val SectionGap = 16.dp
    val CardPad = 16.dp
    val CompactPad = 12.dp
    val RowGap = 8.dp
    val ControlH = 44.dp
    val CompactControlH = 38.dp
}

private val QuickCodeDarkScheme = darkColorScheme(
    primary = QuickCodeColors.Accent,
    onPrimary = Color(0xFF050A14),
    primaryContainer = QuickCodeColors.AccentDim,
    onPrimaryContainer = QuickCodeColors.Accent,
    secondary = QuickCodeColors.Cyan,
    onSecondary = Color(0xFF041926),
    secondaryContainer = QuickCodeColors.CyanDim,
    onSecondaryContainer = QuickCodeColors.Accent,
    tertiary = QuickCodeColors.Violet,
    background = QuickCodeColors.Void,
    onBackground = QuickCodeColors.InkPrimary,
    surface = QuickCodeColors.SurfaceCard,
    onSurface = QuickCodeColors.InkPrimary,
    surfaceVariant = QuickCodeColors.SurfaceElevated,
    onSurfaceVariant = QuickCodeColors.InkMuted,
    surfaceContainer = QuickCodeColors.SurfaceCard,
    surfaceContainerLow = QuickCodeColors.Obsidian,
    surfaceContainerHigh = QuickCodeColors.SurfaceElevated,
    outline = QuickCodeColors.SurfaceBorder,
    outlineVariant = QuickCodeColors.SurfaceBorderGlow,
    error = QuickCodeColors.Coral,
)

private val QuickCodeTypography = Typography(
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.4).sp,
        color = QuickCodeColors.InkPrimary,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.2).sp,
        color = QuickCodeColors.InkPrimary,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        color = QuickCodeColors.InkPrimary,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        color = QuickCodeColors.InkPrimary,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = QuickCodeColors.InkMuted,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.1.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.2.sp,
    ),
)

@Composable
fun QuickCodeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = QuickCodeDarkScheme,
        typography = QuickCodeTypography,
        content = content,
    )
}
