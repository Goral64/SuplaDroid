package pl.supladroid

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/** Starts the server after a phone restart and after an app update, once it has been set up. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val paths = Paths(context)
        if (!paths.configured || paths.stoppedByUser.exists()) return
        val start = Intent(context, ServerService::class.java).setAction(ServerService.ACTION_START)
            .putExtra(ServerService.EXTRA_BOOT, intent.action == Intent.ACTION_BOOT_COMPLETED)
            .putExtra(ServerService.EXTRA_REASON, if (intent.action == Intent.ACTION_BOOT_COMPLETED) "boot" else "update")
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(start) else context.startService(start)
    }
}
