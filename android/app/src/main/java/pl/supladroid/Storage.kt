package pl.supladroid

import android.content.Context
import android.os.StatFs
import android.text.format.Formatter
import java.io.File

/** Free space on the phone and what the server's data takes: the database and backups waiting here. */
class Space(val free: Long, val total: Long, val data: Long) {
    /** Below 1 GB or 5% of the storage, whichever is more. */
    val low get() = free < maxOf(LOW_BYTES, total / 20)

    // Non-breaking, so a narrow screen never splits "178 MB".
    fun text(context: Context): String = context.getString(R.string.space_value,
        Formatter.formatShortFileSize(context, free).replace(' ', '\u00A0'),
        Formatter.formatShortFileSize(context, data).replace(' ', '\u00A0'))

    companion object {
        const val LOW_BYTES = 1_000_000_000L
    }
}

object Storage {
    @Volatile private var data = 0L
    @Volatile private var dataAt = 0L

    fun read(paths: Paths): Space {
        val stat = StatFs(paths.files.absolutePath)
        // Walking the database folder takes a moment, and its size changes slowly.
        if (System.currentTimeMillis() - dataAt > 60_000L) {
            data = size(File(paths.prefix, "var/lib/mysql")) + size(File(paths.prefix, "var/lib/supladroid/backups")) +
                size(File(paths.prefix, "var/lib/supladroid/incoming")) +
                (paths.files.listFiles { f -> f.name.endsWith(".tar.gz") }?.sumOf { it.length() } ?: 0L)
            dataAt = System.currentTimeMillis()
        }
        return Space(stat.availableBytes, stat.totalBytes, data)
    }

    private fun size(file: File): Long =
        if (file.isDirectory) file.listFiles()?.sumOf { size(it) } ?: 0L else file.length()
}
