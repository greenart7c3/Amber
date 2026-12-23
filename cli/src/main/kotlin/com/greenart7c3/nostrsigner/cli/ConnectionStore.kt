package com.greenart7c3.nostrsigner.cli

import com.greenart7c3.nostrsigner.common.AmberJson
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.io.path.exists
import kotlinx.serialization.Serializable

@Serializable
data class SavedConnection(
    val clientPrivKey: String = "",
    val signerPubKey: String = "",
    val userPubKey: String = "",
    val relays: List<String> = emptyList(),
    val name: String = "amber-cli",
    val pairedAt: Long = 0,
    val pendingSecret: String = "",
) {
    val isPaired: Boolean
        get() = userPubKey.isNotEmpty() && signerPubKey.isNotEmpty()
}

@Serializable
data class ConnectionFile(
    val version: Int = 1,
    val profiles: Map<String, SavedConnection> = emptyMap(),
)

class ConnectionStore(
    private val directory: Path,
    private val secrets: SecretStore = SecretStore.default(directory),
) {
    private val file: Path = directory.resolve("connections.json")

    fun read(): ConnectionFile {
        if (!file.exists()) return ConnectionFile()
        return parse(readCiphertextAfterFormatMarker())
    }

    private fun readCiphertextAfterFormatMarker(): String {
        val stored = try {
            Files.readString(file).trim()
        } catch (e: Exception) {
            throw CliError("could not read $file: ${e.message}")
        }
        if (!stored.startsWith(FORMAT_MARKER)) {
            throw CliError("$file was not written by amber-cli or is corrupted. Delete it and pair again.")
        }
        return stored.removePrefix(FORMAT_MARKER)
    }

    private fun parse(encrypted: String): ConnectionFile = try {
        AmberJson.decode<ConnectionFile>(decrypt(encrypted))
    } catch (e: CliError) {
        throw e
    } catch (e: Exception) {
        throw CliError("could not read $file: ${e.message}. Delete it and pair again.")
    }

    fun get(profile: String): SavedConnection? = read().profiles[profile]

    fun put(
        profile: String,
        connection: SavedConnection,
    ) {
        val current = read()
        write(current.copy(profiles = current.profiles + (profile to connection)))
    }

    fun remove(profile: String): Boolean {
        val current = read()
        if (profile !in current.profiles) return false
        write(current.copy(profiles = current.profiles - profile))
        return true
    }

    fun path(): Path = file

    private fun write(contents: ConnectionFile) {
        createPrivateDirectory()
        val plaintext = AmberJson.encodePretty(contents)
        val temporary = Files.createTempFile(directory, ".connections", ".tmp")
        try {
            setPrivateFilePermissions(temporary)
            Files.writeString(temporary, encrypt(plaintext) + "\n")
            try {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun createPrivateDirectory() {
        Files.createDirectories(directory)
        runCatching {
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"))
        }
    }

    private fun setPrivateFilePermissions(path: Path) {
        runCatching {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"))
        }
    }

    private fun savedKeyOrNewOne(): ByteArray = secrets.read() ?: randomKey().also { secrets.write(it) }

    private fun encrypt(plaintext: String): String {
        val key = savedKeyOrNewOne()
        if (key.size != KEY_BYTES) {
            throw CliError("the connection key in ${secrets.description} is damaged; delete $file and pair again")
        }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(FORMAT_MARKER.toByteArray(Charsets.UTF_8))
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return FORMAT_MARKER + Base64.getEncoder().encodeToString(iv + ciphertext)
    }

    private fun decrypt(encoded: String): String {
        val key = secrets.read()
            ?: throw CliError(
                "the key for $file is missing from ${secrets.description}. " +
                    "Delete $file and pair again.",
            )
        if (key.size != KEY_BYTES) {
            throw CliError("the connection key in ${secrets.description} is damaged; delete $file and pair again")
        }
        val blob = try {
            Base64.getDecoder().decode(encoded)
        } catch (e: Exception) {
            throw CliError("$file is corrupted: ${e.message}. Delete it and pair again.")
        }
        if (blob.size <= IV_BYTES) {
            throw CliError("$file is corrupted (too short). Delete it and pair again.")
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(TAG_BITS, blob, 0, IV_BYTES),
        )
        cipher.updateAAD(FORMAT_MARKER.toByteArray(Charsets.UTF_8))
        val plaintext = try {
            cipher.doFinal(blob, IV_BYTES, blob.size - IV_BYTES)
        } catch (_: Exception) {
            throw CliError(
                "$file cannot be decrypted with the key in ${secrets.description} " +
                    "(the key changed or the file was tampered with). Delete it and pair again.",
            )
        }
        return plaintext.toString(Charsets.UTF_8)
    }

    companion object {
        private const val FORMAT_MARKER = "amber-cli-1:"
        private const val KEY_BYTES = 32
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128

        private val random = SecureRandom()

        private fun randomKey(): ByteArray = ByteArray(KEY_BYTES).also { random.nextBytes(it) }

        fun defaultDirectory(): Path = defaultDirectory(
            env = { System.getenv(it) },
            osName = System.getProperty("os.name"),
            userHome = System.getProperty("user.home"),
        )

        internal fun defaultDirectory(
            env: (String) -> String?,
            osName: String,
            userHome: String,
        ): Path {
            val override = env("AMBER_CLI_HOME")
            if (!override.isNullOrBlank()) return Paths.get(override).toAbsolutePath()
            val windows = osName.lowercase().contains("win")
            val configHome = env(if (windows) "APPDATA" else "XDG_CONFIG_HOME")
            if (!configHome.isNullOrBlank()) return Paths.get(configHome, "amber-cli")
            return if (windows) Paths.get(userHome, ".amber-cli") else Paths.get(userHome, ".config", "amber-cli")
        }
    }
}
