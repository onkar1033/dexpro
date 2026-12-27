package com.dexpro.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object DexColors {
    val Background = Color(0xFF060A12)
    val Surface = Color(0xFF0E1624)
    val SurfaceElevated = Color(0xFF152035)
    val Border = Color(0xFF23324D)
    val TextPrimary = Color(0xFFF1F5F9)
    val TextSecondary = Color(0xFF94A3B8)
    val Cyan = Color(0xFF22D3EE)
    val Indigo = Color(0xFF818CF8)
    val Emerald = Color(0xFF10B981)
    val Amber = Color(0xFFF59E0B)
    val Rose = Color(0xFFF43F5E)
}

private val DexColorScheme = darkColorScheme(
    primary = DexColors.Cyan,
    onPrimary = Color(0xFF06101B),
    secondary = DexColors.Indigo,
    onSecondary = Color.White,
    tertiary = DexColors.Emerald,
    background = DexColors.Background,
    onBackground = DexColors.TextPrimary,
    surface = DexColors.Surface,
    onSurface = DexColors.TextPrimary,
    surfaceVariant = DexColors.SurfaceElevated,
    onSurfaceVariant = DexColors.TextSecondary,
    outline = DexColors.Border,
    error = DexColors.Rose
)

@Composable
fun DexProTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DexColorScheme,
        content = content
    )
}
