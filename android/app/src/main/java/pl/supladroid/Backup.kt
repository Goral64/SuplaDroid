package pl.supladroid

import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.zip.GZIPInputStream

/** What the first file of a backup (manifest.json) says about it. */
class BackupInfo(val fromSuplaOs: Boolean, val account: String?, val created: String?)

object Backup {
    /**
     * Reads manifest.json, the first entry of a SuplaDroid or SuplaOS backup (.tar.gz).
     * Returns null for anything else, including encrypted SuplaOS backups.
     */
    fun read(file: File): BackupInfo? = try {
        file.inputStream().use { read(it) }
    } catch (_: Exception) {
        null
    }

    private fun read(raw: InputStream): BackupInfo? {
        val tar = GZIPInputStream(raw.buffered())
        val header = ByteArray(512)
        if (tar.readNBytesCompat(header) < 512) return null
        val name = String(header, 0, 100, Charsets.UTF_8).trimEnd('\u0000').removePrefix("./")
        if (name != "manifest.json") return null
        val size = String(header, 124, 12, Charsets.US_ASCII).trim('\u0000', ' ').toLong(8).toInt()
        if (size <= 0 || size > 64 * 1024) return null
        val body = ByteArray(size)
        if (tar.readNBytesCompat(body) < size) return null
        val json = JSONObject(String(body, Charsets.UTF_8))
        if (json.optInt("format") != 1) return null
        val ours = json.optString("app") == "supladroid"
        val addons = json.optJSONArray("addons")
        val hasCloud = addons != null && (0 until addons.length()).any { addons.optString(it) == "supla" }
        if (!ours && !hasCloud) return null
        return BackupInfo(!ours, json.optString("account").ifEmpty { null },
            json.optString("created").take(10).ifEmpty { null })
    }

    private fun InputStream.readNBytesCompat(buffer: ByteArray): Int {
        var n = 0
        while (n < buffer.size) {
            val r = read(buffer, n, buffer.size - n)
            if (r < 0) break
            n += r
        }
        return n
    }
}
