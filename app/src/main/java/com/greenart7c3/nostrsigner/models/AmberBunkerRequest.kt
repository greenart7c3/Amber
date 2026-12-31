package com.greenart7c3.nostrsigner.models

import androidx.compose.runtime.Immutable
import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.common.isNip46PendingExpired
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.utils.TimeUtils

@Immutable
data class AmberBunkerRequest(
    val request: BunkerRequest,
    val localKey: String,
    val relays: List<NormalizedRelayUrl>,
    val currentAccount: String,
    val nostrConnectSecret: String,
    val closeApplication: Boolean,
    val name: String,
    val signedEvent: Event?,
    val encryptedData: EncryptedDataKind?,
    val encryptionType: EncryptionType,
    val isNostrConnectUri: Boolean,
    val signerPrivKey: String = "",
    val clientMetadata: BunkerClientMetadata? = null,
    val expiresAt: Long? = null,
    val incomingRelay: NormalizedRelayUrl? = null,
) {
    val queueKey: String get() = "$currentAccount|$localKey|${request.id}"

    fun isExpired(now: Long = TimeUtils.now()): Boolean = isNip46PendingExpired(expiresAt, now)
}
