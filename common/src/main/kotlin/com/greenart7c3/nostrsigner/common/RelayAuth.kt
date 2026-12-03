package com.greenart7c3.nostrsigner.common

import java.net.URI

const val RELAY_AUTH_KIND = 22242

fun relayHostAndPort(input: String?): String {
    if (input.isNullOrBlank()) return ""
    val trimmed = input.trim().trimEnd('/')
    return try {
        val withScheme = if (trimmed.contains("://")) trimmed else "wss://$trimmed"
        val uri = URI(withScheme)
        val host = uri.host
        when {
            host.isNullOrBlank() -> trimmed
            uri.port != -1 -> "$host:${uri.port}"
            else -> host
        }
    } catch (_: Exception) {
        trimmed
    }
}

fun relayAuthHost(tags: Array<Array<String>>): String = relayHostAndPort(tags.firstOrNull { it.size > 1 && it[0] == "relay" }?.get(1))

fun isAllRelaysGrant(relay: String?): Boolean = relay == "*" || relay.isNullOrEmpty()

fun isBlockedByAuthWhitelist(kind: Int?, relayHost: String, whitelist: List<String>): Boolean = kind == RELAY_AUTH_KIND && whitelist.isNotEmpty() && relayHost !in whitelist

fun canRememberRelayAuth(allRelays: Boolean, relayHost: String): Boolean = allRelays || relayHost.isNotBlank()
