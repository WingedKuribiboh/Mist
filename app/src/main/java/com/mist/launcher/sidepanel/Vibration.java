package com.mist.launcher.sidepanel;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;

import java.util.Arrays;
import java.util.List;

/**
 * The controller's rumble strength, in named stages: the firmware's own
 * {@code vibrate_strength_value}, the same one the Retroid settings app's "Vibrator strength" slider
 * writes, a fraction from 0 to 1.
 */
public final class Vibration {
    private static final String KEY = "vibrate_strength_value";
    private static final List<String> NAMES = Arrays.asList("Off", "Low", "Medium", "High", "Max");
    private static final float[] VALUES = {0f, 0.25f, 0.5f, 0.75f, 1f};

    private final Context context;

    public Vibration(Context context) {
        this.context = context;
    }

    public List<String> names() {
        return NAMES;
    }

    public int current() {
        float value = Settings.System.getFloat(context.getContentResolver(), KEY, 1f);
        int closest = 0;
        for (int i = 1; i < VALUES.length; i++) {
            if (Math.abs(VALUES[i] - value) < Math.abs(VALUES[closest] - value)) closest = i;
        }
        return closest;
    }

    public void set(int step) {
        Settings.System.putFloat(context.getContentResolver(), KEY,
                VALUES[Math.max(0, Math.min(VALUES.length - 1, step))]);
    }

    /** A short buzz at that stage's strength, so picking it is felt as well as read. */
    public void buzz(int step) {
        float fraction = VALUES[Math.max(0, Math.min(VALUES.length - 1, step))];
        if (fraction <= 0f) return;
        Vibrator vibrator = context.getSystemService(Vibrator.class);
        if (vibrator == null || !vibrator.hasVibrator()) return;
        int amplitude = Math.max(1, Math.round(fraction * 255));
        vibrator.vibrate(VibrationEffect.createOneShot(150, amplitude));
    }

    /** A small phone with motion lines either side. */
    public static Drawable icon(Context context) {
        final int size = Math.round(24 * context.getResources().getDisplayMetrics().density);
        return new Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override
            public void draw(Canvas canvas) {
                canvas.save();
                canvas.translate(getBounds().left, getBounds().top);
                canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
                paint.setStyle(Paint.Style.FILL);
                RectF body = new RectF(9, 4, 15, 20);
                canvas.drawRoundRect(body, 2, 2, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.6f);
                paint.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawLine(5, 8, 5, 16, paint);
                canvas.drawLine(1.5f, 10, 1.5f, 14, paint);
                canvas.drawLine(19, 8, 19, 16, paint);
                canvas.drawLine(22.5f, 10, 22.5f, 14, paint);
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
            public void setTintList(ColorStateList tint) {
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
