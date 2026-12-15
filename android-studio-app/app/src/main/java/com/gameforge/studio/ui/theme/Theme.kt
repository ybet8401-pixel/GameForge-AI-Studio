package com.gameforge.studio.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gameforge.studio.data.StudioThemeMode

// Brand Accents (Orange, Blue, Violet — used with 60-30-10 discipline)
val ForgeOrange = Color(0xFFEA580C)
val ForgeOrangeLight = Color(0xFFFF7A33)
val StudioBlue = Color(0xFF2563EB)
val StudioBlueLight = Color(0xFF60A5FA)
val AgentViolet = Color(0xFF7C3AED)
val AgentVioletLight = Color(0xFFA78BFA)

// Semantic States
val StatusSuccess = Color(0xFF16A34A)
val StatusWarning = Color(0xFFD97706)
val StatusError = Color(0xFFDC2626)

// Light Palette (Cool-neutral studio canvas)
val LightCanvas = Color(0xFFF6F7FB)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceElevated = Color(0xFFEDF1F7)
val LightBorder = Color(0xFFE2E8F0)
val LightInkPrimary = Color(0xFF0F172A)
val LightInkSecondary = Color(0xFF475569)

// Dark Palette (Deep engineering IDE canvas)
val DarkCanvas = Color(0xFF0B101B)
val DarkSurface = Color(0xFF121927)
val DarkSurfaceElevated = Color(0xFF1A2438)
val DarkBorder = Color(0xFF26334D)
val DarkInkPrimary = Color(0xFFF1F5F9)
val DarkInkSecondary = Color(0xFF94A3B8)

// Legacy aliases kept for compatibility
val StudioCanvas = LightCanvas
val StudioSurface = LightSurface
val StudioSurfaceMuted = LightSurfaceElevated
val InkPrimary = LightInkPrimary
val InkSecondary = LightInkSecondary

@Immutable
data class StudioExtendedColors(
    val border: Color,
    val surfaceElevated: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
    val codeBackground: Color,
    val codeForeground: Color,
    val isDark: Boolean
)

val LocalStudioColors = staticCompositionLocalOf {
    StudioExtendedColors(
        border = LightBorder,
        surfaceElevated = LightSurfaceElevated,
        success = StatusSuccess,
        warning = StatusWarning,
        error = StatusError,
        codeBackground = Color(0xFF0F172A),
        codeForeground = Color(0xFFE2E8F0),
        isDark = false
    )
}

enum class StudioWindowSize { COMPACT, MEDIUM, EXPANDED }

@Immutable
data class StudioLayoutMetrics(
    val windowSize: StudioWindowSize,
    val screenPadding: Dp,
    val cardPadding: Dp,
    val gridColumns: Int,
    val useNavigationRail: Boolean
)

fun computeLayoutMetrics(maxWidthDp: Dp): StudioLayoutMetrics {
    return when {
        maxWidthDp >= 840.dp -> StudioLayoutMetrics(
            windowSize = StudioWindowSize.EXPANDED,
            screenPadding = 24.dp,
            cardPadding = 20.dp,
            gridColumns = 3,
            useNavigationRail = true
        )
        maxWidthDp >= 600.dp -> StudioLayoutMetrics(
            windowSize = StudioWindowSize.MEDIUM,
            screenPadding = 20.dp,
            cardPadding = 16.dp,
            gridColumns = 2,
            useNavigationRail = true
        )
        else -> StudioLayoutMetrics(
            windowSize = StudioWindowSize.COMPACT,
            screenPadding = 16.dp,
            cardPadding = 14.dp,
            gridColumns = 1,
            useNavigationRail = false
        )
    }
}

private val LightColorScheme = lightColorScheme(
    primary = ForgeOrange,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFEDD5),
    onPrimaryContainer = Color(0xFF7C2D12),
    secondary = StudioBlue,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDBEAFE),
    onSecondaryContainer = Color(0xFF1E3A8A),
    tertiary = AgentViolet,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFEDE9FE),
    onTertiaryContainer = Color(0xFF4C1D95),
    background = LightCanvas,
    onBackground = LightInkPrimary,
    surface = LightSurface,
    onSurface = LightInkPrimary,
    surfaceVariant = LightSurfaceElevated,
    onSurfaceVariant = LightInkSecondary,
    outline = LightBorder,
    error = StatusError,
    onError = Color.White
)

private val DarkColorScheme = darkColorScheme(
    primary = ForgeOrangeLight,
    onPrimary = Color(0xFF1F0900),
    primaryContainer = Color(0xFF4A1D08),
    onPrimaryContainer = Color(0xFFFFDCC8),
    secondary = StudioBlueLight,
    onSecondary = Color(0xFF061B3A),
    secondaryContainer = Color(0xFF172B4D),
    onSecondaryContainer = Color(0xFFDBEAFE),
    tertiary = AgentVioletLight,
    onTertiary = Color(0xFF220A4A),
    tertiaryContainer = Color(0xFF2B1C54),
    onTertiaryContainer = Color(0xFFEDE9FE),
    background = DarkCanvas,
    onBackground = DarkInkPrimary,
    surface = DarkSurface,
    onSurface = DarkInkPrimary,
    surfaceVariant = DarkSurfaceElevated,
    onSurfaceVariant = DarkInkSecondary,
    outline = DarkBorder,
    error = Color(0xFFF87171),
    onError = Color(0xFF2A0505)
)

private val StudioTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.3).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        lineHeight = 25.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

@Composable
fun GameForgeTheme(
    themeMode: StudioThemeMode = StudioThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        StudioThemeMode.SYSTEM -> isSystemInDarkTheme()
        StudioThemeMode.LIGHT -> false
        StudioThemeMode.DARK -> true
    }

    val colorScheme = if (isDark) DarkColorScheme else LightColorScheme
    val extendedColors = if (isDark) {
        StudioExtendedColors(
            border = DarkBorder,
            surfaceElevated = DarkSurfaceElevated,
            success = Color(0xFF4ADE80),
            warning = Color(0xFFFBBF24),
            error = Color(0xFFF87171),
            codeBackground = Color(0xFF090D16),
            codeForeground = Color(0xFFE2E8F0),
            isDark = true
        )
    } else {
        StudioExtendedColors(
            border = LightBorder,
            surfaceElevated = LightSurfaceElevated,
            success = StatusSuccess,
            warning = StatusWarning,
            error = StatusError,
            codeBackground = Color(0xFF0F172A),
            codeForeground = Color(0xFFE2E8F0),
            isDark = false
        )
    }

    CompositionLocalProvider(LocalStudioColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = StudioTypography,
            content = content
        )
    }
}
