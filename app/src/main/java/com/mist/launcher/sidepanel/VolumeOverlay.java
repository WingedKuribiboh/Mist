package com.mist.launcher.sidepanel;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;

import de.robv.android.xposed.XposedBridge;

/** The volume pop-up, in the launcher's style, shown in place of SystemUI's. Media volume only. */
final class VolumeOverlay {
    // WindowManager.LayoutParams.TYPE_SECURE_SYSTEM_OVERLAY (hidden; SystemUI may use it). It sits above
    // the side panel and its notifications, which the usual volume window type does not.
    private static final int WINDOW_TYPE = 2015;
    private static final int SHOWN_MS = 2000;

    private final Context context;
    private final AudioManager audio;
    private final WindowManager wm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final float d;
    private Meter meter;

    private final Runnable hide = this::hide;

    VolumeOverlay(Context context) {
        this.context = context;
        this.audio = context.getSystemService(AudioManager.class);
        this.wm = context.getSystemService(WindowManager.class);
        this.d = context.getResources().getDisplayMetrics().density;
        context.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                if (meter != null) meter.invalidate();
            }
        }, new IntentFilter("android.media.VOLUME_CHANGED_ACTION"));
    }

    void show() {
        try {
            main.removeCallbacks(hide);
            main.postDelayed(hide, SHOWN_MS);
            if (meter != null) {
                // Pressed again, perhaps while it was fading out.
                meter.animate().cancel();
                meter.setAlpha(1);
                meter.setTranslationY(0);
                meter.invalidate();
                return;
            }
            ThemeProvider.apply(context);
            meter = new Meter(context);
            GradientDrawable card = (GradientDrawable) Style.backdrop();
            card.setCornerRadius(Style.PILL * d);
            card.setStroke(Math.round(d), Style.STROKE);
            meter.setBackground(card);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    Math.round(300 * d), Math.round(48 * d), WINDOW_TYPE,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.y = Math.round(6 * d);
            lp.setFitInsetsTypes(0);
            lp.setTitle("MistVolume");
            wm.addView(meter, lp);
            meter.setAlpha(0);
            meter.setTranslationY(12 * d);
            meter.animate().alpha(1).translationY(0).setDuration(180)
                    .setInterpolator(new DecelerateInterpolator()).start();
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    private void hide() {
        final View closing = meter;
        if (closing == null) return;
        closing.animate().alpha(0).translationY(12 * d).setDuration(160).withEndAction(() -> {
            if (meter != closing) return;
            meter = null;
            try {
                wm.removeView(closing);
            } catch (RuntimeException e) {
                XposedBridge.log(e);
            }
        }).start();
    }

    /** Speaker, bar and number. The bar can be dragged. */
    private final class Meter extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private static final float START = 48, END = 240;

        Meter(Context c) {
            super(c);
            paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }

        @Override
        protected void onDraw(Canvas c) {
            int level = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            float part = level / (float) Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            c.scale(d, d);

            // Speaker, with up to two waves, or a cross when silent.
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Style.TEXT);
            Path cone = new Path();
            cone.moveTo(16, 21);
            cone.lineTo(20, 21);
            cone.lineTo(25, 16.5f);
            cone.lineTo(25, 31.5f);
            cone.lineTo(20, 27);
            cone.lineTo(16, 27);
            cone.close();
            c.drawPath(cone, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.8f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            if (level == 0) {
                c.drawLine(28, 21, 34, 27, paint);
                c.drawLine(34, 21, 28, 27, paint);
            } else {
                c.drawArc(new RectF(21, 19, 31, 29), -50, 100, false, paint);
                if (part > 0.5f) c.drawArc(new RectF(18, 15, 36, 33), -50, 100, false, paint);
            }

            paint.setStrokeWidth(6);
            paint.setColor(Style.TRACK);
            c.drawLine(START, 24, END, 24, paint);
            float x = START + (END - START) * part;
            if (level > 0) {
                paint.setColor(Style.ACCENT_DEEP);
                c.drawLine(START, 24, x, 24, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFFFFFFF);
            c.drawCircle(x, 24, 7, paint);

            paint.setColor(Style.TEXT);
            paint.setTextSize(14);
            paint.setTextAlign(Paint.Align.RIGHT);
            c.drawText(Math.round(part * 100) + "%", 290, 29, paint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            float part = (ev.getX() / d - START) / (END - START);
            int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            audio.setStreamVolume(AudioManager.STREAM_MUSIC,
                    Math.round(Math.max(0, Math.min(1, part)) * max), 0);
            invalidate();
            main.removeCallbacks(hide);
            main.postDelayed(hide, SHOWN_MS);
            return true;
        }
    }
}
