package com.greenart7c3.nostrsigner.service

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class OnDemandBuiltInTor(
    private val scope: CoroutineScope,
    private val isOfflineFlavor: () -> Boolean,
    private val isBuiltInTorMode: () -> Boolean,
    private val isAppInForeground: () -> Boolean,
    private val startTor: suspend () -> Boolean,
    private val isIdleToStop: suspend () -> Boolean,
    private val stopTor: () -> Unit,
) {
    private val foregroundLock = Any()
    private var foregroundJob: Job? = null
    private val activeUsers = AtomicInteger(0)

    fun hasActiveUsers(): Boolean = activeUsers.get() > 0

    fun ensureForeground() {
        if (isOfflineFlavor() || !isBuiltInTorMode()) return
        synchronized(foregroundLock) {
            if (foregroundJob?.isActive == true) return
            foregroundJob = scope.launch {
                startTor()
            }
        }
    }

    fun cancelForeground() {
        synchronized(foregroundLock) {
            foregroundJob?.cancel()
            foregroundJob = null
        }
    }

    fun stopIfIdleInBackground() {
        if (isOfflineFlavor() || isAppInForeground()) return
        cancelForeground()
        if (hasActiveUsers()) return
        if (isBuiltInTorMode()) {
            stopTor()
        }
    }

    suspend fun <T> withTor(
        onTorUnavailable: () -> T,
        block: suspend () -> T,
    ): T {
        if (isOfflineFlavor() || !isBuiltInTorMode()) return block()
        activeUsers.incrementAndGet()
        try {
            if (!startTor()) {
                return onTorUnavailable()
            }
            return block()
        } finally {
            val remainingUsers = activeUsers.decrementAndGet()
            if (remainingUsers == 0 && !hasActiveUsers()) {
                withContext(NonCancellable) {
                    if (isIdleToStop()) {
                        stopIfIdleInBackground()
                    }
                }
            }
        }
    }
}
