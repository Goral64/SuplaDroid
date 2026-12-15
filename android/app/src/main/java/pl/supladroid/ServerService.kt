package pl.supladroid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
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
        startForeground(NOTIFICATION_ID, notification(getString(R.string.state_starting)))
        acquireLocks()
        if (busy) return
        busy = true
        Thread {
            try {
                Bootstrap.install(this, paths, ::log)
                val env = HashMap<String, String>()
                if (!email.isNullOrEmpty() && !password.isNullOrEmpty()) {
                    env["SUPLADROID_EMAIL"] = email
                    env["SUPLADROID_PASSWORD"] = password
                }
                var rc = Shell.suplad(paths, "setup", ::log, env)
                if (rc == 0) rc = Shell.suplad(paths, "start", ::log)
                update(getString(if (rc == 0) R.string.state_running else R.string.state_failed))
            } catch (e: Exception) {
                log("Error: $e")
                update(getString(R.string.state_failed))
            } finally {
                busy = false
            }
        }.start()
    }

    private fun stop() {
        Thread {
            try {
                if (Bootstrap.isInstalled(paths)) Shell.suplad(paths, "stop", ::log)
            } catch (e: Exception) {
                log("Error: $e")
            }
            releaseLocks()
            stopForeground(true)
            stopSelf()
        }.start()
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

    private fun update(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        return builder
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }
}
