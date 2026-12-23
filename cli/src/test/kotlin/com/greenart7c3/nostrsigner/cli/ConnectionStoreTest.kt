package com.greenart7c3.nostrsigner.cli

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ConnectionStoreTest {
    private lateinit var directory: Path
    private lateinit var secrets: FileSecretStore

    @Before
    fun setUp() {
        directory = Files.createTempDirectory("amber-cli-store")
        secrets = FileSecretStore(directory.resolve("connection.key"))
    }

    private fun store() = ConnectionStore(directory, secrets)

    @After
    fun tearDown() {
        runCatching { directory.toFile().deleteRecursively() }
    }

    private fun connection(name: String = "amber-cli") = SavedConnection(
        clientPrivKey = "a".repeat(64),
        signerPubKey = "b".repeat(64),
        userPubKey = "c".repeat(64),
        relays = listOf("wss://relay.nip46.com/"),
        name = name,
        pairedAt = 1_700_000_000,
    )

    @Test
    fun savesReadsAndRemovesProfiles() {
        val store = store()
        assertNull(store.get("default"))

        store.put("default", connection())
        store.put("work", connection("work scripts"))

        val secondInstance = store()
        assertEquals(connection(), secondInstance.get("default"))
        assertEquals("work scripts", secondInstance.get("work")?.name)

        assertTrue(secondInstance.remove("work"))
        assertNull(store().get("work"))
        assertEquals(false, store().remove("work"))
    }

    @Test
    fun keepsTheFilePrivate() {
        val store = ConnectionStore(directory.resolve("nested"), FileSecretStore(directory.resolve("nested/connection.key")))
        store.put("default", connection())
        val file = store.path()
        assertTrue(Files.exists(file))
        val view = Files.getFileStore(file).supportsFileAttributeView("posix")
        if (view) {
            assertEquals(
                "rw-------",
                PosixFilePermissions.toString(Files.getPosixFilePermissions(file)),
            )
            assertEquals(
                "rwx------",
                PosixFilePermissions.toString(Files.getPosixFilePermissions(file.parent)),
            )
        }
    }

    @Test
    fun theFileIsEncrypted() {
        store().put("default", connection())
        val text = Files.readString(directory.resolve("connections.json"))
        assertTrue(text.startsWith("amber-cli-1:"))
        assertTrue("the client key is readable in the file", !text.contains("a".repeat(64)))
        assertTrue("the relay is readable in the file", !text.contains("wss://relay.nip46.com/"))
        assertEquals("default", store().read().profiles.keys.first())
    }

    @Test
    fun aMissingKeyIsAnError() {
        store().put("default", connection())
        val otherSecrets = FileSecretStore(directory.resolve("other.key"))
        val error = runCatching { ConnectionStore(directory, otherSecrets).read() }.exceptionOrNull()
        assertTrue(error is CliError)
        assertTrue((error as CliError).message.contains("key"))
    }

    @Test
    fun tamperingIsDetected() {
        store().put("default", connection())
        val file = directory.resolve("connections.json")
        val text = Files.readString(file)
        Files.writeString(file, text.dropLast(4))
        val error = runCatching { store().read() }.exceptionOrNull()
        assertTrue(error is CliError)
    }

    @Test
    fun aPlaintextFileIsRefused() {
        Files.writeString(directory.resolve("connections.json"), """{"profiles":{"default":{}}}""")
        val error = runCatching { store().read() }.exceptionOrNull()
        assertTrue(error is CliError)
        assertTrue((error as CliError).message.contains("not written by amber-cli"))
    }

    @Test
    fun aBrokenFileIsAnErrorNotAnEmptyStore() {
        Files.writeString(directory.resolve("connections.json"), "not json at all")
        val error = runCatching { store().get("default") }.exceptionOrNull()
        assertTrue(error is CliError)
        assertTrue((error as CliError).message.contains("connections.json"))
    }

    @Test
    fun unreadableFileShortPayloadDamagedKeyAndWrongKeyAreReported() {
        val dirAsFile = Files.createTempDirectory("amber-cli-dir-file")
        try {
            Files.createDirectory(dirAsFile.resolve("connections.json"))
            val readError = assertThrows(CliError::class.java) {
                ConnectionStore(dirAsFile, FileSecretStore(dirAsFile.resolve("connection.key"))).read()
            }
            assertTrue(readError.message.contains("could not read"))
        } finally {
            dirAsFile.toFile().deleteRecursively()
        }

        val badKeyStore = object : SecretStore {
            override val description = "bad key"

            override fun read(): ByteArray = ByteArray(16)

            override fun write(key: ByteArray) = Unit

            override fun delete() = Unit
        }
        val damagedWrite = assertThrows(CliError::class.java) {
            ConnectionStore(directory, badKeyStore).put("default", connection())
        }
        assertTrue(damagedWrite.message.contains("is damaged"))

        store().put("default", connection())
        val damagedRead = assertThrows(CliError::class.java) {
            ConnectionStore(directory, badKeyStore).read()
        }
        assertTrue(damagedRead.message.contains("is damaged"))

        val wrongKeyStore = object : SecretStore {
            override val description = "other key"

            override fun read(): ByteArray = ByteArray(32) { 0x55 }

            override fun write(key: ByteArray) = Unit

            override fun delete() = Unit
        }
        val wrongKeyError = assertThrows(CliError::class.java) {
            ConnectionStore(directory, wrongKeyStore).read()
        }
        assertTrue(wrongKeyError.message.contains("cannot be decrypted"))

        Files.writeString(directory.resolve("connections.json"), "amber-cli-1:AAAA")
        val shortError = assertThrows(CliError::class.java) { store().read() }
        assertTrue(shortError.message.contains("too short"))
    }

    @Test
    fun defaultDirectoryResolvesOverridesAndOsDefaults() {
        assertEquals(
            Paths.get("/custom/amber").toAbsolutePath(),
            ConnectionStore.defaultDirectory(env = { if (it == "AMBER_CLI_HOME") "/custom/amber" else null }, osName = "Linux", userHome = "/home/u"),
        )
        assertEquals(
            Paths.get("/xdg/amber-cli"),
            ConnectionStore.defaultDirectory(env = { if (it == "XDG_CONFIG_HOME") "/xdg" else null }, osName = "Linux", userHome = "/home/u"),
        )
        assertEquals(
            Paths.get("/home/u/.config/amber-cli"),
            ConnectionStore.defaultDirectory(env = { null }, osName = "Linux", userHome = "/home/u"),
        )
        assertEquals(
            Paths.get("C:/AppData/amber-cli"),
            ConnectionStore.defaultDirectory(env = { if (it == "APPDATA") "C:/AppData" else null }, osName = "Windows 11", userHome = "C:/Users/u"),
        )
        assertEquals(
            Paths.get("C:/Users/u/.amber-cli"),
            ConnectionStore.defaultDirectory(env = { null }, osName = "Windows 11", userHome = "C:/Users/u"),
        )
        assertTrue(ConnectionStore.defaultDirectory().toString().isNotBlank())
    }
}
