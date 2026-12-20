package pl.supladroid

import android.content.Context
import android.system.Os
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Unpacks the programs (bootstrap-aarch64.zip from termux-packages) to files/usr,
 * the same way the Termux app does it. After an app update they are unpacked again
 * and the data (database, settings, logs) is carried over.
 */
object Bootstrap {
    private const val ASSET = "bootstrap-aarch64.zip"
    /** What stays when the programs are replaced, relative to files/usr. */
    private val DATA = listOf("var/lib/mysql", "var/lib/supladroid")
    /** Comes with the programs, so it is not carried over from var/lib/supladroid. */
    private const val CLOUD = "cloud"

    fun isInstalled(paths: Paths) = paths.installedMarker.exists()

    /** Changes with every install of the APK, also between builds of the same version. */
    private fun stamp(context: Context): String {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        @Suppress("DEPRECATION")
        return "${info.versionCode} ${info.lastUpdateTime}"
    }

    /** True when the programs of an older version were replaced. */
    fun install(context: Context, paths: Paths, log: (String) -> Unit): Boolean {
        val stamp = stamp(context)
        val update = isInstalled(paths)
        if (update && paths.installedMarker.readText().trim() == stamp) return false
        if (update) {
            log("New app version, replacing the server programs...")
            Shell.suplad(paths, "stop", log)
        } else {
            log("Unpacking the server programs...")
        }
        paths.staging.deleteRecursively()
        paths.staging.mkdirs()
        val links = ArrayList<Pair<String, String>>()
        val buffer = ByteArray(64 * 1024)
        var count = 0
        context.assets.open(ASSET).use { raw ->
            ZipInputStream(raw.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val target = File(paths.staging, entry.name)
                    if (!target.canonicalPath.startsWith(paths.staging.canonicalPath + File.separator)) {
                        throw IllegalStateException("Bad path in bootstrap: ${entry.name}")
                    }
                    if (entry.name == "SYMLINKS.txt") {
                        // readBytes(), not a reader: closing a reader would close the whole zip stream.
                        String(zip.readBytes(), Charsets.UTF_8).lines().forEach { line ->
                            val parts = line.split("←")
                            if (parts.size == 2) links.add(parts[0] to parts[1])
                        }
                        continue
                    }
                    if (entry.isDirectory) {
                        target.mkdirs()
                        continue
                    }
                    target.parentFile!!.mkdirs()
                    var head = ByteArray(0)
                    target.outputStream().use { out ->
                        while (true) {
                            val n = zip.read(buffer)
                            if (n < 0) break
                            if (head.isEmpty()) head = buffer.copyOf(minOf(n, 4))
                            out.write(buffer, 0, n)
                        }
                    }
                    if (isExecutable(entry.name, head)) Os.chmod(target.absolutePath, "700".toInt(8))
                    if (++count % 500 == 0) log("  $count files")
                }
            }
        }
        for ((linkTarget, linkPath) in links) {
            val link = File(paths.staging, linkPath)
            link.parentFile!!.mkdirs()
            Os.symlink(linkTarget, link.absolutePath)
        }
        log("  $count files, ${links.size} links")

        if (update) carryOverData(paths)
        paths.prefix.deleteRecursively()
        if (!paths.staging.renameTo(paths.prefix)) throw IllegalStateException("Could not move the programs in place")
        paths.home.mkdirs()
        File(paths.prefix, "tmp").mkdirs()

        // What the termux-exec package does when installed: choose the LD_PRELOAD library for this Android.
        val preload = File(paths.bin, "termux-exec-ld-preload-lib")
        if (preload.exists()) {
            Shell.run(paths, listOf(File(paths.bin, "bash").absolutePath, preload.absolutePath, "setup"), log,
                mapOf("ANDROID__BUILD_VERSION_SDK" to android.os.Build.VERSION.SDK_INT.toString()))
        }

        val secondStage = File(paths.prefix, "etc/termux/termux-bootstrap/second-stage/termux-bootstrap-second-stage.sh")
        if (secondStage.exists()) {
            log("Configuring the programs...")
            val rc = Shell.run(paths, listOf(File(paths.bin, "bash").absolutePath, secondStage.absolutePath), log)
            if (rc != 0) throw IllegalStateException("Configuring the programs failed ($rc)")
        }
        paths.installedMarker.writeText("$stamp\n")
        log("Programs ready.")
        return update
    }

    /** Moves the data from the old programs into the new ones; both are on the same disk, so it is quick. */
    private fun carryOverData(paths: Paths) {
        for (dir in DATA) {
            val old = File(paths.prefix, dir)
            if (!old.isDirectory) continue
            val new = File(paths.staging, dir)
            new.mkdirs()
            for (item in old.listFiles()!!) {
                if (dir == "var/lib/supladroid" && item.name == CLOUD) {
                    // Only its logs stay, so the panel still shows what happened before the update.
                    val logs = File(item, "var/log")
                    val newLogs = File(new, "$CLOUD/var/log")
                    if (logs.isDirectory) {
                        newLogs.deleteRecursively()
                        newLogs.parentFile!!.mkdirs()
                        logs.renameTo(newLogs)
                    }
                    continue
                }
                val target = File(new, item.name)
                target.deleteRecursively()
                if (!item.renameTo(target)) throw IllegalStateException("Could not move $dir/${item.name}")
            }
        }
    }

    private fun isExecutable(name: String, head: ByteArray): Boolean {
        val path = name.removePrefix("./")
        if (path.startsWith("bin/") || path.startsWith("libexec/") || path.startsWith("lib/apt/")) return true
        if (head.size >= 4 && head[0] == 0x7f.toByte() && head[1] == 'E'.code.toByte() &&
            head[2] == 'L'.code.toByte() && head[3] == 'F'.code.toByte()) return !path.endsWith(".so") && !path.contains(".so.")
        return head.size >= 2 && head[0] == '#'.code.toByte() && head[1] == '!'.code.toByte()
    }
}
