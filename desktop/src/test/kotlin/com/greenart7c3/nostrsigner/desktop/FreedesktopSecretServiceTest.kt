package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.desktop.core.FreedesktopSecretService
import com.greenart7c3.nostrsigner.desktop.core.OsCredentialStore
import com.greenart7c3.nostrsigner.desktop.core.SecretCollectionProxy
import com.greenart7c3.nostrsigner.desktop.core.SecretItemProxy
import com.greenart7c3.nostrsigner.desktop.core.SecretPair
import com.greenart7c3.nostrsigner.desktop.core.SecretPromptProxy
import com.greenart7c3.nostrsigner.desktop.core.SecretServiceProxy
import com.greenart7c3.nostrsigner.desktop.core.SecretServiceTimeoutException
import com.greenart7c3.nostrsigner.desktop.core.SecretSessionProxy
import com.greenart7c3.nostrsigner.desktop.core.SecretStruct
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
    fun storeLoadReplaceAndDeleteThroughOsCredentialStore() {
        val daemon = startFakeDaemon()
        val store = OsCredentialStore(service = "com.greenart7c3.nostrsigner", account = "keystore-password")

        assertNull(store.load())
        assertTrue(store.store("first-secret"))
        assertEquals("first-secret", store.load())

        val stored = daemon.items.values.single()
        assertEquals("com.greenart7c3.nostrsigner|keystore-password", stored.label)
        assertEquals(mapOf("service" to "com.greenart7c3.nostrsigner", "account" to "keystore-password"), stored.attributes)

        assertTrue(store.store("updated-secret"))
        assertEquals(1, daemon.items.size)
        assertEquals("updated-secret", store.load())

        store.delete()
        assertNull(store.load())
        assertTrue(daemon.items.isEmpty())
        assertTrue(daemon.closedSessions.get() >= 6)
    }

    @Test
    fun lockedCollectionUnlocksViaPromptAndRejectsDismissedPrompt() {
        val daemon = startFakeDaemon()
        daemon.requireUnlockPrompt.set(true)
        daemon.dismissUnlockPrompt.set(false)

        FreedesktopSecretService.setPassword("com.greenart7c3.nostrsigner", "master-key-os-secret", "second-factor")
        assertEquals("second-factor", FreedesktopSecretService.getPassword("com.greenart7c3.nostrsigner", "master-key-os-secret"))

        daemon.requireUnlockPrompt.set(true)
        daemon.dismissUnlockPrompt.set(true)
        assertThrows(IllegalStateException::class.java) {
            FreedesktopSecretService.getPassword("com.greenart7c3.nostrsigner", "master-key-os-secret")
        }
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
                FreedesktopSecretService.setPassword("com.greenart7c3.nostrsigner", "keystore-password", "verified", timeoutMs = 5_000L)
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
            assertEquals("verified", FreedesktopSecretService.getPassword("com.greenart7c3.nostrsigner", "keystore-password"))
        } finally {
            attacker.close()
        }
    }

    @Test
    fun promptTimeoutDismissesPromptAndThrowsTimeoutException() {
        val daemon = startFakeDaemon()
        daemon.requireUnlockPrompt.set(true)
        daemon.stallPrompt.set(true)

        assertThrows(SecretServiceTimeoutException::class.java) {
            FreedesktopSecretService.getPassword("com.greenart7c3.nostrsigner", "keystore-password", timeoutMs = 200L)
        }
        assertTrue(daemon.promptDismissedByClient.get().await(3, TimeUnit.SECONDS))
    }

    @Test
    fun silentUnlockAndCreateRefusalsThrow() {
        val daemon = startFakeDaemon()
        daemon.refuseUnlockSilently.set(true)
        assertThrows(IllegalStateException::class.java) {
            FreedesktopSecretService.getPassword("com.greenart7c3.nostrsigner", "keystore-password")
        }

        daemon.refuseUnlockSilently.set(false)
        daemon.refuseCreateSilently.set(true)
        assertThrows(IllegalStateException::class.java) {
            FreedesktopSecretService.setPassword("com.greenart7c3.nostrsigner", "keystore-password", "secret")
        }
    }

    @Test
    fun missingDefaultCollectionOrAbsentDaemonFallsBackGracefully() {
        val daemon = startFakeDaemon()
        daemon.hasDefaultCollection.set(false)

        val store = OsCredentialStore(service = "com.greenart7c3.nostrsigner", account = "keystore-password")
        assertNull(store.load())
        assertFalse(store.store("cannot-save"))

        daemonConnection?.close()
        daemonConnection = null
        assertNull(store.load())
        assertFalse(store.store("still-cannot-save"))
    }

    @Test
    fun missingUnixSocketPathFailsFastWithIOException() {
        FreedesktopSecretService.closeConnection()
        FreedesktopSecretService.busAddress = "unix:guid=0123456789abcdef,path=/nonexistent/amber-missing-dbus-socket"
        val startMs = System.currentTimeMillis()
        assertThrows(IOException::class.java) {
            FreedesktopSecretService.getPassword("com.greenart7c3.nostrsigner", "keystore-password")
        }
        val elapsedMs = System.currentTimeMillis() - startMs
        assertTrue("Expected fast fail on missing socket, took ${elapsedMs}ms", elapsedMs < 2_000L)
    }
}
