package com.greenart7c3.nostrsigner.service

import android.util.Log
import androidx.collection.LruCache
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.AppDatabase
import com.greenart7c3.nostrsigner.database.ApplicationDaos
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.BunkerEventDao
import com.greenart7c3.nostrsigner.database.BunkerEventEntity
import com.greenart7c3.nostrsigner.database.HistoryDatabase
import com.greenart7c3.nostrsigner.database.LogDatabase
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.okhttp.OkHttpWebSocket
import com.greenart7c3.nostrsigner.relays.AmberRelayStats
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.stats.RelayStats
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebSocket
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebSocketListener
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebsocketBuilder
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip46RemoteSigner.NostrConnectEvent
import com.vitorpamplona.quartz.utils.TimeUtils
import com.vitorpamplona.quartz.utils.cache.LargeCache
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device verification of NIP-46 bunker request deduplication against a real
 * Room SQLite [AppDatabase], real [LruCache], and real [EventNotificationConsumer]
 * under concurrent multi-relay deliveries. Uses throwaway in-memory databases
 * and keys only; no stored account or real network relay is touched.
 */
@RunWith(AndroidJUnit4::class)
class BunkerEventDedupDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun bunkerEventDaoInsertReturnsMinusOneOnConflictAndExactlyOneWinnerConcurrently() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = db.bunkerEventDao()
            val now = TimeUtils.now()

            val first = dao.insert(BunkerEventEntity(0, "seq-event", now))
            val second = dao.insert(BunkerEventEntity(0, "seq-event", now))
            Log.i(TAG, "sequential: first=$first second=$second")
            assertTrue("first insert must return a positive rowId, got $first", first > 0L)
            assertEquals("duplicate insert under IGNORE must return -1L", BunkerEventDao.INSERT_IGNORED, second)

            val startGate = CompletableDeferred<Unit>()
            val results = coroutineScope {
                val jobs = List(20) {
                    async(Dispatchers.IO) {
                        startGate.await()
                        dao.insert(BunkerEventEntity(0, "concurrent-event", now))
                    }
                }
                startGate.complete(Unit)
                jobs.awaitAll()
            }
            val winners = results.count { it != BunkerEventDao.INSERT_IGNORED }
            val ignored = results.count { it == BunkerEventDao.INSERT_IGNORED }
            Log.i(TAG, "20 concurrent inserts: winners=$winners ignored=$ignored results=$results")
            assertEquals("exactly one concurrent insert must win the unique index", 1, winners)
            assertEquals("all other concurrent inserts must return -1L", 19, ignored)
        } finally {
            db.close()
        }
    }

    @Test
    fun concurrentMultiRelayDeliveriesOfOneUnlockedRequestProduceOnlyOneReply() = runBlocking {
        runConcurrentDeliveryScenario(locked = false)
    }

    @Test
    fun concurrentMultiRelayDeliveriesOfOneLockedRequestProduceOnlyOneLockedReply() = runBlocking {
        runConcurrentDeliveryScenario(locked = true)
    }

    private suspend fun runConcurrentDeliveryScenario(locked: Boolean) {
        val harness = ScenarioHarness(context, locked)
        harness.registerClient()
        val accountCache = accountStorageCache()
        val previousLocalKeys = localKeyIndexSnapshot()
        accountCache.put(harness.account.npub, harness.account)
        LocalKeyAccountIndex.replaceAll(
            previousLocalKeys + (harness.connectionPubKey to LocalKeyAccountIndex.Match(harness.account.npub, harness.connectionPrivKey)),
        )

        try {
            val events = createPingEvents(harness.clientSigner, harness.connectionPubKey)
            deliverConcurrently(harness.consumer, events, harness.relays)
            drainScope(harness.consumerScope)
            verifyScenarioResults(harness, events, locked)
        } finally {
            accountCache.remove(harness.account.npub)
            LocalKeyAccountIndex.replaceAll(previousLocalKeys)
            harness.close()
        }
    }

    private suspend fun createPingEvents(clientSigner: NostrSignerInternal, connectionPubKey: String): List<Event> = List(ROUNDS) { round ->
        val requestJson = """{"id":"req-$round","method":"ping","params":[]}"""
        val encrypted = clientSigner.nip44Encrypt(requestJson, connectionPubKey)
        clientSigner.signerSync.sign(
            createdAt = TimeUtils.now(),
            kind = NostrConnectEvent.KIND,
            tags = arrayOf(arrayOf("p", connectionPubKey)),
            content = encrypted,
        )
    }

    private suspend fun deliverConcurrently(
        consumer: EventNotificationConsumer,
        events: List<Event>,
        relays: List<NormalizedRelayUrl>,
    ) {
        for (event in events) {
            val startGate = CompletableDeferred<Unit>()
            coroutineScope {
                val deliveries = relays.map { relay ->
                    async(Dispatchers.IO) {
                        startGate.await()
                        consumer.consume(event, relay)
                    }
                }
                startGate.complete(Unit)
                deliveries.awaitAll()
            }
        }
    }

    private suspend fun verifyScenarioResults(harness: ScenarioHarness, events: List<Event>, locked: Boolean) {
        val logs = harness.logDb.readDao().getLogs().first()
        val expectedLogPrefix = if (locked) "Device locked: rejected request " else "Decrypted request "
        val processedLogCount = logs.filter { it.message.startsWith(expectedLogPrefix) }.sumOf { it.repeatCount }
        val decryptedBodyLogCount = logs.filter { it.message.startsWith("New event {") }.sumOf { it.repeatCount }
        val replyCount = harness.publishedEvents.size

        Log.i(
            TAG,
            "locked=$locked rounds=$ROUNDS relays=$CONCURRENT_RELAYS replies=$replyCount processedLogs=$processedLogCount notifyEntries=$decryptedBodyLogCount cacheSize=${harness.notificationCache.size()}",
        )

        assertEquals("locked=$locked: expected exactly one reply per request", ROUNDS, replyCount)
        assertEquals("locked=$locked: expected exactly one processed request log per request", ROUNDS, processedLogCount)
        if (!locked) {
            assertEquals("unlocked: losing deliveries must not enter notify() or decrypt", ROUNDS, decryptedBodyLogCount)
        }
        for (event in events) {
            assertEquals("claimed event must stay in notificationCache for computeSince", event.createdAt, harness.notificationCache[event.id])
        }
    }

    private suspend fun drainScope(scope: CoroutineScope) {
        val job = scope.coroutineContext[Job]!!
        while (true) {
            val activeChildren = job.children.toList()
            if (activeChildren.isEmpty()) break
            activeChildren.joinAll()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun accountStorageCache(): LargeCache<String, Account> {
        val field = AccountStorage::class.java.getDeclaredField("accountCache").apply { isAccessible = true }
        return field.get(AccountStorage) as LargeCache<String, Account>
    }

    @Suppress("UNCHECKED_CAST")
    private fun localKeyIndexSnapshot(): Map<String, LocalKeyAccountIndex.Match> {
        val field = LocalKeyAccountIndex::class.java.getDeclaredField("byLocalPubKey").apply { isAccessible = true }
        return field.get(LocalKeyAccountIndex) as Map<String, LocalKeyAccountIndex.Match>
    }

    private class ScenarioHarness(context: android.content.Context, locked: Boolean) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val consumerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val settingsStore = FakeSettingsStore()
        private val appDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val logDb = Room.inMemoryDatabaseBuilder(context, LogDatabase::class.java).build().also {
            it.settingsStore = settingsStore
        }
        private val historyDb = Room.inMemoryDatabaseBuilder(context, HistoryDatabase::class.java).build().also {
            it.settingsStore = settingsStore
        }
        private val daos = ApplicationDaos.cached(ApplicationDaos.of(appDb))
        private val accountRepository = FakeAccountRepository(appDb, daos, logDb, historyDb)
        val publishedEvents = CopyOnWriteArrayList<String>()
        private val fakeRelayClient = FakeRelayClient(context, settingsStore, scope, publishedEvents)
        private val localBunkerRelay = LocalBunkerRelayServer(context, settingsStore, accountRepository, fakeRelayClient)
        private val bunkerResponder = BunkerResponder(
            appContext = context,
            settingsStore = settingsStore,
            accountRepository = accountRepository,
            relayClient = fakeRelayClient,
            scope = consumerScope,
            localBunkerRelay = localBunkerRelay,
        ) { null }
        val notificationCache = LruCache<String, Long>(512)
        val consumer = EventNotificationConsumer(
            applicationContext = context,
            settingsStore = settingsStore,
            accountRepository = accountRepository,
            scope = consumerScope,
            notificationCache = notificationCache,
            bunkerResponder = bunkerResponder,
        ) {}
        val account = Account(
            signer = NostrSignerInternal(KeyPair()),
            name = MutableStateFlow(""),
            picture = MutableStateFlow(""),
            signPolicy = 2,
            didBackup = false,
            scope = scope,
            keyAccessCheck = if (locked) {
                { throw SecurityException("device locked") }
            } else {
                {}
            },
        )
        val clientSigner = NostrSignerInternal(KeyPair())
        private val connectionKeyPair = KeyPair()
        val connectionPubKey = connectionKeyPair.pubKey.toHexKey()
        val connectionPrivKey = connectionKeyPair.privKey!!.toHexKey()
        val relays = List(CONCURRENT_RELAYS) { NormalizedRelayUrl("wss://relay-$it.example.com/") }

        suspend fun registerClient() {
            daos.applicationWriteDao.insertApplication(
                ApplicationEntity.empty().copy(
                    key = clientSigner.keyPair.pubKey.toHexKey(),
                    name = "DedupTestClient",
                    relays = listOf(relays.first()),
                    pubKey = account.hexKey,
                    isConnected = true,
                    signPolicy = 2,
                    localKey = connectionPrivKey,
                ),
            )
        }

        fun close() {
            consumerScope.cancel()
            fakeRelayClient.client.disconnect()
            scope.cancel()
            appDb.close()
            logDb.close()
            historyDb.close()
        }
    }

    private class FakeSettingsStore : SettingsStore {
        override var settings: AmberSettings = AmberSettings(privacyMode = false)
        override val themeMode: MutableStateFlow<ThemeMode> = MutableStateFlow(ThemeMode.SYSTEM)
    }

    private class FakeAccountRepository(
        private val appDb: AppDatabase,
        private val applicationDaos: ApplicationDaos,
        private val logDb: LogDatabase,
        private val historyDb: HistoryDatabase,
    ) : AccountRepository {
        override fun getDatabase(npub: String): AppDatabase = appDb

        override fun daos(npub: String): ApplicationDaos = applicationDaos

        override fun getLogDatabase(npub: String): LogDatabase = logDb

        override fun getHistoryDatabase(npub: String): HistoryDatabase = historyDb

        override fun closeDatabasesFor(npub: String) = Unit

        override fun getSavedRelays(account: Account): Set<NormalizedRelayUrl> = emptySet()

        override val keystoreFailedAccounts: MutableStateFlow<List<String>> = MutableStateFlow(emptyList())
    }

    private class FakeRelayClient(
        context: android.content.Context,
        settingsStore: SettingsStore,
        scope: CoroutineScope,
        publishedEvents: CopyOnWriteArrayList<String>,
    ) : RelayClient {
        private val builder = FakeWebsocketBuilder(scope, publishedEvents)
        override val client: NostrClient = NostrClient(builder, scope)
        override val factory: OkHttpWebSocket.Builder = OkHttpWebSocket.Builder({ OkHttpClient() })
        override val relayStats: RelayStats = RelayStats(client)
        override val stats: AmberRelayStats = AmberRelayStats(client, context, settingsStore, relayStats, scope)
        override var intentionalDisconnectTime: Long = 0L

        override suspend fun checkForNewRelaysAndUpdateAllFilters(shouldReconnect: Boolean) = Unit

        override fun reconnect() = Unit

        override fun disconnectIntentionally() = Unit

        override fun isSocksProxyAlive(proxyHost: String, proxyPort: Int): Boolean = true

        override suspend fun resubscribeAll() = Unit

        override suspend fun resetRelayConnections(reason: String) = Unit

        override fun ensureConnected() {
            client.connect()
        }
    }

    private class FakeWebsocketBuilder(
        private val scope: CoroutineScope,
        private val publishedEvents: CopyOnWriteArrayList<String>,
    ) : WebsocketBuilder {
        override fun build(url: NormalizedRelayUrl, out: WebSocketListener): WebSocket = FakeWebSocket(scope, out, publishedEvents)

        override fun canConnect(url: NormalizedRelayUrl): Boolean = true
    }

    private class FakeWebSocket(
        private val scope: CoroutineScope,
        private val out: WebSocketListener,
        private val publishedEvents: CopyOnWriteArrayList<String>,
    ) : WebSocket {
        private val connected = AtomicBoolean(false)

        override fun needsReconnect(): Boolean = !connected.get()

        override fun connect() {
            if (!connected.compareAndSet(false, true)) return
            scope.launch {
                out.onOpen(1, false)
            }
        }

        override fun disconnect() {
            if (!connected.compareAndSet(true, false)) return
            out.onClosed(1000, "closed")
        }

        override fun send(msg: String): Boolean {
            if (!connected.get()) return false
            val parsed = runCatching { Json.parseToJsonElement(msg).jsonArray }.getOrNull() ?: return true
            if (parsed.firstOrNull()?.jsonPrimitive?.content == "EVENT" && parsed.size >= 2) {
                val eventId = parsed[1].jsonObject["id"]?.jsonPrimitive?.content ?: return true
                publishedEvents.add(eventId)
                scope.launch {
                    out.onMessage("""["OK","$eventId",true,""]""")
                }
            }
            return true
        }
    }

    private companion object {
        const val TAG = "BunkerEventDedupTest"
        const val CONCURRENT_RELAYS = 16
        const val ROUNDS = 10
    }
}
