package com.mist.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.mist.launcher.data.SteamGridDb.Kind

/**
 * Draws artwork for something SteamGridDB has nothing for: its icon and name on a backdrop of
 * its own colour.
 */
object ArtPainter {
    /** [icon] may be null (a ROM); [label] is the short platform name shown then. */
    fun paint(kind: Kind, title: String, label: String, icon: Bitmap?, color: Int): Bitmap = when (kind) {
        Kind.GRID -> cover(title, label, icon, color)
        Kind.WIDE -> wide(title, label, icon, color)
        Kind.HERO -> hero(icon, color)
        Kind.LOGO -> logo(title, icon)
        Kind.ICON -> Bitmap.createScaledBitmap(requireNotNull(icon), 256, 256, true)
    }

    /** The icon and name alone on nothing, cut to their own size so the launcher can place them. */
    private fun logo(title: String, icon: Bitmap?): Bitmap {
        val size = 120f
        val measure = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            textSize = size
        }
        // One line if it is short, otherwise wrapped; never wider than a banner.
        val text = minOf(measure.measureText(title).toInt() + 12, 760).coerceAtLeast(120)
        val textHeight = words(null, title, size, text, 0f, 0f, centred = false)
        val mark = if (icon != null) 220 else 0
        val gap = if (icon != null) 40 else 0
        val margin = 24
        val height = maxOf(mark, textHeight) + 2 * margin
        val bitmap = Bitmap.createBitmap(margin * 2 + mark + gap + text, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (icon != null) picture(canvas, icon, margin.toFloat(), (height - mark) / 2f, mark.toFloat())
        words(canvas, title, size, text, (margin + mark + gap).toFloat(), (height - textHeight) / 2f, centred = false)
        return bitmap
    }

    private fun shade(color: Int, light: Float): Int {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(color, hsv)
        hsv[2] = (hsv[2] * light).coerceIn(0f, 1f)
        return android.graphics.Color.HSVToColor(hsv)
    }

    /** The colour falling away to near black, with a soft light where the icon sits. */
    private fun backdrop(width: Int, height: Int, color: Int, lightX: Float, lightY: Float): Pair<Bitmap, Canvas> {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        paint.shader = LinearGradient(0f, 0f, width * 0.35f, height.toFloat(), shade(color, 0.75f), shade(color, 0.14f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        val glow = shade(color, 1.25f) and 0x00FFFFFF
        paint.shader = RadialGradient(
            width * lightX, height * lightY, maxOf(width, height) * 0.55f,
            glow or 0x66000000, glow, Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        return bitmap to canvas
    }

    private fun picture(canvas: Canvas, icon: Bitmap, left: Float, top: Float, size: Float, alpha: Int = 255) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.alpha = alpha
        canvas.drawBitmap(icon, null, RectF(left, top, left + size, top + size), paint)
    }

    /** Up to three lines, as large as fits; returns the height used. */
    private fun words(canvas: Canvas?, text: String, size: Float, width: Int, x: Float, y: Float, centred: Boolean): Int {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            textSize = size
            setShadowLayer(size * 0.15f, 0f, size * 0.06f, 0x99000000.toInt())
        }
        // The longest word must not be broken in half.
        val longest = text.split(' ').maxOf { paint.measureText(it) }
        if (longest > width) paint.textSize = size * width / longest
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(if (centred) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).build()
        if (canvas != null) {
            canvas.save()
            canvas.translate(x, y)
            layout.draw(canvas)
            canvas.restore()
        }
        return layout.height
    }

    private fun cover(title: String, label: String, icon: Bitmap?, color: Int): Bitmap {
        val (bitmap, canvas) = backdrop(600, 900, color, 0.5f, 0.36f)
        if (icon != null) {
            picture(canvas, icon, 140f, 170f, 320f)
        } else {
            words(canvas, label, 150f, 540, 30f, 230f, centred = true)
        }
        val height = words(null, title, 68f, 520, 0f, 0f, centred = true)
        words(canvas, title, 68f, 520, 40f, 850f - height, centred = true)
        return bitmap
    }

    private fun wide(title: String, label: String, icon: Bitmap?, color: Int): Bitmap {
        val (bitmap, canvas) = backdrop(920, 430, color, 0.22f, 0.5f)
        val left = if (icon != null) {
            picture(canvas, icon, 60f, 95f, 240f)
            350
        } else {
            words(canvas, label, 90f, 260, 40f, 160f, centred = true)
            340
        }
        val room = 920 - left - 40
        val height = words(null, title, 76f, room, 0f, 0f, centred = false)
        words(canvas, title, 76f, room, left.toFloat(), (430 - height) / 2f, centred = false)
        return bitmap
    }

    /** No words: the launcher writes the title over the background itself. */
    private fun hero(icon: Bitmap?, color: Int): Bitmap {
        val (bitmap, canvas) = backdrop(1920, 620, color, 0.74f, 0.45f)
        if (icon != null) picture(canvas, icon, 1220f, 30f, 560f, alpha = 110)
        return bitmap
    }
}
