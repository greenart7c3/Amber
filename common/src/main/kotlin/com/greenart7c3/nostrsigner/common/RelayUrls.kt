package com.greenart7c3.nostrsigner.common

import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer

val DEFAULT_APP_RELAY_URLS = listOf(
    "wss://bucket.coracle.social/",
    "wss://nrs.primal.net/",
    "wss://relay.nip46.com/",
)

@Suppress("NoComments")
fun normalizeAsciiRelayUrlOrNull(url: String): NormalizedRelayUrl? {
    // Quartz's RelayUrlNormalizer (its URL detector's DomainNameReader) never returns for some
    // hosts with non-ASCII letters, e.g. "ws://rñ:". Relay URLs reach it from links, QR codes,
    // backups and the network, so a non-ASCII URL is refused here; IDN relays work in punycode.
    if (!isAsciiOnly(url)) return null
    return RelayUrlNormalizer.normalizeOrNull(url)
}

fun isAsciiOnly(text: String): Boolean = text.all { it.code < 0x80 }

fun hasNonAsciiRelayParam(uri: String): Boolean = uri.substringAfter("?", "").split("&").any { param ->
    param.substringBefore("=") == "relay" && param.substringAfter("=", "").let { !isAsciiOnly(it) || !isAsciiOnly(decodeQueryParamValue(it)) }
}
