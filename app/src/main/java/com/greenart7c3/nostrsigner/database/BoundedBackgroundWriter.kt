package com.greenart7c3.nostrsigner.database

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class BoundedBackgroundWriter(
    private val maxPending: Int,
) {
    private val pending = AtomicInteger(0)

    fun launchIfCapacity(
        scope: CoroutineScope,
        block: suspend () -> Unit,
    ): Boolean = launchJobIfCapacity(scope, block) != null

    fun launchJobIfCapacity(
        scope: CoroutineScope,
        block: suspend () -> Unit,
    ): Job? {
        if (pending.incrementAndGet() > maxPending) {
            pending.decrementAndGet()
            return null
        }
        val job = try {
            scope.launch { block() }
        } catch (t: Throwable) {
            pending.decrementAndGet()
            throw t
        }
        job.invokeOnCompletion { pending.decrementAndGet() }
        return job
    }
}
