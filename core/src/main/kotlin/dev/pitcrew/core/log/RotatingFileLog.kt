package dev.pitcrew.core.log

import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A [LogSink] that appends timestamped lines to `pitcrew.log` in [directory] and keeps one older file,
 * `pitcrew.log.1`: when the current file would pass [maxBytes] it becomes `pitcrew.log.1` (replacing the old one)
 * and a new file starts. So at most about `2 * maxBytes` of history stays on disk.
 *
 * It exists for debug builds, where logcat's small ring buffer loses the evidence of a drive before anyone looks.
 * It is plain `java.io`, so it runs in `core`. Every failure is swallowed: a full disk must not stop the app.
 *
 * @param clock epoch milliseconds, replaceable in tests.
 */
public class RotatingFileLog(
    public val directory: File,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val clock: () -> Long = System::currentTimeMillis,
) : LogSink {
    private val lock = Any()
    private val current = File(directory, FILE_NAME)
    private val older = File(directory, "$FILE_NAME.1")
    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT)
    private var written = -1L

    init {
        require(maxBytes > 0) { "maxBytes must be positive" }
    }

    override fun write(priority: Int, tag: String, message: String) {
        val now = clock()
        synchronized(lock) {
            try {
                val line = buildString {
                    append(stamp.format(Date(now)))
                    append(' ').append(letter(priority)).append(' ').append(tag).append(": ")
                    append(message.replace('\n', '\u23CE')) // one record per line, so the file is easy to grep and sort
                    append('\n')
                }
                val bytes = line.toByteArray(Charsets.UTF_8)
                directory.mkdirs()
                if (written < 0) written = if (current.isFile) current.length() else 0L
                if (written > 0 && written + bytes.size > maxBytes) rotate()
                current.appendBytes(bytes)
                written += bytes.size
            } catch (_: IOException) {
                // Nothing sensible to do about a log that cannot be written.
            } catch (_: SecurityException) {
            }
        }
    }

    /** The files that hold the log, oldest first, for reading or pulling. */
    public fun files(): List<File> = listOf(older, current).filter { it.isFile }

    private fun rotate() {
        older.delete()
        if (!current.renameTo(older)) current.delete()
        written = 0L
    }

    private fun letter(priority: Int): Char = when (priority) {
        3 -> 'D'
        4 -> 'I'
        5 -> 'W'
        6 -> 'E'
        else -> '?'
    }

    public companion object {
        public const val FILE_NAME: String = "pitcrew.log"

        /** 2 MB per file, two files. */
        public const val DEFAULT_MAX_BYTES: Long = 2L * 1024 * 1024
    }
}
