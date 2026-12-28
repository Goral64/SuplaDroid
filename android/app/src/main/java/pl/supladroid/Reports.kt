package pl.supladroid

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Anonymous reports, only when the user turns them on. They say which phones SuplaDroid runs on and
 * where it trips up. [build] is the whole report: the app shows exactly this before anything is sent.
 * Never sent: the e-mail, passwords, IP addresses, device names or GUIDs.
 */
object Reports {
    const val URL = "https://supladroid.goral64.pl/reports"
    private const val PREFS = "reports"
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)

    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("enabled", on).apply()
    }

    /** A random number for this installation, so reports from one phone can be told apart. */
    fun id(context: Context): String {
        val prefs = prefs(context)
        return prefs.getString("id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("id", it).apply() }
    }

    fun newId(context: Context) {
        prefs(context).edit().putString("id", UUID.randomUUID().toString()).apply()
    }

    fun lastSent(context: Context): Long = prefs(context).getLong("sent", 0)

    /** The report as it would go out now. Runs suplad, so not on the main thread. */
    fun build(context: Context, paths: Paths, event: String, extra: Map<String, Any?> = emptyMap()): JSONObject {
        val json = JSONObject()
        json.put("schema", 1)
        json.put("id", id(context))
        json.put("event", event)
        json.put("app", Updater.installedVersion(context))
        json.put("android", Build.VERSION.RELEASE)
        json.put("sdk", Build.VERSION.SDK_INT)
        json.put("maker", Build.MANUFACTURER)
        json.put("model", Build.MODEL)
        json.put("abi", Build.SUPPORTED_ABIS.firstOrNull() ?: "")
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        json.put("ram_mb", (memory.totalMem / 1_048_576).toInt())
        json.put("free_mb", (StatFs(paths.files.absolutePath).availableBytes / 1_048_576).toInt())
        json.put("battery_exempt", context.getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(context.packageName))
        json.put("boot_start", ServerService.bootStart)
        ServerService.startReason?.let { json.put("start", it) }
        if (ServerService.startedAt > 0) json.put("uptime_h", ((System.currentTimeMillis() - ServerService.startedAt) / 3_600_000).toInt())
        if (paths.configured) {
            val out = StringBuilder()
            try {
                Shell.suplad(paths, "_report", { out.append(it) })
                val server = JSONObject(out.toString())
                for (key in server.keys()) json.put(key, server.get(key))
            } catch (_: Exception) {
            }
        }
        for ((key, value) in extra) if (value != null) json.put(key, value)
        return json
    }

    /** The last lines of the app log, for a failed setup, without addresses and e-mails. */
    fun logTail(paths: Paths): String = try {
        paths.appLog.readLines().filter { it.isNotBlank() && !it.contains("Account") }.takeLast(30)
            .joinToString("\n") { scrub(it) }
    } catch (_: Exception) {
        ""
    }

    fun scrub(line: String): String = line
        .replace(Regex("""[\w.+-]+@[\w-]+(\.[\w-]+)+"""), "<e-mail>")
        .replace(Regex("""\b\d{1,3}(\.\d{1,3}){3}\b"""), "<ip>")
        .replace(Regex("""\b[0-9A-Fa-f]{8,}\b"""), "<hex>")

    /** Sends when reports are on. Off the main thread; a failure is simply tried again next time. */
    fun send(context: Context, paths: Paths, event: String, extra: Map<String, Any?> = emptyMap()) {
        if (!enabled(context)) return
        try {
            val body = build(context, paths, event, extra).toString().toByteArray()
            val conn = URL(URL).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("User-Agent", "SuplaDroid")
            conn.outputStream.use { it.write(body) }
            if (conn.responseCode == 200) prefs(context).edit().putLong("sent", System.currentTimeMillis()).apply()
            conn.disconnect()
        } catch (_: Exception) {
        }
    }

    /** Once a day while the server runs. The first one a day after reports were seen on, not right away:
     *  sent at the start it always said 0 hours of running. */
    fun sendDaily(context: Context, paths: Paths) {
        if (!enabled(context)) return
        val now = System.currentTimeMillis()
        var since = lastSent(context)
        if (since == 0L) {
            since = prefs(context).getLong("daily_from", 0)
            if (since == 0L) {
                prefs(context).edit().putLong("daily_from", now).apply()
                return
            }
        }
        if (now - since >= DAY_MS) send(context, paths, "daily")
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
