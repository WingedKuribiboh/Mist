package com.mist.launcher.sidepanel;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import de.robv.android.xposed.XposedBridge;

/**
 * Turns Android's own touch, lock and charging sounds off or back on when the launcher's setting
 * changes. It runs in SystemUI, which may write these; the launcher may not. Until the setting has
 * been used once, nothing is touched.
 */
final class SystemSounds {
    static void start(Context context) {
        SharedPreferences applied = context.createDeviceProtectedStorageContext()
                .getSharedPreferences("mist_panel", Context.MODE_PRIVATE);
        Runnable apply = () -> {
            try {
                boolean mute = ThemeProvider.muteSystemSounds(context);
                if (mute == applied.getBoolean("muted", false)) return;
                ContentResolver r = context.getContentResolver();
                int on = mute ? 0 : 1;
                Settings.System.putInt(r, Settings.System.SOUND_EFFECTS_ENABLED, on);
                Settings.System.putInt(r, "lockscreen_sounds_enabled", on);
                Settings.Secure.putInt(r, "charging_sounds_enabled", on);
                Settings.Global.putInt(r, "power_sounds_enabled", on);
                applied.edit().putBoolean("muted", mute).apply();
            } catch (Throwable t) {
                XposedBridge.log(t);
            }
        };
        Handler main = new Handler(Looper.getMainLooper());
        try {
            context.getContentResolver().registerContentObserver(ThemeProvider.URI, false,
                    new ContentObserver(main) {
                        @Override
                        public void onChange(boolean self) {
                            apply.run();
                        }
                    });
        } catch (RuntimeException e) {
            XposedBridge.log(e);
        }
        apply.run();
    }
}
