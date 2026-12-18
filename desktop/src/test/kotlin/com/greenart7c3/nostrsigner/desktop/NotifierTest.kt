package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.desktop.core.Notifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class NotifierTest {
    @Test
    fun missingBinaryReportsFailureSoTheNextChannelCanBeTried() {
        assertFalse(Notifier.tryCommand(listOf("amber-no-such-binary-zzz", "hi")))
    }

    @Test
    fun successfulCommandReportsDelivered() {
        assumeTrue("needs the POSIX true command, which exits 0", !System.getProperty("os.name").lowercase().contains("win"))
        assertTrue(Notifier.tryCommand(listOf("true")))
    }

    @Test
    fun failingCommandReportsFailure() {
        assumeTrue(!System.getProperty("os.name").lowercase().contains("win"))
        assertFalse(Notifier.tryCommand(listOf("false")))
    }

    @Test
    fun untrackedNotificationDoesNotRegisterForShutdownWithdrawal() {
        var withdrawn = false
        val notification = Notifier.Notification(tracked = false) { withdrawn = true }
        notification.closeOnCallingThread()
        assertFalse(withdrawn)
    }

    @Test
    fun dismissForReplacementWithdrawsOnceEvenWhenUntracked() {
        var withdrawCount = 0
        val notification = Notifier.Notification(tracked = false, dbusId = 42L) { withdrawCount += 1 }
        notification.closeOnCallingThread()
        assertEquals(0, withdrawCount)
        assertEquals(42L, notification.dbusId)

        notification.dismissForReplacement()
        notification.dismissForReplacement()
        assertEquals(1, withdrawCount)
    }
}
