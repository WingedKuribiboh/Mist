package com.mist.launcher.keyboard

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Also the IME's own "settings" target (`method.xml`'s settingsActivity), so the system's own
 * input-method picker has somewhere to send you besides Mist's full Settings screen. */
class KeyboardHelpActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 32, 48, 32)
        }
        fun pill(color: Int, stroke: Int? = null, radius: Float = 999f) = GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
            if (stroke != null) setStroke(4, stroke)
        }
        fun button(label: String, onClick: () -> Unit) = column.addView(Button(this).apply {
            text = label
            setTextColor(TEXT)
            background = pill(Color.parseColor("#243341"))
            setOnClickListener { onClick() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 16 })
        column.addView(TextView(this).apply {
            text = "MIST KEYBOARD"
            setTextColor(TEXT)
            textSize = 22f
            letterSpacing = 0.08f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        column.addView(TextView(this).apply { text = HELP; setTextColor(Color.parseColor("#8A96A0")) })
        button("1. Turn on Mist Keyboard") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        button("2. Switch to Mist Keyboard") {
            getSystemService(InputMethodManager::class.java).showInputMethodPicker()
        }
        fun field(hintText: String) = column.addView(EditText(this).apply {
            hint = hintText
            setTextColor(TEXT)
            setHintTextColor(Color.parseColor("#8A96A0"))
            setPadding(32, 24, 32, 24)
            background = pill(Color.BLACK, Color.parseColor("#66C0F4"), 12f)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 24 })
        field("3. Type here to try it")
        field("Low box: the screen slides up to keep this visible")
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.BLACK); addView(column) })
    }

    private companion object {
        val TEXT = Color.parseColor("#E8EEF3")
        val HELP = """
            D-pad + A: pick and press a key
            Left / right stick: move a cursor; L2 / R2 or stick click presses under it
            X: backspace    Y: space    B: close
            L1 / R1: move the text cursor
            L2: shift    R2: enter    (when no stick cursor is showing)
            Select: emoji and symbols    Start: move keyboard to top or bottom
            Select + X: open or close (in a text field)
        """.trimIndent()
    }
}
