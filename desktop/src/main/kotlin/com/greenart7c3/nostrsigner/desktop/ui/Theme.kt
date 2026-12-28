package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.greenart7c3.nostrsigner.desktop.core.LinuxSystemTheme
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    primary = primaryColor,
    onPrimary = darkTextOnLightAccent,
    secondary = primaryVariant,
    tertiary = secondaryColor,
    onTertiary = darkTextOnLightAccent,
    primaryContainer = secondaryColor,
    onPrimaryContainer = darkTextOnLightAccent,
    secondaryContainer = secondaryColor,
    onSecondaryContainer = darkTextOnLightAccent,
    surface = Color(0xFFFFDE9E),
    surfaceContainer = Color(0xFFFFDE9E),
)

internal fun resolveDesktopDarkTheme(
    setting: Boolean?,
    isLinux: Boolean,
    linuxDetectedDark: Boolean?,
    skikoSystemInDarkTheme: Boolean,
): Boolean = when {
    setting != null -> setting
    isLinux -> linuxDetectedDark ?: skikoSystemInDarkTheme
    else -> skikoSystemInDarkTheme
}

internal fun isSystemThemeDetectionUnknown(
    isLinux: Boolean,
    linuxDetectedDark: Boolean?,
    linuxProbePending: Boolean,
    skikoTheme: SystemTheme?,
): Boolean {
    if (isLinux && (linuxProbePending || linuxDetectedDark != null)) return false
    return skikoTheme == SystemTheme.UNKNOWN
}

@Composable
internal fun isDesktopDarkTheme(): Boolean {
    val settings by SettingsStore.settings.collectAsState()
    val linuxDark by LinuxSystemTheme.isDark.collectAsState()
    return resolveDesktopDarkTheme(
        setting = settings.darkTheme,
        isLinux = LinuxSystemTheme.isLinux(),
        linuxDetectedDark = linuxDark,
        skikoSystemInDarkTheme = isSystemInDarkTheme(),
    )
}

@Composable
internal fun isSystemThemeUnknown(): Boolean {
    val isLinux = LinuxSystemTheme.isLinux()
    val linuxDark by LinuxSystemTheme.isDark.collectAsState()
    val linuxProbePending by LinuxSystemTheme.probePending.collectAsState()
    val systemDark = isSystemInDarkTheme()
    val linuxResolvedOrPending = isLinux && (linuxProbePending || linuxDark != null)
    val needSkikoCheck = !systemDark && !linuxResolvedOrPending
    val skikoTheme by produceState<SystemTheme?>(initialValue = null, key1 = needSkikoCheck) {
        value = if (needSkikoCheck) {
            withContext(Dispatchers.IO) { currentSystemTheme }
        } else {
            null
        }
    }
    if (systemDark) return false
    return isSystemThemeDetectionUnknown(
        isLinux = isLinux,
        linuxDetectedDark = linuxDark,
        linuxProbePending = linuxProbePending,
        skikoTheme = skikoTheme,
    )
}

@Composable
internal fun amberAccentColor(): Color = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) {
    primaryColor
} else {
    primaryVariant
}

@Composable
fun NostrSignerTheme(content: @Composable () -> Unit) {
    val darkTheme = isDesktopDarkTheme()
    val colors = if (darkTheme) DarkColorPalette else LightColorPalette
    val selectionAccent = if (darkTheme) primaryColor else primaryVariant
    val selectionColors = remember(selectionAccent) {
        TextSelectionColors(
            handleColor = selectionAccent,
            backgroundColor = selectionAccent.copy(alpha = 0.25f),
        )
    }

    MaterialTheme(
        colorScheme = colors,
        shapes = Shapes,
    ) {
        CompositionLocalProvider(
            LocalTextSelectionColors provides selectionColors,
            content = content,
        )
    }
}
