package com.greenart7c3.nostrsigner.cli

import com.vitorpamplona.quartz.utils.Log
import com.vitorpamplona.quartz.utils.LogLevel
import com.vitorpamplona.quartz.utils.LogSink
import java.io.PrintStream

object QuartzLogs {
    fun install(
        err: PrintStream,
        verbose: Boolean,
    ) {
        Log.minLevel = if (verbose) LogLevel.DEBUG else LogLevel.ERROR
        Log.sink = object : LogSink {
            override fun log(
                level: LogLevel,
                tag: String,
                message: String,
                throwable: Throwable?,
            ) {
                val text = message.ifBlank { throwable?.message ?: "" }
                err.println("$level $tag: $text")
            }
        }
    }
}
