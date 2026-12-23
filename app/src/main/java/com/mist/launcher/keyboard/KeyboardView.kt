package com.mist.launcher.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/**
 * Draws the keyboard and handles touch. When [atTop] the view fills the screen and draws the
 * board at the top; the input method only lets touches through to the board itself.
 */
@SuppressLint("ViewConstructor")
class KeyboardView(
    context: Context,
    private val state: KeyboardState,
    private val onEffect: (Effect) -> Unit,
) : View(context) {

    var atTop = false
        set(value) { field = value; requestLayout(); invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val handler = Handler(Looper.getMainLooper())

    private val boardHeight: Int
        get() {
            val m = resources.displayMetrics
            return minOf(m.heightPixels * 0.52f, m.widthPixels * 0.4f).toInt()
        }

    /** The board's rectangle in this view's coordinates. */
    fun boardBounds() = Rect(0, 0, width, boardHeight)

    private val unitW get() = width / Layout.WIDTH
    private val unitH get() = boardHeight / Layout.ROWS.toFloat()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val m = resources.displayMetrics
        val height = if (atTop) (m.heightPixels * 0.92f).toInt() else boardHeight
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), height)
    }

    // ---- drawing

    override fun onDraw(canvas: Canvas) {
        paint.color = BOARD
        canvas.drawRoundRect(0f, 0f, width.toFloat(), boardHeight.toFloat(), unitH * 0.35f, unitH * 0.35f, paint)

        val pressed = touches.values.map { it.key }
        for (key in state.keys) {
            bounds(key)
            val on = key in pressed || (key.act == Act.SHIFT && state.upper) ||
                (key.act == Act.CAPS && state.shift == Shift.LOCK)
            paint.color = when {
                on -> ACCENT
                key.act == Act.TEXT || key.act == Act.SPACE -> KEY
                else -> FUNCTION_KEY
            }
            canvas.drawRoundRect(rect, radius(), radius(), paint)
            labels(canvas, key, on)
            if (state.left.visible && key == state.keyUnder(state.left)) ring(canvas, ACCENT, 1f)
            if (state.right.visible && key == state.keyUnder(state.right)) ring(canvas, RIGHT_CURSOR, 1f)
            // The D-pad highlight is the launcher's focus ring: orange with a soft glow.
            if (key == state.selected) { ring(canvas, FOCUS_GLOW, 2.6f); ring(canvas, FOCUS, 1f) }
        }
        cursor(canvas, state.left, ACCENT)
        cursor(canvas, state.right, RIGHT_CURSOR)
        touches.values.forEach { popup(canvas, it) }
    }

    private fun radius() = rect.height() * 0.42f

    private fun bounds(key: Key) {
        val gap = unitH * 0.055f
        rect.set(
            key.x * unitW + gap, key.row * unitH + gap,
            (key.x + key.w) * unitW - gap, (key.row + 1) * unitH - gap,
        )
    }

    private fun ring(canvas: Canvas, color: Int, thickness: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = unitH * 0.045f * thickness
        paint.color = color
        canvas.drawRoundRect(rect, radius(), radius(), paint)
        paint.style = Paint.Style.FILL
    }

    private fun text(canvas: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, face: Typeface = MEDIUM) {
        paint.color = color
        paint.textSize = size
        paint.typeface = face
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(s, x, y - (paint.ascent() + paint.descent()) / 2, paint)
    }

    private fun labels(canvas: Canvas, key: Key, on: Boolean) {
        val ink = if (on) ON_ACCENT else TEXT
        val dim = if (on) ON_ACCENT else DIM
        val twoLine = key.act == Act.TEXT && key.shifted != key.label && !key.label[0].isLetter()
        if (twoLine) {
            val up = state.textOf(key) == key.shifted
            text(canvas, key.shifted, rect.centerX(), rect.top + rect.height() * 0.30f, unitH * 0.26f, if (up) ink else dim)
            text(canvas, key.label, rect.centerX(), rect.top + rect.height() * 0.68f, unitH * 0.34f, if (up) dim else ink)
        } else {
            val label = if (key.act == Act.TEXT) state.textOf(key) else key.label
            val size = if (key.act == Act.TEXT) 0.40f else 0.28f
            text(canvas, label, rect.centerX(), rect.centerY(), unitH * size, ink, if (key.act == Act.TEXT) REGULAR else MEDIUM)
        }
        if (key.hint.isNotEmpty()) hint(canvas, key.hint)
    }

    /** Controller hint, drawn like the launcher's footer: a small badge with the button name. */
    private fun hint(canvas: Canvas, name: String) {
        val size = unitH * 0.17f
        paint.textSize = size
        paint.typeface = BOLD
        val w = paint.measureText(name) + size * 0.9f
        val h = size * 1.5f
        val badge = RectF(rect.right - w - unitH * 0.1f, rect.top + unitH * 0.1f, rect.right - unitH * 0.1f, rect.top + unitH * 0.1f + h)
        paint.color = HINT
        canvas.drawRoundRect(badge, h / 2, h / 2, paint)
        text(canvas, name, badge.centerX(), badge.centerY(), size, TEXT, BOLD)
    }

    private fun cursor(canvas: Canvas, c: Cursor, color: Int) {
        if (!c.visible) return
        val r = unitH * 0.14f
        paint.color = Color.BLACK
        canvas.drawCircle(c.x * unitW, c.y * unitH, r * 1.35f, paint)
        paint.color = color
        canvas.drawCircle(c.x * unitW, c.y * unitH, r, paint)
    }

    // ---- touch

    private class Touch(var key: Key) {
        var alternates: List<String> = emptyList()
        var choice = 0
        var timer: Runnable? = null
    }

    private val touches = mutableMapOf<Int, Touch>()

    /** Keys that act on touch-down; the rest act on release so a finger can slide to correct. */
    private fun repeats(key: Key) = key.act == Act.BACKSPACE || key.act == Act.LEFT || key.act == Act.RIGHT

    private fun popupBounds(t: Touch): RectF {
        val w = unitW * t.alternates.size
        val x = (t.key.x * unitW).coerceAtMost(width - w)
        val row = if (t.key.row == 0) 1 else t.key.row - 1
        return RectF(x, row * unitH, x + w, (row + 1) * unitH)
    }

    private fun popup(canvas: Canvas, t: Touch) {
        if (t.alternates.isEmpty()) return
        val box = popupBounds(t)
        val corner = unitH * 0.3f
        paint.color = Color.BLACK
        canvas.drawRoundRect(box, corner, corner, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = unitH * 0.04f
        paint.color = ACCENT
        canvas.drawRoundRect(box, corner, corner, paint)
        paint.style = Paint.Style.FILL
        t.alternates.forEachIndexed { i, s ->
            val left = box.left + i * unitW
            val chosen = i == t.choice
            if (chosen) {
                paint.color = ACCENT
                canvas.drawRoundRect(left + unitH * 0.06f, box.top + unitH * 0.06f, left + unitW - unitH * 0.06f, box.bottom - unitH * 0.06f, corner, corner, paint)
            }
            text(canvas, s, left + unitW / 2, box.centerY(), unitH * 0.42f, if (chosen) ON_ACCENT else TEXT, REGULAR)
        }
    }

    private fun emit(key: Key) {
        state.press(key)?.let(onEffect)
        invalidate()
    }

    private fun arm(t: Touch) {
        t.timer?.let(handler::removeCallbacks)
        val alternates = Layout.alternates(t.key, state.upper)
        val task = object : Runnable {
            override fun run() {
                if (repeats(t.key)) {
                    emit(t.key)
                    handler.postDelayed(this, REPEAT_EVERY)
                } else if (alternates.isNotEmpty()) {
                    t.alternates = alternates
                    t.choice = 0
                    invalidate()
                }
            }
        }
        t.timer = task
        handler.postDelayed(task, LONG_PRESS)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val i = event.actionIndex
        val id = event.getPointerId(i)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.getY(i) >= boardHeight) return false
                val t = Touch(keyAt(event.getX(i), event.getY(i)))
                touches[id] = t
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                if (repeats(t.key)) emit(t.key)
                arm(t)
            }
            MotionEvent.ACTION_MOVE -> for (p in 0 until event.pointerCount) {
                val t = touches[event.getPointerId(p)] ?: continue
                if (t.alternates.isNotEmpty()) {
                    val box = popupBounds(t)
                    t.choice = ((event.getX(p) - box.left) / unitW).toInt().coerceIn(0, t.alternates.lastIndex)
                } else {
                    val key = keyAt(event.getX(p), event.getY(p))
                    if (key != t.key) {
                        t.timer?.let(handler::removeCallbacks)
                        t.key = key
                        if (!repeats(key)) arm(t)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val t = touches.remove(id) ?: return true
                t.timer?.let(handler::removeCallbacks)
                if (t.alternates.isNotEmpty()) onEffect(state.type(t.alternates[t.choice]))
                else if (!repeats(t.key)) emit(t.key)
            }
            MotionEvent.ACTION_CANCEL -> cancelTouches()
        }
        invalidate()
        return true
    }

    fun cancelTouches() {
        touches.values.forEach { t -> t.timer?.let(handler::removeCallbacks) }
        touches.clear()
    }

    private fun keyAt(x: Float, y: Float) = Layout.hit(state.keys, x / unitW, y / unitH)

    private companion object {
        const val LONG_PRESS = 400L
        const val REPEAT_EVERY = 60L
        // Taken from the Mist launcher: black panels, dark pill buttons, light-blue accent, orange focus.
        val BOARD = Color.parseColor("#000000")
        val KEY = Color.parseColor("#101317")
        val FUNCTION_KEY = Color.parseColor("#243341")
        val HINT = Color.parseColor("#101317")
        val ACCENT = Color.parseColor("#66C0F4")
        val ON_ACCENT = Color.parseColor("#04121C")
        val FOCUS = Color.parseColor("#EDA664")
        val FOCUS_GLOW = Color.parseColor("#55EDA664")
        val RIGHT_CURSOR = Color.parseColor("#5FD48A")
        val TEXT = Color.parseColor("#E8EEF3")
        val DIM = Color.parseColor("#8A96A0")
        val REGULAR: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        val BOLD: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }
}
