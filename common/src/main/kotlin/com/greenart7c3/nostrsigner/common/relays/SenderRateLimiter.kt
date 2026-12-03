package com.greenart7c3.nostrsigner.common.relays

class SenderRateLimiter(
    private val capacity: Int = DEFAULT_CAPACITY,
    private val windowSeconds: Long = DEFAULT_WINDOW_SECONDS,
    maxSenders: Int = DEFAULT_MAX_SENDERS,
    private val aggregateCapacity: Int = DEFAULT_AGGREGATE_CAPACITY,
) {
    private class Bucket(var tokens: Double, var updatedAtMs: Long)

    private val buckets = object : LinkedHashMap<String, Bucket>(64, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bucket>?): Boolean = size > maxSenders
    }
    private var aggregate: Bucket? = null

    @Synchronized
    fun allow(key: String, nowMs: Long): Boolean {
        val bucket = buckets.getOrPut(key) { Bucket(capacity.toDouble(), nowMs) }
        if (!take(bucket, capacity, nowMs)) return false
        val shared = aggregate ?: Bucket(aggregateCapacity.toDouble(), nowMs).also { aggregate = it }
        return take(shared, aggregateCapacity, nowMs)
    }

    private fun take(bucket: Bucket, bucketCapacity: Int, nowMs: Long): Boolean {
        val refillPerMs = bucketCapacity.toDouble() / (windowSeconds * 1000.0)
        val tokens = (bucket.tokens + (nowMs - bucket.updatedAtMs) * refillPerMs).coerceIn(0.0, bucketCapacity.toDouble())
        bucket.updatedAtMs = nowMs
        return if (tokens >= 1.0) {
            bucket.tokens = tokens - 1.0
            true
        } else {
            bucket.tokens = tokens
            false
        }
    }

    val trackedSenders: Int
        @Synchronized get() = buckets.size

    @Synchronized
    fun resetForTest() {
        buckets.clear()
        aggregate = null
    }

    companion object {
        const val DEFAULT_CAPACITY = 10
        const val DEFAULT_WINDOW_SECONDS = 60L
        const val DEFAULT_MAX_SENDERS = 4096
        const val DEFAULT_AGGREGATE_CAPACITY = 60
    }
}
