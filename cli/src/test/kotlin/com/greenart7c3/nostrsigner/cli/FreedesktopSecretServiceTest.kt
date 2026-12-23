package com.greenart7c3.nostrsigner.cli

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.types.Variant
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class FreedesktopSecretServiceTest {
    private var bus: Process? = null
    private var busConfig: File? = null
    private var daemonConnection: DBusConnection? = null
    private var busAddress: String = ""
    private var savedKeyringTimeoutSeconds: Long = 120

    private data class StoredItem(
        val path: String,
        var label: String,
        var attributes: Map<String, String>,
        var secret: ByteArray,
    )

    private class FakeSecretDaemon(private val conn: DBusConnection) {
        val items = ConcurrentHashMap<String, StoredItem>()
        val closedSessions = AtomicInteger(0)
        val hasDefaultCollection = AtomicBoolean(true)
        val requireUnlockPrompt = AtomicBoolean(false)
        val dismissUnlockPrompt = AtomicBoolean(false)
        val stallPrompt = AtomicBoolean(false)
        val refuseUnlockSilently = AtomicBoolean(false)
        val refuseCreateSilently = AtomicBoolean(false)
        val requireCreatePrompt = AtomicBoolean(false)
        val promptShown = AtomicReference(CountDownLatch(1))
        val promptDismissedByClient = AtomicReference(CountDownLatch(1))
        val lastPromptPath = AtomicReference<String?>(null)
        private val nextSession = AtomicInteger(1)
        private val nextItem = AtomicInteger(1)
        private val nextPrompt = AtomicInteger(1)

        private val service = object : SecretServiceProxy {
            override fun openSession(algorithm: String, input: Variant<*>): SecretPair<Variant<*>, DBusPath> {
                val path = "/org/freedesktop/secrets/session/s${nextSession.getAndIncrement()}"
                conn.exportObject(path, FakeSession(path))
                return SecretPair(Variant(""), DBusPath(path))
            }

            override fun unlock(objects: List<DBusPath>): SecretPair<List<DBusPath>, DBusPath> {
                if (refuseUnlockSilently.get()) return SecretPair(emptyList(), DBusPath("/"))
                if (!requireUnlockPrompt.get()) return SecretPair(objects, DBusPath("/"))
                val promptPath = "/org/freedesktop/secrets/prompt/p${nextPrompt.getAndIncrement()}"
                conn.exportObject(promptPath, FakePrompt(promptPath, dismissUnlockPrompt.get()))
                return SecretPair(emptyList(), DBusPath(promptPath))
            }

            override fun readAlias(name: String): DBusPath = if (name == "default" && hasDefaultCollection.get()) {
                DBusPath(COLLECTION_PATH)
            } else {
                DBusPath("/")
            }

            override fun getObjectPath() = SERVICE_PATH
        }

        private val collection = object : SecretCollectionProxy {
            override fun searchItems(attributes: Map<String, String>): List<DBusPath> = items.values
                .filter { item -> attributes.all { (k, v) -> item.attributes[k] == v } }
                .map { DBusPath(it.path) }

            override fun createItem(
                properties: Map<String, Variant<*>>,
                secret: SecretStruct,
                replace: Boolean,
            ): SecretPair<DBusPath, DBusPath> {
                if (refuseCreateSilently.get()) return SecretPair(DBusPath("/"), DBusPath("/"))
                val label = properties["org.freedesktop.Secret.Item.Label"]?.value as? String ?: ""

                @Suppress("UNCHECKED_CAST")
                val attrs = (properties["org.freedesktop.Secret.Item.Attributes"]?.value as? Map<String, String>).orEmpty()
                val existing = if (replace) items.values.firstOrNull { it.attributes == attrs } else null
                val path = existing?.path ?: "$COLLECTION_PATH/${nextItem.getAndIncrement()}"
                val stored = StoredItem(path, label, attrs, secret.value.copyOf())
                items[path] = stored
                if (existing == null) conn.exportObject(path, FakeItem(path))
                if (requireCreatePrompt.get()) {
                    val promptPath = "/org/freedesktop/secrets/prompt/p${nextPrompt.getAndIncrement()}"
                    conn.exportObject(promptPath, FakePrompt(promptPath, dismissed = false))
                    return SecretPair(DBusPath("/"), DBusPath(promptPath))
                }
                return SecretPair(DBusPath(path), DBusPath("/"))
            }

            override fun getObjectPath() = COLLECTION_PATH
        }

        private inner class FakeSession(private val path: String) : SecretSessionProxy {
            override fun close() {
                closedSessions.incrementAndGet()
            }

            override fun getObjectPath() = path
        }

        private inner class FakeItem(private val path: String) : SecretItemProxy {
            override fun getSecret(session: DBusPath): SecretStruct {
                val stored = items[path] ?: error("Item deleted: $path")
                return SecretStruct(session, ByteArray(0), stored.secret.copyOf(), "text/plain; charset=utf8")
            }

            override fun delete(): DBusPath {
                items.remove(path)
                return DBusPath("/")
            }

            override fun getObjectPath() = path
        }

        private inner class FakePrompt(
            private val path: String,
            private val dismissed: Boolean,
        ) : SecretPromptProxy {
            override fun prompt(windowId: String) {
                lastPromptPath.set(path)
                promptShown.get().countDown()
                if (stallPrompt.get()) return
                if (!dismissed) requireUnlockPrompt.set(false)
                conn.sendMessage(SecretPromptProxy.Completed(path, dismissed, Variant("")))
            }

            override fun dismiss() {
                promptDismissedByClient.get().countDown()
            }

            override fun getObjectPath() = path
        }

        fun completePrompt(path: String, dismissed: Boolean) {
            if (!dismissed) requireUnlockPrompt.set(false)
            conn.sendMessage(SecretPromptProxy.Completed(path, dismissed, Variant("")))
        }

        fun export() {
            conn.requestBusName("org.freedesktop.secrets")
            conn.exportObject(SERVICE_PATH, service)
            conn.exportObject(COLLECTION_PATH, collection)
        }

        companion object {
            const val SERVICE_PATH = "/org/freedesktop/secrets"
            const val COLLECTION_PATH = "/org/freedesktop/secrets/collection/login"
        }
    }

    @Before
    fun startBus() {
        assumeTrue(FreedesktopSecretService.isLinux())
        savedKeyringTimeoutSeconds = keyringTimeoutSeconds
        keyringTimeoutSeconds = 10
        val config = Files.createTempFile("amber-dbus-test", ".conf").toFile()
        config.writeText(
            """
            <!DOCTYPE busconfig PUBLIC "-//freedesktop//DTD D-Bus Bus Configuration 1.0//EN"
             "http://www.freedesktop.org/standards/dbus/1.0/busconfig.dtd">
            <busconfig>
              <type>session</type>
              <listen>unix:tmpdir=/tmp</listen>
              <policy context="default">
                <allow send_destination="*" eavesdrop="true"/>
                <allow eavesdrop="true"/>
                <allow own="*"/>
              </policy>
            </busconfig>
            """.trimIndent(),
        )
        busConfig = config
        val process = runCatching {
            ProcessBuilder("dbus-daemon", "--config-file=${config.absolutePath}", "--nofork", "--print-address").start()
        }.getOrNull()
        assumeTrue("dbus-daemon not installed", process != null)
        bus = process
        val address = process!!.inputStream.bufferedReader().readLine()
        assumeTrue("dbus-daemon did not start", !address.isNullOrBlank())
        busAddress = address
        FreedesktopSecretService.busAddress = address
        FreedesktopSecretService.promptTimeoutMs = 5_000L
    }

    @After
    fun stopBus() {
        keyringTimeoutSeconds = savedKeyringTimeoutSeconds
        FreedesktopSecretService.closeConnection()
        FreedesktopSecretService.busAddress = null
        FreedesktopSecretService.promptTimeoutMs = 120_000L
        daemonConnection?.close()
        bus?.destroy()
        busConfig?.delete()
    }

    private fun startFakeDaemon(): FakeSecretDaemon {
        val conn = DBusConnectionBuilder.forAddress(busAddress).withShared(false).build()
        daemonConnection = conn
        return FakeSecretDaemon(conn).also { it.export() }
    }

    @Test
    fun keyringSecretStoreAndPinnedStoreWorkOverDbusSecretService() {
        val daemon = startFakeDaemon()
        val store = KeyringSecretStore()
        assertTrue(store.works())
        assertNull(store.read())

        val key = ByteArray(32) { (it + 1).toByte() }
        store.write(key)
        assertArrayEquals(key, store.read())

        val stored = daemon.items.values.single()
        assertEquals("amber-cli|connections-key", stored.label)
        assertEquals(mapOf("service" to "amber-cli", "account" to "connections-key"), stored.attributes)

        val dir = Files.createTempDirectory("amber-cli-keyring-test")
        try {
            val pinned = SecretStore.default(dir) { null }
            assertArrayEquals(key, pinned.read())
            assertEquals("keyring", Files.readString(dir.resolve("key-store")).trim())
            assertFalse(Files.exists(dir.resolve("connection.key")))
            pinned.delete()
            assertNull(store.read())
        } finally {
            dir.toFile().deleteRecursively()
        }
        assertTrue(daemon.closedSessions.get() >= 5)
    }

    @Test
    fun lockedCollectionUnlocksViaPromptAndDismissedPromptFailsWithCliError() {
        val daemon = startFakeDaemon()
        daemon.requireUnlockPrompt.set(true)
        daemon.dismissUnlockPrompt.set(false)

        val store = KeyringSecretStore()
        val key = byteArrayOf(7, 8, 9, 10)
        store.write(key)
        assertArrayEquals(key, store.read())

        daemon.requireUnlockPrompt.set(true)
        daemon.dismissUnlockPrompt.set(true)
        assertThrows(CliError::class.java) { store.read() }
        assertThrows(CliError::class.java) { store.write(key) }
    }

    @Test
    fun spoofedPromptCompletedSignalFromAnotherConnectionIsIgnored() {
        val daemon = startFakeDaemon()
        daemon.requireUnlockPrompt.set(true)
        daemon.stallPrompt.set(true)

        val attacker = DBusConnectionBuilder.forAddress(busAddress).withShared(false).build()
        assertFalse(attacker.uniqueName == daemonConnection!!.uniqueName)
        val result = AtomicReference<Throwable?>(null)
        val done = CountDownLatch(1)
        val worker = Thread {
            try {
                FreedesktopSecretService.setPassword("amber-cli", "connections-key", "dmVyaWZpZWQ=", timeoutMs = 5_000L)
            } catch (e: Throwable) {
                result.set(e)
            } finally {
                done.countDown()
            }
        }
        try {
            worker.start()
            assertTrue(daemon.promptShown.get().await(3, TimeUnit.SECONDS))
            val promptPath = daemon.lastPromptPath.get()!!
            attacker.sendMessage(SecretPromptProxy.Completed(promptPath, true, Variant("")))
            assertFalse("spoofed Completed signal must be ignored", done.await(300, TimeUnit.MILLISECONDS))

            daemon.completePrompt(promptPath, dismissed = false)
            assertTrue(done.await(3, TimeUnit.SECONDS))
            assertNull(result.get())
            assertEquals("dmVyaWZpZWQ=", FreedesktopSecretService.getPassword("amber-cli", "connections-key"))
        } finally {
            attacker.close()
        }
    }

    @Test
    fun promptTimeoutDismissesPromptAndSurfacesCliExitTimeout() {
        val daemon = startFakeDaemon()
        daemon.requireUnlockPrompt.set(true)
        daemon.stallPrompt.set(true)
        keyringTimeoutSeconds = 1

        val store = KeyringSecretStore()
        val worksError = assertThrows(CliError::class.java) { store.works() }
        assertEquals(Exit.TIMEOUT, worksError.code)
        assertTrue(daemon.promptDismissedByClient.get().await(3, TimeUnit.SECONDS))

        daemon.promptDismissedByClient.set(CountDownLatch(1))
        val readError = assertThrows(CliError::class.java) { store.read() }
        assertEquals(Exit.TIMEOUT, readError.code)
        assertTrue(daemon.promptDismissedByClient.get().await(3, TimeUnit.SECONDS))

        daemon.promptDismissedByClient.set(CountDownLatch(1))
        val writeError = assertThrows(CliError::class.java) { store.write(byteArrayOf(1, 2, 3)) }
        assertEquals(Exit.TIMEOUT, writeError.code)
        assertTrue(daemon.promptDismissedByClient.get().await(3, TimeUnit.SECONDS))
    }

    @Test
    fun silentUnlockAndCreateRefusalsThrow() {
        val daemon = startFakeDaemon()
        daemon.refuseUnlockSilently.set(true)
        assertThrows(IllegalStateException::class.java) {
            FreedesktopSecretService.getPassword("amber-cli", "connections-key")
        }

        daemon.refuseUnlockSilently.set(false)
        daemon.refuseCreateSilently.set(true)
        assertThrows(IllegalStateException::class.java) {
            FreedesktopSecretService.setPassword("amber-cli", "connections-key", "secret")
        }
    }

    @Test
    fun unavailableSecretServiceReportsWorksFalse() {
        val daemon = startFakeDaemon()
        daemon.hasDefaultCollection.set(false)
        assertFalse(KeyringSecretStore().works())

        daemonConnection?.close()
        daemonConnection = null
        assertFalse(KeyringSecretStore().works())
    }

    @Test
    fun missingUnixSocketPathFailsFastWithIOException() {
        FreedesktopSecretService.closeConnection()
        FreedesktopSecretService.busAddress = "unix:path=/nonexistent/amber-missing-dbus-socket,guid=0123456789abcdef"
        val startMs = System.currentTimeMillis()
        assertThrows(IOException::class.java) {
            FreedesktopSecretService.getPassword("amber-cli", "connections-key")
        }
        val elapsedMs = System.currentTimeMillis() - startMs
        assertTrue("Expected fast fail on missing socket, took ${elapsedMs}ms", elapsedMs < 2_000L)
    }

    @Test
    fun createItemPromptDeleteDefaultTimeoutAndPercentEncodedAddressesWork() {
        val daemon = startFakeDaemon()
        daemon.requireCreatePrompt.set(true)
        FreedesktopSecretService.setPassword("amber-cli", "prompt-acct", "c2VjcmV0", timeoutMs = 5_000L)
        assertEquals("c2VjcmV0", FreedesktopSecretService.getPassword("amber-cli", "prompt-acct"))

        FreedesktopSecretService.deletePassword("amber-cli", "prompt-acct")
        assertNull(FreedesktopSecretService.getPassword("amber-cli", "prompt-acct"))

        FreedesktopSecretService.closeConnection()
        FreedesktopSecretService.busAddress = "unix:path=/nonexistent/dir%20with%20spaces/%ZZ/café/socket"
        assertThrows(IOException::class.java) {
            FreedesktopSecretService.getPassword("amber-cli", "connections-key")
        }

        FreedesktopSecretService.closeConnection()
        FreedesktopSecretService.busAddress = "unix:abstract=/nonexistent-amber-abstract-bus-test"
        assertThrows(Exception::class.java) {
            FreedesktopSecretService.getPassword("amber-cli", "connections-key")
        }

        FreedesktopSecretService.closeConnection()
        FreedesktopSecretService.busAddress = "unix:guid=0123456789abcdef"
        assertThrows(Exception::class.java) {
            FreedesktopSecretService.getPassword("amber-cli", "connections-key")
        }
    }
}
