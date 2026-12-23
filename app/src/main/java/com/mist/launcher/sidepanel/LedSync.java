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
                int rgb = theme.getInt("ledColor") & 0xFFFFFF;
                String left = correct(rgb, theme.getString("ledCalLeft"));
                String right = correct(rgb, theme.getString("ledCalRight"));
                String both = left + "," + right;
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

    /**
     * Applies a stick's own gain and gamma, measured by LED Calibrator, to the raw target color:
     * {@code sent = 255 * level * gain * (target/255)^gamma} per channel, matching the model LED
     * Calibrator's own export describes. [cal] is that stick's "suggested.left"/"right" JSON object,
     * as kept by Settings; empty (nothing imported yet) sends the color exactly as before, uncorrected.
     */
    private static String correct(int rgb, String cal) {
        if (cal == null || cal.isEmpty()) {
            return String.format("#ff%06x", rgb);
        }
        try {
            org.json.JSONObject o = new org.json.JSONObject(cal);
            org.json.JSONArray gain = o.optJSONArray("rgb_gain");
            double level = o.optDouble("level", 1.0);
            if (Double.isNaN(level)) level = 1.0;
            org.json.JSONArray gammaPerChannel = o.optJSONArray("gamma_per_channel");
            double gammaFallback = o.optDouble("gamma", 1.0);
            if (Double.isNaN(gammaFallback)) gammaFallback = 1.0;
            int[] shift = {16, 8, 0};
            int[] out = new int[3];
            for (int c = 0; c < 3; c++) {
                int target = (rgb >> shift[c]) & 0xFF;
                double g = gain != null ? gain.optDouble(c, 1.0) : 1.0;
                if (Double.isNaN(g)) g = 1.0;
                double gamma = gammaPerChannel != null ? gammaPerChannel.optDouble(c, gammaFallback) : gammaFallback;
                if (Double.isNaN(gamma)) gamma = gammaFallback;
                double sent = 255.0 * level * g * Math.pow(target / 255.0, gamma);
                out[c] = (int) Math.round(Math.max(0, Math.min(255, sent)));
            }
            return String.format("#ff%02x%02x%02x", out[0], out[1], out[2]);
        } catch (Throwable t) {
            return String.format("#ff%06x", rgb);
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
