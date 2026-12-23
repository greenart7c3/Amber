package com.greenart7c3.nostrsigner.desktop.core

import java.io.File

internal class AppImageBackend(
    val isLinux: () -> Boolean = { AutoStart.isLinux },
    val env: (String) -> String? = System::getenv,
    val appsDir: () -> File = UriLaunch::xdgAppsDir,
    val dataDir: () -> File = { AppDirs.dataDir },
    val updateDesktopDatabase: (File) -> Unit = { dir ->
        ProcessBuilder("update-desktop-database", dir.absolutePath).start().waitFor()
    },
)

object AppImageIntegration {
    const val WINDOW_CLASS = "amber-Amber"

    internal const val DESKTOP_FILE = "amber-appimage.desktop"
    private const val ICON_FILE = "amber.png"

    internal var backend: AppImageBackend = AppImageBackend()

    internal fun resetForTest() {
        backend = AppImageBackend()
    }

    fun sync() {
        if (!backend.isLinux()) return
        runCatching {
            val entry = File(backend.appsDir(), DESKTOP_FILE)
            val icon = File(backend.dataDir(), ICON_FILE)
            val appImage = backend.env("APPIMAGE")?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
            if (appImage == null) {
                val target = if (entry.exists()) execTarget(entry.readText()) else null
                if (target != null && !File(target).isFile) {
                    entry.delete()
                    icon.delete()
                    AmberLogger.d("AppImageIntegration", "Removed the entry for deleted AppImage $target")
                }
                return
            }

            val iconBytes = AppImageIntegration::class.java.getResourceAsStream("/icon.png")?.use { it.readBytes() } ?: return
            if (!icon.exists() || !icon.readBytes().contentEquals(iconBytes)) icon.writeBytes(iconBytes)
            entry.parentFile.mkdirs()
            val content = desktopEntry(appImage.absolutePath, icon.absolutePath)
            if (!entry.exists() || entry.readText() != content) {
                entry.writeText(content)
                runCatching { backend.updateDesktopDatabase(entry.parentFile) }
            }
            AmberLogger.d("AppImageIntegration", "Menu entry $entry -> $appImage")
        }.onFailure { AmberLogger.d("AppImageIntegration", "AppImage integration failed: ${it.message}") }
    }

    internal fun desktopEntry(appImagePath: String, iconPath: String): String = """
        [Desktop Entry]
        Type=Application
        Name=Amber
        Comment=Nostr event signer
        Exec=${DesktopEntryEscaping.quoteForDesktopEntry(appImagePath)} %u
        Icon=${DesktopEntryEscaping.escapeDesktopEntryString(iconPath)}
        Categories=Network;
        Terminal=false
        StartupWMClass=$WINDOW_CLASS
    """.trimIndent() + "\n"

    internal fun execTarget(entry: String): String? {
        val exec = entry.lineSequence().firstOrNull { it.startsWith("Exec=") }?.removePrefix("Exec=")?.removeSuffix(" %u") ?: return null
        return DesktopEntryEscaping.unquoteDesktopEntryArg(exec)
    }
}
