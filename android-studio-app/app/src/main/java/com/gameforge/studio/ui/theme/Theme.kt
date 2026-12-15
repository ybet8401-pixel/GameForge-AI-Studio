package com.gameforge.studio.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val StudioCanvas = Color(0xFFF8FAFC)
val StudioSurface = Color(0xFFFFFFFF)
val StudioSurfaceMuted = Color(0xFFF1F5F9)
val ForgeOrange = Color(0xFFEA580C)
val StudioBlue = Color(0xFF2563EB)
val AgentViolet = Color(0xFF7C3AED)
val InkPrimary = Color(0xFF0F172A)
val InkSecondary = Color(0xFF475569)

private val GameForgeColorScheme = lightColorScheme(
    primary = ForgeOrange,
    onPrimary = Color.White,
    secondary = StudioBlue,
    onSecondary = Color.White,
    tertiary = AgentViolet,
    onTertiary = Color.White,
    background = StudioCanvas,
    onBackground = InkPrimary,
    surface = StudioSurface,
    onSurface = InkPrimary,
    surfaceVariant = StudioSurfaceMuted,
    onSurfaceVariant = InkSecondary
)

@Composable
fun GameForgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = GameForgeColorScheme,
        content = content
    )
}
