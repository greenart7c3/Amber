package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.desktop.core.AutoStart
import com.greenart7c3.nostrsigner.desktop.core.resolveStartOnBootAfterApply
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoStartTest {
    @Test
    fun unitIsHardenedButJvmCompatible() {
        val unit = AutoStart.unitContent("/opt/Amber/bin/Amber")
        assertTrue(unit.startsWith("[Unit]"))
        assertTrue(unit.contains("ExecStart=/opt/Amber/bin/Amber"))
        assertTrue(unit.contains("PartOf=graphical-session.target"))
        assertTrue(unit.contains("WantedBy=graphical-session.target"))
        assertTrue(unit.contains("Restart=on-failure"))
        assertTrue(unit.contains("NoNewPrivileges=yes"))
        assertTrue(unit.contains("ProtectSystem=strict"))
        assertTrue(unit.contains("ProtectHome=read-only"))
        assertTrue(unit.contains("SystemCallFilter=@system-service"))
        assertTrue(unit.contains("LimitCORE=0"))
        assertTrue(unit.contains("ReadWritePaths=-%h/.local/share/amber -%h/.local/share/applications -%h/.local/share/nostr %t"))
        assertTrue(unit.contains("BindPaths=-/tmp/.X11-unix"))
        assertFalse(
            "the JVM's JIT needs writable executable memory, so MemoryDenyWriteExecute would kill the service instantly",
            unit.contains("MemoryDenyWriteExecute=yes"),
        )
    }

    @Test
    fun appImageUnitExtractsIntoItsCacheAndKeepsTheSandbox() {
        val unit = AutoStart.unitContent("/home/u/Apps/Amber.AppImage", "/home/u/.cache/amber/appimage")
        assertTrue(unit.contains("ExecStart=/home/u/Apps/Amber.AppImage"))
        assertTrue(unit.contains("Environment=APPIMAGE_EXTRACT_AND_RUN=1 NO_CLEANUP=1 TMPDIR=/home/u/.cache/amber/appimage\n"))
        assertTrue(unit.contains("ReadWritePaths=/home/u/.cache/amber/appimage\n"))
        val plain = AutoStart.unitContent("/home/u/Apps/Amber.AppImage")
        plain.lines().filter { it.isNotBlank() }.forEach { assertTrue("hardening relaxed for the AppImage, missing: $it", unit.lines().contains(it)) }
    }

    @Test
    fun plainUnitHasNoAppImageSettings() {
        assertFalse(AutoStart.unitContent("/opt/Amber/bin/Amber").contains("APPIMAGE_EXTRACT_AND_RUN"))
    }

    @Test
    fun unitQuotesExecStartWithSpaces() {
        val unit = AutoStart.unitContent("/opt/My Apps/Amber/bin/Amber")
        assertTrue(unit.contains("ExecStart=\"/opt/My Apps/Amber/bin/Amber\""))
    }

    @Test
    fun unitEscapesSystemdSpecialsInQuotedPaths() {
        val unit = AutoStart.unitContent($$"/opt/My \"Apps\"/Am\\ber$1/bin/Amber")
        assertTrue(unit.contains($$"ExecStart=\"/opt/My \\\"Apps\\\"/Am\\\\ber\\$1/bin/Amber\""))
    }

    @Test
    fun `unit escapes the percent specifier in unquoted paths too`() {
        val percent = AutoStart.unitContent("/opt/Amber%h/bin/Amber")
        assertTrue(percent.contains("ExecStart=/opt/Amber%%h/bin/Amber"))
    }

    @Test
    fun pathsWithControlCharactersAreRejected() {
        assertFalse(AutoStart.isUnitSafe("/opt/Amber/bin/Amber\nevil"))
        assertFalse(AutoStart.isUnitSafe("/opt/Amber/bin/Amber", "/cache/\u0000"))
        assertTrue(AutoStart.isUnitSafe("/opt/Amber/bin/Amber", "/home/u/.cache/amber/appimage"))
    }

    @Test
    fun windowsRunCommandQuotesPath() {
        assertEquals(
            "Windows parses the Run value as a command line, so an unquoted path with a space launches its first word",
            "\"C:\\Program Files\\Amber\\Amber.exe\"",
            AutoStart.windowsRunCommand("C:\\Program Files\\Amber\\Amber.exe"),
        )
    }

    @Test
    fun launchAgentRunsBundleLauncherAtLogin() {
        val plist = AutoStart.launchAgentContent("/Applications/Amber.app/Contents/MacOS/Amber")
        assertTrue(plist.startsWith("<?xml"))
        assertTrue(plist.contains("<string>com.greenart7c3.nostrsigner</string>"))
        assertTrue(plist.contains("<string>/Applications/Amber.app/Contents/MacOS/Amber</string>"))
        assertTrue(plist.contains("<key>RunAtLoad</key>\n    <true/>"))
        assertTrue(plist.contains("<string>Aqua</string>"))
        assertFalse("quitting Amber must stick, launchd must not relaunch it", plist.contains("KeepAlive"))
    }

    @Test
    fun launchAgentEscapesXmlInPath() {
        val plist = AutoStart.launchAgentContent("/Users/a&b/Apps/<Amber>.app/Contents/MacOS/Amber")
        assertTrue(plist.contains("<string>/Users/a&amp;b/Apps/&lt;Amber&gt;.app/Contents/MacOS/Amber</string>"))
    }

    @Test
    fun nixProfileSymlinkIsPreservedInsteadOfCanonicalizingToStorePath() {
        assertEquals(
            "/run/current-system/sw/bin/amber-desktop",
            AutoStart.resolveLinuxExecutable(
                exePath = "/run/current-system/sw/bin/amber-desktop",
                canonicalPath = "/nix/store/abc123-amber-desktop-7.0.1/bin/amber-desktop",
            ),
        )
        assertEquals(
            "/home/u/.nix-profile/bin/amber-desktop",
            AutoStart.resolveLinuxExecutable(
                exePath = "/home/u/.nix-profile/bin/amber-desktop",
                canonicalPath = "/nix/store/abc123-amber-desktop-7.0.1/bin/amber-desktop",
            ),
        )
    }

    @Test
    fun ephemeralNixStoreExecutableAndPlainJavaAreNotAutoStartSupported() {
        assertEquals(
            null,
            AutoStart.resolveLinuxExecutable(
                exePath = "/nix/store/abc123-amber-desktop-7.0.1/bin/amber-desktop",
                canonicalPath = "/nix/store/abc123-amber-desktop-7.0.1/bin/amber-desktop",
            ),
        )
        assertEquals(
            null,
            AutoStart.resolveLinuxExecutable(
                exePath = "/nix/store/a/../abc123-amber-desktop-7.0.1/bin/amber-desktop",
                canonicalPath = "/nix/store/abc123-amber-desktop-7.0.1/bin/amber-desktop",
            ),
        )
        assertEquals(
            null,
            AutoStart.resolveLinuxExecutable(
                exePath = "/usr/lib/jvm/java-21/bin/java",
                canonicalPath = "/usr/lib/jvm/java-21/bin/java",
            ),
        )
    }

    @Test
    fun standardLinuxExecutableStillCanonicalizes() {
        assertEquals(
            "/opt/amber/bin/Amber",
            AutoStart.resolveLinuxExecutable(
                exePath = "/usr/local/bin/Amber",
                canonicalPath = "/opt/amber/bin/Amber",
            ),
        )
    }

    @Test
    fun flatpakSupportsAutostartRegardlessOfExecutablePath() {
        assertTrue(AutoStart.isLinuxSupported(flatpak = true, currentExe = null))
        assertTrue(AutoStart.isLinuxSupported(flatpak = true, currentExe = "/usr/bin/java"))
        assertFalse(AutoStart.isLinuxSupported(flatpak = false, currentExe = "/usr/bin/java"))
        assertTrue(AutoStart.isLinuxSupported(flatpak = false, currentExe = "/opt/Amber/bin/Amber"))
    }

    @Test
    fun resolveStartOnBootRevertsOnlyWhenRejectedAndNotSuperseded() {
        assertTrue(resolveStartOnBootAfterApply(current = true, requested = true, applied = true))
        assertFalse(resolveStartOnBootAfterApply(current = false, requested = false, applied = true))
        assertFalse(resolveStartOnBootAfterApply(current = true, requested = true, applied = false))
        assertTrue(resolveStartOnBootAfterApply(current = false, requested = false, applied = false))
        assertFalse(resolveStartOnBootAfterApply(current = false, requested = true, applied = false))
        assertTrue(resolveStartOnBootAfterApply(current = true, requested = false, applied = false))
    }

    @Test
    fun applyToggleAsyncSerializesRapidTogglesInFifoOrder() {
        val observed = Collections.synchronizedList(mutableListOf<Boolean>())
        val outcomes = Collections.synchronizedList(mutableListOf<Boolean>())
        val firstStarted = CountDownLatch(1)
        val allowFirstFinish = CountDownLatch(1)
        val allDone = CountDownLatch(3)

        AutoStart.applyToggleAsync(
            enabled = true,
            apply = { value ->
                observed.add(value)
                firstStarted.countDown()
                allowFirstFinish.await(5, TimeUnit.SECONDS)
                false
            },
            onOutcome = {
                outcomes.add(it)
                allDone.countDown()
            },
        )
        assertTrue(firstStarted.await(5, TimeUnit.SECONDS))

        AutoStart.applyToggleAsync(
            enabled = false,
            apply = { value ->
                observed.add(value)
                true
            },
            onOutcome = {
                outcomes.add(it)
                allDone.countDown()
            },
        )
        AutoStart.applyToggleAsync(
            enabled = true,
            apply = { value ->
                observed.add(value)
                true
            },
            onOutcome = {
                outcomes.add(it)
                allDone.countDown()
            },
        )

        allowFirstFinish.countDown()
        assertTrue(allDone.await(5, TimeUnit.SECONDS))
        assertEquals(listOf(true, false, true), observed)
        assertEquals(listOf(false, true, true), outcomes)
    }
}
