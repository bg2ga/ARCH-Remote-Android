package com.yunsmall.usbipdcpp.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = ArchCyan,
    onPrimary = ArchNavy,
    primaryContainer = Color(0xFF123A55),
    onPrimaryContainer = Color(0xFFD8F4FF),
    secondary = ArchGreen,
    tertiary = ArchPurple,
    background = Color(0xFF081015),
    surface = ArchSurfaceDark,
    surfaceVariant = Color(0xFF18242B),
    onSurface = Color(0xFFE7F2FF),
    onSurfaceVariant = Color(0xFFA9BCD2),
    error = Color(0xFFFF7A86)
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF0277BD),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD9F1FF),
    onPrimaryContainer = Color(0xFF06344D),
    secondary = Color(0xFF047857),
    tertiary = Color(0xFF6D4AE8),
    background = Color(0xFFF3F8FF),
    surface = Color.White,
    surfaceVariant = Color(0xFFE7F0FA),
    onSurface = Color(0xFF0A1C32),
    onSurfaceVariant = Color(0xFF4B6077),
    error = Color(0xFFB4232F)
)

@Composable
fun UsbipdcppTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = Typography,
        content = content
    )
}
