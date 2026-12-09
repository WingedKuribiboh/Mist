package com.mist.launcher.recents;

import android.animation.ValueAnimator;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import android.view.IRecentsAnimationController;
import android.view.IRecentsAnimationRunner;
import android.view.RemoteAnimationTarget;
import android.view.SurfaceControl;
import android.view.animation.DecelerateInterpolator;
import android.window.TaskSnapshot;

import java.lang.reflect.Method;

/**
 * The window of the app in front, held by the system and moved by Mist: it shrinks under the finger
 * on a swipe up, then either settles into home or springs back to where it was.
 */
final class RecentsAnim {
    private static final String TAG = "MistRecents";
    private static final String MIST = "com.mist.launcher";
    private static final float SHRINK = 0.6f;
    private static final float END = 1.15f;

    interface Done {
        /** Called when the animation is over; {@code played} is false if it never got going. */
        void finished(boolean played);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final float width, height;
    private final Done done;

    private IRecentsAnimationController controller;
    private RemoteAnimationTarget app;
    private boolean ready, dead, ending;
    private float progress, offset;
    private boolean pendingEnd, pendingHome;
    private final Runnable giveUp = this::timeout;

    private void timeout() {
        if (!ready && !dead) {
            Log.w(TAG, "animation never started");
            dead = true;
            done.finished(false);
        }
    }

    RecentsAnim(float width, float height, Done done) {
        this.width = width;
        this.height = height;
        this.done = done;
    }

    boolean alive() {
        return !dead;
    }

    /** Asks the system for the animation. False if it would not take the request. */
    boolean begin(Context context) {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .setComponent(new ComponentName(MIST, MIST + ".MainActivity"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            Class<?> atm = Class.forName("android.app.ActivityTaskManager");
            Object service = atm.getMethod("getService").invoke(null);
            for (Method m : service.getClass().getMethods()) {
                if (m.getName().equals("startRecentsActivity") && m.getParameterCount() == 3) {
                    m.invoke(service, home, SystemClock.uptimeMillis(), runner);
                    main.postDelayed(giveUp, 900);
                    return true;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.e(TAG, "recents animation", e);
        }
        dead = true;
        return false;
    }

    /** The finger is {@code rise} px above where it went down and {@code dx} px to the side. */
    void drag(float rise, float dx) {
        if (dead || ending) return;
        progress = Math.max(0f, Math.min(1f, rise / (height * 0.5f)));
        offset = dx;
        if (ready) show(progress, offset);
    }

    /** The finger lifted far enough: go home. */
    void commit() {
        if (dead || ending) return;
        ending = true;
        if (!ready) {
            pendingEnd = true;
            pendingHome = true;
            return;
        }
        settle(END, true);
    }

    /** The finger lifted too soon, or something else took over: go back to the app. */
    void cancel() {
        if (dead || ending) return;
        ending = true;
        if (!ready) {
            pendingEnd = true;
            pendingHome = false;
            return;
        }
        settle(0f, false);
    }

    /** Back to the app at once, for when something else is about to be drawn over it. */
    void abort() {
        if (dead) return;
        ending = true;
        if (!ready) {
            pendingEnd = true;
            pendingHome = false;
            return;
        }
        show(0f, 0f);
        finish(false);
    }

    private void settle(float target, boolean home) {
        ValueAnimator anim = ValueAnimator.ofFloat(progress, target);
        float from = offset;
        anim.setDuration(home ? 190 : 170);
        anim.setInterpolator(new DecelerateInterpolator(1.4f));
        anim.addUpdateListener(a -> {
            float p = (float) a.getAnimatedValue();
            float f = a.getAnimatedFraction();
            show(p, from * (home ? 1f : 1f - f));
        });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                finish(home);
            }
        });
        anim.start();
    }

    private void finish(boolean home) {
        if (dead) return;
        dead = true;
        main.removeCallbacks(giveUp);
        try {
            if (home) controller.setWillFinishToHome(true);
            controller.finish(home, home);
        } catch (RemoteException | RuntimeException e) {
            Log.e(TAG, "finish", e);
        }
        done.finished(true);
    }

    private void show(float p, float dx) {
        if (app == null || app.leash == null || !app.leash.isValid()) return;
        float scale = 1f - SHRINK * Math.min(p, 1f);
        float cx = width / 2f + dx;
        float cy = height / 2f - Math.min(p, 1f) * height * 0.16f;
        float alpha = p <= 0.9f ? 1f : Math.max(0f, 1f - (p - 0.9f) / (END - 0.9f));
        if (p > 1f) scale -= (p - 1f) * 0.5f;
        SurfaceControl.Transaction t = new SurfaceControl.Transaction();
        t.setScale(app.leash, scale, scale);
        t.setPosition(app.leash, cx - width * scale / 2f, cy - height * scale / 2f);
        t.setAlpha(app.leash, alpha);
        corners(t, app.leash, 28f * Math.min(p * 3f, 1f) * scale);
        t.apply();
        t.close();
    }

    private static void corners(SurfaceControl.Transaction t, SurfaceControl leash, float radius) {
        try {
            SurfaceControl.Transaction.class
                    .getMethod("setCornerRadius", SurfaceControl.class, float.class)
                    .invoke(t, leash, radius);
        } catch (ReflectiveOperationException ignored) {
            // square corners are only a little less pretty
        }
    }

    private final IRecentsAnimationRunner.Stub runner = new IRecentsAnimationRunner.Stub() {
        @Override
        public void onAnimationStart(IRecentsAnimationController c, RemoteAnimationTarget[] apps,
                RemoteAnimationTarget[] wallpapers, Rect insets, Rect minimized) {
            main.post(() -> started(c, apps));
        }

        @Override
        public void onAnimationCanceled(int[] taskIds, TaskSnapshot[] snapshots) {
            main.post(() -> {
                Log.w(TAG, "animation canceled");
                if (dead) return;
                dead = true;
                main.removeCallbacks(giveUp);
                done.finished(false);
            });
        }

        @Override
        public void onTasksAppeared(RemoteAnimationTarget[] apps) {
        }
    };

    private void started(IRecentsAnimationController c, RemoteAnimationTarget[] apps) {
        if (dead) {
            try {
                c.finish(false, false);
            } catch (RemoteException ignored) {
            }
            return;
        }
        main.removeCallbacks(giveUp);
        controller = c;
        if (apps != null) {
            for (RemoteAnimationTarget target : apps) {
                if (target.mode == RemoteAnimationTarget.MODE_CLOSING) {
                    app = target;
                    break;
                }
            }
        }
        if (app == null) {
            Log.w(TAG, "nothing to animate");
            dead = true;
            try {
                c.finish(false, false);
            } catch (RemoteException ignored) {
            }
            done.finished(false);
            return;
        }
        ready = true;
        Log.i(TAG, "animating task " + app.taskId);
        if (pendingEnd) {
            if (pendingHome) settle(END, true);
            else settle(0f, false);
        } else {
            show(progress, offset);
        }
    }
}
