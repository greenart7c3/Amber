package com.greenart7c3.nostrsigner.service

import android.content.Context
import androidx.collection.LruCache
import com.greenart7c3.nostrsigner.common.sanitizeAppName
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.database.ApplicationDaos
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.BoundedBackgroundWriter
import com.greenart7c3.nostrsigner.models.Account
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope

internal object NativeAppMetadataCapture {
    private val captured = LruCache<String, Boolean>(256)
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    fun clear() {
        captured.evictAll()
        inFlight.clear()
    }

    fun isCapturedOrInFlight(accountNpub: String, packageName: String): Boolean {
        val cacheKey = cacheKey(accountNpub, packageName)
        return captured[cacheKey] == true || cacheKey in inFlight
    }

    fun launchIfNotCaptured(
        scope: CoroutineScope,
        limiter: BoundedBackgroundWriter,
        accountRepository: AccountRepository,
        context: Context,
        account: Account,
        packageName: String?,
    ): Boolean {
        val pkg = packageName?.takeIf { it.isNotBlank() } ?: return false
        if (!tryClaim(account.npub, pkg)) return false
        val job = try {
            limiter.launchJobIfCapacity(scope) {
                persistClaimed(accountRepository, context, account, pkg)
            }
        } catch (t: Throwable) {
            releaseClaim(account.npub, pkg)
            throw t
        }
        if (job == null) {
            releaseClaim(account.npub, pkg)
            return false
        }
        job.invokeOnCompletion { releaseClaim(account.npub, pkg) }
        return true
    }

    suspend fun persist(
        accountRepository: AccountRepository,
        context: Context,
        account: Account,
        packageName: String?,
    ) {
        if (packageName.isNullOrBlank()) return
        if (!tryClaim(account.npub, packageName)) return
        persistClaimed(accountRepository, context, account, packageName)
    }

    internal suspend fun persistClaimed(
        accountRepository: AccountRepository,
        context: Context,
        account: Account,
        packageName: String,
    ) {
        val cacheKey = cacheKey(account.npub, packageName)
        try {
            if (captured[cacheKey] == true) return
            val daos = accountRepository.daos(account.npub)
            val saved = daos.applicationDao.getByKeyRaw(packageName)?.application ?: return
            persistMissingMetadata(daos, context, saved, packageName, cacheKey)
        } finally {
            inFlight.remove(cacheKey)
        }
    }

    private suspend fun persistMissingMetadata(
        daos: ApplicationDaos,
        context: Context,
        saved: ApplicationEntity,
        packageName: String,
        cacheKey: String,
    ) {
        if (saved.name.isNotBlank() && saved.icon.isNotBlank()) {
            captured.put(cacheKey, true)
            return
        }
        val newIcon = saved.icon.ifBlank {
            AppIconStore.resolveIconPath(context, packageName) ?: ""
        }
        val newName = saved.name.ifBlank {
            runCatching {
                val info = context.packageManager.getApplicationInfo(packageName, 0)
                sanitizeAppName(context.packageManager.getApplicationLabel(info).toString())
            }.getOrNull().orEmpty()
        }
        val finalName = newName.ifBlank { saved.name }
        captured.put(cacheKey, true)
        if (finalName != saved.name || newIcon != saved.icon) {
            daos.applicationWriteDao.updateNameAndIcon(packageName, finalName, newIcon)
        }
    }

    private fun tryClaim(accountNpub: String, packageName: String): Boolean {
        val cacheKey = cacheKey(accountNpub, packageName)
        if (captured[cacheKey] == true) return false
        return inFlight.add(cacheKey)
    }

    private fun releaseClaim(accountNpub: String, packageName: String) {
        inFlight.remove(cacheKey(accountNpub, packageName))
    }

    private fun cacheKey(accountNpub: String, packageName: String) = "$accountNpub|$packageName"
}
