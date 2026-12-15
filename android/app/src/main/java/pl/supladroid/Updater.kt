package pl.supladroid

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Environment
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * New versions come from GitHub releases. The app looks for one now and then, downloads the APK
 * and hands it to the system installer; the data stays, as with any app update.
 */
object Updater {
    private const val LATEST = "https://api.github.com/repos/Goral64/SuplaDroid/releases/latest"
    private const val PREFS = "updates"
    // Opening the app looks again after a quarter of an hour; GitHub allows 60 questions an hour.
    private const val CHECK_EVERY_MS = 15 * 60 * 1000L

    class Release(val version: String, val apkUrl: String)

    @Volatile var available: Release? = null
        private set
    @Volatile var downloading = false
        private set
    @Volatile var checking = false
        private set
    /** The last check could not reach GitHub. */
    @Volatile var failed = false
        private set

    fun lastChecked(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("checked", 0)

    fun installedVersion(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"

    /** Looks at GitHub, at most every quarter of an hour unless [force]d, off the main thread; [done] runs on that thread. */
    fun checkNow(context: Context, force: Boolean = false, done: () -> Unit = {}) {
        if (checking) return
        // An APK downloaded earlier has done its job once the app runs again: 100 MB back.
        if (!downloading) context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?.listFiles { f -> f.name.endsWith(".apk") }?.forEach { it.delete() }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("checked", 0) < CHECK_EVERY_MS) {
            prefs.getString("version", null)?.let { v ->
                val url = prefs.getString("url", null)
                if (url != null && newer(v, installedVersion(context))) available = Release(v, url)
            }
            done()
            return
        }
        checking = true
        Thread {
            try {
                val conn = URL(LATEST).openConnection() as HttpURLConnection
                conn.connectTimeout = 15_000
                conn.readTimeout = 15_000
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("User-Agent", "SuplaDroid")
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val version = json.getString("tag_name").removePrefix("v")
                val assets = json.getJSONArray("assets")
                val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                    .firstOrNull { it.getString("name").endsWith(".apk") }
                if (apk != null) {
                    val url = apk.getString("browser_download_url")
                    prefs.edit().putLong("checked", now).putString("version", version).putString("url", url).apply()
                    available = if (newer(version, installedVersion(context))) Release(version, url) else null
                } else {
                    prefs.edit().putLong("checked", now).apply()
                }
                failed = false
            } catch (_: Exception) {
                // No internet or GitHub not answering: try again next time.
                failed = true
            }
            checking = false
            done()
        }.start()
    }

    fun newer(a: String, b: String): Boolean {
        val x = a.split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val y = b.split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    /** Downloads with the system download manager, then opens the installer. */
    fun downloadAndInstall(context: Context, release: Release, failed: () -> Unit) {
        val app = context.applicationContext
        val name = "SuplaDroid-${release.version}.apk"
        val dir = app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        File(dir, name).delete()
        val dm = app.getSystemService(DownloadManager::class.java)
        val id = dm.enqueue(DownloadManager.Request(Uri.parse(release.apkUrl))
            .setTitle(name)
            .setMimeType("application/vnd.android.package-archive")
            .setDestinationInExternalFilesDir(app, Environment.DIRECTORY_DOWNLOADS, name))
        downloading = true
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1) != id) return
                app.unregisterReceiver(this)
                downloading = false
                val uri = dm.getUriForDownloadedFile(id)
                if (uri == null) {
                    failed()
                    return
                }
                app.startActivity(Intent(Intent.ACTION_INSTALL_PACKAGE)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE))
    }
}
