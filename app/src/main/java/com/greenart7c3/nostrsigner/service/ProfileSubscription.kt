/**
 * Copyright (c) 2024 Vitor Pamplona
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of
 * this software and associated documentation files (the "Software"), to deal in
 * the Software without restriction, including without limitation the rights to use,
 * copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the
 * Software, and to permit persons to whom the Software is furnished to do so,
 * subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS
 * FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR
 * COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN
 * AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION
 * WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package com.greenart7c3.nostrsigner.service

import android.content.Context
import com.greenart7c3.nostrsigner.AccountPreferences
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.common.authorsByRelay
import com.greenart7c3.nostrsigner.common.profileFilters
import com.greenart7c3.nostrsigner.common.writeRelaysReachableFromThisDevice
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.ProfileFetchInterval
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.crypto.verify
import com.vitorpamplona.quartz.nip01Core.metadata.MetadataEvent
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.listeners.RelayConnectionListener
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EoseMessage
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EventMessage
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.Message
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip65RelayList.AdvertisedRelayListEvent
import com.vitorpamplona.quartz.utils.TimeUtils
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private val EOSE_TIMEOUT = 30.seconds

private val FLUSH_DELAY = 250.milliseconds

private const val TAG = "ProfileSubscription"

private val FIRST_STAGE_KINDS = listOf(MetadataEvent.KIND, AdvertisedRelayListEvent.KIND)

private val OWN_RELAYS_KINDS = listOf(MetadataEvent.KIND)

/**
 * Fetches the profiles (name and picture) of the accounts Amber shows, in batches.
 *
 * Accounts asked for within [flushDelay] of each other share one REQ per relay: the
 * default profile relays are asked for every account's kind 0 and kind 10002 at once, and
 * each account's saved relays for that account only. A kind 0 is applied as soon as any
 * relay sends it. A newer relay list sends one more kind-0 REQ to the relays it adds.
 * A batch lives until every relay sent EOSE or [eoseTimeout], not as long as the screen
 * that asked for it, so closing the account list does not cancel the fetch (#801).
 */
class ProfileSubscription(
    val client: NostrClient,
    val appContext: Context,
    val scope: CoroutineScope,
    private val settingsStore: SettingsStore,
    private val relayClient: RelayClient,
    private val flushDelay: Duration = FLUSH_DELAY,
    private val eoseTimeout: Duration = EOSE_TIMEOUT,
) : RelayConnectionListener {
    @Suppress("NoComments")
    // Iteration (updateFilters) is wrapped in synchronized(this map) and every mutation
    // (put/remove/clear) takes the same monitor, so the weakly-consistent CHM iterator
    // can never run off the end and throw NoSuchElementException when the map shrinks
    // mid-iteration. Single-key reads stay lock-free.
    private val accounts = ConcurrentHashMap<String, Account>()

    private val batches = ConcurrentHashMap<String, ProfileFetchBatch>()
    private val fetching = ConcurrentHashMap.newKeySet<String>()
    private val queue = ProfileFetchQueue()
    private val refreshingBatches = AtomicInteger()
    private val refreshing = MutableStateFlow(false)

    /** True from [refreshAll] until the batch it started has finished. */
    val isRefreshing: StateFlow<Boolean> = refreshing.asStateFlow()

    init {
        client.addConnectionListener(this)
    }

    override suspend fun onIncomingMessage(relay: IRelayClient, msgStr: String, msg: Message) {
        when (msg) {
            is EoseMessage -> batches[msg.subId]?.let { if (it.relayDone(relay.url)) finish(it) }
            is EventMessage -> batches[msg.subId]?.let { onBatchEvent(it, relay.url, msg.event) }
        }
        super.onIncomingMessage(relay, msgStr, msg)
    }

    override fun onCannotConnect(relay: IRelayClient, errorMessage: String) {
        batches.values.forEach { if (it.relayDone(relay.url)) finish(it) }
        super.onCannotConnect(relay, errorMessage)
    }

    private fun onBatchEvent(batch: ProfileFetchBatch, relay: NormalizedRelayUrl, event: Event) {
        if (!batch.accepts(relay, event) || !event.verify()) return
        batch.recordAnswer(relay, event)
        val account = savedAccount(event.pubKey) ?: return
        when (event) {
            is MetadataEvent -> applyMetadata(account, event)
            is AdvertisedRelayListEvent -> saveNewestUserWriteRelays(account, event)?.let { relays ->
                askOwnRelays(account.hexKey, relays - batch.relaysAskedAbout(account.hexKey))
            }
        }
    }

    /**
     * Applies [event]'s name and picture to [account] unless an equal or newer
     * kind-0 was already applied. Every queried relay may answer, in any order,
     * and any of them can serve an older (still validly signed) profile, which
     * must not overwrite a newer one. Locked per account: events for the same
     * account arrive concurrently from several relays' I/O threads.
     */
    @Suppress("NoComments")
    internal fun applyMetadata(account: Account, event: MetadataEvent) {
        synchronized(account) {
            if (event.createdAt <= AccountPreferences.getMetadataCreatedAt(appContext, account.npub)) return
            AccountPreferences.setMetadataCreatedAt(appContext, account.npub, event.createdAt)

            val metadata = event.contactMetaData() ?: return
            var atLeastOne = false

            metadata.name?.let { name ->
                if (account.name.value != name) {
                    account.name.update { name }
                    atLeastOne = true
                }
            }

            metadata.profilePicture()?.let { url ->
                if (account.picture.value != url) {
                    account.picture.update { url }
                    atLeastOne = true
                }
            }

            if (atLeastOne) {
                scope.launch {
                    AccountPreferences.setLastMetadataUpdate(appContext, account.npub, TimeUtils.now())
                }
            }
        }
    }

    /**
     * Starts the throttled, one-shot metadata fetch for [account], batched with the other
     * accounts asked for at about the same time. Tracks the account so incoming events
     * update its StateFlows; safe to call from any composable displaying the account.
     */
    fun updateFilter(account: Account) {
        if (BuildFlavorChecker.isOfflineFlavor()) return

        val interval = settingsStore.settings.profileFetchInterval
        if (interval == ProfileFetchInterval.NEVER) return

        track(listOf(account))
        if (account.hexKey in fetching || !isDue(account, interval)) return
        queue.add(listOf(account.hexKey), isRefresh = false)
        scheduleFlush()
    }

    /**
     * Fetches the profiles of [accounts] now, whatever the fetch interval says, and sets
     * [isRefreshing] until the fetch is done.
     */
    fun refreshAll(accounts: List<Account>) {
        if (BuildFlavorChecker.isOfflineFlavor() || accounts.isEmpty()) return
        track(accounts)
        refreshing.value = true
        queue.add(accounts.map { it.hexKey }, isRefresh = true)
        scheduleFlush()
    }

    private fun track(accounts: List<Account>) {
        synchronized(this.accounts) { accounts.forEach { this.accounts[it.hexKey] = it } }
    }

    private fun isDue(account: Account, interval: ProfileFetchInterval): Boolean {
        if (interval == ProfileFetchInterval.ALWAYS) return true
        val lastMetaData = AccountPreferences.getLastMetadataUpdate(appContext, account.npub)
        val lastCheck = AccountPreferences.getLastCheck(appContext, account.npub)
        val fetchIntervalAgo = TimeUtils.now() - (interval.minutes * 60)
        return (lastMetaData == 0L || TimeUtils.oneDayAgo() > lastMetaData) && (lastCheck == 0L || fetchIntervalAgo > lastCheck)
    }

    private fun askOwnRelays(author: String, relays: Set<NormalizedRelayUrl>) {
        if (relays.isEmpty()) return
        queue.addOwnRelays(author, relays)
        scheduleFlush()
    }

    private fun scheduleFlush() {
        queue.scheduleOnce {
            scope.launch {
                delay(flushDelay)
                flush()
            }
        }
    }

    /** Sends what was asked for since the last flush; runs [flushDelay] after the first request. */
    fun flush() {
        val queued = queue.drain()
        if (queued.authors.isNotEmpty()) {
            startBatch(firstStageAuthorsByRelay(queued.authors), FIRST_STAGE_KINDS, queued.isRefresh)
        }
        if (queued.ownRelays.isNotEmpty()) {
            startBatch(authorsByRelay(queued.ownRelays, emptySet()), OWN_RELAYS_KINDS, isRefresh = false)
        }
        updateRefreshing()
    }

    private fun firstStageAuthorsByRelay(authors: List<String>): Map<NormalizedRelayUrl, List<String>> {
        val defaultRelays = LocalPreferences.loadSettingsFromEncryptedStorage(appContext).defaultProfileRelays.toSet()
        val ownRelays = authors.mapNotNull { hexKey ->
            savedAccount(hexKey)?.let { hexKey to AccountPreferences.getUserRelays(appContext, it.npub).toSet() }
        }.toMap()
        return authorsByRelay(ownRelays, defaultRelays)
    }

    private fun startBatch(authorsByRelay: Map<NormalizedRelayUrl, List<String>>, kinds: List<Int>, isRefresh: Boolean) {
        if (authorsByRelay.isEmpty()) return
        val batch = ProfileFetchBatch(UUID.randomUUID().toString(), authorsByRelay, kinds, isRefresh)
        batches[batch.subId] = batch
        if (batch.isFirstStage()) fetching.addAll(batch.authors)
        if (isRefresh) refreshingBatches.incrementAndGet()
        relayClient.ensureConnected()
        client.subscribe(batch.subId, profileFilters(authorsByRelay, kinds))
        batch.timeout = scope.launch {
            delay(eoseTimeout)
            finish(batch)
        }
    }

    private fun ProfileFetchBatch.isFirstStage() = AdvertisedRelayListEvent.KIND in kinds

    private fun finish(batch: ProfileFetchBatch) {
        if (!close(batch)) return
        val now = TimeUtils.now()
        batch.authors.forEach { hexKey ->
            savedAccount(hexKey)?.let {
                AccountPreferences.setLastCheck(appContext, it.npub, now)
                AmberLog.d(TAG, "Profile fetch for ${it.npub}: ${batch.report(hexKey)}")
            }
        }
        updateRefreshing()
    }

    private fun close(batch: ProfileFetchBatch): Boolean {
        if (!batch.finish()) return false
        batch.timeout?.cancel()
        batches.remove(batch.subId)
        relayClient.intentionalDisconnectTime = System.currentTimeMillis()
        client.unsubscribe(batch.subId)
        if (batch.isFirstStage()) fetching.removeAll(batch.authors)
        if (batch.isRefresh) refreshingBatches.decrementAndGet()
        return true
    }

    private fun updateRefreshing() {
        refreshing.value = refreshingBatches.get() > 0 || queue.hasRefresh()
    }

    private fun savedAccount(hexKey: String): Account? {
        val account = accounts[hexKey] ?: return null
        if (SavedAccounts.contains(appContext, account.npub)) return account
        synchronized(accounts) { accounts.remove(hexKey) }
        return null
    }

    private fun saveNewestUserWriteRelays(account: Account, event: AdvertisedRelayListEvent): Set<NormalizedRelayUrl>? {
        val relays = event.writeRelaysReachableFromThisDevice() ?: event.relaysNorm()
        if (relays.isEmpty()) return null
        synchronized(account) {
            if (event.createdAt <= AccountPreferences.getUserRelaysCreatedAt(appContext, account.npub)) return null
            AccountPreferences.setUserRelays(appContext, account.npub, relays, event.createdAt)
        }
        return relays.toSet()
    }

    /**
     * Re-runs the fetch for every currently tracked account. Call when the relay list changes.
     */
    fun updateFilters() {
        val snapshot = synchronized(accounts) { accounts.values.toList() }
        snapshot.forEach { updateFilter(it) }
    }

    /**
     * Stops every fetch and forgets every account (e.g. under the kill switch or after a
     * backup restore).
     */
    fun closeSub() {
        queue.clear()
        batches.values.toList().forEach { close(it) }
        fetching.clear()
        synchronized(accounts) { accounts.clear() }
        refreshingBatches.set(0)
        updateRefreshing()
    }
}
