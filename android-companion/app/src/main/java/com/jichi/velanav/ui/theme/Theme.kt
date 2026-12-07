package com.jichi.velanav.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val VelaDarkColors = darkColorScheme(
    primary = Color(0xFF00E676),
    onPrimary = Color(0xFF00210E),
    primaryContainer = Color(0xFF0A2C1D),
    onPrimaryContainer = Color(0xFF8CFFC4),
    secondary = Color(0xFF00E5FF),
    onSecondary = Color(0xFF00252B),
    tertiary = Color(0xFFFFC107),
    onTertiary = Color(0xFF2B1D00),
    background = Color(0xFF05080A),
    onBackground = Color(0xFFE8F1F3),
    surface = Color(0xFF0D1418),
    onSurface = Color(0xFFE8F1F3),
    surfaceVariant = Color(0xFF16232B),
    onSurfaceVariant = Color(0xFF8CA0AA),
    surfaceContainer = Color(0xFF0D1418),
    surfaceContainerHigh = Color(0xFF121C22),
    outline = Color(0xFF1F2E37),
    outlineVariant = Color(0xFF16232B),
    error = Color(0xFFFF5252),
    onError = Color(0xFF2B0006),
    errorContainer = Color(0xFF2A1113),
    onErrorContainer = Color(0xFFFF9E9E)
)

private val VelaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun VelaNavTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = VelaDarkColors,
        shapes = VelaShapes,
        content = content
    )
}
