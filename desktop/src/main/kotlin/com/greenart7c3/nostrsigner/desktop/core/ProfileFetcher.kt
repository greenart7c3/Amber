package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.authorsByRelay
import com.greenart7c3.nostrsigner.common.profileFilters
import com.greenart7c3.nostrsigner.common.writeRelaysReachableFromThisDevice
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.crypto.verify
import com.vitorpamplona.quartz.nip01Core.metadata.MetadataEvent
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.listeners.RelayConnectionListener
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EoseMessage
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EventMessage
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.Message
import com.vitorpamplona.quartz.nip01Core.relay.filters.Filter
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.nip19Bech32.decodePublicKeyAsHexOrNull
import com.vitorpamplona.quartz.nip65RelayList.AdvertisedRelayListEvent
import com.vitorpamplona.quartz.utils.TimeUtils
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Desktop port of the Android `ProfileSubscription`: a throttled, one-shot fetch of the
 * accounts' profiles, batched. Accounts asked for within [FLUSH_DELAY_MS] of each other share
 * one REQ per relay: the default profile relays are asked for every account's kind 0 and
 * NIP-65 relay list (kind 10002) at once, and each account's saved relays for that account
 * only. A kind 0 is applied as soon as it arrives; the relays a newer relay list adds are
 * then asked for the kind 0 of their account. Name and picture are stored on the
 * [AccountRecord].
 *
 * Runs on a throwaway relay client, so the indexer relays never join the
 * bunker client's pool (or its reconnect logic); sockets still follow the
 * Tor routing rule.
 */
object ProfileFetcher {
    private const val EOSE_TIMEOUT_MS = 30_000L

    private const val FLUSH_DELAY_MS = 250L

    private const val FETCH_INTERVAL_SECONDS = 15 * 60L

    private const val TAG = "ProfileFetcher"

    private val FIRST_STAGE_KINDS = listOf(MetadataEvent.KIND, AdvertisedRelayListEvent.KIND)

    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    private val queued = LinkedHashSet<String>()

    private var flushScheduled = false

    private val refreshes = AtomicInteger()

    private val refreshing = MutableStateFlow(false)

    /** True from [refreshAll] until the fetch it started has finished. */
    val isRefreshing: StateFlow<Boolean> = refreshing.asStateFlow()

    /**
     * Fetches [npub]'s profile in the background unless it was refreshed
     * recently. Safe to call from every composable that shows the account.
     */
    fun refresh(npub: String) {
        if (!SettingsStore.settings.value.fetchProfiles) return
        val record = AccountsStore.get(npub) ?: return
        if (!shouldFetch(record, TimeUtils.now())) return
        if (!inFlight.add(npub)) return
        synchronized(queued) {
            queued.add(npub)
            if (flushScheduled) return
            flushScheduled = true
        }
        AmberDesktop.applicationIOScope.launch {
            delay(FLUSH_DELAY_MS.milliseconds)
            val batch = synchronized(queued) {
                flushScheduled = false
                queued.toList().also { queued.clear() }
            }
            fetchAndRelease(batch)
        }
    }

    /** Fetches every account's profile now, whatever the throttle says. */
    fun refreshAll() {
        val batch = AccountsStore.accounts.value.map { it.npub }.filter { inFlight.add(it) }
        if (batch.isEmpty()) return
        refreshing.value = refreshes.incrementAndGet() > 0
        AmberDesktop.applicationIOScope.launch {
            try {
                fetchAndRelease(batch)
            } finally {
                refreshing.value = refreshes.decrementAndGet() > 0
            }
        }
    }

    /** Mirrors the Android throttle: metadata older than a day and no check in the last interval. */
    fun shouldFetch(record: AccountRecord, now: Long): Boolean {
        val oneDayAgo = now - 24 * 60 * 60
        val intervalAgo = now - FETCH_INTERVAL_SECONDS
        return (record.lastMetadataUpdate == 0L || oneDayAgo > record.lastMetadataUpdate) &&
            (record.lastProfileCheck == 0L || intervalAgo > record.lastProfileCheck)
    }

    private suspend fun fetchAndRelease(npubs: List<String>) {
        try {
            fetch(npubs)
        } finally {
            inFlight.removeAll(npubs.toSet())
        }
    }

    private suspend fun fetch(npubs: List<String>) {
        val npubByHex = npubs.mapNotNull { npub -> decodePublicKeyAsHexOrNull(npub)?.let { it to npub } }.toMap()
        if (npubByHex.isEmpty()) return
        val client = AmberDesktop.newClient()
        try {
            client.connect()
            val defaults = SettingsStore.settings.value.normalizedProfileRelays().toSet()
            val firstStage = authorsByRelay(npubByHex.mapValues { (_, npub) -> savedUserRelays(npub) }, defaults)
            val addedRelays = ConcurrentHashMap<String, Set<NormalizedRelayUrl>>()
            val firstAnswers = query(client, firstStage, FIRST_STAGE_KINDS) { event ->
                val npub = npubByHex[event.pubKey] ?: return@query
                when (event) {
                    is MetadataEvent -> applyMetadata(npub, event)
                    is AdvertisedRelayListEvent -> saveUserRelays(npub, event)?.let { relays ->
                        addedRelays[event.pubKey] = relays - firstStage.filterValues { event.pubKey in it }.keys
                    }
                }
            }
            val secondStage = authorsByRelay(addedRelays.filterValues { it.isNotEmpty() }, emptySet())
            val secondAnswers = query(client, secondStage, listOf(MetadataEvent.KIND)) { event ->
                npubByHex[event.pubKey]?.let { npub -> (event as? MetadataEvent)?.let { applyMetadata(npub, it) } }
            }

            val now = TimeUtils.now()
            npubByHex.forEach { (hexKey, npub) ->
                AccountsStore.update(npub) { it.copy(lastProfileCheck = now) }
                AmberLogger.d(TAG, "Profile fetch for $npub: ${firstAnswers.report(hexKey)}; added relays: ${secondAnswers.report(hexKey)}")
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AmberLogger.e(TAG, "Profile fetch failed for ${npubs.size} accounts", e)
        } finally {
            runCatching { client.close() }
        }
    }

    private fun savedUserRelays(npub: String): Set<NormalizedRelayUrl> = AccountsStore.get(npub)?.userRelays.orEmpty().mapNotNull {
        RelayUrlNormalizer.normalizeOrNull(it)
    }.toSet()

    private fun saveUserRelays(npub: String, event: AdvertisedRelayListEvent): Set<NormalizedRelayUrl>? {
        val relays = event.writeRelaysReachableFromThisDevice() ?: event.relaysNorm()
        if (relays.isEmpty()) return null
        var saved = false
        AccountsStore.update(npub) {
            if (event.createdAt <= it.userRelaysCreatedAt) {
                it
            } else {
                saved = true
                it.copy(userRelays = relays.map { relay -> relay.url }, userRelaysCreatedAt = event.createdAt)
            }
        }
        return if (saved) relays.toSet() else null
    }

    /**
     * Applies [event] unless an equal or newer kind-0 was already applied: a
     * later fetch may only reach relays that serve an older (still validly
     * signed) profile, which must not overwrite the newer one.
     */
    @Suppress("NoComments")
    internal fun applyMetadata(npub: String, event: MetadataEvent) {
        val metadata = event.contactMetaData()
        val name = metadata?.let { (it.name ?: it.displayName)?.trim()?.takeIf { n -> n.isNotBlank() } }
        val picture = metadata?.profilePicture()?.trim()?.takeIf { it.isNotBlank() }
        var applied = false
        AccountsStore.update(npub) {
            if (event.createdAt <= it.metadataCreatedAt) return@update it
            applied = true
            val newName = name ?: it.name
            val newPicture = picture ?: it.picture
            val changed = newName != it.name || newPicture != it.picture
            it.copy(
                name = newName,
                picture = newPicture,
                metadataCreatedAt = event.createdAt,
                lastMetadataUpdate = if (changed) TimeUtils.now() else it.lastMetadataUpdate,
            )
        }
        if (applied && name != null) AmberDesktop.loadedAccount(npub)?.name?.value = name
    }

    private class Answers(
        val asked: Map<NormalizedRelayUrl, List<String>>,
        val answeredBy: Map<Pair<String, Int>, Set<NormalizedRelayUrl>>,
        val silent: Set<NormalizedRelayUrl>,
    ) {
        fun report(author: String): String {
            val kinds = answeredBy.keys.filter { it.first == author }.joinToString { (_, kind) -> "kind $kind from ${answeredBy[author to kind]?.map { it.url }}" }
            val quiet = silent.filter { asked[it]?.contains(author) == true }.map { it.url }
            return "${kinds.ifEmpty { "nothing" }}, no EOSE from $quiet"
        }
    }

    private suspend fun query(
        client: NostrClient,
        authorsByRelay: Map<NormalizedRelayUrl, List<String>>,
        kinds: List<Int>,
        onEvent: (Event) -> Unit,
    ): Answers {
        val filters = profileFilters(authorsByRelay, kinds)
        if (filters.isEmpty()) return Answers(authorsByRelay, emptyMap(), emptySet())
        val subId = UUID.randomUUID().toString()
        val pending = ConcurrentHashMap.newKeySet<NormalizedRelayUrl>().apply { addAll(filters.keys) }
        val done = CompletableDeferred<Unit>()
        val answeredBy = ConcurrentHashMap<Pair<String, Int>, MutableSet<NormalizedRelayUrl>>()

        val listener = object : RelayConnectionListener {
            override suspend fun onIncomingMessage(relay: IRelayClient, msgStr: String, msg: Message) {
                when (msg) {
                    is EventMessage if msg.subId == subId -> {
                        val event = msg.event
                        if (filters[relay.url].orEmpty().any { matchesFilter(event, it) } && event.verify()) {
                            answeredBy.getOrPut(event.pubKey to event.kind) { ConcurrentHashMap.newKeySet() }.add(relay.url)
                            onEvent(event)
                        }
                    }

                    is EoseMessage if msg.subId == subId -> {
                        pending.remove(relay.url)
                        if (pending.isEmpty()) done.complete(Unit)
                    }
                }
                super.onIncomingMessage(relay, msgStr, msg)
            }

            override fun onCannotConnect(relay: IRelayClient, errorMessage: String) {
                if (pending.remove(relay.url) && pending.isEmpty()) done.complete(Unit)
                super.onCannotConnect(relay, errorMessage)
            }
        }

        client.addConnectionListener(listener)
        try {
            client.subscribe(subId, filters)
            withTimeoutOrNull(EOSE_TIMEOUT_MS.milliseconds) { done.await() }
        } finally {
            runCatching { client.unsubscribe(subId) }
            client.removeConnectionListener(listener)
        }
        return Answers(authorsByRelay, answeredBy, pending.toSet())
    }

    /**
     * A relay may answer a profile REQ with anything it likes: accept only
     * events the filter actually asked for. A forged author would let one
     * relay rewrite the account's name, picture and saved relay list, and a
     * far-future created_at would pin the saved relay list watermark forever.
     */
    @Suppress("NoComments")
    internal fun matchesFilter(event: Event, filter: Filter): Boolean {
        val authors = filter.authors
        if (!authors.isNullOrEmpty() && event.pubKey !in authors) return false
        val kinds = filter.kinds
        if (!kinds.isNullOrEmpty() && event.kind !in kinds) return false
        if (event.createdAt > TimeUtils.now() + TimeUtils.FIVE_MINUTES) return false
        return true
    }
}
