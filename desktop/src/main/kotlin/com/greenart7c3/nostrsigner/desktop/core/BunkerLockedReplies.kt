package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.BUNKER_REPLY_ATTEMPTS
import com.greenart7c3.nostrsigner.common.ConnectionReplyKey
import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.common.publishNip46Reply
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.OptimizedJsonMapper
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip04Dm.crypto.EncryptedInfo
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

internal const val LOCKED_REPLY_ERROR = "Amber is locked. Unlock Amber and try again."

internal suspend fun BunkerEngine.onLocked() {
    val dropped = dropPending("signer locked") { true }
    connectionByPubKey = emptyMap()
    if (LockedConnectionIndex.hasEntries()) {
        updateFilter()
        client.connect()
        scope.launch { replyLockedToPendingNip46(dropped) }
    } else {
        if (dropped.any(::isReplyablePendingNip46)) {
            replyLockedToPendingNip46(dropped)
        }
        unsubscribeAll()
        RelayConnections.disconnectIntentionally()
    }
}

private fun isReplyablePendingNip46(req: PendingBunkerRequest): Boolean = req.responder == null && req.signerPrivKey.isNotEmpty() && req.relays.isNotEmpty()

private suspend fun BunkerEngine.unsubscribeAll() = filterMutex.withLock {
    subIds.keys.toList().forEach { subKey ->
        subIds.remove(subKey)?.let { subId -> client.unsubscribe(subId) }
    }
    subscribedRelaysState.value = emptySet()
}

internal suspend fun BunkerEngine.replyLockedWithConnectionKeyOnly(
    event: Event,
    relay: NormalizedRelayUrl,
    taggedPubKey: String,
) {
    val connection = LockedConnectionIndex.lookupCopy(taggedPubKey, event.pubKey)
    if (connection == null) {
        synchronized(seenEvents) { seenEvents.remove(event.id) }
        return
    }
    val replyKey = try {
        ConnectionReplyKey(connection.privKey)
    } finally {
        connection.wipe()
    }
    try {
        val decrypted = replyKey.decrypt(event.content, event.pubKey)
        val bunkerRequest = OptimizedJsonMapper.fromJsonTo<BunkerRequest>(decrypted)
        val encryptionType = if (EncryptedInfo.isNIP04(event.content)) EncryptionType.NIP04 else EncryptionType.NIP44
        val response = BunkerResponse(bunkerRequest.id, "", LOCKED_REPLY_ERROR)
        publishNip46Reply(response, event.pubKey, encryptionType, replyKey, BUNKER_REPLY_ATTEMPTS, replyRetryInitialDelay) { replyEvent ->
            publishToReplyTargets(replyEvent, setOf(relay), incomingRelay = relay)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AmberLogger.d("BunkerEngine", "Locked reply failed for event ${event.id}: ${e.message}")
    } finally {
        replyKey.wipe()
    }
}

internal suspend fun BunkerEngine.handleMissingAccount(
    event: Event,
    relay: NormalizedRelayUrl,
    taggedPubKey: String,
) {
    if (!PassphraseLock.isLocked()) return
    if (LockedConnectionIndex.hasMatch(taggedPubKey, event.pubKey)) {
        replyLockedWithConnectionKeyOnly(event, relay, taggedPubKey)
    } else {
        deferUntilUnlock(event)
    }
}

internal suspend fun BunkerEngine.replyLockedToPendingNip46(dropped: List<PendingBunkerRequest>) {
    dropped.forEach { req ->
        if (!isReplyablePendingNip46(req)) return@forEach
        val privBytes = runCatching { req.signerPrivKey.hexToByteArray() }.getOrNull() ?: return@forEach
        val replyKey = try {
            ConnectionReplyKey(privBytes)
        } finally {
            privBytes.fill(0)
        }
        try {
            val response = BunkerResponse(req.request.id, "", LOCKED_REPLY_ERROR)
            val targetRelays = req.relays.toSet()
            publishNip46Reply(response, req.localKey, req.encryptionType, replyKey, BUNKER_REPLY_ATTEMPTS, replyRetryInitialDelay) { replyEvent ->
                publishToReplyTargets(replyEvent, targetRelays, incomingRelay = req.requestRelay)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AmberLogger.d("BunkerEngine", "Could not reply locked to pending request ${req.request.id}: ${e.message}")
        } finally {
            replyKey.wipe()
        }
    }
}
