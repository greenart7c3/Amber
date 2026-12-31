package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.BUNKER_REPLY_ATTEMPTS
import com.greenart7c3.nostrsigner.common.ConnectionReplyKey
import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.common.Nip46ReplyKey
import com.greenart7c3.nostrsigner.common.nip46ReplyLog
import com.greenart7c3.nostrsigner.common.publishNip46Reply
import com.greenart7c3.nostrsigner.common.relays.RelayHealthTracker
import com.greenart7c3.nostrsigner.common.selectNip46ReplyTargets
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse

internal suspend fun BunkerEngine.publishToReplyTargets(
    event: Event,
    relaySet: Set<NormalizedRelayUrl>,
    incomingRelay: NormalizedRelayUrl? = null,
): Boolean {
    val targets = selectNip46ReplyTargets(
        relays = relaySet,
        isDead = RelayHealthTracker::isDead,
        isLocal = LocalRelays::isLocal,
        incomingRelay = incomingRelay,
    )
    if (targets.bestEffortRelays.isNotEmpty()) {
        publishBestEffortEvent(event, targets.bestEffortRelays)
    }
    if (targets.confirmRelays.isEmpty()) return false
    return publishReplyEvent(event, targets.confirmRelays)
}

internal suspend fun BunkerEngine.sendResponse(
    account: DesktopAccount,
    signerPrivKey: String,
    localKey: String,
    encryptionType: EncryptionType,
    bunkerResponse: BunkerResponse,
    relays: List<NormalizedRelayUrl>,
    attempts: Int = BUNKER_REPLY_ATTEMPTS,
    incomingRelay: NormalizedRelayUrl? = null,
): Boolean {
    val store = AmberDesktop.store(account.npub)
    if (relays.isEmpty()) {
        store.addLog(localKey, "bunker response", "No relays to send the response to")
        return false
    }

    val key = if (signerPrivKey.isNotEmpty()) ConnectionReplyKey(signerPrivKey) else account.legacyAccountReplyKey()
    val relaySet = relays.toSet()
    val success = publishNip46Reply(bunkerResponse, localKey, encryptionType, key, attempts, replyRetryInitialDelay) { event ->
        publishToReplyTargets(event, relaySet, incomingRelay)
    }

    val logLine = "${nip46ReplyLog(bunkerResponse)} sent=$success"
    relays.forEach { store.addLog(it.url, "bunker response", logLine) }
    return success
}

private fun DesktopAccount.legacyAccountReplyKey(): Nip46ReplyKey = object : Nip46ReplyKey {
    override suspend fun nip04Encrypt(plainText: String, toPubKey: String): String = this@legacyAccountReplyKey.nip04Encrypt(plainText, toPubKey)

    override suspend fun nip44Encrypt(plainText: String, toPubKey: String): String = this@legacyAccountReplyKey.nip44Encrypt(plainText, toPubKey)

    override fun sign(createdAt: Long, kind: Int, tags: Array<Array<String>>, content: String): Event = signSync(createdAt, kind, tags, content)
}
