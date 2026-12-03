package com.greenart7c3.nostrsigner.service

import androidx.collection.LruCache

object ApplicationNameCache {
    private const val MAX_ENTRIES = 256

    private val cache = LruCache<String, String>(MAX_ENTRIES)

    operator fun get(key: String): String? = synchronized(cache) { cache[key] }

    operator fun set(key: String, value: String) {
        synchronized(cache) { cache.put(key, value) }
    }

    fun clearForAccount(npub: String) {
        synchronized(cache) {
            val toRemove = cache.snapshot().keys.filter { it.startsWith("$npub-") }
            toRemove.forEach { cache.remove(it) }
        }
    }
}
