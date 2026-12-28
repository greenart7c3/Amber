package com.greenart7c3.nostrsigner.desktop.core

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.io.File
import java.util.concurrent.Executors

object AutoStart {
    private const val UNIT_NAME = "amber.service"
    private const val RUN_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val RUN_VALUE = "Amber"

    val isLinux: Boolean = System.getProperty("os.name").lowercase().let {
        it.contains("linux") || it.contains("nix") || it.contains("nux")
    }

    val isWindows: Boolean = System.getProperty("os.name").lowercase().contains("win")

    val isMac: Boolean = System.getProperty("os.name").lowercase().contains("mac")

    private const val LAUNCH_AGENT_LABEL = "com.greenart7c3.nostrsigner"

    private val QUOTE_TRIGGERS = setOf(' ', '\t', '"', '\\', '$')

    private fun packagedExecutable(): String? = System.getProperty("jpackage.app-path")?.takeIf { it.isNotBlank() }

    private fun currentExecutable(): String? = System.getenv("APPIMAGE")?.takeIf { it.isNotBlank() } ?: runCatching {
        String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of("/proc/self/cmdline")), Charsets.UTF_8)
            .split('\u0000')
            .firstOrNull { it.isNotBlank() }
    }.getOrNull()

    fun isSupported(): Boolean = when {
        isWindows -> packagedExecutable() != null
        isMac -> packagedExecutable() != null
        isLinux -> isLinuxSupported(flatpak = FlatpakEnv.isFlatpak(), currentExe = currentExecutable())
        else -> false
    }

    internal fun isLinuxSupported(flatpak: Boolean, currentExe: String?): Boolean = flatpak || currentExe?.let { resolveLinuxExecutable(it) } != null

    private fun unitDir(): File = File(System.getProperty("user.home"), ".config/systemd/user")

    private fun unitFile(): File = File(unitDir(), UNIT_NAME)

    private val toggleExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "amber-autostart").apply { isDaemon = true }
    }

    fun applyToggleAsync(
        enabled: Boolean,
        apply: (Boolean) -> Boolean = ::setEnabled,
        onOutcome: (Boolean) -> Unit = {},
    ) {
        toggleExecutor.execute {
            val applied = runCatching { apply(enabled) }.getOrDefault(false)
            onOutcome(applied)
        }
    }

    @Synchronized
    fun setEnabled(enabled: Boolean): Boolean {
        if (!isSupported()) return false
        return when {
            isWindows -> setWindowsRunEntry(enabled)
            isMac -> setMacLaunchAgent(enabled)
            FlatpakEnv.isFlatpak() -> FlatpakBackgroundPortal.setAutostart(enabled, listOf("amber")) == BackgroundPortalOutcome.GRANTED
            else -> setSystemdUserUnit(enabled)
        }
    }

    private fun setSystemdUserUnit(enabled: Boolean): Boolean = runCatching {
        val exe = currentExecutable()
            ?.let { resolveLinuxExecutable(it) }
            ?: return false
        unitDir().mkdirs()
        val appImageCache = if (System.getenv("APPIMAGE").isNullOrBlank()) null else prepareAppImageCache()
        val cachePath = appImageCache?.path
        if (!isUnitSafe(exe, *listOfNotNull(cachePath).toTypedArray())) {
            AmberLogger.e("AutoStart", "Executable or AppImage cache path contains control characters; refusing to write a corrupt unit")
            return false
        }
        prepareLocalSignerDir()
        unitFile().writeText(unitContent(exe, cachePath))
        systemctl("daemon-reload")
        if (enabled) {
            systemctl("enable", UNIT_NAME) && systemctl("start", UNIT_NAME)
        } else {
            systemctl("disable", UNIT_NAME)
        }
    }.getOrDefault(false)

    private fun setWindowsRunEntry(enabled: Boolean): Boolean = runCatching {
        if (enabled) {
            val exe = packagedExecutable()?.let { File(it).canonicalFile.path } ?: return false
            Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, RUN_VALUE, windowsRunCommand(exe))
        } else if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, RUN_KEY, RUN_VALUE)) {
            Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, RUN_VALUE)
        }
        true
    }.onFailure { AmberLogger.e("AutoStart", "Failed to update the Windows Run entry", it) }.getOrDefault(false)

    private fun setMacLaunchAgent(enabled: Boolean): Boolean = runCatching {
        val plist = File(System.getProperty("user.home"), "Library/LaunchAgents/$LAUNCH_AGENT_LABEL.plist")
        if (enabled) {
            val exe = packagedExecutable()?.let { File(it).canonicalFile.path } ?: return false
            plist.parentFile.mkdirs()
            plist.writeText(launchAgentContent(exe))
        } else {
            plist.delete()
        }
        true
    }.onFailure { AmberLogger.e("AutoStart", "Failed to update the macOS LaunchAgent", it) }.getOrDefault(false)

    internal fun launchAgentContent(exePath: String): String = """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
        <plist version="1.0">
        <dict>
            <key>Label</key>
            <string>$LAUNCH_AGENT_LABEL</string>
            <key>ProgramArguments</key>
            <array>
                <string>${xmlEscape(exePath)}</string>
            </array>
            <key>RunAtLoad</key>
            <true/>
            <key>ProcessType</key>
            <string>Interactive</string>
            <key>LimitLoadToSessionType</key>
            <string>Aqua</string>
        </dict>
        </plist>
    """.trimIndent() + "\n"

    private fun xmlEscape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    internal fun windowsRunCommand(exePath: String): String = "\"$exePath\""

    private fun systemctl(vararg args: String): Boolean = runCatching {
        ProcessBuilder("systemctl", "--user", *args).start().waitFor() == 0
    }.getOrDefault(false)

    internal fun quote(value: String): String {
        val escaped = value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("$", "\\$")
            .replace("%", "%%")
        return if (value.none { it in QUOTE_TRIGGERS }) escaped else "\"$escaped\""
    }

    internal fun isUnitSafe(vararg paths: String): Boolean = paths.all { path -> path.none { it < ' ' } }

    internal fun resolveLinuxExecutable(
        exePath: String,
        canonicalPath: String = runCatching { File(exePath).canonicalFile.path }.getOrElse { normalizePosixPath(exePath) },
    ): String? {
        val normalized = normalizePosixPath(exePath)
        if (normalized.substringAfterLast('/') == "java") return null
        if (normalized.startsWith(NIX_STORE_PREFIX)) return null
        val normalizedCanonical = normalizePosixPath(canonicalPath)
        return if (normalizedCanonical.startsWith(NIX_STORE_PREFIX)) normalized else canonicalPath
    }

    private const val NIX_STORE_PREFIX = "/nix/store/"

    private fun prepareAppImageCache(): File {
        val cacheHome = System.getenv("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() } ?: File(System.getProperty("user.home"), ".cache").path
        val dir = File(cacheHome, "amber/appimage").apply { mkdirs() }
        val current = System.getenv("APPDIR")?.let { File(it).canonicalFile }
        dir.listFiles { f -> f.isDirectory && f.name.startsWith("appimage_extracted_") }
            ?.filter { it.canonicalFile != current }
            ?.forEach { it.deleteRecursively() }
        return dir
    }

    private fun prepareLocalSignerDir() {
        val dir = LocalSigner.socketPath().parent.toFile()
        if (!dir.exists() && dir.mkdirs()) AppDirs.restrictToOwner(dir)
    }

    internal fun unitContent(exePath: String, appImageCacheDir: String? = null): String {
        val appImage = appImageCacheDir?.let {
            "# AppImage: extract instead of FUSE-mounting (blocked by the sandbox).\n" +
                "Environment=APPIMAGE_EXTRACT_AND_RUN=1 NO_CLEANUP=1 ${quote("TMPDIR=$it")}\n" +
                "ReadWritePaths=${quote(it)}\n"
        } ?: ""
        return baseUnitContent(exePath).replace(READ_WRITE_PATHS_LINE, READ_WRITE_PATHS_LINE + appImage)
    }

    private const val READ_WRITE_PATHS_LINE = "ReadWritePaths=-%h/.local/share/amber -%h/.local/share/applications -%h/.local/share/nostr %t\n"

    private fun baseUnitContent(exePath: String): String = """
        [Unit]
        Description=Amber Nostr signer
        PartOf=graphical-session.target
        After=graphical-session.target

        [Service]
        Type=simple
        ExecStart=${quote(exePath)}
        Restart=on-failure
        RestartSec=3
        # JVM exception: no MemoryDenyWriteExecute — the JIT needs W+X memory.
        NoNewPrivileges=yes
        PrivateTmp=yes
        # PrivateTmp hides /tmp, and with it the XWayland socket — bind the
        # real X11 socket dir back in or AWT cannot reach the display.
        BindPaths=-/tmp/.X11-unix
        ProtectSystem=strict
        ProtectHome=read-only
        ReadWritePaths=-%h/.local/share/amber -%h/.local/share/applications -%h/.local/share/nostr %t
        ProtectKernelTunables=yes
        ProtectKernelModules=yes
        ProtectControlGroups=yes
        RestrictRealtime=yes
        RestrictSUIDSGID=yes
        LockPersonality=yes
        SystemCallArchitectures=native
        SystemCallFilter=@system-service
        SystemCallErrorNumber=EPERM
        RestrictAddressFamilies=AF_UNIX AF_INET AF_INET6 AF_NETLINK
        RestrictNamespaces=yes
        ProtectClock=yes
        ProtectHostname=yes
        ProtectKernelLogs=yes
        # Decrypted keys live in this process: never write core dumps.
        LimitCORE=0
        UMask=0077

        [Install]
        WantedBy=graphical-session.target
    """.trimIndent() + "\n"
}

internal fun resolveStartOnBootAfterApply(
    current: Boolean,
    requested: Boolean,
    applied: Boolean,
): Boolean = if (!applied && current == requested) !requested else current

internal fun normalizePosixPath(path: String): String {
    val segments = ArrayDeque<String>()
    for (segment in path.split('/')) {
        when (segment) {
            "", "." -> Unit
            ".." -> if (segments.isNotEmpty()) segments.removeLast()
            else -> segments.addLast(segment)
        }
    }
    val joined = segments.joinToString("/")
    return if (path.startsWith('/')) "/$joined" else joined
}
