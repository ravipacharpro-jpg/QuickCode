package dev.quickcode.mobile.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object QuickCodeColors {
    val Obsidian = Color(0xFF090D12)
    val SurfaceCard = Color(0xFF121923)
    val SurfaceElevated = Color(0xFF1A2433)
    val Emerald = Color(0xFF00E5A3)
    val Cyan = Color(0xFF38BDF8)
    val Amber = Color(0xFFFBBF24)
    val Coral = Color(0xFFFB7185)
    val InkPrimary = Color(0xFFF1F5F9)
    val InkMuted = Color(0xFF94A3B8)
}

private val QuickCodeDarkScheme = darkColorScheme(
    primary = QuickCodeColors.Emerald,
    onPrimary = Color(0xFF042218),
    secondary = QuickCodeColors.Cyan,
    onSecondary = Color(0xFF041C2B),
    background = QuickCodeColors.Obsidian,
    onBackground = QuickCodeColors.InkPrimary,
    surface = QuickCodeColors.SurfaceCard,
    onSurface = QuickCodeColors.InkPrimary,
    surfaceVariant = QuickCodeColors.SurfaceElevated,
    onSurfaceVariant = QuickCodeColors.InkMuted,
)

@Composable
fun QuickCodeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = QuickCodeDarkScheme,
        content = content,
    )
}
