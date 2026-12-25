package com.greenart7c3.nostrsigner.database

import com.vitorpamplona.quartz.utils.TimeUtils

class CachingPermissionLookupDao(
    private val delegate: PermissionLookupDao,
    private val cache: ApplicationDaoCache,
) : PermissionLookupDao {
    private fun isExpired(pkKey: String): Boolean {
        val deleteAfter = getDeleteAfter(pkKey) ?: return false
        return deleteAfter in 1..TimeUtils.now()
    }

    override fun getSignPolicy(key: String): Int? {
        if (isExpired(key)) return null
        return cache.signPolicy(key) { delegate.getSignPolicy(key) }
    }

    override fun getSigningCertHash(key: String): String? {
        if (isExpired(key)) return null
        return cache.signingCertHash(key) { delegate.getSigningCertHash(key) }
    }

    override fun getPermission(key: String, type: String, kind: Int?): ApplicationPermissionsEntity? {
        if (isExpired(key)) return null
        return cache.permission(ApplicationDaoCache.Method.PERM_KIND, key, type, kind = kind) {
            delegate.getPermission(key, type, kind)
        }
    }

    override fun getPermission(key: String, type: String): ApplicationPermissionsEntity? {
        if (isExpired(key)) return null
        return cache.permission(ApplicationDaoCache.Method.PERM, key, type) {
            delegate.getPermission(key, type)
        }
    }

    override fun getPermissionAllKinds(key: String, type: String): ApplicationPermissionsEntity? {
        if (isExpired(key)) return null
        return cache.permission(ApplicationDaoCache.Method.PERM_ALL_KINDS, key, type) {
            delegate.getPermissionAllKinds(key, type)
        }
    }

    override fun getPermissionForRelay(key: String, type: String, kind: Int, relay: String): ApplicationPermissionsEntity? {
        if (isExpired(key)) return null
        return cache.permission(ApplicationDaoCache.Method.PERM_RELAY, key, type, kind = kind, relay = relay) {
            delegate.getPermissionForRelay(key, type, kind, relay)
        }
    }

    override fun getWildcardRelayPermission(key: String, type: String, kind: Int): ApplicationPermissionsEntity? {
        if (isExpired(key)) return null
        return cache.permission(ApplicationDaoCache.Method.PERM_WILDCARD, key, type, kind = kind) {
            delegate.getWildcardRelayPermission(key, type, kind)
        }
    }

    override fun getDeleteAfter(key: String): Long? = cache.deleteAfter(key) { delegate.getDeleteAfter(key) }

    override suspend fun getAllByKey(key: String): List<ApplicationPermissionsEntity> = delegate.getAllByKey(key)

    override fun getAllRejectedPermissions(): List<ApplicationPermissionsEntity> = delegate.getAllRejectedPermissions()

    override fun getAllAcceptedPermissions(): List<ApplicationPermissionsEntity> = delegate.getAllAcceptedPermissions()
}
