package com.greenart7c3.nostrsigner.common

import java.util.concurrent.TimeoutException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashReportsTest {
    private fun finalizerWatchdogCrash(): TimeoutException {
        val e = TimeoutException($$"com.android.internal.os.BinderInternal$GcWatcher.finalize() timed out after 10 seconds")
        e.stackTrace =
            arrayOf(
                StackTraceElement($$"com.android.internal.os.BinderInternal$GcWatcher", "finalize", "BinderInternal.java", 64),
                StackTraceElement($$"java.lang.Daemons$FinalizerDaemon", "doFinalize", "Daemons.java", 389),
                StackTraceElement($$"java.lang.Daemons$FinalizerDaemon", "processReference", "Daemons.java", 369),
                StackTraceElement($$"java.lang.Daemons$FinalizerDaemon", "runInternal", "Daemons.java", 354),
                StackTraceElement($$"java.lang.Daemons$Daemon", "run", "Daemons.java", 135),
                StackTraceElement("java.lang.Thread", "run", "Thread.java", 1564),
            )
        return e
    }

    @Test
    fun `binder gc watcher finalizer timeout is junk`() {
        assertTrue(CrashReports.isJunkReport(finalizerWatchdogCrash()))
    }

    @Test
    fun `finalizer daemon stack is junk even without the message`() {
        val e = TimeoutException(null as String?)
        e.stackTrace =
            arrayOf(
                StackTraceElement("android.os.BinderProxy", "finalize", "BinderProxy.java", 100),
                StackTraceElement($$"java.lang.Daemons$FinalizerDaemon", "doFinalize", "Daemons.java", 389),
            )
        assertTrue(CrashReports.isJunkReport(e))
    }

    @Test
    fun `out of memory is reported`() {
        assertFalse(CrashReports.isJunkReport(OutOfMemoryError()))
    }

    @Test
    fun `app timeout exception is not junk`() {
        assertFalse(CrashReports.isJunkReport(TimeoutException("socket timed out")))
    }

    @Test
    fun `regular crash is not junk`() {
        assertFalse(CrashReports.isJunkReport(IllegalStateException("boom")))
    }

    @Test
    fun `redacts keys adjacent to underscores and combining marks`() {
        val hex = "a".repeat(64)
        val npub = "npub1w4uswmv6lu9yel005l3qgheysmr7tk9uvwluddznju3nuxalevvs2d0jr5"
        val redacted = CrashReports.redactKeys("amber_db_$npub ${hex}\u030c")

        assertFalse(redacted.contains(npub))
        assertFalse(redacted.contains(hex))
        assertTrue(redacted.contains("amber_db_<bech32>"))
        assertTrue(redacted.contains("<hexkey>"))
    }
}
