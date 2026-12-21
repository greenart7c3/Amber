package com.greenart7c3.nostrsigner.database

import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger

internal object RoomExecutors {
    private const val QUERY_POOL_SIZE = 4
    private const val TRANSACTION_POOL_SIZE = 2

    val queryExecutor: Executor = Executors.newFixedThreadPool(
        QUERY_POOL_SIZE,
        daemonThreadFactory("amber-room-query"),
    )

    val transactionExecutor: Executor = Executors.newFixedThreadPool(
        TRANSACTION_POOL_SIZE,
        daemonThreadFactory("amber-room-tx"),
    )

    private fun daemonThreadFactory(prefix: String): ThreadFactory {
        val counter = AtomicInteger(1)
        return ThreadFactory { runnable ->
            Thread(runnable, "$prefix-${counter.getAndIncrement()}").apply {
                isDaemon = true
            }
        }
    }
}
