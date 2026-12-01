package com.greenart7c3.nostrsigner.database

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogDaoMessageCapTest {
    @Test
    fun `truncateMessage keeps messages within cap unchanged`() {
        val withinCap = "x".repeat(LogDao.MAX_LOG_MESSAGE_LENGTH)
        assertEquals(withinCap, LogDao.truncateMessage(withinCap))
    }

    @Test
    fun `truncateMessage caps oversized messages with an ellipsis`() {
        val oversized = "y".repeat(LogDao.MAX_LOG_MESSAGE_LENGTH + 500)
        val truncated = LogDao.truncateMessage(oversized)
        assertEquals(LogDao.MAX_LOG_MESSAGE_LENGTH + 1, truncated.length)
        assertTrue(truncated.endsWith("…"))
    }
}
