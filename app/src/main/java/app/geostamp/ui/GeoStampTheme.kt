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
    surface = Color(0xFFFAF8F2),
    surfaceContainer = Color.White,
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
    surface = Color(0xFF0C201F),
    surfaceContainer = Color(0xFF142F2D),
    surfaceVariant = Color(0xFF203E3A),
    onSurface = Color(0xFFE9F4ED),
    onSurfaceVariant = Color(0xFFB0CFC4),
    outline = Color(0xFF839E96),
)

@Composable
fun GeoStampTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) night else day, content = content)
}
