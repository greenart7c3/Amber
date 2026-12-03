package com.greenart7c3.nostrsigner.service

import java.net.URI

object TrustScoreUrlPolicy {
    private val PRIVATE_HOME_NETWORK_AND_ANONYMITY_SUFFIXES = listOf(".onion", ".i2p", ".loki", ".local", ".localhost", ".internal", ".lan", ".home.arpa", ".home")

    private fun isDottedDomainNameNotIpLiteral(host: String): Boolean {
        val isIpAddress = host.contains(':') || host.all { it.isDigit() || it == '.' }
        return host.contains('.') && !isIpAddress
    }

    fun publicRelayUrl(value: String): String? = runCatching {
        val uri = URI(value)
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "ws" && scheme != "wss") return null
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return null
        if (uri.userInfo != null || uri.query != null || uri.fragment != null) return null
        if (!isDottedDomainNameNotIpLiteral(host)) return null
        if (PRIVATE_HOME_NETWORK_AND_ANONYMITY_SUFFIXES.any { host.endsWith(it) }) return null
        val port = when (scheme) {
            "wss" if uri.port == 443 -> -1
            "ws" if uri.port == 80 -> -1
            else -> uri.port
        }
        URI(scheme, null, host, port, null, null, null).toASCIIString()
    }.getOrNull()
}
