package com.mist.launcher

import android.accessibilityservice.AccessibilityService
import android.animation.ObjectAnimator
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.ScrollView
import com.mist.launcher.sidepanel.Cues
import com.mist.launcher.sidepanel.StatusStrip
import com.mist.launcher.sidepanel.Style
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Draws Mist's side menu over whatever app is in front when the controller's Back button is pressed.
 * It only watches that one button and which app is in front; it never reads what is on screen.
 */
class MenuOverlayService : AccessibilityService() {
    companion object {
        /** Mirrors the "Menu over other apps" setting so the service can follow it without the UI running. */
        @Volatile var enabled = true

        fun isRunning(context: Context): Boolean {
            val flat = android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                ?: return false
            val mine = ComponentName(context, MenuOverlayService::class.java).flattenToString()
            return flat.split(':').any { it.equals(mine, ignoreCase = true) }
        }
    }

    private var foreground = ""
    private var panel: View? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        enabled = getSharedPreferences("mist_overlay", MODE_PRIVATE).getBoolean("enabled", true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == "android" || pkg.startsWith("com.android.systemui") || pkg == packageName && panel != null) return
        foreground = pkg
    }

    override fun onInterrupt() = hide()

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!enabled || event.keyCode != KeyEvent.KEYCODE_BACK || !event.isFromSource(InputDevice.SOURCE_GAMEPAD)) return false
        if (panel != null) {
            if (event.action == KeyEvent.ACTION_UP) hide()
            return true
        }
        // Inside Mist the Back button already opens its own menu.
        if (foreground == packageName) return false
        if (event.action == KeyEvent.ACTION_UP) show()
        return true
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun show() {
        if (panel != null) return
        val look = getSharedPreferences("mist_overlay", MODE_PRIVATE)
        Style.oled(look.getBoolean("oled", false))
        StatusStrip.hide(look.getStringSet("hiddenIcons", emptySet()).orEmpty())
        val root = object : FrameLayout(this) {
            override fun dispatchKeyEvent(e: KeyEvent): Boolean {
                // A presses the highlighted entry, B closes; the d-pad moves between entries on its own.
                if (e.keyCode == KeyEvent.KEYCODE_BUTTON_A && e.action == KeyEvent.ACTION_UP) {
                    findFocus()?.performClick()
                    return true
                }
                if ((e.keyCode == KeyEvent.KEYCODE_BUTTON_B || e.keyCode == KeyEvent.KEYCODE_BACK) && e.action == KeyEvent.ACTION_UP) {
                    hide()
                    return true
                }
                return super.dispatchKeyEvent(e)
            }
        }
        root.setBackgroundColor(Color.argb(102, 0, 0, 0))
        root.setOnClickListener { hide() }

        // The same layout as Mist's own menu and the side panel: header, cards, button hints.
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Style.backdrop()
            isClickable = true
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Style.MARGIN), dp(10), dp(12), dp(8))
        }
        header.gravity = Gravity.CENTER_VERTICAL or Gravity.END
        header.addView(StatusStrip(this).apply {
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                cornerRadius = dp(Style.PILL).toFloat()
                setColor(Color.argb(89, 0, 0, 0))
            }
        })
        sheet.addView(header)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(4))
            clipChildren = false
            clipToPadding = false
        }
        sheet.addView(ScrollView(this).apply { isFillViewport = true; addView(column) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        sheet.addView(TextView(this).apply {
            text = "A Select    B Close"
            textSize = 11f
            setTextColor(Style.DIM)
            setBackgroundColor(Color.argb(89, 0, 0, 0))
            setPadding(dp(Style.MARGIN), dp(6), dp(Style.MARGIN), dp(6))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        var first: View? = null
        fun entry(label: String, action: () -> Unit) {
            val view = TextView(this).apply {
                text = label
                textSize = 15f
                setTextColor(Style.TEXT)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), 0, dp(16), 0)
                isFocusable = true
                isFocusableInTouchMode = true
                isClickable = true
                defaultFocusHighlightEnabled = false
                fun paint(focused: Boolean) {
                    background = if (focused) Style.focused(context, Style.CARD, Style.RADIUS) else GradientDrawable().apply {
                        cornerRadius = dp(Style.RADIUS).toFloat()
                        setColor(Style.CARD)
                    }
                }
                paint(false)
                setOnFocusChangeListener { _, focused ->
                    paint(focused)
                    // The first entry takes focus before the menu is up; opening has its own sound.
                    if (focused && panel != null) Cues.play(Cues.Cue.MOVE)
                }
                setOnClickListener { action() }
            }
            column.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply { bottomMargin = dp(8) })
            if (first == null) first = view
        }
        entry("Back to app") { hide() }
        for (section in listOf(Section.HOME, Section.LIBRARY, Section.DISCORD, Section.STORE, Section.SETTINGS)) {
            entry(section.label) {
                hide()
                startActivity(
                    Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                        .putExtra(MainActivity.EXTRA_SECTION, section.name),
                )
            }
        }
        root.addView(sheet, FrameLayout.LayoutParams(dp(304), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START))

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        (getSystemService(WINDOW_SERVICE) as WindowManager).addView(root, params)
        panel = root
        first?.requestFocus()
        Cues.enabled = look.getBoolean("sounds", true)
        Cues.play(Cues.Cue.OPEN)
        sheet.translationX = -dp(304).toFloat()
        sheet.animate().translationX(0f).setDuration(240).setInterpolator(DecelerateInterpolator(2f)).start()
        root.background.alpha = 0
        ObjectAnimator.ofInt(root.background, "alpha", 0, 102).setDuration(200).start()
    }

    private fun hide() {
        val view = panel ?: return
        panel = null
        Cues.play(Cues.Cue.BACK)
        val remove = Runnable { runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(view) } }
        val sheet = (view as ViewGroup).getChildAt(0)
        sheet.animate().translationX(-sheet.width.toFloat()).setDuration(190).setInterpolator(AccelerateInterpolator(1.5f)).withEndAction(remove).start()
        ObjectAnimator.ofInt(view.background, "alpha", 0).setDuration(190).start()
    }

    override fun onDestroy() {
        hide()
        super.onDestroy()
    }
}
