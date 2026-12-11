package com.mist.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * The launch transition, drawn for a [fraction] from 0 to 1 in three overlapping parts:
 * the tile at [from] widens into a portal shaped like the screen, which opens out to the edges as the camera rushes
 * into it past frames of light, and the art, now filling the screen, takes on the glow that the app fades in over.
 */
class PortalView(
    context: Context,
    private val art: Bitmap,
    private val from: RectF,
    private val w: Float,
    private val h: Float,
    private val glow: Int,
) : View(context) {
    var fraction = 0f
        set(value) { field = value; invalidate() }

    /** When the dive finished. Until the app covers it, the art keeps easing closer instead of standing still. */
    private var arrived = 0L

    private val dp = resources.displayMetrics.density
    private val shader = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    private val matrix = Matrix()
    private val box = RectF()
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).also { it.shader = shader }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bright = mix(glow, Color.WHITE, 0.4f)

    override fun onDraw(canvas: Canvas) {
        val t = fraction
        val gather = smooth(0f, 0.42f, t)
        val dive = ((t - 0.3f) / 0.7f).coerceIn(0f, 1f)
        // The camera speeds up as it goes in.
        val push = dive.pow(2.2f)
        val wash = smooth(0.76f, 0.988f, t)
        var drift = 0f
        if (t >= 1f) {
            val now = SystemClock.uptimeMillis()
            if (arrived == 0L) arrived = now
            drift = 1f - exp(-(now - arrived) / 600f)
            postInvalidateOnAnimation()
        }

        canvas.drawColor(alpha(Color.BLACK, smooth(0f, 0.35f, t) * 0.94f))

        // From the tile's shape to a smaller screen in the middle, then out to the edges of the real one.
        val open = ((t - 0.3f) / 0.48f).coerceIn(0f, 1f).pow(1.7f)
        val width = lerp(lerp(from.width(), w * 0.62f, gather), w, open)
        val height = lerp(lerp(from.height(), h * 0.62f, gather), h, open)
        val corner = lerp(12f, 20f, gather) * dp * (1f - open)
        val x = lerp(from.centerX(), w / 2f, gather)
        val y = lerp(from.centerY(), h / 2f, gather)
        box.set(x - width / 2f, y - height / 2f, x + width / 2f, y + height / 2f)

        // The art's own glow, swelling as the portal opens.
        val step = (2f + 5f * gather) * dp
        for (i in 8 downTo 1) {
            val out = i * step
            paint.color = alpha(glow, 0.085f * (1f - wash))
            canvas.drawRoundRect(box.left - out, box.top - out, box.right + out, box.bottom + out, corner + out, corner + out, paint)
        }

        // The art coming closer, with fainter larger copies of it streaking outwards.
        val cover = max(width / art.width, height / art.height)
        for (copy in 0..3) {
            val strength = if (copy == 0) 1f else dive * 0.4f / copy
            if (strength <= 0.01f) continue
            val zoom = cover * (1f + 0.7f * push + 0.35f * drift) * (1f + copy * 0.1f * dive)
            matrix.reset()
            matrix.postTranslate(-art.width / 2f, -art.height / 2f)
            matrix.postScale(zoom, zoom)
            matrix.postTranslate(x, y)
            shader.setLocalMatrix(matrix)
            artPaint.alpha = (255 * strength).toInt()
            canvas.drawRoundRect(box, corner, corner, artPaint)
        }

        // Light spilling in from the frame gives the portal its depth.
        val band = 7f * dp
        line.strokeWidth = band
        for (i in 0..5) {
            val inset = (i + 0.5f) * band
            line.color = alpha(glow, 0.62f * (1f - i / 6f) * gather)
            canvas.drawRoundRect(
                box.left + inset, box.top + inset, box.right - inset, box.bottom - inset,
                max(0f, corner - inset), max(0f, corner - inset), line,
            )
        }
        line.strokeWidth = (2f + 6f * gather) * dp
        line.color = alpha(bright, 1f - wash)
        canvas.drawRoundRect(box, corner, corner, line)

        // Frames of the same light rushing past the camera.
        if (dive > 0f) {
            for (i in 0..3) {
                val p = (dive * dive * 2.4f + i / 4f) % 1f
                val strength = sin(PI.toFloat() * p) * 0.6f * smooth(0f, 0.25f, dive) * (1f - wash)
                line.strokeWidth = (2f + 16f * p) * dp
                line.color = alpha(if (i % 2 == 0) bright else glow, strength)
                val size = 0.1f * exp(3f * p)
                val round = 60f * dp * size
                canvas.drawRoundRect(x - w * size, y - h * size, x + w * size, y + h * size, round, round, line)
            }
        }

        // Through: the art still fills the screen, with its glow closing in from the edges for the app to fade in over.
        if (wash > 0f) {
            paint.color = alpha(Color.BLACK, wash)
            paint.shader = RadialGradient(
                w / 2f, h / 2f, hypot(w, h) / 2f,
                intArrayOf(alpha(glow, 0f), alpha(glow, 0.35f), mix(glow, Color.BLACK, 0.35f)),
                floatArrayOf(0.2f, 0.65f, 1f), Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = null
        }
    }

    private fun lerp(a: Float, b: Float, f: Float) = a + (b - a) * f

    private fun smooth(start: Float, end: Float, t: Float): Float {
        val s = ((t - start) / (end - start)).coerceIn(0f, 1f)
        return s * s * (3f - 2f * s)
    }

    private fun alpha(color: Int, a: Float) =
        Color.argb((255 * a.coerceIn(0f, 1f)).toInt(), Color.red(color), Color.green(color), Color.blue(color))

    private fun mix(a: Int, b: Int, f: Float) = Color.rgb(
        lerp(Color.red(a).toFloat(), Color.red(b).toFloat(), f).toInt(),
        lerp(Color.green(a).toFloat(), Color.green(b).toFloat(), f).toInt(),
        lerp(Color.blue(a).toFloat(), Color.blue(b).toFloat(), f).toInt(),
    )
}
