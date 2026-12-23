package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.PrivateHosts
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.publishAndConfirm
import com.vitorpamplona.quartz.nip01Core.relay.client.listeners.RelayConnectionListener
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EventMessage
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.Message
import com.vitorpamplona.quartz.nip01Core.relay.filters.Filter
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip46RemoteSigner.NostrConnectEvent
import com.vitorpamplona.quartz.utils.TimeUtils
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

object RelayChecker {
    internal var clientFactory: () -> NostrClient = AmberDesktop::newClient
    internal var connectTimeout: Duration = 30.seconds
    internal var connectPollDelay: Duration = 200.milliseconds
    internal var publishRetryDelay: Duration = 1.seconds
    internal var publishTimeoutSeconds: Long = 15L
    internal var filterPollDelay: Duration = 1.seconds
    internal var filterPollAttempts: Int = 10

    internal fun resetForTest() {
        clientFactory = AmberDesktop::newClient
        connectTimeout = 30.seconds
        connectPollDelay = 200.milliseconds
        publishRetryDelay = 1.seconds
        publishTimeoutSeconds = 15L
        filterPollDelay = 1.seconds
        filterPollAttempts = 10
    }

    enum class Outcome {
        OK,
        CANNOT_CONNECT,
        FILTER_FAILED,
    }

    fun isPrivateIp(url: String): Boolean = LocalRelays.isLocal(url)

    fun normalizeUserInput(url: String): NormalizedRelayUrl? = PrivateHosts.normalizeUserRelayUrl(url, LocalRelays::hostOf)

    private fun relaysAlreadyTrustedByUser(): Set<NormalizedRelayUrl> {
        val saved = mutableSetOf<NormalizedRelayUrl>()
        saved += SettingsStore.settings.value.normalizedDefaultRelays()
        AccountsStore.accounts.value.forEach { record ->
            AmberDesktop.store(record.npub).apps.value.forEach { app ->
                saved += app.app.normalizedRelays()
            }
        }
        return saved
    }

    suspend fun check(relay: NormalizedRelayUrl): Outcome {
        if (relay in relaysAlreadyTrustedByUser()) return Outcome.OK

        val client = clientFactory()
        val signer = NostrSignerInternal(KeyPair())
        val pubKeyHex = signer.keyPair.pubKey.toHexKey()
        val encrypted = signer.signerSync.nip04Encrypt("Test bunker event", pubKeyHex)
        val signedEvent = signer.signerSync.sign<Event>(
            TimeUtils.now(),
            NostrConnectEvent.KIND,
            arrayOf(arrayOf("p", pubKeyHex)),
            encrypted,
        )

        val subId = UUID.randomUUID().toString().substring(0, 4)
        var connected = false
        var filterResult = false

        val listener = object : RelayConnectionListener {
            override fun onConnected(relay: IRelayClient, pingMillis: Int, compressed: Boolean) {
                connected = true
                super.onConnected(relay, pingMillis, compressed)
            }

            override suspend fun onIncomingMessage(relay: IRelayClient, msgStr: String, msg: Message) {
                if (msg is EventMessage && msg.subId == subId && msg.event.id == signedEvent.id) {
                    filterResult = true
                }
                super.onIncomingMessage(relay, msgStr, msg)
            }
        }

        client.addConnectionListener(listener)
        try {
            client.connect()
            client.subscribe(
                subId,
                mapOf(
                    relay to listOf(
                        Filter(
                            kinds = listOf(NostrConnectEvent.KIND),
                            tags = mapOf("p" to listOf(pubKeyHex)),
                        ),
                    ),
                ),
            )

            val canContinue = withTimeoutOrNull(connectTimeout) {
                while (!connected) delay(connectPollDelay)
                true
            }
            if (canContinue == null) return Outcome.CANNOT_CONNECT

            var published = false
            var attempts = 0
            while (!published && attempts < 3) {
                published = client.publishAndConfirm(signedEvent, setOf(relay), timeoutInSeconds = publishTimeoutSeconds)
                if (!published) {
                    attempts++
                    delay(publishRetryDelay)
                }
            }
            if (!published) return Outcome.FILTER_FAILED

            var count = 0
            while (!filterResult && count < filterPollAttempts) {
                delay(filterPollDelay)
                count++
            }
            return if (filterResult) Outcome.OK else Outcome.FILTER_FAILED
        } finally {
            runCatching { client.unsubscribe(subId) }
            client.removeConnectionListener(listener)
            runCatching { client.close() }
        }
    }
}
