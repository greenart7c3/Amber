package com.greenart7c3.nostrsigner.cli

import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.nip46RemoteSigner.NostrConnectURI
import java.security.SecureRandom

private val random = SecureRandom()

fun randomSecret(): String = ByteArray(16).apply { random.nextBytes(this) }.joinToString("") { "%02x".format(it) }

fun buildNostrConnectUri(
    clientPubKey: String,
    relays: List<String>,
    secret: String,
    name: String,
    perms: String,
): String = NostrConnectURI.buildNostrConnect(
    clientPubKey = clientPubKey,
    relays = relays.map { RelayUrlNormalizer.normalize(it) },
    secret = secret,
    perms = perms.ifBlank { null },
    name = name.ifBlank { null },
)
