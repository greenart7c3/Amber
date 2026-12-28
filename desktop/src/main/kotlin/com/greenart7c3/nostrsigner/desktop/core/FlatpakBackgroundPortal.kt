package com.greenart7c3.nostrsigner.desktop.core

import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.DBusMemberName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant

@DBusInterfaceName("org.freedesktop.portal.Background")
@JvmSuppressWildcards
interface PortalBackground : DBusInterface {
    @DBusMemberName("RequestBackground")
    fun requestBackground(
        parentWindow: String,
        options: Map<String, Variant<*>>,
    ): DBusPath
}

@DBusInterfaceName("org.freedesktop.portal.Request")
@JvmSuppressWildcards
interface PortalBackgroundRequest : DBusInterface {
    @DBusMemberName("Response")
    class Response(
        path: String,
        val response: UInt32,
        val results: Map<String, Variant<*>>,
    ) : DBusSignal(path, response, results)
}

internal enum class BackgroundPortalOutcome {
    GRANTED,
    DENIED,
    FAILED,
}

internal object FlatpakBackgroundPortal {
    private const val PORTAL_BUS = "org.freedesktop.portal.Desktop"
    private const val PORTAL_PATH = "/org/freedesktop/portal/desktop"
    private const val DEFAULT_TIMEOUT_MS = 30_000L
    private const val DEFAULT_REASON = "Start Amber automatically when you log in"
    private const val TAG = "FlatpakBackgroundPortal"

    @Volatile
    internal var busAddress: String? = null

    fun setAutostart(
        enabled: Boolean,
        command: List<String> = listOf("amber"),
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): BackgroundPortalOutcome = runCatching {
        requestAutostart(enabled, command, timeoutMs)
    }.onFailure {
        AmberLogger.d(TAG, "XDG Background portal request failed: ${it.message}")
    }.getOrDefault(BackgroundPortalOutcome.FAILED)

    private fun requestAutostart(
        enabled: Boolean,
        command: List<String>,
        timeoutMs: Long,
    ): BackgroundPortalOutcome {
        val desired = busAddress
        FreedesktopSecretService.ensureUnixSocketExists(desired)
        openConnection(desired).use { conn ->
            val expectedOwner = activateAndResolvePortalOwner(conn)
            if (expectedOwner == null) {
                AmberLogger.d(TAG, "Could not resolve owner of $PORTAL_BUS")
                return BackgroundPortalOutcome.FAILED
            }
            val token = "amber_" + UUID.randomUUID().toString().replace("-", "")
            val expectedPath = AtomicReference(expectedRequestPath(conn.uniqueName, token))
            val latch = CountDownLatch(1)
            val outcome = AtomicReference(BackgroundPortalOutcome.FAILED)
            val handler = DBusSigHandler<PortalBackgroundRequest.Response> { signal ->
                if (isExpectedPortalSender(signal.source, expectedOwner) && signal.path == expectedPath.get()) {
                    outcome.set(parseResponse(signal.response.toInt(), signal.results, enabled))
                    latch.countDown()
                }
            }
            conn.addSigHandler(PortalBackgroundRequest.Response::class.java, handler)
            try {
                val portal = conn.getRemoteObject(PORTAL_BUS, PORTAL_PATH, PortalBackground::class.java)
                val returnedPath = portal.requestBackground("", requestOptions(token, enabled, command))
                expectedPath.set(returnedPath.path)
                val finished = latch.await(timeoutMs, TimeUnit.MILLISECONDS)
                if (!finished) {
                    AmberLogger.d(TAG, "XDG Background portal timed out after ${timeoutMs}ms")
                    return BackgroundPortalOutcome.FAILED
                }
                return outcome.get()
            } finally {
                runCatching { conn.removeSigHandler(PortalBackgroundRequest.Response::class.java, handler) }
            }
        }
    }

    private fun openConnection(address: String?): DBusConnection = if (address != null) {
        DBusConnectionBuilder.forAddress(address).withShared(false).build()
    } else {
        DBusConnectionBuilder.forSessionBus().withShared(false).build()
    }

    private fun activateAndResolvePortalOwner(conn: DBusConnection): String? {
        val dbus = conn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
        val existing = runCatching { dbus.GetNameOwner(PORTAL_BUS) }.getOrNull()?.takeIf { it.isNotBlank() }
        if (existing != null) return existing
        runCatching { dbus.StartServiceByName(PORTAL_BUS, UInt32(0)) }
        return runCatching { dbus.GetNameOwner(PORTAL_BUS) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    internal fun isExpectedPortalSender(signalSource: String?, expectedOwner: String?): Boolean = !expectedOwner.isNullOrBlank() && signalSource == expectedOwner

    internal fun expectedRequestPath(uniqueName: String, token: String): String {
        val sender = uniqueName.removePrefix(":").replace('.', '_')
        return "/org/freedesktop/portal/desktop/request/$sender/$token"
    }

    internal fun requestOptions(
        token: String,
        enabled: Boolean,
        command: List<String> = listOf("amber"),
        reason: String = DEFAULT_REASON,
    ): Map<String, Variant<*>> = buildMap {
        put("handle_token", Variant(token))
        put("reason", Variant(reason))
        put("autostart", Variant(enabled))
        put("dbus-activatable", Variant(false))
        if (enabled && command.isNotEmpty()) {
            put("commandline", Variant(command, "as"))
        }
    }

    internal fun parseResponse(
        responseCode: Int,
        results: Map<String, Variant<*>>,
        expectedEnabled: Boolean,
    ): BackgroundPortalOutcome {
        if (responseCode != 0) return BackgroundPortalOutcome.DENIED
        val autostart = results["autostart"]?.value as? Boolean ?: return BackgroundPortalOutcome.FAILED
        return if (autostart == expectedEnabled) {
            BackgroundPortalOutcome.GRANTED
        } else {
            BackgroundPortalOutcome.DENIED
        }
    }
}
