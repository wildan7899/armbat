package dev.armbat

import java.io.File
import java.io.RandomAccessFile

internal data class LogExcerpt(val text: String, val truncated: Boolean)

/** Reads the latest bytes without loading the full log file into memory. */
internal fun readLogTail(file: File, maxBytes: Int = 32 * 1024): LogExcerpt {
    require(maxBytes > 0)
    return RandomAccessFile(file, "r").use { input ->
        val length = input.length()
        val offset = (length - maxBytes).coerceAtLeast(0L)
        if (offset > 0) input.seek(offset - 1)
        val startsMidLine = offset > 0 && input.read() != '\n'.code
        val bytes = ByteArray((length - offset).toInt())
        input.readFully(bytes)
        val start = if (startsMidLine) {
            val newline = bytes.indexOf('\n'.code.toByte())
            if (newline in 0 until bytes.lastIndex) {
                newline + 1
            } else {
                // One long line: keep its tail, but don't start in the middle of a UTF-8 character.
                bytes.indexOfFirst { (it.toInt() and 0xc0) != 0x80 }
                    .let { if (it < 0) bytes.size else it }
            }
        } else {
            0
        }
        LogExcerpt(String(bytes, start, bytes.size - start, Charsets.UTF_8), offset > 0)
    }
}
