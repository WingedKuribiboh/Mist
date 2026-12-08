package com.mist.launcher.sidepanel;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import de.robv.android.xposed.XposedBridge;

/**
 * Keeps the joystick lights as bright as the screen. The firmware's settings app watches the
 * light level and drives the LEDs, so writing it is all that is needed.
 */
final class LedSync {
    private static final String LIGHTS = "led_light_brightness_percent";

    static void start(Context context) {
        ContentResolver resolver = context.getContentResolver();
        ContentObserver observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override
            public void onChange(boolean self) {
                apply(resolver);
            }
        };
        resolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS), false, observer);
        apply(resolver);
    }

    private static void apply(ContentResolver resolver) {
        try {
            int screen = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, -1);
            if (screen < 0) return;
            // Never quite zero, so the lights stay on at the lowest screen level.
            float level = Math.max(1, Math.round(screen * 100 / 255f)) / 100f;
            Settings.System.putFloat(resolver, LIGHTS, Math.min(1f, level));
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }
}
