package app.doorstop.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Amber = Color(0xFFF0B429)
private val Ink = Color(0xFF16201B)

private val Light = lightColorScheme(
    primary = Color(0xFF1B5642), onPrimary = Color.White,
    primaryContainer = Color(0xFFCFE6DB), onPrimaryContainer = Color(0xFF0C2F23),
    secondaryContainer = Color(0xFFD9E6DF), onSecondaryContainer = Ink,
    tertiaryContainer = Color(0xFFFBE7B8), onTertiaryContainer = Color(0xFF3D2C00),
    background = Color(0xFFF2F5F3), onBackground = Ink,
    surface = Color(0xFFF2F5F3), onSurface = Ink,
    surfaceVariant = Color(0xFFE3E9E5), onSurfaceVariant = Color(0xFF4A5750),
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFE3E9E5),
    outline = Color(0xFF7A8780), outlineVariant = Color(0xFFD3DBD6),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8FD0B4), onPrimary = Color(0xFF0C2F23),
    primaryContainer = Color(0xFF1F4A3A), onPrimaryContainer = Color(0xFFCFE6DB),
    secondaryContainer = Color(0xFF26352E), onSecondaryContainer = Color(0xFFE3E9E5),
    tertiaryContainer = Color(0xFF453407), onTertiaryContainer = Color(0xFFFBE7B8),
    background = Color(0xFF0D1210), onBackground = Color(0xFFE3E9E5),
    surface = Color(0xFF0D1210), onSurface = Color(0xFFE3E9E5),
    surfaceVariant = Color(0xFF222B27), onSurfaceVariant = Color(0xFFA9B6AF),
    surfaceContainer = Color(0xFF171E1B), surfaceContainerHigh = Color(0xFF1D2521),
    surfaceContainerHighest = Color(0xFF26302B),
    outline = Color(0xFF7A8780), outlineVariant = Color(0xFF2C3732),
)

/** The gate is always black, which also costs the least on OLED screens. */
private val Gate = Dark.copy(
    primary = Amber, onPrimary = Color(0xFF241A00),
    background = Color.Black, onBackground = Color(0xFFF2F5F3), surface = Color.Black,
)

@Composable
fun DoorstopTheme(gate: Boolean = false, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (gate) Gate else if (isSystemInDarkTheme()) Dark else Light, content = content)
}
