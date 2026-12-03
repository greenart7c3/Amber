package com.greenart7c3.nostrsigner.service

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object PrivateAddress {
    private val ipv4Literal = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    fun isPrivate(url: String): Boolean {
        val host = hostOf(url) ?: return false
        if (host == "localhost") return true
        if (!ipv4Literal.matches(host)) return false
        val octets = host.split('.').map { it.toInt() }
        if (octets.any { it > 255 }) return false
        val (a, b) = octets
        return a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
    }

    private fun hostOf(url: String): String? {
        val trimmed = url.trim()
        val httpForm = when {
            trimmed.startsWith("wss://", ignoreCase = true) -> "https://" + trimmed.substring(6)
            trimmed.startsWith("ws://", ignoreCase = true) -> "http://" + trimmed.substring(5)
            trimmed.contains("://") -> trimmed
            else -> "http://$trimmed"
        }
        return httpForm.toHttpUrlOrNull()?.host?.lowercase()
    }
}
