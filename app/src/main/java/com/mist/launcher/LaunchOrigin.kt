package com.mist.launcher

import android.app.ActivityOptions
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import java.lang.ref.WeakReference

/** Where on screen the tile just pressed is, so the app it opens can grow out of it. */
object LaunchOrigin {
    private var view: WeakReference<View>? = null
    private var area: Rect? = null
    private var at = 0L

    fun mark(source: View, bounds: Rect) {
        view = WeakReference(source)
        area = bounds
        at = SystemClock.uptimeMillis()
    }

    /** Options for the next start, if a tile was pressed a moment ago; each press is used once. */
    fun take(): Bundle? {
        val source = view?.get()
        val r = area
        val fresh = SystemClock.uptimeMillis() - at < 1500
        view = null
        area = null
        if (source == null || r == null || !fresh || r.width() <= 0 || r.height() <= 0) return null
        return runCatching {
            ActivityOptions.makeClipRevealAnimation(source, r.left, r.top, r.width(), r.height()).toBundle()
        }.getOrNull()
    }
}
