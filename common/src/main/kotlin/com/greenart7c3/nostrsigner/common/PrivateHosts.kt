package com.greenart7c3.nostrsigner.common

import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl

object PrivateHosts {
    private val localSuffixes = listOf(".localhost", ".local")
    private val authorityDelimiters = charArrayOf('/', '?', '#')

    fun httpFormForHostLookup(url: String): String {
        val trimmed = url.trim()
        return when {
            trimmed.startsWith("wss://", ignoreCase = true) -> "https://" + trimmed.substring(6)
            trimmed.startsWith("ws://", ignoreCase = true) -> "http://" + trimmed.substring(5)
            trimmed.contains("://") -> trimmed
            else -> "http://${bracketUnbracketedIpv6Authority(trimmed)}"
        }
    }

    fun normalizeHost(host: String?): String? = host?.lowercase()?.trimEnd('.')?.ifBlank { null }

    fun isLocalOrPrivateHost(host: String): Boolean {
        val normalized = normalizeHost(host) ?: return false
        if (normalized == "localhost" || localSuffixes.any { hasDomainSuffix(normalized, it) }) return true
        val ipv4 = parseIpv4Bytes(normalized)
        if (ipv4 != null) return isPrivateIpv4(ipv4)
        val ipv6 = parseIpv6Bytes(normalized)
        return ipv6 != null && isPrivateIpv6(ipv6)
    }

    fun isLanHost(host: String): Boolean {
        val normalized = normalizeHost(host) ?: return false
        if (hasDomainSuffix(normalized, ".local")) return true
        val ipv4 = parseIpv4Bytes(normalized)
        if (ipv4 != null) return isLanIpv4(ipv4)
        val ipv6 = parseIpv6Bytes(normalized)
        return ipv6 != null && isLanIpv6(ipv6)
    }

    fun isLanIpBytes(bytes: ByteArray): Boolean = when (bytes.size) {
        4 -> isLanIpv4(bytes)
        16 -> isLanIpv6(bytes)
        else -> false
    }

    fun isOnionHost(host: String): Boolean {
        val normalized = normalizeHost(host) ?: return false
        return hasDomainSuffix(normalized, ".onion")
    }

    private fun hasDomainSuffix(host: String, suffix: String): Boolean {
        if (host.length <= suffix.length || !host.endsWith(suffix)) return false
        return !host.startsWith('.') && !host.contains("..")
    }

    fun isInsecureRelayUrl(url: String, host: String?): Boolean = url.trim().startsWith("ws://", ignoreCase = true) && !isOnionOrLocal(host)

    fun isUnbracketedIpv6(text: String): Boolean = !text.startsWith("[") && parseIpv6Bytes(text) != null

    fun normalizeUserRelayUrl(
        url: String,
        hostOf: (String) -> String?,
    ): NormalizedRelayUrl? {
        val trimmed = url.trim()
        if (trimmed.isBlank() || trimmed == "/") return null
        val candidate = when {
            trimmed.startsWith("wss://", ignoreCase = true) -> "wss://" + trimmed.substring(6)
            trimmed.startsWith("ws://", ignoreCase = true) -> "ws://" + trimmed.substring(5)
            trimmed.contains("://") -> return null
            else -> {
                val target = bracketUnbracketedIpv6Authority(trimmed)
                val scheme = if (isOnionOrLocal(hostOf(trimmed))) "ws://" else "wss://"
                "$scheme$target"
            }
        }
        return normalizeAsciiRelayUrlOrNull(candidate)
    }

    private fun isOnionOrLocal(host: String?): Boolean = host != null && (isOnionHost(host) || isLocalOrPrivateHost(host))

    private fun bracketUnbracketedIpv6Authority(trimmed: String): String {
        val delimiter = trimmed.indexOfAny(authorityDelimiters)
        val authority = if (delimiter == -1) trimmed else trimmed.substring(0, delimiter)
        val rest = if (delimiter == -1) "" else trimmed.substring(delimiter)
        return if (isUnbracketedIpv6(authority)) "[$authority]$rest" else trimmed
    }

    internal fun parseIpv4Bytes(host: String): ByteArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        for (i in 0 until 4) {
            val octet = parseDecimalOctet(parts[i]) ?: return null
            bytes[i] = octet.toByte()
        }
        return bytes
    }

    private fun parseDecimalOctet(part: String): Int? {
        if (part.length !in 1..3) return null
        if (part.length > 1 && part[0] == '0') return null
        if (!part.all { it in '0'..'9' }) return null
        val value = part.toInt()
        return value.takeIf { it in 0..255 }
    }

    private fun isPrivateIpv4(bytes: ByteArray): Boolean = isLoopbackOrAnyIpv4(bytes) || isLanIpv4(bytes)

    private fun isLanIpv4(bytes: ByteArray): Boolean {
        val a = bytes[0].toInt() and 0xFF
        val b = bytes[1].toInt() and 0xFF
        return isRfc1918Ipv4(a, b) || isCarrierGradeNatIpv4(a, b) || isLinkLocalIpv4(a, b)
    }

    private fun isLoopbackOrAnyIpv4(bytes: ByteArray): Boolean {
        val first = bytes[0].toInt() and 0xFF
        return first == 127 || bytes.all { it == 0.toByte() }
    }

    private fun isRfc1918Ipv4(a: Int, b: Int): Boolean = when (a) {
        10 -> true
        172 -> b in 16..31
        192 -> b == 168
        else -> false
    }

    private fun isCarrierGradeNatIpv4(a: Int, b: Int): Boolean = a == 100 && (b and 0xC0) == 64

    private fun isLinkLocalIpv4(a: Int, b: Int): Boolean = a == 169 && b == 254

    internal fun parseIpv6Bytes(host: String): ByteArray? {
        if (!host.contains(':')) return null
        val halves = host.split("::")
        val groups = when (halves.size) {
            1 -> parseIpv6Groups(halves[0], allowIpv4Tail = true)?.takeIf { it.size == 8 }
            2 -> expandCompressedIpv6(halves[0], halves[1])
            else -> null
        } ?: return null
        return groupsToBytes(groups)
    }

    private fun expandCompressedIpv6(leftText: String, rightText: String): List<Int>? {
        val left = parseIpv6Groups(leftText, allowIpv4Tail = false) ?: return null
        val right = parseIpv6Groups(rightText, allowIpv4Tail = true) ?: return null
        val missing = 8 - left.size - right.size
        if (missing < 1) return null
        return left + List(missing) { 0 } + right
    }

    private fun parseIpv6Groups(segment: String, allowIpv4Tail: Boolean): List<Int>? {
        if (segment.isEmpty()) return emptyList()
        val tokens = segment.split(':')
        val result = mutableListOf<Int>()
        for (index in tokens.indices) {
            val token = tokens[index]
            if (allowIpv4Tail && index == tokens.lastIndex && token.contains('.')) {
                val tail = ipv4TailHextets(token) ?: return null
                result += tail
            } else {
                result += parseHextet(token) ?: return null
            }
        }
        return result
    }

    private fun ipv4TailHextets(token: String): List<Int>? {
        val ipv4 = parseIpv4Bytes(token) ?: return null
        val high = ((ipv4[0].toInt() and 0xFF) shl 8) or (ipv4[1].toInt() and 0xFF)
        val low = ((ipv4[2].toInt() and 0xFF) shl 8) or (ipv4[3].toInt() and 0xFF)
        return listOf(high, low)
    }

    private fun parseHextet(token: String): Int? {
        if (token.length !in 1..4) return null
        if (!token.all { it.isHexDigit() }) return null
        return token.toInt(16)
    }

    private fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    private fun groupsToBytes(groups: List<Int>): ByteArray = ByteArray(16) { index ->
        val group = groups[index / 2]
        (if (index % 2 == 0) group shr 8 else group).toByte()
    }

    private fun isPrivateIpv6(bytes: ByteArray): Boolean = when {
        isLoopbackOrAnyIpv6(bytes) -> true
        isUniqueLocalIpv6(bytes) -> true
        isLinkOrSiteLocalIpv6(bytes) -> true
        else -> isIpv4MappedIpv6(bytes, ::isPrivateIpv4)
    }

    private fun isLanIpv6(bytes: ByteArray): Boolean = when {
        isUniqueLocalIpv6(bytes) -> true
        isLinkOrSiteLocalIpv6(bytes) -> true
        else -> isIpv4MappedIpv6(bytes, ::isLanIpv4)
    }

    private fun isLoopbackOrAnyIpv6(bytes: ByteArray): Boolean {
        val last = bytes[15].toInt() and 0xFF
        return (0..14).all { bytes[it] == 0.toByte() } && last <= 1
    }

    private fun isUniqueLocalIpv6(bytes: ByteArray): Boolean = (bytes[0].toInt() and 0xFE) == 0xFC

    private fun isLinkOrSiteLocalIpv6(bytes: ByteArray): Boolean {
        if ((bytes[0].toInt() and 0xFF) != 0xFE) return false
        val masked = bytes[1].toInt() and 0xC0
        return masked == 0x80 || masked == 0xC0
    }

    private fun isIpv4MappedIpv6(
        bytes: ByteArray,
        matchesIpv4: (ByteArray) -> Boolean,
    ): Boolean {
        val isMappedPrefix = (0..9).all { bytes[it] == 0.toByte() } &&
            bytes[10] == 0xFF.toByte() &&
            bytes[11] == 0xFF.toByte()
        return isMappedPrefix && matchesIpv4(bytes.copyOfRange(12, 16))
    }
}
