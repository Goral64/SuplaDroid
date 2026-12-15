package pl.supladroid

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.net.Uri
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
import org.json.JSONObject
import java.io.File
import pl.supladroid.ServerService.Companion.State

/**
 * The only screen. Until the server is set up it is a short wizard (what it is, account,
 * background work, install); after that it shows the state of the server.
 */
class MainActivity : Activity() {
    private lateinit var paths: Paths
    private val handler = Handler(Looper.getMainLooper())

    private enum class Screen { WELCOME, ACCOUNT, BACKGROUND, PROGRESS, STATUS }
    private var screen: Screen? = null

    // Kept only while the wizard is open; suplad setup stores what it needs.
    private var email = ""
    private var password = ""

    /** Size of the log when the install started, so old runs do not count as progress. */
    private var logStart = 0L
    private var showLog = false
    @Volatile private var services: List<Pair<String, Boolean>> = emptyList()
    private var lastServicesCheck = 0L

    private var refresh: (() -> Unit)? = null
    private val tick = object : Runnable {
        override fun run() {
            val wanted = wantedScreen()
            if (wanted != screen && screen != Screen.WELCOME && screen != Screen.ACCOUNT && screen != Screen.BACKGROUND) {
                show(wanted)
            } else {
                refresh?.invoke()
            }
            handler.postDelayed(this, 1000)
        }
    }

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
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    private fun wantedScreen(): Screen = when {
        ServerService.state == State.STARTING && !paths.configured -> Screen.PROGRESS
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
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Ui.PAPER)
            isFillViewport = true
            addView(content)
        })
        refresh?.invoke()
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
     * Android 7+ and 64-bit need no check: the app would not have installed otherwise.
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
        line(Ui.Lamp.ON, getString(R.string.phone_android, Build.VERSION.RELEASE))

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
        if (bad) {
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
        content.addView(Ui.spacer(this, 0f), LinearLayout.LayoutParams(1, 0, 1f))
        content.addView(Ui.button(this, getString(R.string.next)) {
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
        content.addView(Ui.spacer(this, 0f), LinearLayout.LayoutParams(1, 0, 1f))
        content.addView(Ui.button(this, getString(R.string.install)) {
            logStart = if (paths.appLog.exists()) paths.appLog.length() else 0L
            startServer(email, password)
            show(Screen.PROGRESS)
        }, Ui.lp(this, 24f))
    }

    // --- install progress ---------------------------------------------------------------

    private val stages = listOf(
        R.string.stage_programs to listOf("Unpacking the server programs", "replacing the server programs"),
        R.string.stage_database to listOf("creating a certificate", "initializing the database files", "preparing the database"),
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
                paths.configured -> startServer(null, null)
                email.isNotEmpty() && password.isNotEmpty() -> {
                    logStart = if (paths.appLog.exists()) paths.appLog.length() else 0L
                    startServer(email, password)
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
        val plate = Ui.plate(this)
        plate.addView(Ui.label(this, getString(R.string.status_address)))
        val address = Ui.value(this, "", 34f)
        plate.addView(address, Ui.lp(this, 6f))
        val note = Ui.body(this, "", Ui.MUTED)
        plate.addView(note, Ui.lp(this, 4f))
        val cloud = plateRow(plate, R.string.status_cloud)
        val devices = plateRow(plate, R.string.status_devices)
        val account = plateRow(plate, R.string.status_account)
        account.text = accountEmail() ?: "—"
        content.addView(plate, Ui.lp(this))

        content.addView(Ui.label(this, getString(R.string.status_services)), Ui.lp(this, 28f))
        val grid = Ui.column(this)
        content.addView(grid, Ui.lp(this, 10f))

        content.addView(Ui.label(this, getString(R.string.status_battery)), Ui.lp(this, 24f))
        val battery = Ui.value(this, "—")
        content.addView(battery, Ui.lp(this, 8f))

        val log = logView()
        content.addView(log, Ui.lp(this, 20f))
        content.addView(Ui.spacer(this, 0f), LinearLayout.LayoutParams(1, 0, 1f))

        val buttons = Ui.row(this)
        val toggle = Ui.quietButton(this, "") {}
        val action = Ui.button(this, "") {}
        buttons.addView(toggle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = Ui.dp(this@MainActivity, 12f)
        })
        buttons.addView(action, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(buttons, Ui.lp(this, 24f))
        toggle.setOnClickListener { showLog = !showLog; refresh?.invoke() }

        refresh = {
            val state = ServerService.state
            val running = state == State.RUNNING
            val ip = ServerService.address
            address.text = if (running && ip != null) ip else "—"
            note.text = when (state) {
                State.RUNNING -> if (ip == null) getString(R.string.status_no_network) else ""
                State.STARTING -> getString(R.string.status_starting)
                State.STOPPING -> getString(R.string.status_stopping)
                State.FAILED -> getString(R.string.state_failed)
                State.STOPPED -> getString(R.string.status_stopped)
            }
            note.visibility = if (note.text.isEmpty()) View.GONE else View.VISIBLE
            cloud.text = if (running && ip != null) "http://$ip:8080" else "—"
            devices.text = if (running && ip != null) "$ip  ·  2016 TLS, 2015" else "—"
            battery.text = batteryText() ?: "—"

            checkServices(running)
            grid.removeAllViews()
            for ((name, on) in services) {
                val line = Ui.row(this)
                val lamp = Ui.lamp(this)
                Ui.setLamp(this, lamp, if (!running) Ui.Lamp.OFF else if (on) Ui.Lamp.ON else Ui.Lamp.FAILED)
                line.addView(lamp)
                val label = resources.getIdentifier("service_" + name.replace('-', '_'), "string", packageName)
                line.addView(Ui.body(this, if (label != 0) getString(label) else name))
                grid.addView(line, Ui.lp(this, 6f))
            }

            log.visibility = if (showLog) View.VISIBLE else View.GONE
            if (showLog) log.text = readLog(0).lines().filter { it.isNotBlank() }.takeLast(40).joinToString("\n")
            toggle.text = getString(if (showLog) R.string.log_hide else R.string.log_show).uppercase()

            val busy = state == State.STARTING || state == State.STOPPING
            action.isEnabled = !busy
            action.text = getString(if (running) R.string.stop else R.string.start).uppercase()
            action.setOnClickListener { if (running) stopServer() else startServer(null, null) }
        }
    }

    private fun plateRow(plate: LinearLayout, label: Int): TextView {
        plate.addView(Ui.rule(this), Ui.ruleLp(this, 16f))
        plate.addView(Ui.label(this, getString(label)), Ui.lp(this, 12f))
        val v = Ui.value(this, "—")
        plate.addView(v, Ui.lp(this, 4f))
        return v
    }

    /** suplad status takes a moment, so it runs every ten seconds off the main thread. */
    private fun checkServices(running: Boolean) {
        val now = System.currentTimeMillis()
        if (!running || now - lastServicesCheck < 10_000) return
        lastServicesCheck = now
        Thread {
            val found = ArrayList<Pair<String, Boolean>>()
            try {
                Shell.suplad(paths, "status", { line ->
                    val parts = line.trim().split(Regex("\\s+"))
                    if (parts.size == 2) found.add(parts[0] to (parts[1] == "running"))
                })
            } catch (_: Exception) {
            }
            services = found
        }.start()
    }

    private fun batteryText(): String? = try {
        val json = JSONObject(paths.phoneJson.readText())
        val level = json.getInt("battery")
        getString(if (json.getInt("charging") == 1) R.string.status_charging else R.string.status_not_charging, level)
    } catch (_: Exception) {
        null
    }

    private fun accountEmail(): String? = try {
        File(paths.prefix, "var/lib/supladroid/conf/secrets").readLines()
            .firstOrNull { it.startsWith("USER_EMAIL=") }?.substringAfter("=")
    } catch (_: Exception) {
        null
    }

    // --- shared -------------------------------------------------------------------------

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

    private fun startServer(email: String?, password: String?) {
        val intent = Intent(this, ServerService::class.java).setAction(ServerService.ACTION_START)
        if (email != null) intent.putExtra(ServerService.EXTRA_EMAIL, email)
        if (password != null) intent.putExtra(ServerService.EXTRA_PASSWORD, password)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
    }

    private fun stopServer() {
        startService(Intent(this, ServerService::class.java).setAction(ServerService.ACTION_STOP))
    }
}
