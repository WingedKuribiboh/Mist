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
    /** What was last written, so a poll that finds nothing new skips the write entirely. */
    private static String lastWritten;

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
                color(context);
            }
        };
        try {
            resolver.registerContentObserver(ThemeProvider.URI, false, theme);
            // Sent as the selection moves, apart from theme changes so nothing else reloads.
            resolver.registerContentObserver(
                    Uri.withAppendedPath(ThemeProvider.URI, "led"), false, theme);
            color(context);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }

        // The foreground app is asked about on its own schedule too, since nothing else tells this
        // class when it changes (unlike a theme choice, which always notifies). Quick, so switching
        // games is felt almost at once; color() skips the actual write when nothing has changed, so
        // the extra polling costs little.
        Handler poll = new Handler(Looper.getMainLooper());
        Runnable[] loop = new Runnable[1];
        loop[0] = () -> {
            color(context);
            poll.postDelayed(loop[0], 300);
        };
        poll.postDelayed(loop[0], 300);
    }

    /** The package actually on screen, so the sticks can wear that game's own colour while it runs. */
    private static String foregroundPackage(Context context) {
        try {
            java.util.List<android.app.ActivityManager.RunningTaskInfo> tasks =
                    context.getSystemService(android.app.ActivityManager.class).getRunningTasks(1);
            if (tasks.isEmpty() || tasks.get(0).topActivity == null) return null;
            return tasks.get(0).topActivity.getPackageName();
        } catch (Exception e) {
            return null;
        }
    }

    /** While asked to, the sticks wear whatever is glowing; turning it off restores their own colors. */
    private static void color(Context context) {
        ContentResolver resolver = context.getContentResolver();
        try {
            String front = foregroundPackage(context);
            Bundle theme = resolver.call(ThemeProvider.URI, "theme", front, null);
            if (theme == null) return;
            String before = Settings.System.getString(resolver, BEFORE);
            if (theme.getBoolean("ledGlow")) {
                if (before == null || before.isEmpty()) {
                    Settings.System.putString(resolver, BEFORE,
                            Settings.System.getString(resolver, COLORS));
                }
                String hex = String.format("#ff%06x", theme.getInt("ledColor") & 0xFFFFFF);
                String both = hex + "," + hex;
                if (!both.equals(lastWritten)) {
                    Settings.System.putString(resolver, COLORS, both);
                    lastWritten = both;
                }
            } else if (before != null && !before.isEmpty()) {
                Settings.System.putString(resolver, COLORS, before);
                Settings.System.putString(resolver, BEFORE, "");
                lastWritten = before;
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
