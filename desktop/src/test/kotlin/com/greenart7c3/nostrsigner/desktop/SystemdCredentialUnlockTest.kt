package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.SystemdCredentialUnlock
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SystemdCredentialUnlockTest {
    private lateinit var tempRoot: Path
    private lateinit var credDir: Path

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("amber-systemd-cred-test")
        credDir = Files.createDirectory(tempRoot.resolve("creds"))
        Files.setPosixFilePermissions(credDir, PosixFilePermissions.fromString("r-x------"))
    }

    @After
    fun tearDown() {
        runCatching { Files.setPosixFilePermissions(credDir, PosixFilePermissions.fromString("rwx------")) }
        tempRoot.toFile().deleteRecursively()
    }

    private fun writeCredFile(bytes: ByteArray, mode: String = "r--------"): Path {
        Files.setPosixFilePermissions(credDir, PosixFilePermissions.fromString("rwx------"))
        val file = credDir.resolve("amber-passphrase")
        Files.deleteIfExists(file)
        Files.write(file, bytes)
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString(mode))
        Files.setPosixFilePermissions(credDir, PosixFilePermissions.fromString("r-x------"))
        return file
    }

    @Test
    fun returnsNotConfiguredOnNonLinuxOrMissingDirectoryOrMissingFile() = runBlocking {
        assertEquals(
            SystemdCredentialUnlock.Result.NotConfigured,
            SystemdCredentialUnlock.tryUnlockAtStartup(credentialsDir = credDir.toString(), isLinux = false, fileName = "amber-passphrase"),
        )
        assertEquals(
            SystemdCredentialUnlock.Result.NotConfigured,
            SystemdCredentialUnlock.tryUnlockAtStartup(credentialsDir = null, isLinux = true, fileName = "amber-passphrase"),
        )
        assertEquals(
            SystemdCredentialUnlock.Result.NotConfigured,
            SystemdCredentialUnlock.tryUnlockAtStartup(credentialsDir = credDir.toString(), isLinux = true, fileName = "amber-passphrase"),
        )
    }

    @Test
    fun unlocksWithValidUtf8WithAndWithoutTrailingNewlinesAndWipesBuffer() = runBlocking {
        val inputs = listOf(
            "secret-passphrase-123" to "secret-passphrase-123",
            "secret-passphrase-123\n" to "secret-passphrase-123",
            "secret-passphrase-123\r\n" to "secret-passphrase-123",
            "café-ünlock-🔑\n" to "café-ünlock-🔑",
        )
        inputs.forEach { (raw, expected) ->
            writeCredFile(raw.toByteArray(Charsets.UTF_8))
            var seen = ""
            var capturedRef: CharArray? = null
            val result = SystemdCredentialUnlock.tryUnlockAtStartup(
                credentialsDir = credDir.toString(),
                isLinux = true,
                fileName = "amber-passphrase",
            ) { chars ->
                seen = String(chars)
                capturedRef = chars
                true
            }
            assertEquals(SystemdCredentialUnlock.Result.Unlocked, result)
            assertEquals(expected, seen)
            assertTrue(capturedRef!!.all { it == '\u0000' })
        }
    }

    @Test
    fun reportsWrongPassphraseAndOsSecretUnavailable() = runBlocking {
        writeCredFile("wrong-passphrase-123\n".toByteArray(Charsets.UTF_8))
        val wrong = SystemdCredentialUnlock.tryUnlockAtStartup(
            credentialsDir = credDir.toString(),
            isLinux = true,
            fileName = "amber-passphrase",
        ) { false }
        assertEquals(SystemdCredentialUnlock.Result.WrongPassphrase, wrong)

        val missingSecret = SystemdCredentialUnlock.tryUnlockAtStartup(
            credentialsDir = credDir.toString(),
            isLinux = true,
            fileName = "amber-passphrase",
        ) { throw PassphraseLock.OsSecretUnavailableException("Secret Service") }
        assertEquals(SystemdCredentialUnlock.Result.OsSecretUnavailable("Secret Service"), missingSecret)
    }

    @Test
    fun rejectsUnsafeCredentialsDirectories() = runBlocking {
        val relative = SystemdCredentialUnlock.tryUnlockAtStartup(
            credentialsDir = "relative/creds",
            isLinux = true,
            fileName = "amber-passphrase",
        )
        assertTrue(relative is SystemdCredentialUnlock.Result.Rejected)

        val missing = SystemdCredentialUnlock.tryUnlockAtStartup(
            credentialsDir = tempRoot.resolve("does-not-exist").toString(),
            isLinux = true,
            fileName = "amber-passphrase",
        )
        assertTrue(missing is SystemdCredentialUnlock.Result.Rejected)

        val symlinkDir = Files.createSymbolicLink(tempRoot.resolve("symlink-dir"), credDir)
        val fromSymlinkDir = SystemdCredentialUnlock.tryUnlockAtStartup(
            credentialsDir = symlinkDir.toString(),
            isLinux = true,
            fileName = "amber-passphrase",
        )
        assertTrue(fromSymlinkDir is SystemdCredentialUnlock.Result.Rejected)

        writeCredFile("secret-passphrase-123".toByteArray(Charsets.UTF_8))
        Files.setPosixFilePermissions(credDir, PosixFilePermissions.fromString("rwxrwx---"))
        val groupWritable = SystemdCredentialUnlock.tryUnlockAtStartup(
            credentialsDir = credDir.toString(),
            isLinux = true,
            fileName = "amber-passphrase",
        )
        assertTrue(groupWritable is SystemdCredentialUnlock.Result.Rejected)
    }

    private suspend fun assertRejected(): Unit = assertTrue(
        SystemdCredentialUnlock.tryUnlockAtStartup(
            credentialsDir = credDir.toString(),
            isLinux = true,
            fileName = "amber-passphrase",
        ) is SystemdCredentialUnlock.Result.Rejected,
    )

    @Test
    fun rejectsUnsafeOrMalformedCredentialFiles() = runBlocking {
        val target = Files.write(tempRoot.resolve("outside"), "secret-passphrase-123".toByteArray(Charsets.UTF_8))
        Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("r--------"))
        Files.setPosixFilePermissions(credDir, PosixFilePermissions.fromString("rwx------"))
        Files.createSymbolicLink(credDir.resolve("amber-passphrase"), target)
        Files.setPosixFilePermissions(credDir, PosixFilePermissions.fromString("r-x------"))
        assertRejected()

        Files.setPosixFilePermissions(credDir, PosixFilePermissions.fromString("rwx------"))
        Files.delete(credDir.resolve("amber-passphrase"))

        writeCredFile("secret-passphrase-123".toByteArray(Charsets.UTF_8), mode = "rw-r-----")
        assertRejected()

        writeCredFile(ByteArray(0))
        assertRejected()

        writeCredFile("\n".toByteArray(Charsets.UTF_8))
        assertRejected()

        writeCredFile(ByteArray(4097) { 'a'.code.toByte() })
        assertRejected()

        writeCredFile(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x80.toByte()))
        assertRejected()
    }
}
