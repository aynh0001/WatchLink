package com.wearlink.assistant.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class ThemeMode { DARK, AMOLED, LIGHT }

object Brand {
    val Mint = Color(0xFF00E5C0)
    val MintDeep = Color(0xFF00BFA5)
    val Blue = Color(0xFF3D8BFF)
    val BlueDeep = Color(0xFF2979FF)
    val Danger = Color(0xFFFF6B6B)
    val Warning = Color(0xFFFFC15E)
    val Success = Color(0xFF3DDC97)

    val Gradient = listOf(MintDeep, Blue)
}

private val DarkScheme = darkColorScheme(
    primary = Brand.Mint,
    onPrimary = Color(0xFF00120F),
    primaryContainer = Color(0xFF04332E),
    onPrimaryContainer = Color(0xFFB6FFF2),
    secondary = Brand.Blue,
    onSecondary = Color(0xFF001227),
    secondaryContainer = Color(0xFF122A4A),
    onSecondaryContainer = Color(0xFFD6E5FF),
    tertiary = Brand.MintDeep,
    background = Color(0xFF080A0F),
    onBackground = Color(0xFFF2F5F9),
    surface = Color(0xFF10141C),
    onSurface = Color(0xFFF2F5F9),
    surfaceVariant = Color(0xFF181D27),
    onSurfaceVariant = Color(0xFF98A3B3),
    surfaceContainer = Color(0xFF12161F),
    surfaceContainerHigh = Color(0xFF171C26),
    surfaceContainerHighest = Color(0xFF1D2330),
    outline = Color(0xFF2B3341),
    outlineVariant = Color(0xFF1E2531),
    error = Brand.Danger,
    onError = Color(0xFF2A0505),
    scrim = Color(0xCC000000)
)

private val AmoledScheme = DarkScheme.copy(
    background = Color(0xFF000000),
    surface = Color(0xFF07090C),
    surfaceContainer = Color(0xFF0A0D12),
    surfaceContainerHigh = Color(0xFF0F1319),
    surfaceContainerHighest = Color(0xFF151A22),
    surfaceVariant = Color(0xFF12161C),
    outlineVariant = Color(0xFF141922)
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF00897B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCFF7EF),
    onPrimaryContainer = Color(0xFF00332D),
    secondary = Brand.BlueDeep,
    onSecondary = Color.White,
    background = Color(0xFFF6F8FB),
    onBackground = Color(0xFF10131A),
    surface = Color.White,
    onSurface = Color(0xFF10131A),
    surfaceVariant = Color(0xFFEEF1F6),
    onSurfaceVariant = Color(0xFF5C6675),
    surfaceContainer = Color(0xFFF1F4F9),
    surfaceContainerHigh = Color(0xFFE9EDF4),
    outline = Color(0xFFD3DAE4),
    outlineVariant = Color(0xFFE3E8F0),
    error = Color(0xFFD32F2F)
)

private val AppTypography = Typography(
    displaySmall = TextStyle(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineLarge = TextStyle(fontSize = 27.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    headlineMedium = TextStyle(fontSize = 23.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
    headlineSmall = TextStyle(fontSize = 20.sp, lineHeight = 27.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontSize = 13.5.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 11.5.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 10.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium)
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

@Composable
fun WatchLinkTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val scheme = when (mode) {
        ThemeMode.DARK -> DarkScheme
        ThemeMode.AMOLED -> AmoledScheme
        ThemeMode.LIGHT -> LightScheme
    }
    MaterialTheme(
        colorScheme = scheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content
    )
}
