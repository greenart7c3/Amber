package com.greenart7c3.nostrsigner.database

import android.content.Context
import androidx.room.InvalidationTracker
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.DataRetentionSettings
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.vitorpamplona.quartz.utils.TimeUtils
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object LogRetentionManager {
    const val LOG_DB_MAX_BYTES = 20L * 1024 * 1024
    const val HISTORY_DB_MAX_BYTES = 50L * 1024 * 1024
    private const val PRUNE_BATCH = 2000
    private const val MIN_PRUNE_INTERVAL_MILLIS = 60_000L
    private const val AUTO_VACUUM_NONE = 0L
    private const val AUTO_VACUUM_INCREMENTAL = 2L

    private val locks = ConcurrentHashMap<String, Mutex>()
    private val lastPruneTimes = ConcurrentHashMap<String, Long>()

    suspend fun prune(context: Context, accountRepository: AccountRepository, npub: String) {
        pruneLogs(context, npub, accountRepository.getLogDatabase(npub))
        pruneHistory(context, npub, accountRepository.getHistoryDatabase(npub))
    }

    fun watch(context: Context, scope: CoroutineScope, npub: String, db: LogDatabase) {
        db.invalidationTracker.addObserver(
            object : InvalidationTracker.Observer("amber_log") {
                override fun onInvalidated(tables: Set<String>) {
                    launchThrottled(scope, logKey(npub)) { pruneLogs(context, npub, db) }
                }
            },
        )
    }

    fun watch(context: Context, scope: CoroutineScope, npub: String, db: HistoryDatabase) {
        db.invalidationTracker.addObserver(
            object : InvalidationTracker.Observer("history") {
                override fun onInvalidated(tables: Set<String>) {
                    launchThrottled(scope, historyKey(npub)) { pruneHistory(context, npub, db) }
                }
            },
        )
    }

    private fun logKey(npub: String) = "log_$npub"

    private fun historyKey(npub: String) = "history_$npub"

    internal fun launchThrottled(scope: CoroutineScope, key: String, block: suspend () -> Unit): Job? {
        val now = System.currentTimeMillis()
        var claimed = false
        lastPruneTimes.compute(key) { _, last ->
            if (last == null || now - last >= MIN_PRUNE_INTERVAL_MILLIS) {
                claimed = true
                now
            } else {
                last
            }
        }
        if (!claimed) return null
        return scope.launch {
            if (lock(key).isLocked) return@launch
            try {
                block()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                AmberLog.e(Amber.TAG, "Error pruning $key", e)
            }
        }
    }

    internal fun lock(key: String): Mutex = locks.computeIfAbsent(key) { Mutex() }

    private suspend fun pruneLogs(context: Context, npub: String, db: LogDatabase) {
        val key = logKey(npub)
        lock(key).withLock {
            lastPruneTimes[key] = System.currentTimeMillis()
            val dao = db.cleanupDao()
            val expired = dao.deleteOldLog(System.currentTimeMillis() - DataRetentionSettings.getLogRetention(context).millis)
            val trimmed = trimToBudget(LOG_DB_MAX_BYTES, { liveBytes(db) }) { dao.deleteOldestLogs(PRUNE_BATCH) }
            if (expired > 0 || trimmed > 0) {
                AmberLog.d(Amber.TAG, "Pruned logs: $expired expired, $trimmed over the size budget")
            }
            reclaimSpace(db)
        }
    }

    private suspend fun pruneHistory(context: Context, npub: String, db: HistoryDatabase) {
        val key = historyKey(npub)
        lock(key).withLock {
            lastPruneTimes[key] = System.currentTimeMillis()
            val dao = db.dao()
            val cutoffSeconds = TimeUtils.now() - DataRetentionSettings.getHistoryRetention(context).millis / 1000
            val expired = dao.deleteOldHistory(cutoffSeconds)
            val trimmed = trimToBudget(HISTORY_DB_MAX_BYTES, { liveBytes(db) }) { dao.deleteOldestHistory(PRUNE_BATCH) }
            if (expired > 0 || trimmed > 0) {
                AmberLog.d(Amber.TAG, "Pruned history: $expired expired, $trimmed over the size budget")
            }
            reclaimSpace(db)
        }
    }

    internal suspend fun trimToBudget(
        maxBytes: Long,
        liveBytes: suspend () -> Long,
        deleteOldest: suspend () -> Int,
    ): Int {
        var total = 0
        while (liveBytes() > maxBytes) {
            val deleted = deleteOldest()
            if (deleted <= 0) break
            total += deleted
        }
        return total
    }

    private suspend fun liveBytes(db: RoomDatabase): Long = withContext(Dispatchers.IO) {
        val sqlite = db.openHelper.writableDatabase
        (sqlite.longPragma("page_count") - sqlite.longPragma("freelist_count")) * sqlite.longPragma("page_size")
    }

    private suspend fun reclaimSpace(db: RoomDatabase) = withContext(Dispatchers.IO) {
        val sqlite = db.openHelper.writableDatabase
        when (sqlite.longPragma("auto_vacuum")) {
            AUTO_VACUUM_NONE -> {
                sqlite.execSQL("PRAGMA auto_vacuum = INCREMENTAL")
                sqlite.execSQL("VACUUM")
            }
            AUTO_VACUUM_INCREMENTAL -> if (sqlite.longPragma("freelist_count") > 0) {
                sqlite.query("PRAGMA incremental_vacuum").use { cursor ->
                    while (cursor.moveToNext()) {
                    }
                }
            }
        }
    }

    private fun SupportSQLiteDatabase.longPragma(name: String): Long = query("PRAGMA $name").use { cursor ->
        if (cursor.moveToFirst()) cursor.getLong(0) else 0L
    }
}
