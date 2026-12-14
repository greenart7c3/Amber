package com.greenart7c3.nostrsigner.service.crashreports

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertTrue(ExitReasons.isAbnormal(ApplicationExitInfo.REASON_LOW_MEMORY, foregroundService))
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
    fun signalAndStatusFieldsFormatForExitSummaries() {
        assertEquals("SIGKILL(9)", ExitReasons.signalLabel(9))
        assertEquals("SIGABRT(6)", ExitReasons.signalLabel(6))
        assertEquals("99", ExitReasons.signalLabel(99))
        assertEquals(", signal=SIGKILL(9)", ExitReasons.statusField(ApplicationExitInfo.REASON_SIGNALED, 9))
        assertEquals(", signal=SIGSEGV(11)", ExitReasons.statusField(ApplicationExitInfo.REASON_CRASH_NATIVE, 11))
        assertEquals(", status=1", ExitReasons.statusField(ApplicationExitInfo.REASON_OTHER, 1))
        assertEquals("", ExitReasons.statusField(ApplicationExitInfo.REASON_SIGNALED, 0))
    }
}
