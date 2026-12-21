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

import android.content.Context
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.common.CrashReports
import java.io.FileInputStream
import java.io.InputStreamReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.FileNotFoundException

private const val STACK_TRACE_FILENAME = "stack.trace"
private const val SEPARATOR = "\n\n"
private const val SEPARATOR_BYTES_LENGTH = 2

class CrashReportCache(
    val appContext: Context,
) {
    private val lock = Any()

    @Volatile
    private var isFull = false

    private fun outputStream() = appContext.openFileOutput(STACK_TRACE_FILENAME, Context.MODE_PRIVATE)

    private fun deleteReport() = appContext.deleteFile(STACK_TRACE_FILENAME)

    private fun inputStreamOrNull(): FileInputStream? = try {
        appContext.openFileInput(STACK_TRACE_FILENAME)
    } catch (_: FileNotFoundException) {
        null
    }

    private fun existingReportLength(): Long = runCatching {
        appContext.getFileStreamPath(STACK_TRACE_FILENAME)?.length() ?: 0L
    }.getOrDefault(0L)

    private fun writeBytes(bytes: ByteArray) {
        outputStream().use { it.write(bytes) }
    }

    fun saveReport(e: Throwable) {
        if (isFull || CrashReports.isJunkReport(e)) return
        synchronized(lock) {
            if (isFull) return
            try {
                val existingSize = existingReportLength()
                if (existingSize >= MAX_STACK_TRACE_BYTES) {
                    isFull = true
                    return
                }
                val report = ReportAssembler().buildReport(e)
                appendOrWriteReport(existingSize, report)
            } catch (reportError: Throwable) {
                AmberLog.e("CrashReportCache", "Could not save the crash report", reportError)
            }
        }
    }

    private fun appendOrWriteReport(existingSize: Long, report: String) {
        val reportBytes = report.toByteArray(Charsets.UTF_8)
        if (existingSize > 0L) {
            if (existingSize + SEPARATOR_BYTES_LENGTH + reportBytes.size > MAX_STACK_TRACE_BYTES) {
                isFull = true
                return
            }
            val existing = inputStreamOrNull()?.use { inStream -> InputStreamReader(inStream, Charsets.UTF_8).use { it.readText() } }
            if (!existing.isNullOrBlank()) {
                val combinedBytes = "$existing$SEPARATOR$report".toByteArray(Charsets.UTF_8)
                if (combinedBytes.size > MAX_STACK_TRACE_BYTES) {
                    isFull = true
                } else {
                    writeBytes(combinedBytes)
                    if (combinedBytes.size >= MAX_STACK_TRACE_BYTES) isFull = true
                }
                return
            }
        }
        val boundedBytes = truncateUtf8Bytes(reportBytes, MAX_STACK_TRACE_BYTES)
        writeBytes(boundedBytes)
        if (boundedBytes.size >= MAX_STACK_TRACE_BYTES) isFull = true
    }

    suspend fun loadAndDelete(): String? = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val stack =
                inputStreamOrNull()?.use { inStream ->
                    InputStreamReader(inStream, Charsets.UTF_8).use { reader ->
                        reader.readText()
                    }
                }
            deleteReport()
            isFull = false
            stack
        }
    }

    companion object {
        internal const val MAX_STACK_TRACE_BYTES = 64 * 1024

        internal fun truncateUtf8Bytes(encoded: ByteArray, maxBytes: Int): ByteArray {
            if (maxBytes <= 0) return ByteArray(0)
            if (encoded.size <= maxBytes) return encoded
            var end = maxBytes
            while (end > 0 && (encoded[end].toInt() and 0xC0) == 0x80) {
                end--
            }
            return encoded.copyOf(end)
        }
    }
}
