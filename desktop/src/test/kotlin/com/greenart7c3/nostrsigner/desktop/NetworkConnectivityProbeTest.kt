package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.desktop.core.NetworkConnectivity
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import com.greenart7c3.nostrsigner.desktop.core.TorMode
import com.greenart7c3.nostrsigner.desktop.core.probeTargetsFor
import com.greenart7c3.nostrsigner.desktop.core.probeTimeoutMsFor
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class NetworkConnectivityProbeTest {
    @get:Rule
    val cleanup = DesktopSingletonCleanupRule()

    private val defaultFactory = NetworkConnectivity.newProbeSocket

    @After
    fun tearDown() {
        NetworkConnectivity.newProbeSocket = defaultFactory
    }

    private class OfflineTargetRecordingSocket(
        private val succeed: Boolean,
    ) : Socket() {
        val targets = mutableListOf<SocketAddress?>()

        override fun connect(
            endpoint: SocketAddress?,
            timeout: Int,
        ) {
            targets += endpoint
            if (!succeed) throw ConnectException("refused")
        }
    }

    @Test
    fun probeProxyMatchesTheRelaySocksRouteWhenTorIsOn() {
        val target = InetSocketAddress("1.1.1.1", 443)

        val external = NetworkConnectivity.probeProxy(target, TorMode.EXTERNAL, 9150, 0)
        assertEquals(Proxy.Type.SOCKS, external?.type())
        assertEquals(InetSocketAddress("127.0.0.1", 9150), external?.address())

        val builtin = NetworkConnectivity.probeProxy(target, TorMode.BUILTIN, 9050, 37123)
        assertEquals(Proxy.Type.SOCKS, builtin?.type())
        assertEquals(InetSocketAddress("127.0.0.1", 37123), builtin?.address())
    }

    @Test
    fun `probe is fail closed while builtin Tor is down, failing with the relays instead of dialing directly`() {
        val proxy = NetworkConnectivity.probeProxy(InetSocketAddress("1.1.1.1", 443), TorMode.BUILTIN, 9050, 0)
        val refusesEverything = InetSocketAddress("127.0.0.1", 0)
        assertEquals(refusesEverything, proxy?.address())
    }

    @Test
    fun probeStaysDirectWhenTorIsDisabled() {
        assertNull(NetworkConnectivity.probeProxy(InetSocketAddress("8.8.8.8", 443), TorMode.DISABLED, 9050, 1234))
    }

    @Test
    fun probeTargetsPrioritizePort443AndSkipDnsFallbackUnderTor() {
        assertEquals(
            listOf(
                InetSocketAddress("1.1.1.1", 443),
                InetSocketAddress("8.8.8.8", 443),
                InetSocketAddress("1.1.1.1", 53),
                InetSocketAddress("8.8.8.8", 53),
            ),
            probeTargetsFor(TorMode.DISABLED),
        )
        assertEquals(
            listOf(
                InetSocketAddress("1.1.1.1", 443),
                InetSocketAddress("8.8.8.8", 443),
            ),
            probeTargetsFor(TorMode.BUILTIN),
        )
        assertEquals(probeTargetsFor(TorMode.BUILTIN), probeTargetsFor(TorMode.EXTERNAL))
        assertEquals(NetworkConnectivity.DIRECT_PROBE_TIMEOUT_MS, probeTimeoutMsFor(TorMode.DISABLED))
        assertEquals(NetworkConnectivity.TOR_PROBE_TIMEOUT_MS, probeTimeoutMsFor(TorMode.BUILTIN))
        assertEquals(NetworkConnectivity.TOR_PROBE_TIMEOUT_MS, probeTimeoutMsFor(TorMode.EXTERNAL))
    }

    @Test
    fun isOnlineDialsPort443FirstAndStopsAfterFirstSuccess() {
        SettingsStore.update { it.copy(torMode = TorMode.DISABLED) }
        val dialled = mutableListOf<SocketAddress?>()
        NetworkConnectivity.newProbeSocket = { target ->
            dialled += target
            OfflineTargetRecordingSocket(succeed = true)
        }

        assertTrue(NetworkConnectivity.isOnline())
        assertEquals("the first success stops the probe after one target", listOf<SocketAddress?>(InetSocketAddress("1.1.1.1", 443)), dialled)
    }

    @Test
    fun isOnlineFallsBackToPort53OnlyWhenPort443FailsAndNeverUsesPort53UnderTor() {
        SettingsStore.update { it.copy(torMode = TorMode.DISABLED) }
        val dialledDirect = mutableListOf<InetSocketAddress>()
        NetworkConnectivity.newProbeSocket = { target ->
            dialledDirect += target
            OfflineTargetRecordingSocket(succeed = target.port == 53)
        }

        assertTrue(NetworkConnectivity.isOnline())
        assertEquals(
            listOf(
                InetSocketAddress("1.1.1.1", 443),
                InetSocketAddress("8.8.8.8", 443),
                InetSocketAddress("1.1.1.1", 53),
            ),
            dialledDirect,
        )

        SettingsStore.update { it.copy(torMode = TorMode.BUILTIN) }
        val dialledTor = mutableListOf<InetSocketAddress>()
        NetworkConnectivity.newProbeSocket = { target ->
            dialledTor += target
            OfflineTargetRecordingSocket(succeed = false)
        }

        assertFalse(NetworkConnectivity.isOnline())
        assertEquals(
            listOf(
                InetSocketAddress("1.1.1.1", 443),
                InetSocketAddress("8.8.8.8", 443),
            ),
            dialledTor,
        )
    }

    @Test
    fun isOnlineIsFalseWhenEveryDirectProbeFails() {
        SettingsStore.update { it.copy(torMode = TorMode.DISABLED) }
        var created = 0
        NetworkConnectivity.newProbeSocket = {
            created++
            OfflineTargetRecordingSocket(succeed = false)
        }

        assertFalse(NetworkConnectivity.isOnline())
        assertEquals(4, created)
    }
}
