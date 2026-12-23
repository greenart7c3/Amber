package com.greenart7c3.nostrsigner.service

import androidx.collection.LruCache
import androidx.core.content.ContextCompat
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.database.AppDatabase
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationDaos
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationListDao
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.crypto.verify
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EventMessage
import com.vitorpamplona.quartz.nip01Core.relay.filters.Filter
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.tags.people.PTag
import com.vitorpamplona.quartz.nip01Core.tags.people.taggedUsers
import com.vitorpamplona.quartz.nip46RemoteSigner.NostrConnectEvent
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class NotificationSubscriptionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sentSubIds = Collections.synchronizedList(mutableListOf<String>())
    private val sentFilters = Collections.synchronizedList(mutableListOf<Map<NormalizedRelayUrl, List<Filter>>>())
    private lateinit var client: NostrClient
    private lateinit var dao: ApplicationDao
    private lateinit var listDao: ApplicationListDao
    private lateinit var account: Account
    private lateinit var subscription: NotificationSubscription

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(LocalPreferences, AccountStorage, AmberLog)
            mockkStatic(ContextCompat::class)
            mockkStatic("com.vitorpamplona.quartz.nip01Core.crypto.EventExtKt")
            mockkStatic("com.vitorpamplona.quartz.nip01Core.tags.people.EventExtKt")
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkStatic(ContextCompat::class)
            unmockkStatic("com.vitorpamplona.quartz.nip01Core.crypto.EventExtKt")
            unmockkStatic("com.vitorpamplona.quartz.nip01Core.tags.people.EventExtKt")
            unmockkObject(LocalPreferences, AccountStorage, AmberLog)
        }
    }

    @Before
    fun setUp() {
        clearMocks(LocalPreferences, AccountStorage, AmberLog, answers = true, recordedCalls = true)
        clearStaticMockk(
            ContextCompat::class,
            Class.forName("com.vitorpamplona.quartz.nip01Core.crypto.EventExtKt").kotlin,
            Class.forName("com.vitorpamplona.quartz.nip01Core.tags.people.EventExtKt").kotlin,
        )
        client = mockk(relaxed = true)
        every { client.subscribe(capture(sentSubIds), capture(sentFilters)) } returns Unit

        dao = mockk()
        listDao = mockk()
        val database = mockk<AppDatabase>()
        every { database.dao() } returns dao
        every { database.applicationListDao() } returns listDao

        val amber = mockk<Amber>(relaxed = true)
        every { amber.accountDatabases.getDatabase(any()) } returns database
        every { amber.accountDatabases.daos(any()) } answers { ApplicationDaos.cached(ApplicationDaos(dao, listDao, mockk(), mockk(), mockk(), mockk())) }
        every { amber.notificationCache } returns LruCache(512)

        account = newTestAccount(scope)
        coEvery { AccountStorage.all(any()) } returns listOf(account)

        subscription = NotificationSubscription(client, mockk(relaxed = true), settingsStore = amber, accountRepository = amber.accountDatabases, bunkerResponder = mockk(relaxed = true), scope = amber.applicationIOScope, notificationCache = amber.notificationCache)
    }

    @After
    fun tearDown() {
        LocalKeyAccountIndex.replaceAll(emptyMap())
        scope.cancel()
    }

    private fun connection() = ApplicationEntity.empty().copy(
        key = "conn1",
        relays = listOf(NormalizedRelayUrl("wss://relay1.example.com")),
        localKey = "ab".repeat(32),
    )

    @Test
    fun `updateFilter subscribes a connection with a local key`() = runBlocking {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        coEvery { dao.getAll(account.hexKey) } returns listOf(connection())
        every { listDao.getAllRelayLists() } returns emptyList()

        subscription.updateFilter()

        assertEquals(1, sentSubIds.size)
    }

    @Test
    fun `connections sharing a relay share one subscription on it`() = runBlocking {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        val relay = NormalizedRelayUrl("wss://relay1.example.com")
        val connections = (1..25).map { i ->
            connection().copy(key = "conn$i", localKey = "%064x".format(i))
        }
        coEvery { dao.getAll(account.hexKey) } returns connections
        every { listDao.getAllRelayLists() } returns emptyList()

        subscription.updateFilter()

        val subIdsOnRelay = sentSubIds.zip(sentFilters).filter { (_, filters) -> relay in filters }.map { it.first }.toSet()
        assertEquals(1, subIdsOnRelay.size)
        val listenedKeys = sentFilters.flatMap { it[relay].orEmpty() }.flatMap { it.tags.orEmpty()["p"].orEmpty() }.toSet()
        assertEquals(connections.map { it.localPubKey }.toSet(), listenedKeys)
    }

    @Test
    fun `updateFilter reuses the same subscription id on refresh`() = runBlocking {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        coEvery { dao.getAll(account.hexKey) } returns listOf(connection())
        every { listDao.getAllRelayLists() } returns emptyList()

        subscription.updateFilter()
        subscription.updateFilter()

        assertEquals(2, sentSubIds.size)
        assertEquals(sentSubIds[0], sentSubIds[1])
    }

    @Test
    fun `updateFilter unsubscribes connections that disappeared`() = runBlocking {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        coEvery { dao.getAll(account.hexKey) } returns listOf(connection())
        every { listDao.getAllRelayLists() } returns emptyList()
        subscription.updateFilter()
        val subId = sentSubIds.single()

        coEvery { dao.getAll(account.hexKey) } returns emptyList()
        subscription.updateFilter()

        verify(exactly = 1) { client.unsubscribe(subId) }
    }

    @Test
    fun `updateFilter closeAllSubs and onIncomingMessage do not throw when run concurrently`() {
        coEvery { dao.getAll(account.hexKey) } returns listOf(connection())
        every { listDao.getAllRelayLists() } returns emptyList()

        val relay = mockk<IRelayClient>()
        val event = mockk<Event>(relaxed = true)

        val errors = Collections.synchronizedList(mutableListOf<Throwable>())
        val threads = mutableListOf<Thread>()

        repeat(2) {
            threads += Thread {
                repeat(100) {
                    try {
                        runBlocking { subscription.updateFilter() }
                    } catch (e: Throwable) {
                        errors.add(e)
                    }
                }
            }
        }
        threads += Thread {
            repeat(100) {
                try {
                    subscription.closeAllSubs()
                } catch (e: Throwable) {
                    errors.add(e)
                }
            }
        }
        repeat(2) {
            threads += Thread {
                repeat(300) { i ->
                    try {
                        runBlocking { subscription.onIncomingMessage(relay, "", EventMessage("unknown-sub-$i", event)) }
                    } catch (e: Throwable) {
                        errors.add(e)
                    }
                }
            }
        }

        threads.forEach { it.start() }
        threads.forEach { it.join() }

        assertTrue(
            "Expected no exceptions, got: ${errors.firstOrNull()?.stackTraceToString()}",
            errors.isEmpty(),
        )
    }

    @Test
    fun `all endpoint routes exist before the first subscription becomes live`() = runBlocking {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        val first = connection()
        val second = connection().copy(key = "conn2", localKey = "cd".repeat(32))
        coEvery { dao.getAll(account.hexKey) } returns listOf(first, second)
        every { client.subscribe(any(), any()) } answers {
            assertEquals(account.npub, LocalKeyAccountIndex.lookup(first.localPubKey)?.npub)
            assertEquals(account.npub, LocalKeyAccountIndex.lookup(second.localPubKey)?.npub)
        }
        subscription.updateFilter()
        verify(exactly = 1) { client.subscribe(any(), any()) }
    }

    @Test
    fun `overlapping refreshes cannot restore an older routing snapshot`() = runBlocking {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val old = connection()
        val added = connection().copy(key = "conn2", localKey = "cd".repeat(32))
        var reads = 0
        coEvery { dao.getAll(account.hexKey) } coAnswers {
            reads++
            if (reads == 1) {
                started.complete(Unit)
                release.await()
                listOf(old)
            } else {
                listOf(added)
            }
        }
        val first = async(start = CoroutineStart.UNDISPATCHED) { subscription.updateFilter() }
        started.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) { subscription.updateFilter() }
        assertEquals(1, reads)
        release.complete(Unit)
        first.await()
        second.await()
        assertNull(LocalKeyAccountIndex.lookup(old.localPubKey))
        assertEquals(account.npub, LocalKeyAccountIndex.lookup(added.localPubKey)?.npub)
    }

    @Test
    fun `close during a suspended refresh prevents that refresh from resubscribing`() = runBlocking {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        coEvery { dao.getAll(account.hexKey) } coAnswers {
            started.complete(Unit)
            release.await()
            listOf(connection())
        }
        val refreshing = async(start = CoroutineStart.UNDISPATCHED) { subscription.updateFilter() }
        started.await()
        subscription.closeAllSubs()
        release.complete(Unit)
        refreshing.await()
        verify(exactly = 0) { client.subscribe(any(), any()) }
        assertNull(LocalKeyAccountIndex.lookup(connection().localPubKey))
    }

    @Test
    fun `close cancels refreshes already queued behind another refresh`() = runBlocking {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var reads = 0
        coEvery { dao.getAll(account.hexKey) } coAnswers {
            reads++
            if (reads == 1) {
                started.complete(Unit)
                release.await()
            }
            listOf(connection())
        }
        val first = async(start = CoroutineStart.UNDISPATCHED) { subscription.updateFilter() }
        started.await()
        val queued = async(start = CoroutineStart.UNDISPATCHED) { subscription.updateFilter() }
        subscription.closeAllSubs()
        release.complete(Unit)
        first.await()
        queued.await()
        verify(exactly = 0) { client.subscribe(any(), any()) }
        assertEquals(1, reads)
        subscription.updateFilter()
        verify(exactly = 1) { client.subscribe(any(), any()) }
    }

    @Test
    fun `updateFilter invokes ensureConnected only when subscribing to relays`() = runBlocking {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        val amber = mockk<Amber>(relaxed = true)
        val database = mockk<AppDatabase>()
        every { database.dao() } returns dao
        every { database.applicationListDao() } returns listDao
        every { amber.accountDatabases.getDatabase(any()) } returns database
        every { amber.accountDatabases.daos(any()) } answers {
            ApplicationDaos.cached(ApplicationDaos(dao, listDao, mockk(), mockk(), mockk(), mockk()))
        }
        every { amber.notificationCache } returns LruCache(512)
        var wakeCalls = 0
        val wakeTracked = NotificationSubscription(
            client = client,
            appContext = mockk(relaxed = true),
            settingsStore = amber,
            accountRepository = amber.accountDatabases,
            scope = scope,
            notificationCache = amber.notificationCache,
            bunkerResponder = mockk(relaxed = true),
            ensureConnected = { wakeCalls++ },
        )

        coEvery { dao.getAll(account.hexKey) } returns emptyList()
        every { listDao.getAllRelayLists() } returns emptyList()
        wakeTracked.updateFilter()
        assertEquals(0, wakeCalls)

        coEvery { dao.getAll(account.hexKey) } returns listOf(connection())
        wakeTracked.updateFilter()
        assertEquals(1, wakeCalls)
    }

    @Test
    fun `subscribedRelays tracks active connection relays and clears on close`() = runBlocking {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        val relay1 = NormalizedRelayUrl("wss://relay1.example.com")
        val relay2 = NormalizedRelayUrl("wss://relay2.example.com")
        coEvery { dao.getAll(account.hexKey) } returns listOf(
            connection().copy(relays = listOf(relay1, relay2)),
        )
        every { listDao.getAllRelayLists() } returns emptyList()

        subscription.updateFilter()
        assertEquals(setOf(relay1, relay2), subscription.subscribedRelays.value)

        coEvery { dao.getAll(account.hexKey) } returns emptyList()
        subscription.updateFilter()
        assertEquals(emptySet<NormalizedRelayUrl>(), subscription.subscribedRelays.value)

        coEvery { dao.getAll(account.hexKey) } returns listOf(connection().copy(relays = listOf(relay1)))
        subscription.updateFilter()
        assertEquals(setOf(relay1), subscription.subscribedRelays.value)

        subscription.closeAllSubs()
        assertEquals(emptySet<NormalizedRelayUrl>(), subscription.subscribedRelays.value)
    }

    @Test
    fun `updateFilter skips expired connections and invokes onFilterUpdated`() = runBlocking {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        val amber = mockk<Amber>(relaxed = true)
        val database = mockk<AppDatabase>()
        every { database.dao() } returns dao
        every { database.applicationListDao() } returns listDao
        every { amber.accountDatabases.getDatabase(any()) } returns database
        every { amber.accountDatabases.daos(any()) } answers {
            ApplicationDaos.cached(ApplicationDaos(dao, listDao, mockk(), mockk(), mockk(), mockk()))
        }
        every { amber.notificationCache } returns LruCache(512)
        var filterUpdates = 0
        val tracked = NotificationSubscription(
            client = client,
            appContext = mockk(relaxed = true),
            settingsStore = amber,
            accountRepository = amber.accountDatabases,
            scope = scope,
            notificationCache = amber.notificationCache,
            bunkerResponder = mockk(relaxed = true),
            onFilterUpdated = { filterUpdates++ },
        )

        val expired = connection().copy(deleteAfter = 1L)
        coEvery { dao.getAll(account.hexKey) } returns listOf(expired)
        every { listDao.getAllRelayLists() } returns emptyList()

        tracked.updateFilter()

        assertEquals(emptySet<NormalizedRelayUrl>(), tracked.subscribedRelays.value)
        assertNull(LocalKeyAccountIndex.lookup(expired.localPubKey))
        assertEquals(1, filterUpdates)
    }

    private fun notificationEnabledSubscription(): NotificationSubscription {
        val nm = mockk<android.app.NotificationManager>(relaxed = true) {
            every { areNotificationsEnabled() } returns true
        }
        val appContext = mockk<android.content.Context>(relaxed = true) {
            every { getSystemService(android.app.NotificationManager::class.java) } returns nm
            every { getSystemService(android.content.Context.NOTIFICATION_SERVICE) } returns nm
        }
        val amber = mockk<Amber>(relaxed = true)
        every { amber.settings } returns AmberSettings(privacyMode = true)
        val database = mockk<AppDatabase>(relaxed = true)
        every { database.dao() } returns dao
        every { database.applicationListDao() } returns listDao
        every { amber.accountDatabases.getDatabase(any()) } returns database
        every { amber.accountDatabases.daos(any()) } answers {
            ApplicationDaos.cached(ApplicationDaos(dao, listDao, mockk(), mockk(), mockk(), mockk()))
        }
        every { amber.notificationCache } returns LruCache(512)
        return NotificationSubscription(
            client = client,
            appContext = appContext,
            settingsStore = amber,
            accountRepository = amber.accountDatabases,
            scope = scope,
            notificationCache = amber.notificationCache,
            bunkerResponder = mockk(relaxed = true),
        )
    }

    private fun bunkerEvent(id: String): Event = mockk<Event>(relaxed = true).also { event ->
        every { event.id } returns id
        every { event.kind } returns NostrConnectEvent.KIND
        every { event.verify() } returns true
        every { event.taggedUsers() } returns listOf(PTag(account.hexKey))
    }

    @Test
    fun `onIncomingMessage bounds concurrent bunker consumers and drops events past the queue cap`() = runBlocking {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.w(any(), any<String>()) } returns Unit
        val nm = mockk<android.app.NotificationManager>(relaxed = true) {
            every { areNotificationsEnabled() } returns true
        }
        every { ContextCompat.getSystemService(any(), android.app.NotificationManager::class.java) } returns nm
        val boundedSub = notificationEnabledSubscription()
        coEvery { dao.getAll(account.hexKey) } returns listOf(connection())
        every { listDao.getAllRelayLists() } returns emptyList()
        boundedSub.updateFilter()
        val activeSubId = sentSubIds.last()

        val active = AtomicInteger(0)
        val peakActive = AtomicInteger(0)
        val processed = AtomicInteger(0)
        val allRunning = CountDownLatch(MAX_CONCURRENT_BUNKER_CONSUMERS)
        val gate = CompletableDeferred<Unit>()
        coEvery { AccountStorage.load(any(), any()) } coAnswers {
            peakActive.accumulateAndGet(active.incrementAndGet(), ::maxOf)
            allRunning.countDown()
            gate.await()
            active.decrementAndGet()
            processed.incrementAndGet()
            null
        }

        val relay = mockk<IRelayClient> { every { url } returns NormalizedRelayUrl("wss://relay1.example.com") }
        repeat(MAX_QUEUED_BUNKER_EVENTS + 40) { i ->
            boundedSub.onIncomingMessage(relay, "", EventMessage(activeSubId, bunkerEvent("evt-$i")))
        }

        assertTrue(allRunning.await(5, TimeUnit.SECONDS))
        delay(50)
        assertEquals(MAX_CONCURRENT_BUNKER_CONSUMERS, peakActive.get())

        gate.complete(Unit)
        withTimeout(10_000) {
            while (processed.get() < MAX_QUEUED_BUNKER_EVENTS) {
                delay(10)
            }
        }
        assertEquals(MAX_QUEUED_BUNKER_EVENTS, processed.get())
        assertTrue(peakActive.get() <= MAX_CONCURRENT_BUNKER_CONSUMERS)
    }
}
