package com.mist.launcher

import android.accessibilityservice.AccessibilityService
import android.animation.ObjectAnimator
import com.mist.launcher.sidepanel.Cues
import com.mist.launcher.sidepanel.MenuView
import com.mist.launcher.sidepanel.PanelMotion
import com.mist.launcher.sidepanel.StatusStrip
import com.mist.launcher.sidepanel.Style
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout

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
        lateinit var sheet: MenuView
        val root = object : FrameLayout(this) {
            override fun dispatchKeyEvent(e: KeyEvent) = sheet.handleKey(e) || super.dispatchKeyEvent(e)
        }
        root.setBackgroundColor(Color.argb(102, 0, 0, 0))
        root.defaultFocusHighlightEnabled = false
        root.setOnClickListener { hide() }
        sheet = MenuView(this, null, false, { section ->
            hide()
            startActivity(
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    .putExtra(MainActivity.EXTRA_SECTION, section),
            )
        }, { hide() })
        root.addView(sheet, FrameLayout.LayoutParams(dp(MenuView.WIDTH_DP), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START))

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        (getSystemService(WINDOW_SERVICE) as WindowManager).addView(root, params)
        panel = root
        Cues.enabled = look.getBoolean("sounds", true)
        Cues.play(Cues.Cue.OPEN)
        sheet.translationX = -dp(MenuView.WIDTH_DP).toFloat()
        sheet.animate().translationX(0f).setDuration(PanelMotion.OPEN_MS.toLong())
            .setInterpolator { PanelMotion.ease(PanelMotion.settle(it)) }.start()
        root.background.alpha = 0
        ObjectAnimator.ofInt(root.background, "alpha", 0, 102).setDuration(PanelMotion.OPEN_MS.toLong()).start()
    }

    private fun hide() {
        val view = panel ?: return
        panel = null
        Cues.play(Cues.Cue.BACK)
        val remove = Runnable { runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(view) } }
        val sheet = (view as ViewGroup).getChildAt(0)
        sheet.animate().translationX(-sheet.width.toFloat()).setDuration(PanelMotion.CLOSE_MS.toLong())
            .setInterpolator { PanelMotion.ease(PanelMotion.settle(it)) }.withEndAction(remove).start()
        ObjectAnimator.ofInt(view.background, "alpha", 0).setDuration(PanelMotion.CLOSE_MS.toLong()).start()
    }

    override fun onDestroy() {
        hide()
        super.onDestroy()
    }
}
