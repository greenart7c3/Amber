package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.RadioButtonColors
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.TextFieldColors
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import com.greenart7c3.nostrsigner.desktop.DesktopSingletonCleanupRule
import com.greenart7c3.nostrsigner.desktop.Session
import com.greenart7c3.nostrsigner.desktop.core.LinuxSystemTheme
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import org.jetbrains.skia.Bitmap
import org.jetbrains.skiko.SystemTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DesktopThemeTest {
    @get:Rule
    val cleanup = DesktopSingletonCleanupRule()

    @After
    fun restoreSessionAndLinuxTheme() {
        LinuxSystemTheme.setDetectedForTest(null)
        Session.loading.value = true
        Session.ready.value = false
        Session.account.value = null
    }

    @Test
    fun brandAndPaletteColorsRemainUnchanged() {
        assertEquals(Color(0xFFFFCA62), primaryColor)
        assertEquals(Color(0xFFC8541A), primaryVariant)
        assertEquals(Color(0xFFFFCA62), secondaryColor)
        assertEquals(Color(0xFFFF6B00), orange)
        assertEquals(primaryColor, LightColorPalette.primary)
        assertEquals(primaryColor, DarkColorPalette.primary)
        assertEquals(Color(0xFFFFDE9E), LightColorPalette.surface)
        assertEquals(Color(0xFFFFDE9E), LightColorPalette.surfaceContainer)
    }

    @Test
    fun accentAndOnContainerColorsMeetWcagContrastInLightAndDarkModes() {
        assertTrue(
            "primaryVariant on light background must exceed WCAG UI contrast (3.0:1)",
            contrastRatio(primaryVariant, LightColorPalette.background) >= 4.0,
        )
        assertTrue(
            "primaryVariant on light card must exceed WCAG UI contrast (3.0:1)",
            contrastRatio(primaryVariant, LightColorPalette.surfaceContainerLowest) >= 4.0,
        )
        assertTrue(
            "white checkmark/thumb on primaryVariant must exceed WCAG UI contrast (3.0:1)",
            contrastRatio(Color.White, primaryVariant) >= 4.0,
        )
        assertTrue(
            "primaryColor on dark background must meet WCAG AA (4.5:1)",
            contrastRatio(primaryColor, DarkColorPalette.background) >= 4.5,
        )
        assertTrue(
            "primaryColor on dark card must meet WCAG AA (4.5:1)",
            contrastRatio(primaryColor, DarkColorPalette.surfaceContainerLow) >= 4.5,
        )
        assertTrue(
            "onPrimary on primary must meet WCAG AA (4.5:1)",
            contrastRatio(LightColorPalette.onPrimary, LightColorPalette.primary) >= 4.5,
        )
        assertTrue(
            "onSecondaryContainer on secondaryContainer must meet WCAG AA (4.5:1)",
            contrastRatio(LightColorPalette.onSecondaryContainer, LightColorPalette.secondaryContainer) >= 4.5,
        )
    }

    @Test
    fun resolveDesktopDarkThemeHonorsExplicitSettingAndLinuxDetectionWithoutForcingDark() {
        assertTrue(resolveDesktopDarkTheme(setting = true, isLinux = true, linuxDetectedDark = false, skikoSystemInDarkTheme = false))
        assertFalse(resolveDesktopDarkTheme(setting = false, isLinux = true, linuxDetectedDark = true, skikoSystemInDarkTheme = true))

        assertTrue(resolveDesktopDarkTheme(setting = null, isLinux = true, linuxDetectedDark = true, skikoSystemInDarkTheme = false))
        assertFalse(resolveDesktopDarkTheme(setting = null, isLinux = true, linuxDetectedDark = false, skikoSystemInDarkTheme = true))
        assertFalse(resolveDesktopDarkTheme(setting = null, isLinux = true, linuxDetectedDark = null, skikoSystemInDarkTheme = false))
        assertTrue(resolveDesktopDarkTheme(setting = null, isLinux = true, linuxDetectedDark = null, skikoSystemInDarkTheme = true))

        assertFalse(resolveDesktopDarkTheme(setting = null, isLinux = false, linuxDetectedDark = true, skikoSystemInDarkTheme = false))
        assertTrue(resolveDesktopDarkTheme(setting = null, isLinux = false, linuxDetectedDark = false, skikoSystemInDarkTheme = true))
    }

    @Test
    fun isSystemThemeDetectionUnknownOnlyWhenNoSourceProvidesTheme() {
        assertTrue(isSystemThemeDetectionUnknown(isLinux = true, linuxDetectedDark = null, linuxProbePending = false, skikoTheme = SystemTheme.UNKNOWN))
        assertTrue(isSystemThemeDetectionUnknown(isLinux = false, linuxDetectedDark = null, linuxProbePending = false, skikoTheme = SystemTheme.UNKNOWN))

        assertFalse(isSystemThemeDetectionUnknown(isLinux = true, linuxDetectedDark = null, linuxProbePending = true, skikoTheme = SystemTheme.UNKNOWN))
        assertFalse(isSystemThemeDetectionUnknown(isLinux = true, linuxDetectedDark = null, linuxProbePending = false, skikoTheme = null))
        assertFalse(isSystemThemeDetectionUnknown(isLinux = true, linuxDetectedDark = true, linuxProbePending = false, skikoTheme = SystemTheme.UNKNOWN))
        assertFalse(isSystemThemeDetectionUnknown(isLinux = true, linuxDetectedDark = false, linuxProbePending = false, skikoTheme = SystemTheme.UNKNOWN))
        assertFalse(isSystemThemeDetectionUnknown(isLinux = true, linuxDetectedDark = null, linuxProbePending = false, skikoTheme = SystemTheme.DARK))
        assertFalse(isSystemThemeDetectionUnknown(isLinux = false, linuxDetectedDark = null, linuxProbePending = false, skikoTheme = SystemTheme.LIGHT))
    }

    @Test
    fun lockScreenAppPaintsRootBackgroundInLightAndDarkModes() {
        Session.loading.value = false
        PassphraseLock.state.value = PassphraseLock.Status.LOCKED

        SettingsStore.update { it.copy(darkTheme = false) }
        val lightPixel = renderCornerPixel { NostrSignerTheme { App() } }
        assertColorClose(LightColorPalette.background, lightPixel)

        SettingsStore.update { it.copy(darkTheme = true) }
        val darkPixel = renderCornerPixel { NostrSignerTheme { App() } }
        assertColorClose(DarkColorPalette.background, darkPixel)
    }

    @Test
    fun systemThemeFollowsLinuxDetectedThemeWhenSettingIsNull() {
        if (!LinuxSystemTheme.isLinux()) return
        Session.loading.value = false
        PassphraseLock.state.value = PassphraseLock.Status.LOCKED
        SettingsStore.update { it.copy(darkTheme = null) }

        LinuxSystemTheme.setDetectedForTest(true)
        assertColorClose(DarkColorPalette.background, renderCornerPixel { NostrSignerTheme { App() } })

        LinuxSystemTheme.setDetectedForTest(false)
        assertColorClose(LightColorPalette.background, renderCornerPixel { NostrSignerTheme { App() } })
    }

    @Test
    fun controlAccentHelpersUsePrimaryVariantInLightAndPrimaryColorInDark() {
        val light = captureControlColors(darkTheme = false)
        assertEquals(primaryVariant, light.accent)
        assertEquals(primaryVariant, light.selectionHandle)
        assertEquals(primaryVariant, light.textField.focusedIndicatorColor)
        assertEquals(primaryVariant, light.textField.focusedLabelColor)
        assertEquals(primaryVariant, light.textField.cursorColor)
        assertEquals(primaryVariant, light.checkbox.checkedBoxColor)
        assertEquals(Color.White, light.checkbox.checkedCheckmarkColor)
        assertEquals(primaryVariant, light.radio.selectedColor)
        assertEquals(primaryVariant, light.switch.checkedTrackColor)
        assertEquals(Color.White, light.switch.checkedThumbColor)

        val dark = captureControlColors(darkTheme = true)
        assertEquals(primaryColor, dark.accent)
        assertEquals(primaryColor, dark.selectionHandle)
        assertEquals(primaryColor, dark.textField.focusedIndicatorColor)
        assertEquals(primaryColor, dark.textField.focusedLabelColor)
        assertEquals(primaryColor, dark.textField.cursorColor)
        assertEquals(primaryColor, dark.radio.selectedColor)
    }

    @Test
    fun passphraseSetupScreenRendersInLightAndDarkModes() {
        Session.loading.value = false
        PassphraseLock.state.value = PassphraseLock.Status.DISABLED

        SettingsStore.update { it.copy(darkTheme = false) }
        assertColorClose(LightColorPalette.background, renderCornerPixel { NostrSignerTheme { App() } })

        SettingsStore.update { it.copy(darkTheme = true) }
        assertColorClose(DarkColorPalette.background, renderCornerPixel { NostrSignerTheme { App() } })
    }

    private data class CapturedControlColors(
        val accent: Color,
        val selectionHandle: Color,
        val textField: TextFieldColors,
        val checkbox: CheckboxColors,
        val radio: RadioButtonColors,
        val switch: SwitchColors,
    )

    private fun captureControlColors(darkTheme: Boolean): CapturedControlColors {
        SettingsStore.update { it.copy(darkTheme = darkTheme) }
        var captured: CapturedControlColors? = null
        val scene = ImageComposeScene(width = 400, height = 300, density = Density(1f)) {
            NostrSignerTheme {
                captured = CapturedControlColors(
                    accent = amberAccentColor(),
                    selectionHandle = LocalTextSelectionColors.current.handleColor,
                    textField = amberOutlinedTextFieldColors(),
                    checkbox = amberCheckboxColors(),
                    radio = amberRadioButtonColors(),
                    switch = amberSwitchColors(),
                )
            }
        }
        try {
            scene.render(0L)
            return checkNotNull(captured)
        } finally {
            scene.close()
        }
    }

    private fun renderCornerPixel(content: @androidx.compose.runtime.Composable () -> Unit): Color {
        val scene = ImageComposeScene(width = 800, height = 600, density = Density(1f), content = content)
        try {
            scene.render(0L)
            val image = scene.render(16_000_000L)
            val bitmap = Bitmap.makeFromImage(image)
            return Color(bitmap.getColor(8, 8))
        } finally {
            scene.close()
        }
    }

    private fun assertColorClose(expected: Color, actual: Color) {
        val expectedArgb = expected.toArgb()
        val actualArgb = actual.toArgb()
        assertEquals("alpha mismatch", (expectedArgb ushr 24) and 0xFF, (actualArgb ushr 24) and 0xFF)
        assertTrue(
            "expected $expected (${expectedArgb.toUInt().toString(16)}) but got $actual (${actualArgb.toUInt().toString(16)})",
            kotlin.math.abs(((expectedArgb ushr 16) and 0xFF) - ((actualArgb ushr 16) and 0xFF)) <= 2 &&
                kotlin.math.abs(((expectedArgb ushr 8) and 0xFF) - ((actualArgb ushr 8) and 0xFF)) <= 2 &&
                kotlin.math.abs((expectedArgb and 0xFF) - (actualArgb and 0xFF)) <= 2,
        )
    }

    private fun contrastRatio(foreground: Color, background: Color): Double {
        val l1 = foreground.luminance().toDouble()
        val l2 = background.luminance().toDouble()
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }
}
