package com.mist.launcher.sidepanel;

import android.animation.ValueAnimator;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.List;

/**
 * Overlay windows that come in from one side, under a finger or on their own. The windows
 * themselves are moved and the window manager dims what is behind them, so nothing is redrawn on
 * the way: SystemUI draws in software here, which could not keep up with a finger otherwise.
 */
@android.annotation.TargetApi(33)
final class Drawer {
    /** Where one window is when the drawer is {@code shown}: 0 is away, 1 is open. */
    interface Path {
        void place(float shown, WindowManager.LayoutParams lp);
    }

    private static final class Layer {
        final View view;
        final WindowManager.LayoutParams lp;
        final Path path;

        Layer(View view, WindowManager.LayoutParams lp, Path path) {
            this.view = view;
            this.lp = lp;
            this.path = path;
        }
    }

    private final WindowManager wm;
    private final List<Layer> layers = new ArrayList<>();
    private final int travel;
    private final int openMs;
    private final int closeMs;
    private float shown;
    private ValueAnimator moving;
    private boolean gone;

    /** {@code travel}: how far a finger comes, in pixels, to bring it all the way out. */
    Drawer(WindowManager wm, int travel, int openMs, int closeMs) {
        this.wm = wm;
        this.travel = Math.max(1, travel);
        this.openMs = openMs;
        this.closeMs = closeMs;
    }

    /** Adds a window, away. Later ones lie over earlier ones. */
    void add(View view, WindowManager.LayoutParams lp, Path path) {
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.flags |= WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        lp.windowAnimations = 0;
        try {
            // PRIVATE_FLAG_NO_MOVE_ANIMATION: each move must happen at once.
            java.lang.reflect.Field flags = WindowManager.LayoutParams.class.getField("privateFlags");
            flags.setInt(lp, flags.getInt(lp) | 0x00000040);
        } catch (ReflectiveOperationException e) {
            Logs.e(e);
        }
        path.place(shown, lp);
        wm.addView(view, lp);
        layers.add(new Layer(view, lp, path));
    }

    private void apply(float to) {
        if (gone) return;
        shown = Math.max(0, Math.min(1, to));
        for (Layer layer : layers) {
            layer.path.place(shown, layer.lp);
            wm.updateViewLayout(layer.view, layer.lp);
        }
    }

    /** Follows a finger that has come {@code distance} pixels from the edge. */
    void drag(float distance) {
        if (moving != null) moving.cancel();
        apply(distance / travel);
    }

    /** How far out it is, in the pixels that {@link #drag} takes. */
    float pulled() {
        return shown * travel;
    }

    /** Finishes the way in. */
    void open() {
        glide(1, null);
    }

    /** Goes back out and removes the windows. */
    void close(boolean animate) {
        if (animate) {
            glide(0, this::remove);
        } else {
            remove();
        }
    }

    private void remove() {
        if (gone) return;
        if (moving != null) moving.cancel();
        gone = true;
        for (Layer layer : layers) {
            try {
                wm.removeView(layer.view);
            } catch (RuntimeException e) {
                Logs.e(e);
            }
        }
    }

    private void glide(float to, Runnable after) {
        if (moving != null) moving.cancel();
        moving = ValueAnimator.ofFloat(shown, to);
        moving.setDuration(Math.max(100,
                Math.round((to > shown ? openMs : closeMs) * Math.abs(to - shown))));
        moving.setInterpolator(PanelMotion::settle);
        moving.addUpdateListener(a -> apply((float) a.getAnimatedValue()));
        if (after != null) {
            moving.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(android.animation.Animator animation) {
                    after.run();
                }
            });
        }
        moving.start();
    }
}
