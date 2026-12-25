package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val DEFAULT_MAX_SLEEP_MILLIS = 60_000L

internal fun watchBunkerRequestExpiry(
    scope: CoroutineScope,
    state: StateFlow<List<AmberBunkerRequest>>,
    nowProvider: () -> Long = TimeUtils::now,
    maxSleepMillis: Long = DEFAULT_MAX_SLEEP_MILLIS,
    onPrune: (Long) -> Unit,
): Job = scope.launch {
    val maxSleepSeconds = (maxSleepMillis / 1_000L).coerceAtLeast(1L)
    state
        .map { list -> list.mapNotNull { it.expiresAt }.minOrNull() }
        .distinctUntilChanged()
        .collectLatest { earliestExpiry ->
            if (earliestExpiry == null) return@collectLatest
            while (true) {
                val now = nowProvider()
                val remainingSeconds = earliestExpiry - now
                if (remainingSeconds <= 0L) {
                    onPrune(now)
                    return@collectLatest
                }
                val sleepMillis = if (remainingSeconds >= maxSleepSeconds) maxSleepMillis else remainingSeconds * 1_000L
                delay(sleepMillis)
            }
        }
}
