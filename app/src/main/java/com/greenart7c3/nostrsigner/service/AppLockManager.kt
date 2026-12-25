package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.ui.BiometricsTimeType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class LockState(
    val isLocked: Boolean = false,
    val lockEpoch: Long = 0L,
)

class AppLockManager(
    private val settingsProvider: () -> AmberSettings,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(LockState())
    val state: StateFlow<LockState> = _state.asStateFlow()

    @Volatile
    private var systemAuthInProgress = false

    @Volatile
    private var backgroundedSinceLastForeground = false

    @Volatile
    private var hasBeenForegrounded = false

    fun initialize() {
        val locked = shouldAuthenticate(settingsProvider(), nowMs())
        _state.update { current ->
            LockState(
                isLocked = locked,
                lockEpoch = if (locked) current.lockEpoch + 1 else current.lockEpoch,
            )
        }
    }

    fun onAppBackgrounded() {
        if (systemAuthInProgress) return
        val settings = settingsProvider()
        if (!isLockEnabled(settings)) return
        val firstBackgroundSignal = !backgroundedSinceLastForeground
        backgroundedSinceLastForeground = true
        if (firstBackgroundSignal && (settings.biometricsTimeType == BiometricsTimeType.EVERY_TIME || _state.value.isLocked)) {
            lock(forceNewEpoch = true)
        }
    }

    fun onAppForegrounded() {
        if (systemAuthInProgress) return
        val returningFromBackground = backgroundedSinceLastForeground
        val firstForeground = !hasBeenForegrounded
        backgroundedSinceLastForeground = false
        hasBeenForegrounded = true
        val settings = settingsProvider()
        if (!isLockEnabled(settings)) {
            unlock()
            return
        }
        if ((returningFromBackground || firstForeground) && shouldAuthenticate(settings, nowMs())) {
            lock(forceNewEpoch = false)
        }
    }

    fun recordUnlock() {
        systemAuthInProgress = false
        backgroundedSinceLastForeground = false
        unlock()
    }

    fun syncWithSettings() {
        val settings = settingsProvider()
        if (!isLockEnabled(settings)) {
            systemAuthInProgress = false
            backgroundedSinceLastForeground = false
            unlock()
        }
    }

    fun beginSystemAuth() {
        systemAuthInProgress = true
    }

    fun endSystemAuth(authenticated: Boolean) {
        systemAuthInProgress = false
        if (authenticated) {
            backgroundedSinceLastForeground = false
            unlock()
        }
    }

    private fun lock(forceNewEpoch: Boolean) {
        _state.update { current ->
            if (current.isLocked && !forceNewEpoch) {
                current
            } else {
                LockState(isLocked = true, lockEpoch = current.lockEpoch + 1)
            }
        }
    }

    private fun unlock() {
        _state.update { current ->
            if (!current.isLocked) current else current.copy(isLocked = false)
        }
    }

    companion object {
        private const val ONE_MINUTE_MS = 60_000L
        private const val FIVE_MINUTES_MS = 5 * ONE_MINUTE_MS
        private const val TEN_MINUTES_MS = 10 * ONE_MINUTE_MS

        fun isLockEnabled(settings: AmberSettings): Boolean = settings.useAuth || settings.usePin

        fun shouldAuthenticate(settings: AmberSettings, now: Long): Boolean {
            if (!isLockEnabled(settings)) return false
            val elapsedMs = now - settings.lastBiometricsTime
            if (elapsedMs < 0L) return true
            return when (settings.biometricsTimeType) {
                BiometricsTimeType.EVERY_TIME -> true
                BiometricsTimeType.ONE_MINUTE -> elapsedMs >= ONE_MINUTE_MS
                BiometricsTimeType.FIVE_MINUTES -> elapsedMs >= FIVE_MINUTES_MS
                BiometricsTimeType.TEN_MINUTES -> elapsedMs >= TEN_MINUTES_MS
            }
        }
    }
}
