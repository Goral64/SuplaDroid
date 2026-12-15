package pl.supladroid

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Test screen: account fields, start/stop and the log. A proper setup wizard comes later. */
class MainActivity : Activity() {
    private lateinit var paths: Paths
    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView
    private val handler = Handler(Looper.getMainLooper())
    private var shown = -1L

    private val refresh = object : Runnable {
        override fun run() {
            val size = if (paths.appLog.exists()) paths.appLog.length() else 0L
            if (size != shown) {
                shown = size
                logView.text = if (size > 0) paths.appLog.readText().takeLast(20000) else ""
                scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
            }
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        paths = Paths(this)
        val pad = (16 * resources.displayMetrics.density).toInt()

        val email = EditText(this).apply {
            hint = getString(R.string.email)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }
        val password = EditText(this).apply {
            hint = getString(R.string.password)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val start = Button(this).apply {
            text = getString(R.string.start)
            setOnClickListener {
                val intent = Intent(this@MainActivity, ServerService::class.java)
                    .setAction(ServerService.ACTION_START)
                    .putExtra(ServerService.EXTRA_EMAIL, email.text.toString().trim())
                    .putExtra(ServerService.EXTRA_PASSWORD, password.text.toString())
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
            }
        }
        val stop = Button(this).apply {
            text = getString(R.string.stop)
            setOnClickListener {
                startService(Intent(this@MainActivity, ServerService::class.java).setAction(ServerService.ACTION_STOP))
            }
        }
        logView = TextView(this).apply {
            setTextIsSelectable(true)
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 11f
        }
        scroll = ScrollView(this).apply { addView(logView) }

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(start)
            addView(stop)
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(email)
            addView(password)
            addView(buttons)
            addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        })
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }
}
