package com.greenart7c3.nostrsigner.database

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Reads the logged entries, newest first, for the logs screen and its export. */
@Dao
interface LogReadDao {
    @Query("SELECT id, url, type, substr(message, 1, 8192) AS message, time, repeatCount FROM amber_log ORDER BY time DESC")
    fun getLogs(): Flow<List<LogEntity>>

    @Query("SELECT id, url, type, substr(message, 1, 8192) AS message, time, repeatCount FROM amber_log ORDER BY time DESC")
    fun getLogsPaging(): PagingSource<Int, LogEntity>

    @Query("SELECT id, url, type, substr(message, 1, 8192) AS message, time, repeatCount FROM amber_log where url = :url ORDER BY time DESC")
    fun getLogsByUrlPaging(url: String): PagingSource<Int, LogEntity>
}
