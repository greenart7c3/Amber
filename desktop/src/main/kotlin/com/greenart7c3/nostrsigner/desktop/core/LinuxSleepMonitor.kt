package com.greenart7c3.nostrsigner.desktop.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.DBusMemberName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.messages.DBusSignal

@DBusInterfaceName("org.freedesktop.login1.Manager")
interface Login1Manager : DBusInterface {
    @DBusMemberName("PrepareForSleep")
    class PrepareForSleep(
        path: String,
        val active: Boolean,
    ) : DBusSignal(path, active)
}

internal object LinuxSleepMonitor {
    private const val LOGIN1_BUS_NAME = "org.freedesktop.login1"
    private const val DEFAULT_SYSTEM_BUS_ADDRESS = "unix:path=/run/dbus/system_bus_socket"

    @Volatile
    internal var systemBusAddress: String? = null

    @Volatile
    private var started = false

    private var startGeneration = 0L
    private var connection: DBusConnection? = null
    private var sigHandler: DBusSigHandler<Login1Manager.PrepareForSleep>? = null
    private var watchJob: Job? = null

    @Synchronized
    fun start(scope: CoroutineScope, onWake: () -> Unit) {
        if (!FreedesktopSecretService.isLinux() || started) return
        started = true
        val generation = ++startGeneration
        watchJob = scope.launch(Dispatchers.IO) {
            runCatching {
                connectAndSubscribe(generation, onWake)
            }.onFailure { e ->
                AmberLogger.d("LinuxSleepMonitor", "login1 sleep monitor unavailable: ${e.message}")
            }
        }
    }

    @Synchronized
    fun stop() {
        started = false
        startGeneration++
        watchJob?.cancel()
        watchJob = null
        val conn = connection
        val handler = sigHandler
        connection = null
        sigHandler = null
        if (conn != null && handler != null) {
            runCatching { conn.removeSigHandler(Login1Manager.PrepareForSleep::class.java, handler) }
        }
        runCatching { conn?.close() }
    }

    internal fun effectiveSystemBusAddress(overrideAddress: String?, envAddress: String?): String = overrideAddress
        ?: envAddress?.takeIf { it.isNotBlank() }
        ?: DEFAULT_SYSTEM_BUS_ADDRESS

    internal fun handlePrepareForSleep(
        signalSource: String?,
        active: Boolean,
        expectedOwner: String?,
        onWake: () -> Unit,
    ) {
        if (expectedOwner == null || signalSource != expectedOwner || active) return
        onWake()
    }

    private fun connectAndSubscribe(generation: Long, onWake: () -> Unit) {
        val desired = systemBusAddress
        val effectiveAddress = effectiveSystemBusAddress(desired, System.getenv("DBUS_SYSTEM_BUS_ADDRESS"))
        FreedesktopSecretService.ensureUnixSocketExists(effectiveAddress)
        val conn = if (desired != null) {
            DBusConnectionBuilder.forAddress(desired).withShared(false).build()
        } else {
            DBusConnectionBuilder.forSystemBus().withShared(false).build()
        }
        var installed = false
        var handler: DBusSigHandler<Login1Manager.PrepareForSleep>? = null
        try {
            val owner = resolveLogin1Owner(conn) ?: return
            val sig = DBusSigHandler<Login1Manager.PrepareForSleep> { signal ->
                handlePrepareForSleep(signal.source, signal.active, owner, onWake)
            }
            conn.addSigHandler(Login1Manager.PrepareForSleep::class.java, sig)
            handler = sig
            if (!installConnectionIfStarted(generation, conn, sig)) return
            installed = true
            AmberLogger.d("LinuxSleepMonitor", "Subscribed to org.freedesktop.login1 PrepareForSleep")
        } finally {
            if (!installed) {
                if (handler != null) {
                    runCatching { conn.removeSigHandler(Login1Manager.PrepareForSleep::class.java, handler) }
                }
                runCatching { conn.close() }
            }
        }
    }

    @Synchronized
    private fun installConnectionIfStarted(
        generation: Long,
        conn: DBusConnection,
        handler: DBusSigHandler<Login1Manager.PrepareForSleep>,
    ): Boolean {
        if (!started || generation != startGeneration) return false
        connection = conn
        sigHandler = handler
        return true
    }

    private fun resolveLogin1Owner(conn: DBusConnection): String? = runCatching {
        conn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
            .GetNameOwner(LOGIN1_BUS_NAME)
    }.getOrNull()
}
