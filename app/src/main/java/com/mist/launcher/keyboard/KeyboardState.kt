package com.mist.launcher.keyboard

/** What the keyboard asks the input method to do. */
sealed interface Effect {
    data class Type(val text: String) : Effect
    data class Command(val act: Act) : Effect
}

enum class Shift { OFF, ONCE, LOCK }
enum class Dir { UP, DOWN, LEFT, RIGHT }

/** One of the two stick cursors, standing in for the Steam Deck's trackpad cursors. */
class Cursor(private val homeX: Float, private val minX: Float, private val maxX: Float) {
    var x = homeX
        private set
    var y = 2.5f
        private set
    var idleFor = Float.MAX_VALUE
        private set

    val visible get() = idleFor < HIDE_AFTER

    /** dx, dy are stick deflection in -1..1; dt is seconds. */
    fun update(dx: Float, dy: Float, dt: Float) {
        if (dx * dx + dy * dy < DEADZONE * DEADZONE) {
            if (visible) idleFor += dt
            return
        }
        if (!visible) { x = homeX; y = 2.5f }
        idleFor = 0f
        x = (x + dx * kotlin.math.abs(dx) * SPEED * dt).coerceIn(minX, maxX)
        y = (y + dy * kotlin.math.abs(dy) * SPEED * 0.6f * dt).coerceIn(0f, Layout.ROWS - 0.01f)
    }

    fun hide() { idleFor = Float.MAX_VALUE }

    companion object {
        const val DEADZONE = 0.2f
        const val SPEED = 7f
        const val HIDE_AFTER = 2.5f
    }
}

class KeyboardState {
    var symbols = false
        private set
    var shift = Shift.OFF
        private set
    /** L2 held down. */
    var shiftHeld = false
    /** D-pad highlight; null until the D-pad is used. */
    var selected: Key? = null
        private set
    private var wantedX = 0f

    val left = Cursor(4f, 0f, 8.5f)
    val right = Cursor(10.5f, 6f, Layout.WIDTH - 0.01f)

    val keys get() = if (symbols) Layout.symbolKeys else Layout.letterKeys
    val upper get() = shiftHeld || shift != Shift.OFF

    fun textOf(key: Key): String {
        val letter = key.label.length == 1 && key.label[0].isLetter()
        // Caps lock only affects letters, as on a real keyboard.
        val up = shiftHeld || shift == Shift.ONCE || (shift == Shift.LOCK && letter)
        return if (up) key.shifted else key.label
    }

    fun press(key: Key): Effect? = when (key.act) {
        Act.TEXT -> type(textOf(key))
        Act.SHIFT -> {
            shift = when (shift) { Shift.OFF -> Shift.ONCE; Shift.ONCE -> Shift.LOCK; Shift.LOCK -> Shift.OFF }
            null
        }
        Act.CAPS -> { shift = if (shift == Shift.LOCK) Shift.OFF else Shift.LOCK; null }
        Act.LAYER -> { toggleLayer(); null }
        else -> Effect.Command(key.act)
    }

    fun type(text: String): Effect {
        if (shift == Shift.ONCE) shift = Shift.OFF
        return Effect.Type(text)
    }

    fun toggleLayer() {
        symbols = !symbols
        selected = selected?.let { Layout.hit(keys, it.x + it.w / 2, it.row + 0.5f) }
    }

    fun move(dir: Dir) {
        left.hide()
        right.hide()
        val cur = selected
        if (cur == null) {
            select(keys.first { it.row == 2 && it.x >= 5f })
            return
        }
        val row = keys.filter { it.row == cur.row }
        val i = row.indexOf(cur)
        when (dir) {
            Dir.LEFT -> select(row[(i + row.size - 1) % row.size])
            Dir.RIGHT -> select(row[(i + 1) % row.size])
            Dir.UP, Dir.DOWN -> {
                val step = if (dir == Dir.UP) Layout.ROWS - 1 else 1
                // Keeps wantedX, so going through a wide key returns to the same column.
                selected = Layout.hit(keys, wantedX, (cur.row + step) % Layout.ROWS + 0.5f)
            }
        }
    }

    private fun select(key: Key) {
        selected = key
        wantedX = key.x + key.w / 2
    }

    fun keyUnder(cursor: Cursor) = Layout.hit(keys, cursor.x, cursor.y)

    fun reset() {
        symbols = false
        shift = Shift.OFF
        shiftHeld = false
        selected = null
        left.hide()
        right.hide()
    }
}
