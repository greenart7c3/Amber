package com.greenart7c3.nostrsigner.cli

import com.github.javakeyring.Keyring
import com.github.javakeyring.PasswordAccessException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

interface SecretStore {
    val description: String

    fun read(): ByteArray?

    fun write(key: ByteArray)

    fun delete()

    companion object {
        const val KEY_STORE_ENV = "AMBER_CLI_KEY_STORE"

        fun default(
            directory: Path,
            env: (String) -> String? = { System.getenv(it) },
        ): SecretStore = PinnedSecretStore(directory, env) { KeyringSecretStore().takeIf { it.works() } }
    }
}

class PinnedSecretStore(
    private val directory: Path,
    private val env: (String) -> String?,
    private val keyring: () -> SecretStore?,
) : SecretStore {
    private val marker = directory.resolve("key-store")
    private val keyFile = directory.resolve("connection.key")
    private val workingKeyring by lazy { keyring() }
    private val chosen by lazy { explicit() ?: recorded() ?: backendOfStoreFromBeforeMarker() ?: if (workingKeyring != null) KEYRING else FILE }
    private val backend: SecretStore by lazy {
        if (chosen == FILE) {
            FileSecretStore(keyFile)
        } else {
            workingKeyring ?: throw CliError(
                "the key for ${directory.resolve("connections.json")} is in the OS credential store, " +
                    "which this session cannot reach (is a Secret Service running?). Run amber where it is " +
                    "available, or set ${SecretStore.KEY_STORE_ENV}=file to use a key file instead (and pair again).",
            )
        }
    }

    override val description: String
        get() = backend.description

    override fun read(): ByteArray? = backend.read()?.also { pin() }

    override fun write(key: ByteArray) {
        backend.write(key)
        pin()
    }

    override fun delete() {
        backend.delete()
        Files.deleteIfExists(marker)
    }

    private fun explicit(): String? {
        val value = env(SecretStore.KEY_STORE_ENV)?.trim()?.lowercase()?.ifEmpty { null } ?: return null
        if (value != FILE && value != KEYRING) {
            throw CliError("${SecretStore.KEY_STORE_ENV} must be \"file\" or \"keyring\", not \"$value\"", Exit.USAGE)
        }
        return value
    }

    private fun recorded(): String? = runCatching { Files.readString(marker).trim() }.getOrNull()?.takeIf { it == FILE || it == KEYRING }

    private fun backendOfStoreFromBeforeMarker(): String? = when {
        Files.exists(keyFile) -> FILE
        Files.exists(directory.resolve("connections.json")) -> KEYRING
        else -> null
    }

    private fun pin() {
        if (recorded() == chosen) return
        Files.createDirectories(directory)
        Files.writeString(marker, chosen + "\n")
        runCatching { Files.setPosixFilePermissions(marker, PosixFilePermissions.fromString("rw-------")) }
    }

    private companion object {
        const val FILE = "file"
        const val KEYRING = "keyring"
    }
}

@Volatile
internal var keyringTimeoutSeconds: Long = 120

private fun keyringTimeoutError(seconds: Long, what: String): CliError = CliError(
    "the OS credential store did not answer within ${seconds}s while $what. It may be locked: " +
        "unlock it (your login keyring) and run the command again, or set ${SecretStore.KEY_STORE_ENV}=file " +
        "to keep the key in a file instead (and pair again).",
    Exit.TIMEOUT,
)

internal fun <T> withKeyringTimeout(
    seconds: Long,
    what: String,
    block: () -> T,
): T {
    val task = FutureTask(block)
    Thread(task, "amber-cli-keyring").apply { isDaemon = true }.start()
    return try {
        task.get(seconds, TimeUnit.SECONDS)
    } catch (_: TimeoutException) {
        task.cancel(true)
        throw keyringTimeoutError(seconds, what)
    } catch (e: ExecutionException) {
        val cause = e.cause ?: e
        throw if (cause is SecretServiceTimeoutException) keyringTimeoutError(seconds, what) else cause
    }
}

internal interface KeyringAccess {
    fun getPassword(service: String, account: String): String

    fun setPassword(service: String, account: String, password: String)

    fun deletePassword(service: String, account: String)
}

private class JavaKeyringAccess(
    private val delegate: Keyring,
) : KeyringAccess {
    override fun getPassword(service: String, account: String): String = delegate.getPassword(service, account)

    override fun setPassword(service: String, account: String, password: String) = delegate.setPassword(service, account, password)

    override fun deletePassword(service: String, account: String) = delegate.deletePassword(service, account)
}

class KeyringSecretStore internal constructor(
    private val service: String,
    private val account: String,
    private val isLinux: () -> Boolean,
    private val createKeyring: () -> KeyringAccess?,
) : SecretStore {
    constructor(
        service: String = "amber-cli",
        account: String = "connections-key",
    ) : this(
        service = service,
        account = account,
        isLinux = FreedesktopSecretService::isLinux,
        createKeyring = { runCatching { JavaKeyringAccess(Keyring.create()) }.getOrNull() },
    )

    override val description: String = "the OS credential store"

    @Suppress("NoComments")
    // Opening the freedesktop backend already unlocks the collection, which is where a locked keyring prompts.
    private val keyring: KeyringAccess? by lazy {
        withKeyringTimeout(keyringTimeoutSeconds, "opening it") { createKeyring() }
    }

    @Suppress("NoComments")
    fun works(): Boolean {
        if (isLinux()) {
            val timeoutMs = TimeUnit.SECONDS.toMillis(keyringTimeoutSeconds)
            return withKeyringTimeout(keyringTimeoutSeconds, "checking it") {
                try {
                    FreedesktopSecretService.getPassword(service, account, timeoutMs)
                    true
                } catch (e: SecretServiceTimeoutException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
            }
        }
        val ring = keyring ?: return false
        return withKeyringTimeout(keyringTimeoutSeconds, "checking it") {
            try {
                ring.getPassword(service, account)
                true
            } catch (_: PasswordAccessException) {
                // java-keyring reports a missing entry this way: the backend answered, no key is saved yet.
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    override fun read(): ByteArray? {
        val timeoutMs = TimeUnit.SECONDS.toMillis(keyringTimeoutSeconds)
        val stored = withKeyringTimeout(keyringTimeoutSeconds, "reading the connection key") {
            readStoredPassword(timeoutMs)
        } ?: return null
        return Base64.getDecoder().decode(stored)
    }

    override fun write(key: ByteArray) {
        val encoded = Base64.getEncoder().encodeToString(key)
        val timeoutMs = TimeUnit.SECONDS.toMillis(keyringTimeoutSeconds)
        withKeyringTimeout(keyringTimeoutSeconds, "saving the connection key") {
            writeStoredPassword(encoded, timeoutMs)
        }
    }

    override fun delete() {
        val timeoutMs = TimeUnit.SECONDS.toMillis(keyringTimeoutSeconds)
        runCatching {
            withKeyringTimeout(keyringTimeoutSeconds, "deleting the connection key") {
                if (isLinux()) {
                    FreedesktopSecretService.deletePassword(service, account, timeoutMs)
                } else {
                    keyring?.deletePassword(service, account)
                }
            }
        }
    }

    private fun readStoredPassword(timeoutMs: Long): String? = try {
        if (isLinux()) {
            FreedesktopSecretService.getPassword(service, account, timeoutMs)
        } else {
            requireKeyring().getPassword(service, account)
        }
    } catch (_: PasswordAccessException) {
        null
    } catch (e: Exception) {
        if (e is CliError || e is SecretServiceTimeoutException) throw e
        throw CliError("could not read the connection key from the OS credential store: ${e.message}")
    }

    private fun writeStoredPassword(encoded: String, timeoutMs: Long) {
        try {
            if (isLinux()) {
                FreedesktopSecretService.setPassword(service, account, encoded, timeoutMs)
            } else {
                requireKeyring().setPassword(service, account, encoded)
            }
        } catch (e: Exception) {
            if (e is CliError || e is SecretServiceTimeoutException) throw e
            throw CliError("could not save the connection key to the OS credential store: ${e.message}")
        }
    }

    private fun requireKeyring(): KeyringAccess = keyring ?: throw CliError("the OS credential store is not available")
}

class FileSecretStore(
    private val file: Path,
) : SecretStore {
    override val description: String = "the key file $file"

    override fun read(): ByteArray? {
        if (!Files.exists(file)) return null
        return try {
            Base64.getDecoder().decode(Files.readString(file).trim())
        } catch (e: Exception) {
            throw CliError("could not read the connection key $file: ${e.message}")
        }
    }

    override fun write(key: ByteArray) {
        Files.createDirectories(file.parent)
        runCatching { Files.setPosixFilePermissions(file.parent, PosixFilePermissions.fromString("rwx------")) }
        Files.writeString(file, Base64.getEncoder().encodeToString(key))
        runCatching { Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------")) }
    }

    override fun delete() {
        Files.deleteIfExists(file)
    }
}
