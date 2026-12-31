package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.desktop.core.TrayIcon
import dorkbox.systemTray.SystemTray
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeTrayTest {
    @Test
    fun `create does not throw whether or not a tray host exists`() {
        val tray = NativeTray.create(
            iconStream = { null },
            tooltip = "Amber",
            openLabel = "Open",
            lockLabel = "Lock",
            quitLabel = "Quit",
            onToggle = {},
            onLock = {},
            onQuit = {},
        )
        tray?.shutdown()
    }

    @Test
    fun `a gdbus GVariant true reply means a tray host is registered`() {
        assertTrue(NativeTray.parseSniHostReply("(<true>,)"))
        assertTrue(NativeTray.parseSniHostReply("(<TRUE>,)"))
    }

    @Test
    fun `a gdbus error or false reply is not mistaken for a tray host`() {
        assertFalse(NativeTray.parseSniHostReply("(<false>,)"))
        assertFalse(
            NativeTray.parseSniHostReply(
                "Error: GDBus.Error:... The name org.kde.StatusNotifierWatcher was not provided by any .service files",
            ),
        )
        assertFalse(NativeTray.parseSniHostReply(""))
    }

    @Test
    fun `awaitSniHost keeps probing until a bar that starts after Amber registers its host`() {
        val replies = ArrayDeque(listOf(false, false, true))
        assertTrue(NativeTray.awaitSniHost(attempts = 5, intervalMs = 0) { replies.removeFirst() })
        assertTrue("stops probing once a host is there", replies.isEmpty())
    }

    @Test
    fun `awaitSniHost gives up after the last attempt`() {
        var probes = 0
        assertFalse(NativeTray.awaitSniHost(attempts = 3, intervalMs = 0) { probes++ > 99 })
        assertEquals("gives up after the last attempt", 3, probes)
    }

    @Test
    fun `createBounded returns quickly without throwing instead of blocking forever`() {
        val start = System.nanoTime()
        val tray = NativeTray.createBounded(
            timeoutMs = 1_000,
            iconStream = { null },
            tooltip = "Amber",
            openLabel = "Open",
            lockLabel = "Lock",
            quitLabel = "Quit",
            onToggle = {},
            onLock = {},
            onQuit = {},
        )
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        tray?.shutdown()
        assertTrue("createBounded must return fast, took ${elapsedMs}ms", elapsedMs < 5_000)
    }

    @Test
    fun `every tray icon option ships a distinct valid square image resource`() {
        val payloads = TrayIcon.entries.map { icon ->
            val bytes = checkNotNull(NativeTray::class.java.getResourceAsStream(icon.resourcePath)) {
                "Missing tray icon resource ${icon.resourcePath}"
            }.use { it.readAllBytes() }
            val image = checkNotNull(ImageIO.read(bytes.inputStream())) {
                "Unreadable tray icon resource ${icon.resourcePath}"
            }
            assertTrue("Tray icon ${icon.resourcePath} must be square", image.width > 0 && image.width == image.height)
            bytes.contentHashCode()
        }
        assertEquals("Tray icon options should have distinct images", TrayIcon.entries.size, payloads.toSet().size)
    }

    @Test
    fun `stageIconFile writes distinct png paths by content hash and reuses identical content`() {
        val dir = Files.createTempDirectory("amber-tray-stage-test").toFile()
        try {
            val whiteBytes = checkNotNull(NativeTray::class.java.getResourceAsStream(TrayIcon.WHITE.resourcePath)).use { it.readAllBytes() }
            val blackBytes = checkNotNull(NativeTray::class.java.getResourceAsStream(TrayIcon.BLACK.resourcePath)).use { it.readAllBytes() }
            val firstWhite = NativeTray.stageIconFile(dir, whiteBytes)
            val secondWhite = NativeTray.stageIconFile(dir, whiteBytes)
            val blackFile = NativeTray.stageIconFile(dir, blackBytes)
            assertEquals(firstWhite.absolutePath, secondWhite.absolutePath)
            assertNotEquals(firstWhite.absolutePath, blackFile.absolutePath)
            assertTrue(firstWhite.name.endsWith(".png"))
            assertArrayEquals(whiteBytes, firstWhite.readBytes())
            assertArrayEquals(blackBytes, blackFile.readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `stageIconFile uses lowercase hex filename independent of default locale and restricts permissions`() {
        val dir = Files.createTempDirectory("amber-tray-stage-locale-test").toFile()
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            val bytes = checkNotNull(NativeTray::class.java.getResourceAsStream(TrayIcon.WHITE.resourcePath)).use { it.readAllBytes() }
            val staged = NativeTray.stageIconFile(dir, bytes)
            assertTrue(Regex("^[0-9a-f]{64}\\.png$").matches(staged.name))
            val posixSupported = staged.toPath().fileSystem.supportedFileAttributeViews().contains("posix")
            if (posixSupported) {
                val expectedPermissions = setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
                assertEquals(expectedPermissions, Files.getPosixFilePermissions(staged.toPath()))
            }
        } finally {
            Locale.setDefault(previousLocale)
            dir.deleteRecursively()
        }
    }

    @Test
    fun `stageIconFile handles concurrent writes across identical and cycling icons cleanly`() {
        val dir = Files.createTempDirectory("amber-tray-stage-concurrent-test").toFile()
        val executor = Executors.newFixedThreadPool(8)
        try {
            val payloads = TrayIcon.entries.associateWith { icon ->
                checkNotNull(NativeTray::class.java.getResourceAsStream(icon.resourcePath)).use { it.readAllBytes() }
            }
            val startGate = CountDownLatch(1)
            val tasks = (0 until 24).map { index ->
                val icon = TrayIcon.entries[index % TrayIcon.entries.size]
                val bytes = payloads.getValue(icon)
                Callable {
                    assertTrue(startGate.await(5, TimeUnit.SECONDS))
                    icon to NativeTray.stageIconFile(dir, bytes)
                }
            }
            val futures = tasks.map { executor.submit(it) }
            startGate.countDown()
            val resultsByIcon = futures.map { it.get(10, TimeUnit.SECONDS) }.groupBy({ it.first }, { it.second })
            for ((icon, files) in resultsByIcon) {
                val paths = files.map { it.absolutePath }.toSet()
                assertEquals(1, paths.size)
                assertArrayEquals(payloads.getValue(icon), files.first().readBytes())
            }
        } finally {
            executor.shutdownNow()
            dir.deleteRecursively()
        }
    }

    @Test
    fun `iconCacheDirFor allocates cache directory only for AppIndicator backend`() {
        val fakeDir = File("/tmp/amber-fake-cache")
        var creations = 0
        val appIndicatorDir = NativeTray.iconCacheDirFor(SystemTray.TrayType.AppIndicator) {
            creations++
            fakeDir
        }
        assertSame(fakeDir, appIndicatorDir)
        assertEquals(1, creations)

        val nonAppIndicatorTypes = SystemTray.TrayType.entries.filter { it != SystemTray.TrayType.AppIndicator }
        assertTrue(nonAppIndicatorTypes.isNotEmpty())
        for (trayType in nonAppIndicatorTypes) {
            val result = NativeTray.iconCacheDirFor(trayType) {
                creations++
                fakeDir
            }
            assertNull("Expected null cache dir for $trayType", result)
        }
        assertEquals(1, creations)
    }

    @Test
    fun `TrayIconUpdater records appliedIcon only on success and preserves prior icon on failure`() {
        var result: () -> Boolean = { false }
        val updater = TrayIconUpdater(applyImage = { result() })
        assertNull(updater.appliedIcon)

        assertFalse(updater.apply(TrayIcon.WHITE) { null })
        assertNull(updater.appliedIcon)

        result = { error("boom") }
        assertFalse(updater.apply(TrayIcon.BLACK) { null })
        assertNull(updater.appliedIcon)

        result = { true }
        assertTrue(updater.apply(TrayIcon.WHITE) { null })
        assertEquals(TrayIcon.WHITE, updater.appliedIcon)

        result = { false }
        assertFalse(updater.apply(TrayIcon.BLACK) { null })
        assertEquals(TrayIcon.WHITE, updater.appliedIcon)
    }

    @Test
    fun `TrayIconUpdater serializes concurrent icon updates and stops accepting updates after close`() {
        val active = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)
        val lastApplied = AtomicReference<TrayIcon?>(null)
        val updater = TrayIconUpdater(
            applyImage = { stream ->
                val now = active.incrementAndGet()
                maxConcurrent.accumulateAndGet(now, ::maxOf)
                try {
                    Thread.sleep(5)
                    val ordinal = stream()?.use { it.read() } ?: -1
                    lastApplied.set(TrayIcon.entries[ordinal])
                    true
                } finally {
                    active.decrementAndGet()
                }
            },
        )
        val executor = Executors.newFixedThreadPool(6)
        try {
            val gate = CountDownLatch(1)
            val futures = (0 until 18).map { index ->
                val icon = TrayIcon.entries[index % TrayIcon.entries.size]
                executor.submit(
                    Callable {
                        assertTrue(gate.await(5, TimeUnit.SECONDS))
                        updater.apply(icon) { byteArrayOf(icon.ordinal.toByte()).inputStream() }
                    },
                )
            }
            gate.countDown()
            assertTrue(futures.all { it.get(10, TimeUnit.SECONDS) })
            assertEquals(1, maxConcurrent.get())
            assertEquals(lastApplied.get(), updater.appliedIcon)
        } finally {
            executor.shutdownNow()
        }

        val events = mutableListOf<String>()
        updater.close(
            onShutdown = { events.add("shutdown") },
            onCleanup = { events.add("cleanup") },
        )
        assertEquals(listOf("shutdown", "cleanup"), events)
        assertFalse(updater.apply(TrayIcon.BLACK) { byteArrayOf(TrayIcon.BLACK.ordinal.toByte()).inputStream() })
        assertEquals(lastApplied.get(), updater.appliedIcon)
    }

    @Test
    fun `resolveTrayTempBaseDir uses shared runtime dir only when requested`() {
        val flatpakRuntime = File("/run/user/1000/app/com.greenart7c3.nostrsigner.desktop")
        assertEquals(flatpakRuntime, NativeTray.resolveTrayTempBaseDir(preferRuntimeDir = true, runtimeDir = flatpakRuntime))
        assertNull(NativeTray.resolveTrayTempBaseDir(preferRuntimeDir = false, runtimeDir = flatpakRuntime))
        assertNull(NativeTray.resolveTrayTempBaseDir(preferRuntimeDir = true, runtimeDir = null))
    }

    @Test
    fun `hasUsableGtkDisplay returns false when no display env is set or X11 open fails`() {
        assertFalse(hasUsableGtkDisplay(env = emptyMap(), canOpenX11 = { true }, waylandSocketExists = { true }))
        assertFalse(hasUsableGtkDisplay(env = mapOf("DISPLAY" to ":0"), canOpenX11 = { false }, waylandSocketExists = { false }))
        assertTrue(hasUsableGtkDisplay(env = mapOf("DISPLAY" to ":0"), canOpenX11 = { true }, waylandSocketExists = { false }))
    }

    @Test
    fun `hasUsableGtkDisplay falls back to X11 when Wayland socket is absent as in Flatpak`() {
        val flatpakEnv = mapOf(
            "WAYLAND_DISPLAY" to "wayland-0",
            "XDG_RUNTIME_DIR" to "/run/user/1000",
            "DISPLAY" to ":99",
        )
        assertFalse(hasUsableGtkDisplay(env = flatpakEnv, canOpenX11 = { false }, waylandSocketExists = { false }))
        assertTrue(hasUsableGtkDisplay(env = flatpakEnv, canOpenX11 = { true }, waylandSocketExists = { false }))
    }

    @Test
    fun `hasUsableGtkDisplay accepts existing Wayland sockets and respects GDK_BACKEND`() {
        val relativeSocket = File("/run/user/1000", "wayland-0")
        val relativeEnv = mapOf("WAYLAND_DISPLAY" to "wayland-0", "XDG_RUNTIME_DIR" to "/run/user/1000")
        assertTrue(hasUsableGtkDisplay(env = relativeEnv, canOpenX11 = { false }, waylandSocketExists = { it == relativeSocket }))

        val absoluteSocket = File("/tmp/custom-wayland-0").absoluteFile
        assertTrue(
            hasUsableGtkDisplay(
                env = mapOf("WAYLAND_DISPLAY" to absoluteSocket.path),
                canOpenX11 = { false },
                waylandSocketExists = { it == absoluteSocket },
            ),
        )
        assertTrue(
            hasUsableGtkDisplay(
                env = mapOf("WAYLAND_DISPLAY" to "/tmp/custom-wayland-0"),
                canOpenX11 = { false },
                waylandSocketExists = { it == File("/tmp/custom-wayland-0") },
            ),
        )

        val bothEnv = mapOf(
            "WAYLAND_DISPLAY" to "wayland-0",
            "XDG_RUNTIME_DIR" to "/run/user/1000",
            "DISPLAY" to ":0",
            "GDK_BACKEND" to "x11",
        )
        assertFalse(hasUsableGtkDisplay(env = bothEnv, canOpenX11 = { false }, waylandSocketExists = { true }))
        assertTrue(hasUsableGtkDisplay(env = bothEnv, canOpenX11 = { true }, waylandSocketExists = { false }))

        val waylandOnlyEnv = bothEnv + ("GDK_BACKEND" to "wayland")
        assertFalse(hasUsableGtkDisplay(env = waylandOnlyEnv, canOpenX11 = { true }, waylandSocketExists = { false }))
        assertTrue(hasUsableGtkDisplay(env = waylandOnlyEnv, canOpenX11 = { false }, waylandSocketExists = { true }))

        val wildcardEnv = bothEnv + ("GDK_BACKEND" to "*")
        assertTrue(hasUsableGtkDisplay(env = wildcardEnv, canOpenX11 = { true }, waylandSocketExists = { false }))
    }
}
