package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import kotlin.time.Duration

internal suspend fun <T> withReplyPublishResult(
    delivered: Boolean,
    block: suspend () -> T,
): T {
    val previousPublisher = AmberDesktop.engine.publishReplyEvent
    val previousDelay = AmberDesktop.engine.replyRetryInitialDelay
    AmberDesktop.engine.publishReplyEvent = { _, _ -> delivered }
    AmberDesktop.engine.replyRetryInitialDelay = Duration.ZERO
    return try {
        block()
    } finally {
        AmberDesktop.engine.publishReplyEvent = previousPublisher
        AmberDesktop.engine.replyRetryInitialDelay = previousDelay
    }
}
