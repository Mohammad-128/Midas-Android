package com.midas.csvsearch.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val MidasBlue = Color(0xFF0067C0)
val MidasBlueDark = Color(0xFF004580)
val MidasBlueLight = Color(0xFFE5F1FB)
val MidasBackground = Color(0xFFF8F9FA)
val MidasCard = Color(0xFFFFFFFF)
val MidasBorder = Color(0xFFE0E0E0)
val MidasTextPrimary = Color(0xFF1A1A1A)
val MidasTextSecondary = Color(0xFF5F6368)
val MidasRowAlt = Color(0xFFFAFAFA)
val MidasHeaderBg = Color(0xFFF3F3F3)

private val MidasColorScheme = lightColorScheme(
    primary = MidasBlue,
    onPrimary = Color.White,
    primaryContainer = MidasBlueLight,
    onPrimaryContainer = MidasBlueDark,
    secondary = Color(0xFF00539C),
    onSecondary = Color.White,
    background = MidasBackground,
    onBackground = MidasTextPrimary,
    surface = MidasCard,
    onSurface = MidasTextPrimary,
    surfaceVariant = MidasHeaderBg,
    onSurfaceVariant = MidasTextSecondary,
    outline = MidasBorder
)

@Composable
fun MidasTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MidasColorScheme,
        content = content
    )
}
