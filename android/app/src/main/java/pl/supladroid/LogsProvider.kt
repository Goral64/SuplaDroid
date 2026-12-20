package pl.supladroid

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/** Hands the packed logs to the app the user shares them with (e-mail, a messenger, a drive), and nothing else. */
class LogsProvider : ContentProvider() {
    companion object {
        const val AUTHORITY = "pl.supladroid.logs"
        private val NAME = Regex("""supladroid-logs-[0-9-]+\.tar\.gz""")

        fun uri(file: File): Uri = Uri.parse("content://$AUTHORITY/${file.name}")
    }

    private fun file(uri: Uri): File {
        val name = uri.lastPathSegment ?: throw FileNotFoundException()
        if (!NAME.matches(name)) throw FileNotFoundException(name)
        val file = File(Paths(context!!).prefix, "var/lib/supladroid/backups/$name")
        if (!file.isFile) throw FileNotFoundException(name)
        return file
    }

    override fun onCreate() = true

    override fun getType(uri: Uri) = "application/gzip"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor {
        val file = file(uri)
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns, 1).apply {
            addRow(columns.map { if (it == OpenableColumns.SIZE) file.length() else if (it == OpenableColumns.DISPLAY_NAME) file.name else null })
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}
