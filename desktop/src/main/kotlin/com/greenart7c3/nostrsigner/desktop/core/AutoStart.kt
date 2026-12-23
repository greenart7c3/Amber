package com.greenart7c3.nostrsigner.desktop.core

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.io.File

internal class AutoStartBackend(
    val isLinux: Boolean = System.getProperty("os.name").lowercase().let { it.contains("linux") || it.contains("nix") || it.contains("nux") },
    val isWindows: Boolean = System.getProperty("os.name").lowercase().contains("win"),
    val isMac: Boolean = System.getProperty("os.name").lowercase().contains("mac"),
    val jpackageAppPath: () -> String? = { System.getProperty("jpackage.app-path") },
    val env: (String) -> String? = System::getenv,
    val userHome: () -> String = { System.getProperty("user.home") },
    val procCmdline: () -> String? = {
        runCatching {
            String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of("/proc/self/cmdline")), Charsets.UTF_8)
                .split('\u0000')
                .firstOrNull { it.isNotBlank() }
        }.getOrNull()
    },
    val systemctl: (List<String>) -> Boolean = { args ->
        runCatching { ProcessBuilder(listOf("systemctl", "--user") + args).start().waitFor() == 0 }.getOrDefault(false)
    },
    val registrySet: (String, String, String) -> Unit = { key, name, value ->
        Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, key, name, value)
    },
    val registryExists: (String, String) -> Boolean = { key, name ->
        Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, key, name)
    },
    val registryDelete: (String, String) -> Unit = { key, name ->
        Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, key, name)
    },
    val localSignerSocketDir: () -> File = { LocalSigner.socketPath().parent.toFile() },
)

object AutoStart {
    private const val UNIT_NAME = "amber.service"
    private const val RUN_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val RUN_VALUE = "Amber"

    internal var backend: AutoStartBackend = AutoStartBackend()

    val isLinux: Boolean get() = backend.isLinux

    val isWindows: Boolean get() = backend.isWindows

    val isMac: Boolean get() = backend.isMac

    internal fun resetForTest() {
        backend = AutoStartBackend()
    }

    private const val LAUNCH_AGENT_LABEL = "com.greenart7c3.nostrsigner"

    private val QUOTE_TRIGGERS = setOf(' ', '\t', '"', '\\', '$')

    private fun packagedExecutable(): String? = backend.jpackageAppPath()?.takeIf { it.isNotBlank() }

    private fun currentExecutable(): String? = backend.env("APPIMAGE")?.takeIf { it.isNotBlank() } ?: backend.procCmdline()

    fun isSupported(): Boolean = when {
        isWindows -> packagedExecutable() != null
        isMac -> packagedExecutable() != null
        isLinux -> currentExecutable()?.let { resolveLinuxExecutable(it) } != null
        else -> false
    }

    private fun unitDir(): File = File(backend.userHome(), ".config/systemd/user")

    private fun unitFile(): File = File(unitDir(), UNIT_NAME)

    fun setEnabled(enabled: Boolean) {
        if (!isSupported()) return
        if (isWindows) {
            setWindowsRunEntry(enabled)
            return
        }
        if (isMac) {
            setMacLaunchAgent(enabled)
            return
        }
        runCatching {
            val exe = currentExecutable()
                ?.let { resolveLinuxExecutable(it) }
                ?: return
            unitDir().mkdirs()
            val appImageCache = if (backend.env("APPIMAGE").isNullOrBlank()) null else prepareAppImageCache()
            val cachePath = appImageCache?.path
            if (!isUnitSafe(exe, *listOfNotNull(cachePath).toTypedArray())) {
                AmberLogger.e("AutoStart", "Executable or AppImage cache path contains control characters; refusing to write a corrupt unit")
                return
            }
            prepareLocalSignerDir()
            unitFile().writeText(unitContent(exe, cachePath))
            systemctl("daemon-reload")
            if (enabled) {
                systemctl("enable", UNIT_NAME)
                systemctl("start", UNIT_NAME)
            } else {
                systemctl("disable", UNIT_NAME)
            }
        }
    }

    private fun setWindowsRunEntry(enabled: Boolean) {
        runCatching {
            if (enabled) {
                val exe = packagedExecutable()?.let { File(it).canonicalFile.path } ?: return
                backend.registrySet(RUN_KEY, RUN_VALUE, windowsRunCommand(exe))
            } else if (backend.registryExists(RUN_KEY, RUN_VALUE)) {
                backend.registryDelete(RUN_KEY, RUN_VALUE)
            }
        }.onFailure { AmberLogger.e("AutoStart", "Failed to update the Windows Run entry", it) }
    }

    private fun setMacLaunchAgent(enabled: Boolean) {
        runCatching {
            val plist = File(backend.userHome(), "Library/LaunchAgents/$LAUNCH_AGENT_LABEL.plist")
            if (enabled) {
                val exe = packagedExecutable()?.let { File(it).canonicalFile.path } ?: return
                plist.parentFile.mkdirs()
                plist.writeText(launchAgentContent(exe))
            } else {
                plist.delete()
            }
        }.onFailure { AmberLogger.e("AutoStart", "Failed to update the macOS LaunchAgent", it) }
    }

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

    private fun systemctl(vararg args: String): Boolean = backend.systemctl(args.toList())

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
        val cacheHome = backend.env("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() } ?: File(backend.userHome(), ".cache").path
        val dir = File(cacheHome, "amber/appimage").apply { mkdirs() }
        val current = backend.env("APPDIR")?.let { File(it).canonicalFile }
        dir.listFiles { f -> f.isDirectory && f.name.startsWith("appimage_extracted_") }
            ?.filter { it.canonicalFile != current }
            ?.forEach { it.deleteRecursively() }
        return dir
    }

    private fun prepareLocalSignerDir() {
        val dir = backend.localSignerSocketDir()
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
