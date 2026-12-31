package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.desktop.core.AmberLogger
import com.greenart7c3.nostrsigner.desktop.core.AppDirs
import com.greenart7c3.nostrsigner.desktop.core.BuildVariant
import com.greenart7c3.nostrsigner.desktop.core.FlatpakEnv
import com.greenart7c3.nostrsigner.desktop.core.TrayIcon
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import dorkbox.systemTray.MenuItem
import dorkbox.systemTray.Separator
import dorkbox.systemTray.SystemTray
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal class TrayIconUpdater(
    private val applyImage: (() -> java.io.InputStream?) -> Boolean,
    initialAppliedIcon: TrayIcon? = null,
) {
    private val lock = Any()

    @Volatile
    private var closed = false

    @Volatile
    var appliedIcon: TrayIcon? = initialAppliedIcon
        private set

    fun apply(icon: TrayIcon, iconStream: () -> java.io.InputStream?): Boolean = synchronized(lock) {
        if (closed) return false
        val updated = runCatching {
            applyImage(iconStream)
        }.onFailure {
            AmberLogger.d("NativeTray", "setIcon failed: ${it.message}")
        }.getOrDefault(false)
        if (updated) appliedIcon = icon
        updated
    }

    fun close(onShutdown: () -> Unit = {}, onCleanup: () -> Unit = {}) {
        closed = true
        onShutdown()
        synchronized(lock) {
            onCleanup()
        }
    }
}

class NativeTray private constructor(
    private val tray: SystemTray,
    private val openItem: MenuItem,
    private val lockItem: MenuItem,
    private val iconCacheDir: File?,
    private val iconUpdater: TrayIconUpdater,
) {
    val appliedIcon: TrayIcon?
        get() = iconUpdater.appliedIcon

    fun update(tooltip: String, openLabel: String, lockLabel: String, showLock: Boolean) {
        runCatching {
            tray.setTooltip(tooltip)
            openItem.text = openLabel
            lockItem.text = lockLabel
            lockItem.enabled = showLock
        }.onFailure { AmberLogger.d("NativeTray", "update failed: ${it.message}") }
    }

    fun setIcon(
        icon: TrayIcon,
        iconStream: () -> java.io.InputStream? = { NativeTray::class.java.getResourceAsStream(icon.resourcePath) },
    ): Boolean = iconUpdater.apply(icon, iconStream)

    fun shutdown() {
        iconUpdater.close(
            onShutdown = { runCatching { tray.shutdown() } },
            onCleanup = { runCatching { iconCacheDir?.deleteRecursively() } },
        )
    }

    companion object {
        private val stageLock = Any()

        private fun isWayland(): Boolean = !System.getenv("WAYLAND_DISPLAY").isNullOrBlank() ||
            System.getenv("XDG_SESSION_TYPE").equals("wayland", ignoreCase = true)

        internal val SYSTEM_LIB_DIRS = listOf(
            "/app/lib",
            "/app/lib64",
            "/usr/lib",
            "/usr/lib64",
            "/usr/local/lib",
            "/usr/lib/x86_64-linux-gnu",
            "/lib/x86_64-linux-gnu",
            "/usr/lib/aarch64-linux-gnu",
            "/lib/aarch64-linux-gnu",
        )

        private fun ensureAppIndicatorLibrary() {
            runCatching {
                val shim = buildAppIndicatorShim(SYSTEM_LIB_DIRS, newShimDir()) ?: return
                val prop = "jna.library.path"
                val existing = System.getProperty(prop)
                System.setProperty(prop, if (existing.isNullOrBlank()) shim else "$shim${File.pathSeparator}$existing")
                AmberLogger.i("NativeTray", "AppIndicator shim ready at $shim (jna.library.path)")
            }.onFailure { AmberLogger.e("NativeTray", "AppIndicator shim failed: ${it.message}") }
        }

        internal fun newShimDir(): File = newOwnerTempDir("amber-appindicator-shim")

        internal fun newIconCacheDir(): File = newOwnerTempDir("amber-tray-icons", preferRuntimeDir = true)

        internal fun iconCacheDirFor(
            trayType: SystemTray.TrayType,
            createDir: () -> File = ::newIconCacheDir,
        ): File? = if (trayType == SystemTray.TrayType.AppIndicator) createDir() else null

        internal fun resolveTrayTempBaseDir(
            preferRuntimeDir: Boolean,
            runtimeDir: File? = FlatpakEnv.sharedRuntimeDir(),
        ): File? = if (preferRuntimeDir) runtimeDir else null

        private fun newOwnerTempDir(prefix: String, preferRuntimeDir: Boolean = false): File {
            val runtimeDir = resolveTrayTempBaseDir(preferRuntimeDir)
            val dir = if (runtimeDir != null) {
                Files.createTempDirectory(runtimeDir.toPath(), prefix).toFile()
            } else {
                Files.createTempDirectory(prefix).toFile()
            }
            AppDirs.restrictToOwner(dir)
            Runtime.getRuntime().addShutdownHook(
                Thread({ runCatching { dir.deleteRecursively() } }, "$prefix-cleanup"),
            )
            return dir
        }

        internal fun stageIconFile(dir: File, bytes: ByteArray): File {
            val hash = MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .toHexString()
            val file = File(dir, "$hash.png")
            synchronized(stageLock) {
                dir.mkdirs()
                if (!file.isFile) {
                    AppDirs.writeAtomically(file, bytes)
                }
            }
            return file
        }

        private fun applyTrayImage(
            tray: SystemTray,
            iconStream: () -> java.io.InputStream?,
            iconCacheDir: File?,
        ): Boolean {
            if (tray.type == SystemTray.TrayType.AppIndicator) {
                val cacheDir = iconCacheDir ?: return false
                val bytes = iconStream()?.use { it.readBytes() } ?: return false
                SystemTray.AUTO_SIZE = false
                tray.setImage(stageIconFile(cacheDir, bytes))
                return true
            }
            return iconStream()?.use { tray.setImage(it) } != null
        }

        internal fun buildAppIndicatorShim(libDirs: List<String>, shimDir: File): String? {
            if (libDirs.any { File(it, "libappindicator3.so.1").exists() || File(it, "libappindicator3.so").exists() }) return null

            val ayatana = libDirs.asSequence()
                .flatMap { dir -> sequenceOf("libayatana-appindicator3.so.1", "libayatana-appindicator3.so").map { File(dir, it) } }
                .firstOrNull { it.exists() } ?: return null

            shimDir.mkdirs()
            listOf(
                "libappindicator3.so",
                "libappindicator3.so.1",
                "libappindicator3-1.so",
                "libappindicator-gtk3.so",
                "libappindicator-gtk3-1.so",
            ).forEach { name ->
                val link = File(shimDir, name).toPath()
                runCatching {
                    Files.deleteIfExists(link)
                    Files.createSymbolicLink(link, ayatana.toPath())
                }
            }
            return shimDir.absolutePath
        }

        private fun loadDorkboxWithSessionTempDir() {
            val runtimeDir = FlatpakEnv.sharedRuntimeDir() ?: return
            val original = System.getProperty("java.io.tmpdir")
            try {
                System.setProperty("java.io.tmpdir", runtimeDir.path)
                Class.forName("dorkbox.os.OS")
            } catch (t: Throwable) {
                AmberLogger.e("NativeTray", "Could not move the tray icon cache: ${t.message}")
            } finally {
                System.setProperty("java.io.tmpdir", original)
            }
        }

        private fun chosenTrayType(): SystemTray.TrayType {
            System.getenv("AMBER_TRAY_TYPE")?.let { name ->
                runCatching { return SystemTray.TrayType.valueOf(name) }
                    .onFailure { AmberLogger.e("NativeTray", "Unknown AMBER_TRAY_TYPE=$name; ignoring") }
            }
            return if (isWayland()) SystemTray.TrayType.AppIndicator else SystemTray.TrayType.AutoDetect
        }

        internal fun sniHostRegistered(): Boolean {
            val output = runCatching {
                val process = ProcessBuilder(
                    "gdbus", "call", "--session",
                    "--dest", "org.kde.StatusNotifierWatcher",
                    "--object-path", "/StatusNotifierWatcher",
                    "--method", "org.freedesktop.DBus.Properties.Get",
                    "org.kde.StatusNotifierWatcher", "IsStatusNotifierHostRegistered",
                ).redirectErrorStream(true).start()
                val out = process.inputStream.readBytes().toString(Charsets.UTF_8)
                process.waitFor()
                out
            }.getOrDefault("")
            return parseSniHostReply(output)
        }

        internal fun parseSniHostReply(output: String): Boolean = output.contains("true", ignoreCase = true)

        internal fun awaitSniHost(attempts: Int, intervalMs: Long, probe: () -> Boolean = ::sniHostRegistered): Boolean {
            repeat(attempts) { attempt ->
                if (probe()) return true
                if (attempt < attempts - 1) Thread.sleep(intervalMs)
            }
            return false
        }

        private const val HOST_WAIT_ATTEMPTS = 60
        private const val HOST_WAIT_INTERVAL_MS = 2_000L

        fun createBounded(
            timeoutMs: Long = 5_000,
            icon: () -> TrayIcon = { TrayIcon.DEFAULT },
            iconStream: (TrayIcon) -> java.io.InputStream? = { NativeTray::class.java.getResourceAsStream(it.resourcePath) },
            tooltip: String,
            openLabel: String,
            lockLabel: String,
            quitLabel: String,
            onToggle: () -> Unit,
            onLock: () -> Unit,
            onQuit: () -> Unit,
            onLateTray: ((NativeTray) -> Unit)? = null,
        ): NativeTray? {
            val build = { create(icon, iconStream, tooltip, openLabel, lockLabel, quitLabel, onToggle, onLock, onQuit) }
            val trayTypeForcedForDebugging = System.getenv("AMBER_TRAY_TYPE") != null
            if (trayTypeForcedForDebugging || sniHostRegistered()) return runBounded(timeoutMs, build)
            if (onLateTray == null) {
                logNoHost()
                return null
            }
            AmberLogger.i("NativeTray", "No StatusNotifierItem host on the session bus yet; waiting for one")
            Thread({
                if (awaitSniHost(HOST_WAIT_ATTEMPTS, HOST_WAIT_INTERVAL_MS)) {
                    runBounded(timeoutMs, build)?.let(onLateTray)
                } else {
                    logNoHost()
                }
            }, "amber-tray-wait").apply { isDaemon = true }.start()
            return null
        }

        private fun logNoHost() = AmberLogger.i(
            "NativeTray",
            "No StatusNotifierItem host on the session bus; skipping the tray. " +
                "(Enable waybar's tray module, or set AMBER_TRAY_TYPE=AppIndicator to force.)",
        )

        private fun runBounded(timeoutMs: Long, build: () -> NativeTray?): NativeTray? {
            val executor = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "amber-tray-init").apply { isDaemon = true }
            }
            return try {
                executor.submit(Callable(build)).get(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                AmberLogger.i("NativeTray", "Tray init did not finish in ${timeoutMs}ms; continuing without it")
                null
            } catch (e: Exception) {
                AmberLogger.i("NativeTray", "Tray init failed: ${e.message}")
                null
            } finally {
                executor.shutdownNow()
            }
        }

        private fun obtainSystemTray(): Pair<SystemTray, SystemTray.TrayType>? {
            if (!hasUsableGtkDisplay()) {
                AmberLogger.i("NativeTray", "No usable graphical display for GTK tray; skipping native tray")
                return null
            }
            loadDorkboxWithSessionTempDir()
            val type = chosenTrayType()
            runCatching {
                if (type != SystemTray.TrayType.AutoDetect) SystemTray.FORCE_TRAY_TYPE = type
                SystemTray.PREFER_GTK3 = true
                if (System.getenv("AMBER_DEBUG") != null) SystemTray.DEBUG = true
            }
            if (type == SystemTray.TrayType.AppIndicator) ensureAppIndicatorLibrary()
            AmberLogger.i("NativeTray", "initializing tray (wayland=${isWayland()}, backend=$type)")

            val tray = try {
                SystemTray.get(BuildVariant.appName)
            } catch (t: Throwable) {
                AmberLogger.e("NativeTray", "SystemTray.get() threw", t as? Exception)
                null
            }
            if (tray == null) {
                AmberLogger.e(
                    "NativeTray",
                    "No system tray available (backend=$type). On Wayland/Hyprland install " +
                        "libayatana-appindicator (and enable waybar's tray module), or set " +
                        "AMBER_TRAY_TYPE=Gtk / AutoDetect. AMBER_DISABLE_TRAY=1 skips the tray.",
                )
                return null
            }
            return tray to type
        }

        fun create(
            icon: () -> TrayIcon = { TrayIcon.DEFAULT },
            iconStream: (TrayIcon) -> java.io.InputStream? = { NativeTray::class.java.getResourceAsStream(it.resourcePath) },
            tooltip: String,
            openLabel: String,
            lockLabel: String,
            quitLabel: String,
            onToggle: () -> Unit,
            onLock: () -> Unit,
            onQuit: () -> Unit,
        ): NativeTray? {
            val (tray, type) = obtainSystemTray() ?: return null
            val iconCacheDir = iconCacheDirFor(tray.type)
            return try {
                val initialIcon = icon()
                val applied = applyTrayImage(tray, { iconStream(initialIcon) }, iconCacheDir)
                tray.setTooltip(tooltip)
                val menu = tray.menu
                val openItem = MenuItem(openLabel) { onToggle() }
                val lockItem = MenuItem(lockLabel) { onLock() }
                val quitItem = MenuItem(quitLabel) { onQuit() }
                menu.add(openItem)
                menu.add(lockItem)
                menu.add(Separator())
                menu.add(quitItem)
                AmberLogger.i("NativeTray", "tray ready (backend=$type)")
                val iconUpdater = TrayIconUpdater(
                    applyImage = { stream -> applyTrayImage(tray, stream, iconCacheDir) },
                    initialAppliedIcon = if (applied) initialIcon else null,
                )
                NativeTray(tray, openItem, lockItem, iconCacheDir, iconUpdater)
            } catch (t: Throwable) {
                AmberLogger.e("NativeTray", "Failed to build the tray", t as? Exception)
                runCatching { tray.shutdown() }
                runCatching { iconCacheDir?.deleteRecursively() }
                null
            }
        }
    }
}

@Suppress("FunctionName")
private interface LibX11 : Library {
    fun XOpenDisplay(displayName: String?): Pointer?

    fun XCloseDisplay(display: Pointer): Int
}

private fun loadLibX11(): LibX11? = runCatching {
    Native.load("X11", LibX11::class.java)
}.recoverCatching {
    Native.load("libX11.so.6", LibX11::class.java)
}.onFailure { e ->
    AmberLogger.d("NativeTray", "Could not load libX11: ${e.message}")
}.getOrNull()

private fun canOpenX11Display(): Boolean {
    val x11 = loadLibX11() ?: return false
    return runCatching {
        val display = x11.XOpenDisplay(null) ?: return@runCatching false
        x11.XCloseDisplay(display)
        true
    }.onFailure { e ->
        AmberLogger.d("NativeTray", "XOpenDisplay check failed: ${e.message}")
    }.getOrDefault(false)
}

internal fun hasUsableGtkDisplay(
    env: Map<String, String> = System.getenv(),
    canOpenX11: () -> Boolean = ::canOpenX11Display,
    waylandSocketExists: (File) -> Boolean = File::exists,
): Boolean = gtkBackends(env["GDK_BACKEND"]).any { backend ->
    when (backend) {
        "wayland" -> hasUsableWaylandDisplay(env, waylandSocketExists)
        "x11" -> !env["DISPLAY"].isNullOrBlank() && canOpenX11()
        else -> false
    }
}

private fun gtkBackends(rawBackend: String?): List<String> {
    val configured = rawBackend?.split(',')?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() }.orEmpty()
    if (configured.isEmpty()) return listOf("wayland", "x11")
    return configured.flatMap { if (it == "*") listOf("wayland", "x11") else listOf(it) }.distinct()
}

private fun hasUsableWaylandDisplay(
    env: Map<String, String>,
    waylandSocketExists: (File) -> Boolean,
): Boolean {
    val display = env["WAYLAND_DISPLAY"]?.takeIf { it.isNotBlank() } ?: return false
    val socket = if (display.startsWith('/') || File(display).isAbsolute) {
        File(display)
    } else {
        val runtimeDir = env["XDG_RUNTIME_DIR"]?.takeIf { it.isNotBlank() } ?: return false
        File(runtimeDir, display)
    }
    return waylandSocketExists(socket)
}
