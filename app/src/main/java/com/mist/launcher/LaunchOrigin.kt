package com.mist.launcher

import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.window.SplashScreen
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import java.lang.ref.WeakReference

/**
 * The tile just pressed turns into a portal ringed in its art's glow, the camera dives into it, and the app it
 * opens fades in on the other side. See [PortalView] for the picture itself.
 */
object LaunchOrigin {
    private const val DIVE_MS = 760L
    /** How far into the dive the app is started, so that it loads while the camera is still moving. */
    private const val START_AT = 0.45f

    private val main = Handler(Looper.getMainLooper())
    private var view: WeakReference<View>? = null
    private var area: Rect? = null
    private var picture: Bitmap? = null
    private var glow = 0
    private var at = 0L
    private var cover: PortalView? = null

    fun mark(source: View, bounds: Rect, color: Int) {
        glow = color
        view = WeakReference(source)
        area = bounds
        at = SystemClock.uptimeMillis()
        picture = runCatching { crop(source.rootView, bounds) }.getOrNull()
    }

    private fun crop(root: View, r: Rect): Bitmap? {
        if (r.width() <= 0 || r.height() <= 0 || root.width <= 0 || root.height <= 0) return null
        val whole = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(whole))
        val box = Rect(r)
        if (!box.intersect(0, 0, whole.width, whole.height) || box.width() < 2 || box.height() < 2) return null
        return Bitmap.createBitmap(whole, box.left, box.top, box.width(), box.height())
    }

    /** Starts [intent], zooming the pressed tile first if there was one a moment ago. */
    fun start(context: Context, intent: Intent) {
        val source = view?.get()
        val shot = picture
        val r = area
        val fresh = SystemClock.uptimeMillis() - at < 1500
        view = null
        area = null
        picture = null
        val root = source?.rootView as? ViewGroup
        if (root == null || shot == null || r == null || !fresh) {
            context.startActivity(intent)
            return
        }
        val zoom = PortalView(context, shot, RectF(r), root.width.toFloat(), root.height.toFloat(), glow)
        cover?.let { (it.parent as? ViewGroup)?.removeView(it) }
        cover = zoom
        root.addView(zoom, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // The task form, or opening a whole task keeps the system's own slide.
        val options = runCatching {
            ActivityOptions::class.java.getMethod(
                "makeCustomTaskAnimation", Context::class.java, Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType, Handler::class.java,
                Class.forName("android.app.ActivityOptions\$OnAnimationStartedListener"),
                Class.forName("android.app.ActivityOptions\$OnAnimationFinishedListener"),
            ).invoke(null, context, R.anim.launch_in, R.anim.launch_hold, null, null, null) as ActivityOptions
        }.getOrElse { ActivityOptions.makeCustomAnimation(context, R.anim.launch_in, R.anim.launch_hold) }
        // The dive is the splash screen: without this, Android puts the app's icon up between it and the app.
        if (Build.VERSION.SDK_INT >= 33) options.setSplashScreenStyle(SplashScreen.SPLASH_SCREEN_STYLE_SOLID_COLOR)
        val bundle = options.toBundle()
        // The dive runs at the system's animation speed, so the wait before starting the app has to as well.
        val speed = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        main.postDelayed({
            runCatching { context.startActivity(intent, bundle) }.onFailure { clear() }
        }, (DIVE_MS * START_AT * speed).toLong())
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = DIVE_MS
            // Each part of the dive eases on its own.
            interpolator = LinearInterpolator()
            addUpdateListener { zoom.fraction = it.animatedValue as Float }
            start()
        }
        // The app is up behind it by now; if it is slow, the picture waits for it.
        main.postDelayed({ if (cover === zoom) clear() }, 3000)
    }

    /** Takes the picture away, with a short fade. Called when Mist is left or the launch failed. */
    fun clear(now: Boolean = false) {
        val zoom = cover ?: return
        cover = null
        if (now) {
            (zoom.parent as? ViewGroup)?.removeView(zoom)
            return
        }
        zoom.animate().alpha(0f).setDuration(180).withEndAction {
            (zoom.parent as? ViewGroup)?.removeView(zoom)
        }.start()
    }
}
