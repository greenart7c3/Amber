package com.greenart7c3.nostrsigner.service.crashreports

import android.content.Context
import com.greenart7c3.nostrsigner.AmberLog
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.verify
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CrashReportCacheTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var traceFile: File
    private lateinit var context: Context

    @Before
    fun setUp() {
        traceFile = File(tempFolder.root, "stack.trace")
        context = mockk(relaxed = true)
        every { context.getFileStreamPath("stack.trace") } returns traceFile
        every { context.openFileOutput("stack.trace", Context.MODE_PRIVATE) } answers { FileOutputStream(traceFile) }
        every { context.openFileInput("stack.trace") } answers {
            if (!traceFile.exists()) throw okio.FileNotFoundException("missing")
            FileInputStream(traceFile)
        }
        every { context.deleteFile("stack.trace") } answers { traceFile.delete() }
        mockkObject(AmberLog)
        every { AmberLog.e(any(), any(), any()) } returns Unit
    }

    @After
    fun tearDown() {
        unmockkObject(AmberLog)
    }

    @Test
    fun `saveReport caps stack trace file size during repeated OOM storms`() = runBlocking {
        mockkConstructor(ReportAssembler::class)
        try {
            val chunk = "X".repeat(20 * 1024)
            every { anyConstructed<ReportAssembler>().buildReport(any()) } returns chunk
            val cache = CrashReportCache(context)

            repeat(10) {
                cache.saveReport(OutOfMemoryError("heap exhausted"))
            }

            assertTrue(traceFile.exists())
            assertTrue(traceFile.length() <= CrashReportCache.MAX_STACK_TRACE_BYTES)
            val loaded = cache.loadAndDelete()
            assertTrue(!loaded.isNullOrBlank())
            assertTrue(loaded!!.toByteArray().size <= CrashReportCache.MAX_STACK_TRACE_BYTES)
            assertTrue(!traceFile.exists())
        } finally {
            unmockkConstructor(ReportAssembler::class)
        }
    }

    @Test
    fun `saveReport truncates an oversized single report to MAX_STACK_TRACE_BYTES`() {
        mockkConstructor(ReportAssembler::class)
        try {
            val huge = "Y".repeat(CrashReportCache.MAX_STACK_TRACE_BYTES + 10_000)
            every { anyConstructed<ReportAssembler>().buildReport(any()) } returns huge
            val cache = CrashReportCache(context)

            cache.saveReport(OutOfMemoryError("huge report"))

            assertTrue(traceFile.exists())
            assertTrue(traceFile.length() == CrashReportCache.MAX_STACK_TRACE_BYTES.toLong())
        } finally {
            unmockkConstructor(ReportAssembler::class)
        }
    }

    @Test
    fun `saveReport handles concurrent crash bursts without exceeding cap`() {
        mockkConstructor(ReportAssembler::class)
        try {
            every { anyConstructed<ReportAssembler>().buildReport(any()) } returns "Z".repeat(4 * 1024)
            val cache = CrashReportCache(context)
            val threads = 8
            val start = CountDownLatch(1)
            val done = CountDownLatch(threads)
            val pool = Executors.newFixedThreadPool(threads)
            try {
                repeat(threads) {
                    pool.execute {
                        start.await()
                        repeat(10) { cache.saveReport(OutOfMemoryError("concurrent")) }
                        done.countDown()
                    }
                }
                start.countDown()
                assertTrue(done.await(5, TimeUnit.SECONDS))
                assertTrue(traceFile.length() <= CrashReportCache.MAX_STACK_TRACE_BYTES)
            } finally {
                pool.shutdownNow()
            }
        } finally {
            unmockkConstructor(ReportAssembler::class)
        }
    }

    @Test
    fun `saveReport marks cache full after cap rejection and resets after loadAndDelete`() = runBlocking {
        mockkConstructor(ReportAssembler::class)
        try {
            every { anyConstructed<ReportAssembler>().buildReport(any()) } returns "A".repeat(40 * 1024)
            val cache = CrashReportCache(context)

            cache.saveReport(OutOfMemoryError("first"))
            cache.saveReport(OutOfMemoryError("second-overflows"))
            repeat(5) { cache.saveReport(OutOfMemoryError("storm-$it")) }

            verify(exactly = 2) { anyConstructed<ReportAssembler>().buildReport(any()) }

            cache.loadAndDelete()
            cache.saveReport(OutOfMemoryError("after-clear"))
            verify(exactly = 3) { anyConstructed<ReportAssembler>().buildReport(any()) }
        } finally {
            unmockkConstructor(ReportAssembler::class)
        }
    }

    @Test
    fun `truncateUtf8Bytes never splits multi-byte characters or surrogate pairs`() {
        val sample = "aé中😀b"
        val encoded = sample.toByteArray(Charsets.UTF_8)
        for (limit in 0..encoded.size) {
            val truncated = CrashReportCache.truncateUtf8Bytes(encoded, limit)
            assertTrue(truncated.size <= limit)
            val decoded = String(truncated, Charsets.UTF_8)
            assertFalse("limit=$limit produced replacement char: $decoded", decoded.contains('\uFFFD'))
            assertTrue(sample.startsWith(decoded))
            assertEquals(truncated.size, decoded.toByteArray(Charsets.UTF_8).size)
        }
    }
}
