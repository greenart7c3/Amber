package com.greenart7c3.nostrsigner.desktop.core

import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions

object AppDirs {
    val dataDir: File by lazy {
        val os = System.getProperty("os.name").lowercase()
        val home = System.getProperty("user.home")
        val dir = when {
            os.contains("win") -> File(System.getenv("APPDATA") ?: "$home\\AppData\\Roaming", BuildVariant.appName)
            os.contains("mac") -> File(home, "Library/Application Support/${BuildVariant.appName}")
            else -> File(System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: "$home/.local/share", "amber${BuildVariant.suffix}")
        }
        dir.mkdirs()
        restrictToOwner(dir)
        dir
    }

    fun accountDir(npub: String): File = File(dataDir, npub).apply {
        mkdirs()
        restrictToOwner(this)
    }

    fun restrictToOwner(file: File) {
        file.setReadable(false, false)
        file.setWritable(false, false)
        file.setExecutable(false, false)
        file.setReadable(true, true)
        file.setWritable(true, true)
        if (file.isDirectory) {
            file.setExecutable(true, true)
        }
    }

    fun privateOutput(file: File): OutputStream {
        if (System.getProperty("os.name").lowercase().contains("win")) {
            return file.outputStream()
        }
        val ownerOnly = PosixFilePermissions.asFileAttribute(
            setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
        )
        try {
            Files.createFile(file.toPath(), ownerOnly)
        } catch (_: FileAlreadyExistsException) {
        } catch (_: UnsupportedOperationException) {
        }
        return Files.newOutputStream(
            file.toPath(),
            StandardOpenOption.WRITE,
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
        )
    }

    fun writeAtomically(file: File, bytes: ByteArray) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.delete()
        openPrivateChannel(tmp).use { channel ->
            val buffer = ByteBuffer.wrap(bytes)
            while (buffer.hasRemaining()) channel.write(buffer)
            channel.force(true)
        }
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        syncDirectory(file.parentFile)
        restrictToOwner(file)
    }

    fun quarantine(file: File): File? {
        val stamp = System.currentTimeMillis()
        val target = generateSequence(0) { it + 1 }
            .map { n -> File(file.parentFile, "${file.name}.corrupt-$stamp" + if (n == 0) "" else "-$n") }
            .first { !it.exists() }
        return runCatching { Files.move(file.toPath(), target.toPath()) }.map { target }.getOrNull()
    }

    private fun openPrivateChannel(file: File): FileChannel {
        val options = setOf(StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)
        if (System.getProperty("os.name").lowercase().contains("win")) {
            return FileChannel.open(file.toPath(), options)
        }
        val ownerOnly = PosixFilePermissions.asFileAttribute(
            setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
        )
        return FileChannel.open(file.toPath(), options, ownerOnly)
    }

    @Suppress("NoComments")
    private fun syncDirectory(dir: File) {
        // Windows cannot open a directory as a channel; NTFS journals the rename.
        runCatching { FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) } }
    }
}
