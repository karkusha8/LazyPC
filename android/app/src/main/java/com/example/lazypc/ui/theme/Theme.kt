package com.example.lazypc.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LazyLightColorScheme = lightColorScheme(
    primary = LazyPrimary,
    onPrimary = Color.White,
    primaryContainer = LazySurfaceAlt,
    onPrimaryContainer = LazyText,
    secondary = LazyPrimaryLight,
    onSecondary = LazyText,
    tertiary = LazySuccess,
    background = LazyBackground,
    onBackground = LazyText,
    surface = LazySurface,
    onSurface = LazyText,
    surfaceVariant = LazySurfaceAlt,
    onSurfaceVariant = LazyTextSecondary,
    outline = LazyOutline,
    error = LazyDanger,
    onError = Color.White
)

private val LazyDarkColorScheme = darkColorScheme(
    primary = LazyPrimaryLight,
    onPrimary = Color(0xFF211632),
    primaryContainer = LazyDarkSurfaceAlt,
    onPrimaryContainer = LazyDarkText,
    secondary = LazyPrimary,
    onSecondary = Color.White,
    tertiary = LazySuccess,
    background = LazyDarkBackground,
    onBackground = LazyDarkText,
    surface = LazyDarkSurface,
    onSurface = LazyDarkText,
    surfaceVariant = LazyDarkSurfaceAlt,
    onSurfaceVariant = LazyDarkTextSecondary,
    outline = Color(0xFF393440),
    error = LazyDanger,
    onError = Color.White
)

@Composable
fun LazyPCTheme(
    darkTheme: Boolean = false,
    // Kept for source compatibility. LazyPC uses a fixed brand palette.
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) LazyDarkColorScheme else LazyLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
