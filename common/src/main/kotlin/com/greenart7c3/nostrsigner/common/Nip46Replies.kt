package com.greenart7c3.nostrsigner.common

import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.OptimizedJsonMapper
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import com.vitorpamplona.quartz.nip46RemoteSigner.NostrConnectEvent
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

data class Nip46ReplyTargets(
    val confirmRelays: Set<NormalizedRelayUrl>,
    val bestEffortRelays: Set<NormalizedRelayUrl>,
)

fun selectNip46ReplyTargets(
    relays: Set<NormalizedRelayUrl>,
    isDead: (NormalizedRelayUrl) -> Boolean,
    isLocal: (NormalizedRelayUrl) -> Boolean,
    incomingRelay: NormalizedRelayUrl? = null,
): Nip46ReplyTargets {
    val (allLocal, allRemote) = relays.partition(isLocal)
    val liveLocal = allLocal.filterNot(isDead).ifEmpty { allLocal }.toSet()
    val liveRemote = allRemote.filterNot(isDead).ifEmpty { allRemote }.toSet()
    return when {
        liveLocal.isEmpty() -> Nip46ReplyTargets(confirmRelays = liveRemote, bestEffortRelays = emptySet())
        liveRemote.isEmpty() -> Nip46ReplyTargets(confirmRelays = liveLocal, bestEffortRelays = emptySet())
        incomingRelay != null && isLocal(incomingRelay) -> Nip46ReplyTargets(confirmRelays = liveLocal, bestEffortRelays = liveRemote)
        else -> Nip46ReplyTargets(confirmRelays = liveRemote, bestEffortRelays = liveLocal)
    }
}

interface Nip46ReplyKey {
    suspend fun nip04Encrypt(plainText: String, toPubKey: String): String

    suspend fun nip44Encrypt(plainText: String, toPubKey: String): String

    fun sign(createdAt: Long, kind: Int, tags: Array<Array<String>>, content: String): Event
}

class ConnectionReplyKey(privKeyBytes: ByteArray) : Nip46ReplyKey {
    private val signer = NostrSignerInternal(KeyPair(privKey = privKeyBytes.copyOf()))

    constructor(privKeyHex: String) : this(privKeyHex.hexToByteArray())

    suspend fun decrypt(cipherText: String, fromPubKey: String): String = signer.decrypt(cipherText, fromPubKey)

    override suspend fun nip04Encrypt(plainText: String, toPubKey: String): String = signer.nip04Encrypt(plainText, toPubKey)

    override suspend fun nip44Encrypt(plainText: String, toPubKey: String): String = signer.nip44Encrypt(plainText, toPubKey)

    override fun sign(createdAt: Long, kind: Int, tags: Array<Array<String>>, content: String): Event = signer.signerSync.sign(createdAt, kind, tags, content)

    fun wipe() {
        signer.keyPair.privKey?.fill(0)
    }
}

suspend fun nip46ReplyEvent(
    response: BunkerResponse,
    clientPubKey: String,
    encryptionType: EncryptionType,
    key: Nip46ReplyKey,
): Event {
    val plainText = OptimizedJsonMapper.toJson(response)
    val content = if (encryptionType == EncryptionType.NIP44) key.nip44Encrypt(plainText, clientPubKey) else key.nip04Encrypt(plainText, clientPubKey)
    return key.sign(TimeUtils.now(), NostrConnectEvent.KIND, arrayOf(arrayOf("p", clientPubKey)), content)
}

suspend fun publishNip46Reply(
    response: BunkerResponse,
    clientPubKey: String,
    encryptionType: EncryptionType,
    key: Nip46ReplyKey,
    attempts: Int,
    initialDelay: Duration = 200.milliseconds,
    publish: suspend (Event) -> Boolean,
): Boolean = retryWithBackoff(maxRetries = attempts, initialDelay = initialDelay) {
    publish(nip46ReplyEvent(response, clientPubKey, encryptionType, key))
}

fun nip46ReplyLog(response: BunkerResponse): String = "id=${response.id} ${response.error?.let { "error=$it" } ?: "ok"}"
