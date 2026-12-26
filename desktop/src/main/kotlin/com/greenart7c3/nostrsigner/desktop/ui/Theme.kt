package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import org.jetbrains.skiko.SystemTheme
import org.jetbrains.skiko.currentSystemTheme

val Shapes = Shapes(
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(4.dp),
    large = RoundedCornerShape(0.dp),
)

val ButtonBorder = RoundedCornerShape(20.dp)

val primaryColor = Color(0xFFFFCA62)
val primaryVariant = Color(0xFFC8541A)
val secondaryColor = Color(0xFFFFCA62)
val orange = Color(0xFFFF6B00)

private val darkTextOnLightAccent = Color(0xFF201A0B)

internal val DarkColorPalette = darkColorScheme(
    primary = primaryColor,
    onPrimary = darkTextOnLightAccent,
    secondary = primaryVariant,
    onSecondary = Color.White,
    tertiary = secondaryColor,
    onTertiary = darkTextOnLightAccent,
    primaryContainer = secondaryColor,
    onPrimaryContainer = darkTextOnLightAccent,
    secondaryContainer = secondaryColor,
    onSecondaryContainer = darkTextOnLightAccent,
)

internal val LightColorPalette = lightColorScheme(
    primary = Color(0xFFB34712),
    onPrimary = Color.White,
    secondary = primaryVariant,
    tertiary = secondaryColor,
    onTertiary = darkTextOnLightAccent,
    primaryContainer = secondaryColor,
    onPrimaryContainer = darkTextOnLightAccent,
    secondaryContainer = secondaryColor,
    onSecondaryContainer = darkTextOnLightAccent,
    background = Color(0xFFF7F3EC),
    onBackground = Color(0xFF1F1B16),
    surface = Color(0xFFFFDE9E),
    onSurface = Color(0xFF1F1B16),
    onSurfaceVariant = Color(0xFF5A5248),
    surfaceContainerLowest = Color(0xFFFFFDF9),
    surfaceContainerLow = Color(0xFFF1ECE3),
    surfaceContainer = Color(0xFFFFDE9E),
    surfaceContainerHigh = Color(0xFFEAE3D7),
    surfaceContainerHighest = Color(0xFFE3DBCD),
    outlineVariant = Color(0xFFD7CEC0),
)

internal fun resolveDesktopDarkTheme(
    setting: Boolean?,
    systemInDarkTheme: Boolean,
    systemTheme: SystemTheme,
): Boolean = setting ?: (systemInDarkTheme || systemTheme == SystemTheme.UNKNOWN)

@Composable
internal fun isDesktopDarkTheme(): Boolean {
    val settings by SettingsStore.settings.collectAsState()
    return resolveDesktopDarkTheme(settings.darkTheme, isSystemInDarkTheme(), currentSystemTheme)
}

@Composable
fun NostrSignerTheme(content: @Composable () -> Unit) {
    val colors = if (isDesktopDarkTheme()) DarkColorPalette else LightColorPalette

    MaterialTheme(
        colorScheme = colors,
        shapes = Shapes,
        content = content,
    )
}
