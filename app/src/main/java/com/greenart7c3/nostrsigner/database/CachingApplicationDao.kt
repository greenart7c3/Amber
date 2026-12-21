package com.greenart7c3.nostrsigner.database

import androidx.collection.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class ByKeyLoadResult(
    val value: ApplicationWithPermissions?,
    val cacheable: Boolean,
)

internal class ApplicationByKeyCache {
    private data class ByKeyEntry(
        val value: ApplicationWithPermissions?,
    )

    private data class InFlightByKey(
        val key: String,
        val generation: Long,
    )

    private val byKeyCache = LruCache<String, ByKeyEntry>(BY_KEY_MAX_ENTRIES)
    private var byKeyGeneration = 0L
    private val inFlightByKey = HashMap<InFlightByKey, CompletableDeferred<ByKeyLoadResult>>()

    internal suspend fun get(
        key: String,
        load: suspend () -> ByKeyLoadResult,
    ): ApplicationWithPermissions? {
        while (true) {
            var readGeneration = 0L
            var inFlightKey: InFlightByKey? = null
            var created: CompletableDeferred<ByKeyLoadResult>? = null
            val existing: CompletableDeferred<ByKeyLoadResult>? = synchronized(byKeyCache) {
                byKeyCache[key]?.let { return it.value?.deepCopy() }
                readGeneration = byKeyGeneration
                val candidateKey = InFlightByKey(key, readGeneration)
                val current = inFlightByKey[candidateKey]
                if (current != null) {
                    current
                } else {
                    val deferred = CompletableDeferred<ByKeyLoadResult>()
                    inFlightByKey[candidateKey] = deferred
                    inFlightKey = candidateKey
                    created = deferred
                    null
                }
            }
            if (existing == null) {
                return runLoad(key, readGeneration, inFlightKey!!, created!!, load)
            }
            try {
                return existing.await().value?.deepCopy()
            } catch (_: CancellationException) {
                currentCoroutineContext().ensureActive()
            }
        }
    }

    private suspend fun runLoad(
        key: String,
        readGeneration: Long,
        inFlightKey: InFlightByKey,
        deferred: CompletableDeferred<ByKeyLoadResult>,
        load: suspend () -> ByKeyLoadResult,
    ): ApplicationWithPermissions? = try {
        val result = load()
        synchronized(byKeyCache) {
            if (result.cacheable && readGeneration == byKeyGeneration) {
                byKeyCache.put(key, ByKeyEntry(result.value?.deepCopy()))
            }
            if (inFlightByKey[inFlightKey] === deferred) {
                inFlightByKey.remove(inFlightKey)
            }
        }
        deferred.complete(result)
        result.value?.deepCopy()
    } catch (t: Throwable) {
        removeInFlight(inFlightKey, deferred)
        deferred.completeExceptionally(t)
        throw t
    } finally {
        removeInFlight(inFlightKey, deferred)
    }

    private fun removeInFlight(
        inFlightKey: InFlightByKey,
        deferred: CompletableDeferred<ByKeyLoadResult>,
    ) {
        synchronized(byKeyCache) {
            if (inFlightByKey[inFlightKey] === deferred) {
                inFlightByKey.remove(inFlightKey)
            }
        }
    }

    internal fun getSync(
        key: String,
        load: () -> ByKeyLoadResult,
    ): ApplicationWithPermissions? {
        val readGeneration = synchronized(byKeyCache) {
            byKeyCache[key]?.let { return it.value?.deepCopy() }
            byKeyGeneration
        }
        val result = load()
        storeIfCurrent(key, readGeneration, result)
        return result.value?.deepCopy()
    }

    internal fun invalidate(pkKey: String) {
        synchronized(byKeyCache) {
            byKeyGeneration++
            byKeyCache.remove(pkKey)
        }
    }

    internal fun invalidateAll() {
        synchronized(byKeyCache) {
            byKeyGeneration++
            byKeyCache.evictAll()
        }
    }

    private fun storeIfCurrent(
        key: String,
        readGeneration: Long,
        result: ByKeyLoadResult,
    ) {
        if (!result.cacheable) return
        synchronized(byKeyCache) {
            if (readGeneration == byKeyGeneration) {
                byKeyCache.put(key, ByKeyEntry(result.value?.deepCopy()))
            }
        }
    }

    private fun ApplicationWithPermissions.deepCopy(): ApplicationWithPermissions = ApplicationWithPermissions(
        application = application.copy(relays = application.relays.toList()),
        permissions = permissions.mapTo(mutableListOf()) { it.copy() },
    )

    private companion object {
        const val BY_KEY_MAX_ENTRIES = 128
    }
}

class ApplicationDaoCache {
    private enum class Method { SIGN_POLICY, DELETE_AFTER, PERM, PERM_KIND, PERM_ALL_KINDS, PERM_RELAY, PERM_WILDCARD }

    private data class Key(
        val method: Method,
        val pkKey: String,
        val type: String?,
        val kind: Int?,
        val relay: String?,
    )

    private data class Value(
        val signPolicy: Int? = null,
        val permission: ApplicationPermissionsEntity? = null,
        val deleteAfter: Long? = null,
    )

    private val cache = LruCache<Key, Value>(MAX_ENTRIES)
    private var cacheGeneration = 0L

    private val getAllCache = LruCache<String, List<ApplicationEntity>>(GET_ALL_MAX_ENTRIES)
    private var getAllGeneration = 0L

    internal val byKey = ApplicationByKeyCache()

    internal fun signPolicy(key: String, load: () -> Int?): Int? = cached(Key(Method.SIGN_POLICY, key, null, null, null), Value::signPolicy, { Value(signPolicy = it) }, load)

    internal fun deleteAfter(key: String, load: () -> Long?): Long? = cached(Key(Method.DELETE_AFTER, key, null, null, null), Value::deleteAfter, { Value(deleteAfter = it) }, load)

    internal fun permission(key: String, type: String, kind: Int?, load: () -> ApplicationPermissionsEntity?): ApplicationPermissionsEntity? = cachedPermission(Key(Method.PERM_KIND, key, type, kind, null), load)

    internal fun permission(key: String, type: String, load: () -> ApplicationPermissionsEntity?): ApplicationPermissionsEntity? = cachedPermission(Key(Method.PERM, key, type, null, null), load)

    internal fun permissionAllKinds(key: String, type: String, load: () -> ApplicationPermissionsEntity?): ApplicationPermissionsEntity? = cachedPermission(Key(Method.PERM_ALL_KINDS, key, type, null, null), load)

    internal fun permissionForRelay(key: String, type: String, kind: Int, relay: String, load: () -> ApplicationPermissionsEntity?): ApplicationPermissionsEntity? = cachedPermission(Key(Method.PERM_RELAY, key, type, kind, relay), load)

    internal fun wildcardRelayPermission(key: String, type: String, kind: Int, load: () -> ApplicationPermissionsEntity?): ApplicationPermissionsEntity? = cachedPermission(Key(Method.PERM_WILDCARD, key, type, kind, null), load)

    private fun cachedPermission(key: Key, load: () -> ApplicationPermissionsEntity?): ApplicationPermissionsEntity? = cached(key, Value::permission, { Value(permission = it) }, load)

    private fun <T> cached(key: Key, extract: (Value) -> T, wrap: (T) -> Value, load: () -> T): T {
        val readGeneration = synchronized(cache) { cacheGeneration }
        synchronized(cache) { cache[key] }?.let { return extract(it) }
        val result = load()
        synchronized(cache) {
            if (readGeneration == cacheGeneration) cache.put(key, wrap(result))
        }
        return result
    }

    internal fun invalidateGetAll(pubKey: String?) {
        synchronized(getAllCache) {
            getAllGeneration++
            if (pubKey != null) getAllCache.remove(pubKey) else getAllCache.evictAll()
        }
    }

    internal fun invalidateApp(pkKey: String) {
        synchronized(cache) {
            cacheGeneration++
            val toRemove = cache.snapshot().keys.filter { it.pkKey == pkKey }
            toRemove.forEach { cache.remove(it) }
        }
        byKey.invalidate(pkKey)
    }

    internal fun invalidateAll() {
        synchronized(cache) {
            cacheGeneration++
            cache.evictAll()
        }
        byKey.invalidateAll()
    }

    internal suspend fun getAll(pubKey: String, load: suspend () -> List<ApplicationEntity>): List<ApplicationEntity> {
        val readGeneration = synchronized(getAllCache) {
            getAllCache[pubKey]?.let { return it.toList() }
            getAllGeneration
        }
        val result = load()
        synchronized(getAllCache) {
            if (readGeneration == getAllGeneration) getAllCache.put(pubKey, result)
        }
        return result.toList()
    }

    private companion object {
        const val MAX_ENTRIES = 512
        const val GET_ALL_MAX_ENTRIES = 8
    }
}

class CachingApplicationDao(
    private val delegate: ApplicationDao,
    private val cache: ApplicationDaoCache,
) : ApplicationDao {
    override suspend fun getAll(pubKey: String): List<ApplicationEntity> = cache.getAll(pubKey) { delegate.getAll(pubKey).filterNot { it.isExpired() } }

    override suspend fun getAppName(key: String): String? = delegate.getAppName(key)

    override suspend fun getByKey(key: String): ApplicationWithPermissions? = cache.byKey.get(key) {
        loadDecryptedByKey(delegate.getByKeyRaw(key))
    }

    override fun getByKeySync(key: String): ApplicationWithPermissions? = cache.byKey.getSync(key) {
        loadDecryptedByKey(delegate.getByKeySyncRaw(key))
    }

    private fun loadDecryptedByKey(raw: ApplicationWithPermissions?): ByKeyLoadResult {
        if (raw == null) return ByKeyLoadResult(value = null, cacheable = true)
        val decrypted = raw.decryptFromStorageTracked()
        return ByKeyLoadResult(value = decrypted.value, cacheable = decrypted.complete)
    }

    override suspend fun getByName(name: String): ApplicationWithPermissions? = delegate.getByName(name)

    override suspend fun getBySecret(secret: String): ApplicationWithPermissions? = delegate.getBySecret(secret)?.takeUnless { it.application.isExpired() }

    override suspend fun getAllRaw(pubKey: String): List<ApplicationEntity> = delegate.getAllRaw(pubKey)

    override suspend fun getByKeyRaw(key: String): ApplicationWithPermissions? = delegate.getByKeyRaw(key)

    override fun getByKeySyncRaw(key: String): ApplicationWithPermissions? = delegate.getByKeySyncRaw(key)

    override suspend fun getByNameRaw(name: String): ApplicationWithPermissions? = delegate.getByNameRaw(name)

    override suspend fun getAllApplicationsRaw(): List<ApplicationEntity> = delegate.getAllApplicationsRaw()
}
