package com.greenart7c3.nostrsigner.desktop.core

import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class LinuxSystemThemeTest {
    private var bus: Process? = null
    private var busConfig: File? = null
    private var portalConnection: DBusConnection? = null
    private var spooferConnection: DBusConnection? = null
    private var testScope: CoroutineScope? = null
    private lateinit var originalFallbackDetector: () -> Boolean?

    private class FakePortalSettings(
        private val conn: DBusConnection,
    ) : FreedesktopPortalSettings {
        val colorScheme = AtomicInteger(0)
        val failReadOne = AtomicBoolean(false)

        override fun readOne(namespace: String, key: String): Variant<*> {
            if (failReadOne.get()) {
                throw DBusExecutionException("Method ReadOne is not implemented")
            }
            return Variant(UInt32(colorScheme.get().toLong()))
        }

        override fun read(namespace: String, key: String): Variant<*> = Variant(Variant(UInt32(colorScheme.get().toLong())))

        override fun getObjectPath(): String = PORTAL_PATH

        fun emitColorScheme(value: Int) {
            colorScheme.set(value)
            conn.sendMessage(
                FreedesktopPortalSettings.SettingChanged(
                    PORTAL_PATH,
                    "org.freedesktop.appearance",
                    "color-scheme",
                    Variant(UInt32(value.toLong())),
                ),
            )
        }

        fun export() {
            conn.requestBusName(PORTAL_BUS)
            conn.exportObject(PORTAL_PATH, this)
        }

        companion object {
            const val PORTAL_BUS = "org.freedesktop.portal.Desktop"
            const val PORTAL_PATH = "/org/freedesktop/portal/desktop"
        }
    }

    @Before
    fun saveDefaults() {
        originalFallbackDetector = LinuxSystemTheme.fallbackDetector
    }

    @After
    fun tearDown() {
        LinuxSystemTheme.stop()
        LinuxSystemTheme.busAddress = null
        LinuxSystemTheme.fallbackDetector = originalFallbackDetector
        testScope?.cancel()
        testScope = null
        runCatching { spooferConnection?.close() }
        spooferConnection = null
        runCatching { portalConnection?.close() }
        portalConnection = null
        bus?.destroy()
        bus = null
        busConfig?.delete()
        busConfig = null
    }

    @Test
    fun unwrapPortalColorSchemeHandlesV1NestedAndV2SingleVariants() {
        assertEquals(true, unwrapPortalColorScheme(Variant(UInt32(1L))))
        assertEquals(false, unwrapPortalColorScheme(Variant(UInt32(2L))))
        assertNull(unwrapPortalColorScheme(Variant(UInt32(0L))))

        assertEquals(true, unwrapPortalColorScheme(Variant(Variant(UInt32(1L)))))
        assertEquals(false, unwrapPortalColorScheme(Variant(Variant(UInt32(2L)))))
        assertNull(unwrapPortalColorScheme(Variant(Variant(UInt32(0L)))))
        assertNull(unwrapPortalColorScheme(Variant("dark")))
    }

    @Test
    fun parseGtkThemeNameDistinguishesDarkLightAndAmbiguous() {
        assertEquals(true, parseGtkThemeName("Adwaita:dark"))
        assertEquals(true, parseGtkThemeName("'Breeze-Dark'"))
        assertEquals(true, parseGtkThemeName("Tokyonight-Dark-B"))
        assertEquals(true, parseGtkThemeName("BreezeDark"))

        assertEquals(false, parseGtkThemeName("Adwaita:light"))
        assertEquals(false, parseGtkThemeName("Arc-Light"))
        assertEquals(false, parseGtkThemeName("BreezeLight"))

        assertNull(parseGtkThemeName("Adwaita"))
        assertNull(parseGtkThemeName("Arc-Darker"))
        assertNull(parseGtkThemeName(""))
        assertNull(parseGtkThemeName(null))
    }

    @Test
    fun parseKdeGlobalsUsesBackgroundLumaThenColorScheme() {
        val darkWindow = """
            [Colors:Window]
            BackgroundNormal=24,26,30
        """.trimIndent()
        assertEquals(true, parseKdeGlobals(darkWindow))

        val lightWindow = """
            [Colors:Window]
            BackgroundNormal=239,240,241
        """.trimIndent()
        assertEquals(false, parseKdeGlobals(lightWindow))

        val viewFallback = """
            [Colors:View]
            BackgroundNormal=30,30,30
        """.trimIndent()
        assertEquals(true, parseKdeGlobals(viewFallback))

        val schemeFallback = """
            [General]
            ColorScheme=BreezeDark
        """.trimIndent()
        assertEquals(true, parseKdeGlobals(schemeFallback))

        val lightSchemeFallback = """
            [General]
            ColorScheme=BreezeLight
        """.trimIndent()
        assertEquals(false, parseKdeGlobals(lightSchemeFallback))

        assertNull(parseKdeGlobals("[Colors:Window]\nBackgroundNormal=not-rgb"))
    }

    @Test
    fun parseGtkSettingsIniHandlesPreferDarkAndThemeName() {
        val preferDark = """
            [Settings]
            gtk-application-prefer-dark-theme=1
            gtk-theme-name=Adwaita
        """.trimIndent()
        assertEquals(true, parseGtkSettingsIni(preferDark))

        val darkThemeWithPreferFalse = """
            [Settings]
            gtk-application-prefer-dark-theme=0
            gtk-theme-name=Adwaita-dark
        """.trimIndent()
        assertEquals(true, parseGtkSettingsIni(darkThemeWithPreferFalse))

        val explicitLight = """
            [Settings]
            gtk-application-prefer-dark-theme=false
            gtk-theme-name=Adwaita
        """.trimIndent()
        assertEquals(false, parseGtkSettingsIni(explicitLight))

        assertNull(parseGtkSettingsIni("[Other]\ngtk-application-prefer-dark-theme=1"))
    }

    @Test
    fun parseXfceXsettingsXmlReadsThemeNameRegardlessOfAttributeOrder() {
        val darkXml = """
            <channel name="xsettings" version="1.0">
              <property name="Net" type="empty">
                <property name="ThemeName" type="string" value="Greybird-dark"/>
              </property>
            </channel>
        """.trimIndent()
        assertEquals(true, parseXfceXsettingsXml(darkXml))

        val lightXml = """<property value="Adwaita-light" type="string" name="ThemeName"/>"""
        assertEquals(false, parseXfceXsettingsXml(lightXml))

        val neutralXml = """<property name="ThemeName" type="string" value="Greybird"/>"""
        assertNull(parseXfceXsettingsXml(neutralXml))
    }

    @Test
    fun parseGsettingsColorSchemeParsesStandardValues() {
        assertEquals(true, parseGsettingsColorScheme("'prefer-dark'"))
        assertEquals(false, parseGsettingsColorScheme("'prefer-light'"))
        assertNull(parseGsettingsColorScheme("'default'"))
        assertNull(parseGsettingsColorScheme(null))
    }

    @Test
    fun detectFallbackDarkThemeRespectsGtkEnvKdeAndXfcePriority() {
        val configDir = createSampleThemeConfigDir()
        try {
            assertEquals(
                false,
                detectFallbackDarkTheme(
                    env = mapOf("GTK_THEME" to "Adwaita:light", "XDG_CURRENT_DESKTOP" to "KDE"),
                    configDir = configDir,
                    runGsettings = { _, _ -> "'prefer-dark'" },
                ),
            )
            assertEquals(
                true,
                detectFallbackDarkTheme(
                    env = mapOf("XDG_CURRENT_DESKTOP" to "KDE"),
                    configDir = configDir,
                    runGsettings = { _, _ -> "'prefer-light'" },
                ),
            )
            assertEquals(
                false,
                detectFallbackDarkTheme(
                    env = mapOf("XDG_CURRENT_DESKTOP" to "XFCE"),
                    configDir = configDir,
                    runGsettings = { _, _ -> "'prefer-dark'" },
                ),
            )
        } finally {
            configDir.deleteRecursively()
        }
    }

    @Test
    fun detectFallbackDarkThemeRespectsGnomeHyprlandAndCinnamonPriority() {
        val configDir = createSampleThemeConfigDir()
        val emptyDir = Files.createTempDirectory("amber-empty-config").toFile()
        try {
            assertEquals(
                true,
                detectFallbackDarkTheme(
                    env = mapOf("XDG_CURRENT_DESKTOP" to "Hyprland"),
                    configDir = configDir,
                    runGsettings = { _, key -> if (key == "color-scheme") "'prefer-dark'" else null },
                ),
            )
            assertEquals(
                false,
                detectFallbackDarkTheme(
                    env = mapOf("XDG_CURRENT_DESKTOP" to "GNOME"),
                    configDir = configDir,
                    runGsettings = { _, _ -> "'default'" },
                ),
            )
            val seenSchemas = mutableListOf<String>()
            assertEquals(
                true,
                detectFallbackDarkTheme(
                    env = mapOf("XDG_CURRENT_DESKTOP" to "X-Cinnamon"),
                    configDir = emptyDir,
                    runGsettings = { schema, key ->
                        seenSchemas.add("$schema:$key")
                        if (schema == "org.cinnamon.desktop.interface" && key == "gtk-theme") "'Mint-Y-Dark'" else "'default'"
                    },
                ),
            )
            assertTrue("org.cinnamon.desktop.interface:gtk-theme" in seenSchemas)
        } finally {
            configDir.deleteRecursively()
            emptyDir.deleteRecursively()
        }
    }

    @Test
    fun detectFallbackDarkThemeReturnsNullWhenNothingConfigured() {
        val emptyDir = Files.createTempDirectory("amber-empty-theme").toFile()
        try {
            assertNull(
                detectFallbackDarkTheme(
                    env = emptyMap(),
                    configDir = emptyDir,
                    runGsettings = { _, _ -> null },
                ),
            )
        } finally {
            emptyDir.deleteRecursively()
        }
    }

    @Test
    fun portalReadOneAndLiveSettingChangedWithSpoofRejection() {
        val address = startTestBus()
        val portal = startFakePortal(address).apply { colorScheme.set(1) }
        val spoofer = DBusConnectionBuilder.forAddress(address).withShared(false).build()
        spooferConnection = spoofer

        LinuxSystemTheme.busAddress = address
        LinuxSystemTheme.fallbackDetector = { false }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        testScope = scope

        LinuxSystemTheme.start(scope)
        LinuxSystemTheme.awaitInitialProbe(5_000L)
        assertEquals(true, LinuxSystemTheme.isDark.value)

        spoofer.sendMessage(
            FreedesktopPortalSettings.SettingChanged(
                FakePortalSettings.PORTAL_PATH,
                "org.freedesktop.appearance",
                "color-scheme",
                Variant(UInt32(2L)),
            ),
        )
        Thread.sleep(150L)
        assertEquals(true, LinuxSystemTheme.isDark.value)

        portal.emitColorScheme(2)
        awaitCondition { LinuxSystemTheme.isDark.value == false }
        assertEquals(false, LinuxSystemTheme.isDark.value)

        portal.emitColorScheme(1)
        awaitCondition { LinuxSystemTheme.isDark.value == true }
        assertEquals(true, LinuxSystemTheme.isDark.value)

        portal.emitColorScheme(0)
        awaitCondition { LinuxSystemTheme.isDark.value == false }
        assertEquals(false, LinuxSystemTheme.isDark.value)
    }

    @Test
    fun portalFallsBackToV1ReadWhenReadOneUnsupported() {
        val address = startTestBus()
        startFakePortal(address).apply {
            colorScheme.set(2)
            failReadOne.set(true)
        }

        LinuxSystemTheme.busAddress = address
        LinuxSystemTheme.fallbackDetector = { true }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        testScope = scope

        LinuxSystemTheme.start(scope)
        LinuxSystemTheme.awaitInitialProbe(5_000L)
        assertEquals(false, LinuxSystemTheme.isDark.value)
    }

    @Test
    fun portalReturningNoPreferenceStillSubscribesToLiveSettingChanged() {
        val address = startTestBus()
        val portal = startFakePortal(address).apply { colorScheme.set(0) }

        LinuxSystemTheme.busAddress = address
        LinuxSystemTheme.fallbackDetector = { false }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        testScope = scope

        LinuxSystemTheme.start(scope)
        LinuxSystemTheme.awaitInitialProbe(5_000L)
        assertFalse(LinuxSystemTheme.probePending.value)
        assertEquals(false, LinuxSystemTheme.isDark.value)

        portal.emitColorScheme(1)
        awaitCondition { LinuxSystemTheme.isDark.value == true }
        assertEquals(true, LinuxSystemTheme.isDark.value)
    }

    @Test
    fun missingDbusSocketFallsBackImmediatelyWithoutHanging() {
        val missingSocket = File(Files.createTempDirectory("amber-no-dbus").toFile().apply { deleteOnExit() }, "missing.sock")
        LinuxSystemTheme.busAddress = "unix:path=${missingSocket.absolutePath}"
        LinuxSystemTheme.fallbackDetector = { true }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        testScope = scope

        LinuxSystemTheme.start(scope)
        LinuxSystemTheme.awaitInitialProbe(2_000L)
        assertEquals(true, LinuxSystemTheme.isDark.value)

        LinuxSystemTheme.fallbackDetector = { false }
        LinuxSystemTheme.refreshNow()
        assertFalse(LinuxSystemTheme.isDark.value == true)
        assertEquals(false, LinuxSystemTheme.isDark.value)
    }

    private fun createSampleThemeConfigDir(): File = Files.createTempDirectory("amber-theme-config").toFile().also { dir ->
        File(dir, "kdeglobals").writeText("[Colors:Window]\nBackgroundNormal=20,20,20\n")
        File(dir, "gtk-3.0").mkdirs()
        File(dir, "gtk-3.0/settings.ini").writeText(
            "[Settings]\ngtk-application-prefer-dark-theme=0\ngtk-theme-name=Adwaita\n",
        )
        File(dir, "xfce4/xfconf/xfce-perchannel-xml").mkdirs()
        File(dir, "xfce4/xfconf/xfce-perchannel-xml/xsettings.xml").writeText(
            """<property name="ThemeName" type="string" value="Adwaita-light"/>""",
        )
    }

    private fun startTestBus(): String {
        assumeTrue(LinuxSystemTheme.isLinux())
        val config = Files.createTempFile("amber-portal-dbus", ".conf").toFile()
        config.writeText(
            """
            <!DOCTYPE busconfig PUBLIC "-//freedesktop//DTD D-Bus Bus Configuration 1.0//EN"
             "http://www.freedesktop.org/standards/dbus/1.0/busconfig.dtd">
            <busconfig>
              <type>session</type>
              <listen>unix:tmpdir=/tmp</listen>
              <policy context="default">
                <allow send_destination="*" eavesdrop="true"/>
                <allow eavesdrop="true"/>
                <allow own="*"/>
              </policy>
            </busconfig>
            """.trimIndent(),
        )
        busConfig = config
        val process = runCatching {
            ProcessBuilder("dbus-daemon", "--config-file=${config.absolutePath}", "--nofork", "--print-address").start()
        }.getOrNull()
        assumeTrue("dbus-daemon not installed", process != null)
        bus = process
        val address = process!!.inputStream.bufferedReader().readLine()
        assumeTrue("dbus-daemon did not start", !address.isNullOrBlank())
        return address
    }

    private fun startFakePortal(address: String): FakePortalSettings {
        val conn = DBusConnectionBuilder.forAddress(address).withShared(false).build()
        portalConnection = conn
        return FakePortalSettings(conn).also { it.export() }
    }

    private fun awaitCondition(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(25L)
        }
    }
}
