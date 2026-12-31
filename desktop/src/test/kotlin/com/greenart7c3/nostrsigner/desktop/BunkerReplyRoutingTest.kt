package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.common.generateBunkerPrivKey
import com.greenart7c3.nostrsigner.common.relays.RelayHealthTracker
import com.greenart7c3.nostrsigner.desktop.core.AccountManager
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.AppRecord
import com.greenart7c3.nostrsigner.desktop.core.AppWithPermissions
import com.greenart7c3.nostrsigner.desktop.core.LockedConnectionIndex
import com.greenart7c3.nostrsigner.desktop.core.NetworkConnectivity
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.RelayConnections
import com.greenart7c3.nostrsigner.desktop.core.publishToReplyTargets
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.utils.TimeUtils
import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BunkerReplyRoutingTest {
    @get:Rule
    val cleanup = DesktopSingletonCleanupRule()

    private val localRelay = RelayUrlNormalizer.normalizeOrNull("ws://127.0.0.1:7777/")!!
    private val remoteOne = RelayUrlNormalizer.normalizeOrNull("wss://remote-one.invalid/")!!
    private val remoteTwo = RelayUrlNormalizer.normalizeOrNull("wss://remote-two.invalid/")!!

    private val originalPublish = AmberDesktop.engine.publishReplyEvent
    private val originalBestEffort = AmberDesktop.engine.publishBestEffortEvent

    @After
    fun restorePublishers() {
        AmberDesktop.engine.publishReplyEvent = originalPublish
        AmberDesktop.engine.publishBestEffortEvent = originalBestEffort
    }

    private fun dummyEvent(): Event = NostrSignerInternal(KeyPair()).signerSync.sign(TimeUtils.now(), 24133, emptyArray(), "payload")

    private fun fakeRelayClient(url: NormalizedRelayUrl): IRelayClient = Proxy.newProxyInstance(
        IRelayClient::class.java.classLoader,
        arrayOf(IRelayClient::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getUrl" -> url
            "toString" -> url.url
            else -> null
        }
    } as IRelayClient

    @Test
    fun `publishToReplyTargets separates local best-effort from remote confirmation`() = runBlocking {
        val bestEffortCalls = mutableListOf<Set<NormalizedRelayUrl>>()
        val confirmCalls = mutableListOf<Set<NormalizedRelayUrl>>()
        AmberDesktop.engine.publishBestEffortEvent = { _, relays -> bestEffortCalls += relays }
        AmberDesktop.engine.publishReplyEvent = { _, relays ->
            confirmCalls += relays
            true
        }

        val allRelays = setOf(localRelay, remoteOne, remoteTwo)
        assertTrue(AmberDesktop.engine.publishToReplyTargets(dummyEvent(), allRelays, incomingRelay = remoteOne))
        assertEquals(listOf(setOf(localRelay)), bestEffortCalls)
        assertEquals(listOf(setOf(remoteOne, remoteTwo)), confirmCalls)

        bestEffortCalls.clear()
        confirmCalls.clear()
        assertTrue(AmberDesktop.engine.publishToReplyTargets(dummyEvent(), allRelays, incomingRelay = null))
        assertEquals(listOf(setOf(localRelay)), bestEffortCalls)
        assertEquals(listOf(setOf(remoteOne, remoteTwo)), confirmCalls)

        bestEffortCalls.clear()
        confirmCalls.clear()
        assertTrue(AmberDesktop.engine.publishToReplyTargets(dummyEvent(), allRelays, incomingRelay = localRelay))
        assertEquals(listOf(setOf(remoteOne, remoteTwo)), bestEffortCalls)
        assertEquals(listOf(setOf(localRelay)), confirmCalls)
    }

    @Test
    fun `publishToReplyTargets still confirms on remote relays when all remotes are marked dead`() = runBlocking {
        val bestEffortCalls = mutableListOf<Set<NormalizedRelayUrl>>()
        val confirmCalls = mutableListOf<Set<NormalizedRelayUrl>>()
        AmberDesktop.engine.publishBestEffortEvent = { _, relays -> bestEffortCalls += relays }
        AmberDesktop.engine.publishReplyEvent = { _, relays ->
            confirmCalls += relays
            true
        }

        repeat(12) {
            RelayHealthTracker.recordFailure(remoteOne)
            RelayHealthTracker.recordFailure(remoteTwo)
        }
        assertTrue(RelayHealthTracker.isDead(remoteOne))
        assertTrue(RelayHealthTracker.isDead(remoteTwo))

        val allRelays = setOf(localRelay, remoteOne, remoteTwo)
        assertTrue(AmberDesktop.engine.publishToReplyTargets(dummyEvent(), allRelays, incomingRelay = remoteOne))
        assertEquals(listOf(setOf(localRelay)), bestEffortCalls)
        assertEquals(listOf(setOf(remoteOne, remoteTwo)), confirmCalls)
    }

    @Test
    fun `onCannotConnect ignores remote failures while offline and tracks them when online`() {
        RelayConnections.resetIntentionalDisconnectTime()
        NetworkConnectivity.markOffline()

        repeat(15) {
            AmberDesktop.engine.onCannotConnect(fakeRelayClient(remoteOne), "network down")
        }
        assertFalse(RelayHealthTracker.isDead(remoteOne))

        repeat(15) {
            AmberDesktop.engine.onCannotConnect(fakeRelayClient(localRelay), "local refused")
        }
        assertTrue(RelayHealthTracker.isDead(localRelay))

        NetworkConnectivity.clearOffline()
        repeat(15) {
            AmberDesktop.engine.onCannotConnect(fakeRelayClient(remoteOne), "host unreachable")
        }
        assertTrue(RelayHealthTracker.isDead(remoteOne))
    }

    @Test
    fun `resetRelayConnections clears offline state, revives dead relays, and respects lock state`() = runBlocking {
        val account = AccountManager.addAccount(KeyPair(), name = "reset-relays-test")
        val clientHex = KeyPair().pubKey.toHexKey()
        val connPrivKey = generateBunkerPrivKey()
        AmberDesktop.store(account.npub).upsert(
            AppWithPermissions(
                app = AppRecord(
                    key = clientHex,
                    name = "reset-client",
                    relays = listOf(localRelay.url, remoteOne.url),
                    pubKey = account.hexKey,
                    isConnected = true,
                    localKey = connPrivKey,
                ),
            ),
        )

        repeat(12) { RelayHealthTracker.recordFailure(remoteOne) }
        assertTrue(RelayHealthTracker.isDead(remoteOne))
        AmberDesktop.engine.updateFilter()
        assertEquals(setOf(localRelay), AmberDesktop.engine.subscribedRelays.value)

        NetworkConnectivity.markOffline()
        RelayConnections.resetRelayConnections()
        assertFalse(NetworkConnectivity.isOffline)
        assertFalse(RelayHealthTracker.isDead(remoteOne))
        assertEquals(setOf(localRelay, remoteOne), AmberDesktop.engine.subscribedRelays.value)

        AmberDesktop.client.disconnect()
        PassphraseLock.state.value = PassphraseLock.Status.LOCKED
        assertTrue(LockedConnectionIndex.hasEntries())
        NetworkConnectivity.markOffline()
        RelayConnections.resetRelayConnections()
        assertFalse(NetworkConnectivity.isOffline)
        assertTrue(AmberDesktop.client.isActive())
        assertEquals(setOf(localRelay, remoteOne), AmberDesktop.engine.subscribedRelays.value)

        AmberDesktop.client.disconnect()
        LockedConnectionIndex.clear()
        NetworkConnectivity.markOffline()
        RelayConnections.resetRelayConnections()
        assertTrue(NetworkConnectivity.isOffline)
        assertFalse(AmberDesktop.client.isActive())
    }

    @Test
    fun `concurrent resetRelayConnections calls stay serialized and leave client active`() = runBlocking {
        val account = AccountManager.addAccount(KeyPair(), name = "concurrent-reset-test")
        val clientHex = KeyPair().pubKey.toHexKey()
        val connPrivKey = generateBunkerPrivKey()
        AmberDesktop.store(account.npub).upsert(
            AppWithPermissions(
                app = AppRecord(
                    key = clientHex,
                    name = "concurrent-client",
                    relays = listOf(localRelay.url, remoteOne.url),
                    pubKey = account.hexKey,
                    isConnected = true,
                    localKey = connPrivKey,
                ),
            ),
        )

        (1..4).map {
            async(Dispatchers.Default) { RelayConnections.resetRelayConnections() }
        }.awaitAll()

        assertTrue(AmberDesktop.client.isActive())
        assertEquals(setOf(localRelay, remoteOne), AmberDesktop.engine.subscribedRelays.value)
    }
}
