package com.greenart7c3.nostrsigner.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction

@Dao
abstract class LogDao(private val database: LogDatabase) {
    companion object {
        const val COLLAPSE_WINDOW_MILLIS = 60 * 60 * 1000L
        internal const val MAX_LOG_MESSAGE_LENGTH = 8 * 1024

        internal fun truncateMessage(message: String): String = if (message.length > MAX_LOG_MESSAGE_LENGTH) {
            "${message.take(MAX_LOG_MESSAGE_LENGTH)}…"
        } else {
            message
        }
    }

    @Insert
    abstract fun insertAll(items: List<LogEntity>)

    @Insert
    @Transaction
    protected abstract suspend fun insertLog(logEntity: LogEntity)

    /**
     * Inserts a log entry unless privacy mode is on, in which case the write is
     * dropped. All call sites that record non-essential relay/bunker/request
     * logs should use this instead of [insertLog].
     */
    @Transaction
    open suspend fun insertLogIfEnabled(logEntity: LogEntity) {
        if (database.settingsStore.settings.privacyMode) return
        insertOrCollapse(logEntity)
    }

    /**
     * Relays repeat the same lifecycle events (Connecting, Connected, Sent...)
     * constantly. Instead of one row per event, an entry identical to one
     * logged within [COLLAPSE_WINDOW_MILLIS] bumps that row's [LogEntity.repeatCount]
     * and moves it to the latest time, so the noise doesn't crowd out the rest.
     */
    @Transaction
    open suspend fun insertOrCollapse(logEntity: LogEntity) {
        val boundedMessage = truncateMessage(logEntity.message)
        val boundedEntity = if (boundedMessage === logEntity.message) logEntity else logEntity.copy(message = boundedMessage)
        val existingId = findRecentDuplicate(
            url = boundedEntity.url,
            type = boundedEntity.type,
            message = boundedEntity.message,
            since = boundedEntity.time - COLLAPSE_WINDOW_MILLIS,
        )
        if (existingId != null) {
            incrementRepeat(existingId, boundedEntity.time)
        } else {
            insertLog(boundedEntity)
        }
    }

    @Query("SELECT id FROM amber_log WHERE url = :url AND type = :type AND message = :message AND time >= :since ORDER BY time DESC LIMIT 1")
    abstract suspend fun findRecentDuplicate(url: String, type: String, message: String, since: Long): Int?

    @Query("UPDATE amber_log SET repeatCount = repeatCount + 1, time = MAX(time, :time) WHERE id = :id")
    abstract suspend fun incrementRepeat(id: Int, time: Long)
}
