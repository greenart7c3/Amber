package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.AccountPreferences
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ProfileFetchInterval
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.metadata.MetadataEvent
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EoseMessage
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EventMessage
import com.vitorpamplona.quartz.nip01Core.relay.filters.Filter
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip65RelayList.AdvertisedRelayListEvent
import com.vitorpamplona.quartz.utils.TimeUtils
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import java.util.Collections
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test

class ProfileSubscriptionTest {
    private val settingsStore = object : SettingsStore {
        override var settings = AmberSettings()
        override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sent = Collections.synchronizedList(mutableListOf<Pair<String, Map<NormalizedRelayUrl, List<Filter>>>>())
    private val defaultRelays = AmberSettings().defaultProfileRelays
    private val ownRelay = NormalizedRelayUrl("wss://own.example.com/")
    private val userRelays = mutableMapOf<String, List<NormalizedRelayUrl>>()
    private lateinit var client: NostrClient
    private lateinit var subscription: ProfileSubscription

    @Before
    fun setUp() {
        client = mockk(relaxed = true)
        every { client.subscribe(any<String>(), any<Map<NormalizedRelayUrl, List<Filter>>>()) } answers { sent.add(firstArg<String>() to secondArg()) }

        installInterval(ProfileFetchInterval.ALWAYS)

        mockkObject(LocalPreferences, SavedAccounts, AccountPreferences, AmberLog)
        every { AmberLog.d(any(), any<String>()) } just Runs
        every { LocalPreferences.loadSettingsFromEncryptedStorage(any()) } returns AmberSettings()
        every { SavedAccounts.contains(any(), any()) } returns true
        every { AccountPreferences.getUserRelays(any(), any()) } answers { userRelays[secondArg()].orEmpty() }
        every { AccountPreferences.getUserRelaysCreatedAt(any(), any()) } returns 0L
        every { AccountPreferences.setUserRelays(any(), any(), any(), any()) } just Runs
        every { AccountPreferences.getLastMetadataUpdate(any(), any()) } returns 0L
        every { AccountPreferences.getLastCheck(any(), any()) } returns 0L
        every { AccountPreferences.setLastCheck(any(), any(), any()) } just Runs
        every { AccountPreferences.setLastMetadataUpdate(any(), any(), any()) } just Runs
        val metadataCreatedAt = mutableMapOf<String, Long>()
        every { AccountPreferences.getMetadataCreatedAt(any(), any()) } answers { metadataCreatedAt[secondArg()] ?: 0L }
        every { AccountPreferences.setMetadataCreatedAt(any(), any(), any()) } answers { metadataCreatedAt[secondArg()] = thirdArg() }

        subscription = ProfileSubscription(
            client,
            mockk(relaxed = true),
            scope,
            settingsStore = settingsStore,
            relayClient = mockk(relaxed = true),
            flushDelay = 1.hours,
            eoseTimeout = 1.hours,
        )
    }

    @After
    fun tearDown() {
        unmockkObject(LocalPreferences, SavedAccounts, AccountPreferences, AmberLog)
        scope.cancel()
    }

    private fun installInterval(interval: ProfileFetchInterval) {
        settingsStore.settings = AmberSettings(profileFetchInterval = interval)
    }

    private fun relay(url: NormalizedRelayUrl): IRelayClient = mockk<IRelayClient>().also { every { it.url } returns url }

    private fun metadata(account: Account, name: String, createdAt: Long = 1_000): MetadataEvent = account.signer.signerSync.sign(createdAt, MetadataEvent.KIND, emptyArray(), """{"name":"$name","picture":"https://example.com/$name.png"}""")

    private fun relayList(account: Account, relay: NormalizedRelayUrl): AdvertisedRelayListEvent = account.signer.signerSync.sign(1_000, AdvertisedRelayListEvent.KIND, arrayOf(arrayOf("r", relay.url, "write")), "")

    private fun deliver(subId: String, from: NormalizedRelayUrl, event: Event) = runBlocking {
        subscription.onIncomingMessage(relay(from), "", EventMessage(subId, event))
    }

    private fun eoseFromAll(subId: String, relays: Collection<NormalizedRelayUrl>) = runBlocking {
        relays.forEach { subscription.onIncomingMessage(relay(it), "", EoseMessage(subId)) }
    }

    @Test
    fun `accounts asked for together share one REQ per relay`() {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        val accounts = (1..30).map { newTestAccount(scope) }

        accounts.forEach { subscription.updateFilter(it) }
        subscription.flush()

        verify(exactly = 1) { client.subscribe(any<String>(), any<Map<NormalizedRelayUrl, List<Filter>>>()) }
        val filters = sent.single().second
        assertEquals(defaultRelays.toSet(), filters.keys)
        val filter = filters.getValue(defaultRelays.first()).single()
        assertEquals(accounts.map { it.hexKey }, filter.authors)
        assertEquals(listOf(MetadataEvent.KIND, AdvertisedRelayListEvent.KIND), filter.kinds)
        assertNull(filter.limit)
    }

    @Test
    fun `updateFilter does not subscribe when fetch interval is NEVER`() {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        installInterval(ProfileFetchInterval.NEVER)
        subscription.updateFilter(newTestAccount(scope))
        subscription.flush()
        verify(exactly = 0) { client.subscribe(any<String>(), any<Map<NormalizedRelayUrl, List<Filter>>>()) }
    }

    @Test
    fun `an account's own relay is asked only about that account`() {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        val withOwnRelay = newTestAccount(scope)
        val other = newTestAccount(scope)
        userRelays[withOwnRelay.npub] = listOf(ownRelay)

        subscription.updateFilter(withOwnRelay)
        subscription.updateFilter(other)
        subscription.flush()

        val filters = sent.single().second
        assertEquals(listOf(withOwnRelay.hexKey), filters.getValue(ownRelay).single().authors)
        assertEquals(listOf(withOwnRelay.hexKey, other.hexKey), filters.getValue(defaultRelays.first()).single().authors)
    }

    @Test
    fun `a kind 0 is applied as soon as it arrives, before any EOSE`() {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        val account = newTestAccount(scope)
        subscription.updateFilter(account)
        subscription.flush()

        deliver(sent.single().first, defaultRelays.first(), metadata(account, "alice"))

        assertEquals("alice", account.name.value)
        assertEquals("https://example.com/alice.png", account.picture.value)
    }

    @Test
    fun `a profile signed by an account the REQ did not ask about is ignored`() {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        val account = newTestAccount(scope)
        val stranger = newTestAccount(scope)
        subscription.updateFilter(account)
        subscription.flush()
        subscription.updateFilter(stranger)

        deliver(sent.single().first, defaultRelays.first(), metadata(stranger, "mallory"))

        assertEquals("", stranger.name.value)
    }

    @Test
    fun `a profile of a logged-out account is not applied`() {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        val account = newTestAccount(scope)
        subscription.updateFilter(account)
        subscription.flush()
        every { SavedAccounts.contains(any(), account.npub) } returns false

        deliver(sent.single().first, defaultRelays.first(), metadata(account, "gone"))

        assertEquals("", account.name.value)
    }

    @Test
    fun `the fetch runs until every relay sent EOSE, then records the check`() {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        val account = newTestAccount(scope)
        subscription.updateFilter(account)
        subscription.flush()
        val subId = sent.single().first

        eoseFromAll(subId, defaultRelays.drop(1))
        verify(exactly = 0) { client.unsubscribe(any()) }

        eoseFromAll(subId, defaultRelays.take(1))
        verify(exactly = 1) { client.unsubscribe(subId) }
        verify(exactly = 1) { AccountPreferences.setLastCheck(any(), account.npub, any()) }
    }

    @Test
    fun `an account already being fetched is not asked for again`() {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        val account = newTestAccount(scope)
        subscription.updateFilter(account)
        subscription.flush()
        subscription.updateFilter(account)
        subscription.flush()

        assertEquals(1, sent.size)
    }

    @Test
    fun `refreshAll fetches even when the interval says it is not due`() {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        installInterval(ProfileFetchInterval.ONE_HOUR)
        every { AccountPreferences.getLastCheck(any(), any()) } returns TimeUtils.now()
        val account = newTestAccount(scope)

        subscription.updateFilter(account)
        subscription.flush()
        assertTrue(sent.isEmpty())

        subscription.refreshAll(listOf(account))
        assertTrue(subscription.isRefreshing.value)
        subscription.flush()
        assertEquals(1, sent.size)
        assertTrue(subscription.isRefreshing.value)

        eoseFromAll(sent.single().first, defaultRelays)
        assertFalse(subscription.isRefreshing.value)
    }

    @Test
    fun `a newer relay list asks the relays it adds for the profile`() {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        val account = newTestAccount(scope)
        subscription.updateFilter(account)
        subscription.flush()

        deliver(sent.single().first, defaultRelays.first(), relayList(account, ownRelay))
        subscription.flush()

        val (_, filters) = sent[1]
        assertEquals(setOf(ownRelay), filters.keys)
        val filter = filters.getValue(ownRelay).single()
        assertEquals(listOf(account.hexKey), filter.authors)
        assertEquals(listOf(MetadataEvent.KIND), filter.kinds)
    }

    @Test
    fun `closeSub unsubscribes every running fetch`() {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        subscription.updateFilter(newTestAccount(scope))
        subscription.flush()

        subscription.closeSub()

        verify(exactly = 1) { client.unsubscribe(sent.single().first) }
        verify(exactly = 0) { AccountPreferences.setLastCheck(any(), any(), any()) }
    }

    /**
     * Regression test for the NegativeArraySizeException crash: updateFilters iterated
     * accounts.values while the UI thread added/removed accounts on a plain LinkedHashMap.
     * Uses a large tracked set and a throttled interval (no relay work) so the
     * iteration-vs-mutation race window is hit thousands of times.
     */
    @Test
    fun `updateFilters does not throw when accounts are added and removed concurrently`() {
        installInterval(ProfileFetchInterval.ONE_HOUR)
        every { AccountPreferences.getLastCheck(any(), any()) } returns TimeUtils.now()

        val tracked = Collections.synchronizedList(mutableListOf<Account>())
        repeat(200) {
            val account = newTestAccount(scope)
            tracked.add(account)
            subscription.updateFilter(account)
        }

        val errors = Collections.synchronizedList(mutableListOf<Throwable>())
        val threads = mutableListOf<Thread>()

        repeat(3) {
            threads += Thread {
                repeat(100) {
                    runCatching { subscription.updateFilters() }.onFailure { errors.add(it) }
                }
            }
        }
        repeat(2) {
            threads += Thread {
                repeat(400) {
                    runCatching {
                        tracked.randomOrNull()?.let { subscription.updateFilter(it) }
                        subscription.flush()
                    }.onFailure { errors.add(it) }
                }
            }
        }
        repeat(2) {
            threads += Thread {
                repeat(50) {
                    runCatching { subscription.closeSub() }.onFailure { errors.add(it) }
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

    /**
     * EOSE and event handling look up the running batches that flush/closeSub add and
     * remove; these run on relay I/O threads and coroutines at the same time.
     */
    @Test
    fun `onIncomingMessage does not throw when subscriptions change concurrently`() {
        val event = mockk<Event>()
        every { event.kind } returns -1

        val accounts = (1..8).map { newTestAccount(scope) }
        accounts.forEach { subscription.updateFilter(it) }
        subscription.flush()

        val errors = Collections.synchronizedList(mutableListOf<Throwable>())
        val threads = mutableListOf<Thread>()

        repeat(3) {
            threads += Thread {
                repeat(200) {
                    val subId = sent.toList().randomOrNull()?.first ?: return@repeat
                    runCatching {
                        runBlocking {
                            subscription.onIncomingMessage(relay(defaultRelays.random()), "", EoseMessage(subId))
                            subscription.onIncomingMessage(relay(defaultRelays.random()), "", EventMessage(subId, event))
                        }
                    }.onFailure { errors.add(it) }
                }
            }
        }
        threads += Thread {
            repeat(100) {
                runCatching {
                    subscription.updateFilters()
                    subscription.flush()
                }.onFailure { errors.add(it) }
            }
        }
        threads += Thread {
            repeat(50) {
                runCatching { subscription.closeSub() }.onFailure { errors.add(it) }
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
    fun `an older profile does not overwrite a newer one`() {
        val account = newTestAccount(scope)

        subscription.applyMetadata(account, metadata(account, "current", 2_000))
        subscription.applyMetadata(account, metadata(account, "stale", 1_000))

        assertEquals("current", account.name.value)
        assertEquals("https://example.com/current.png", account.picture.value)
    }

    @Test
    fun `a newer profile replaces an older one`() {
        val account = newTestAccount(scope)

        subscription.applyMetadata(account, metadata(account, "old", 1_000))
        subscription.applyMetadata(account, metadata(account, "new", 2_000))

        assertEquals("new", account.name.value)
    }

    @Test
    fun `a profile with the same created_at is ignored`() {
        val account = newTestAccount(scope)

        subscription.applyMetadata(account, metadata(account, "first", 1_000))
        subscription.applyMetadata(account, metadata(account, "second", 1_000))

        assertEquals("first", account.name.value)
    }
}
