package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = SwiftTextWhite,
    onPrimary = SwiftBlack,
    primaryContainer = SwiftDarkSurfaceVariant,
    onPrimaryContainer = SwiftTextWhite,
    secondary = SwiftTextGrey,
    onSecondary = SwiftTextWhite,
    background = SwiftBlack,
    onBackground = SwiftTextWhite,
    surface = SwiftDarkSurface,
    onSurface = SwiftTextWhite,
    surfaceVariant = SwiftDarkSurfaceVariant,
    onSurfaceVariant = SwiftTextGrey,
    outline = SwiftDarkBorder,
    outlineVariant = SwiftDarkSurfaceVariant
)

private val LightColorScheme = lightColorScheme(
    primary = SwiftLightText,
    onPrimary = Color.White,
    primaryContainer = SwiftLightSurfaceVariant,
    onPrimaryContainer = SwiftLightText,
    secondary = SwiftLightTextGrey,
    onSecondary = Color.White,
    background = SwiftLightBg,
    onBackground = SwiftLightText,
    surface = SwiftLightSurface,
    onSurface = SwiftLightText,
    surfaceVariant = SwiftLightSurfaceVariant,
    onSurfaceVariant = SwiftLightTextGrey,
    outline = SwiftLightBorder,
    outlineVariant = SwiftLightSurfaceVariant
)

@Composable
fun SwiftTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
