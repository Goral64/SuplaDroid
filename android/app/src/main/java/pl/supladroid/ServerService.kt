package pl.supladroid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import java.net.Inet4Address
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Keeps the SUPLA server running: unpacks the programs, sets them up and starts them with suplad. */
class ServerService : Service() {
    companion object {
        const val ACTION_START = "pl.supladroid.START"
        const val ACTION_STOP = "pl.supladroid.STOP"
        const val EXTRA_EMAIL = "email"
        const val EXTRA_PASSWORD = "password"
        private const val CHANNEL = "server"
        private const val NOTIFICATION_ID = 1
    }

    private lateinit var paths: Paths
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    @Volatile private var busy = false
    @Volatile private var running = false
    @Volatile private var stopping = false
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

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
            else -> start(intent?.getStringExtra(EXTRA_EMAIL), intent?.getStringExtra(EXTRA_PASSWORD))
        }
        return START_STICKY
    }

    private fun start(email: String?, password: String?) {
        paths.stoppedByUser.delete()
        stopping = false
        startForeground(NOTIFICATION_ID, notification(getString(R.string.state_starting)))
        acquireLocks()
        if (busy) return
        busy = true
        Thread {
            try {
                Bootstrap.install(this, paths, ::log)
                var rc = 0
                if (!paths.configured) {
                    if (email.isNullOrEmpty() || password.isNullOrEmpty()) {
                        log("Enter the e-mail and password for the SUPLA account first.")
                        fail()
                        return@Thread
                    }
                    rc = Shell.suplad(paths, "setup", ::log,
                        mapOf("SUPLADROID_EMAIL" to email, "SUPLADROID_PASSWORD" to password))
                }
                if (rc == 0) rc = Shell.suplad(paths, "start", ::log)
                running = rc == 0
                if (running) {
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
        Thread {
            // Let a start in progress finish first, or it would bring the services back up.
            while (busy) Thread.sleep(500)
            try {
                if (Bootstrap.isInstalled(paths)) Shell.suplad(paths, "stop", ::log)
            } catch (e: Exception) {
                log("Error: $e")
            }
            running = false
            networkCallback?.let { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) }
            networkCallback = null
            releaseLocks()
            stopForeground(Service.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }.start()
    }

    /** The server did not come up: say so, but do not keep the phone awake for nothing. */
    private fun fail() {
        running = false
        releaseLocks()
        if (stopping) return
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

    /** The phone address shown to the user; suplad follows address changes on its own. */
    private fun localAddress(): String? {
        val cm = getSystemService(ConnectivityManager::class.java)
        val props: LinkProperties = cm.getLinkProperties(cm.activeNetwork) ?: return null
        return props.linkAddresses.map { it.address }.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
    }

    private fun updateState() {
        if (!running) return
        val ip = localAddress()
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
