package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.asJsonArrayOrNull
import com.greenart7c3.nostrsigner.common.asJsonObjectOrNull
import com.greenart7c3.nostrsigner.common.stringValueOrNull
import com.greenart7c3.nostrsigner.desktop.core.AccountManager
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.AppImageBackend
import com.greenart7c3.nostrsigner.desktop.core.AppImageIntegration
import com.greenart7c3.nostrsigner.desktop.core.AppRecord
import com.greenart7c3.nostrsigner.desktop.core.AppWithPermissions
import com.greenart7c3.nostrsigner.desktop.core.AutoStart
import com.greenart7c3.nostrsigner.desktop.core.AutoStartBackend
import com.greenart7c3.nostrsigner.desktop.core.RelayChecker
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import com.greenart7c3.nostrsigner.desktop.core.UriLaunch
import com.greenart7c3.nostrsigner.desktop.core.UriLaunchBackend
import com.greenart7c3.nostrsigner.desktop.core.normalizePosixPath
import com.greenart7c3.nostrsigner.desktop.core.resetUriLaunchForTest
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class DesktopPlatformIntegrationCoverageTest {
    @get:Rule
    val cleanup = DesktopSingletonCleanupRule()

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("amber-platform-test").toFile()
        resetUriLaunchForTest()
        AutoStart.resetForTest()
        RelayChecker.resetForTest()
        AppImageIntegration.resetForTest()
    }

    @After
    fun tearDown() {
        resetUriLaunchForTest()
        AutoStart.resetForTest()
        RelayChecker.resetForTest()
        AppImageIntegration.resetForTest()
        tempDir.deleteRecursively()
    }

    @Test
    fun uriLaunchCoversSingleInstanceForwardedFileAndMacHandler() {
        val dataDir = File(tempDir, "data").apply { mkdirs() }
        var macCallback: ((String) -> Unit)? = null

        UriLaunch.backend = UriLaunchBackend(
            isLinux = false,
            isMac = true,
            isDebug = false,
            dataDir = { dataDir },
            registerMacUriHandler = { macCallback = it },
        )
        assertTrue(UriLaunch.tryAcquireSingleInstance())
        UriLaunch.installMacOpenUriHandler()
        macCallback?.invoke("https://ignored.example")
        assertNull(UriLaunch.pending.value)
        macCallback?.invoke("nostrconnect://abcdef?relay=wss://r.example")
        assertEquals("nostrconnect://abcdef?relay=wss://r.example", UriLaunch.pending.value)

        UriLaunch.backend = UriLaunchBackend(
            isLinux = false,
            isMac = true,
            registerMacUriHandler = { throw IllegalStateException("no desktop") },
        )
        UriLaunch.installMacOpenUriHandler()

        UriLaunch.runtimeDirOverride = dataDir.absolutePath
        assertNull(UriLaunch.readForwardedUri())
        val forwardFile = File(dataDir, "amber-nostrconnect.forward")
        forwardFile.writeText("not-a-nostrconnect-uri")
        assertNull(UriLaunch.readForwardedUri())
        assertFalse(forwardFile.exists())
        forwardFile.writeText("nostrconnect://123456\n")
        assertEquals("nostrconnect://123456", UriLaunch.readForwardedUri())
        assertFalse(forwardFile.exists())
    }

    @Test
    fun uriLaunchCoversDevWrapperAndLinuxSchemeRegistration() {
        val dataDir = File(tempDir, "data").apply { mkdirs() }
        val homeDir = File(tempDir, "home").apply { mkdirs() }
        val projectDir = File(tempDir, "proj").apply { mkdirs() }
        File(projectDir, "gradlew").writeText("#!/bin/sh\n")
        val xdgData = File(tempDir, "xdg-data")
        val commands = mutableListOf<List<String>>()

        UriLaunch.backend = UriLaunchBackend(
            isLinux = true,
            isMac = false,
            isDebug = false,
            dataDir = { dataDir },
            env = { name -> if (name == "XDG_DATA_HOME") xdgData.absolutePath else null },
            userHome = { homeDir.absolutePath },
            userDir = { projectDir.absolutePath },
            procCmdline = { "/usr/bin/java" },
            runCommand = {
                commands += it
                0
            },
        )
        val devWrapper = UriLaunch.handlerExecutable()
        assertNotNull(devWrapper)
        assertTrue(File(devWrapper!!).readText().contains("amber-nostrconnect.forward"))
        UriLaunch.registerSchemeHandler()
        assertTrue(File(xdgData, "applications/amber-nostrconnect.desktop").isFile)
        assertTrue(commands.any { it.firstOrNull() == "xdg-mime" })
        assertTrue(commands.any { it.firstOrNull() == "update-desktop-database" })

        UriLaunch.backend = UriLaunchBackend(
            isLinux = true,
            isMac = false,
            isDebug = false,
            dataDir = { dataDir },
            env = { name -> if (name == "APPIMAGE") "/opt/Amber.AppImage" else null },
            userHome = { homeDir.absolutePath },
            runCommand = { throw IllegalStateException("xdg-mime failed") },
        )
        assertEquals("/opt/Amber.AppImage", UriLaunch.handlerExecutable())
        UriLaunch.registerSchemeHandler()
    }

    @Test
    fun uriLaunchIpcForwardsUrisRateLimitsAndShowsWindow(): Unit = runBlocking {
        assumeTrue(AutoStart.isLinux)
        val sockDir = Files.createTempDirectory("amber-ipc").toFile()
        val now = AtomicLong(10_000L)
        try {
            UriLaunch.backend = UriLaunchBackend(
                isLinux = true,
                isMac = false,
                clock = { now.get() },
                minForwardIntervalMs = 500L,
            )
            UriLaunch.runtimeDirOverride = sockDir.absolutePath
            UriLaunch.startIpcServer()

            val showJob = launch(start = CoroutineStart.UNDISPATCHED) { UriLaunch.showRequests.first() }
            var sentShow = false
            repeat(20) {
                if (!sentShow && UriLaunch.askRunningInstanceToShow()) sentShow = true
                if (!sentShow) delay(10)
            }
            assertTrue(sentShow)
            withTimeout(2_000) { showJob.join() }

            assertTrue(UriLaunch.forwardToRunningInstance("nostrconnect://first"))
            withTimeout(2_000) { UriLaunch.pending.first { it == "nostrconnect://first" } }

            assertTrue(UriLaunch.forwardToRunningInstance("nostrconnect://ignored-while-pending"))
            delay(30)
            assertEquals("nostrconnect://first", UriLaunch.pending.value)

            UriLaunch.pending.value = null
            now.addAndGet(100L)
            assertTrue(UriLaunch.forwardToRunningInstance("nostrconnect://too-soon"))
            delay(30)
            assertNull(UriLaunch.pending.value)

            now.addAndGet(1_000L)
            assertTrue(UriLaunch.forwardToRunningInstance("nostrconnect://second"))
            withTimeout(2_000) { UriLaunch.pending.first { it == "nostrconnect://second" } }
        } finally {
            resetUriLaunchForTest()
            sockDir.deleteRecursively()
        }
    }

    @Test
    fun autoStartCoversLinuxSystemdAndAppImageCache() {
        val homeDir = File(tempDir, "home").apply { mkdirs() }
        val cacheDir = File(tempDir, "cache").apply { mkdirs() }
        val appImageCache = File(cacheDir, "amber/appimage").apply { mkdirs() }
        val staleExtracted = File(appImageCache, "appimage_extracted_old").apply { mkdirs() }
        val currentExtracted = File(appImageCache, "appimage_extracted_cur").apply { mkdirs() }
        val socketDir = File(tempDir, "nostr-sock-dir")
        val systemctlCalls = mutableListOf<List<String>>()
        val fakeExe = File(tempDir, "Amber.AppImage").apply { writeText("bin") }

        AutoStart.backend = AutoStartBackend(
            isLinux = true,
            isWindows = false,
            isMac = false,
            env = { key ->
                when (key) {
                    "APPIMAGE" -> fakeExe.absolutePath
                    "XDG_CACHE_HOME" -> cacheDir.absolutePath
                    "APPDIR" -> currentExtracted.absolutePath
                    else -> null
                }
            },
            userHome = { homeDir.absolutePath },
            systemctl = { args ->
                systemctlCalls += args
                true
            },
            localSignerSocketDir = { socketDir },
        )
        assertTrue(AutoStart.isSupported())
        AutoStart.setEnabled(true)
        assertFalse(staleExtracted.exists())
        assertTrue(currentExtracted.exists())
        assertTrue(socketDir.isDirectory)
        val unitFile = File(homeDir, ".config/systemd/user/amber.service")
        assertTrue(unitFile.readText().contains("APPIMAGE_EXTRACT_AND_RUN=1"))
        assertTrue(systemctlCalls.contains(listOf("enable", "amber.service")))

        AutoStart.setEnabled(false)
        assertTrue(systemctlCalls.contains(listOf("disable", "amber.service")))

        AutoStart.backend = AutoStartBackend(
            isLinux = true,
            isWindows = false,
            isMac = false,
            env = { null },
            procCmdline = { "/opt/bad\npath/Amber" },
            userHome = { homeDir.absolutePath },
            systemctl = {
                systemctlCalls += it
                true
            },
        )
        val countBeforeUnsafe = systemctlCalls.size
        AutoStart.setEnabled(true)
        assertEquals(countBeforeUnsafe, systemctlCalls.size)
    }

    @Test
    fun autoStartCoversWindowsMacOtherAndPosixPathNormalization() {
        val homeDir = File(tempDir, "home").apply { mkdirs() }
        val fakeExe = File(tempDir, "Amber.exe").apply { writeText("bin") }
        val regValues = mutableMapOf<String, String>()

        AutoStart.backend = AutoStartBackend(
            isLinux = false,
            isWindows = true,
            isMac = false,
            jpackageAppPath = { fakeExe.absolutePath },
            registrySet = { _, name, value -> regValues[name] = value },
            registryExists = { _, name -> name in regValues },
            registryDelete = { _, name -> regValues.remove(name) },
        )
        assertTrue(AutoStart.isSupported())
        AutoStart.setEnabled(true)
        assertTrue(regValues.containsKey("Amber"))
        AutoStart.setEnabled(false)
        assertFalse(regValues.containsKey("Amber"))

        AutoStart.backend = AutoStartBackend(
            isLinux = false,
            isWindows = false,
            isMac = true,
            jpackageAppPath = { fakeExe.absolutePath },
            userHome = { homeDir.absolutePath },
        )
        assertTrue(AutoStart.isSupported())
        AutoStart.setEnabled(true)
        val plist = File(homeDir, "Library/LaunchAgents/com.greenart7c3.nostrsigner.plist")
        assertTrue(plist.isFile)
        AutoStart.setEnabled(false)
        assertFalse(plist.exists())

        AutoStart.backend = AutoStartBackend(isLinux = false, isWindows = false, isMac = false)
        assertFalse(AutoStart.isSupported())
        AutoStart.setEnabled(true)

        assertEquals("/a/c", normalizePosixPath("/a/b/../c/./"))
        assertEquals("a/c", normalizePosixPath("a/./b/../c"))
        assertEquals("/", normalizePosixPath("/../.."))
    }

    @Test
    fun appImageIntegrationSyncsCreatesIdempotentlyAndCleansDeletedAppImage() {
        val appsDir = File(tempDir, "apps").apply { mkdirs() }
        val dataDir = File(tempDir, "data").apply { mkdirs() }
        val appImage = File(tempDir, "Amber.AppImage").apply { writeText("img") }
        val dbUpdates = AtomicInteger()

        AppImageIntegration.backend = AppImageBackend(isLinux = { false }, appsDir = { appsDir }, dataDir = { dataDir })
        AppImageIntegration.sync()
        assertFalse(File(appsDir, AppImageIntegration.DESKTOP_FILE).exists())

        AppImageIntegration.backend = AppImageBackend(
            isLinux = { true },
            env = { if (it == "APPIMAGE") appImage.absolutePath else null },
            appsDir = { appsDir },
            dataDir = { dataDir },
            updateDesktopDatabase = { dbUpdates.incrementAndGet() },
        )
        AppImageIntegration.sync()
        val entry = File(appsDir, AppImageIntegration.DESKTOP_FILE)
        val icon = File(dataDir, "amber.png")
        assertTrue(entry.isFile)
        assertTrue(icon.isFile)
        assertEquals(appImage.absolutePath, AppImageIntegration.execTarget(entry.readText()))
        assertEquals(1, dbUpdates.get())

        AppImageIntegration.sync()
        assertEquals(1, dbUpdates.get())

        AppImageIntegration.backend = AppImageBackend(isLinux = { true }, env = { null }, appsDir = { appsDir }, dataDir = { dataDir })
        AppImageIntegration.sync()
        assertTrue(entry.isFile)

        assertTrue(appImage.delete())
        AppImageIntegration.sync()
        assertFalse(entry.exists())
        assertFalse(icon.exists())
        assertNull(AppImageIntegration.execTarget("[Desktop Entry]\nName=Amber\n"))
    }

    private fun configureFastRelayChecker() {
        RelayChecker.connectTimeout = 60.milliseconds
        RelayChecker.connectPollDelay = 10.milliseconds
        RelayChecker.publishRetryDelay = 10.milliseconds
        RelayChecker.publishTimeoutSeconds = 1L
        RelayChecker.filterPollDelay = 10.milliseconds
        RelayChecker.filterPollAttempts = 3
    }

    @Test
    fun relayCheckerCoversTrustedAndFailureOutcomes(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val defaultRelay = RelayUrlNormalizer.normalize("wss://default-trusted.example/")
            SettingsStore.update { it.copy(defaultRelays = listOf(defaultRelay.url)) }
            assertEquals(RelayChecker.Outcome.OK, RelayChecker.check(defaultRelay))

            val acc = AccountManager.addAccount(KeyPair(), name = "Checker")
            val appRelay = RelayUrlNormalizer.normalize("wss://app-trusted.example/")
            AmberDesktop.store(acc.npub).upsert(
                AppWithPermissions(AppRecord(key = "checker-app", relays = listOf(appRelay.url), pubKey = acc.hexKey)),
            )
            assertEquals(RelayChecker.Outcome.OK, RelayChecker.check(appRelay))

            val probeRelay = RelayUrlNormalizer.normalize("wss://probe-new.example/")
            configureFastRelayChecker()

            RelayChecker.clientFactory = { fakeNostrClient(scope, failConnect = true) }
            assertEquals(RelayChecker.Outcome.CANNOT_CONNECT, RelayChecker.check(probeRelay))

            RelayChecker.clientFactory = {
                fakeNostrClient(scope) { sock, raw ->
                    val arr = AmberJson.parse(raw).asJsonArrayOrNull() ?: return@fakeNostrClient
                    if (arr.firstOrNull()?.stringValueOrNull() == "EVENT") {
                        val id = arr[1].asJsonObjectOrNull()?.get("id")?.stringValueOrNull().orEmpty()
                        sock.emitMessage("""["OK","$id",false,"blocked"]""")
                    }
                }
            }
            assertEquals(RelayChecker.Outcome.FILTER_FAILED, RelayChecker.check(probeRelay))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun relayCheckerCoversFilterEchoSuccessAndSilentFailure(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val probeRelay = RelayUrlNormalizer.normalize("wss://probe-echo.example/")
            configureFastRelayChecker()

            RelayChecker.clientFactory = {
                fakeNostrClient(scope) { sock, raw ->
                    val arr = AmberJson.parse(raw).asJsonArrayOrNull() ?: return@fakeNostrClient
                    if (arr.firstOrNull()?.stringValueOrNull() == "EVENT") {
                        val id = arr[1].asJsonObjectOrNull()?.get("id")?.stringValueOrNull().orEmpty()
                        sock.emitMessage("""["OK","$id",true,""]""")
                    }
                }
            }
            assertEquals(RelayChecker.Outcome.FILTER_FAILED, RelayChecker.check(probeRelay))

            val activeSubId = CopyOnWriteArrayList<String>()
            RelayChecker.clientFactory = {
                fakeNostrClient(scope) { sock, raw ->
                    val arr = AmberJson.parse(raw).asJsonArrayOrNull() ?: return@fakeNostrClient
                    when (arr.firstOrNull()?.stringValueOrNull()) {
                        "REQ" -> activeSubId += arr[1].stringValueOrNull().orEmpty()
                        "EVENT" -> {
                            val ev = arr[1]
                            val id = ev.asJsonObjectOrNull()?.get("id")?.stringValueOrNull().orEmpty()
                            sock.emitMessage("""["OK","$id",true,""]""")
                            val sub = activeSubId.lastOrNull() ?: return@fakeNostrClient
                            sock.emitMessage("""["EVENT","$sub",$ev]""")
                        }
                    }
                }
            }
            assertEquals(RelayChecker.Outcome.OK, RelayChecker.check(probeRelay))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun nativeTrayShimBuildsSymlinksAndSkipsWhenExistingOrMissing() {
        val existingDir = File(tempDir, "existing").apply { mkdirs() }
        File(existingDir, "libappindicator3.so.1").writeText("so")
        val shim1 = File(tempDir, "shim1")
        assertNull(NativeTray.buildAppIndicatorShim(listOf(existingDir.absolutePath), shim1))

        val emptyDir = File(tempDir, "empty").apply { mkdirs() }
        assertNull(NativeTray.buildAppIndicatorShim(listOf(emptyDir.absolutePath), shim1))

        val ayatanaDir = File(tempDir, "ayatana").apply { mkdirs() }
        File(ayatanaDir, "libayatana-appindicator3.so.1").writeText("ayatana")
        val shim2 = File(tempDir, "shim2")
        val created = NativeTray.buildAppIndicatorShim(listOf(ayatanaDir.absolutePath), shim2)
        assertEquals(shim2.absolutePath, created)
        assertTrue(Files.isSymbolicLink(File(shim2, "libappindicator3.so.1").toPath()))
        assertTrue(Files.isSymbolicLink(File(shim2, "libappindicator-gtk3-1.so").toPath()))

        val newShim = NativeTray.newShimDir()
        assertTrue(newShim.isDirectory)
        newShim.deleteRecursively()
    }
}
