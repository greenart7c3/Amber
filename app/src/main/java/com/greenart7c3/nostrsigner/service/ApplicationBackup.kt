package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.normalizeAsciiRelayUrlOrNull
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.ApplicationDaos
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.models.Account
import com.vitorpamplona.crypto.kdf.Hkdf
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.crypto.verify
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.publishAndConfirm
import com.vitorpamplona.quartz.nip01Core.relay.client.listeners.RelayConnectionListener
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EventMessage
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.Message
import com.vitorpamplona.quartz.nip01Core.relay.filters.Filter
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.utils.Secp256k1Instance
import com.vitorpamplona.quartz.utils.TimeUtils
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private const val BACKUP_KIND = 30078
private const val BACKUP_D_TAG = "amber-app-backup"
private const val INBOX_KIND = 10002
private val INBOX_FETCH_TIMEOUT = 10.seconds
private val BACKUP_FETCH_TIMEOUT = 15.seconds
private const val PAYLOAD_VERSION = 1

private val AGGREGATOR_RELAY = RelayUrlNormalizer.normalizeOrNull("wss://aggr.nostr.land/")
private val INBOX_FALLBACK_RELAYS = listOfNotNull(
    RelayUrlNormalizer.normalizeOrNull("wss://nos.lol/"),
)

private val BACKUP_KEY_SALT = "amber-app-backup-salt-v1".encodeToByteArray()
private val BACKUP_KEY_INFO = "amber-app-backup-key".encodeToByteArray()
private val backupHkdf = Hkdf()

@Serializable
data class BackupPermission(
    val type: String,
    val kind: Int?,
    val acceptable: Boolean,
    val rememberType: Int,
    val acceptUntil: Long,
    val rejectUntil: Long,
    val relay: String = "",
)

@Serializable
data class BackupApplication(
    val key: String,
    val name: String,
    val relays: List<String>,
    val url: String,
    val icon: String,
    val description: String,
    val pubKey: String,
    val isConnected: Boolean,
    val secret: String,
    val useSecret: Boolean,
    val signPolicy: Int,
    val closeApplication: Boolean,
    val deleteAfter: Long,
    val lastUsed: Long,
    val localKey: String = "",
    val notifyOnAutoSign: Boolean = true,
    val permissions: List<BackupPermission>,
)

@Serializable
data class BackupPayload(
    @SerialName("v") val version: Int = PAYLOAD_VERSION,
    @SerialName("ts") val timestamp: Long = TimeUtils.now(),
    val applications: List<BackupApplication>,
)

sealed interface BackupFetchResult {
    data class Found(val payload: BackupPayload) : BackupFetchResult
    data object NoBackupFound : BackupFetchResult
    data class Failed(val message: String) : BackupFetchResult
}

sealed interface RestoreResult {
    data class Success(val apps: Int, val permissions: Int) : RestoreResult
    data object NoBackupFound : RestoreResult
    data class Failed(val message: String) : RestoreResult
}

internal fun backupKeyPair(identityPrivKey: ByteArray): KeyPair {
    val prk = backupHkdf.extract(identityPrivKey, BACKUP_KEY_SALT)
    var counter = 1
    while (true) {
        val okm = backupHkdf.expand(prk, BACKUP_KEY_INFO + byteArrayOf(counter.toByte()), 32)
        if (Secp256k1Instance.isPrivateKeyValid(okm)) return KeyPair(privKey = okm)
        counter++
        check(counter < 256) { "ApplicationBackup: could not derive a valid backup key" }
    }
}

internal fun backupSigner(account: Account): NostrSignerInternal {
    account.requirePrivateKeyAccess()
    val identityPrivKey = checkNotNull(account.signer.keyPair.privKey) {
        "ApplicationBackup: account has no private key"
    }
    return NostrSignerInternal(backupKeyPair(identityPrivKey))
}

private fun Message.ownEvent(subId: String, kind: Int, pubKey: String): Event? = (this as? EventMessage)?.takeIf { it.subId == subId && it.event.kind == kind }?.event?.takeIf { it.pubKey == pubKey }

object ApplicationBackupPayloads {
    suspend fun buildPayload(account: Account, daos: ApplicationDaos): BackupPayload {
        val apps = daos.applicationDao.getAll(account.hexKey)
        val backupApps = apps.map { app ->
            val perms = daos.permissionLookupDao.getAllByKey(app.key)
            BackupApplication(
                key = app.key,
                name = app.name,
                relays = app.relays.map { it.url },
                url = app.url,
                icon = app.icon,
                description = app.description,
                pubKey = app.pubKey,
                isConnected = app.isConnected,
                secret = app.secret,
                useSecret = app.useSecret,
                signPolicy = app.signPolicy,
                closeApplication = app.closeApplication,
                deleteAfter = app.deleteAfter,
                lastUsed = app.lastUsed,
                localKey = app.localKey,
                notifyOnAutoSign = app.notifyOnAutoSign,
                permissions = perms.map { p ->
                    BackupPermission(
                        type = p.type,
                        kind = p.kind,
                        acceptable = p.acceptable,
                        rememberType = p.rememberType,
                        acceptUntil = p.acceptUntil,
                        rejectUntil = p.rejectUntil,
                        relay = p.relay,
                    )
                },
            )
        }
        return BackupPayload(applications = backupApps)
    }

    fun toJson(payload: BackupPayload): String = AmberJson.encode(payload)

    fun fromJson(json: String): BackupPayload = AmberJson.decode(json)

    internal suspend fun decryptContent(content: String, account: Account): String? = try {
        val backupSigner = backupSigner(account)
        backupSigner.nip44Decrypt(content, backupSigner.keyPair.pubKey.toHexKey())
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        if (e is SecurityException || e is IllegalStateException) throw e
        AmberLog.e(Amber.TAG, "ApplicationBackup: failed to decrypt backup payload", e)
        null
    }

    suspend fun decryptPayload(event: Event, account: Account): BackupPayload? {
        val json = decryptContent(event.content, account) ?: return null
        return try {
            fromJson(json)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            AmberLog.e(Amber.TAG, "ApplicationBackup: failed to parse backup payload", e)
            null
        }
    }
}

object ApplicationBackup {
    suspend fun resolveReadRelays(account: Account, client: NostrClient, settingsStore: SettingsStore): Set<NormalizedRelayUrl> {
        val out = mutableSetOf<NormalizedRelayUrl>()
        AGGREGATOR_RELAY?.let { out.add(it) }
        out.addAll(INBOX_FALLBACK_RELAYS)
        out.addAll(fetchInboxRelays(account, client, settingsStore))
        return out
    }

    suspend fun resolveWriteRelays(account: Account, client: NostrClient, settingsStore: SettingsStore): Set<NormalizedRelayUrl> {
        val inbox = fetchInboxRelays(account, client, settingsStore)
        if (inbox.isNotEmpty()) return inbox
        val out = mutableSetOf<NormalizedRelayUrl>()
        AGGREGATOR_RELAY?.let { out.add(it) }
        out.addAll(INBOX_FALLBACK_RELAYS)
        return out
    }

    private suspend fun fetchInboxRelays(account: Account, client: NostrClient, settingsStore: SettingsStore): Set<NormalizedRelayUrl> {
        val discoveryRelays = mutableSetOf<NormalizedRelayUrl>().apply {
            addAll(settingsStore.settings.defaultProfileRelays)
            AGGREGATOR_RELAY?.let { add(it) }
            addAll(INBOX_FALLBACK_RELAYS)
        }
        if (discoveryRelays.isEmpty()) return emptySet()

        val subId = UUID.randomUUID().toString()
        val latest = mutableMapOf<Long, Event>()

        val listener = object : RelayConnectionListener {
            override suspend fun onIncomingMessage(relay: IRelayClient, msgStr: String, msg: Message) {
                msg.ownEvent(subId, INBOX_KIND, account.hexKey)?.let { event ->
                    if (event.verify()) {
                        latest[event.createdAt] = event
                    }
                }
                super.onIncomingMessage(relay, msgStr, msg)
            }
        }

        client.addConnectionListener(listener)
        try {
            val filter = Filter(
                kinds = listOf(INBOX_KIND),
                authors = listOf(account.hexKey),
                limit = 1,
            )
            if (!client.isActive()) client.connect()
            client.subscribe(subId, discoveryRelays.associateWith { listOf(filter) })
            delay(INBOX_FETCH_TIMEOUT)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            AmberLog.w(Amber.TAG, "ApplicationBackup: inbox relay fetch failed", e)
        } finally {
            runCatching { client.unsubscribe(subId) }
            client.removeConnectionListener(listener)
        }

        val newest = latest.maxByOrNull { it.key }?.value ?: return emptySet()
        return newest.tags
            .asSequence()
            .filter { it.size >= 2 && it[0] == "r" }
            .mapNotNull { tag ->
                val url = tag[1]
                val marker = tag.getOrNull(2)?.lowercase()
                if (marker == null || marker == "read") {
                    normalizeAsciiRelayUrlOrNull(url)
                } else {
                    null
                }
            }
            .toSet()
    }

    suspend fun publishBackup(npub: String, account: Account, accountRepository: AccountRepository, relayClient: RelayClient, settingsStore: SettingsStore): Boolean {
        if (BuildFlavorChecker.isOfflineFlavor()) return false
        return try {
            encryptAndPublish(npub, account, accountRepository, relayClient, settingsStore)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            AmberLog.e(Amber.TAG, "ApplicationBackup: failed to publish backup for $npub", e)
            false
        }
    }

    private suspend fun encryptAndPublish(npub: String, account: Account, accountRepository: AccountRepository, relayClient: RelayClient, settingsStore: SettingsStore): Boolean {
        val payload = ApplicationBackupPayloads.buildPayload(account, accountRepository.daos(npub))
        if (payload.applications.isEmpty()) {
            AmberLog.d(Amber.TAG, "ApplicationBackup: no applications to backup for $npub, skipping")
            return true
        }
        val json = ApplicationBackupPayloads.toJson(payload)
        val backupSigner = backupSigner(account)
        val encrypted = backupSigner.nip44Encrypt(json, backupSigner.keyPair.pubKey.toHexKey())
        val event = account.signSync<Event>(
            TimeUtils.now(),
            BACKUP_KIND,
            arrayOf(
                arrayOf("d", BACKUP_D_TAG),
                arrayOf("client", "amber"),
            ),
            encrypted,
        )
        val relays = resolveWriteRelays(account, relayClient.client, settingsStore)
        if (relays.isEmpty()) {
            AmberLog.w(Amber.TAG, "ApplicationBackup: no relays resolved for backup")
            return false
        }
        relayClient.ensureConnected()
        val ok = relayClient.client.publishAndConfirm(event, relays, untilFirstAccept = true)
        AmberLog.d(Amber.TAG, "ApplicationBackup: publish for $npub result=$ok relays=${relays.size}")
        return ok
    }

    suspend fun fetchLatestBackupEvent(account: Account, relays: Set<NormalizedRelayUrl>, client: NostrClient): Event? {
        if (BuildFlavorChecker.isOfflineFlavor()) return null
        if (relays.isEmpty()) return null

        val subId = UUID.randomUUID().toString()
        val received = mutableMapOf<Long, Event>()

        val listener = object : RelayConnectionListener {
            override suspend fun onIncomingMessage(relay: IRelayClient, msgStr: String, msg: Message) {
                msg.ownEvent(subId, BACKUP_KIND, account.hexKey)?.let { event ->
                    val identifier = event.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.getOrNull(1)
                    if (identifier == BACKUP_D_TAG && event.verify()) {
                        received[event.createdAt] = event
                    }
                }
                super.onIncomingMessage(relay, msgStr, msg)
            }
        }

        client.addConnectionListener(listener)
        try {
            val filter = Filter(
                kinds = listOf(BACKUP_KIND),
                authors = listOf(account.hexKey),
                tags = mapOf("d" to listOf(BACKUP_D_TAG)),
                limit = 1,
            )
            if (!client.isActive()) client.connect()
            client.subscribe(subId, relays.associateWith { listOf(filter) })
            delay(BACKUP_FETCH_TIMEOUT)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            AmberLog.e(Amber.TAG, "ApplicationBackup: failed to fetch backup event", e)
        } finally {
            runCatching { client.unsubscribe(subId) }
            client.removeConnectionListener(listener)
        }

        return received.maxByOrNull { it.key }?.value
    }

    suspend fun fetchLatestPayload(account: Account, client: NostrClient, settingsStore: SettingsStore): BackupFetchResult {
        val relays = resolveReadRelays(account, client, settingsStore)
        val event = fetchLatestBackupEvent(account, relays, client) ?: return BackupFetchResult.NoBackupFound
        val payload = ApplicationBackupPayloads.decryptPayload(event, account) ?: return BackupFetchResult.Failed("Failed to decrypt backup")
        return BackupFetchResult.Found(payload)
    }
}

object ApplicationBackupRestore {
    internal fun isExpired(app: BackupApplication, now: Long): Boolean = app.deleteAfter in 1..<now

    suspend fun restoreFromPayload(npub: String, payload: BackupPayload, accountRepository: AccountRepository, relayClient: RelayClient): RestoreResult = try {
        val dao = accountRepository.daos(npub).permissionWriteDao
        var apps = 0
        var permissions = 0
        val now = TimeUtils.now()
        payload.applications.filterNot { isExpired(it, now) }.forEach { backupApp ->
            val entity = ApplicationEntity(
                key = backupApp.key,
                name = backupApp.name,
                relays = backupApp.relays.mapNotNull { normalizeAsciiRelayUrlOrNull(it) },
                url = backupApp.url,
                icon = backupApp.icon,
                description = backupApp.description,
                pubKey = backupApp.pubKey,
                isConnected = backupApp.isConnected,
                secret = backupApp.secret,
                useSecret = backupApp.useSecret,
                signPolicy = backupApp.signPolicy,
                closeApplication = backupApp.closeApplication,
                deleteAfter = backupApp.deleteAfter,
                lastUsed = backupApp.lastUsed,
                localKey = backupApp.localKey,
                notifyOnAutoSign = backupApp.notifyOnAutoSign,
            )
            val perms = backupApp.permissions.map { p ->
                ApplicationPermissionsEntity(
                    id = null,
                    pkKey = backupApp.key,
                    type = p.type,
                    kind = p.kind,
                    acceptable = p.acceptable,
                    rememberType = p.rememberType,
                    acceptUntil = p.acceptUntil,
                    rejectUntil = p.rejectUntil,
                    relay = p.relay,
                )
            }
            dao.insertApplicationWithPermissions(
                ApplicationWithPermissions(
                    application = entity,
                    permissions = perms.toMutableList(),
                ),
            )
            apps++
            permissions += perms.size
        }
        relayClient.resubscribeAll()
        RestoreResult.Success(apps, permissions)
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        AmberLog.e(Amber.TAG, "ApplicationBackup: failed to restore payload for $npub", e)
        RestoreResult.Failed(e.message ?: "Unknown error")
    }
}
