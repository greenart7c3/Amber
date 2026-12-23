package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.asJsonArrayOrNull
import com.greenart7c3.nostrsigner.common.asJsonObjectOrNull
import com.greenart7c3.nostrsigner.common.generateBunkerPrivKey
import com.greenart7c3.nostrsigner.common.nip44v3.Nip44v3
import com.greenart7c3.nostrsigner.common.stringValueOrNull
import com.greenart7c3.nostrsigner.desktop.core.AccountManager
import com.greenart7c3.nostrsigner.desktop.core.AccountsStore
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.AppRecord
import com.greenart7c3.nostrsigner.desktop.core.AppWithPermissions
import com.greenart7c3.nostrsigner.desktop.core.BunkerRelays
import com.greenart7c3.nostrsigner.desktop.core.DeleteAfterType
import com.greenart7c3.nostrsigner.desktop.core.EncryptedContent
import com.greenart7c3.nostrsigner.desktop.core.EncryptedContentType
import com.greenart7c3.nostrsigner.desktop.core.LocalBunkerRelay
import com.greenart7c3.nostrsigner.desktop.core.LocalRelays
import com.greenart7c3.nostrsigner.desktop.core.LocalSignerLines
import com.greenart7c3.nostrsigner.desktop.core.LocalSignerProtocol
import com.greenart7c3.nostrsigner.desktop.core.NetworkConnectivity
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.PendingBunkerRequest
import com.greenart7c3.nostrsigner.desktop.core.PendingErrors
import com.greenart7c3.nostrsigner.desktop.core.ProfileFetcher
import com.greenart7c3.nostrsigner.desktop.core.RelayConnections
import com.greenart7c3.nostrsigner.desktop.core.RelayHttpClients
import com.greenart7c3.nostrsigner.desktop.core.RememberType
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import com.greenart7c3.nostrsigner.desktop.core.Strings
import com.greenart7c3.nostrsigner.desktop.core.TorManager
import com.greenart7c3.nostrsigner.desktop.core.TorMode
import com.greenart7c3.nostrsigner.desktop.core.addNostrConnect
import com.greenart7c3.nostrsigner.desktop.core.addPending
import com.greenart7c3.nostrsigner.desktop.core.computeResult
import com.greenart7c3.nostrsigner.desktop.core.contentPermissionType
import com.greenart7c3.nostrsigner.desktop.core.createBunkerConnection
import com.greenart7c3.nostrsigner.desktop.core.describe
import com.greenart7c3.nostrsigner.desktop.core.intValueOrNull
import com.greenart7c3.nostrsigner.desktop.core.longValueOrNull
import com.greenart7c3.nostrsigner.desktop.core.openSealForPreview
import com.greenart7c3.nostrsigner.desktop.core.pruneExpired
import com.greenart7c3.nostrsigner.desktop.core.pruneExpiredApplications
import com.greenart7c3.nostrsigner.desktop.core.rememberTypeDisplayOrder
import com.greenart7c3.nostrsigner.desktop.core.sendResponse
import com.greenart7c3.nostrsigner.desktop.core.toShortenHex
import com.greenart7c3.nostrsigner.desktop.core.toTagLists
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.metadata.MetadataEvent
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.nip01Core.signers.EventTemplate
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestSign
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import com.vitorpamplona.quartz.nip65RelayList.AdvertisedRelayListEvent
import com.vitorpamplona.quartz.utils.TimeUtils
import java.io.ByteArrayInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class DesktopCoreLogicCoverageTest {
    @get:Rule
    val cleanup = DesktopSingletonCleanupRule()

    private var savedLanguage: String = "en"
    private var savedProbeSocket: ((InetSocketAddress) -> Socket)? = null

    @Before
    fun setUp() {
        savedLanguage = Strings.currentLanguage.value
        savedProbeSocket = NetworkConnectivity.newProbeSocket
        ProfileFetcher.resetForTest()
        NetworkConnectivity.resetForTest()
        TorManager.resetForTest()
    }

    @After
    fun tearDown() {
        Strings.setLanguage(savedLanguage)
        savedProbeSocket?.let { NetworkConnectivity.newProbeSocket = it }
        ProfileFetcher.resetForTest()
        NetworkConnectivity.resetForTest()
        TorManager.resetForTest()
        LocalBunkerRelay.stop()
    }

    @Test
    fun computedResultAndSealPreviewCoverAllSupportedAndErrorBranches(): Unit = runBlocking {
        val acc = AccountManager.addAccount(KeyPair(), name = "Signer")
        val peer = KeyPair()
        val peerHex = peer.pubKey.toHexKey()

        assertEquals("ack", computeResult(BunkerRequest("1", "connect", emptyArray()), SignerType.CONNECT, acc).result)
        assertEquals(acc.hexKey, computeResult(BunkerRequest("2", "get_public_key", emptyArray()), SignerType.GET_PUBLIC_KEY, acc).result)
        assertEquals("pong", computeResult(BunkerRequest("3", "ping", emptyArray()), SignerType.PING, acc).result)

        val noteTemplate = EventTemplate<Event>(TimeUtils.now(), 1, emptyArray(), "hello")
        assertTrue(computeResult(BunkerRequestSign("4", noteTemplate), SignerType.SIGN_EVENT, acc).result.contains("hello"))

        val ambiguousAuth = EventTemplate<Event>(TimeUtils.now(), 22242, arrayOf(arrayOf("relay", "wss://a.example/"), arrayOf("relay", "wss://b.example/")), "")
        assertTrue(runCatching { computeResult(BunkerRequestSign("5", ambiguousAuth), SignerType.SIGN_EVENT, acc) }.isFailure)

        val enc04 = computeResult(BunkerRequest("6", "nip04_encrypt", arrayOf(peerHex, "secret04")), SignerType.NIP04_ENCRYPT, acc)
        assertEquals("secret04", computeResult(BunkerRequest("7", "nip04_decrypt", arrayOf(peerHex, enc04.result)), SignerType.NIP04_DECRYPT, acc).result)

        val enc44 = computeResult(BunkerRequest("8", "nip44_encrypt", arrayOf(peerHex, "secret44")), SignerType.NIP44_ENCRYPT, acc)
        assertEquals("secret44", computeResult(BunkerRequest("9", "nip44_decrypt", arrayOf(peerHex, enc44.result)), SignerType.NIP44_DECRYPT, acc).result)

        val payloadB64 = Base64.encode("v3-body".toByteArray())
        val encV3 = computeResult(BunkerRequest("10", "nip44v3_encrypt", arrayOf(peerHex, "14", "chat", payloadB64)), SignerType.NIP44_V3_ENCRYPT, acc)
        assertEquals("v3-body", String(Nip44v3.decrypt(encV3.result, peer.privKey!!, acc.signer.keyPair.pubKey, 14, "chat")))
        assertEquals(payloadB64, computeResult(BunkerRequest("11", "nip44v3_decrypt", arrayOf(peerHex, "14", "chat", encV3.result)), SignerType.NIP44_V3_DECRYPT, acc).result)

        assertTrue(runCatching { computeResult(BunkerRequest("12", "nip44v3_encrypt", arrayOf(peerHex, "bad", "chat", payloadB64)), SignerType.NIP44_V3_ENCRYPT, acc) }.isFailure)
        assertTrue(runCatching { computeResult(BunkerRequest("13", "unknown", emptyArray()), SignerType.INVALID, acc) }.isFailure)

        val innerEncrypted = acc.nip44Encrypt("sealed-rumor", acc.hexKey)
        assertEquals("sealed-rumor", openSealForPreview("""{"kind":13,"content":"$innerEncrypted"}""", acc))
        assertEquals("bad-cipher", openSealForPreview("""{"kind":13,"content":"bad-cipher"}""", acc))
        assertEquals("", openSealForPreview("""{"kind":1,"content":"nope"}""", acc))
        assertEquals("", openSealForPreview("plain text", acc))
    }

    @Test
    fun modelsJsonValuesLocalSignerLinesAndStringsCoverAllBranches() {
        Strings.install()
        assertEquals("pt-BR", Strings.matchSystemLanguage(Locale.forLanguageTag("pt-BR")))
        assertEquals("de", Strings.matchSystemLanguage(Locale.forLanguageTag("de-AT")))
        assertEquals("en", Strings.matchSystemLanguage(Locale.forLanguageTag("xx-YY")))
        Strings.setLanguage("en")

        RememberType.entries.forEach { type ->
            assertTrue(type.label().isNotBlank())
            assertTrue(type.shortLabel().isNotBlank())
            type.acceptUntil()
        }
        assertTrue(rememberTypeDisplayOrder.contains(RememberType.ALWAYS))

        DeleteAfterType.entries.forEach { type ->
            assertTrue(type.label().isNotBlank())
            if (type == DeleteAfterType.NEVER) assertEquals(0L, type.deleteAt(1000L)) else assertTrue(type.deleteAt(1000L) > 1000L)
        }

        assertEquals(EncryptedContent(EncryptedContentType.EVENT, 1), EncryptedContent.classify("""{"kind":1}"""))
        assertEquals(EncryptedContent(EncryptedContentType.TAG_ARRAY), EncryptedContent.classify("""[["p","abc"]]"""))
        assertEquals(EncryptedContent(EncryptedContentType.CLEAR_TEXT), EncryptedContent.classify("""[[1,2]]"""))
        assertEquals(EncryptedContent(EncryptedContentType.CLEAR_TEXT), EncryptedContent.classify("hello"))

        assertEquals("ENCRYPT_CLEAR_TEXT", SignerType.NIP44_ENCRYPT.contentPermissionType(null))
        assertEquals("DECRYPT_TAG_ARRAY", SignerType.NIP04_DECRYPT.contentPermissionType(EncryptedContent(EncryptedContentType.TAG_ARRAY)))
        assertEquals("SIGN_EVENT", SignerType.SIGN_EVENT.contentPermissionType(null))

        SignerType.entries.forEach { assertTrue(it.describe(1).isNotBlank()) }
        listOf(SignerType.NIP04_ENCRYPT, SignerType.NIP04_DECRYPT, SignerType.NIP44_ENCRYPT, SignerType.NIP44_DECRYPT).forEach { type ->
            assertTrue(type.describe(null, EncryptedContent(EncryptedContentType.EVENT, 1)).isNotBlank())
            assertTrue(type.describe(null, EncryptedContent(EncryptedContentType.TAG_ARRAY)).isNotBlank())
            assertTrue(type.describe(null, EncryptedContent(EncryptedContentType.CLEAR_TEXT)).isNotBlank())
            assertTrue(type.describe(null, null).isNotBlank())
        }

        assertEquals("short", "short".toShortenHex())
        assertTrue("a".repeat(64).toShortenHex().contains("…"))

        val obj = AmberJson.parse("""{"i":42,"d":42.5,"l":99999999999,"s":"x","n":null,"tags":[["p","1",null,{}]]}""").asJsonObjectOrNull()!!
        assertEquals(42, obj["i"].intValueOrNull())
        assertEquals(42, obj["d"].intValueOrNull())
        assertNull(obj["s"].intValueOrNull())
        assertNull(obj["n"].intValueOrNull())
        assertEquals(99999999999L, obj["l"].longValueOrNull())
        assertEquals(42L, obj["d"].longValueOrNull())
        assertNull(obj["s"].longValueOrNull())
        assertEquals(listOf(listOf("p", "1", "null", "")), obj["tags"].toTagLists())

        val linesInput = ByteArrayInputStream("first\r\nsecond".toByteArray())
        assertEquals("first", LocalSignerLines.next(linesInput))
        assertEquals("second", LocalSignerLines.next(linesInput))
        assertNull(LocalSignerLines.next(linesInput))
        val tooLong = ByteArrayInputStream(ByteArray(LocalSignerProtocol.MAX_LINE_BYTES + 2) { 'a'.code.toByte() })
        assertThrows(LocalSignerLines.LineTooLongException::class.java) { LocalSignerLines.next(tooLong) }
    }

    @Test
    fun amberDesktopAndBunkerRelaysCoverOwnersSendersPortsAndEviction(): Unit = runBlocking {
        val acc = AccountManager.addAccount(KeyPair(), name = "RelaysAcc")
        assertNotNull(AmberDesktop.loadedAccount(acc.npub))
        AmberDesktop.loadAllStores()
        AmberDesktop.rewriteAllStores()

        val activeKey = "a".repeat(64)
        val expiredKey = "b".repeat(64)
        val relayUrl = RelayUrlNormalizer.normalize("wss://conn-owner.example/")
        val store = AmberDesktop.store(acc.npub)
        store.upsert(AppWithPermissions(AppRecord(key = activeKey, name = "ActiveApp", relays = listOf(relayUrl.url), pubKey = acc.hexKey, localKey = generateBunkerPrivKey())))
        store.upsert(AppWithPermissions(AppRecord(key = expiredKey, name = "ExpiredApp", relays = listOf(relayUrl.url), pubKey = acc.hexKey, deleteAfter = 1L)))

        val senders = BunkerRelays.approvedRelaySenders()
        assertTrue(activeKey in senders)
        assertFalse(expiredKey in senders)
        assertTrue(BunkerRelays.savedRelays(acc.npub).contains(relayUrl))

        val owners = withTimeout(2_000) { BunkerRelays.connectionRelayOwnersFlow().first { it.isNotEmpty() } }
        assertTrue(owners.containsKey(relayUrl))

        val port = BunkerRelays.localBunkerPort()
        assertTrue(port > 0)
        store.upsert(AppWithPermissions(AppRecord(key = "local-user", relays = listOf("ws://127.0.0.1:$port/"), pubKey = acc.hexKey)))
        assertNotNull(BunkerRelays.changeLocalBunkerPort(port + 1))
        store.delete("local-user")
        SettingsStore.update { it.copy(localBunkerServer = false) }
        assertNull(BunkerRelays.changeLocalBunkerPort(48619))
        assertEquals(48619, SettingsStore.settings.value.localBunkerPort)

        AmberDesktop.evictAllAccounts()
        assertNull(AmberDesktop.loadedAccount(acc.npub))
    }

    @Test
    fun relayConnectionsRelayNetworkAndBunkerConnectionsCoverRemainingBranches(): Unit = runBlocking {
        val acc = AccountManager.addAccount(KeyPair(), name = "ConnAcc")
        val relayUrl = RelayUrlNormalizer.normalize("wss://conn-net.example/")

        assertTrue(AmberDesktop.newBunkerRelays().isNotEmpty())
        RelayConnections.disconnectIntentionally()
        assertTrue(RelayConnections.intentionalDisconnectTime > 0L)
        RelayConnections.applyTorSettings()
        RelayConnections.reconnect()

        PassphraseLock.state.value = PassphraseLock.Status.LOCKED
        RelayConnections.redialRelays()
        RelayConnections.reconnect()
        PassphraseLock.state.value = PassphraseLock.Status.DISABLED

        assertTrue(LocalRelays.isLocal("ws://127.0.0.1:48619/"))
        assertTrue(LocalRelays.isOnion("ws://abcdef.onion/"))
        assertTrue(LocalRelays.isInsecure("ws://public.example.com/"))
        assertEquals(9050, RelayHttpClients.socksPortFor("wss://public.example/", TorMode.EXTERNAL, 9050, 9150))
        assertEquals(9150, RelayHttpClients.socksPortFor("wss://public.example/", TorMode.BUILTIN, 9050, 9150))
        assertNull(RelayHttpClients.socksPortFor("ws://127.0.0.1:48619/", TorMode.EXTERNAL, 9050, 9150))
        assertNotNull(RelayHttpClients.clientFor("ws://127.0.0.1:48619/"))
        SettingsStore.update { it.copy(torMode = TorMode.EXTERNAL, proxyPort = 9050) }
        assertNotNull(RelayHttpClients.clientFor(relayUrl))
        assertFalse(RelayHttpClients.isSocksProxyAlive(0))
        assertFalse(RelayHttpClients.isSocksProxyAlive(70_000))
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { ss ->
            assertTrue(RelayHttpClients.isSocksProxyAlive(ss.localPort))
        }

        assertTrue(AmberDesktop.engine.createBunkerConnection(acc, "CreatedBunker", listOf(relayUrl)).startsWith("bunker://"))
        assertNotNull(AmberDesktop.engine.addNostrConnect("not-valid", acc))
        val clientPub = KeyPair().pubKey.toHexKey()
        assertNull(AmberDesktop.engine.addNostrConnect("nostrconnect://$clientPub?relay=wss%3A%2F%2Frelay.example.com&secret=s1&name=MyApp", acc))
        AmberDesktop.engine.pruneExpiredApplications()

        val expiredReq = PendingBunkerRequest(BunkerRequest("exp-1", "ping", emptyArray()), SignerType.PING, acc, clientPub, emptyList(), expiresAt = 1L)
        AmberDesktop.engine.addPending(expiredReq)
        AmberDesktop.engine.pruneExpired(now = 10L)
        assertTrue(AmberDesktop.engine.pending.value.none { it.request.id == "exp-1" })
        assertFalse(AmberDesktop.engine.sendResponse(acc, "", clientPub, EncryptionType.NIP44, BunkerResponse("r1", "ok", null), emptyList()))
        assertEquals("request expired", PendingErrors.REQUEST_EXPIRED)
    }

    @Test
    fun profileFetcherRunsTwoStageDiscoveryAndRefreshAll(): Unit = runBlocking {
        val acc = AccountManager.addAccount(KeyPair(), name = "")
        val stage1Relay = RelayUrlNormalizer.normalize("wss://profile-stage1.example/")
        val stage2Relay = RelayUrlNormalizer.normalize("wss://profile-stage2.example/")
        val relayListEvent = acc.signSync<Event>(TimeUtils.now() - 10, AdvertisedRelayListEvent.KIND, arrayOf(arrayOf("r", stage2Relay.url, "write")), "")
        val metadataEvent = acc.signSync<Event>(TimeUtils.now(), MetadataEvent.KIND, emptyArray(), """{"name":"FetchedAlice","picture":"https://img.example/a.png"}""")

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            SettingsStore.update { it.copy(fetchProfiles = true, defaultProfileRelays = listOf(stage1Relay.url)) }
            ProfileFetcher.flushDelayMs = 10L
            ProfileFetcher.eoseTimeoutMs = 200L
            ProfileFetcher.clientFactory = {
                fakeNostrClient(scope) { sock, raw ->
                    val arr = AmberJson.parse(raw).asJsonArrayOrNull() ?: return@fakeNostrClient
                    if (arr.firstOrNull()?.stringValueOrNull() == "REQ") {
                        val sub = arr[1].stringValueOrNull().orEmpty()
                        if (sock.url == stage1Relay) sock.emitMessage("""["EVENT","$sub",${relayListEvent.toJson()}]""")
                        if (sock.url == stage2Relay) sock.emitMessage("""["EVENT","$sub",${metadataEvent.toJson()}]""")
                        sock.emitMessage("""["EOSE","$sub"]""")
                    }
                }
            }

            ProfileFetcher.refresh(acc.npub)
            withTimeout(2_000) { acc.name.first { it == "FetchedAlice" } }
            assertEquals("FetchedAlice", AccountsStore.get(acc.npub)?.name)
            assertTrue(AccountsStore.get(acc.npub)?.userRelays.orEmpty().contains(stage2Relay.url))

            ProfileFetcher.refreshAll()
            withTimeout(2_000) {
                while (ProfileFetcher.isRefreshing.value) delay(10)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun networkConnectivityStartHandlesOfflineAndOnlineTransitions(): Unit = runBlocking {
        val probeSeq = AtomicInteger(0)
        NetworkConnectivity.checkIntervalMs = 15L
        NetworkConnectivity.updateFilterPeriodMs = 20L
        NetworkConnectivity.newProbeSocket = {
            object : Socket() {
                override fun connect(endpoint: SocketAddress?, timeout: Int) {
                    val step = probeSeq.getAndIncrement()
                    if (step in 2..3) throw java.io.IOException("offline")
                }
            }
        }
        val connScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            NetworkConnectivity.start(connScope)
            withTimeout(2_000) {
                while (probeSeq.get() < 6) delay(10)
            }
        } finally {
            connScope.cancel()
        }
    }
}
