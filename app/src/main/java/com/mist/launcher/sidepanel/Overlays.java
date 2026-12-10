package com.mist.launcher.sidepanel;

import android.view.WindowManager;

/**
 * Marks Mist's overlays as the system's. Without this, Android hides them over some of its own
 * screens and posts a "displaying over other apps" notification. Mist may do so because it is
 * the recent-apps app.
 */
final class Overlays {
    private Overlays() {
    }

    static void asSystem(WindowManager.LayoutParams lp) {
        if (lp.type != WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) return;
        try {
            WindowManager.LayoutParams.class.getMethod("setSystemApplicationOverlay", boolean.class)
                    .invoke(lp, true);
        } catch (ReflectiveOperationException e) {
            Logs.e(e);
        }
    }
}
