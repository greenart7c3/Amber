package com.greenart7c3.nostrsigner.cli

import com.github.javakeyring.PasswordAccessException
import java.nio.file.Files
import java.nio.file.Path
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class PinnedSecretStoreTest {
    private class FakeKeyring : SecretStore {
        var key: ByteArray? = null
        override val description = "the fake credential store"

        override fun read(): ByteArray? = key

        override fun write(key: ByteArray) {
            this.key = key
        }

        override fun delete() {
            key = null
        }
    }

    private lateinit var directory: Path
    private val keyring = FakeKeyring()
    private var keyringRunning = false
    private val environment = mutableMapOf<String, String>()
    private val key = ByteArray(32) { it.toByte() }

    @Before
    fun setUp() {
        directory = Files.createTempDirectory("amber-cli-keystore")
    }

    @After
    fun tearDown() {
        directory.toFile().deleteRecursively()
    }

    private fun freshStorePerRun(): SecretStore = PinnedSecretStore(directory, { environment[it] }) { keyring.takeIf { keyringRunning } }

    @Test
    fun aKeyFileStoreKeepsItsKeyWhenACredentialStoreStarts() {
        freshStorePerRun().write(key)
        assertTrue(Files.exists(directory.resolve("connection.key")))

        keyringRunning = true
        assertArrayEquals(key, freshStorePerRun().read())
        assertEquals(null, keyring.key)
    }

    @Test
    fun aCredentialStoreThatGoesAwayIsReportedNotTreatedAsMissing() {
        keyringRunning = true
        freshStorePerRun().write(key)
        assertArrayEquals(key, keyring.key)

        keyringRunning = false
        try {
            freshStorePerRun().read()
            fail("expected the unreachable credential store to be reported")
        } catch (e: CliError) {
            assertTrue(e.message, e.message.contains("OS credential store"))
            assertTrue(e.message, e.message.contains(SecretStore.KEY_STORE_ENV))
        }

        keyringRunning = true
        assertArrayEquals(key, freshStorePerRun().read())
    }

    @Test
    fun aStoreFromBeforeTheMarkerKeepsItsKeyFile() {
        FileSecretStore(directory.resolve("connection.key")).write(key)
        keyringRunning = true
        assertArrayEquals(key, freshStorePerRun().read())
        assertEquals("file", Files.readString(directory.resolve("key-store")).trim())
    }

    @Test
    fun theEnvironmentPicksTheBackendAndLaterRunsWithoutItStayOnIt() {
        keyringRunning = true
        environment[SecretStore.KEY_STORE_ENV] = "file"
        freshStorePerRun().write(key)
        assertTrue(Files.exists(directory.resolve("connection.key")))
        assertEquals(null, keyring.key)

        environment.clear()
        assertArrayEquals(key, freshStorePerRun().read())
    }

    @Test
    fun anUnknownBackendIsAUsageError() {
        environment[SecretStore.KEY_STORE_ENV] = "vault"
        try {
            freshStorePerRun().read()
            fail("expected a usage error")
        } catch (e: CliError) {
            assertEquals(Exit.USAGE, e.code)
        }
    }

    @Test
    fun pinnedStoreDescriptionDeleteAndLegacyConnectionsMarkerWork() {
        val fileStore = freshStorePerRun()
        fileStore.write(key)
        assertTrue(fileStore.description.contains("connection.key"))
        fileStore.delete()
        assertFalse(Files.exists(directory.resolve("connection.key")))
        assertFalse(Files.exists(directory.resolve("key-store")))

        Files.writeString(directory.resolve("connections.json"), "amber-cli-1:stub")
        keyringRunning = true
        keyring.key = key
        val legacyKeyring = freshStorePerRun()
        assertEquals("the fake credential store", legacyKeyring.description)
        assertArrayEquals(key, legacyKeyring.read())
        assertEquals("keyring", Files.readString(directory.resolve("key-store")).trim())
    }

    @Test
    fun fileSecretStoreReportsCorruptBase64AndDeletesCleanly() {
        val file = directory.resolve("bad.key")
        val store = FileSecretStore(file)
        assertNull(store.read())
        Files.writeString(file, "%%%not-base64%%%")
        assertThrows(CliError::class.java) { store.read() }
        store.delete()
        assertFalse(Files.exists(file))
        assertTrue(SecretStore.default(directory) is PinnedSecretStore)
    }

    @Test
    fun keyringSecretStoreCoversNonLinuxBackendPaths() {
        val unavailable = KeyringSecretStore("svc", "acct", isLinux = { false }, createKeyring = { null })
        assertFalse(unavailable.works())
        assertThrows(CliError::class.java) { unavailable.read() }
        assertThrows(CliError::class.java) { unavailable.write(key) }
        unavailable.delete()

        val map = mutableMapOf<String, String>()
        var failMode = 0
        val fakeAccess = object : KeyringAccess {
            override fun getPassword(service: String, account: String): String {
                if (failMode == 1) throw RuntimeException("backend broken")
                return map["$service|$account"] ?: throw PasswordAccessException("missing")
            }

            override fun setPassword(service: String, account: String, password: String) {
                if (failMode == 2) throw RuntimeException("write failed")
                map["$service|$account"] = password
            }

            override fun deletePassword(service: String, account: String) {
                map.remove("$service|$account")
            }
        }
        val store = KeyringSecretStore("svc", "acct", isLinux = { false }, createKeyring = { fakeAccess })
        assertTrue(store.works())
        assertNull(store.read())

        store.write(key)
        assertTrue(store.works())
        assertArrayEquals(key, store.read())

        failMode = 1
        assertFalse(store.works())
        assertThrows(CliError::class.java) { store.read() }

        failMode = 2
        assertThrows(CliError::class.java) { store.write(key) }

        failMode = 0
        store.delete()
        assertNull(store.read())
    }
}
