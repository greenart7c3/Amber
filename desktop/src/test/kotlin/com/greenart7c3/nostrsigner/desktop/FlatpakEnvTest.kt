package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.desktop.core.FlatpakEnv
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlatpakEnvTest {
    private fun tempDir(prefix: String): File = Files.createTempDirectory(prefix).toFile().apply { deleteOnExit() }

    @Test
    fun detectsFlatpakFromEnvOrMarkerFile() {
        assertFalse(FlatpakEnv.isFlatpak(flatpakId = null, markerExists = false))
        assertFalse(FlatpakEnv.isFlatpak(flatpakId = "   ", markerExists = false))
        assertTrue(FlatpakEnv.isFlatpak(flatpakId = "com.greenart7c3.nostrsigner.desktop", markerExists = false))
        assertTrue(FlatpakEnv.isFlatpak(flatpakId = null, markerExists = true))
    }

    @Test
    fun resolvesFlatpakIdFromEnvBeforeInfoFile() {
        val dir = tempDir("amber-flatpak-info")
        val infoFile = File(dir, "flatpak-info").apply {
            writeText("[Application]\nname=com.example.FromFile\n")
        }
        assertEquals(
            "com.greenart7c3.nostrsigner.desktop",
            FlatpakEnv.flatpakId(
                env = mapOf("FLATPAK_ID" to "com.greenart7c3.nostrsigner.desktop"),
                infoFile = infoFile,
            ),
        )
        assertEquals(
            "com.example.FromFile",
            FlatpakEnv.flatpakId(env = emptyMap(), infoFile = infoFile),
        )
    }

    @Test
    fun rejectsUnsafeAppIdsAndIgnoresOtherIniSections() {
        val dir = tempDir("amber-flatpak-unsafe")
        val infoFile = File(dir, "flatpak-info").apply {
            writeText("[Instance]\nname=wrong\n[Application]\nname=com.greenart7c3.nostrsigner.desktop\n")
        }
        assertEquals(
            "com.greenart7c3.nostrsigner.desktop",
            FlatpakEnv.flatpakId(env = mapOf("FLATPAK_ID" to "../escape"), infoFile = infoFile),
        )
        val missing = File(dir, "missing")
        assertNull(FlatpakEnv.flatpakId(env = mapOf("FLATPAK_ID" to "a/b"), infoFile = missing))
        assertNull(FlatpakEnv.parseAppIdFromInfo(missing))
    }

    @Test
    fun sharedRuntimeDirUsesAppSubdirectoryInFlatpakAndCreatesIt() {
        val runtime = tempDir("amber-xdg-runtime")
        val missingInfo = File(runtime, "no-info")
        val result = FlatpakEnv.sharedRuntimeDir(
            env = mapOf(
                "XDG_RUNTIME_DIR" to runtime.absolutePath,
                "FLATPAK_ID" to "com.greenart7c3.nostrsigner.desktop",
            ),
            markerExists = true,
            infoFile = missingInfo,
        )
        val expected = File(File(runtime, "app"), "com.greenart7c3.nostrsigner.desktop")
        assertEquals(expected, result)
        assertTrue(expected.isDirectory)
    }

    @Test
    fun sharedRuntimeDirUsesBaseRuntimeDirOutsideFlatpakAndNullWhenMissing() {
        val runtime = tempDir("amber-host-runtime")
        val missingInfo = File(runtime, "no-info")
        assertEquals(
            runtime,
            FlatpakEnv.sharedRuntimeDir(
                env = mapOf("XDG_RUNTIME_DIR" to runtime.absolutePath),
                markerExists = false,
                infoFile = missingInfo,
            ),
        )
        assertNull(
            FlatpakEnv.sharedRuntimeDir(
                env = emptyMap(),
                markerExists = false,
                infoFile = missingInfo,
            ),
        )
        assertNull(
            FlatpakEnv.sharedRuntimeDir(
                env = mapOf("XDG_RUNTIME_DIR" to runtime.absolutePath),
                markerExists = true,
                infoFile = missingInfo,
            ),
        )
    }
}
