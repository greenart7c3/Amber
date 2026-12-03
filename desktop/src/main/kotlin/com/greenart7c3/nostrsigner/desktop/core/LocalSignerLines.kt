package com.greenart7c3.nostrsigner.desktop.core

import java.io.ByteArrayOutputStream
import java.io.InputStream

internal object LocalSignerLines {
    class LineTooLongException : Exception()

    fun next(input: InputStream): String? {
        val buffer = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (buffer.size() == 0) null else buffer.toString(Charsets.UTF_8)
            if (b == '\n'.code) return buffer.toString(Charsets.UTF_8).trimEnd('\r')
            if (buffer.size() >= LocalSignerProtocol.MAX_LINE_BYTES) throw LineTooLongException()
            buffer.write(b)
        }
    }
}
