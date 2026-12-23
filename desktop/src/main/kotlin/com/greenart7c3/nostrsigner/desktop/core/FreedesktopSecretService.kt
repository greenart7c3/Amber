package com.greenart7c3.nostrsigner.desktop.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.Tuple
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.DBusMemberName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.Variant

class SecretStruct(
    @field:Position(0) val session: DBusPath,
    @field:Position(1) val parameters: ByteArray,
    @field:Position(2) val value: ByteArray,
    @field:Position(3) val contentType: String,
) : Struct()

class SecretPair<A, B>(
    @field:Position(0) val first: A,
    @field:Position(1) val second: B,
) : Tuple()

@DBusInterfaceName("org.freedesktop.Secret.Service")
@JvmSuppressWildcards
interface SecretServiceProxy : DBusInterface {
    @DBusMemberName("OpenSession")
    fun openSession(algorithm: String, input: Variant<*>): SecretPair<Variant<*>, DBusPath>

    @DBusMemberName("Unlock")
    fun unlock(objects: List<DBusPath>): SecretPair<List<DBusPath>, DBusPath>

    @DBusMemberName("ReadAlias")
    fun readAlias(name: String): DBusPath
}

@DBusInterfaceName("org.freedesktop.Secret.Session")
interface SecretSessionProxy : DBusInterface {
    @DBusMemberName("Close")
    fun close()
}

@DBusInterfaceName("org.freedesktop.Secret.Collection")
@JvmSuppressWildcards
interface SecretCollectionProxy : DBusInterface {
    @DBusMemberName("SearchItems")
    fun searchItems(attributes: Map<String, String>): List<DBusPath>

    @DBusMemberName("CreateItem")
    fun createItem(
        properties: Map<String, Variant<*>>,
        secret: SecretStruct,
        replace: Boolean,
    ): SecretPair<DBusPath, DBusPath>
}

@DBusInterfaceName("org.freedesktop.Secret.Item")
interface SecretItemProxy : DBusInterface {
    @DBusMemberName("GetSecret")
    fun getSecret(session: DBusPath): SecretStruct

    @DBusMemberName("Delete")
    fun delete(): DBusPath
}

@DBusInterfaceName("org.freedesktop.Secret.Prompt")
interface SecretPromptProxy : DBusInterface {
    @DBusMemberName("Prompt")
    fun prompt(windowId: String)

    @DBusMemberName("Dismiss")
    fun dismiss()

    @DBusMemberName("Completed")
    class Completed(
        path: String,
        val dismissed: Boolean,
        val result: Variant<*>,
    ) : DBusSignal(path, dismissed, result)
}

internal class SecretServiceTimeoutException(message: String) : RuntimeException(message)

internal object FreedesktopSecretService {
    private const val BUS_NAME = "org.freedesktop.secrets"
    private const val SERVICE_PATH = "/org/freedesktop/secrets"
    private const val DEFAULT_ALIAS = "default"
    private const val NO_PROMPT_PATH = "/"
    private const val PLAIN_ALGORITHM = "plain"
    private const val CONTENT_TYPE = "text/plain; charset=utf8"
    private const val LABEL_PROPERTY = "org.freedesktop.Secret.Item.Label"
    private const val ATTRIBUTES_PROPERTY = "org.freedesktop.Secret.Item.Attributes"

    @Volatile
    internal var busAddress: String? = null

    @Volatile
    internal var promptTimeoutMs: Long = 120_000L

    private var connection: DBusConnection? = null
    private var connectionAddress: String? = null

    fun isLinux(): Boolean = System.getProperty("os.name").lowercase().let {
        it.contains("linux") || it.contains("nux") || it.contains("nix")
    }

    fun getPassword(
        service: String,
        account: String,
        timeoutMs: Long = promptTimeoutMs,
    ): String? = withSession { conn, serviceProxy, sessionPath ->
        val collectionPath = defaultCollectionPath(serviceProxy)
        unlockPaths(conn, serviceProxy, listOf(collectionPath), timeoutMs)
        val collection = conn.getRemoteObject(BUS_NAME, collectionPath.path, SecretCollectionProxy::class.java)
        val itemPath = collection.searchItems(attributes(service, account)).firstOrNull() ?: return@withSession null
        unlockPaths(conn, serviceProxy, listOf(itemPath), timeoutMs)
        val secret = conn.getRemoteObject(BUS_NAME, itemPath.path, SecretItemProxy::class.java).getSecret(sessionPath)
        try {
            String(secret.value, Charsets.UTF_8)
        } finally {
            secret.value.fill(0)
        }
    }

    fun setPassword(
        service: String,
        account: String,
        password: String,
        timeoutMs: Long = promptTimeoutMs,
    ) {
        withSession { conn, serviceProxy, sessionPath ->
            val collectionPath = defaultCollectionPath(serviceProxy)
            unlockPaths(conn, serviceProxy, listOf(collectionPath), timeoutMs)
            val collection = conn.getRemoteObject(BUS_NAME, collectionPath.path, SecretCollectionProxy::class.java)
            val attrs = attributes(service, account)
            val properties = mapOf(
                LABEL_PROPERTY to Variant("$service|$account"),
                ATTRIBUTES_PROPERTY to Variant(attrs, "a{ss}"),
            )
            val secretBytes = password.toByteArray(Charsets.UTF_8)
            try {
                val created = collection.createItem(
                    properties,
                    SecretStruct(sessionPath, ByteArray(0), secretBytes, CONTENT_TYPE),
                    true,
                )
                if (created.second.path == NO_PROMPT_PATH) {
                    check(created.first.path != NO_PROMPT_PATH) { "Secret Service did not create the item" }
                } else {
                    completePromptIfNeeded(conn, created.second, timeoutMs)
                }
            } finally {
                secretBytes.fill(0)
            }
        }
    }

    fun deletePassword(
        service: String,
        account: String,
        timeoutMs: Long = promptTimeoutMs,
    ) {
        withSession { conn, serviceProxy, _ ->
            val collectionPath = defaultCollectionPath(serviceProxy)
            unlockPaths(conn, serviceProxy, listOf(collectionPath), timeoutMs)
            val collection = conn.getRemoteObject(BUS_NAME, collectionPath.path, SecretCollectionProxy::class.java)
            for (itemPath in collection.searchItems(attributes(service, account))) {
                val prompt = conn.getRemoteObject(BUS_NAME, itemPath.path, SecretItemProxy::class.java).delete()
                completePromptIfNeeded(conn, prompt, timeoutMs)
            }
        }
    }

    @Synchronized
    internal fun closeConnection() {
        connection?.let(::closeConnectionIfSame)
    }

    @Synchronized
    private fun closeConnectionIfSame(expected: DBusConnection) {
        if (connection !== expected) return
        runCatching { expected.close() }
        connection = null
        connectionAddress = null
    }

    private fun <T> withSession(block: (DBusConnection, SecretServiceProxy, DBusPath) -> T): T {
        val conn = connection()
        try {
            val serviceProxy = conn.getRemoteObject(BUS_NAME, SERVICE_PATH, SecretServiceProxy::class.java)
            val sessionPath = serviceProxy.openSession(PLAIN_ALGORITHM, Variant("")).second
            try {
                return block(conn, serviceProxy, sessionPath)
            } finally {
                runCatching {
                    conn.getRemoteObject(BUS_NAME, sessionPath.path, SecretSessionProxy::class.java).close()
                }
            }
        } catch (e: Throwable) {
            if (!conn.isConnected) closeConnectionIfSame(conn)
            throw e
        }
    }

    @Synchronized
    private fun connection(): DBusConnection {
        val desired = busAddress
        val existing = connection
        if (existing != null && existing.isConnected && connectionAddress == desired) {
            return existing
        }
        runCatching { existing?.close() }
        ensureUnixSocketExists(desired)
        val built = if (desired != null) {
            DBusConnectionBuilder.forAddress(desired).withShared(false).build()
        } else {
            DBusConnectionBuilder.forSessionBus().withShared(false).build()
        }
        connection = built
        connectionAddress = desired
        return built
    }

    internal fun ensureUnixSocketExists(address: String?) {
        val effectiveAddress = address
            ?: System.getProperty("DBUS_SESSION_BUS_ADDRESS")
            ?: System.getenv("DBUS_SESSION_BUS_ADDRESS")
            ?: return
        val socketPath = unixSocketPathFromAddress(effectiveAddress) ?: return
        if (!File(socketPath).exists()) {
            throw IOException("D-Bus session socket does not exist: $socketPath")
        }
    }

    private fun unixSocketPathFromAddress(address: String): String? {
        if (address.contains(';')) return null
        val colonIndex = address.indexOf(':')
        if (colonIndex < 0) return null
        if (!address.substring(0, colonIndex).trim().equals("unix", ignoreCase = true)) return null
        val params = address.substring(colonIndex + 1).split(',')
        if (params.any { it.substringBefore('=').trim().equals("abstract", ignoreCase = true) }) {
            return null
        }
        val pathParam = params.firstOrNull {
            it.substringBefore('=').trim().equals("path", ignoreCase = true)
        } ?: return null
        val rawPath = pathParam.substringAfter('=', "").trim()
        if (rawPath.isEmpty()) return null
        return decodeDbusPercentEncoding(rawPath)
    }

    private fun decodeDbusPercentEncoding(value: String): String {
        if (!value.contains('%')) return value
        val out = ByteArrayOutputStream(value.length)
        var i = 0
        while (i < value.length) {
            if (value[i] == '%' && i + 2 < value.length) {
                val hi = Character.digit(value[i + 1], 16)
                val lo = Character.digit(value[i + 2], 16)
                if (hi >= 0 && lo >= 0) {
                    out.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            val ch = value[i]
            if (ch.code < 0x80) {
                out.write(ch.code)
            } else {
                out.write(ch.toString().toByteArray(Charsets.UTF_8))
            }
            i++
        }
        return out.toString(Charsets.UTF_8)
    }

    private fun defaultCollectionPath(serviceProxy: SecretServiceProxy): DBusPath {
        val path = serviceProxy.readAlias(DEFAULT_ALIAS)
        check(path.path != NO_PROMPT_PATH) { "No default Secret Service collection is available" }
        return path
    }

    private fun unlockPaths(
        conn: DBusConnection,
        serviceProxy: SecretServiceProxy,
        paths: List<DBusPath>,
        timeoutMs: Long,
    ) {
        val result = serviceProxy.unlock(paths)
        if (result.second.path == NO_PROMPT_PATH) {
            val unlocked = result.first.map { it.path }.toSet()
            check(paths.all { it.path in unlocked }) { "Secret Service refused to unlock requested objects" }
            return
        }
        completePromptIfNeeded(conn, result.second, timeoutMs)
    }

    private fun completePromptIfNeeded(conn: DBusConnection, promptPath: DBusPath, timeoutMs: Long) {
        if (promptPath.path == NO_PROMPT_PATH) return
        val expectedOwner = checkNotNull(daemonOwner(conn)) { "Could not resolve $BUS_NAME owner" }
        val completed = CountDownLatch(1)
        val dismissed = AtomicReference<Boolean?>(null)
        val handler = DBusSigHandler<SecretPromptProxy.Completed> { signal ->
            if (signal.path == promptPath.path && signal.source == expectedOwner) {
                dismissed.set(signal.dismissed)
                completed.countDown()
            }
        }
        val promptProxy = conn.getRemoteObject(BUS_NAME, promptPath.path, SecretPromptProxy::class.java)
        conn.addSigHandler(SecretPromptProxy.Completed::class.java, handler)
        var finished = false
        var interrupted = false
        try {
            promptProxy.prompt("")
            finished = completed.await(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) throw SecretServiceTimeoutException("Secret Service prompt timed out")
            check(dismissed.get() == false) { "Secret Service prompt was dismissed" }
        } catch (_: InterruptedException) {
            interrupted = true
            throw SecretServiceTimeoutException("Secret Service prompt interrupted")
        } finally {
            if (!finished) runCatching { promptProxy.dismiss() }
            runCatching { conn.removeSigHandler(SecretPromptProxy.Completed::class.java, handler) }
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    private fun daemonOwner(conn: DBusConnection): String? = runCatching {
        conn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
            .GetNameOwner(BUS_NAME)
    }.getOrNull()

    private fun attributes(service: String, account: String): Map<String, String> = mapOf(
        "service" to service,
        "account" to account,
    )
}
