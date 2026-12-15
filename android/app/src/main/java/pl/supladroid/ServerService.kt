package pl.supladroid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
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
        private const val CHANNEL = "server"
        private const val NOTIFICATION_ID = 1

        enum class State { STOPPED, STARTING, RUNNING, FAILED, STOPPING }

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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        paths = Paths(this)
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stop()
            else -> start(intent?.getStringExtra(EXTRA_EMAIL), intent?.getStringExtra(EXTRA_PASSWORD),
                intent?.getStringExtra(EXTRA_RESTORE))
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
                Bootstrap.install(this, paths, ::log)
                var rc = 0
                if (!paths.configured && restore != null) {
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

    private fun log(line: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date())
        synchronized(this) { paths.appLog.appendText("$time $line\n") }
    }

    private fun startReadings() {
        if (readingsTimer != null) return
        readingsTimer = fixedRateTimer("phone-readings", daemon = true, initialDelay = 60_000L, period = 60_000L) {
            try {
                writePhoneReadings()
            } catch (e: Exception) {
                log("Phone readings: $e")
            }
        }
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

    /** The phone address shown to the user; suplad follows address changes on its own. */
    private fun localAddress(): String? {
        val cm = getSystemService(ConnectivityManager::class.java)
        val props: LinkProperties = cm.getLinkProperties(cm.activeNetwork) ?: return null
        return props.linkAddresses.map { it.address }.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
    }

    private fun updateState() {
        if (!running || stopping) return
        val ip = localAddress()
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
