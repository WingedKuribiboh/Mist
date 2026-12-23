package com.mist.launcher.keyboard

/** Merges a trigger's key and analog reports into one press and one release. */
class Trigger(private val onChange: (Boolean) -> Unit) {
    private var byKey = false
    private var byAxis = false
    private var down = false

    fun key(pressed: Boolean) {
        byKey = pressed
        update()
    }

    /** value is 0..1; the gap between the two thresholds stops chatter. */
    fun axis(value: Float) {
        if (value > 0.5f) byAxis = true
        if (value < 0.25f) byAxis = false
        update()
    }

    /** Forgets the state without reporting a release. */
    fun clear() {
        byKey = false
        byAxis = false
        down = false
    }

    private fun update() {
        val now = byKey || byAxis
        if (now == down) return
        down = now
        onChange(now)
    }
}
