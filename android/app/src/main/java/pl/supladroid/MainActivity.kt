package pl.supladroid

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import android.text.format.Formatter
import android.text.method.PasswordTransformationMethod
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import pl.supladroid.ServerService.Companion.State

/**
 * The only screen. Until the server is set up it is a short wizard (what it is, account,
 * background work, install); after that it shows the state of the server.
 */
/** The services suplad runs (the phone device only when it can), in its order. */
private val KNOWN_SERVICES = listOf("mariadb", "php-fpm", "nginx", "supla-server", "supla-scheduler", "supervisor")

class MainActivity : Activity() {
    companion object {
        private const val REQUEST_BACKUP = 1
        private const val REQUEST_RESTORE = 2
        private const val REQUEST_RESTORE_HERE = 3
    }

    private lateinit var paths: Paths
    private val handler = Handler(Looper.getMainLooper())

    private enum class Screen { WELCOME, ACCOUNT, BACKGROUND, PROGRESS, STATUS, MORE }
    private var screen: Screen? = null

    // Kept only while the wizard is open; suplad setup stores what it needs.
    private var email = ""
    private var password = ""

    // A backup picked in the wizard, copied into the app; set up from it instead of a new account.
    private var restoreFile: File? = null
    private var restoreInfo: BackupInfo? = null
    private var restoreError = false
    // A backup suplad made, waiting for the user to choose where to keep it.
    private var pendingBackup: File? = null
    @Volatile private var backupBusy = false
    @Volatile private var logsBusy = false
    private var logsFailed = false
    @Volatile private var issueBusy = false
    /** The code of the last problem report sent, or why it did not go. */
    private var issueCode = ""
    private var issueError = ""
    private var backupNote = 0
    private var backupName = ""

    /** Size of the log when the install started, so old runs do not count as progress. */
    private var logStart = 0L
    private var showLog = false
    // Charger control: null while unknown, "" when off, otherwise the socket's name.
    @Volatile private var chargerName: String? = null
    @Volatile private var chargerBusy = false
    @Volatile private var services: List<Pair<String, Boolean>> = emptyList()
    private var restoreHereNote = 0
    @Volatile private var panelBusy = false
    @Volatile private var passwordBusy = false
    private var passwordNote = 0
    private var lastServicesCheck = 0L
    @Volatile private var checkingServices = false
    private var blink = false

    private var refresh: (() -> Unit)? = null
    private val tick = object : Runnable {
        override fun run() {
            val wanted = wantedScreen()
            val stay = screen == Screen.WELCOME || screen == Screen.ACCOUNT || screen == Screen.BACKGROUND ||
                (screen == Screen.MORE && wanted == Screen.STATUS)
            if (wanted != screen && !stay) {
                show(wanted)
            } else {
                refresh?.invoke()
            }
            handler.postDelayed(this, 1000)
        }
    }

    private var page: LinearLayout? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        paths = Paths(this)
        // The old calls are the ones that work on every Android this app supports (7 to 17).
        @Suppress("DEPRECATION")
        window.statusBarColor = Ui.PAPER
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= 23) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        show(wantedScreen())
    }

    override fun onResume() {
        super.onResume()
        // Coming back from the battery settings: show the new answer.
        if (screen == Screen.BACKGROUND) show(Screen.BACKGROUND)
        // The app often stays open for days: look for a new version on coming back too (at most every 15 min).
        if (screen == Screen.STATUS || screen == Screen.MORE) Updater.checkNow(this) { runOnUiThread { refresh?.invoke() } }
        // After an update some phones (Xiaomi without Autostart) never tell the app it was replaced, and
        // the system may also have closed the server. Unless the user stopped it, opening the app starts it.
        if (paths.configured && !paths.stoppedByUser.exists() && ServerService.state == State.STOPPED) startServer(null, null, reason = "open")
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when (screen) {
            Screen.ACCOUNT -> show(Screen.WELCOME)
            Screen.BACKGROUND -> show(Screen.ACCOUNT)
            Screen.MORE -> show(Screen.STATUS)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    private fun wantedScreen(): Screen = when {
        ServerService.state == State.STARTING && !paths.configured && !ServerService.restoring -> Screen.PROGRESS
        ServerService.state == State.FAILED && !paths.configured -> Screen.PROGRESS
        paths.configured -> Screen.STATUS
        screen == null -> Screen.WELCOME
        else -> screen!!
    }

    private fun show(target: Screen) {
        screen = target
        refresh = null
        val content = Ui.column(this, 24f)
        when (target) {
            Screen.WELCOME -> welcome(content)
            Screen.ACCOUNT -> account(content)
            Screen.BACKGROUND -> background(content)
            Screen.PROGRESS -> progress(content)
            Screen.STATUS -> status(content)
            Screen.MORE -> more(content)
        }
        page = content
        fitWidth()
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Ui.PAPER)
            isFillViewport = true
            addView(content)
        })
        refresh?.invoke()
    }

    /** The screen turns without the activity starting again, so what was typed in stays. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        fitWidth()
    }

    /** On a tablet or a phone turned sideways, lines that run across the whole screen are hard to read. */
    private fun fitWidth() {
        val content = page ?: return
        val side = maxOf(Ui.dp(this, 24f), (resources.displayMetrics.widthPixels - Ui.dp(this, 640f)) / 2)
        content.setPadding(side, content.paddingTop, side, content.paddingBottom)
    }

    // --- wizard -------------------------------------------------------------------------

    private fun header(content: LinearLayout, step: Int, title: Int) {
        content.addView(Ui.stepper(this, step, 4, getString(R.string.step, step, 4)), Ui.lp(this))
        content.addView(Ui.title(this, getString(title)), Ui.lp(this, 28f))
    }

    private fun welcome(content: LinearLayout) {
        header(content, 1, R.string.welcome_title)
        content.addView(Ui.body(this, getString(R.string.welcome_text)), Ui.lp(this, 16f))
        val plate = Ui.plate(this)
        plate.addView(Ui.label(this, getString(R.string.welcome_needs)))
        for (text in listOf(getString(R.string.welcome_need_power), getString(R.string.welcome_need_wifi))) {
            plate.addView(Ui.rule(this), Ui.ruleLp(this, 12f))
            plate.addView(Ui.body(this, text), Ui.lp(this, 12f))
        }
        content.addView(plate, Ui.lp(this, 24f))
        content.addView(phoneCheck(), Ui.lp(this, 16f))
        content.addView(Ui.spacer(this, 0f), LinearLayout.LayoutParams(1, 0, 1f))
        content.addView(Ui.button(this, getString(R.string.next)) { show(Screen.ACCOUNT) }, Ui.lp(this, 24f))
    }

    /**
     * Whether this phone can carry the server, the same limits as check.sh in the Termux version.
     * Android 7+ needs no check: the app would not have installed otherwise.
     */
    private fun phoneCheck(): View {
        val plate = Ui.plate(this)
        plate.addView(Ui.label(this, getString(R.string.phone_title)))
        var bad = false
        fun line(state: Ui.Lamp, text: String) {
            if (state == Ui.Lamp.BAD) bad = true
            plate.addView(Ui.rule(this), Ui.ruleLp(this, 12f))
            val row = Ui.row(this)
            val lamp = Ui.lamp(this)
            Ui.setLamp(this, lamp, state)
            row.addView(lamp)
            row.addView(Ui.body(this, text), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            plate.addView(row, Ui.lp(this, 12f))
        }
        // Android on a PC (Windows, emulators) runs ARM apps through a translator: the app opens,
        // but the server programs are ARM and do not start there. A 32-bit Android, common on TVs even
        // with a 64-bit processor, installs the app too and cannot start them either.
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: ""
        val arm = abi == "arm64-v8a"
        when {
            arm -> line(Ui.Lamp.ON, getString(R.string.phone_android, Build.VERSION.RELEASE))
            abi.startsWith("x86") -> line(Ui.Lamp.BAD, getString(R.string.phone_x86, Build.VERSION.RELEASE))
            else -> line(Ui.Lamp.BAD, getString(R.string.phone_32bit, Build.VERSION.RELEASE))
        }

        val memory = ActivityManager.MemoryInfo()
        getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        val ramMb = memory.totalMem / (1024 * 1024)
        val ram = Formatter.formatShortFileSize(this, memory.totalMem)
        // Phones sold as "2 GB" report about 1.8 GB.
        when {
            ramMb >= 2500 -> line(Ui.Lamp.ON, getString(R.string.phone_ram, ram))
            ramMb >= 1700 -> line(Ui.Lamp.BUSY, getString(R.string.phone_ram_low, ram))
            else -> line(Ui.Lamp.BAD, getString(R.string.phone_ram_bad, ram))
        }

        // The programs and the Cloud take a few hundred MB unpacked, the database grows from there.
        val freeBytes = StatFs(filesDir.absolutePath).availableBytes
        val freeMb = freeBytes / (1024 * 1024)
        val free = Formatter.formatShortFileSize(this, freeBytes)
        when {
            freeMb >= 1500 -> line(Ui.Lamp.ON, getString(R.string.phone_space, free))
            freeMb >= 1000 -> line(Ui.Lamp.BUSY, getString(R.string.phone_space_low, free))
            else -> line(Ui.Lamp.BAD, getString(R.string.phone_space_bad, free))
        }
        // On x86 and 32-bit the line above already says it all; "you can still try" would not be true.
        if (bad && arm) {
            plate.addView(Ui.rule(this), Ui.ruleLp(this, 12f))
            plate.addView(Ui.body(this, getString(R.string.phone_bad), Ui.BAD), Ui.lp(this, 12f))
        }
        return plate
    }

    private fun account(content: LinearLayout) {
        header(content, 2, R.string.account_title)
        content.addView(Ui.body(this, getString(R.string.account_text)), Ui.lp(this, 16f))
        val mail = Ui.field(this, getString(R.string.email)).apply { setText(email) }
        val pass = Ui.field(this, getString(R.string.password), password = true).apply { setText(password) }
        val again = Ui.field(this, getString(R.string.password_again), password = true).apply { setText(password) }
        val error = Ui.label(this, "", Ui.SIGNAL).apply { visibility = View.GONE }
        for (f in listOf(mail, pass, again)) content.addView(f, Ui.lp(this, 14f))
        // Passwords stay hidden until the user asks to see them.
        val lamp = Ui.lamp(this)
        Ui.setLamp(this, lamp, Ui.Lamp.OFF)
        var shown = false
        val toggle = Ui.row(this).apply {
            addView(lamp)
            addView(Ui.label(this@MainActivity, getString(R.string.show_password), Ui.INK))
            val p = Ui.dp(this@MainActivity, 8f)
            setPadding(0, p, p, p)
            setOnClickListener {
                shown = !shown
                Ui.setLamp(this@MainActivity, lamp, if (shown) Ui.Lamp.MARKED else Ui.Lamp.OFF)
                for (f in listOf(pass, again)) {
                    f.transformationMethod = if (shown) null else PasswordTransformationMethod.getInstance()
                    f.setSelection(f.text.length)
                }
            }
        }
        content.addView(toggle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(this@MainActivity, 6f) })
        content.addView(error, Ui.lp(this, 12f))

        // Or bring everything over from a backup: SuplaDroid, or SuplaOS without a password.
        val fields = listOf<View>(mail, pass, again, toggle)
        val restore = Ui.plate(this)
        val info = restoreInfo
        if (info != null) {
            fields.forEach { it.visibility = View.GONE }
            val row = Ui.row(this)
            val lamp = Ui.lamp(this)
            Ui.setLamp(this, lamp, Ui.Lamp.ON)
            row.addView(lamp)
            val text = if (info.fromSuplaOs) getString(R.string.restore_from_suplaos, info.created ?: "?")
                else getString(R.string.restore_from_supladroid, info.created ?: "?", info.account ?: "?")
            row.addView(Ui.body(this, text), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            restore.addView(row)
            restore.addView(Ui.quietButton(this, getString(R.string.restore_cancel)) {
                restoreFile?.delete()
                restoreFile = null
                restoreInfo = null
                show(Screen.ACCOUNT)
            }, Ui.lp(this, 14f))
        } else {
            restore.addView(Ui.body(this, getString(R.string.restore_text), Ui.MUTED))
            if (restoreError) restore.addView(Ui.label(this, getString(R.string.restore_bad), Ui.BAD), Ui.lp(this, 10f))
            restore.addView(Ui.quietButton(this, getString(R.string.restore_pick)) {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQUEST_RESTORE)
            }, Ui.lp(this, 12f))
        }
        content.addView(restore, Ui.lp(this, 24f))

        content.addView(Ui.spacer(this, 0f), LinearLayout.LayoutParams(1, 0, 1f))
        content.addView(Ui.button(this, getString(R.string.next)) button@{
            if (restoreInfo != null) {
                show(Screen.BACKGROUND)
                return@button
            }
            val problem = when {
                !Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$").matches(mail.text.toString().trim()) -> R.string.error_email
                pass.text.length < 8 -> R.string.error_password
                pass.text.toString() != again.text.toString() -> R.string.error_password_again
                else -> 0
            }
            if (problem != 0) {
                error.text = getString(problem).uppercase()
                error.visibility = View.VISIBLE
            } else {
                email = mail.text.toString().trim()
                password = pass.text.toString()
                show(Screen.BACKGROUND)
            }
        }, Ui.lp(this, 24f))
    }

    @SuppressLint("BatteryLife")
    private fun background(content: LinearLayout) {
        header(content, 3, R.string.background_title)
        content.addView(Ui.body(this, getString(R.string.background_text)), Ui.lp(this, 16f))
        val pm = getSystemService(PowerManager::class.java)
        val exempt = pm.isIgnoringBatteryOptimizations(packageName)
        val plate = Ui.plate(this)
        if (exempt) {
            val line = Ui.row(this)
            val lamp = Ui.lamp(this)
            Ui.setLamp(this, lamp, Ui.Lamp.ON)
            line.addView(lamp)
            line.addView(Ui.body(this, getString(R.string.background_done)))
            plate.addView(line)
        } else {
            plate.addView(Ui.quietButton(this, getString(R.string.background_allow)) {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            })
        }
        val hint = when (Build.MANUFACTURER.lowercase()) {
            "samsung" -> R.string.background_samsung
            "xiaomi", "redmi", "poco" -> R.string.background_xiaomi
            "huawei", "honor" -> R.string.background_huawei
            else -> R.string.background_other
        }
        plate.addView(Ui.rule(this), Ui.ruleLp(this, 16f))
        plate.addView(Ui.body(this, getString(hint), Ui.MUTED), Ui.lp(this, 12f))
        content.addView(plate, Ui.lp(this, 24f))
        content.addView(reportsTick(), Ui.lp(this, 16f))
        content.addView(Ui.body(this, getString(R.string.reports_what), Ui.MUTED), Ui.lp(this, 4f))
        content.addView(Ui.spacer(this, 0f), LinearLayout.LayoutParams(1, 0, 1f))
        content.addView(Ui.button(this, getString(R.string.install)) {
            logStart = if (paths.appLog.exists()) paths.appLog.length() else 0L
            startServer(email, password, restoreFile, reason = "setup")
            show(Screen.PROGRESS)
        }, Ui.lp(this, 24f))
    }

    // --- install progress ---------------------------------------------------------------

    private val stages = listOf(
        R.string.stage_programs to listOf("Unpacking the server programs", "replacing the server programs"),
        R.string.stage_database to listOf("restoring from", "creating a certificate", "initializing the database files",
            "preparing the database", "restoring the database"),
        R.string.stage_cloud to listOf("initializing the Cloud", "preparing the new Cloud"),
        R.string.stage_services to listOf("setup done, starting", "phone address:"),
    )

    private fun progress(content: LinearLayout) {
        header(content, 4, R.string.progress_title)
        val text = Ui.body(this, getString(R.string.progress_text))
        content.addView(text, Ui.lp(this, 16f))
        val plate = Ui.plate(this)
        val lamps = stages.mapIndexed { i, (name, _) ->
            if (i > 0) plate.addView(Ui.rule(this), Ui.ruleLp(this, 12f))
            val line = Ui.row(this)
            val lamp = Ui.lamp(this)
            line.addView(lamp)
            line.addView(Ui.body(this, getString(name)))
            plate.addView(line, Ui.lp(this, if (i > 0) 12f else 0f))
            lamp
        }
        content.addView(plate, Ui.lp(this, 24f))
        val log = logView()
        content.addView(log, Ui.lp(this, 16f))
        val retry = Ui.button(this, getString(R.string.try_again)) {
            when {
                paths.configured -> startServer(null, null, reason = "setup")
                restoreFile?.exists() == true || (email.isNotEmpty() && password.isNotEmpty()) -> {
                    logStart = if (paths.appLog.exists()) paths.appLog.length() else 0L
                    startServer(email, password, restoreFile?.takeIf { it.exists() }, reason = "setup")
                    show(Screen.PROGRESS)
                }
                else -> show(Screen.ACCOUNT)
            }
        }.apply { visibility = View.GONE }
        content.addView(Ui.spacer(this, 0f), LinearLayout.LayoutParams(1, 0, 1f))
        content.addView(retry, Ui.lp(this, 24f))
        var blink = false

        refresh = {
            val recent = readLog(logStart)
            val reached = stages.indexOfLast { (_, marks) -> marks.any { recent.contains(it) } }
            val failed = ServerService.state == State.FAILED
            blink = !blink
            lamps.forEachIndexed { i, lamp ->
                Ui.setLamp(this, lamp, when {
                    i < reached -> Ui.Lamp.ON
                    i == maxOf(reached, 0) && failed -> Ui.Lamp.FAILED
                    i == maxOf(reached, 0) -> if (blink) Ui.Lamp.BUSY else Ui.Lamp.OFF
                    else -> Ui.Lamp.OFF
                })
            }
            if (failed) {
                (content.getChildAt(1) as TextView).text = getString(R.string.failed_title)
                text.text = getString(R.string.failed_text)
                log.text = recent.lines().filter { it.isNotBlank() }.takeLast(12).joinToString("\n")
                log.visibility = View.VISIBLE
                retry.visibility = View.VISIBLE
            }
        }
    }

    // --- status -------------------------------------------------------------------------

    private fun status(content: LinearLayout) {
        // App name on the left, the way to everything else on the right.
        val top = Ui.row(this)
        top.addView(Ui.label(this, "SuplaDroid ${Updater.installedVersion(this)}"), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(Ui.label(this, getString(R.string.more) + "  ›", Ui.INK).apply {
            val p = Ui.dp(this@MainActivity, 10f)
            setPadding(p, p, 0, p)
            setOnClickListener { show(Screen.MORE) }
        })
        content.addView(top, Ui.lp(this, -8f))

        // A new version on GitHub: shown above everything until it is installed.
        val update = updatePlate()
        content.addView(update, Ui.lp(this, 8f).apply { bottomMargin = Ui.dp(this@MainActivity, 8f) })
        Updater.checkNow(this) { runOnUiThread { refresh?.invoke() } }

        // A backup sent from the panel in the browser: restoring it needs a yes here, on the phone.
        val incoming = Ui.plate(this)
        incoming.addView(Ui.label(this, getString(R.string.incoming_title)))
        val incomingText = Ui.body(this, "")
        incoming.addView(incomingText, Ui.lp(this, 8f))
        incoming.addView(Ui.button(this, getString(R.string.restore_here_go)) {
            val info = Backup.read(paths.incoming)
            if (info == null) discardIncoming() else offerRestore(paths.incoming, info, fromPanel = true)
        }, Ui.lp(this, 14f))
        incoming.addView(Ui.quietButton(this, getString(R.string.incoming_discard)) { discardIncoming() }, Ui.lp(this, 10f))
        content.addView(incoming, Ui.lp(this, 8f).apply { bottomMargin = Ui.dp(this@MainActivity, 8f) })
        var incomingSeen = -1L

        val plate = Ui.plate(this)
        plate.addView(Ui.label(this, getString(R.string.status_address)))
        val address = Ui.value(this, "", 34f)
        plate.addView(address, Ui.lp(this, 6f))
        val note = Ui.body(this, "", Ui.MUTED)
        plate.addView(note, Ui.lp(this, 4f))
        // "Open" sits on the label line, so it costs no height.
        plate.addView(Ui.rule(this), Ui.ruleLp(this, 16f))
        val cloudHead = Ui.row(this)
        cloudHead.addView(Ui.label(this, getString(R.string.status_cloud)), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val openCloud = Ui.label(this, getString(R.string.status_open) + "  ›", Ui.INK).apply {
            val p = Ui.dp(this@MainActivity, 8f)
            setPadding(p, p, 0, p)
            setOnClickListener {
                val ip = ServerService.address ?: "127.0.0.1"
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://$ip:8080")))
                } catch (_: Exception) {
                }
            }
        }
        cloudHead.addView(openCloud)
        plate.addView(cloudHead, Ui.lp(this, 4f))
        val cloud = Ui.value(this, "—")
        plate.addView(cloud, Ui.lp(this, 0f))
        val devices = plateRow(plate, R.string.status_devices)
        val account = plateRow(plate, R.string.status_account)
        account.text = accountEmail() ?: "—"
        content.addView(plate, Ui.lp(this, 8f))

        content.addView(Ui.label(this, getString(R.string.status_services)), Ui.lp(this, 20f))
        val grid = Ui.column(this)
        content.addView(grid, Ui.lp(this, 8f))

        val batteryRow = Ui.row(this)
        batteryRow.addView(Ui.label(this, getString(R.string.status_battery)), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = Ui.dp(this@MainActivity, 16f) })
        val battery = Ui.value(this, "—")
        batteryRow.addView(battery)
        content.addView(batteryRow, Ui.lp(this, 18f))

        val spaceRow = Ui.row(this)
        spaceRow.addView(Ui.label(this, getString(R.string.status_space)), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = Ui.dp(this@MainActivity, 16f) })
        val space = Ui.value(this, "—")
        spaceRow.addView(space)
        content.addView(spaceRow, Ui.lp(this, 8f))
        val spaceNote = Ui.body(this, getString(R.string.space_low), Ui.BAD)
        content.addView(spaceNote, Ui.lp(this, 4f))

        val memoryRow = Ui.row(this)
        memoryRow.addView(Ui.label(this, getString(R.string.status_memory)), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = Ui.dp(this@MainActivity, 16f) })
        val memory = Ui.value(this, "—")
        memoryRow.addView(memory)
        content.addView(memoryRow, Ui.lp(this, 8f))

        val cpuRow = Ui.row(this)
        cpuRow.addView(Ui.label(this, getString(R.string.status_cpu)), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = Ui.dp(this@MainActivity, 16f) })
        val cpu = Ui.value(this, "—")
        cpuRow.addView(cpu)
        content.addView(cpuRow, Ui.lp(this, 8f))

        content.addView(Ui.spacer(this, 0f), LinearLayout.LayoutParams(1, 0, 1f))
        val action = Ui.button(this, "") {}
        content.addView(action, Ui.lp(this, 18f))

        val updateRefresh = update.tag as () -> Unit
        var lastState: State? = null
        refresh = {
            // A restore brings another account; read it again whenever the server changes state.
            if (ServerService.state != lastState) {
                lastState = ServerService.state
                account.text = accountEmail() ?: "—"
            }
            val waiting = paths.incoming.lastModified()
            if (waiting != incomingSeen) {
                incomingSeen = waiting
                val info = if (waiting > 0) Backup.read(paths.incoming) else null
                incoming.visibility = if (waiting > 0 && !ServerService.restoring) View.VISIBLE else View.GONE
                incomingText.text = when {
                    info == null -> getString(R.string.restore_bad)
                    Backup.newerCloud(info, paths) != null -> getString(R.string.restore_newer, info.cloud)
                    info.fromSuplaOs -> getString(R.string.restore_from_suplaos, info.created ?: "?")
                    else -> getString(R.string.restore_from_supladroid, info.created ?: "?", info.account ?: "?")
                }
            }
            val state = ServerService.state
            val running = state == State.RUNNING
            val ip = ServerService.address
            // Stopped, the address is still worth knowing: it is where the server will be.
            val shown = if (running) ip else if (state == State.STOPPED) ServerService.localAddress(this) else null
            address.text = shown ?: "—"
            note.text = when (state) {
                State.RUNNING -> if (ip == null) getString(R.string.status_no_network) else ""
                State.STARTING -> getString(R.string.status_starting)
                State.STOPPING -> getString(R.string.status_stopping)
                State.FAILED -> getString(R.string.state_failed)
                State.STOPPED -> getString(R.string.status_stopped)
            }
            note.visibility = if (note.text.isEmpty()) View.GONE else View.VISIBLE
            cloud.text = if (running && ip != null) "http://$ip:8080" else "—"
            openCloud.visibility = if (running) View.VISIBLE else View.INVISIBLE
            updateRefresh()
            devices.text = if (running && ip != null) "$ip  ·  2016 TLS, 2015" else "—"
            battery.text = batteryText() ?: "—"
            val room = Storage.read(paths)
            space.text = room.text(this)
            space.setTextColor(if (room.low) Ui.BAD else Ui.INK)
            spaceNote.visibility = if (room.low) View.VISIBLE else View.GONE
            val used = usage()
            memory.text = used?.first ?: "—"
            cpu.text = used?.second ?: "—"

            checkServices(state)
            blink = !blink
            grid.removeAllViews()
            // Before the first answer (say, right after an update) the usual list, all still dark.
            val list = services.ifEmpty { KNOWN_SERVICES.map { it to false } }
            for ((name, on) in list) {
                val line = Ui.row(this)
                val lamp = Ui.lamp(this)
                // Starting, each service lights up as it comes; the ones still on the way blink.
                Ui.setLamp(this, lamp, when (state) {
                    State.RUNNING, State.FAILED -> if (on) Ui.Lamp.ON else Ui.Lamp.FAILED
                    State.STARTING -> if (on) Ui.Lamp.ON else if (blink) Ui.Lamp.BUSY else Ui.Lamp.OFF
                    State.STOPPING -> if (!on) Ui.Lamp.OFF else if (blink) Ui.Lamp.BUSY else Ui.Lamp.ON
                    State.STOPPED -> Ui.Lamp.OFF
                })
                line.addView(lamp)
                val label = resources.getIdentifier("service_" + name.replace('-', '_'), "string", packageName)
                line.addView(Ui.body(this, if (label != 0) getString(label) else name))
                grid.addView(line, Ui.lp(this, 6f))
            }

            val busy = state == State.STARTING || state == State.STOPPING
            action.isEnabled = !busy
            action.text = getString(if (running) R.string.stop else R.string.start).uppercase()
            action.setOnClickListener { if (running) stopServer() else startServer(null, null, reason = "button") }
        }
    }

    /** The "new version" plate; its tag is the function that brings it up to date. Hidden when there is none. */
    private fun updatePlate(): LinearLayout {
        val update = Ui.plate(this)
        update.addView(Ui.label(this, getString(R.string.update_title)))
        val updateText = Ui.body(this, "")
        update.addView(updateText, Ui.lp(this, 8f))
        val updateButton = Ui.button(this, getString(R.string.update_install)) {
            val release = Updater.available ?: return@button
            if (Updater.download(this) == Updater.Download.READY) Updater.install(this)
            else Updater.downloadAndInstall(this, release)
            refresh?.invoke()
        }
        update.addView(updateButton, Ui.lp(this, 14f))
        // Play Protect does not know apps from outside the store, and lately calls this one harmful.
        update.addView(Ui.body(this, getString(R.string.update_protect), Ui.MUTED), Ui.lp(this, 12f))
        update.tag = {
            val release = Updater.available
            update.visibility = if (release != null) View.VISIBLE else View.GONE
            if (release != null) {
                val download = Updater.download(this)
                updateText.text = when (download) {
                    Updater.Download.FAILED -> getString(R.string.update_failed)
                    Updater.Download.RUNNING -> getString(R.string.update_downloading, release.version)
                    Updater.Download.READY -> getString(R.string.update_ready, release.version)
                    else -> getString(R.string.update_text, release.version, Updater.installedVersion(this))
                }
                updateButton.text = getString(
                    if (download == Updater.Download.READY) R.string.update_install_ready else R.string.update_install).uppercase()
                updateButton.isEnabled = download != Updater.Download.RUNNING
                updateButton.alpha = if (updateButton.isEnabled) 1f else 0.4f
            }
        }
        return update
    }

    // --- more: backup, log, reports, about ----------------------------------------------

    private fun section(content: LinearLayout, title: Int) {
        content.addView(Ui.rule(this), Ui.ruleLp(this, 28f))
        content.addView(Ui.label(this, getString(title)), Ui.lp(this, 16f))
    }

    private fun more(content: LinearLayout) {
        content.addView(Ui.label(this, "‹  " + getString(R.string.back), Ui.INK).apply {
            val p = Ui.dp(this@MainActivity, 10f)
            setPadding(0, p, p, p)
            setOnClickListener { show(Screen.STATUS) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        content.addView(Ui.title(this, getString(R.string.more_title)), Ui.lp(this, 16f))

        // About and updates first: that is what people come here for.
        section(content, R.string.about_title)
        val about = Ui.body(this, "")
        content.addView(about, Ui.lp(this, 8f))
        var cloudVersion = "…"
        Thread {
            val out = StringBuilder()
            try {
                Shell.suplad(paths, "_report", { out.append(it) })
                cloudVersion = org.json.JSONObject(out.toString()).optString("cloud", "?")
            } catch (_: Exception) {
                cloudVersion = "?"
            }
            runOnUiThread { refresh?.invoke() }
        }.start()
        val updateNote = Ui.body(this, "", Ui.MUTED)
        content.addView(updateNote, Ui.lp(this, 8f))
        val update = updatePlate()
        content.addView(update, Ui.lp(this, 12f))
        val updateRefresh = update.tag as () -> Unit
        val check = Ui.quietButton(this, getString(R.string.update_check)) {
            Updater.checkNow(this, force = true) { runOnUiThread { refresh?.invoke() } }
            refresh?.invoke()
        }
        content.addView(check, Ui.lp(this, 12f))
        content.addView(Ui.quietButton(this, getString(R.string.about_project)) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Goral64/SuplaDroid")))
            } catch (_: Exception) {
            }
        }, Ui.lp(this, 10f))

        // The Cloud here sends no e-mails, so a forgotten password is set anew on the phone.
        section(content, R.string.account_section)
        val accountText = Ui.body(this, "")
        content.addView(accountText, Ui.lp(this, 4f))
        content.addView(Ui.body(this, getString(R.string.password_new_text), Ui.MUTED), Ui.lp(this, 4f))
        val passwordButton = Ui.quietButton(this, getString(R.string.password_new)) { askNewPassword() }
        content.addView(passwordButton, Ui.lp(this, 12f))
        val passwordText = Ui.body(this, "", Ui.MUTED)
        content.addView(passwordText, Ui.lp(this, 8f))

        section(content, R.string.backup_title)
        content.addView(Ui.body(this, getString(R.string.backup_text), Ui.MUTED), Ui.lp(this, 4f))
        val backup = Ui.quietButton(this, getString(R.string.backup_make)) { makeBackup() }
        content.addView(backup, Ui.lp(this, 12f))
        val backupText = Ui.body(this, "", Ui.MUTED)
        content.addView(backupText, Ui.lp(this, 8f))
        val restoreHere = Ui.quietButton(this, getString(R.string.restore_here)) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQUEST_RESTORE_HERE)
        }
        content.addView(restoreHere, Ui.lp(this, 12f))
        val restoreText = Ui.body(this, "", Ui.MUTED)
        content.addView(restoreText, Ui.lp(this, 8f))

        section(content, R.string.panel_title)
        content.addView(Ui.body(this, getString(R.string.panel_text), Ui.MUTED), Ui.lp(this, 4f))
        val panelText = Ui.body(this, "")
        content.addView(panelText, Ui.lp(this, 8f))
        val panelButton = Ui.quietButton(this, "") {
            panelBusy = true
            refresh?.invoke()
            val on = !paths.panelOn
            Thread {
                try {
                    Shell.suplad(paths, listOf("panel", if (on) "on" else "off"), { line ->
                        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date())
                        paths.appLog.appendText("$time $line\n")
                    })
                } catch (_: Exception) {
                }
                runOnUiThread { panelBusy = false; refresh?.invoke() }
            }.start()
        }
        content.addView(panelButton, Ui.lp(this, 12f))

        section(content, R.string.charger_title)
        content.addView(Ui.body(this, getString(R.string.charger_text), Ui.MUTED), Ui.lp(this, 4f))
        val chargerText = Ui.body(this, "")
        content.addView(chargerText, Ui.lp(this, 8f))
        val chargerStuck = Ui.body(this, getString(R.string.charger_stuck), Ui.BAD)
        content.addView(chargerStuck, Ui.lp(this, 8f))
        val chargerPick = Ui.quietButton(this, getString(R.string.charger_pick)) { pickCharger() }
        content.addView(chargerPick, Ui.lp(this, 12f))
        val chargerOff = Ui.quietButton(this, getString(R.string.charger_off)) { setCharger(listOf("charger", "off")) }
        content.addView(chargerOff, Ui.lp(this, 10f))
        loadCharger()

        section(content, R.string.log_title)
        val toggle = Ui.quietButton(this, "") { showLog = !showLog; refresh?.invoke() }
        content.addView(toggle, Ui.lp(this, 4f))
        content.addView(Ui.quietButton(this, getString(R.string.log_share)) { shareLog() }, Ui.lp(this, 10f))
        val packLogs = Ui.quietButton(this, getString(R.string.logs_share)) { shareLogs() }
        content.addView(packLogs, Ui.lp(this, 10f))
        val logsText = Ui.body(this, getString(R.string.logs_text), Ui.MUTED)
        content.addView(logsText, Ui.lp(this, 8f))
        val issueButton = Ui.quietButton(this, getString(R.string.issue_report)) { askIssue() }
        content.addView(issueButton, Ui.lp(this, 12f))
        val issueText = Ui.body(this, "", Ui.MUTED)
        content.addView(issueText, Ui.lp(this, 8f))
        val log = logView()
        content.addView(log, Ui.lp(this, 12f))

        section(content, R.string.reports_title)
        content.addView(reportsTick(), Ui.lp(this, 4f))
        val reportNote = Ui.body(this, "", Ui.MUTED)
        content.addView(reportNote, Ui.lp(this, 4f))
        content.addView(Ui.body(this, getString(R.string.reports_what), Ui.MUTED), Ui.lp(this, 8f))
        val report = logView()
        content.addView(Ui.quietButton(this, getString(R.string.reports_show)) {
            if (report.visibility == View.VISIBLE) {
                report.visibility = View.GONE
            } else Thread {
                val text = try {
                    Reports.build(this, paths, "daily").toString(2)
                } catch (e: Exception) {
                    e.toString()
                }
                runOnUiThread { report.text = text; report.visibility = View.VISIBLE }
            }.start()
        }, Ui.lp(this, 12f))
        content.addView(report, Ui.lp(this, 8f))
        content.addView(Ui.spacer(this, 24f))

        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ROOT)
        refresh = {
            about.text = getString(R.string.about_text, Updater.installedVersion(this), cloudVersion,
                Build.VERSION.RELEASE, "${Build.MANUFACTURER} ${Build.MODEL}")
            val checked = Updater.lastChecked(this)
            updateNote.text = when {
                Updater.checking -> getString(R.string.update_checking)
                Updater.failed -> getString(R.string.update_check_failed)
                Updater.available != null -> ""
                checked == 0L -> getString(R.string.update_never)
                else -> getString(R.string.update_latest, stamp.format(java.util.Date(checked)))
            }
            updateNote.visibility = if (updateNote.text.isEmpty()) View.GONE else View.VISIBLE
            updateRefresh()
            check.isEnabled = !Updater.checking
            check.alpha = if (check.isEnabled) 1f else 0.4f

            packLogs.isEnabled = !logsBusy
            packLogs.alpha = if (packLogs.isEnabled) 1f else 0.4f
            logsText.text = getString(if (logsBusy) R.string.logs_busy else if (logsFailed) R.string.logs_failed else R.string.logs_text)
            issueButton.isEnabled = !issueBusy
            issueButton.alpha = if (issueButton.isEnabled) 1f else 0.4f
            issueText.text = when {
                issueBusy -> getString(R.string.issue_busy)
                issueCode.isNotEmpty() -> getString(R.string.issue_sent, issueCode)
                issueError.startsWith("could not reach") -> getString(R.string.issue_offline)
                issueError.startsWith("the logs are too big") -> getString(R.string.issue_too_big)
                issueError.isNotEmpty() -> getString(R.string.issue_failed, issueError)
                else -> getString(R.string.issue_text)
            }
            backup.isEnabled = !backupBusy && pendingBackup == null
            backup.alpha = if (backup.isEnabled) 1f else 0.4f
            backupText.text = if (backupBusy) getString(R.string.backup_busy)
                else if (backupNote != 0) getString(backupNote, backupName) else ""
            backupText.visibility = if (backupText.text.isEmpty()) View.GONE else View.VISIBLE
            val state = ServerService.state
            restoreHere.isEnabled = !ServerService.restoring && (state == State.RUNNING || state == State.STOPPED || state == State.FAILED)
            restoreHere.alpha = if (restoreHere.isEnabled) 1f else 0.4f
            restoreText.text = when {
                ServerService.restoring -> getString(R.string.restore_busy)
                restoreHereNote != 0 -> getString(restoreHereNote)
                ServerService.restoreNote != 0 -> getString(ServerService.restoreNote)
                else -> ""
            }
            restoreText.visibility = if (restoreText.text.isEmpty()) View.GONE else View.VISIBLE
            accountText.text = accountEmail() ?: "—"
            // The database must not be busy with a start, a stop or a restore.
            passwordButton.isEnabled = !passwordBusy && !ServerService.restoring && (state == State.RUNNING || state == State.STOPPED)
            passwordButton.alpha = if (passwordButton.isEnabled) 1f else 0.4f
            passwordText.text = if (passwordBusy) getString(R.string.password_busy)
                else if (passwordNote != 0) getString(passwordNote) else ""
            passwordText.visibility = if (passwordText.text.isEmpty()) View.GONE else View.VISIBLE
            val panelOn = paths.panelOn
            val ip = ServerService.address ?: ServerService.localAddress(this)
            panelText.text = if (panelOn) getString(R.string.panel_on, "http://${ip ?: "…"}:8081") else getString(R.string.panel_off)
            panelButton.text = getString(if (panelOn) R.string.panel_turn_off else R.string.panel_turn_on).uppercase()
            panelButton.isEnabled = !panelBusy
            panelButton.alpha = if (panelButton.isEnabled) 1f else 0.4f

            val charger = chargerName
            chargerText.text = when {
                charger == null -> "…"
                charger.isEmpty() -> getString(R.string.charger_none)
                else -> getString(R.string.charger_on, charger)
            }
            chargerPick.isEnabled = !chargerBusy
            chargerPick.alpha = if (chargerPick.isEnabled) 1f else 0.4f
            chargerOff.visibility = if (charger.isNullOrEmpty()) View.GONE else View.VISIBLE
            chargerStuck.visibility = if (!charger.isNullOrEmpty() && paths.chargerStuck.exists()) View.VISIBLE else View.GONE

            log.visibility = if (showLog) View.VISIBLE else View.GONE
            if (showLog) log.text = readLog(0).lines().filter { it.isNotBlank() }.takeLast(40).joinToString("\n")
            toggle.text = getString(if (showLog) R.string.log_hide else R.string.log_show).uppercase()

            val sent = Reports.lastSent(this)
            reportNote.text = if (!Reports.enabled(this)) getString(R.string.reports_off)
                else if (sent == 0L) getString(R.string.reports_none)
                else getString(R.string.reports_sent, stamp.format(java.util.Date(sent)))
        }
    }

    /** Sockets that can carry the charger: id, socket name and device name, from suplad. */
    private fun askNewPassword() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(this@MainActivity, 20f)
            setPadding(p, p / 2, p, 0)
        }
        val pass = Ui.field(this, getString(R.string.password), password = true)
        val again = Ui.field(this, getString(R.string.password_again), password = true)
        val error = Ui.label(this, "", Ui.SIGNAL).apply { visibility = View.GONE }
        box.addView(pass, Ui.lp(this, 0f))
        box.addView(again, Ui.lp(this, 12f))
        box.addView(error, Ui.lp(this, 10f))
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle(R.string.password_new)
            .setView(box)
            .setPositiveButton(R.string.password_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            // Set here, so a wrong entry keeps the dialog open.
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val problem = when {
                    pass.text.length < 8 -> R.string.error_password
                    pass.text.toString() != again.text.toString() -> R.string.error_password_again
                    else -> 0
                }
                if (problem != 0) {
                    error.text = getString(problem)
                    error.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                dialog.dismiss()
                setNewPassword(pass.text.toString())
            }
        }
        dialog.show()
    }

    private fun setNewPassword(newPassword: String) {
        passwordBusy = true
        passwordNote = 0
        refresh?.invoke()
        Thread {
            var ok = false
            try {
                // In the environment, not on the command line, so it never shows in the process list.
                Shell.suplad(paths, "password", { line ->
                    val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date())
                    paths.appLog.appendText("$time $line\n")
                    if (line.startsWith("suplad: new password set")) ok = true
                }, mapOf("SUPLADROID_PASSWORD" to newPassword))
            } catch (_: Exception) {
            }
            runOnUiThread {
                passwordBusy = false
                passwordNote = if (ok) R.string.password_set else R.string.password_failed
                refresh?.invoke()
            }
        }.start()
    }

    private fun chargerCandidates(): List<Triple<String, String, String>> {
        val list = ArrayList<Triple<String, String, String>>()
        Shell.suplad(paths, listOf("charger", "list"), { line ->
            val f = line.split('\t')
            if (f.size >= 3 && f[0].all { it.isDigit() }) list.add(Triple(f[0], f[1], f[2]))
        })
        return list
    }

    private fun loadCharger() {
        Thread {
            var channel = ""
            try {
                Shell.suplad(paths, "charger", { line ->
                    if (line.startsWith("CHANNEL=")) channel = line.removePrefix("CHANNEL=").trim()
                })
                chargerName = if (channel.isEmpty()) "" else
                    chargerCandidates().firstOrNull { it.first == channel }?.let { "${it.second} (${it.third})" } ?: "ID$channel"
            } catch (_: Exception) {
                chargerName = ""
            }
            runOnUiThread { refresh?.invoke() }
        }.start()
    }

    private fun pickCharger() {
        chargerBusy = true
        refresh?.invoke()
        Thread {
            val list = try { chargerCandidates() } catch (_: Exception) { emptyList() }
            runOnUiThread {
                chargerBusy = false
                refresh?.invoke()
                if (list.isEmpty()) {
                    android.app.AlertDialog.Builder(this).setMessage(R.string.charger_empty)
                        .setPositiveButton(android.R.string.ok, null).show()
                    return@runOnUiThread
                }
                android.app.AlertDialog.Builder(this).setTitle(R.string.charger_pick_title)
                    .setItems(list.map { "${it.second} (${it.third})" }.toTypedArray()) { _, i ->
                        setCharger(listOf("charger", list[i].first))
                    }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
        }.start()
    }

    private fun setCharger(args: List<String>) {
        chargerBusy = true
        chargerName = null
        refresh?.invoke()
        Thread {
            try { Shell.suplad(paths, args, {}) } catch (_: Exception) {}
            chargerBusy = false
            loadCharger()
        }.start()
    }

    private fun plateRow(plate: LinearLayout, label: Int): TextView {
        plate.addView(Ui.rule(this), Ui.ruleLp(this, 16f))
        plate.addView(Ui.label(this, getString(label)), Ui.lp(this, 12f))
        val v = Ui.value(this, "—")
        plate.addView(v, Ui.lp(this, 4f))
        return v
    }

    /** suplad status takes a moment, so it runs every ten seconds off the main thread. */
    /** Every 10 s while running, every 2 s while starting or stopping, to light the lamps one by one. */
    private fun checkServices(state: State) {
        if (state == State.STOPPED) {
            if (services.any { it.second }) services = services.map { it.first to false }
            return
        }
        val now = System.currentTimeMillis()
        val every = if (state == State.STARTING || state == State.STOPPING) 2_000 else 10_000
        if (checkingServices || now - lastServicesCheck < every) return
        lastServicesCheck = now
        checkingServices = true
        Thread {
            val found = ArrayList<Pair<String, Boolean>>()
            try {
                Shell.suplad(paths, "status", { line ->
                    val parts = line.trim().split(Regex("\\s+"))
                    if (parts.size == 2) found.add(parts[0] to (parts[1] == "running"))
                })
            } catch (_: Exception) {
            }
            // While a new version unpacks its programs suplad may not answer at all: keep the list.
            if (found.isNotEmpty()) services = found
            checkingServices = false
        }.start()
    }

    /** Straight from the system, so it is right also while the server is stopped (it writes phone.json only when running). */
    /** Memory and CPU of SuplaDroid, as the supervisor wrote them about a minute ago; null when it is not running. */
    private fun usage(): Pair<String, String>? {
        if (System.currentTimeMillis() - paths.usage.lastModified() > 5 * 60_000L) return null
        val v = runCatching { paths.usage.readText().trim().split(" ").map { it.toLong() } }.getOrNull()
        if (v == null || v.size < 4) return null
        // Non-breaking, so a narrow screen never splits "1,1 GB".
        fun size(kb: Long) = Formatter.formatShortFileSize(this, kb * 1024).replace(' ', '\u00A0')
        return getString(R.string.memory_value, size(v[1]), size(v[2]), size(v[3])) to
            getString(R.string.cpu_value, String.format("%.1f", v[0] / 10.0))
    }

    private fun batteryText(): String? {
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return null
        val charging = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        return getString(if (charging) R.string.status_charging else R.string.status_not_charging, level * 100 / scale)
    }

    private fun accountEmail(): String? = try {
        File(paths.prefix, "var/lib/supladroid/conf/secrets").readLines()
            .firstOrNull { it.startsWith("USER_EMAIL=") }?.substringAfter("=")
    } catch (_: Exception) {
        null
    }

    // --- shared -------------------------------------------------------------------------

    /** The log with a short header about the phone, for a forum post or an e-mail. E-mails are cut out. */
    private fun shareLog() {
        val head = "SuplaDroid ${Updater.installedVersion(this)}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), " +
            "${Build.MANUFACTURER} ${Build.MODEL}"
        val email = Regex("""[\w.+-]+@[\w-]+(\.[\w-]+)+""")
        val body = readLog(0).lines().filter { it.isNotBlank() }.takeLast(200)
            .joinToString("\n") { it.replace(email, "<e-mail>") }
        // The charger and suplad's warnings go to the supervisor's log, among a lot of Cloud output.
        val supervisor = try {
            File(paths.prefix, "var/lib/supladroid/log/supervisor.log").useLines { lines ->
                lines.filter { it.contains("charger") || it.contains("suplad:") }.toList().takeLast(50)
            }.joinToString("\n") { it.replace(email, "<e-mail>") }
        } catch (_: Exception) {
            ""
        }
        val text = if (supervisor.isEmpty()) "$head\n\n$body" else "$head\n\n$body\n\n--- supervisor\n$supervisor"
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "SuplaDroid log")
            .putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, getString(R.string.log_share)))
    }

    /** Every log of the server packed by suplad (e-mails cut out), handed to the app the user picks. */
    private fun shareLogs() {
        logsBusy = true
        logsFailed = false
        refresh?.invoke()
        Thread {
            var made: File? = null
            try {
                Shell.suplad(paths, listOf("logs", "pack"), { line ->
                    if (line.startsWith("suplad: logs saved to ")) made = File(line.substringAfter("saved to ").trim())
                    else if (line.isNotBlank()) {
                        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date())
                        paths.appLog.appendText("$time $line\n")
                    }
                })
            } catch (_: Exception) {
            }
            runOnUiThread {
                logsBusy = false
                val file = made?.takeIf { it.exists() }
                if (file == null) {
                    logsFailed = true
                } else {
                    val uri = LogsProvider.uri(file)
                    val send = Intent(Intent.ACTION_SEND)
                        .setType("application/gzip")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .putExtra(Intent.EXTRA_SUBJECT, "SuplaDroid logs")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = android.content.ClipData.newRawUri(file.name, uri)
                    startActivity(Intent.createChooser(send, getString(R.string.logs_share)))
                }
                refresh?.invoke()
            }
        }.start()
    }

    /** A problem report: a description, a forum nick if the user wants, and every log, to the author's server. */
    private fun askIssue() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(this@MainActivity, 20f)
            setPadding(p, p / 2, p, 0)
        }
        val text = Ui.field(this, getString(R.string.issue_hint)).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            isSingleLine = false
            minLines = 4
            maxLines = 8
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            filters = arrayOf(android.text.InputFilter.LengthFilter(3000))
        }
        val nick = Ui.field(this, getString(R.string.issue_nick)).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            filters = arrayOf(android.text.InputFilter.LengthFilter(40))
        }
        val error = Ui.label(this, getString(R.string.issue_empty), Ui.SIGNAL).apply { visibility = View.GONE }
        box.addView(text, Ui.lp(this, 0f))
        box.addView(nick, Ui.lp(this, 12f))
        box.addView(Ui.body(this, getString(R.string.issue_what), Ui.MUTED), Ui.lp(this, 10f))
        box.addView(error, Ui.lp(this, 10f))
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle(R.string.issue_report)
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.issue_send, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (text.text.isBlank()) {
                    error.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                dialog.dismiss()
                sendIssue(text.text.toString().trim(), nick.text.toString().trim())
            }
        }
        dialog.show()
    }

    private fun sendIssue(text: String, nick: String) {
        issueBusy = true
        issueCode = ""
        issueError = ""
        refresh?.invoke()
        Thread {
            var code = ""
            var problem = ""
            try {
                Shell.suplad(paths, listOf("issue", text) + (if (nick.isEmpty()) emptyList() else listOf(nick)), { line ->
                    val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date())
                    paths.appLog.appendText("$time $line\n")
                    if (line.startsWith("suplad: problem report sent, code ")) code = line.substringAfterLast(' ').trim()
                    else if (line.startsWith("suplad: error: ")) problem = line.removePrefix("suplad: error: ").trim()
                })
            } catch (e: Exception) {
                problem = e.toString()
            }
            runOnUiThread {
                issueBusy = false
                issueCode = code
                issueError = if (code.isEmpty()) problem.ifEmpty { "?" } else ""
                refresh?.invoke()
                if (code.isNotEmpty()) android.app.AlertDialog.Builder(this)
                    .setTitle(R.string.issue_done_title)
                    .setMessage(getString(R.string.issue_done, code))
                    .setPositiveButton(R.string.issue_copy) { _, _ ->
                        getSystemService(android.content.ClipboardManager::class.java)
                            .setPrimaryClip(android.content.ClipData.newPlainText("SuplaDroid", code))
                    }
                    .setNegativeButton(android.R.string.ok, null)
                    .show()
            }
        }.start()
    }

    /** The tick box for the anonymous reports, the same in the wizard and on the status screen. */
    private fun reportsTick(): View {
        val lamp = Ui.lamp(this)
        Ui.setLamp(this, lamp, if (Reports.enabled(this)) Ui.Lamp.MARKED else Ui.Lamp.OFF)
        return Ui.row(this).apply {
            addView(lamp)
            addView(Ui.label(this@MainActivity, getString(R.string.reports_tick), Ui.INK))
            val p = Ui.dp(this@MainActivity, 8f)
            setPadding(0, p, p, p)
            setOnClickListener {
                val on = !Reports.enabled(this@MainActivity)
                Reports.setEnabled(this@MainActivity, on)
                Ui.setLamp(this@MainActivity, lamp, if (on) Ui.Lamp.MARKED else Ui.Lamp.OFF)
                refresh?.invoke()
            }
        }
    }

    private fun logView() = TextView(this).apply {
        typeface = Ui.MONO
        textSize = 11f
        setTextColor(Ui.INK)
        setTextIsSelectable(true)
        visibility = View.GONE
    }

    private fun readLog(from: Long): String {
        val log = paths.appLog
        if (!log.exists()) return ""
        val size = log.length()
        val start = if (from in 1..size) from else maxOf(0L, size - 64 * 1024)
        log.inputStream().use { input ->
            input.skip(start)
            return String(input.readBytes(), Charsets.UTF_8)
        }
    }

    private fun startServer(email: String?, password: String?, restore: File? = null, reason: String? = null) {
        val intent = Intent(this, ServerService::class.java).setAction(ServerService.ACTION_START)
        if (reason != null) intent.putExtra(ServerService.EXTRA_REASON, reason)
        if (restore != null) intent.putExtra(ServerService.EXTRA_RESTORE, restore.absolutePath)
        else {
            if (email != null) intent.putExtra(ServerService.EXTRA_EMAIL, email)
            if (password != null) intent.putExtra(ServerService.EXTRA_PASSWORD, password)
        }
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
    }

    /** suplad writes the backup inside the app; then the user picks where it goes (Downloads, a drive...). */
    private fun makeBackup() {
        backupBusy = true
        backupNote = 0
        refresh?.invoke()
        Thread {
            var made: File? = null
            try {
                Shell.suplad(paths, "backup", { line ->
                    // Into the same log as the server, so "Show log" tells why a backup failed.
                    val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date())
                    paths.appLog.appendText("$time $line\n")
                    if (line.startsWith("suplad: backup saved to ")) made = File(line.substringAfter("saved to ").trim())
                })
            } catch (_: Exception) {
            }
            runOnUiThread {
                backupBusy = false
                val file = made?.takeIf { it.exists() }
                if (file == null) {
                    backupNote = R.string.backup_failed
                } else {
                    pendingBackup = file
                    startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("application/gzip")
                        .putExtra(Intent.EXTRA_TITLE, file.name), REQUEST_BACKUP)
                }
                refresh?.invoke()
            }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        when (requestCode) {
            REQUEST_BACKUP -> {
                val file = pendingBackup ?: return
                pendingBackup = null
                backupName = file.name
                backupNote = R.string.backup_not_saved
                if (resultCode == RESULT_OK && uri != null) {
                    try {
                        contentResolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
                        backupNote = R.string.backup_saved
                    } catch (_: Exception) {
                        backupNote = R.string.backup_failed
                    }
                }
                file.delete()
                refresh?.invoke()
            }
            REQUEST_RESTORE_HERE -> {
                if (resultCode != RESULT_OK || uri == null) return
                val file = File(filesDir, "restore.tar.gz")
                restoreHereNote = R.string.restore_reading
                refresh?.invoke()
                Thread {
                    val info = try {
                        contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
                        Backup.read(file)
                    } catch (_: Exception) {
                        null
                    }
                    runOnUiThread {
                        restoreHereNote = 0
                        if (info == null) {
                            file.delete()
                            restoreHereNote = R.string.restore_bad
                            refresh?.invoke()
                            return@runOnUiThread
                        }
                        offerRestore(file, info, fromPanel = false)
                    }
                }.start()
            }
            REQUEST_RESTORE -> {
                if (resultCode != RESULT_OK || uri == null) return
                val file = File(filesDir, "restore.tar.gz")
                Thread {
                    val info = try {
                        contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
                        Backup.read(file)
                    } catch (_: Exception) {
                        null
                    }
                    runOnUiThread {
                        if (info == null) file.delete()
                        restoreFile = if (info != null) file else null
                        restoreInfo = info
                        restoreError = info == null
                        show(Screen.ACCOUNT)
                    }
                }.start()
            }
        }
    }

    /** Asks before a backup replaces this server; one picked here is dropped on no, one from the panel waits. */
    private fun offerRestore(file: File, info: BackupInfo, fromPanel: Boolean) {
        // A newer Cloud's database cannot be read here: say so now, before the server stops.
        Backup.newerCloud(info, paths)?.let { cloud ->
            if (!fromPanel) file.delete()
            android.app.AlertDialog.Builder(this)
                .setMessage(getString(R.string.restore_newer, cloud))
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        val what = if (info.fromSuplaOs) getString(R.string.restore_from_suplaos, info.created ?: "?")
            else getString(R.string.restore_from_supladroid, info.created ?: "?", info.account ?: "?")
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.restore_here_title)
            .setMessage(what + "\n\n" + getString(R.string.restore_here_warning))
            .setPositiveButton(R.string.restore_here_go) { _, _ ->
                var restore = file
                if (fromPanel) {
                    restore = File(filesDir, "restore.tar.gz")
                    restore.delete()
                    if (!file.renameTo(restore)) return@setPositiveButton
                    discardIncoming()
                }
                ServerService.restoreNote = 0
                startServer(null, null, restore, reason = "restore")
                refresh?.invoke()
            }
            .setNegativeButton(R.string.restore_cancel) { _, _ -> if (!fromPanel) file.delete() }
            .setOnCancelListener { if (!fromPanel) file.delete() }
            .show()
    }

    private fun discardIncoming() {
        paths.incoming.delete()
        File(paths.incoming.parentFile, "info.json").delete()
        refresh?.invoke()
    }

    private fun stopServer() {
        startService(Intent(this, ServerService::class.java).setAction(ServerService.ACTION_STOP))
    }
}
