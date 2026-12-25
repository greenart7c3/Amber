package com.greenart7c3.nostrsigner.common

const val NIP46_FRESHNESS_WINDOW = 5 * 60L
const val NIP46_PENDING_TTL_SECONDS = 10 * 60L

fun nip46PendingExpiresAt(now: Long, eventExpiration: Long? = null): Long = minOf(now + NIP46_PENDING_TTL_SECONDS, eventExpiration ?: Long.MAX_VALUE)

fun isNip46PendingExpired(expiresAt: Long?, now: Long): Boolean = expiresAt != null && expiresAt <= now

fun nip46StaleReason(eventId: String, createdAt: Long, expiration: Long?, now: Long): String? = when {
    createdAt < now - NIP46_FRESHNESS_WINDOW -> "Event $eventId is too old: ${now - createdAt}s ago"
    createdAt > now + NIP46_FRESHNESS_WINDOW -> "Event $eventId is in the future: ${createdAt - now}s ahead"
    expiration != null && expiration < now -> "Event $eventId has expired"
    else -> null
}

fun switchRelaysResult(relayUrls: List<String>): String? = if (relayUrls.isEmpty()) null else relayUrls.joinToString(",", "[", "]") { "\"$it\"" }
