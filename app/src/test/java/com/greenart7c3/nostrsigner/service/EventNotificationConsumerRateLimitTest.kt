package com.greenart7c3.nostrsigner.service

import android.app.NotificationManager
import androidx.collection.LruCache
import com.greenart7c3.nostrsigner.AccountPreferences
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.common.relays.SenderRateLimiter
import com.greenart7c3.nostrsigner.database.AppDatabase
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationDaos
import com.greenart7c3.nostrsigner.database.BunkerEventDao
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip46RemoteSigner.NostrConnectEvent
import com.vitorpamplona.quartz.utils.TimeUtils
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class EventNotificationConsumerRateLimitTest {
    private val amber = mockk<Amber>(relaxed = true)

    private val bunkerResponder by lazy {
        spyk(
            BunkerResponder(
                amber,
                amber,
                amber.accountDatabases,
                amber.relayClient,
                object : CoroutineScope {
                    override val coroutineContext get() = amber.applicationIOScope.coroutineContext
                },
                mockk(relaxed = true),
            ) { null },
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> })
    private val relay = NormalizedRelayUrl("wss://relay.example.com/")
    private val appDao = mockk<ApplicationDao>(relaxed = true)
    private val bunkerEventDao = mockk<BunkerEventDao>(relaxed = true)
    private lateinit var consumer: EventNotificationConsumer
    private lateinit var accountHex: String

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(LocalPreferences, AccountStorage, SavedAccounts, AccountPreferences, NotificationUtils, AmberLog)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkObject(LocalPreferences, AccountStorage, SavedAccounts, AccountPreferences, NotificationUtils, AmberLog)
        }
    }

    @Before
    fun setUp() {
        clearMocks(LocalPreferences, AccountStorage, SavedAccounts, AccountPreferences, NotificationUtils, AmberLog, answers = true, recordedCalls = true)
        EventNotificationConsumer.senderRateLimiter.resetForTest()
        val db = mockk<AppDatabase>(relaxed = true)
        every { db.bunkerEventDao() } returns bunkerEventDao
        coEvery { bunkerEventDao.exists(any()) } returns false
        coEvery { bunkerEventDao.insert(any()) } returns 1L
        coEvery { appDao.getByKeyRaw(any()) } returns null

        every { amber.applicationIOScope } returns scope
        every { amber.notificationCache } returns LruCache(512)
        every { amber.accountDatabases.getDatabase(any()) } returns db
        every { amber.accountDatabases.daos(any()) } returns ApplicationDaos.cached(relaxedApplicationDaos(applicationDao = appDao))

        val account = newTestAccount(scope)
        accountHex = account.hexKey
        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.d(any(), any(), any()) } returns Unit
        every { AccountStorage.loadSync(any(), any()) } returns account
        coEvery { AccountStorage.load(any(), any()) } returns account
        every { SavedAccounts.all(any()) } returns emptyList()
        every { NotificationUtils.getOrCreateBunkerChannel(any()) } returns mockk(relaxed = true)
        every { NotificationUtils.getOrCreateErrorsChannel(any()) } returns mockk(relaxed = true)

        val notificationManager = mockk<NotificationManager>()
        every { notificationManager.areNotificationsEnabled() } returns true
        consumer = spyk(
            EventNotificationConsumer(
                mockk(relaxed = true),
                settingsStore = amber,
                accountRepository = amber.accountDatabases,
                scope = amber.applicationIOScope,
                notificationCache = amber.notificationCache,
                bunkerResponder = bunkerResponder,
            ) { amber.notificationSubscription.updateFilter() },
        )
        every { consumer.notificationManager() } returns notificationManager
    }

    @After
    fun tearDown() {
        EventNotificationConsumer.senderRateLimiter.resetForTest()
        scope.cancel()
    }

    private fun emptyContentEventFrom(sender: NostrSignerInternal, secondsAgo: Int): Event = sender.signerSync.sign(TimeUtils.now() - secondsAgo, NostrConnectEvent.KIND, arrayOf(arrayOf("p", accountHex)), "")

    private suspend fun assertAdmitted(events: List<Event>, capacity: Int) {
        val started = System.currentTimeMillis()
        events.forEach { consumer.consume(it, relay) }
        val elapsedMs = System.currentTimeMillis() - started
        val refilledWhileFeeding = (elapsedMs * capacity / (SenderRateLimiter.DEFAULT_WINDOW_SECONDS * 1000)).toInt() + 1
        coVerify(atLeast = capacity, atMost = capacity + refilledWhileFeeding) { bunkerEventDao.insert(any()) }
    }

    @Test
    fun unknownSenderFloodIsDroppedBeforeAnyPerEventWork() = runBlocking {
        val attacker = NostrSignerInternal(KeyPair())
        assertAdmitted(List(50) { emptyContentEventFrom(attacker, it) }, SenderRateLimiter.DEFAULT_CAPACITY)
    }

    @Test
    fun freshKeyFloodIsCappedInTotal() = runBlocking {
        assertAdmitted(List(200) { emptyContentEventFrom(NostrSignerInternal(KeyPair()), 0) }, SenderRateLimiter.DEFAULT_AGGREGATE_CAPACITY)
    }

    @Test
    fun staleEventFloodOnlyLogsWithinTheBudget() = runBlocking {
        val attacker = NostrSignerInternal(KeyPair())
        val stale = List(50) { attacker.signerSync.sign<Event>(TimeUtils.now() - 3600 - it, NostrConnectEvent.KIND, arrayOf(arrayOf("p", accountHex)), "") }
        val started = System.currentTimeMillis()
        stale.forEach { consumer.consume(it, relay) }
        val refill = ((System.currentTimeMillis() - started) * SenderRateLimiter.DEFAULT_CAPACITY / (SenderRateLimiter.DEFAULT_WINDOW_SECONDS * 1000)).toInt() + 1

        verify(atLeast = SenderRateLimiter.DEFAULT_CAPACITY, atMost = SenderRateLimiter.DEFAULT_CAPACITY + refill) {
            consumer.saveLog(match { it.contains("too old") }, any(), any())
        }
        coVerify(exactly = 0) { bunkerEventDao.insert(any()) }
    }

    @Test
    fun storedConnectionIsNeverLimited() = runBlocking {
        val app = NostrSignerInternal(KeyPair())
        coEvery { appDao.getByKeyRaw(app.keyPair.pubKey.toHexKey()) } returns mockk(relaxed = true)
        repeat(100) { consumer.consume(emptyContentEventFrom(app, it), relay) }

        coVerify(exactly = 100) { bunkerEventDao.insert(any()) }
    }
}
