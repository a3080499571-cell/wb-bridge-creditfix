package com.wbbridge.app.ui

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

// 不用动态取色。系统取色会把卡片染成薄荷绿/淡粉，一屏两种色调，就是“塑料感”的根源。
// 这里固定成：浅灰画布 + 白卡片 + 墨色文字 + 一个饱和绿强调色。
/** 固定几套强调色，用户自己挑；不跟系统动态取色。 */
enum class Accent(
    val label: String,
    val light: Long,
    val lightContainer: Long,
    val onLightContainer: Long,
    val dark: Long,
    val darkContainer: Long,
    val onDarkContainer: Long,
) {
    GREEN("绿", 0xFF00A870, 0xFFC9F2E0, 0xFF00382A, 0xFF4CD7A5, 0xFF005139, 0xFFB8F0DA),
    BLUE("蓝", 0xFF1E6FD9, 0xFFD6E3FF, 0xFF001B3E, 0xFFA9C7FF, 0xFF00306B, 0xFFD6E3FF),
    PURPLE("紫", 0xFF7C4DFF, 0xFFE9DDFF, 0xFF23005B, 0xFFCFBDFF, 0xFF3B1E85, 0xFFE9DDFF),
    ORANGE("橙", 0xFFC46A00, 0xFFFFDCC2, 0xFF2E1500, 0xFFFFB86B, 0xFF4A2800, 0xFFFFDCC2),
    RED("红", 0xFFC62828, 0xFFFFDAD6, 0xFF410002, 0xFFFFB4AB, 0xFF690005, 0xFFFFDAD6),
    TEAL("青", 0xFF007C91, 0xFFB8EAFA, 0xFF001F26, 0xFF6CD6F0, 0xFF004E5C, 0xFFB8EAFA);

    companion object {
        fun parse(raw: String?): Accent = entries.firstOrNull { it.name.equals(raw?.trim(), true) } ?: GREEN
    }
}

private val Light = lightColorScheme(
    primary = Color(0xFF00A870),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC9F2E0),
    onPrimaryContainer = Color(0xFF00382A),
    secondary = Color(0xFF4F6359),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3EFE9),
    onSecondaryContainer = Color(0xFF0C1F17),
    tertiary = Color(0xFF4A6178),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD6E4F0),
    onTertiaryContainer = Color(0xFF0A1E2E),
    background = Color(0xFFF5F6F7),
    onBackground = Color(0xFF111315),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111315),
    surfaceVariant = Color(0xFFE9ECEF),
    onSurfaceVariant = Color(0xFF5F6B66),
    outline = Color(0xFF8A938F),
    outlineVariant = Color(0xFFE3E7E5),
    error = Color(0xFFD93025),
    onError = Color.White,
    surfaceDim = Color(0xFFDCDEDF),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F8F9),
    surfaceContainer = Color(0xFFF1F3F4),
    surfaceContainerHigh = Color(0xFFEBEDEF),
    surfaceContainerHighest = Color(0xFFE4E7E9),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF4CD7A5),
    onPrimary = Color(0xFF00382A),
    primaryContainer = Color(0xFF005139),
    onPrimaryContainer = Color(0xFFB8F0DA),
    secondary = Color(0xFFB4CCC2),
    onSecondary = Color(0xFF20332C),
    secondaryContainer = Color(0xFF2A3B34),
    onSecondaryContainer = Color(0xFFCFE9DF),
    tertiary = Color(0xFFB1C9DE),
    onTertiary = Color(0xFF1B3145),
    tertiaryContainer = Color(0xFF32495E),
    onTertiaryContainer = Color(0xFFD6E4F0),
    background = Color(0xFF0F1112),
    onBackground = Color(0xFFE6E9E7),
    surface = Color(0xFF171A1B),
    onSurface = Color(0xFFE6E9E7),
    surfaceVariant = Color(0xFF3A4440),
    onSurfaceVariant = Color(0xFFA7B3AE),
    outline = Color(0xFF7A857F),
    outlineVariant = Color(0xFF2C3330),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    surfaceDim = Color(0xFF0B0D0E),
    surfaceBright = Color(0xFF2A3133),
    surfaceContainerLowest = Color(0xFF0B0D0E),
    surfaceContainerLow = Color(0xFF141718),
    surfaceContainer = Color(0xFF1A1E1F),
    surfaceContainerHigh = Color(0xFF212627),
    surfaceContainerHighest = Color(0xFF282E2F),
)

// 字号压到主流国内应用的密度。
private val WbTypography = Typography(
    headlineSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 24.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontSize = 13.5.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp, letterSpacing = 0.1.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.5.sp, letterSpacing = 0.3.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 10.5.sp, lineHeight = 14.sp, letterSpacing = 0.4.sp),
)

private val WbShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun WbTheme(accent: Accent = Accent.GREEN, content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val base = if (dark) Dark else Light
    val scheme = base.copy(
        primary = Color(if (dark) accent.dark else accent.light),
        onPrimary = if (dark) Color(0xFF101413) else Color.White,
        primaryContainer = Color(if (dark) accent.darkContainer else accent.lightContainer),
        onPrimaryContainer = Color(if (dark) accent.onDarkContainer else accent.onLightContainer),
    )
    MaterialTheme(
        colorScheme = scheme,
        typography = WbTypography,
        shapes = WbShapes,
        content = content,
    )
}
