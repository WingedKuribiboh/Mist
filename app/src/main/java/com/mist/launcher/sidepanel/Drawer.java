package com.mist.launcher.sidepanel;

import android.animation.ValueAnimator;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;

/**
 * A full-screen overlay that comes in from one side, under a finger or on its own. The window
 * itself is moved and the window manager dims what is behind it, so nothing is redrawn on the
 * way: SystemUI draws in software here, which could not keep up with a finger otherwise.
 */
@android.annotation.TargetApi(33)
final class Drawer {
    private static final float DIM = 0.4f;

    private final WindowManager wm;
    private final View root;
    private final WindowManager.LayoutParams lp;
    private final int travel;
    private final int outward;
    private float shown;
    private ValueAnimator moving;
    private boolean gone;

    /** Adds the window, fully off screen. {@code travel}: how far it comes, in pixels. */
    Drawer(WindowManager wm, View root, WindowManager.LayoutParams lp, int travel, boolean fromLeft) {
        this.wm = wm;
        this.root = root;
        this.lp = lp;
        this.travel = Math.max(1, travel);
        this.outward = fromLeft ? -1 : 1;
        lp.width = wm.getMaximumWindowMetrics().getBounds().width();
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.flags |= WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_DIM_BEHIND;
        lp.windowAnimations = 0;
        try {
            // PRIVATE_FLAG_NO_MOVE_ANIMATION: each move must happen at once.
            java.lang.reflect.Field flags = WindowManager.LayoutParams.class.getField("privateFlags");
            flags.setInt(lp, flags.getInt(lp) | 0x00000040);
        } catch (ReflectiveOperationException e) {
            Logs.e(e);
        }
        position(0);
        wm.addView(root, lp);
    }

    private void position(float to) {
        shown = Math.max(0, Math.min(1, to));
        lp.x = Math.round((1 - shown) * travel) * outward;
        lp.dimAmount = DIM * shown;
    }

    private void apply(float to) {
        if (gone) return;
        position(to);
        wm.updateViewLayout(root, lp);
    }

    /** Follows a finger that has come {@code distance} pixels from the edge. */
    void drag(float distance) {
        if (moving != null) moving.cancel();
        apply(distance / travel);
    }

    /** Finishes the way in. */
    void open() {
        glide(1, null);
    }

    /** Goes back out and removes the window. */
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
        try {
            wm.removeView(root);
        } catch (RuntimeException e) {
            Logs.e(e);
        }
    }

    private void glide(float to, Runnable after) {
        if (moving != null) moving.cancel();
        moving = ValueAnimator.ofFloat(shown, to);
        moving.setDuration(Math.max(100, Math.round(280 * Math.abs(to - shown))));
        moving.setInterpolator(new DecelerateInterpolator(1.8f));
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
