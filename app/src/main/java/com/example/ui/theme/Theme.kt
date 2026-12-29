package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val FloatChatDarkColors = darkColorScheme(
    primary = CyanBright,
    onPrimary = Color(0xFF031926),
    primaryContainer = Color(0xFF0C3B54),
    onPrimaryContainer = Color(0xFFBDEEFF),
    secondary = TealAccent,
    onSecondary = Color(0xFF042622),
    secondaryContainer = Color(0xFF103E3B),
    onSecondaryContainer = Color(0xFFB2F5EA),
    tertiary = AmberStatus,
    onTertiary = Color(0xFF2B1800),
    background = SlateAbyss,
    onBackground = SlateTextPrimary,
    surface = SlateAbyss,
    onSurface = SlateTextPrimary,
    surfaceVariant = SlateCard,
    onSurfaceVariant = SlateTextSecondary,
    surfaceContainerLowest = SlateObsidian,
    surfaceContainerLow = Color(0xFF0F1828),
    surfaceContainer = SlateCard,
    surfaceContainerHigh = SlateCardElevated,
    surfaceContainerHighest = Color(0xFF20304C),
    outline = SlateBorder,
    outlineVariant = Color(0xFF1C283E),
    error = RoseError,
    onError = Color(0xFF3A0612),
    errorContainer = Color(0xFF4C1120),
    onErrorContainer = Color(0xFFFFD8DF),
)

private val FloatChatLightColors = lightColorScheme(
    primary = CyanDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD5F3FB),
    onPrimaryContainer = Color(0xFF063240),
    secondary = TealDeep,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCF5EE),
    onSecondaryContainer = Color(0xFF063530),
    tertiary = Color(0xFFB45309),
    onTertiary = Color.White,
    background = FrostCanvas,
    onBackground = FrostTextPrimary,
    surface = FrostCanvas,
    onSurface = FrostTextPrimary,
    surfaceVariant = FrostSurfaceVariant,
    onSurfaceVariant = FrostTextSecondary,
    surfaceContainerLowest = FrostSurface,
    surfaceContainerLow = Color(0xFFF8FBFE),
    surfaceContainer = FrostSurface,
    surfaceContainerHigh = Color(0xFFEDF4FA),
    surfaceContainerHighest = FrostSurfaceVariant,
    outline = FrostBorder,
    outlineVariant = Color(0xFFDEEAFA),
    error = Color(0xFFBE123C),
    onError = Color.White,
    errorContainer = Color(0xFFFFE4E9),
    onErrorContainer = Color(0xFF4C0519),
)

val FloatChatShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

enum class ThemePreference {
    DARK,
    LIGHT,
    SYSTEM,
}

@Composable
fun FloatChatTheme(
    themePreference: ThemePreference = ThemePreference.DARK,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themePreference) {
        ThemePreference.DARK -> true
        ThemePreference.LIGHT -> false
        ThemePreference.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (darkTheme) FloatChatDarkColors else FloatChatLightColors,
        typography = FloatChatTypography,
        shapes = FloatChatShapes,
        content = content,
    )
}
