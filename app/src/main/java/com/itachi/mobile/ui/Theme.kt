package com.itachi.mobile.ui

import androidx.compose.foundation.isSystemInDarkTheme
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
import com.itachi.mobile.data.ThemeMode

/** Crimson marks the core and the one main action. Amber means "needs you", green means "verified". */
private val Dark = darkColorScheme(
    primary = Color(0xFFE5485D), onPrimary = Color(0xFF1B0307),
    primaryContainer = Color(0xFF4A111B), onPrimaryContainer = Color(0xFFFFDADD),
    secondary = Color(0xFF9FB0C8), onSecondary = Color(0xFF131A24),
    secondaryContainer = Color(0xFF29313D), onSecondaryContainer = Color(0xFFD9E3F2),
    tertiary = Color(0xFF7FC0A5), onTertiary = Color(0xFF06231A),
    background = Color(0xFF100C0E), onBackground = Color(0xFFF1E9E2),
    surface = Color(0xFF100C0E), onSurface = Color(0xFFF1E9E2),
    surfaceVariant = Color(0xFF2A2226), onSurfaceVariant = Color(0xFFBFB2AE),
    surfaceContainerLowest = Color(0xFF0B0809), surfaceContainerLow = Color(0xFF171113), surfaceContainer = Color(0xFF1C1518),
    surfaceContainerHigh = Color(0xFF251D20), surfaceContainerHighest = Color(0xFF30272A),
    outline = Color(0xFF857876), outlineVariant = Color(0xFF3D3336), error = Color(0xFFE9B455), onError = Color(0xFF2A1C00),
)
private val Light = lightColorScheme(
    primary = Color(0xFFA50F27), onPrimary = Color.White,
    primaryContainer = Color(0xFFFADADD), onPrimaryContainer = Color(0xFF46040E),
    secondary = Color(0xFF45546A), onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDE5F0), onSecondaryContainer = Color(0xFF17212F),
    tertiary = Color(0xFF256B52), onTertiary = Color.White,
    background = Color(0xFFF6F4F5), onBackground = Color(0xFF1C1517),
    surface = Color(0xFFF6F4F5), onSurface = Color(0xFF1C1517),
    surfaceVariant = Color(0xFFE6E0E2), onSurfaceVariant = Color(0xFF584D50),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF0EDEE), surfaceContainer = Color(0xFFEAE6E8),
    surfaceContainerHigh = Color(0xFFE4DFE1), surfaceContainerHighest = Color(0xFFDED8DB),
    outline = Color(0xFF8A7E81), outlineVariant = Color(0xFFD0C7CA), error = Color(0xFF7D5600), onError = Color.White,
)

private val base = Typography()
private val Type = Typography(
    headlineMedium = TextStyle(fontSize = 26.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 25.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
    labelLarge = base.labelLarge, labelMedium = base.labelMedium, labelSmall = base.labelSmall,
)

@Composable
fun isDark(mode: ThemeMode) = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.DARK -> true; ThemeMode.LIGHT -> false }

@Composable
fun ItachiTheme(mode: ThemeMode, content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = if (isDark(mode)) Dark else Light, typography = Type,
    shapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(22.dp)), content = content,
)
