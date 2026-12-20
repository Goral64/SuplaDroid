package pl.supladroid

import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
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
    private const val ALERTS = "alerts"
    private const val READY_ID = 4

    class Release(val version: String, val apkUrl: String)

    @Volatile var available: Release? = null
        private set
    @Volatile var checking = false
        private set
    /** The last check could not reach GitHub. */
    @Volatile var failed = false
        private set

    fun lastChecked(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("checked", 0)

    /** The download, as the system download manager sees it: it goes on, and ends, also with the app closed. */
    enum class Download { NONE, RUNNING, READY, FAILED }

    /** How the download of the new version stands; the download manager keeps it, so a screen that went off
     *  or an app that was closed in between does not lose it. */
    fun download(context: Context): Download {
        val release = available ?: return Download.NONE
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString("download_version", null) != release.version) return Download.NONE
        return when (status(context, prefs.getLong("download_id", -1))) {
            DownloadManager.STATUS_SUCCESSFUL -> Download.READY
            DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PAUSED -> Download.RUNNING
            DownloadManager.STATUS_FAILED -> Download.FAILED
            else -> Download.NONE
        }
    }

    private fun status(context: Context, id: Long): Int = try {
        context.getSystemService(DownloadManager::class.java)
            .query(DownloadManager.Query().setFilterById(id)).use { c ->
                if (c.moveToFirst()) c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) else -1
            }
    } catch (_: Exception) {
        -1
    }

    /** The download manager says a download ended (UpdateReceiver, also with the app closed). */
    fun downloaded(context: Context, id: Long) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val version = prefs.getString("download_version", null) ?: return
        if (id != prefs.getLong("download_id", -1) || status(context, id) != DownloadManager.STATUS_SUCCESSFUL) return
        notifyReady(context, version)
        // Refused without a word when the app is not on the screen; the notification stays for that.
        install(context)
    }

    /** Opens the installer for the downloaded APK. Android lets an app do it only while it is on the screen. */
    fun install(context: Context) {
        val uri = readyUri(context) ?: return
        context.startActivity(installIntent(uri))
    }

    private fun readyUri(context: Context): Uri? {
        val id = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("download_id", -1)
        return try {
            context.getSystemService(DownloadManager::class.java).getUriForDownloadedFile(id)
        } catch (_: Exception) {
            null
        }
    }

    private fun installIntent(uri: Uri) = Intent(Intent.ACTION_INSTALL_PACKAGE)
        .setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    /** When the download ends with the screen off, Android does not let the installer open: this waits for a tap. */
    private fun notifyReady(context: Context, version: String) {
        val uri = readyUri(context) ?: return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel(ALERTS, context.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, READY_ID, installIntent(uri),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, ALERTS) else Notification.Builder(context)
        manager.notify(READY_ID, builder
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(context.getString(R.string.update_ready_title, version))
            .setContentText(context.getString(R.string.update_ready_tap))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build())
    }

    fun installedVersion(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"

    /** Looks at GitHub, at most every quarter of an hour unless [force]d, off the main thread; [done] runs on that thread. */
    fun checkNow(context: Context, force: Boolean = false, done: () -> Unit = {}) {
        if (checking) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // An APK downloaded earlier has done its job once this version runs: 100 MB back. One for a newer
        // version stays, it is still to be installed (or is being downloaded).
        val pending = prefs.getString("download_version", null)
        if (pending == null || !newer(pending, installedVersion(context))) {
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?.listFiles { f -> f.name.endsWith(".apk") }?.forEach { it.delete() }
            if (pending != null) prefs.edit().remove("download_version").remove("download_id").apply()
            context.getSystemService(NotificationManager::class.java).cancel(READY_ID)
        }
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

    /** Downloads with the system download manager, then opens the installer, or leaves a notification for it. */
    fun downloadAndInstall(context: Context, release: Release) {
        val app = context.applicationContext
        val name = "SuplaDroid-${release.version}.apk"
        val dir = app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        File(dir, name).delete()
        val dm = app.getSystemService(DownloadManager::class.java)
        val id = dm.enqueue(DownloadManager.Request(Uri.parse(release.apkUrl))
            .setTitle(name)
            .setMimeType("application/vnd.android.package-archive")
            .setDestinationInExternalFilesDir(app, Environment.DIRECTORY_DOWNLOADS, name))
        // commit, not apply: the download may end before a lazy write would land.
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("download_version", release.version).putLong("download_id", id).commit()
    }
}
