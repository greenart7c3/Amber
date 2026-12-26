package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import com.greenart7c3.nostrsigner.desktop.DesktopSingletonCleanupRule
import com.greenart7c3.nostrsigner.desktop.Session
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccount
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import org.jetbrains.skia.Bitmap
import org.jetbrains.skiko.SystemTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class DesktopThemeTest {
    @get:Rule
    val cleanup = DesktopSingletonCleanupRule()

    private var savedLoading: Boolean = true
    private var savedReady: Boolean = false
    private var savedAddingAccount: Boolean = false
    private var savedAccount: DesktopAccount? = null

    @Before
    fun setUp() {
        savedLoading = Session.loading.value
        savedReady = Session.ready.value
        savedAddingAccount = Session.addingAccount.value
        savedAccount = Session.account.value
    }

    @After
    fun tearDown() {
        Session.loading.value = savedLoading
        Session.ready.value = savedReady
        Session.addingAccount.value = savedAddingAccount
        Session.account.value = savedAccount
    }

    @Test
    fun resolveDesktopDarkThemeHonorsExplicitDarkSettingAcrossAllSystemThemes() {
        for (systemTheme in SystemTheme.entries) {
            for (systemInDarkTheme in listOf(false, true)) {
                assertTrue(
                    "setting=true should force dark for systemInDarkTheme=$systemInDarkTheme, systemTheme=$systemTheme",
                    resolveDesktopDarkTheme(
                        setting = true,
                        systemInDarkTheme = systemInDarkTheme,
                        systemTheme = systemTheme,
                    ),
                )
            }
        }
    }

    @Test
    fun resolveDesktopDarkThemeHonorsExplicitLightSettingAcrossAllSystemThemes() {
        for (systemTheme in SystemTheme.entries) {
            for (systemInDarkTheme in listOf(false, true)) {
                assertFalse(
                    "setting=false should force light for systemInDarkTheme=$systemInDarkTheme, systemTheme=$systemTheme",
                    resolveDesktopDarkTheme(
                        setting = false,
                        systemInDarkTheme = systemInDarkTheme,
                        systemTheme = systemTheme,
                    ),
                )
            }
        }
    }

    @Test
    fun resolveDesktopDarkThemeSystemSettingFollowsOsAndFallsBackToDarkWhenUnknown() {
        assertTrue(resolveDesktopDarkTheme(setting = null, systemInDarkTheme = true, systemTheme = SystemTheme.DARK))
        assertFalse(resolveDesktopDarkTheme(setting = null, systemInDarkTheme = false, systemTheme = SystemTheme.DARK))
        assertTrue(resolveDesktopDarkTheme(setting = null, systemInDarkTheme = true, systemTheme = SystemTheme.LIGHT))
        assertFalse(resolveDesktopDarkTheme(setting = null, systemInDarkTheme = false, systemTheme = SystemTheme.LIGHT))
        assertTrue(resolveDesktopDarkTheme(setting = null, systemInDarkTheme = true, systemTheme = SystemTheme.UNKNOWN))
        assertTrue(resolveDesktopDarkTheme(setting = null, systemInDarkTheme = false, systemTheme = SystemTheme.UNKNOWN))
    }

    @Test
    fun lockedScreenFillsOpaqueBackgroundInDarkAndLightTheme() {
        assertAppRootBackground(
            loading = false,
            ready = false,
            lockStatus = PassphraseLock.Status.LOCKED,
            darkTheme = true,
        )
        assertAppRootBackground(
            loading = false,
            ready = false,
            lockStatus = PassphraseLock.Status.LOCKED,
            darkTheme = false,
        )
    }

    @Test
    fun passphraseSetupScreenFillsOpaqueBackgroundInDarkAndLightTheme() {
        assertAppRootBackground(
            loading = false,
            ready = false,
            lockStatus = PassphraseLock.Status.DISABLED,
            darkTheme = true,
        )
        assertAppRootBackground(
            loading = false,
            ready = false,
            lockStatus = PassphraseLock.Status.DISABLED,
            darkTheme = false,
        )
    }

    @Test
    fun loadingScreenFillsOpaqueBackgroundInDarkAndLightTheme() {
        assertAppRootBackground(
            loading = true,
            ready = false,
            lockStatus = PassphraseLock.Status.UNLOCKED,
            darkTheme = true,
        )
        assertAppRootBackground(
            loading = true,
            ready = false,
            lockStatus = PassphraseLock.Status.UNLOCKED,
            darkTheme = false,
        )
    }

    @Test
    fun waitingForAccountLoadFillsOpaqueBackgroundInDarkAndLightTheme() {
        assertAppRootBackground(
            loading = false,
            ready = false,
            lockStatus = PassphraseLock.Status.UNLOCKED,
            darkTheme = true,
        )
        assertAppRootBackground(
            loading = false,
            ready = false,
            lockStatus = PassphraseLock.Status.UNLOCKED,
            darkTheme = false,
        )
    }

    private fun assertAppRootBackground(
        loading: Boolean,
        ready: Boolean,
        lockStatus: PassphraseLock.Status,
        darkTheme: Boolean,
    ) {
        val width = 800
        val height = 600
        Session.loading.value = loading
        Session.ready.value = ready
        Session.addingAccount.value = false
        Session.account.value = null
        PassphraseLock.state.value = lockStatus
        SettingsStore.update { it.copy(darkTheme = darkTheme) }

        val expectedArgb = (if (darkTheme) DarkColorPalette else LightColorPalette).background.toArgb()
        val scene = ImageComposeScene(width = width, height = height, density = Density(1f)) {
            NostrSignerTheme {
                App()
            }
        }
        try {
            scene.render(0L)
            scene.render(16_000_000L).use { image ->
                Bitmap.makeFromImage(image).use { bitmap ->
                    val corners = listOf(4 to 4, width - 5 to 4, 4 to height - 5, width - 5 to height - 5)
                    for ((x, y) in corners) {
                        val argb = bitmap.getColor(x, y)
                        assertEquals("corner ($x,$y) must be opaque", 0xFF, argb ushr 24)
                        assertEquals("corner ($x,$y) background color mismatch", expectedArgb, argb)
                    }
                    val renderedContent = (width / 2 - 40..width / 2 + 40 step 2).any { x ->
                        (height / 2 - 40..height / 2 + 40 step 2).any { y ->
                            bitmap.getColor(x, y) != expectedArgb
                        }
                    }
                    assertTrue("center content should render over the root background", renderedContent)
                }
            }
        } finally {
            scene.close()
        }
    }
}
