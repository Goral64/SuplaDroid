package pl.supladroid

import android.content.Context
import java.io.File

/** Every path to the server programs comes from here, so their layout can change in one place. */
class Paths(context: Context) {
    val files: File = context.filesDir
    val prefix = File(files, "usr")
    val staging = File(files, "usr-staging")
    val home = File(files, "home")
    val bin = File(prefix, "bin")
    val suplad = File(bin, "suplad")
    val appLog = File(files, "app.log")
    val installedMarker = File(prefix, "etc/supladroid-bootstrap")
    /** Written at the end of suplad setup; after that the server can start without asking anything. Also looked
     *  for in the new programs while an update moves the data there, so the app does not flash the setup screens. */
    val configured get() = File(prefix, "var/lib/supladroid/conf/setup-done").exists() ||
        File(staging, "var/lib/supladroid/conf/setup-done").exists()
    /** Set by Stop, cleared by Start: a server the user stopped stays stopped after a restart. */
    val stoppedByUser = File(files, "stopped")
    /** Phone readings for the phone device that suplad runs (supla-device-linux). */
    val phoneJson = File(prefix, "var/lib/supladroid/run/phone.json")
    /** Written by suplad when the phone did not take up charging with the charger socket on. */
    val chargerStuck = File(prefix, "var/lib/supladroid/run/charger-stuck")
    val usage = File(prefix, "var/lib/supladroid/run/usage")
    /** Present while the panel in the browser is on (suplad panel on | off). */
    val panelOn get() = File(prefix, "var/lib/supladroid/conf/panel").exists()
    /** A backup uploaded through the panel, waiting to be restored here. */
    val incoming = File(prefix, "var/lib/supladroid/incoming/backup.tar.gz")

    /** Environment for the programs, like the one Termux gives its shell. */
    fun environment(): Map<String, String> {
        val env = HashMap(System.getenv())
        val p = prefix.absolutePath
        env["PREFIX"] = p
        env["HOME"] = home.absolutePath
        env["TMPDIR"] = "$p/tmp"
        env["PATH"] = "$p/bin"
        env["LANG"] = "en_US.UTF-8"
        env["SHELL"] = "$p/bin/bash"
        env["TERMUX__PREFIX"] = p
        env["TERMUX__ROOTFS"] = files.absolutePath
        env["TERMUX__HOME"] = home.absolutePath
        env["TERMUX_APP__DATA_DIR"] = files.parentFile!!.absolutePath
        env["SUPLADROID_APP"] = "1"
        env["SUPLADROID_LANG"] = java.util.Locale.getDefault().language
        val exec = File(prefix, "lib/libtermux-exec.so")
        if (exec.exists()) env["LD_PRELOAD"] = exec.absolutePath
        return env
    }
}
