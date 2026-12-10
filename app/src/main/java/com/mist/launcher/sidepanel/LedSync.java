package com.mist.launcher.sidepanel;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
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
    /** Left and right stick colors, as "#aarrggbb,#aarrggbb"; the firmware drives the LEDs from it. */
    private static final String COLORS = "joystick_led_light_picker_color";
    /** The colors from before Mist took them over, to put back. */
    private static final String BEFORE = "mist_led_colors_before";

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

        ContentObserver theme = new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override
            public void onChange(boolean self) {
                color(resolver);
            }
        };
        try {
            resolver.registerContentObserver(ThemeProvider.URI, false, theme);
            // Sent as the selection moves, apart from theme changes so nothing else reloads.
            resolver.registerContentObserver(
                    Uri.withAppendedPath(ThemeProvider.URI, "led"), false, theme);
            color(resolver);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    /** While asked to, the sticks wear whatever is glowing; turning it off restores their own colors. */
    private static void color(ContentResolver resolver) {
        try {
            Bundle theme = resolver.call(ThemeProvider.URI, "theme", null, null);
            if (theme == null) return;
            String before = Settings.System.getString(resolver, BEFORE);
            if (theme.getBoolean("ledGlow")) {
                if (before == null || before.isEmpty()) {
                    Settings.System.putString(resolver, BEFORE,
                            Settings.System.getString(resolver, COLORS));
                }
                String hex = String.format("#ff%06x", theme.getInt("ledColor") & 0xFFFFFF);
                Settings.System.putString(resolver, COLORS, hex + "," + hex);
            } else if (before != null && !before.isEmpty()) {
                Settings.System.putString(resolver, COLORS, before);
                Settings.System.putString(resolver, BEFORE, "");
            }
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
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
