package com.mist.launcher.ui

import android.content.Context
import com.mist.launcher.sidepanel.Cues

/** The launcher's interface sounds; the synthesis is shared with the side panel. */
object Sounds {
    enum class Cue { MOVE, SELECT, BACK, OPEN }

    var enabled: Boolean
        get() = Cues.enabled
        set(value) { Cues.enabled = value }

    fun init(@Suppress("UNUSED_PARAMETER") context: Context) = Cues.prepare()

    fun play(cue: Cue) = Cues.play(Cues.Cue.valueOf(cue.name))
}
