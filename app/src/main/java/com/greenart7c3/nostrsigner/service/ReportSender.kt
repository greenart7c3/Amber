/**
 * Copyright (c) 2025 Vitor Pamplona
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
import android.content.Intent
import android.util.Log
import androidx.core.net.toUri
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.common.PrivateHosts
import com.greenart7c3.nostrsigner.common.resolveDmInboxRelays
import com.greenart7c3.nostrsigner.common.wrapsForRecipient
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.defaultIndexerRelays
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.fetchAll
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.publishAndConfirm
import com.vitorpamplona.quartz.nip01Core.relay.filters.Filter
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.EventTemplate
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip01Core.tags.people.PTag
import com.vitorpamplona.quartz.nip17Dm.NIP17Factory
import com.vitorpamplona.quartz.nip17Dm.messages.ChatMessageEvent
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.nip40Expiration.expiration
import com.vitorpamplona.quartz.utils.Hex
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private const val THIRTY_DAYS_SECONDS = 30L * 86_400
private const val FETCH_TIMEOUT_MS = 10_000L
private const val TOR_FETCH_TIMEOUT_MS = 30_000L
private const val PUBLISH_TIMEOUT_SECONDS = 15L
private const val TOR_PUBLISH_TIMEOUT_SECONDS = 60L

class ReportSender(
    private val appContext: Context,
    private val relayClient: RelayClient,
    private val settingsStore: SettingsStore,
    private val scope: CoroutineScope,
) {
    fun send(
        account: Account?,
        report: String,
        copyToClipboard: suspend (String) -> Unit,
        anonymous: Boolean = false,
        onDone: () -> Unit,
    ) {
        if (report.isBlank()) {
            onDone()
            return
        }
        when {
            BuildFlavorChecker.isOfflineFlavor() -> sendOffline(report, copyToClipboard, onDone)
            anonymous -> sendOnline(report, onDone) {
                NIP17Factory().createMessageNIP17(it, NostrSignerInternal(KeyPair()))
            }
            account != null -> sendOnline(report, onDone, account::createMessageNIP17)
            else -> sendOffline(report, copyToClipboard, onDone)
        }
    }

    private fun sendOffline(
        report: String,
        copyToClipboard: suspend (String) -> Unit,
        onDone: () -> Unit,
    ) {
        scope.launch(Dispatchers.Main) {
            try {
                copyToClipboard(report)
                val intent = Intent(Intent.ACTION_VIEW)
                val npub = Hex.decode(Amber.DEVELOPER_HEX_KEY).toNpub()
                intent.data = "nostr:$npub".toUri()
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                appContext.startActivity(intent)
                onDone()
            } catch (_: Exception) {
                onDone()
            }
        }
    }

    private fun sendOnline(
        report: String,
        onDone: () -> Unit,
        createMessage: suspend (EventTemplate<ChatMessageEvent>) -> NIP17Factory.Result,
    ) {
        scope.launch {
            try {
                sendDeveloperDm(
                    relayClient = relayClient,
                    settingsStore = settingsStore,
                    parentScope = scope,
                    report = report,
                    expirationSeconds = THIRTY_DAYS_SECONDS,
                    createMessage = createMessage,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(Amber.TAG, "Failed to send report DM", e)
            } finally {
                onDone()
            }
        }
    }
}

internal suspend fun sendDeveloperDm(
    relayClient: RelayClient,
    settingsStore: SettingsStore,
    parentScope: CoroutineScope,
    report: String,
    expirationSeconds: Long,
    createMessage: suspend (EventTemplate<ChatMessageEvent>) -> NIP17Factory.Result,
) {
    val clientScope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    val client = NostrClient(relayClient.factory, clientScope)
    try {
        client.connect()
        val relays = resolveDeveloperDmRelays(client, settingsStore)
        if (relays.isEmpty()) {
            Log.w(Amber.TAG, "Could not resolve developer DM inbox relays")
            return
        }
        val publishTimeoutSeconds =
            if (settingsStore.settings.useProxy) TOR_PUBLISH_TIMEOUT_SECONDS else PUBLISH_TIMEOUT_SECONDS
        val template = ChatMessageEvent.build(
            msg = report,
            to = listOf(PTag(Amber.DEVELOPER_HEX_KEY)),
            createdAt = System.currentTimeMillis() / 1000,
        ) {
            expiration(TimeUtils.now() + expirationSeconds)
        }
        val signedEvents = createMessage(template)
        wrapsForRecipient(signedEvents.wraps, Amber.DEVELOPER_HEX_KEY)
            .forEach { wrap ->
                client.publishAndConfirm(
                    event = wrap,
                    relayList = relays,
                    timeoutInSeconds = publishTimeoutSeconds,
                    untilFirstAccept = true,
                )
            }
    } finally {
        client.close()
        clientScope.cancel()
    }
}

internal suspend fun resolveDeveloperDmRelays(
    client: NostrClient,
    settingsStore: SettingsStore,
): Set<NormalizedRelayUrl> {
    val settings = settingsStore.settings
    val allowOnion = settings.useProxy
    val discoveryRelays = discoveryRelaysFor(settings.defaultProfileRelays, allowOnion)
    val timeoutMs = if (allowOnion) TOR_FETCH_TIMEOUT_MS else FETCH_TIMEOUT_MS
    return resolveDmInboxRelays(
        pubKey = Amber.DEVELOPER_HEX_KEY,
        discoveryRelays = discoveryRelays,
        isAllowedUrl = { isAllowedDeveloperRelay(it, allowOnion) },
        fetch = { relays, filter -> fetchEventsFromRelays(client, relays, filter, timeoutMs) },
    )
}

internal fun discoveryRelaysFor(
    configured: List<NormalizedRelayUrl>,
    allowOnion: Boolean,
): Set<NormalizedRelayUrl> = configured
    .filter { allowOnion || !PrivateAddress.isOnion(it.url) }
    .ifEmpty { defaultIndexerRelays }
    .toSet()

internal fun isAllowedDeveloperRelay(
    url: NormalizedRelayUrl,
    allowOnion: Boolean,
): Boolean {
    val host = PrivateAddress.hostOf(url.url) ?: return false
    if (PrivateHosts.isLocalOrPrivateHost(host)) return false
    if (!allowOnion && PrivateHosts.isOnionHost(host)) return false
    return true
}

private suspend fun fetchEventsFromRelays(
    client: NostrClient,
    relays: Set<NormalizedRelayUrl>,
    filter: Filter,
    timeoutMs: Long,
): List<Event> = coroutineScope {
    relays.map { relay ->
        async {
            try {
                client.fetchAll(relay, listOf(filter), timeoutMs)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }
    }.awaitAll().flatten()
}
