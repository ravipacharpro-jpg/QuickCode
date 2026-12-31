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
    val Void = Color(0xFF05070B)
    val Obsidian = Color(0xFF070B12)
    val SurfaceCard = Color(0xFF0C121E)
    val SurfaceElevated = Color(0xFF141D2E)
    val SurfaceBorder = Color(0xFF1E293B)
    val SurfaceBorderGlow = Color(0xFF33496B)
    val Accent = Color(0xFF7AA2F7)
    val AccentDim = Color(0xFF17233D)
    val Violet = Color(0xFFA78BFA)
    val Cyan = Color(0xFF38BDF8)
    val CyanDim = Color(0xFF0E293D)
    val Amber = Color(0xFFFBBF24)
    val Coral = Color(0xFFFB7185)
    val InkPrimary = Color(0xFFF8FAFC)
    val InkMuted = Color(0xFF94A3B8)
}

object QuickCodeCardDefaults {
    val Border = BorderStroke(1.dp, QuickCodeColors.SurfaceBorder)
    val GlowBorder = BorderStroke(1.dp, QuickCodeColors.SurfaceBorderGlow)
    val Shape = RoundedCornerShape(16.dp)
    val CompactShape = RoundedCornerShape(12.dp)
}

object QuickCodeSpace {
    val ScreenH = 16.dp
    val ScreenV = 12.dp
    val SectionGap = 12.dp
    val CardPad = 16.dp
    val CompactPad = 12.dp
    val RowGap = 8.dp
    val ControlH = 44.dp
    val CompactControlH = 40.dp
}

private val QuickCodeDarkScheme = darkColorScheme(
    primary = QuickCodeColors.Accent,
    onPrimary = Color(0xFF060B18),
    primaryContainer = QuickCodeColors.AccentDim,
    onPrimaryContainer = QuickCodeColors.Accent,
    secondary = QuickCodeColors.Cyan,
    onSecondary = Color(0xFF041A29),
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
        letterSpacing = (-0.4).sp,
        color = QuickCodeColors.InkPrimary,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        letterSpacing = (-0.2).sp,
        color = QuickCodeColors.InkPrimary,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        color = QuickCodeColors.InkPrimary,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = QuickCodeColors.InkPrimary,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        color = QuickCodeColors.InkMuted,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        letterSpacing = 0.2.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        letterSpacing = 0.3.sp,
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
