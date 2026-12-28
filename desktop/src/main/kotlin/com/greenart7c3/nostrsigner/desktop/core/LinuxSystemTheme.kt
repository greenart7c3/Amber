package com.greenart7c3.nostrsigner.desktop.core

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.DBusMemberName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.Variant

@DBusInterfaceName("org.freedesktop.portal.Settings")
interface FreedesktopPortalSettings : DBusInterface {
    @DBusMemberName("ReadOne")
    fun readOne(namespace: String, key: String): Variant<*>

    @DBusMemberName("Read")
    fun read(namespace: String, key: String): Variant<*>

    @DBusMemberName("SettingChanged")
    class SettingChanged(
        path: String,
        val namespace: String,
        val key: String,
        val value: Variant<*>,
    ) : DBusSignal(path, namespace, key, value)
}

private const val GSETTINGS_TIMEOUT_MS = 1_000L
private const val LUMA_THRESHOLD = 128.0

private val themeTokenDelimiters = charArrayOf(':', '-', '_', ' ', '.')
private val desktopDelimiters = charArrayOf(':', ';', ',')
private val xfceThemeRegexFirst = Regex(
    """<property\b[^>]*\bname\s*=\s*"ThemeName"[^>]*\bvalue\s*=\s*"([^"]+)"""",
)
private val xfceThemeRegexSecond = Regex(
    """<property\b[^>]*\bvalue\s*=\s*"([^"]+)"[^>]*\bname\s*=\s*"ThemeName"""",
)

@Suppress("NoComments")
internal fun unwrapPortalColorScheme(raw: Any?): Boolean? {
    // Portal v1 Read returns a double-nested Variant<Variant<UInt32>>, v2 ReadOne returns Variant<UInt32>.
    var current: Any? = raw
    repeat(2) {
        if (current is Variant<*>) current = current.value
    }
    val code = (current as? Number)?.toInt() ?: return null
    return when (code) {
        1 -> true
        2 -> false
        else -> null
    }
}

internal fun parseGtkThemeName(name: String?): Boolean? {
    val cleaned = name?.trim()?.trim('\'', '"')?.lowercase().orEmpty()
    if (cleaned.isEmpty()) return null
    val tokens = cleaned.split(*themeTokenDelimiters)
    return when {
        "dark" in tokens || cleaned.endsWith("dark") -> true
        "light" in tokens || cleaned.endsWith("light") -> false
        else -> null
    }
}

internal fun parseKdeGlobals(content: String): Boolean? {
    val sections = parseIniSections(content)
    val windowBg = sections["colors:window"]?.get("backgroundnormal")
        ?: sections["colors:view"]?.get("backgroundnormal")
    parseRgbIsDark(windowBg)?.let { return it }
    return parseGtkThemeName(sections["general"]?.get("colorscheme"))
}

internal fun parseGtkSettingsIni(content: String): Boolean? {
    val settings = parseIniSections(content)["settings"] ?: return null
    val preferDark = settings["gtk-application-prefer-dark-theme"]?.trim()?.lowercase()
    if (preferDark == "1" || preferDark == "true") return true
    parseGtkThemeName(settings["gtk-theme-name"])?.let { return it }
    if (preferDark == "0" || preferDark == "false") return false
    return null
}

internal fun parseXfceXsettingsXml(content: String): Boolean? {
    val match = xfceThemeRegexFirst.find(content) ?: xfceThemeRegexSecond.find(content) ?: return null
    return parseGtkThemeName(match.groupValues[1])
}

internal fun parseGsettingsColorScheme(output: String?): Boolean? = when (output?.trim()?.trim('\'', '"')?.lowercase()) {
    "prefer-dark" -> true
    "prefer-light" -> false
    else -> null
}

internal fun detectFallbackDarkTheme(
    env: Map<String, String>,
    configDir: File,
    runGsettings: (schema: String, key: String) -> String?,
): Boolean? {
    parseGtkThemeName(env["GTK_THEME"])?.let { return it }
    val desktopTokens = desktopTokens(env)
    return when {
        isKdeDesktop(desktopTokens) -> detectKdePriority(configDir, desktopTokens, runGsettings)
        isXfceDesktop(desktopTokens) -> detectXfcePriority(configDir, desktopTokens, runGsettings)
        else -> detectDefaultPriority(configDir, desktopTokens, runGsettings)
    }
}

private fun detectKdePriority(
    configDir: File,
    desktopTokens: Set<String>,
    runGsettings: (String, String) -> String?,
): Boolean? = readKdeGlobals(configDir)
    ?: readGtkConfigs(configDir)
    ?: readGsettings(desktopTokens, runGsettings)

private fun detectXfcePriority(
    configDir: File,
    desktopTokens: Set<String>,
    runGsettings: (String, String) -> String?,
): Boolean? = readXfceXsettings(configDir)
    ?: readGtkConfigs(configDir)
    ?: readGsettings(desktopTokens, runGsettings)
    ?: readKdeGlobals(configDir)

private fun detectDefaultPriority(
    configDir: File,
    desktopTokens: Set<String>,
    runGsettings: (String, String) -> String?,
): Boolean? = readGsettings(desktopTokens, runGsettings)
    ?: readGtkConfigs(configDir)
    ?: readKdeGlobals(configDir)

private fun detectHostFallbackDarkTheme(): Boolean? = detectFallbackDarkTheme(
    env = System.getenv(),
    configDir = resolveXdgConfigDir(System.getenv()),
    runGsettings = ::runHostGsettings,
)

private fun resolveXdgConfigDir(env: Map<String, String>): File {
    val xdg = env["XDG_CONFIG_HOME"]?.takeIf { it.isNotBlank() }
    return if (xdg != null) File(xdg) else File(System.getProperty("user.home"), ".config")
}

private fun readKdeGlobals(configDir: File): Boolean? = readFileTextOrNull(File(configDir, "kdeglobals"))?.let(::parseKdeGlobals)

private fun readGtkConfigs(configDir: File): Boolean? = readFileTextOrNull(File(configDir, "gtk-4.0/settings.ini"))?.let(::parseGtkSettingsIni)
    ?: readFileTextOrNull(File(configDir, "gtk-3.0/settings.ini"))?.let(::parseGtkSettingsIni)

private fun readXfceXsettings(configDir: File): Boolean? = readFileTextOrNull(
    File(configDir, "xfce4/xfconf/xfce-perchannel-xml/xsettings.xml"),
)?.let(::parseXfceXsettingsXml)

private fun readGsettings(
    desktopTokens: Set<String>,
    runGsettings: (String, String) -> String?,
): Boolean? {
    parseGsettingsColorScheme(runGsettings("org.gnome.desktop.interface", "color-scheme"))?.let { return it }
    val themeSchema = when {
        "cinnamon" in desktopTokens || "x-cinnamon" in desktopTokens -> "org.cinnamon.desktop.interface"
        "mate" in desktopTokens -> "org.mate.interface"
        else -> "org.gnome.desktop.interface"
    }
    return parseGtkThemeName(runGsettings(themeSchema, "gtk-theme"))
}

private fun runHostGsettings(schema: String, key: String): String? = runCatching {
    val process = ProcessBuilder("gsettings", "get", schema, key)
        .redirectErrorStream(false)
        .start()
    val finished = process.waitFor(GSETTINGS_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    if (!finished) {
        process.destroyForcibly()
        return null
    }
    if (process.exitValue() != 0) return null
    process.inputStream.bufferedReader().use { it.readLine()?.trim() }
}.getOrNull()

private fun readFileTextOrNull(file: File): String? = if (file.isFile) runCatching { file.readText() }.getOrNull() else null

private fun desktopTokens(env: Map<String, String>): Set<String> = listOfNotNull(
    env["XDG_CURRENT_DESKTOP"],
    env["DESKTOP_SESSION"],
)
    .flatMap { it.lowercase().split(*desktopDelimiters) }
    .map { it.trim() }
    .filter { it.isNotEmpty() }
    .toSet()

private fun isKdeDesktop(tokens: Set<String>): Boolean = "kde" in tokens || "plasma" in tokens

private fun isXfceDesktop(tokens: Set<String>): Boolean = "xfce" in tokens

private fun parseIniSections(content: String): Map<String, Map<String, String>> {
    val result = mutableMapOf<String, MutableMap<String, String>>()
    var currentSection = ""
    for (rawLine in content.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith('#') || line.startsWith(';')) continue
        if (line.startsWith('[') && line.endsWith(']')) {
            currentSection = line.substring(1, line.length - 1).trim().lowercase()
            continue
        }
        val eqIndex = line.indexOf('=')
        if (eqIndex <= 0) continue
        val key = line.substring(0, eqIndex).trim().lowercase()
        val value = line.substring(eqIndex + 1).trim()
        result.getOrPut(currentSection) { mutableMapOf() }[key] = value
    }
    return result
}

private fun parseRgbIsDark(rgb: String?): Boolean? {
    if (rgb == null) return null
    val parts = rgb.split(',').mapNotNull { it.trim().toIntOrNull() }
    if (parts.size < 3 || parts.take(3).any { it !in 0..255 }) return null
    val luma = 0.299 * parts[0] + 0.587 * parts[1] + 0.114 * parts[2]
    return luma < LUMA_THRESHOLD
}

internal object LinuxSystemTheme {
    private const val PORTAL_BUS_NAME = "org.freedesktop.portal.Desktop"
    private const val PORTAL_OBJECT_PATH = "/org/freedesktop/portal/desktop"
    private const val APPEARANCE_NAMESPACE = "org.freedesktop.appearance"
    private const val COLOR_SCHEME_KEY = "color-scheme"
    private const val CONFIG_POLL_INTERVAL_SECONDS = 3L

    private val _isDark = MutableStateFlow<Boolean?>(null)
    val isDark: StateFlow<Boolean?> = _isDark

    private val _probePending = MutableStateFlow(false)
    val probePending: StateFlow<Boolean> = _probePending

    @Volatile
    internal var busAddress: String? = null

    @Volatile
    internal var fallbackDetector: () -> Boolean? = ::detectHostFallbackDarkTheme

    @Volatile
    private var portalActive = false

    @Volatile
    private var portalOwner: String? = null

    @Volatile
    private var initialProbeLatch: CountDownLatch? = null

    @Volatile
    private var started = false
    private var connection: DBusConnection? = null
    private var sigHandler: DBusSigHandler<FreedesktopPortalSettings.SettingChanged>? = null
    private var watchJob: Job? = null

    fun isLinux(): Boolean = FreedesktopSecretService.isLinux()

    @Synchronized
    fun start(scope: CoroutineScope) {
        if (started) return
        started = true
        _probePending.value = true
        val latch = CountDownLatch(1)
        initialProbeLatch = latch
        watchJob = scope.launch(Dispatchers.IO) {
            try {
                val portalResult = connectAndReadPortal()
                portalActive = portalResult != null
                _isDark.value = portalResult ?: fallbackDetector()
            } catch (e: Throwable) {
                AmberLogger.d("LinuxSystemTheme", "initial probe failed: ${e.message}")
                portalActive = false
                _isDark.value = runCatching { fallbackDetector() }.getOrNull()
            } finally {
                _probePending.value = false
                latch.countDown()
            }
            watchConfigFilesLoop()
        }
    }

    fun awaitInitialProbe(timeoutMs: Long = 300L) {
        val latch = initialProbeLatch ?: return
        runCatching { latch.await(timeoutMs, TimeUnit.MILLISECONDS) }
    }

    fun refreshNow() {
        if (!started || portalActive) return
        _isDark.value = runCatching { fallbackDetector() }.getOrNull()
    }

    @Synchronized
    fun stop() {
        started = false
        portalActive = false
        portalOwner = null
        _probePending.value = false
        watchJob?.cancel()
        watchJob = null
        val conn = connection
        val handler = sigHandler
        connection = null
        sigHandler = null
        if (conn != null && handler != null) {
            runCatching { conn.removeSigHandler(FreedesktopPortalSettings.SettingChanged::class.java, handler) }
        }
        runCatching { conn?.close() }
        initialProbeLatch?.countDown()
        initialProbeLatch = null
        _isDark.value = null
    }

    internal fun setDetectedForTest(value: Boolean?) {
        _isDark.value = value
    }

    private fun connectAndReadPortal(): Boolean? {
        val desired = busAddress
        FreedesktopSecretService.ensureUnixSocketExists(desired)
        val conn = if (desired != null) {
            DBusConnectionBuilder.forAddress(desired).withShared(false).build()
        } else {
            DBusConnectionBuilder.forSessionBus().withShared(false).build()
        }
        var installed = false
        var handler: DBusSigHandler<FreedesktopPortalSettings.SettingChanged>? = null
        try {
            val sig = DBusSigHandler<FreedesktopPortalSettings.SettingChanged> { signal ->
                handlePortalSettingChanged(signal)
            }
            conn.addSigHandler(FreedesktopPortalSettings.SettingChanged::class.java, sig)
            handler = sig
            val settings = conn.getRemoteObject(PORTAL_BUS_NAME, PORTAL_OBJECT_PATH, FreedesktopPortalSettings::class.java)
            val initial = readPortalColorScheme(settings)
            val owner = resolvePortalOwner(conn) ?: return null
            portalOwner = owner
            if (!installConnectionIfStarted(conn, sig)) return null
            installed = true
            return initial
        } finally {
            if (!installed) {
                if (handler != null) {
                    runCatching { conn.removeSigHandler(FreedesktopPortalSettings.SettingChanged::class.java, handler) }
                }
                runCatching { conn.close() }
            }
        }
    }

    @Synchronized
    private fun installConnectionIfStarted(
        conn: DBusConnection,
        handler: DBusSigHandler<FreedesktopPortalSettings.SettingChanged>,
    ): Boolean {
        if (!started) return false
        connection = conn
        sigHandler = handler
        return true
    }

    private fun handlePortalSettingChanged(signal: FreedesktopPortalSettings.SettingChanged) {
        val expectedOwner = portalOwner ?: return
        if (signal.source != expectedOwner) return
        if (signal.namespace != APPEARANCE_NAMESPACE || signal.key != COLOR_SCHEME_KEY) return
        val portalResult = unwrapPortalColorScheme(signal.value)
        portalActive = portalResult != null
        _isDark.value = portalResult ?: runCatching { fallbackDetector() }.getOrNull()
    }

    private fun readPortalColorScheme(settings: FreedesktopPortalSettings): Boolean? {
        val raw = runCatching { settings.readOne(APPEARANCE_NAMESPACE, COLOR_SCHEME_KEY) }
            .recoverCatching { settings.read(APPEARANCE_NAMESPACE, COLOR_SCHEME_KEY) }
            .getOrNull()
            ?: return null
        return unwrapPortalColorScheme(raw)
    }

    private fun resolvePortalOwner(conn: DBusConnection): String? = runCatching {
        conn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
            .GetNameOwner(PORTAL_BUS_NAME)
    }.getOrNull()

    private suspend fun watchConfigFilesLoop() {
        val configDir = resolveXdgConfigDir(System.getenv())
        var lastSnapshot = configMtimeSnapshot(configDir)
        while (kotlin.coroutines.coroutineContext.isActive && started) {
            delay(CONFIG_POLL_INTERVAL_SECONDS.seconds)
            if (portalActive) continue
            val currentSnapshot = configMtimeSnapshot(configDir)
            if (currentSnapshot != lastSnapshot) {
                lastSnapshot = currentSnapshot
                _isDark.value = runCatching { fallbackDetector() }.getOrNull()
            }
        }
    }

    private fun configMtimeSnapshot(configDir: File): List<Long> = listOf(
        File(configDir, "kdeglobals"),
        File(configDir, "gtk-4.0/settings.ini"),
        File(configDir, "gtk-3.0/settings.ini"),
        File(configDir, "xfce4/xfconf/xfce-perchannel-xml/xsettings.xml"),
    ).map { if (it.exists()) it.lastModified() else -1L }
}
