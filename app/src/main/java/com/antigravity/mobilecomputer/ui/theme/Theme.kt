package com.antigravity.mobilecomputer.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val ObsidianColors = darkColorScheme(
    primary = Color(0xFF70B5FF),
    onPrimary = Color(0xFF061B38),
    primaryContainer = Color(0xFF1A3768),
    onPrimaryContainer = Color(0xFFE0EEFF),
    secondary = Color(0xFF34D399),
    onSecondary = Color(0xFF042619),
    secondaryContainer = Color(0xFF0F3D2F),
    onSecondaryContainer = Color(0xFFD1FAE5),
    tertiary = Color(0xFFFBBF24),
    onTertiary = Color(0xFF2B1C00),
    tertiaryContainer = Color(0xFF3D2B07),
    onTertiaryContainer = Color(0xFFFEF3C7),
    error = Color(0xFFF87171),
    onError = Color(0xFF2F080C),
    errorContainer = Color(0xFF451620),
    onErrorContainer = Color(0xFFFEE2E2),
    background = Color(0xFF080C18),
    onBackground = Color(0xFFE8EEF8),
    surface = Color(0xFF0F1629),
    onSurface = Color(0xFFE8EEF8),
    surfaceVariant = Color(0xFF172038),
    onSurfaceVariant = Color(0xFF9FB0CB),
    outline = Color(0xFF28354F),
    outlineVariant = Color(0xFF1E2940)
)

private val AppTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 23.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.2).sp
    ),
    titleLarge = TextStyle(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.Bold
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold
    ),
    bodyLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 21.sp
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 17.sp
    ),
    labelLarge = TextStyle(
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium
    )
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp)
)

@Composable
fun GeminiComputerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ObsidianColors,
        typography = AppTypography,
        shapes = AppShapes,
        content = content
    )
}
