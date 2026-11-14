package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val CloneSpaceDarkColorScheme = darkColorScheme(
    primary = CyanPrimary,
    onPrimary = OnCyanPrimary,
    primaryContainer = CyanPrimaryContainer,
    onPrimaryContainer = Color(0xFFB8F8FF),
    secondary = IndigoSecondary,
    onSecondary = OnIndigoSecondary,
    secondaryContainer = IndigoSecondaryContainer,
    onSecondaryContainer = Color(0xFFE5DEFF),
    tertiary = EmeraldSuccess,
    onTertiary = Color(0xFF002915),
    tertiaryContainer = EmeraldContainer,
    onTertiaryContainer = Color(0xFFA8FFD0),
    background = MidnightBackground,
    onBackground = TextPrimaryDark,
    surface = MidnightSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = MidnightSurfaceVariant,
    onSurfaceVariant = TextSecondaryDark,
    outline = OutlineDark,
    error = CoralError,
    errorContainer = CoralContainer,
    onError = Color.White,
    onErrorContainer = Color(0xFFFFDAD6)
)

@Composable
fun MyApplicationTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = CloneSpaceDarkColorScheme,
        typography = Typography,
        content = content
    )
}
