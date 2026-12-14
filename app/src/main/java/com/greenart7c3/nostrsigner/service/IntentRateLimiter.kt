package com.greenart7c3.nostrsigner.service

import android.content.Intent
import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.asJsonObjectOrNull
import com.greenart7c3.nostrsigner.common.decodeQueryParamValue
import com.greenart7c3.nostrsigner.common.nip55.isNip55UrlEncoded
import com.greenart7c3.nostrsigner.common.nip55.splitNip55Uri
import com.greenart7c3.nostrsigner.common.textOf
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap

class IntentRateLimiter(
    private val config: () -> Config,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    companion object {
        const val UNKNOWN_PACKAGE = "<unknown>"
        private const val UNKNOWN_PACKAGE_LIMIT = 3
        private const val CLEANUP_WHEN_SIZE_EXCEEDS = 64
        private const val CLEANUP_STALE_MS = 5L * 60L * 1000L
    }

    data class BucketKey(
        val pkg: String,
        val type: String,
        val kind: Int? = null,
    )

    data class Config(
        val enabled: Boolean = true,
        val maxPerWindow: Int = 5,
        val windowSeconds: Int = 30,
    )

    private val buckets = ConcurrentHashMap<BucketKey, ArrayDeque<Long>>()
    private val lastToastAt = ConcurrentHashMap<BucketKey, Long>()

    fun checkAndRecord(key: BucketKey): Boolean {
        val cfg = config()
        if (!cfg.enabled) return true

        val now = clock()
        val windowMs = cfg.windowSeconds.toLong() * 1000L
        val limit = if (key.pkg == UNKNOWN_PACKAGE) UNKNOWN_PACKAGE_LIMIT else cfg.maxPerWindow

        val deque = buckets.getOrPut(key) { ArrayDeque() }
        val allowed = synchronized(deque) {
            while (deque.isNotEmpty() && deque.first() <= now - windowMs) {
                deque.removeFirst()
            }
            if (deque.size >= limit) {
                false
            } else {
                deque.addLast(now)
                true
            }
        }
        maybeCleanup(now)
        return allowed
    }

    fun shouldShowToast(key: BucketKey): Boolean {
        val cfg = config()
        val windowMs = cfg.windowSeconds.toLong() * 1000L
        val now = clock()
        val prev = lastToastAt[key]
        return if (prev == null || now - prev >= windowMs) {
            lastToastAt[key] = now
            true
        } else {
            false
        }
    }

    private fun maybeCleanup(now: Long) {
        if (buckets.size <= CLEANUP_WHEN_SIZE_EXCEEDS) return
        val iterator = buckets.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val newest = synchronized(entry.value) { entry.value.lastOrNull() ?: 0L }
            if (now - newest > CLEANUP_STALE_MS) {
                iterator.remove()
                lastToastAt.remove(entry.key)
            }
        }
    }
}

object IntentRateLimitInspector {
    internal const val MAX_INSPECT_CHARS = 64 * 1024

    fun inspect(intent: Intent, callingPackage: String?): IntentRateLimiter.BucketKey? {
        if (!intent.hasValidExtras("type")) return null
        val pkg = callingPackage?.takeIf { it.isNotBlank() } ?: IntentRateLimiter.UNKNOWN_PACKAGE

        val typeExtra = intent.safeBundleString("type")?.takeIf { it.isNotBlank() }
        val typeStr = typeExtra ?: extractTypeFromUrl(intent)
        val type = NostrSignerRequestParser.parseSignerType(typeStr).takeIf { it != SignerType.INVALID } ?: return null

        val hasStagedPayload = !intent.safeBundleString(EphemeralPayloadStore.EXTRA_PAYLOAD_URI).isNullOrBlank()
        val kind = if (type == SignerType.SIGN_EVENT && !hasStagedPayload) {
            extractEventKind(intent, fromUri = typeExtra == null)
        } else {
            null
        }
        return IntentRateLimiter.BucketKey(pkg, type.name, kind)
    }

    private fun extractTypeFromUrl(intent: Intent): String? {
        val raw = intent.data?.toString() ?: return null
        val query = splitNip55Uri(raw).rawQuery
        if (query.isEmpty()) return null
        for (pair in query.split('&')) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            if (pair.substring(0, idx) == "type") {
                val value = decodeQueryParamValue(pair.substring(idx + 1))
                if (value.isNotBlank()) return value
            }
        }
        return null
    }

    private fun extractEventKind(intent: Intent, fromUri: Boolean): Int? {
        val raw = intent.data?.toString() ?: return null
        if (raw.length > MAX_INSPECT_CHARS) return null
        val json = if (fromUri) {
            decodeFragmentSafely(splitNip55Uri(raw).rawPayload)
        } else {
            val stripped = raw.removePrefix("nostrsigner:")
            if (isNip55UrlEncoded(stripped)) decodeFragmentSafely(stripped) else stripped
        }
        if (json.isBlank() || !json.trimStart().startsWith('{')) return null
        return try {
            AmberJson.parse(json).asJsonObjectOrNull()?.get("kind").textOf()?.toIntOrNull()
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeFragmentSafely(fragment: String): String = try {
        URLDecoder.decode(fragment.replace("+", "%2b"), "utf-8")
    } catch (_: Throwable) {
        fragment
    }
}
