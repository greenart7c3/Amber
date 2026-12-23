package com.greenart7c3.nostrsigner.desktop.core

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission

object SystemdCredentialUnlock {
    private const val CREDENTIALS_DIR_ENV = "CREDENTIALS_DIRECTORY"
    private const val MAX_CREDENTIAL_BYTES = 4096

    private val groupOrOtherWrite = setOf(
        PosixFilePermission.GROUP_WRITE,
        PosixFilePermission.OTHERS_WRITE,
    )

    private val groupOrOtherAny = setOf(
        PosixFilePermission.GROUP_READ,
        PosixFilePermission.GROUP_WRITE,
        PosixFilePermission.GROUP_EXECUTE,
        PosixFilePermission.OTHERS_READ,
        PosixFilePermission.OTHERS_WRITE,
        PosixFilePermission.OTHERS_EXECUTE,
    )

    sealed class Result {
        data object NotConfigured : Result()

        data object Unlocked : Result()

        data object WrongPassphrase : Result()

        data class OsSecretUnavailable(val storeDescription: String) : Result()

        data class Rejected(val reason: String) : Result()
    }

    internal fun credentialFileName(suffix: String = BuildVariant.suffix): String = "amber$suffix-passphrase"

    suspend fun tryUnlockAtStartup(
        credentialsDir: String? = System.getenv(CREDENTIALS_DIR_ENV),
        isLinux: Boolean = isLinuxPlatform(),
        fileName: String = credentialFileName(),
        unlock: suspend (CharArray) -> Boolean = PassphraseLock::unlock,
    ): Result {
        if (!isLinux || credentialsDir.isNullOrBlank()) return Result.NotConfigured
        val dirPath = validateDirectory(credentialsDir) ?: return Result.Rejected("invalid credentials directory")
        val filePath = dirPath.resolve(fileName)
        if (!Files.exists(filePath, LinkOption.NOFOLLOW_LINKS)) return Result.NotConfigured
        val fileError = validateCredentialFile(filePath)
        if (fileError != null) {
            AmberLogger.e("SystemdCredentialUnlock", "Refusing systemd credential: $fileError")
            return Result.Rejected(fileError)
        }
        return readAndUnlock(filePath, unlock)
    }

    private fun isLinuxPlatform(): Boolean {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        return os.contains("linux") || os.contains("nix") || os.contains("nux")
    }

    private fun validateDirectory(rawDir: String): Path? {
        val dir = runCatching { Path.of(rawDir) }.getOrNull() ?: return rejectDir("unparseable path")
        if (!dir.isAbsolute) return rejectDir("directory must be absolute")
        if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) return rejectDir("directory does not exist")
        if (Files.isSymbolicLink(dir)) return rejectDir("directory must not be a symlink")
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) return rejectDir("path is not a directory")
        val perms = runCatching { Files.getPosixFilePermissions(dir, LinkOption.NOFOLLOW_LINKS) }.getOrNull()
            ?: return rejectDir("could not read directory permissions")
        if (perms.any { it in groupOrOtherWrite }) return rejectDir("directory must not be group- or world-writable")
        return dir
    }

    private fun rejectDir(reason: String): Path? {
        AmberLogger.e("SystemdCredentialUnlock", "Refusing CREDENTIALS_DIRECTORY: $reason")
        return null
    }

    private fun validateCredentialFile(file: Path): String? {
        if (Files.isSymbolicLink(file)) return "credential file must not be a symlink"
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return "credential path is not a regular file"
        val perms = runCatching { Files.getPosixFilePermissions(file, LinkOption.NOFOLLOW_LINKS) }.getOrNull()
            ?: return "could not read credential file permissions"
        if (perms.any { it in groupOrOtherAny }) return "credential file must be owner-only"
        val size = runCatching { Files.size(file) }.getOrNull() ?: return "could not read credential file size"
        return when {
            size <= 0L -> "credential file is empty"
            size > MAX_CREDENTIAL_BYTES -> "credential file exceeds $MAX_CREDENTIAL_BYTES bytes"
            else -> null
        }
    }

    private suspend fun readAndUnlock(
        file: Path,
        unlock: suspend (CharArray) -> Boolean,
    ): Result {
        val raw = readBoundedBytes(file) ?: return Result.Rejected("credential file could not be read or exceeds $MAX_CREDENTIAL_BYTES bytes")
        val chars = try {
            decodePassphrase(raw)
        } finally {
            raw.fill(0)
        } ?: return Result.Rejected("credential file is empty or invalid UTF-8")
        return try {
            unlockWithChars(chars, unlock)
        } finally {
            chars.fill('\u0000')
        }
    }

    private fun readBoundedBytes(file: Path): ByteArray? = runCatching {
        val buffer = ByteArray(MAX_CREDENTIAL_BYTES + 1)
        try {
            var total = 0
            Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS).use { input ->
                while (total < buffer.size) {
                    val read = input.read(buffer, total, buffer.size - total)
                    if (read < 0) break
                    total += read
                }
            }
            if (total == 0 || total > MAX_CREDENTIAL_BYTES) null else buffer.copyOf(total)
        } finally {
            buffer.fill(0)
        }
    }.getOrNull()

    private fun decodePassphrase(raw: ByteArray): CharArray? {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val decoded = runCatching { decoder.decode(ByteBuffer.wrap(raw)) }.getOrNull() ?: return null
        val backing = decoded.array()
        return try {
            val end = trimSingleTrailingNewline(decoded, decoded.limit())
            if (end <= 0) {
                null
            } else {
                CharArray(end) { index -> decoded.get(index) }
            }
        } finally {
            backing.fill('\u0000')
        }
    }

    private fun trimSingleTrailingNewline(chars: CharSequence, length: Int): Int {
        if (length <= 0 || chars[length - 1] != '\n') return length
        val withoutLf = length - 1
        return if (withoutLf > 0 && chars[withoutLf - 1] == '\r') withoutLf - 1 else withoutLf
    }

    private suspend fun unlockWithChars(
        chars: CharArray,
        unlock: suspend (CharArray) -> Boolean,
    ): Result = try {
        if (unlock(chars)) {
            AmberLogger.i("SystemdCredentialUnlock", "Unlocked Amber using systemd credential")
            Result.Unlocked
        } else {
            AmberLogger.e("SystemdCredentialUnlock", "Systemd credential passphrase did not unlock Amber")
            Result.WrongPassphrase
        }
    } catch (e: PassphraseLock.OsSecretUnavailableException) {
        AmberLogger.e(
            "SystemdCredentialUnlock",
            "Systemd credential found, but Amber's OS unlock secret could not be read from ${e.storeDescription}; ensure your Secret Service daemon is running and unlocked",
        )
        Result.OsSecretUnavailable(e.storeDescription)
    }
}
