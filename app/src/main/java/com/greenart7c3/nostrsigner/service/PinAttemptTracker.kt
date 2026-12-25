package com.greenart7c3.nostrsigner.service

import android.content.Context
import androidx.core.content.edit
import com.greenart7c3.nostrsigner.SettingsKeys
import com.greenart7c3.nostrsigner.appPreferences
import java.security.MessageDigest

interface PinAttemptStorage {
    fun failedAttempts(): Int
    fun lockedUntilMs(): Long
    fun save(failedAttempts: Int, lockedUntilMs: Long)
    fun clear()
}

class SharedPreferencesPinAttemptStorage(private val context: Context) : PinAttemptStorage {
    override fun failedAttempts(): Int = appPreferences(context).getInt(SettingsKeys.PIN_FAILED_ATTEMPTS.key, 0)

    override fun lockedUntilMs(): Long = appPreferences(context).getLong(SettingsKeys.PIN_LOCKED_UNTIL.key, 0L)

    override fun save(failedAttempts: Int, lockedUntilMs: Long) {
        appPreferences(context).edit(commit = true) {
            putInt(SettingsKeys.PIN_FAILED_ATTEMPTS.key, failedAttempts)
            putLong(SettingsKeys.PIN_LOCKED_UNTIL.key, lockedUntilMs)
        }
    }

    override fun clear() {
        appPreferences(context).edit(commit = true) {
            remove(SettingsKeys.PIN_FAILED_ATTEMPTS.key)
            remove(SettingsKeys.PIN_LOCKED_UNTIL.key)
        }
    }
}

sealed interface PinVerifyResult {
    data object Matched : PinVerifyResult
    data class Wrong(val failedAttempts: Int) : PinVerifyResult
    data class LockedOut(val remainingMs: Long) : PinVerifyResult
}

class PinAttemptTracker(
    private val storage: PinAttemptStorage,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    fun remainingLockoutMs(): Long {
        val lockedUntil = storage.lockedUntilMs()
        if (lockedUntil <= 0L) return 0L
        val now = nowMs()
        val remaining = lockedUntil - now
        if (remaining <= 0L) return 0L
        val maxBackoff = backoffDurationMs(storage.failedAttempts())
        if (maxBackoff <= 0L) return 0L
        if (remaining > maxBackoff) {
            storage.save(storage.failedAttempts(), now + maxBackoff)
            return maxBackoff
        }
        return remaining
    }

    fun verify(enteredPin: String, storedPin: String?): PinVerifyResult {
        val remaining = remainingLockoutMs()
        if (remaining > 0L) return PinVerifyResult.LockedOut(remaining)
        if (storedPin != null && enteredPin.isNotEmpty() && constantTimePinEquals(enteredPin, storedPin)) {
            storage.clear()
            return PinVerifyResult.Matched
        }
        val attempts = storage.failedAttempts() + 1
        val backoff = backoffDurationMs(attempts)
        val lockedUntil = if (backoff > 0L) nowMs() + backoff else 0L
        storage.save(attempts, lockedUntil)
        return if (backoff > 0L) PinVerifyResult.LockedOut(backoff) else PinVerifyResult.Wrong(attempts)
    }

    fun reset() {
        storage.clear()
    }

    companion object {
        private const val FREE_ATTEMPTS = 4
        private const val THIRTY_SECONDS_MS = 30_000L
        private const val ONE_MINUTE_MS = 60_000L
        private const val FIVE_MINUTES_MS = 5 * ONE_MINUTE_MS
        private const val FIFTEEN_MINUTES_MS = 15 * ONE_MINUTE_MS
        private const val THIRTY_MINUTES_MS = 30 * ONE_MINUTE_MS

        fun forContext(context: Context): PinAttemptTracker = PinAttemptTracker(SharedPreferencesPinAttemptStorage(context))

        fun reset(context: Context) {
            forContext(context).reset()
        }

        fun backoffDurationMs(failedAttempts: Int): Long = when {
            failedAttempts <= FREE_ATTEMPTS -> 0L
            failedAttempts == 5 -> THIRTY_SECONDS_MS
            failedAttempts == 6 -> ONE_MINUTE_MS
            failedAttempts == 7 -> FIVE_MINUTES_MS
            failedAttempts == 8 -> FIFTEEN_MINUTES_MS
            else -> THIRTY_MINUTES_MS
        }

        fun formatLockoutDuration(remainingMs: Long): String {
            val totalSeconds = (remainingMs.coerceAtLeast(1L) + 999L) / 1000L
            val minutes = totalSeconds / 60
            val seconds = totalSeconds % 60
            return "$minutes:${seconds.toString().padStart(2, '0')}"
        }

        private fun constantTimePinEquals(a: String, b: String): Boolean = MessageDigest.isEqual(
            a.toByteArray(Charsets.UTF_8),
            b.toByteArray(Charsets.UTF_8),
        )
    }
}
