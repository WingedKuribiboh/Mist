package com.mist.launcher.sidepanel;

import android.util.Log;

/** Logging that works both inside SystemUI, where the module's log is wanted, and in Mist itself. */
final class Logs {
    private Logs() {
    }

    static void e(Throwable t) {
        try {
            de.robv.android.xposed.XposedBridge.log(t);
        } catch (Throwable missing) {
            Log.e("Mist", "banner", t);
        }
    }
}
