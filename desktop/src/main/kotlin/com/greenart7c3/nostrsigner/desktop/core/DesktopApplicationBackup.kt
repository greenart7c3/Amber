package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.backup.BACKUP_D_TAG
import com.greenart7c3.nostrsigner.common.backup.BACKUP_KIND
import com.greenart7c3.nostrsigner.common.backup.BackupApplication
import com.greenart7c3.nostrsigner.common.backup.BackupPayload
import com.greenart7c3.nostrsigner.common.backup.DesktopAppPartition
import com.greenart7c3.nostrsigner.common.backup.decryptBackupPayload
import com.greenart7c3.nostrsigner.common.backup.encryptBackupPayload
import com.greenart7c3.nostrsigner.common.backup.partitionDesktopCompatibleApps
import com.greenart7c3.nostrsigner.common.normalizeAsciiRelayUrlOrNull
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.crypto.verify
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.publishAndConfirm
import com.vitorpamplona.quartz.nip01Core.relay.client.listeners.RelayConnectionListener
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EoseMessage
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EventMessage
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.Message
import com.vitorpamplona.quartz.nip01Core.relay.filters.Filter
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.utils.TimeUtils
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

private const val INBOX_KIND = 10002
private val INBOX_FETCH_TIMEOUT = 10.seconds
private val BACKUP_FETCH_TIMEOUT = 15.seconds

private val AGGREGATOR_RELAY = RelayUrlNormalizer.normalizeOrNull("wss://aggr.nostr.land/")
private val INBOX_FALLBACK_RELAYS = listOfNotNull(
    RelayUrlNormalizer.normalizeOrNull("wss://nos.lol/"),
)

sealed interface DesktopRelayBackupFetchResult {
    data class Found(val payload: BackupPayload, val partition: DesktopAppPartition) : DesktopRelayBackupFetchResult
    data object NoBackupFound : DesktopRelayBackupFetchResult
    data class Failed(val message: String) : DesktopRelayBackupFetchResult
}

data class DesktopRelayRestoreResult(
    val apps: Int,
    val permissions: Int,
)

object DesktopApplicationBackup {
    private const val TAG = "DesktopAppBackup"

    internal var inboxFetchTimeout: Duration = INBOX_FETCH_TIMEOUT
    internal var backupFetchTimeout: Duration = BACKUP_FETCH_TIMEOUT
    internal var publishTimeoutSeconds: Long = 15L

    internal fun resetForTest() {
        inboxFetchTimeout = INBOX_FETCH_TIMEOUT
        backupFetchTimeout = BACKUP_FETCH_TIMEOUT
        publishTimeoutSeconds = 15L
    }

    suspend fun publishBackup(
        account: DesktopAccount,
        clientFactory: () -> NostrClient = AmberDesktop::newClient,
        explicitRelays: Set<NormalizedRelayUrl>? = null,
    ): Boolean {
        if (PassphraseLock.isLocked()) return false
        val privKey = account.signer.keyPair.privKey ?: return false
        val payload = DesktopAccountBackup.buildDesktopBackupPayload(account.npub)
        if (payload.applications.isEmpty()) return true

        val client = clientFactory()
        return try {
            val encrypted = encryptBackupPayload(payload, privKey)
            val event = account.signSync<Event>(
                createdAt = TimeUtils.now(),
                kind = BACKUP_KIND,
                tags = arrayOf(
                    arrayOf("d", BACKUP_D_TAG),
                    arrayOf("client", "amber"),
                ),
                content = encrypted,
            )
            val relays = explicitRelays ?: resolveWriteRelays(account, client)
            if (relays.isEmpty()) return false
            if (!client.isActive()) client.connect()
            client.publishAndConfirm(event, relays, timeoutInSeconds = publishTimeoutSeconds, untilFirstAccept = true)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            AmberLogger.e(TAG, "Failed to publish applications backup for ${account.npub}", e)
            false
        } finally {
            runCatching { client.close() }
        }
    }

    suspend fun fetchLatestPayload(
        account: DesktopAccount,
        clientFactory: () -> NostrClient = AmberDesktop::newClient,
        explicitRelays: Set<NormalizedRelayUrl>? = null,
        now: Long = TimeUtils.now(),
    ): DesktopRelayBackupFetchResult {
        if (PassphraseLock.isLocked()) return DesktopRelayBackupFetchResult.Failed("Locked")
        val privKey = account.signer.keyPair.privKey ?: return DesktopRelayBackupFetchResult.Failed("Missing key")
        val client = clientFactory()
        return try {
            val relays = explicitRelays ?: resolveReadRelays(account, client)
            val event = fetchLatestBackupEvent(account, relays, client)
                ?: return DesktopRelayBackupFetchResult.NoBackupFound
            val payload = decryptBackupPayload(event.content, privKey)
                ?: return DesktopRelayBackupFetchResult.Failed("Failed to decrypt backup")
            val partition = partitionDesktopCompatibleApps(payload.applications, account.hexKey, now)
            DesktopRelayBackupFetchResult.Found(payload, partition)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            AmberLogger.e(TAG, "Failed to fetch applications backup for ${account.npub}", e)
            DesktopRelayBackupFetchResult.Failed(e.message ?: "Unknown error")
        } finally {
            runCatching { client.close() }
        }
    }

    suspend fun restoreApps(
        account: DesktopAccount,
        selectedApps: List<BackupApplication>,
        now: Long = TimeUtils.now(),
        updateFilters: Boolean = true,
    ): DesktopRelayRestoreResult {
        if (PassphraseLock.isLocked()) throw DesktopKeyStore.LockedException()
        val store = AmberDesktop.store(account.npub)
        val compatible = partitionDesktopCompatibleApps(selectedApps, account.hexKey, now).compatible
        var apps = 0
        var permissions = 0
        compatible.forEach { app ->
            store.upsert(
                AppWithPermissions(
                    app = app.toDesktopAppRecord(account.hexKey),
                    permissions = app.permissions.map { it.toDesktopPermissionRecord() }.toMutableList(),
                ),
            )
            apps++
            permissions += app.permissions.size
        }
        if (updateFilters && apps > 0) {
            AmberDesktop.engine.checkForNewRelaysAndUpdateAllFilters()
        }
        return DesktopRelayRestoreResult(apps = apps, permissions = permissions)
    }

    private suspend fun resolveReadRelays(account: DesktopAccount, client: NostrClient): Set<NormalizedRelayUrl> = buildSet {
        AGGREGATOR_RELAY?.let { add(it) }
        addAll(INBOX_FALLBACK_RELAYS)
        addAll(savedUserRelays(account.npub))
        addAll(fetchInboxRelays(account, client))
    }

    private suspend fun resolveWriteRelays(account: DesktopAccount, client: NostrClient): Set<NormalizedRelayUrl> {
        val inbox = fetchInboxRelays(account, client)
        if (inbox.isNotEmpty()) return inbox
        val saved = savedUserRelays(account.npub)
        if (saved.isNotEmpty()) return saved
        return buildSet {
            AGGREGATOR_RELAY?.let { add(it) }
            addAll(INBOX_FALLBACK_RELAYS)
        }
    }

    private fun savedUserRelays(npub: String): Set<NormalizedRelayUrl> = AccountsStore.get(npub)?.userRelays.orEmpty()
        .mapNotNull { normalizeAsciiRelayUrlOrNull(it) }
        .toSet()

    private suspend fun fetchInboxRelays(account: DesktopAccount, client: NostrClient): Set<NormalizedRelayUrl> {
        val discoveryRelays = buildSet {
            addAll(SettingsStore.settings.value.normalizedProfileRelays())
            AGGREGATOR_RELAY?.let { add(it) }
            addAll(INBOX_FALLBACK_RELAYS)
        }
        if (discoveryRelays.isEmpty()) return emptySet()

        val filter = Filter(kinds = listOf(INBOX_KIND), authors = listOf(account.hexKey), limit = 1)
        val newest = fetchLatestEvent(
            client = client,
            relays = discoveryRelays,
            filter = filter,
            timeout = inboxFetchTimeout,
            accept = { event -> event.kind == INBOX_KIND && event.pubKey == account.hexKey && event.verify() },
        ) ?: return emptySet()

        return newest.tags
            .asSequence()
            .filter { it.size >= 2 && it[0] == "r" }
            .mapNotNull { tag ->
                val marker = tag.getOrNull(2)?.lowercase()
                if (marker == null || marker == "read") normalizeAsciiRelayUrlOrNull(tag[1]) else null
            }
            .toSet()
    }

    private suspend fun fetchLatestBackupEvent(
        account: DesktopAccount,
        relays: Set<NormalizedRelayUrl>,
        client: NostrClient,
    ): Event? {
        if (relays.isEmpty()) return null
        val filter = Filter(
            kinds = listOf(BACKUP_KIND),
            authors = listOf(account.hexKey),
            tags = mapOf("d" to listOf(BACKUP_D_TAG)),
            limit = 1,
        )
        return fetchLatestEvent(
            client = client,
            relays = relays,
            filter = filter,
            timeout = backupFetchTimeout,
            accept = { event ->
                val identifier = event.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.getOrNull(1)
                event.kind == BACKUP_KIND && event.pubKey == account.hexKey && identifier == BACKUP_D_TAG && event.verify()
            },
        )
    }

    private suspend fun fetchLatestEvent(
        client: NostrClient,
        relays: Set<NormalizedRelayUrl>,
        filter: Filter,
        timeout: Duration,
        accept: (Event) -> Boolean,
    ): Event? {
        val subId = UUID.randomUUID().toString()
        val received = ConcurrentHashMap<Long, Event>()
        val pending = ConcurrentHashMap.newKeySet<NormalizedRelayUrl>().apply { addAll(relays) }
        val done = CompletableDeferred<Unit>()

        val listener = object : RelayConnectionListener {
            override suspend fun onIncomingMessage(relay: IRelayClient, msgStr: String, msg: Message) {
                when (msg) {
                    is EventMessage if msg.subId == subId -> {
                        if (accept(msg.event)) received[msg.event.createdAt] = msg.event
                    }
                    is EoseMessage if msg.subId == subId -> {
                        if (pending.remove(relay.url) && pending.isEmpty()) done.complete(Unit)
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
            if (!client.isActive()) client.connect()
            client.subscribe(subId, relays.associateWith { listOf(filter) })
            withTimeoutOrNull(timeout) { done.await() }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            AmberLogger.e(TAG, "Relay fetch failed", e)
        } finally {
            runCatching { client.unsubscribe(subId) }
            client.removeConnectionListener(listener)
        }
        return received.maxByOrNull { it.key }?.value
    }
}
