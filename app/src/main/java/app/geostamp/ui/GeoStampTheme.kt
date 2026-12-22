package app.geostamp.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val day = lightColorScheme(
    primary = Color(0xFF10594D),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE1FFAB),
    onPrimaryContainer = Color(0xFF123E39),
    secondary = Color(0xFF4B6B62),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD9ECE3),
    onSecondaryContainer = Color(0xFF103A33),
    tertiary = Color(0xFF8A5A00),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFEBC2),
    onTertiaryContainer = Color(0xFF3F2A00),
    surface = Color(0xFFFAF8F2),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF4F2EA),
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFEFF3EE),
    surfaceVariant = Color(0xFFE6EEE8),
    onSurface = Color(0xFF103A33),
    onSurfaceVariant = Color(0xFF48665F),
    outline = Color(0xFF728982),
)

private val night = darkColorScheme(
    primary = Color(0xFFC6F78E),
    onPrimary = Color(0xFF112F27),
    primaryContainer = Color(0xFF295C4F),
    onPrimaryContainer = Color(0xFFE1FFAB),
    secondary = Color(0xFFA9CFC0),
    onSecondary = Color(0xFF0F2F27),
    secondaryContainer = Color(0xFF2B4B44),
    onSecondaryContainer = Color(0xFFD9ECE3),
    tertiary = Color(0xFFF2C36B),
    onTertiary = Color(0xFF3F2A00),
    tertiaryContainer = Color(0xFF4A3A12),
    onTertiaryContainer = Color(0xFFFFEBC2),
    surface = Color(0xFF0C201F),
    surfaceContainerLowest = Color(0xFF08191A),
    surfaceContainerLow = Color(0xFF10282A),
    surfaceContainer = Color(0xFF142F2D),
    surfaceContainerHigh = Color(0xFF1B3836),
    surfaceContainerHighest = Color(0xFF244542),
    surfaceVariant = Color(0xFF203E3A),
    onSurface = Color(0xFFE9F4ED),
    onSurfaceVariant = Color(0xFFB0CFC4),
    outline = Color(0xFF839E96),
)

@Composable
fun GeoStampTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) night else day, content = content)
}
