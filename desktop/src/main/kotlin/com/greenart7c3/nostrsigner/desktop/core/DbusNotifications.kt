package com.greenart7c3.nostrsigner.desktop.core

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.DBusMemberName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant

@DBusInterfaceName("org.freedesktop.Notifications")
@JvmSuppressWildcards
interface FreedesktopNotifications : DBusInterface {
    @DBusMemberName("Notify")
    fun postNotification(
        appName: String,
        replacesId: UInt32,
        appIcon: String,
        summary: String,
        body: String,
        actions: List<String>,
        hints: Map<String, Variant<*>>,
        expireTimeout: Int,
    ): UInt32

    @DBusMemberName("CloseNotification")
    fun closeNotification(id: UInt32)

    @DBusMemberName("ActionInvoked")
    class ActionInvoked(path: String, val id: UInt32, val actionKey: String) : DBusSignal(path, id, actionKey)

    @DBusMemberName("NotificationClosed")
    class NotificationClosed(path: String, val id: UInt32, reason: UInt32) : DBusSignal(path, id, reason)
}

internal object DbusNotifications {
    private const val BUS_NAME = "org.freedesktop.Notifications"
    private const val OBJECT_PATH = "/org/freedesktop/Notifications"
    private const val WATCH_MS = 10 * 60 * 1000L

    @Volatile
    internal var busAddress: String? = null

    private val handlers = ConcurrentHashMap<Long, (String) -> Unit>()
    private val expiryTasks = ConcurrentHashMap<Long, ScheduledFuture<*>>()
    private val expiry = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "amber-notify-expiry").apply { isDaemon = true }
    }

    @Volatile
    private var connection: DBusConnection? = null

    @Volatile
    internal var daemonOwner: String? = null

    internal fun isFromDaemon(signalSource: String?): Boolean {
        val owner = daemonOwner ?: return false
        return signalSource == owner
    }

    private fun daemonOwner(conn: DBusConnection): String? = try {
        conn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
            .GetNameOwner(BUS_NAME)
    } catch (e: Exception) {
        AmberLogger.d("DbusNotifications", "daemon owner lookup failed: ${e.message}")
        null
    }

    @Synchronized
    private fun connection(): DBusConnection = connection?.takeIf { it.isConnected } ?: run {
        val address = busAddress
        FreedesktopSecretService.ensureUnixSocketExists(address)
        val conn = if (address != null) DBusConnectionBuilder.forAddress(address).build() else DBusConnectionBuilder.forSessionBus().build()
        conn.addSigHandler(FreedesktopNotifications.ActionInvoked::class.java) { signal ->
            if (isFromDaemon(signal.source)) {
                removeHandler(signal.id.toLong())?.invoke(signal.actionKey)
            }
        }
        conn.addSigHandler(FreedesktopNotifications.NotificationClosed::class.java) { signal ->
            if (isFromDaemon(signal.source)) {
                removeHandler(signal.id.toLong())
            }
        }
        connection = conn
        conn
    }

    private fun removeHandler(id: Long): ((String) -> Unit)? {
        expiryTasks.remove(id)?.cancel(false)
        return handlers.remove(id)
    }

    fun show(
        appName: String,
        title: String,
        message: String,
        actions: List<Pair<String, String>>,
        timeoutMs: Int,
        replacesId: Long = 0L,
        onAction: (String) -> Unit,
    ): Long {
        val conn = connection()
        val owner = daemonOwner(conn)
        val daemon = conn.getRemoteObject(BUS_NAME, OBJECT_PATH, FreedesktopNotifications::class.java)
        val id = daemon.postNotification(
            appName,
            UInt32(replacesId.coerceAtLeast(0L)),
            "",
            title,
            message,
            actions.flatMap { listOf(it.first, it.second) },
            emptyMap(),
            timeoutMs,
        ).toLong()
        daemonOwner = owner
        if (replacesId > 0L && id != replacesId) {
            removeHandler(replacesId)
        }
        handlers[id] = onAction
        expiryTasks.put(id, expiry.schedule({ removeHandler(id) }, WATCH_MS, TimeUnit.MILLISECONDS))?.cancel(false)
        return id
    }

    fun close(id: Long): Boolean {
        removeHandler(id)
        val conn = connection ?: return false
        return try {
            conn.getRemoteObject(BUS_NAME, OBJECT_PATH, FreedesktopNotifications::class.java).closeNotification(UInt32(id))
            true
        } catch (e: Throwable) {
            AmberLogger.d("DbusNotifications", "closing notification $id failed: ${e.message}")
            false
        }
    }
}
