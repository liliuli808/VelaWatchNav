package com.jichi.velanav.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val VelaDarkColors = darkColorScheme(
    primary = Color(0xFF00E676),
    onPrimary = Color(0xFF00210E),
    secondary = Color(0xFF00E5FF),
    background = Color(0xFF0B0F14),
    surface = Color(0xFF141B22),
    surfaceVariant = Color(0xFF1E2832),
    onBackground = Color(0xFFECEFF1),
    onSurface = Color(0xFFECEFF1),
    error = Color(0xFFFF5252)
)

@Composable
fun VelaNavTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = VelaDarkColors,
        content = content
    )
}
