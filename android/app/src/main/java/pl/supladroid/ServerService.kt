package pl.supladroid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.Network
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.os.IBinder
import android.os.PowerManager
import android.os.StatFs
import java.io.File
import java.net.Inet4Address
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Timer
import kotlin.concurrent.fixedRateTimer

/** Keeps the SUPLA server running: unpacks the programs, sets them up and starts them with suplad. */
class ServerService : Service() {
    companion object {
        const val ACTION_START = "pl.supladroid.START"
        const val ACTION_STOP = "pl.supladroid.STOP"
        const val EXTRA_EMAIL = "email"
        const val EXTRA_PASSWORD = "password"
        /** A backup file to set up from, instead of a new account. */
        const val EXTRA_RESTORE = "restore"
        const val EXTRA_BOOT = "boot"
        /** What started the server, for the reports: setup, restore, update, boot, open or button. */
        const val EXTRA_REASON = "reason"

        /** When the server came up, and whether a phone restart started it: for the reports. */
        @Volatile var startedAt = 0L
        @Volatile var bootStart = false
        /** One of the [EXTRA_REASON] values, or "system" when Android closed the app and brought it back. */
        @Volatile var startReason: String? = null
        /** A backup is being restored over a working server (from "More"), and how the last one went. */
        @Volatile var restoring = false
        @Volatile var restoreNote = 0
        private const val CHANNEL = "server"
        private const val NOTIFICATION_ID = 1
        private const val ALERTS = "alerts"
        private const val SPACE_ID = 2
        private const val CHARGER_ID = 3
        private const val PREFS = "server"
        // Mobile data and VPN interfaces: their addresses are not reachable from the home network.
        private val MOBILE_INTERFACE = Regex("^(rmnet|ccmni|pdp|v4-|clat|dummy|tun|ppp|seth|radio|epdg|umts).*")

        enum class State { STOPPED, STARTING, RUNNING, FAILED, STOPPING }

        /** The phone address shown to the user; suplad follows address changes on its own. Also asked
         *  by the screen while the server is stopped. */
        fun localAddress(context: Context): String? {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val active = cm.activeNetwork
            val caps = active?.let { cm.getNetworkCapabilities(it) }
            if (caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) {
                val props: LinkProperties? = cm.getLinkProperties(active)
                props?.linkAddresses?.map { it.address }
                    ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.let { return it.hostAddress }
            }
            // With the phone's own hotspot on, the active network is mobile data, whose address nobody
            // at home can reach. The hotspot is a local interface of its own (ap0, swlan0, wlan1...).
            // Apps like NetShare make a Wi-Fi Direct group instead (p2p0, p2p-wlan0-0): taken last.
            return try {
                java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                    .filter { it.isUp && !it.isLoopback && !MOBILE_INTERFACE.matches(it.name) }
                    .sortedBy { it.name.startsWith("p2p") }
                    .flatMap { it.inetAddresses.toList() }
                    .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
            } catch (_: Exception) {
                null
            }
        }

        /** What the screen shows; the service runs in the same process. */
        @Volatile var state = State.STOPPED
            private set
        @Volatile var address: String? = null
            private set
    }

    private lateinit var paths: Paths
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    @Volatile private var busy = false
    @Volatile private var running = false
    @Volatile private var stopping = false
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var readingsTimer: Timer? = null
    private var lastBattery = ""

    // Android tells about every percent and every plug in or out: pass it on at once, so the Cloud
    // does not lag behind by up to a minute (the timer still covers temperature and free space).
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val now = "${intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)}/${intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)}"
            if (now == lastBattery) return
            lastBattery = now
            try {
                writePhoneReadings()
            } catch (e: Exception) {
                log("Phone readings: $e")
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        paths = Paths(this)
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
            val alerts = NotificationChannel(ALERTS, getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_DEFAULT)
            getSystemService(NotificationManager::class.java).createNotificationChannel(alerts)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stop()
            else -> {
                bootStart = intent?.getBooleanExtra(EXTRA_BOOT, false) ?: false
                // START_STICKY: after closing the app Android starts the service again without an intent.
                startReason = if (intent == null) "system" else intent.getStringExtra(EXTRA_REASON) ?: "other"
                start(intent?.getStringExtra(EXTRA_EMAIL), intent?.getStringExtra(EXTRA_PASSWORD),
                    intent?.getStringExtra(EXTRA_RESTORE))
            }
        }
        return START_STICKY
    }

    private fun start(email: String?, password: String?, restore: String?) {
        paths.stoppedByUser.delete()
        stopping = false
        state = State.STARTING
        startForeground(NOTIFICATION_ID, notification(getString(R.string.state_starting)))
        acquireLocks()
        if (busy) return
        busy = true
        Thread {
            try {
                val updated = Bootstrap.install(this, paths, ::log)
                val setup = !paths.configured
                val setupFrom = System.currentTimeMillis()
                val kind = if (restore == null) null
                    else Backup.read(File(restore))?.let { if (it.fromSuplaOs) "suplaos" else "supladroid" }
                var rc = 0
                if (paths.configured && restore != null) {
                    replaceFrom(File(restore))
                } else if (!paths.configured && restore != null) {
                    rc = Shell.suplad(paths, listOf("restore", restore), ::log)
                    if (rc == 0) File(restore).delete()
                } else if (!paths.configured) {
                    if (email.isNullOrEmpty() || password.isNullOrEmpty()) {
                        log("Enter the e-mail and password for the SUPLA account first.")
                        fail()
                        return@Thread
                    }
                    rc = Shell.suplad(paths, "setup", ::log,
                        mapOf("SUPLADROID_EMAIL" to email, "SUPLADROID_PASSWORD" to password))
                }
                if (rc == 0) {
                    writePhoneReadings()
                    rc = Shell.suplad(paths, "start", ::log)
                }
                running = rc == 0
                startedAt = if (running) System.currentTimeMillis() else 0L
                if (setup || !running) report(setup, setupFrom, kind)
                else if (updated) reportUpdate()
                if (running) getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString("version", Updater.installedVersion(this)).apply()
                if (running) {
                    startReadings()
                    watchNetwork()
                    updateState()
                } else fail()
            } catch (e: Exception) {
                log("Error: $e")
                fail()
            } finally {
                busy = false
            }
        }.start()
    }

    private fun stop() {
        paths.stoppedByUser.writeText("")
        stopping = true
        state = State.STOPPING
        Thread {
            // Let a start in progress finish first, or it would bring the services back up.
            while (busy) Thread.sleep(500)
            try {
                if (Bootstrap.isInstalled(paths)) Shell.suplad(paths, "stop", ::log)
            } catch (e: Exception) {
                log("Error: $e")
            }
            running = false
            readingsTimer?.cancel()
            readingsTimer = null
            try {
                unregisterReceiver(batteryReceiver)
            } catch (_: IllegalArgumentException) {
            }
            networkCallback?.let { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) }
            networkCallback = null
            releaseLocks()
            state = State.STOPPED
            stopForeground(Service.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }.start()
    }

    /** The server did not come up: say so, but do not keep the phone awake for nothing. */
    private fun fail() {
        running = false
        releaseLocks()
        if (stopping) return
        state = State.FAILED
        stopForeground(Service.STOP_FOREGROUND_DETACH)
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, notification(getString(R.string.state_failed), ongoing = false))
        stopSelf()
    }

    private fun acquireLocks() {
        if (wakeLock == null) {
            wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "supladroid:server").apply { acquire() }
        }
        if (wifiLock == null) {
            @Suppress("DEPRECATION")
            wifiLock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "supladroid:server").apply { acquire() }
        }
    }

    private fun releaseLocks() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wifiLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        wifiLock = null
    }

    @Volatile private var lastStage: String? = null

    /** Restores a backup over a working server. The current state is saved first and comes back when the
     *  restore fails half way; the server then starts with whatever is in place. */
    private fun replaceFrom(file: File) {
        val before = File(filesDir, "before-restore.tar.gz")
        restoring = true
        restoreNote = 0
        try {
            log("Restoring a backup; saving the current state first...")
            Shell.suplad(paths, "stop", ::log)
            before.delete()
            if (Shell.suplad(paths, listOf("backup", before.absolutePath), ::log) != 0 || !before.exists()) {
                log("Could not save the current state, so nothing was restored.")
                restoreNote = R.string.restore_kept
                return
            }
            restoreNote = when {
                Shell.suplad(paths, listOf("restore", file.absolutePath, "--force"), ::log) == 0 -> R.string.restore_done
                // Refused before anything was touched (say, a backup from a newer Cloud).
                paths.configured -> R.string.restore_kept
                else -> {
                    log("The restore failed, bringing back the previous state...")
                    if (Shell.suplad(paths, listOf("restore", before.absolutePath, "--force"), ::log) == 0)
                        R.string.restore_back else R.string.restore_lost
                }
            }
            // Kept only while it may still be needed: when even going back failed.
            if (restoreNote != R.string.restore_lost) before.delete()
        } finally {
            file.delete()
            restoring = false
        }
    }

    /** After an update: from which version, with the minutes since the install. "start" in every report says
     *  whether the server came up by itself or only when the app was opened (some phones never tell the app
     *  it was replaced). */
    private fun reportUpdate() {
        @Suppress("DEPRECATION")
        val installed = packageManager.getPackageInfo(packageName, 0).lastUpdateTime
        val extra = mapOf(
            "from" to getSharedPreferences(PREFS, MODE_PRIVATE).getString("version", null),
            "start_minutes" to ((System.currentTimeMillis() - installed) / 60_000).toInt())
        Thread { Reports.send(this, paths, "updated", extra) }.start()
    }

    private fun report(setup: Boolean, from: Long, restore: String?) {
        val seconds = ((System.currentTimeMillis() - from) / 1000).toInt()
        val ok = running
        Thread {
            if (ok) Reports.send(this, paths, "setup_done", mapOf("setup_seconds" to seconds, "restore" to restore))
            else Reports.send(this, paths, if (setup) "setup_failed" else "start_failed", mapOf(
                "setup_seconds" to seconds, "restore" to restore,
                "setup_stage" to lastStage?.let { Reports.scrub(it) }, "log" to Reports.logTail(paths)))
        }.start()
    }

    private fun log(line: String) {
        if (line.startsWith("suplad: ")) lastStage = line.removePrefix("suplad: ")
        val time = SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date())
        synchronized(this) { paths.appLog.appendText("$time $line\n") }
    }

    private fun startReadings() {
        if (readingsTimer != null) return
        lastBattery = ""
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        readingsTimer = fixedRateTimer("phone-readings", daemon = true, initialDelay = 60_000L, period = 60_000L) {
            try {
                // Turning the hotspot on or off does not change the default network, so look again.
                updateState()
                writePhoneReadings()
                checkSpace()
                checkCharger()
            } catch (e: Exception) {
                log("Phone readings: $e")
            }
            Reports.sendDaily(this@ServerService, paths)
        }
    }

    /** One notification when the phone runs short of space, the next only after it had room again. */
    private fun checkSpace() {
        val space = Storage.read(paths)
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val warned = prefs.getBoolean("space_warned", false)
        if (space.low == warned) return
        prefs.edit().putBoolean("space_warned", space.low).apply()
        val manager = getSystemService(NotificationManager::class.java)
        if (!space.low) {
            manager.cancel(SPACE_ID)
            return
        }
        log("Low on space: ${space.text(this)}")
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val text = getString(R.string.space_low)
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, ALERTS) else Notification.Builder(this)
        manager.notify(SPACE_ID, builder
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(getString(R.string.space_low_title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build())
    }

    /** One notification when the phone does not charge with the socket on; it goes once the battery rises. */
    private fun checkCharger() {
        val stuck = paths.chargerStuck.exists()
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        if (stuck == prefs.getBoolean("charger_warned", false)) return
        prefs.edit().putBoolean("charger_warned", stuck).apply()
        val manager = getSystemService(NotificationManager::class.java)
        if (!stuck) {
            manager.cancel(CHARGER_ID)
            return
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val text = getString(R.string.charger_stuck)
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, ALERTS) else Notification.Builder(this)
        manager.notify(CHARGER_ID, builder
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(getString(R.string.charger_stuck_title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build())
    }

    /** Battery and storage for the phone device; written whole and renamed, so it is never read half done. */
    private fun writePhoneReadings() {
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val plugged = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val temp = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0
        val free = StatFs(paths.files.absolutePath).availableBytes / 1e9
        val json = String.format(Locale.ROOT,
            "{\"battery\": %d, \"charging\": %d, \"battery_temp\": %.1f, \"free_storage\": %.1f}\n",
            if (level >= 0 && scale > 0) level * 100 / scale else 0, if (plugged) 1 else 0, temp, free)
        paths.phoneJson.parentFile!!.mkdirs()
        val tmp = File(paths.phoneJson.path + ".tmp")
        tmp.writeText(json)
        tmp.renameTo(paths.phoneJson)
    }

    private fun updateState() {
        if (!running || stopping) return
        val ip = localAddress(this)
        // suplad takes the address from here: newer Androids hide the network from programs.
        try {
            File(paths.phoneJson.parentFile, "address").writeText((ip ?: "") + "\n")
            // The name from Settings → About phone, for the panel: programs only see the model.
            val name = Settings.Global.getString(contentResolver, "device_name") ?: "${Build.MANUFACTURER} ${Build.MODEL}"
            File(paths.phoneJson.parentFile, "name").writeText(name + "\n")
        } catch (_: Exception) {
        }
        address = ip
        state = State.RUNNING
        update(if (ip != null) getString(R.string.state_running_at, ip) else getString(R.string.state_running_no_network))
    }

    private fun watchNetwork() {
        if (networkCallback != null) return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = updateState()
            override fun onLost(network: Network) = updateState()
        }
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(callback)
        networkCallback = callback
    }

    private fun update(text: String) {
        if (stopping) return
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
    }

    private fun notification(text: String, ongoing: Boolean = true): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        return builder
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOngoing(ongoing)
            .build()
    }
}
