package com.greenart7c3.nostrsigner.desktop.core

import java.io.File

internal object FlatpakEnv {
    private const val FLATPAK_INFO_PATH = "/.flatpak-info"
    private const val FLATPAK_ID_ENV = "FLATPAK_ID"
    private const val XDG_RUNTIME_DIR_ENV = "XDG_RUNTIME_DIR"

    fun isFlatpak(
        flatpakId: String? = System.getenv(FLATPAK_ID_ENV),
        markerExists: Boolean = File(FLATPAK_INFO_PATH).exists(),
    ): Boolean = !flatpakId.isNullOrBlank() || markerExists

    fun flatpakId(
        env: Map<String, String> = System.getenv(),
        infoFile: File = File(FLATPAK_INFO_PATH),
    ): String? {
        env[FLATPAK_ID_ENV]?.trim()?.takeIf(::isSafeAppId)?.let { return it }
        return parseAppIdFromInfo(infoFile)
    }

    fun sharedRuntimeDir(
        env: Map<String, String> = System.getenv(),
        markerExists: Boolean = File(FLATPAK_INFO_PATH).exists(),
        infoFile: File = File(FLATPAK_INFO_PATH),
    ): File? {
        val base = env[XDG_RUNTIME_DIR_ENV]?.trim()?.takeIf { it.isNotEmpty() }?.let(::File) ?: return null
        if (!isFlatpak(env[FLATPAK_ID_ENV], markerExists)) {
            return base.takeIf { it.isDirectory && it.canWrite() }
        }
        val appId = flatpakId(env, infoFile) ?: return null
        val appDir = File(File(base, "app"), appId)
        if (!appDir.exists()) {
            appDir.mkdirs()
        }
        return appDir.takeIf { it.isDirectory && it.canWrite() }
    }

    internal fun parseAppIdFromInfo(infoFile: File): String? {
        if (!infoFile.isFile) return null
        val lines = runCatching { infoFile.readLines() }.getOrNull() ?: return null
        var inApplication = false
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.startsWith('[') && line.endsWith(']')) {
                inApplication = line.equals("[Application]", ignoreCase = true)
                continue
            }
            if (!inApplication || !line.startsWith("name=")) continue
            return line.substringAfter('=').trim().takeIf(::isSafeAppId)
        }
        return null
    }

    private fun isSafeAppId(value: String): Boolean = value.isNotEmpty() && value != "." && value != ".." && '/' !in value && '\\' !in value
}
