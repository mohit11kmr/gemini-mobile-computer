package com.antigravity.mobilecomputer.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColors = darkColorScheme(
    primary = Color(0xFF60A5FA),
    onPrimary = Color(0xFF06162E),
    primaryContainer = Color(0xFF1D3B6E),
    onPrimaryContainer = Color(0xFFDCEAFE),
    secondary = Color(0xFF34D399),
    onSecondary = Color(0xFF042619),
    secondaryContainer = Color(0xFF114232),
    onSecondaryContainer = Color(0xFFCFFAEA),
    tertiary = Color(0xFFFBBF24),
    error = Color(0xFFF87171),
    onError = Color(0xFF2D0A0A),
    background = Color(0xFF0B1020),
    onBackground = Color(0xFFE2E8F0),
    surface = Color(0xFF131A2D),
    onSurface = Color(0xFFE2E8F0),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = Color(0xFF334155)
)

@Composable
fun GeminiComputerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColors,
        content = content
    )
}
