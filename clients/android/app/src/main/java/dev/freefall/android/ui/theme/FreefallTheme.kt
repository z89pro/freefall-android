package dev.freefall.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class FreefallPalette(
    val ink: Color,
    val ink2: Color,
    val surface: Color,
    val card: Color,
    val cardOn: Color,
    val action: Color,
    val actionText: Color,
    val accentText: Color,
    val ok: Color,
    val warn: Color,
    val danger: Color,
    val dangerContainer: Color,
    val line: Color,
    val skyColors: List<Color>,
    val isDark: Boolean,
) {
    val skyBrush: Brush
        get() = Brush.verticalGradient(skyColors)
}

private val LightPalette = FreefallPalette(
    ink = Color(0xFF15171C),
    ink2 = Color(0xFF50555F),
    surface = Color(0xFFFFFFFF),
    card = Color(0xFFF6F7F9),
    cardOn = Color(0xFFFFF3EE),
    action = Color(0xFFC93C12),
    actionText = Color(0xFFFFFFFF),
    accentText = Color(0xFFB33A10),
    ok = Color(0xFF137A50),
    warn = Color(0xFF9A5B00),
    danger = Color(0xFFB3261E),
    dangerContainer = Color(0xFFFCE8E6),
    line = Color(0xFFD5D8DE),
    skyColors = listOf(
        Color(0xFFA9C6F2),
        Color(0xFFD3DCEF),
        Color(0xFFF8D9C2),
        Color(0xFFF6BE9E),
    ),
    isDark = false,
)

private val DarkPalette = FreefallPalette(
    ink = Color(0xFFF3F4F7),
    ink2 = Color(0xFFB4B9C4),
    surface = Color(0xFF17191F),
    card = Color(0xFF22252D),
    cardOn = Color(0xFF3A2620),
    action = Color(0xFFC93C12),
    actionText = Color(0xFFFFFFFF),
    accentText = Color(0xFFFF9A78),
    ok = Color(0xFF4FD39A),
    warn = Color(0xFFFFBE5C),
    danger = Color(0xFFFF897D),
    dangerContainer = Color(0xFF4C1C18),
    line = Color(0xFF3A3E48),
    skyColors = listOf(
        Color(0xFF121A33),
        Color(0xFF1E2747),
        Color(0xFF3B2E4A),
        Color(0xFF5A3542),
    ),
    isDark = true,
)

val LocalFreefallPalette = staticCompositionLocalOf { LightPalette }

object FreefallColors {
    val palette: FreefallPalette
        @Composable get() = LocalFreefallPalette.current
}

private val LightColorScheme = lightColorScheme(
    primary = LightPalette.action,
    onPrimary = LightPalette.actionText,
    primaryContainer = LightPalette.cardOn,
    onPrimaryContainer = LightPalette.accentText,
    secondary = LightPalette.ok,
    onSecondary = Color.White,
    background = LightPalette.surface,
    onBackground = LightPalette.ink,
    surface = LightPalette.surface,
    onSurface = LightPalette.ink,
    surfaceVariant = LightPalette.card,
    onSurfaceVariant = LightPalette.ink2,
    outline = LightPalette.line,
    outlineVariant = LightPalette.line.copy(alpha = 0.6f),
    error = LightPalette.danger,
    onError = Color.White,
    errorContainer = LightPalette.dangerContainer,
    onErrorContainer = Color(0xFF410E0B),
)

private val DarkColorScheme = darkColorScheme(
    primary = DarkPalette.action,
    onPrimary = DarkPalette.actionText,
    primaryContainer = DarkPalette.cardOn,
    onPrimaryContainer = DarkPalette.accentText,
    secondary = DarkPalette.ok,
    onSecondary = Color(0xFF062E1D),
    background = DarkPalette.surface,
    onBackground = DarkPalette.ink,
    surface = DarkPalette.surface,
    onSurface = DarkPalette.ink,
    surfaceVariant = DarkPalette.card,
    onSurfaceVariant = DarkPalette.ink2,
    outline = DarkPalette.line,
    outlineVariant = DarkPalette.line.copy(alpha = 0.6f),
    error = DarkPalette.danger,
    onError = Color(0xFF410E0B),
    errorContainer = DarkPalette.dangerContainer,
    onErrorContainer = Color(0xFFFFDAD6),
)

private val FreefallTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 24.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp,
    ),
    titleLarge = TextStyle(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    titleSmall = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    bodyLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelLarge = TextStyle(
        fontSize = 14.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.2.sp,
    ),
)

private val FreefallShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
)

@Composable
fun FreefallTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkPalette else LightPalette
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    CompositionLocalProvider(LocalFreefallPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = FreefallTypography,
            shapes = FreefallShapes,
            content = content,
        )
    }
}
