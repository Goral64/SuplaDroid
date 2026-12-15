package pl.supladroid

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The look of the app: a device rating plate. Warm paper, ink, thin rules, one signal colour.
 * Everything is built in code, so the screens stay in one place and need no support libraries.
 */
object Ui {
    val PAPER = Color.parseColor("#EFEBE3")
    val PLATE = Color.parseColor("#F8F6F1")
    val INK = Color.parseColor("#22211F")
    val MUTED = Color.parseColor("#6E6A62")
    val RULE = Color.parseColor("#C9C3B6")
    val SIGNAL = Color.parseColor("#C9701E")
    val GOOD = Color.parseColor("#4C9A4E")
    val BAD = Color.parseColor("#A8322A")

    val SERIF: Typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    val MONO: Typeface = Typeface.MONOSPACE
    val MONO_BOLD: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

    fun dp(context: Context, v: Float) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics).toInt()

    fun column(context: Context, padding: Float = 0f) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val p = dp(context, padding)
        setPadding(p, p, p, p)
    }

    fun row(context: Context) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    /** Small uppercase label, like the captions stamped on a plate. */
    fun label(context: Context, text: String, color: Int = MUTED) = TextView(context).apply {
        this.text = text.uppercase()
        typeface = MONO
        textSize = 11f
        letterSpacing = 0.12f
        setTextColor(color)
    }

    fun title(context: Context, text: String) = TextView(context).apply {
        this.text = text
        typeface = SERIF
        textSize = 30f
        setTextColor(INK)
        setLineSpacing(0f, 1.05f)
    }

    fun body(context: Context, text: CharSequence, color: Int = INK) = TextView(context).apply {
        this.text = text
        textSize = 16f
        setTextColor(color)
        setLineSpacing(0f, 1.25f)
    }

    fun value(context: Context, text: String, size: Float = 16f) = TextView(context).apply {
        this.text = text
        typeface = MONO_BOLD
        textSize = size
        setTextColor(INK)
        setTextIsSelectable(true)
    }

    /** A horizontal hairline. */
    fun rule(context: Context) = View(context).apply {
        setBackgroundColor(RULE)
    }

    /** The plate itself: a lighter panel with a thin ink edge and nearly square corners. */
    fun plate(context: Context) = column(context, 18f).apply {
        background = GradientDrawable().apply {
            setColor(PLATE)
            setStroke(dp(context, 1.5f), INK)
            cornerRadius = dp(context, 2f).toFloat()
        }
    }

    fun spacer(context: Context, height: Float) = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(context, height))
    }

    private fun box(context: Context, fill: Int, stroke: Int) = GradientDrawable().apply {
        setColor(fill)
        setStroke(dp(context, 1.5f), stroke)
        cornerRadius = dp(context, 2f).toFloat()
    }

    /** Ink block with paper letters, greyed out while disabled. */
    fun button(context: Context, text: String, onClick: () -> Unit) = TextView(context).apply {
        this.text = text.uppercase()
        typeface = MONO_BOLD
        textSize = 14f
        letterSpacing = 0.1f
        gravity = Gravity.CENTER
        setTextColor(PLATE)
        val p = dp(context, 14f)
        setPadding(p, p, p, p)
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), box(context, SIGNAL, SIGNAL))
            addState(intArrayOf(-android.R.attr.state_enabled), box(context, RULE, RULE))
            addState(intArrayOf(), box(context, INK, INK))
        }
        isClickable = true
        setOnClickListener { onClick() }
    }

    /** Outlined variant for the less important action. */
    fun quietButton(context: Context, text: String, onClick: () -> Unit) = TextView(context).apply {
        this.text = text.uppercase()
        typeface = MONO_BOLD
        textSize = 13f
        letterSpacing = 0.1f
        gravity = Gravity.CENTER
        setTextColor(INK)
        val p = dp(context, 12f)
        setPadding(p, p, p, p)
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), box(context, RULE, INK))
            addState(intArrayOf(), box(context, Color.TRANSPARENT, INK))
        }
        isClickable = true
        setOnClickListener { onClick() }
    }

    fun field(context: Context, hint: String, password: Boolean = false) = EditText(context).apply {
        this.hint = hint
        textSize = 17f
        typeface = MONO
        setTextColor(INK)
        setHintTextColor(MUTED)
        inputType = if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        val p = dp(context, 12f)
        setPadding(p, p, p, p)
        background = box(context, PLATE, INK)
        isSingleLine = true
        // setSingleLine replaces the transformation, so the dots go on after it.
        if (password) transformationMethod = PasswordTransformationMethod.getInstance()
    }

    /** Square indicator lamp: filled when on, hollow when off, signal colour while busy; also a tick box. */
    fun lamp(context: Context) = View(context).apply {
        val s = dp(context, 12f)
        layoutParams = LinearLayout.LayoutParams(s, s).apply { rightMargin = dp(context, 12f) }
    }

    fun setLamp(context: Context, lamp: View, state: Lamp) {
        lamp.background = when (state) {
            Lamp.ON -> box(context, GOOD, GOOD)
            Lamp.BUSY -> box(context, SIGNAL, SIGNAL)
            Lamp.FAILED -> box(context, PLATE, SIGNAL)
            Lamp.OFF -> box(context, Color.TRANSPARENT, MUTED)
            Lamp.MARKED -> box(context, INK, INK)
            Lamp.BAD -> box(context, BAD, BAD)
        }
    }

    enum class Lamp { ON, BUSY, FAILED, OFF, MARKED, BAD }

    /** "STEP 2 / 4" and a row of segments, the filled ones done. */
    fun stepper(context: Context, step: Int, count: Int, caption: String): View {
        val box = column(context)
        val top = row(context)
        top.addView(label(context, caption), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(label(context, context.getString(R.string.app_name)))
        box.addView(top, lp(context))
        val bar = row(context)
        for (i in 1..count) {
            bar.addView(View(context).apply {
                setBackgroundColor(if (i <= step) INK else RULE)
            }, LinearLayout.LayoutParams(0, dp(context, 4f), 1f).apply {
                if (i < count) rightMargin = dp(context, 6f)
            })
        }
        box.addView(bar, lp(context, 10f))
        return box
    }

    /** Layout for a [rule]: full width, one hairline high. */
    fun ruleLp(context: Context, top: Float) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1f)
    ).apply { topMargin = dp(context, top) }

    fun lp(context: Context, top: Float = 0f) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(context, top) }
}
