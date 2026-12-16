package com.greenart7c3.nostrsigner.service.crashreports

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitReasonsTest {
    private val foreground = ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    private val foregroundService = ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE
    private val cached = ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED

    @Test
    fun abnormalReasonsAreLabelled() {
        assertEquals("ANR", ExitReasons.reasonLabel(ApplicationExitInfo.REASON_ANR))
        assertEquals("LOW_MEMORY", ExitReasons.reasonLabel(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertEquals("CRASH_NATIVE", ExitReasons.reasonLabel(ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertEquals("CRASH", ExitReasons.reasonLabel(ApplicationExitInfo.REASON_CRASH))
        assertEquals("OTHER", ExitReasons.reasonLabel(ApplicationExitInfo.REASON_OTHER))
    }

    @Test
    fun abnormalReasonInAForegroundProcessIsReported() {
        assertTrue(ExitReasons.isAbnormal(ApplicationExitInfo.REASON_ANR, foregroundService))
        assertTrue(ExitReasons.isAbnormal(ApplicationExitInfo.REASON_CRASH, foregroundService))
        assertTrue(ExitReasons.isAbnormal(ApplicationExitInfo.REASON_LOW_MEMORY, foreground))
    }

    @Test
    fun ordinaryExitIsNotReported() {
        assertFalse(ExitReasons.isAbnormal(ApplicationExitInfo.REASON_EXIT_SELF, foregroundService))
        assertFalse(ExitReasons.isAbnormal(ApplicationExitInfo.REASON_USER_REQUESTED, foregroundService))
        assertFalse(ExitReasons.isAbnormal(ApplicationExitInfo.REASON_OTHER, foregroundService))
    }

    @Test
    fun backgroundKillIsNotReported() {
        assertFalse(ExitReasons.isAbnormal(ApplicationExitInfo.REASON_ANR, cached))
        assertFalse(ExitReasons.isAbnormal(ApplicationExitInfo.REASON_LOW_MEMORY, cached))
        assertFalse(ExitReasons.isAbnormal(ApplicationExitInfo.REASON_OTHER, cached, "2nd-crash"))
    }

    @Test
    fun systemActivityLaunchAndProviderDeathFailuresAreReportedInForeground() {
        assertTrue(ExitReasons.isAbnormal(ApplicationExitInfo.REASON_OTHER, foregroundService, "2nd-crash"))
        assertTrue(ExitReasons.isAbnormal(ApplicationExitInfo.REASON_OTHER, foregroundService, "unstable content provider"))
        assertFalse(ExitReasons.isAbnormal(ApplicationExitInfo.REASON_OTHER, foregroundService, "other kill"))
    }

    @Test
    fun trampolineProcessKillsAreIgnored() {
        assertFalse(
            ExitReasons.isAbnormal(
                ApplicationExitInfo.REASON_SIGNALED,
                foregroundService,
                null,
                "com.greenart7c3.nostrsigner:intent",
            ),
        )
        assertFalse(
            ExitReasons.isAbnormal(
                ApplicationExitInfo.REASON_OTHER,
                foregroundService,
                "2nd-crash",
                "com.greenart7c3.nostrsigner:intent",
            ),
        )
        assertTrue(
            ExitReasons.isAbnormal(
                ApplicationExitInfo.REASON_SIGNALED,
                foregroundService,
                null,
                "com.greenart7c3.nostrsigner",
            ),
        )
    }

    @Test
    fun unattributedBackgroundForegroundServiceSigkillIsIgnored() {
        assertFalse(
            ExitReasons.isAbnormal(
                reason = ApplicationExitInfo.REASON_SIGNALED,
                importance = foregroundService,
                description = null,
                processName = "com.greenart7c3.nostrsigner",
                status = 9,
            ),
        )
        assertFalse(
            ExitReasons.isAbnormal(
                reason = ApplicationExitInfo.REASON_SIGNALED,
                importance = foregroundService,
                description = "   ",
                processName = "com.greenart7c3.nostrsigner",
                status = 9,
            ),
        )
        assertTrue(
            ExitReasons.isAbnormal(
                reason = ApplicationExitInfo.REASON_SIGNALED,
                importance = foreground,
                description = null,
                processName = "com.greenart7c3.nostrsigner",
                status = 9,
            ),
        )
        assertTrue(
            ExitReasons.isAbnormal(
                reason = ApplicationExitInfo.REASON_SIGNALED,
                importance = foregroundService,
                description = "system kill reason",
                processName = "com.greenart7c3.nostrsigner",
                status = 9,
            ),
        )
        assertTrue(
            ExitReasons.isAbnormal(
                reason = ApplicationExitInfo.REASON_SIGNALED,
                importance = foregroundService,
                description = null,
                processName = "com.greenart7c3.nostrsigner",
                status = 6,
            ),
        )
        assertTrue(
            ExitReasons.isAbnormal(
                reason = ApplicationExitInfo.REASON_CRASH_NATIVE,
                importance = foregroundService,
                description = null,
                processName = "com.greenart7c3.nostrsigner",
                status = 9,
            ),
        )
    }

    @Test
    fun routineForegroundServiceLowMemoryIsLoggedSilently() {
        val belowPssLimit = ExitReasons.FOREGROUND_SERVICE_HIGH_PSS_KB - 1
        val belowRssLimit = ExitReasons.FOREGROUND_SERVICE_HIGH_RSS_KB - 1

        assertFalse(
            ExitReasons.isAbnormal(
                reason = ApplicationExitInfo.REASON_LOW_MEMORY,
                importance = foregroundService,
                processName = "com.greenart7c3.nostrsigner",
                pssKb = 0L,
                rssKb = 90_000L,
            ),
        )
        assertTrue(
            ExitReasons.shouldLogSilently(
                reason = ApplicationExitInfo.REASON_LOW_MEMORY,
                importance = foregroundService,
                processName = "com.greenart7c3.nostrsigner",
                pssKb = 0L,
                rssKb = 90_000L,
            ),
        )
        assertFalse(
            ExitReasons.isAbnormal(
                reason = ApplicationExitInfo.REASON_LOW_MEMORY,
                importance = foregroundService,
                processName = "com.greenart7c3.nostrsigner",
                pssKb = belowPssLimit,
                rssKb = belowRssLimit,
            ),
        )
        assertFalse(
            ExitReasons.isAbnormal(
                reason = ApplicationExitInfo.REASON_LOW_MEMORY,
                importance = cached,
                processName = "com.greenart7c3.nostrsigner",
                pssKb = ExitReasons.FOREGROUND_SERVICE_HIGH_PSS_KB,
                rssKb = ExitReasons.FOREGROUND_SERVICE_HIGH_RSS_KB,
            ),
        )
        assertFalse(
            ExitReasons.shouldLogSilently(
                reason = ApplicationExitInfo.REASON_LOW_MEMORY,
                importance = foregroundService,
                processName = "com.greenart7c3.nostrsigner:intent",
                pssKb = 0L,
                rssKb = 20_000L,
            ),
        )
    }

    @Test
    fun highMemoryOrForegroundLowMemoryIsReportedAsAbnormal() {
        assertTrue(
            ExitReasons.isAbnormal(
                reason = ApplicationExitInfo.REASON_LOW_MEMORY,
                importance = foregroundService,
                processName = "com.greenart7c3.nostrsigner",
                pssKb = ExitReasons.FOREGROUND_SERVICE_HIGH_PSS_KB,
                rssKb = 0L,
            ),
        )
        assertFalse(
            ExitReasons.shouldLogSilently(
                reason = ApplicationExitInfo.REASON_LOW_MEMORY,
                importance = foregroundService,
                processName = "com.greenart7c3.nostrsigner",
                pssKb = ExitReasons.FOREGROUND_SERVICE_HIGH_PSS_KB,
                rssKb = 0L,
            ),
        )
        assertTrue(
            ExitReasons.isAbnormal(
                reason = ApplicationExitInfo.REASON_LOW_MEMORY,
                importance = foregroundService,
                processName = "com.greenart7c3.nostrsigner",
                pssKb = 0L,
                rssKb = ExitReasons.FOREGROUND_SERVICE_HIGH_RSS_KB,
            ),
        )
        assertFalse(
            ExitReasons.shouldLogSilently(
                reason = ApplicationExitInfo.REASON_LOW_MEMORY,
                importance = foregroundService,
                processName = "com.greenart7c3.nostrsigner",
                pssKb = 0L,
                rssKb = ExitReasons.FOREGROUND_SERVICE_HIGH_RSS_KB,
            ),
        )
        assertTrue(
            ExitReasons.isAbnormal(
                reason = ApplicationExitInfo.REASON_LOW_MEMORY,
                importance = foreground,
                processName = "com.greenart7c3.nostrsigner",
                pssKb = 0L,
                rssKb = 20_000L,
            ),
        )
        assertFalse(
            ExitReasons.shouldLogSilently(
                reason = ApplicationExitInfo.REASON_LOW_MEMORY,
                importance = foreground,
                processName = "com.greenart7c3.nostrsigner",
                pssKb = 0L,
                rssKb = 20_000L,
            ),
        )
    }

    @Test
    fun firstRunSeedsLastSeenWithoutSweepingHistoricalExits() {
        val prefs = InMemorySharedPreferences()
        val silentLogs = mutableListOf<String>()
        val historical = listOf(
            ExitReasons.ExitRecord(
                timestamp = 1_760_000_000_000L,
                reason = ApplicationExitInfo.REASON_CRASH,
                importance = foreground,
                processName = "com.greenart7c3.nostrsigner",
            ),
            ExitReasons.ExitRecord(
                timestamp = 1_765_000_000_000L,
                reason = ApplicationExitInfo.REASON_LOW_MEMORY,
                importance = foregroundService,
                processName = "com.greenart7c3.nostrsigner",
                pssKb = 0L,
                rssKb = 50_000L,
            ),
        )
        val nowMs = 1_770_000_000_000L

        val first = ExitReasons.detect(prefs, historical, nowMs) { silentLogs.add(it) }
        assertTrue(first.isEmpty())
        assertTrue(silentLogs.isEmpty())
        assertEquals(nowMs, prefs.getLong(ExitReasons.KEY_LAST_SEEN, 0L))
        assertNull(prefs.getString(ExitReasons.KEY_PENDING, null))

        val second = ExitReasons.detect(prefs, historical, nowMs + 1_000L) { silentLogs.add(it) }
        assertTrue(second.isEmpty())
        assertTrue(silentLogs.isEmpty())
        assertEquals(nowMs, prefs.getLong(ExitReasons.KEY_LAST_SEEN, 0L))
        assertNull(prefs.getString(ExitReasons.KEY_PENDING, null))
    }

    @Test
    fun firstRunWithEmptyHistorySeedsLastSeenSoSubsequentCrashIsReported() {
        val prefs = InMemorySharedPreferences()
        val silentLogs = mutableListOf<String>()
        val installTime = 1_770_000_000_000L

        val first = ExitReasons.detect(prefs, emptyList(), installTime) { silentLogs.add(it) }
        assertTrue(first.isEmpty())
        assertEquals(installTime, prefs.getLong(ExitReasons.KEY_LAST_SEEN, 0L))

        val crashTime = installTime + 60_000L
        val crash = ExitReasons.ExitRecord(
            timestamp = crashTime,
            reason = ApplicationExitInfo.REASON_CRASH,
            importance = foreground,
            processName = "com.greenart7c3.nostrsigner",
        )
        val second = ExitReasons.detect(prefs, listOf(crash), crashTime + 1_000L) { silentLogs.add(it) }
        assertEquals(1, second.size)
        assertTrue(second.first().contains("CRASH"))
        assertTrue(silentLogs.isEmpty())
        assertEquals(crashTime, prefs.getLong(ExitReasons.KEY_LAST_SEEN, 0L))
        assertEquals(second.first(), prefs.getString(ExitReasons.KEY_PENDING, null))
    }

    @Test
    fun firstRunWithFutureHistoricalTimestampSeedsToNewestRecord() {
        val prefs = InMemorySharedPreferences()
        val nowMs = 1_770_000_000_000L
        val futureRecordTime = nowMs + 60_000L
        val records = listOf(
            ExitReasons.ExitRecord(
                timestamp = futureRecordTime,
                reason = ApplicationExitInfo.REASON_CRASH,
                importance = foreground,
                processName = "com.greenart7c3.nostrsigner",
            ),
        )

        assertTrue(ExitReasons.detect(prefs, records, nowMs) {}.isEmpty())
        assertEquals(futureRecordTime, prefs.getLong(ExitReasons.KEY_LAST_SEEN, 0L))
        assertTrue(ExitReasons.detect(prefs, records, nowMs + 1_000L) {}.isEmpty())
    }

    @Test
    fun detectLogsRoutineLowMemorySilentlyAndQueuesOnlyAbnormalExits() {
        val prefs = InMemorySharedPreferences()
        val baseline = 1_770_000_000_000L
        ExitReasons.detect(prefs, emptyList(), baseline) {}

        val silentLogs = mutableListOf<String>()
        val records = listOf(
            ExitReasons.ExitRecord(
                timestamp = baseline + 10_000L,
                reason = ApplicationExitInfo.REASON_LOW_MEMORY,
                importance = foregroundService,
                processName = "com.greenart7c3.nostrsigner",
                pssKb = 0L,
                rssKb = 45_000L,
            ),
            ExitReasons.ExitRecord(
                timestamp = baseline + 20_000L,
                reason = ApplicationExitInfo.REASON_LOW_MEMORY,
                importance = foregroundService,
                processName = "com.greenart7c3.nostrsigner",
                pssKb = 0L,
                rssKb = ExitReasons.FOREGROUND_SERVICE_HIGH_RSS_KB,
            ),
        )

        val fresh = ExitReasons.detect(prefs, records, baseline + 30_000L) { silentLogs.add(it) }
        assertEquals(1, silentLogs.size)
        assertTrue(silentLogs.first().contains("LOW_MEMORY"))
        assertTrue(silentLogs.first().contains("rss=45000kB"))
        assertEquals(1, fresh.size)
        assertTrue(fresh.first().contains("LOW_MEMORY"))
        assertTrue(fresh.first().contains("rss=${ExitReasons.FOREGROUND_SERVICE_HIGH_RSS_KB}kB"))
        assertEquals(baseline + 20_000L, prefs.getLong(ExitReasons.KEY_LAST_SEEN, 0L))
        assertEquals(fresh.first(), prefs.getString(ExitReasons.KEY_PENDING, null))

        val repeatSilentLogs = mutableListOf<String>()
        val repeatFresh = ExitReasons.detect(prefs, records, baseline + 40_000L) { repeatSilentLogs.add(it) }
        assertTrue(repeatSilentLogs.isEmpty())
        assertTrue(repeatFresh.isEmpty())
    }

    @Test
    fun signalAndStatusFieldsFormatForExitSummaries() {
        assertEquals("SIGKILL(9)", ExitReasons.signalLabel(9))
        assertEquals("SIGABRT(6)", ExitReasons.signalLabel(6))
        assertEquals("99", ExitReasons.signalLabel(99))
        assertEquals(", signal=SIGKILL(9)", ExitReasons.statusField(ApplicationExitInfo.REASON_SIGNALED, 9))
        assertEquals(", signal=SIGSEGV(11)", ExitReasons.statusField(ApplicationExitInfo.REASON_CRASH_NATIVE, 11))
        assertEquals(", status=1", ExitReasons.statusField(ApplicationExitInfo.REASON_OTHER, 1))
        assertEquals("", ExitReasons.statusField(ApplicationExitInfo.REASON_SIGNALED, 0))
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values.toMutableMap()

        override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue

        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues

        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue

        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue

        override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue

        override fun contains(key: String?): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = Editor(values)

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        private class Editor(
            private val target: MutableMap<String, Any?>,
        ) : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this

            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) removals.add(key)
            }

            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) target.clear()
                removals.forEach { target.remove(it) }
                target.putAll(pending)
            }
        }
    }
}
