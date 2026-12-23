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
import androidx.collection.LruCache
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.common.bunkerFilters
import com.greenart7c3.nostrsigner.common.relays.RelayHealthTracker
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.models.Account
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.listeners.RelayConnectionListener
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EventMessage
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.Message
import com.vitorpamplona.quartz.nip01Core.relay.commands.toRelay.Command
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.utils.TimeUtils
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

private const val BUNKER_SUB_KEY = "bunker"
internal const val MAX_CONCURRENT_BUNKER_CONSUMERS = 4
internal const val MAX_QUEUED_BUNKER_EVENTS = 256

class NotificationSubscription(
    val client: NostrClient,
    val appContext: Context,
    settingsStore: SettingsStore,
    private val accountRepository: AccountRepository,
    private val scope: CoroutineScope,
    private val notificationCache: LruCache<String, Long>,
    bunkerResponder: BunkerResponder,
    autoSignNotifier: AutoSignNotifier? = null,
    private val ensureConnected: () -> Unit = {},
    private val onSubscribedRelaysChanged: (Set<NormalizedRelayUrl>) -> Unit = {},
    private val onFilterUpdated: suspend () -> Unit = {},
) : RelayConnectionListener {
    private val eventNotificationConsumer =
        EventNotificationConsumer(appContext, settingsStore, accountRepository, scope, notificationCache, bunkerResponder, autoSignNotifier) { updateFilter() }

    private val subIds = ConcurrentHashMap<String, String>()
    private val refreshMutex = Mutex()
    private val consumerSemaphore = Semaphore(MAX_CONCURRENT_BUNKER_CONSUMERS)
    private val pendingEvents = AtomicInteger(0)
    private var closeGeneration = 0L
    private val _subscribedRelays = MutableStateFlow<Set<NormalizedRelayUrl>>(emptySet())
    val subscribedRelays: StateFlow<Set<NormalizedRelayUrl>> = _subscribedRelays.asStateFlow()

    init {
        client.addConnectionListener(this)
    }

    override suspend fun onIncomingMessage(relay: IRelayClient, msgStr: String, msg: Message) {
        if (msg is EventMessage && subIds.containsValue(msg.subId)) {
            enqueueBunkerEvent(msg.event, relay.url)
        }
        super.onIncomingMessage(relay, msgStr, msg)
    }

    private fun enqueueBunkerEvent(event: Event, relayUrl: NormalizedRelayUrl) {
        if (pendingEvents.incrementAndGet() > MAX_QUEUED_BUNKER_EVENTS) {
            pendingEvents.decrementAndGet()
            AmberLog.w("NotificationSubscription", "Dropping bunker event ${event.id}: $MAX_QUEUED_BUNKER_EVENTS events already queued")
            return
        }
        val job = try {
            scope.launch {
                consumerSemaphore.withPermit {
                    eventNotificationConsumer.consume(event, relayUrl)
                }
            }
        } catch (t: Throwable) {
            pendingEvents.decrementAndGet()
            throw t
        }
        job.invokeOnCompletion { pendingEvents.decrementAndGet() }
    }

    override fun onSent(relay: IRelayClient, cmdStr: String, cmd: Command, success: Boolean) {
        AmberLog.d("NotificationSubscription", "onSend: ${relay.url}, $cmdStr, $success")
        super.onSent(relay, cmdStr, cmd, success)
    }

    suspend fun updateFilter() {
        val generationAtCall = synchronized(subIds) { closeGeneration }
        var updated = false
        refreshMutex.withLock {
            if (BuildFlavorChecker.isOfflineFlavor()) return@withLock
            if (generationAtCall != synchronized(subIds) { closeGeneration }) return@withLock
            val keysByRelay = linkedMapOf<NormalizedRelayUrl, MutableSet<String>>()
            val indexEntries = mutableMapOf<String, LocalKeyAccountIndex.Match>()
            val since = computeSince()

            AccountStorage.all(appContext).forEach { account ->
                val allConnections = cachedConnections(account).filterNot { it.isExpired() }
                val connectionsWithLocalKey = allConnections.filter { it.localKey.isNotEmpty() }
                val hasLegacyConnections = allConnections.any { it.localKey.isEmpty() && it.relays.isNotEmpty() }

                for (conn in connectionsWithLocalKey) {
                    val connPubKey = conn.localPubKey
                    indexEntries[connPubKey] = LocalKeyAccountIndex.Match(account.npub, conn.localKey)

                    val connRelays = conn.relays.ifEmpty { accountRepository.getSavedRelays(account) }.withoutDeadRelays()
                    connRelays.forEach { keysByRelay.getOrPut(it) { linkedSetOf() }.add(connPubKey) }
                }

                if (hasLegacyConnections) {
                    accountRepository.getSavedRelays(account)
                        .withoutDeadRelays()
                        .forEach { keysByRelay.getOrPut(it) { linkedSetOf() }.add(account.hexKey) }
                }
            }

            synchronized(subIds) {
                if (generationAtCall != closeGeneration) return@withLock
                makeRoutableThenSubscribe(indexEntries, keysByRelay, since)
                val activeSubKeys = if (keysByRelay.isEmpty()) emptySet() else setOf(BUNKER_SUB_KEY)

                val staleSubKeys = subIds.keys.filter { it !in activeSubKeys }
                for (subKey in staleSubKeys) {
                    subIds.remove(subKey)?.let { subId ->
                        client.unsubscribe(subId)
                    }
                }
                publishSubscribedRelays(keysByRelay.keys.toSet())
                updated = true
            }
        }
        if (updated) {
            onFilterUpdated()
        }
    }

    private fun makeRoutableThenSubscribe(
        indexEntries: Map<String, LocalKeyAccountIndex.Match>,
        keysByRelay: Map<NormalizedRelayUrl, Set<String>>,
        since: Long,
    ) {
        LocalKeyAccountIndex.replaceAll(indexEntries)
        if (keysByRelay.isNotEmpty()) {
            val subId = subIds.getOrPut(BUNKER_SUB_KEY) { UUID.randomUUID().toString() }
            client.subscribe(subId, bunkerFilters(keysByRelay, since))
            ensureConnected()
        }
    }

    fun closeAllSubs() {
        synchronized(subIds) {
            closeGeneration++
            subIds.values.forEach { client.unsubscribe(it) }
            subIds.clear()
            LocalKeyAccountIndex.replaceAll(emptyMap())
            publishSubscribedRelays(emptySet())
        }
    }

    private fun publishSubscribedRelays(relays: Set<NormalizedRelayUrl>) {
        _subscribedRelays.value = relays
        onSubscribedRelaysChanged(relays)
    }

    private suspend fun cachedConnections(account: Account): List<ApplicationEntity> = accountRepository.daos(account.npub).applicationDao.getAll(account.hexKey)

    private fun Iterable<NormalizedRelayUrl>.withoutDeadRelays(): List<NormalizedRelayUrl> = filterNot { RelayHealthTracker.isDead(it) }

    private fun computeSince(): Long {
        val now = TimeUtils.now()
        val latest = synchronized(notificationCache) { notificationCache.snapshot().values.maxOrNull() ?: 0L }
        return if (latest > 0) minOf(latest, now) else now
    }
}
