package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.desktop.core.DesktopSettings
import com.greenart7c3.nostrsigner.desktop.core.InitialWindowMode
import com.greenart7c3.nostrsigner.desktop.core.StartupWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupWindowTest {
    @Test
    fun startMinimizedDefaultsToFalse() {
        assertFalse(DesktopSettings().startMinimized)
    }

    @Test
    fun detectsMinimizedCliFlag() {
        assertTrue(StartupWindow.hasMinimizedArg(arrayOf("--minimized")))
        assertTrue(StartupWindow.hasMinimizedArg(arrayOf("--other", "--minimized", "nostrconnect://abc")))
        assertFalse(StartupWindow.hasMinimizedArg(emptyArray()))
        assertFalse(StartupWindow.hasMinimizedArg(arrayOf("--minimize", "-m", "nostrconnect://abc")))
    }

    @Test
    fun showsWindowWhenStartMinimizedIsOff() {
        assertEquals(
            InitialWindowMode.SHOWN,
            StartupWindow.resolveInitialMode(
                startMinimized = false,
                hasLaunchUri = false,
                needsPassphraseSetup = false,
                canHideToTray = true,
            ),
        )
        assertEquals(
            InitialWindowMode.SHOWN,
            StartupWindow.resolveInitialMode(
                startMinimized = false,
                hasLaunchUri = false,
                needsPassphraseSetup = false,
                canHideToTray = false,
            ),
        )
    }

    @Test
    fun hidesToTrayWhenStartMinimizedAndTrayIsAvailable() {
        assertEquals(
            InitialWindowMode.HIDDEN_TO_TRAY,
            StartupWindow.resolveInitialMode(
                startMinimized = true,
                hasLaunchUri = false,
                needsPassphraseSetup = false,
                canHideToTray = true,
            ),
        )
    }

    @Test
    fun fallsBackToMinimizedWhenTrayIsUnavailable() {
        assertEquals(
            InitialWindowMode.MINIMIZED,
            StartupWindow.resolveInitialMode(
                startMinimized = true,
                hasLaunchUri = false,
                needsPassphraseSetup = false,
                canHideToTray = false,
            ),
        )
    }

    @Test
    fun launchUriOverridesStartMinimized() {
        assertEquals(
            InitialWindowMode.SHOWN,
            StartupWindow.resolveInitialMode(
                startMinimized = true,
                hasLaunchUri = true,
                needsPassphraseSetup = false,
                canHideToTray = true,
            ),
        )
    }

    @Test
    fun mandatoryPassphraseSetupOverridesStartMinimized() {
        assertEquals(
            InitialWindowMode.SHOWN,
            StartupWindow.resolveInitialMode(
                startMinimized = true,
                hasLaunchUri = false,
                needsPassphraseSetup = true,
                canHideToTray = true,
            ),
        )
    }

    @Test
    fun secondaryLaunchAsksRunningInstanceToShowOnlyWithoutUriOrMinimizedFlag() {
        assertTrue(StartupWindow.shouldAskRunningInstanceToShow(launchUri = null, minimizedArg = false))
        assertFalse(StartupWindow.shouldAskRunningInstanceToShow(launchUri = null, minimizedArg = true))
        assertFalse(StartupWindow.shouldAskRunningInstanceToShow(launchUri = "nostrconnect://abc", minimizedArg = false))
        assertFalse(StartupWindow.shouldAskRunningInstanceToShow(launchUri = "nostrconnect://abc", minimizedArg = true))
    }
}
