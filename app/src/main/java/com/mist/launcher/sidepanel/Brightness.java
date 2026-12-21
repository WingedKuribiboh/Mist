package com.mist.launcher.sidepanel;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.hardware.display.DisplayManager;
import android.view.Display;

import java.util.List;

import de.robv.android.xposed.XposedBridge;

/**
 * The screen's brightness in steps of 5, from 5 to 100, set the way SystemUI's own slider does it.
 * The steps are squared so that they look evenly spaced.
 */
final class Brightness {
    private static final int STEP = 5;
    private static final List<String> NAMES = buildNames();

    private static List<String> buildNames() {
        List<String> names = new java.util.ArrayList<>(100 / STEP);
        for (int percent = STEP; percent <= 100; percent += STEP) names.add(String.valueOf(percent));
        return names;
    }

    private final DisplayManager displays;

    Brightness(Context context) {
        displays = context.getSystemService(DisplayManager.class);
    }

    List<String> names() {
        return NAMES;
    }

    int current() {
        try {
            float level = (Float) DisplayManager.class.getMethod("getBrightness", int.class)
                    .invoke(displays, Display.DEFAULT_DISPLAY);
            int step = (int) Math.round(Math.sqrt(Math.max(0, level)) * NAMES.size()) - 1;
            return Math.max(0, Math.min(NAMES.size() - 1, step));
        } catch (ReflectiveOperationException e) {
            XposedBridge.log(e);
            return 0;
        }
    }

    void set(int step) {
        float part = (step + 1f) / NAMES.size();
        try {
            DisplayManager.class.getMethod("setBrightness", int.class, float.class)
                    .invoke(displays, Display.DEFAULT_DISPLAY, part * part);
        } catch (ReflectiveOperationException e) {
            XposedBridge.log(e);
        }
    }

    /** A small sun. */
    static Drawable icon(Context context) {
        final int size = Math.round(24 * context.getResources().getDisplayMetrics().density);
        return new Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override
            public void draw(Canvas canvas) {
                canvas.save();
                canvas.translate(getBounds().left, getBounds().top);
                canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(12, 12, 4.5f, paint);
                paint.setStrokeWidth(2);
                paint.setStrokeCap(Paint.Cap.ROUND);
                for (int i = 0; i < 8; i++) {
                    canvas.drawLine(12, 2, 12, 4.5f, paint);
                    canvas.rotate(45, 12, 12);
                }
                canvas.restore();
            }

            @Override
            public int getIntrinsicWidth() {
                return size;
            }

            @Override
            public int getIntrinsicHeight() {
                return size;
            }

            @Override
            public void setAlpha(int alpha) {
                paint.setAlpha(alpha);
            }

            @Override
            public void setColorFilter(ColorFilter filter) {
                paint.setColorFilter(filter);
            }

            @Override
            public void setTintList(android.content.res.ColorStateList tint) {
                if (tint != null) paint.setColor(tint.getDefaultColor());
                invalidateSelf();
            }

            @Override
            public int getOpacity() {
                return PixelFormat.TRANSLUCENT;
            }
        };
    }
}
