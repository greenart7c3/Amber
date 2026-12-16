package com.greenart7c3.nostrsigner.desktop.core

import com.github.javakeyring.Keyring
import com.github.javakeyring.PasswordAccessException
import java.io.File
import java.security.SecureRandom
import java.util.Base64

interface PasswordStore {
    val description: String

    fun load(): String?

    fun store(secret: String): Boolean

    fun delete()
}

class OsCredentialStore(
    private val service: String = SERVICE,
    private val account: String = ACCOUNT,
) : PasswordStore {
    private val keyring: Keyring? by lazy {
        try {
            Keyring.create()
        } catch (e: Throwable) {
            AmberLogger.d("OsCredentialStore", "No OS credential store available: ${e.message}")
            null
        }
    }

    override val description: String = when {
        System.getProperty("os.name").lowercase().contains("mac") -> "macOS Keychain"
        System.getProperty("os.name").lowercase().contains("win") -> "Windows Credential Manager"
        else -> "Secret Service (GNOME Keyring / KWallet)"
    }

    override fun load(): String? = try {
        if (FreedesktopSecretService.isLinux()) {
            FreedesktopSecretService.getPassword(service, account)
        } else {
            keyring?.getPassword(service, account)
        }
    } catch (_: PasswordAccessException) {
        null
    } catch (e: Throwable) {
        AmberLogger.d("OsCredentialStore", "Failed to read from the credential store: ${e.message}")
        null
    }

    override fun store(secret: String): Boolean = try {
        if (FreedesktopSecretService.isLinux()) {
            FreedesktopSecretService.setPassword(service, account, secret)
            true
        } else {
            keyring?.setPassword(service, account, secret) != null
        }
    } catch (e: Throwable) {
        AmberLogger.d("OsCredentialStore", "Failed to write to the credential store: ${e.message}")
        false
    }

    override fun delete() {
        try {
            if (FreedesktopSecretService.isLinux()) {
                FreedesktopSecretService.deletePassword(service, account)
            } else {
                keyring?.deletePassword(service, account)
            }
        } catch (_: Throwable) {
        }
    }

    companion object {
        val SERVICE = "com.greenart7c3.nostrsigner" + if (BuildVariant.isDebug) ".debug" else ""
        const val ACCOUNT = "keystore-password"
    }
}

class FilePasswordStore(private val file: File) : PasswordStore {
    override val description: String = "local file (${file.name})"

    override fun load(): String? = if (file.exists()) file.readText().trim().ifBlank { null } else null

    override fun store(secret: String): Boolean {
        AppDirs.privateOutput(file).writer(Charsets.UTF_8).use { it.write(secret) }
        AppDirs.restrictToOwner(file)
        return true
    }

    override fun delete() {
        file.delete()
    }
}

object KeystorePassword {
    data class Resolved(val password: String, val source: PasswordStore)

    fun generate(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.getEncoder().withoutPadding().encodeToString(bytes)
    }

    fun resolve(
        osStore: PasswordStore,
        fileStore: PasswordStore,
        keystoreExists: Boolean,
        opens: (String) -> Boolean,
    ): Resolved {
        if (!keystoreExists) return storeFresh(osStore, fileStore)
        return fromOsStore(osStore, fileStore, opens)
            ?: fromFileStore(osStore, fileStore, opens)
            ?: throw IllegalStateException(
                "Unable to unlock the key store: no working password in the " +
                    "OS credential store or the password file. If you copied the " +
                    "data directory from another machine, also transfer the " +
                    "'${OsCredentialStore.SERVICE}' entry from its credential store.",
            )
    }

    private fun storeFresh(
        osStore: PasswordStore,
        fileStore: PasswordStore,
    ): Resolved {
        val fresh = generate()
        if (osStore.store(fresh)) {
            fileStore.delete()
            return Resolved(fresh, osStore)
        }
        fileStore.store(fresh)
        return Resolved(fresh, fileStore)
    }

    private fun fromOsStore(
        osStore: PasswordStore,
        fileStore: PasswordStore,
        opens: (String) -> Boolean,
    ): Resolved? {
        val osValue = osStore.load()?.takeIf(opens) ?: return null
        fileStore.delete()
        return Resolved(osValue, osStore)
    }

    private fun fromFileStore(
        osStore: PasswordStore,
        fileStore: PasswordStore,
        opens: (String) -> Boolean,
    ): Resolved? {
        val fileValue = fileStore.load()?.takeIf(opens) ?: return null
        return if (osStore.store(fileValue)) {
            fileStore.delete()
            Resolved(fileValue, osStore)
        } else {
            Resolved(fileValue, fileStore)
        }
    }
}
