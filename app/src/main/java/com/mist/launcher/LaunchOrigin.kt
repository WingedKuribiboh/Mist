package com.mist.launcher

import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import java.lang.ref.WeakReference

/**
 * The tile just pressed: its picture zooms up to fill the screen, and the app it opens starts
 * under that, so launching feels like jumping into the artwork.
 */
object LaunchOrigin {
    private const val ZOOM_MS = 460L
    private const val START_AT_MS = 260L

    private val main = Handler(Looper.getMainLooper())
    private var view: WeakReference<View>? = null
    private var area: Rect? = null
    private var picture: Bitmap? = null
    private var at = 0L
    private var cover: ZoomView? = null

    fun mark(source: View, bounds: Rect) {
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
        val zoom = ZoomView(context, shot, RectF(r), root.width.toFloat(), root.height.toFloat())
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
        val bundle = options.toBundle()
        main.postDelayed({
            runCatching { context.startActivity(intent, bundle) }.onFailure { clear() }
        }, START_AT_MS)
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ZOOM_MS
            interpolator = PathInterpolator(0.3f, 0f, 0.2f, 1f)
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

    private class ZoomView(
        context: Context,
        private val bitmap: Bitmap,
        private val from: RectF,
        private val w: Float,
        private val h: Float,
    ) : View(context) {
        var fraction = 0f
            set(value) { field = value; invalidate() }

        override fun onDraw(canvas: Canvas) {
            val f = fraction
            // The picture ends as large as fits the screen, with the rest going dark around it.
            val fit = minOf(w / from.width(), h / from.height())
            val endW = from.width() * fit
            val endH = from.height() * fit
            val toL = (w - endW) / 2f
            val toT = (h - endH) / 2f
            val l = from.left + (toL - from.left) * f
            val t = from.top + (toT - from.top) * f
            val r = from.right + (toL + endW - from.right) * f
            val b = from.bottom + (toT + endH - from.bottom) * f
            canvas.drawColor(android.graphics.Color.argb((235 * f).toInt(), 0, 0, 0))
            canvas.drawBitmap(bitmap, null, RectF(l, t, r, b), paint)
        }

        private val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
    }
}
