package com.mist.launcher.sidepanel;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/** A stepped slider with one labelled notch per setting. */
final class NotchSlider extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final IntConsumer onPick;
    private List<String> names = new ArrayList<>();
    private int current = -1;
    private int dragging = -1;
    /** A plain bar: no notches, and only the chosen value is written. It still moves in steps. */
    boolean plain;
    /** Room at each end for the one label a plain bar draws, so it is never cut off; set in onDraw. */
    private float edge;

    NotchSlider(Context context, IntConsumer onPick) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        this.onPick = onPick;
    }

    void set(List<String> names, int current) {
        this.names = names;
        this.current = current;
        invalidate();
    }

    int current() {
        return current;
    }

    /**
     * Notches are centred in equal columns, so the end labels are never clipped. A plain bar has
     * only one label on screen at a time, so instead it spaces notches across the view with
     * {@link #edge} held clear at each end, which is enough room for that one label.
     */
    private float x(int index) {
        if (plain) {
            if (names.size() <= 1) return getWidth() / 2f;
            return edge + (getWidth() - 2 * edge) * index / (float) (names.size() - 1);
        }
        return getWidth() * (index + 0.5f) / names.size();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (names.isEmpty()) return;
        int shown = dragging >= 0 ? Math.min(dragging, names.size() - 1) : current;
        paint.setTextAlign(Paint.Align.CENTER);
        // One size for every name: the longest, such as "High Performance", sets it. A plain bar
        // only ever draws one of them, so it starts from a bigger size before that shrinking.
        paint.setTextSize((plain ? 15 : 10) * density);
        float widest = 0;
        for (String name : names) widest = Math.max(widest, paint.measureText(name));
        if (!plain) {
            float room = (float) getWidth() / names.size() - 4 * density;
            if (widest > room) {
                paint.setTextSize(10 * density * room / widest);
                widest *= room / widest;
            }
        }
        edge = widest / 2f + 2 * density;
        float y = 10 * density;
        paint.setStrokeWidth(4 * density);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(Style.TRACK);
        canvas.drawLine(x(0), y, x(names.size() - 1), y, paint);
        if (shown >= 0) {
            paint.setColor(Style.ACCENT_DEEP);
            canvas.drawLine(x(0), y, x(shown), y, paint);
        }
        for (int i = 0; i < names.size(); i++) {
            if (plain && i != shown) continue;
            if (!plain) {
                paint.setColor(i <= shown ? Style.ACCENT_DEEP : Style.DIM);
                canvas.drawCircle(x(i), y, 4 * density, paint);
            }
            paint.setColor(i == shown ? Style.TEXT : Style.DIM);
            canvas.drawText(names.get(i), x(i), y + 22 * density, paint);
        }
        if (shown >= 0) {
            paint.setColor(0xFFFFFFFF);
            canvas.drawCircle(x(shown), y, 8 * density, paint);
        }
    }

    /** Follows the finger and applies the notch once, on release. */
    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (names.isEmpty()) return false;
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_CANCEL) {
            dragging = -1;
        } else {
            // Keep the list from scrolling and the panel from swiping shut mid-drag.
            getParent().requestDisallowInterceptTouchEvent(true);
            int index;
            if (plain && names.size() > 1) {
                float span = getWidth() - 2 * edge;
                float t = span <= 0 ? 0 : (ev.getX() - edge) / span;
                index = Math.round(t * (names.size() - 1));
            } else {
                index = (int) (ev.getX() * names.size() / getWidth());
            }
            int clamped = Math.max(0, Math.min(names.size() - 1, index));
            boolean moved = clamped != dragging;
            dragging = clamped;
            if (action == MotionEvent.ACTION_UP) {
                dragging = -1;
                onPick.accept(clamped);
            } else if (plain && moved) {
                // A plain bar (brightness) is one continuous setting, so it follows the finger as it moves,
                // not just once released; the stepped sliders (performance mode, fan) still wait for that.
                onPick.accept(clamped);
            }
        }
        invalidate();
        return true;
    }
}
