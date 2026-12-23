package com.greenart7c3.nostrsigner.service

import android.app.NotificationManager
import android.database.MatrixCursor
import android.net.Uri
import androidx.collection.LruCache
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.database.AppDatabase
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.BunkerEventDao
import com.greenart7c3.nostrsigner.database.HistoryDao
import com.greenart7c3.nostrsigner.database.HistoryDatabase
import com.greenart7c3.nostrsigner.database.LogDao
import com.greenart7c3.nostrsigner.database.LogDatabase
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.crypto.verify
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip01Core.tags.people.PTag
import com.vitorpamplona.quartz.nip01Core.tags.people.taggedUsers
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import com.vitorpamplona.quartz.nip46RemoteSigner.NostrConnectEvent
import com.vitorpamplona.quartz.utils.TimeUtils
import io.mockk.clearConstructorMockk
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class EventNotificationConsumerBackpressureTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var amber: Amber
    private lateinit var bunkerResponder: BunkerResponder
    private lateinit var consumer: EventNotificationConsumer
    private lateinit var bunkerEventDao: BunkerEventDao
    private lateinit var dao: ApplicationDao
    private lateinit var notificationCache: LruCache<String, Long>

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkStatic("com.vitorpamplona.quartz.nip01Core.crypto.EventExtKt")
            mockkStatic("com.vitorpamplona.quartz.nip01Core.tags.people.EventExtKt")
            mockkStatic("com.vitorpamplona.quartz.nip40Expiration.EventExtKt")
            mockkStatic(Uri::class)
            mockkConstructor(MatrixCursor::class)
            mockkObject(AmberLog, LocalPreferences, AccountStorage, NotificationUtils)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkConstructor(MatrixCursor::class)
            unmockkStatic(Uri::class)
            unmockkObject(NotificationUtils, AmberLog, LocalPreferences, AccountStorage)
            unmockkStatic("com.vitorpamplona.quartz.nip01Core.crypto.EventExtKt")
            unmockkStatic("com.vitorpamplona.quartz.nip01Core.tags.people.EventExtKt")
            unmockkStatic("com.vitorpamplona.quartz.nip40Expiration.EventExtKt")
        }
    }

    @Before
    fun setUp() {
        clearStaticMockk(
            Class.forName("com.vitorpamplona.quartz.nip01Core.crypto.EventExtKt").kotlin,
            Class.forName("com.vitorpamplona.quartz.nip01Core.tags.people.EventExtKt").kotlin,
            Class.forName("com.vitorpamplona.quartz.nip40Expiration.EventExtKt").kotlin,
            Uri::class,
        )
        clearConstructorMockk(MatrixCursor::class)
        clearMocks(AmberLog, LocalPreferences, AccountStorage, NotificationUtils, answers = true, recordedCalls = true)

        bunkerEventDao = mockk(relaxed = true)
        coEvery { bunkerEventDao.insert(any()) } returns 1L
        coEvery { bunkerEventDao.exists(any()) } returns false
        dao = mockk(relaxed = true)
        val database = mockk<AppDatabase>(relaxed = true)
        every { database.bunkerEventDao() } returns bunkerEventDao
        every { database.dao() } returns dao

        notificationCache = LruCache(512)
        amber = mockk(relaxed = true)
        every { amber.applicationIOScope } returns scope
        every { amber.notificationCache } returns notificationCache
        every { amber.accountDatabases.getDatabase(any()) } returns database
        every { amber.accountDatabases.daos(any()) } returns relaxedApplicationDaos(applicationDao = dao)

        bunkerResponder = spyk(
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

        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.d(any(), any(), any()) } returns Unit
        every { AmberLog.w(any(), any<String>()) } returns Unit
        every { NotificationUtils.getOrCreateBunkerChannel(any()) } returns mockk(relaxed = true)
        every { NotificationUtils.getOrCreateErrorsChannel(any()) } returns mockk(relaxed = true)

        consumer = spyk(
            EventNotificationConsumer(
                mockk(relaxed = true),
                settingsStore = amber,
                accountRepository = amber.accountDatabases,
                scope = object : CoroutineScope {
                    override val coroutineContext get() = amber.applicationIOScope.coroutineContext
                },
                notificationCache = amber.notificationCache,
                bunkerResponder = bunkerResponder,
            ) { amber.notificationSubscription.updateFilter() },
        )
        every { consumer.saveLog(any(), any(), any()) } returns Unit
        val nm = mockk<NotificationManager>(relaxed = true)
        every { nm.areNotificationsEnabled() } returns true
        every { consumer.notificationManager() } returns nm
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun testAccount(signer: NostrSignerInternal = NostrSignerInternal(KeyPair())) = spyk(
        Account(
            signer = signer,
            name = MutableStateFlow(""),
            picture = MutableStateFlow(""),
            signPolicy = 2,
            didBackup = false,
            scope = scope,
            keyAccessCheck = {},
        ),
    )

    private fun requestEvent(id: String, from: String, to: String): Event = mockk<Event>(relaxed = true).also { event ->
        every { event.id } returns id
        every { event.verify() } returns true
        every { event.kind } returns NostrConnectEvent.KIND
        every { event.createdAt } returns TimeUtils.now()
        every { event.content } returns "ciphertext"
        every { event.pubKey } returns from
        every { event.tags } returns arrayOf(arrayOf("p", to))
        every { event.taggedUsers() } returns listOf(PTag(to))
    }

    private fun legacyConnection(client: String, accountHex: String) = ApplicationEntity(
        key = client,
        name = "client",
        relays = emptyList(),
        url = "",
        icon = "",
        description = "",
        pubKey = accountHex,
        isConnected = true,
        secret = "",
        useSecret = false,
        signPolicy = 2,
        closeApplication = true,
        deleteAfter = 0L,
        lastUsed = 1L,
        localKey = "",
    )

    private suspend fun withMockedSignEventCursor(block: suspend () -> Unit) {
        try {
            every { Uri.parse(any()) } answers {
                val raw = firstArg<String>()
                val uri = mockk<Uri>()
                every { uri.toString() } returns raw
                uri
            }
            val cols = arrayOf("signature", "result", "event")
            var capturedRow: Array<Any>? = null
            every { anyConstructed<MatrixCursor>().addRow(any<Array<Any>>()) } answers {
                capturedRow = firstArg()
            }
            every { anyConstructed<MatrixCursor>().moveToFirst() } returns true
            every { anyConstructed<MatrixCursor>().getColumnIndex(any()) } answers { cols.indexOf(firstArg<String>()) }
            every { anyConstructed<MatrixCursor>().getString(any()) } answers { capturedRow!![firstArg<Int>()].toString() }
            every { anyConstructed<MatrixCursor>().close() } returns Unit
            block()
        } finally {
            clearConstructorMockk(MatrixCursor::class)
            clearStaticMockk(Uri::class)
        }
    }

    @Test
    fun `auto-approved sign_event is not signed eagerly during admission`() = runBlocking {
        val acc = testAccount()
        val crypto = spyk(acc.crypto)
        every { acc.crypto } returns crypto
        val unsigned = """{"id":"","pubkey":"","created_at":1,"kind":1,"tags":[],"content":"hi","sig":""}"""
        val requestJson = """{"id":"auto-sign-1","method":"sign_event","params":[${JsonPrimitive(unsigned)}]}"""
        coEvery { crypto.decrypt(any(), any()) } returns requestJson
        val client = KeyPair().pubKey.toHexKey()
        val event = requestEvent("auto-sign-evt", from = client, to = acc.hexKey)
        coEvery { AccountStorage.loadSync(any(), any()) } returns acc
        coEvery { AccountStorage.load(any(), any()) } returns acc
        val row = legacyConnection(client, acc.hexKey)
        val daos = relaxedApplicationDaos(applicationDao = dao)
        every { daos.permissionLookupDao.getSignPolicy(client) } returns 2
        every { daos.permissionLookupDao.getPermission(client, any(), any()) } returns null
        every { daos.permissionLookupDao.getPermission(client, any()) } returns null
        every { daos.permissionLookupDao.getDeleteAfter(client) } returns 0L
        every { amber.accountDatabases.daos(any()) } returns daos
        coEvery { dao.getByKey(client) } returns mockk(relaxed = true) { every { application } returns row }
        every { amber.settings } returns AmberSettings()
        every { amber.applicationIOScope } returns CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        val sent = mutableListOf<BunkerResponse>()
        coEvery {
            bunkerResponder.sendBunkerResponse(any(), any(), any(), any(), any(), any(), any())
        } answers {
            sent += arg<BunkerResponse>(2)
        }

        withMockedSignEventCursor {
            consumer.consume(event, NormalizedRelayUrl("wss://relay.com"))
            assertEquals(1, sent.size)
            assertNull(sent.single().error)
            coVerify(exactly = 0) { acc.sign<Event>(any()) }
        }
    }

    @Test
    fun `saveLog skips database writes when privacyMode is enabled`() = runBlocking {
        val logDao = mockk<LogDao>(relaxed = true)
        val logDb = mockk<LogDatabase>(relaxed = true) { every { dao() } returns logDao }
        every { amber.settings } returns AmberSettings(privacyMode = true)
        every { amber.accountDatabases.getLogDatabase(any()) } returns logDb
        val unspied = EventNotificationConsumer(
            mockk(relaxed = true),
            settingsStore = amber,
            accountRepository = amber.accountDatabases,
            scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob()),
            notificationCache = notificationCache,
            bunkerResponder = bunkerResponder,
        ) {}

        unspied.saveLog("sensitive message", "wss://relay.com", testAccount().npub)

        coVerify(exactly = 0) { logDao.insertLogIfEnabled(any()) }
    }

    @Test
    fun `slow relay reply publishing does not block consume from returning for healthy relays`(): Unit = runBlocking {
        val acc = testAccount(mockk(relaxed = true) { every { keyPair } returns KeyPair() })
        val crypto = spyk(acc.crypto)
        every { acc.crypto } returns crypto
        coEvery { crypto.decrypt(any(), any()) } returns """{"id":"c-slow","method":"connect","params":["signer","secret"]}"""
        val client = KeyPair().pubKey.toHexKey()
        val row = legacyConnection(client, acc.hexKey)
        coEvery { AccountStorage.loadSync(any(), any()) } returns acc
        coEvery { AccountStorage.load(any(), any()) } returns acc
        coEvery { dao.getByKey(client) } returns mockk(relaxed = true) { every { application } returns row }
        every { amber.settings } returns AmberSettings(privacyMode = true)
        every { amber.applicationIOScope } returns scope

        val slowRelay = NormalizedRelayUrl("wss://slow.example.com")
        val fastRelay = NormalizedRelayUrl("wss://fast.example.com")
        val slowGate = CompletableDeferred<Unit>()
        val fastAnswered = CompletableDeferred<BunkerResponse>()
        coEvery {
            bunkerResponder.sendBunkerResponse(any(), any(), any(), any(), any(), any(), any())
        } coAnswers {
            val relays = arg<List<NormalizedRelayUrl>>(3)
            val response = arg<BunkerResponse>(2)
            if (slowRelay in relays) {
                slowGate.await()
            } else {
                fastAnswered.complete(response)
            }
        }

        withTimeout(5_000) {
            repeat(8) { i ->
                consumer.consume(requestEvent("slow-$i", from = client, to = acc.hexKey), slowRelay)
            }
            consumer.consume(requestEvent("fast-1", from = client, to = acc.hexKey), fastRelay)
            assertEquals("ack", fastAnswered.await().result)
        }
        slowGate.complete(Unit)
    }

    @Test
    fun `privacyMode skips admission history writes on repeated connect ack`() = runBlocking {
        val acc = testAccount(mockk(relaxed = true) { every { keyPair } returns KeyPair() })
        val crypto = spyk(acc.crypto)
        every { acc.crypto } returns crypto
        coEvery { crypto.decrypt(any(), any()) } returns """{"id":"c-priv","method":"connect","params":["signer","secret"]}"""
        val client = KeyPair().pubKey.toHexKey()
        val row = legacyConnection(client, acc.hexKey)
        coEvery { AccountStorage.loadSync(any(), any()) } returns acc
        coEvery { AccountStorage.load(any(), any()) } returns acc
        coEvery { dao.getByKey(client) } returns mockk(relaxed = true) { every { application } returns row }
        val historyDao = mockk<HistoryDao>(relaxed = true)
        val historyDb = mockk<HistoryDatabase>(relaxed = true) { every { dao() } returns historyDao }
        every { amber.accountDatabases.getHistoryDatabase(any()) } returns historyDb
        every { amber.settings } returns AmberSettings(privacyMode = true)
        every { amber.applicationIOScope } returns CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        val sent = mutableListOf<BunkerResponse>()
        coEvery {
            bunkerResponder.sendBunkerResponse(any(), any(), any(), any(), any(), any(), any())
        } answers {
            sent += arg<BunkerResponse>(2)
        }

        consumer.consume(requestEvent("priv-1", from = client, to = acc.hexKey), NormalizedRelayUrl("wss://relay.com"))

        assertEquals(1, sent.size)
        coVerify(exactly = 0) { historyDao.addHistory(any(), any()) }
    }
}
