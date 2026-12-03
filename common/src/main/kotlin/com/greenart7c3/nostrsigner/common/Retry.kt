package com.greenart7c3.nostrsigner.common

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

const val BUNKER_REPLY_ATTEMPTS = 5

const val UNVERIFIED_REPLY_ATTEMPTS = 1

suspend fun retryWithBackoff(
    maxRetries: Int = BUNKER_REPLY_ATTEMPTS,
    initialDelay: Duration = 200.milliseconds,
    maxDelay: Duration = 3_200.milliseconds,
    block: suspend () -> Boolean,
): Boolean {
    if (maxRetries <= 1) return block()
    var currentDelay = initialDelay
    repeat(maxRetries) { attempt ->
        delay(currentDelay)
        if (block()) return true
        if (attempt < maxRetries - 1) {
            currentDelay = (currentDelay * 2).coerceAtMost(maxDelay)
        }
    }
    return false
}
