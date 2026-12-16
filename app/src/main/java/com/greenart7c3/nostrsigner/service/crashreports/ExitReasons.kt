/**
 * Copyright (c) 2025 Vitor Pamplona
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of
 * this software and associated documentation files (the "Software"), to deal in
 * the Software without restriction, including without limitation the rights to use,
 * copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the
 * Software, and to permit persons to whom the Software is furnished to do so,
 * subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS
 * FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR
 * COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN
 * AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION
 * WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package com.greenart7c3.nostrsigner.service.crashreports

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.common.CrashReports
import com.greenart7c3.nostrsigner.isIntentTrampolineProcessName
import java.io.InputStreamReader
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object ExitReasons {
    private const val PREFS = "exit_reasons"
    internal const val KEY_LAST_SEEN = "last_seen_timestamp"
    internal const val KEY_PENDING = "pending_records"
    private const val MAX_RECORDS = 5
    private const val MAX_TRACE_CHARS = 2_000
    private const val SIGKILL = 9
    internal const val FOREGROUND_SERVICE_HIGH_PSS_KB = 256L * 1024L
    internal const val FOREGROUND_SERVICE_HIGH_RSS_KB = 512L * 1024L

    internal data class ExitRecord(
        val timestamp: Long,
        val reason: Int,
        val importance: Int,
        val description: String? = null,
        val processName: String? = null,
        val status: Int = 0,
        val pssKb: Long = 0L,
        val rssKb: Long = 0L,
        val readAnrTrace: () -> String? = { null },
    )

    private data class DetectionOutcome(
        val nextLastSeen: Long,
        val silentLogs: List<String>,
        val abnormalReports: List<String>,
    )

    private val detectionLock = Any()
    private val timestampFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)

    @SuppressLint("InlinedApi")
    private val ABNORMAL_REASONS = setOf(
        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_LOW_MEMORY,
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
        ApplicationExitInfo.REASON_SIGNALED,
    )

    private val ABNORMAL_OTHER_DESCRIPTIONS = setOf(
        "2nd-crash",
        "unstable content provider",
    )

    private val SIGNAL_NAMES = mapOf(
        4 to "SIGILL",
        5 to "SIGTRAP",
        6 to "SIGABRT",
        7 to "SIGBUS",
        8 to "SIGFPE",
        SIGKILL to "SIGKILL",
        11 to "SIGSEGV",
        13 to "SIGPIPE",
        15 to "SIGTERM",
        31 to "SIGSYS",
    )

    @SuppressLint("InlinedApi")
    fun isAbnormal(
        reason: Int,
        importance: Int,
        description: String? = null,
        processName: String? = null,
        status: Int = 0,
        pssKb: Long = 0L,
        rssKb: Long = 0L,
    ): Boolean {
        if (isIntentTrampolineProcessName(processName)) return false
        if (importance > ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE) return false
        if (isSilentForegroundServiceKill(reason, importance, description, status, pssKb, rssKb)) return false
        return reason in ABNORMAL_REASONS ||
            (reason == ApplicationExitInfo.REASON_OTHER && description in ABNORMAL_OTHER_DESCRIPTIONS)
    }

    private fun isAbnormal(record: ExitRecord): Boolean = isAbnormal(
        reason = record.reason,
        importance = record.importance,
        description = record.description,
        processName = record.processName,
        status = record.status,
        pssKb = record.pssKb,
        rssKb = record.rssKb,
    )

    internal fun shouldLogSilently(
        reason: Int,
        importance: Int,
        description: String? = null,
        processName: String? = null,
        status: Int = 0,
        pssKb: Long = 0L,
        rssKb: Long = 0L,
    ): Boolean = !isIntentTrampolineProcessName(processName) &&
        isSilentForegroundServiceKill(reason, importance, description, status, pssKb, rssKb)

    private fun shouldLogSilently(record: ExitRecord): Boolean = shouldLogSilently(
        reason = record.reason,
        importance = record.importance,
        description = record.description,
        processName = record.processName,
        status = record.status,
        pssKb = record.pssKb,
        rssKb = record.rssKb,
    )

    private fun isSilentForegroundServiceKill(
        reason: Int,
        importance: Int,
        description: String?,
        status: Int,
        pssKb: Long,
        rssKb: Long,
    ): Boolean = isUnattributedForegroundServiceSigkill(reason, importance, status, description) ||
        isRoutineForegroundServiceLowMemory(reason, importance, pssKb, rssKb)

    @SuppressLint("InlinedApi")
    private fun isUnattributedForegroundServiceSigkill(
        reason: Int,
        importance: Int,
        status: Int,
        description: String?,
    ): Boolean {
        if (reason != ApplicationExitInfo.REASON_SIGNALED || status != SIGKILL) return false
        if (importance != ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE) return false
        return description.isNullOrBlank()
    }

    @SuppressLint("InlinedApi")
    private fun isRoutineForegroundServiceLowMemory(
        reason: Int,
        importance: Int,
        pssKb: Long,
        rssKb: Long,
    ): Boolean {
        if (reason != ApplicationExitInfo.REASON_LOW_MEMORY) return false
        if (importance != ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE) return false
        return pssKb < FOREGROUND_SERVICE_HIGH_PSS_KB && rssKb < FOREGROUND_SERVICE_HIGH_RSS_KB
    }

    fun signalLabel(signal: Int): String = SIGNAL_NAMES[signal]?.let { "$it($signal)" } ?: signal.toString()

    @SuppressLint("InlinedApi")
    fun statusField(reason: Int, status: Int): String = when {
        status == 0 -> ""
        reason == ApplicationExitInfo.REASON_SIGNALED || reason == ApplicationExitInfo.REASON_CRASH_NATIVE ->
            ", signal=${signalLabel(status)}"
        else -> ", status=$status"
    }

    fun reasonLabel(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        else -> "REASON_$reason"
    }

    fun detect(context: Context): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        return synchronized(detectionLock) {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return emptyList()
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

            val records = try {
                manager.getHistoricalProcessExitReasons(context.packageName, 0, MAX_RECORDS)
            } catch (e: Exception) {
                AmberLog.e("ExitReasons", "Could not read process exit reasons", e)
                null
            } ?: return emptyList()

            detect(
                prefs = prefs,
                records = records.map { toExitRecord(it) },
                nowMs = System.currentTimeMillis(),
                onSilentLog = { AmberLog.w("ExitReasons", it) },
            )
        }
    }

    internal fun detect(
        prefs: SharedPreferences,
        records: List<ExitRecord>,
        nowMs: Long,
        onSilentLog: (String) -> Unit,
    ): List<String> {
        val lastSeen = prefs.getLong(KEY_LAST_SEEN, 0L)
        val outcome = detectRecords(records, lastSeen, nowMs)
        outcome.silentLogs.forEach(onSilentLog)

        if (outcome.nextLastSeen != lastSeen || outcome.abnormalReports.isNotEmpty()) {
            prefs.edit {
                putLong(KEY_LAST_SEEN, outcome.nextLastSeen)
                if (outcome.abnormalReports.isNotEmpty()) {
                    putString(
                        KEY_PENDING,
                        earlierUnreadRecordsThen(prefs.getString(KEY_PENDING, null), outcome.abnormalReports),
                    )
                }
            }
        }
        return outcome.abnormalReports
    }

    private fun detectRecords(
        records: List<ExitRecord>,
        lastSeen: Long,
        nowMs: Long,
    ): DetectionOutcome {
        val newestTimestamp = records.maxOfOrNull { it.timestamp } ?: 0L
        if (lastSeen <= 0L) {
            return DetectionOutcome(
                nextLastSeen = maxOf(nowMs, newestTimestamp),
                silentLogs = emptyList(),
                abnormalReports = emptyList(),
            )
        }

        val unseen = records.filter { it.timestamp > lastSeen }
        if (unseen.isEmpty()) {
            return DetectionOutcome(
                nextLastSeen = lastSeen,
                silentLogs = emptyList(),
                abnormalReports = emptyList(),
            )
        }

        val silentLogs = unseen
            .filter { shouldLogSilently(it) }
            .map { describe(it) }

        val abnormalReports = unseen
            .filter { isAbnormal(it) }
            .map { describe(it) }

        return DetectionOutcome(
            nextLastSeen = maxOf(lastSeen, newestTimestamp),
            silentLogs = silentLogs,
            abnormalReports = abnormalReports,
        )
    }

    private fun earlierUnreadRecordsThen(earlierUnread: String?, fresh: List<String>): String = listOfNotNull(earlierUnread?.takeIf { it.isNotBlank() }, fresh.joinToString("\n\n")).joinToString("\n\n")

    fun pending(context: Context): String? = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PENDING, null)

    fun clearPending(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { remove(KEY_PENDING) }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun toExitRecord(info: ApplicationExitInfo): ExitRecord = ExitRecord(
        timestamp = info.timestamp,
        reason = info.reason,
        importance = info.importance,
        description = info.description,
        processName = info.processName,
        status = info.status,
        pssKb = info.pss,
        rssKb = info.rss,
        readAnrTrace = { anrTraceFirstLines(info) },
    )

    @SuppressLint("InlinedApi")
    private fun describe(record: ExitRecord): String = buildString {
        append("Previous exit: ")
        append(reasonLabel(record.reason))
        append(" at ")
        append(
            timestampFormat.format(
                Instant.ofEpochMilli(record.timestamp).atZone(ZoneId.systemDefault()),
            ),
        )
        append(" (importance=")
        append(record.importance)
        append(statusField(record.reason, record.status))
        append(", pss=")
        append(record.pssKb)
        append("kB, rss=")
        append(record.rssKb)
        append("kB)")

        val description = record.description
        if (!description.isNullOrBlank()) {
            append("\n  ")
            append(CrashReports.redactKeys(description))
        }

        if (record.reason == ApplicationExitInfo.REASON_ANR) {
            record.readAnrTrace()?.let {
                append("\n  ANR trace (first lines):\n")
                append(CrashReports.redactKeys(it))
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun anrTraceFirstLines(info: ApplicationExitInfo): String? = try {
        info.traceInputStream?.use { stream ->
            InputStreamReader(stream).use { reader ->
                val buffer = CharArray(MAX_TRACE_CHARS)
                val read = reader.read(buffer)
                if (read <= 0) null else String(buffer, 0, read)
            }
        }
    } catch (e: Exception) {
        AmberLog.e("ExitReasons", "Could not read ANR trace", e)
        null
    }
}
