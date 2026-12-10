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

import com.mist.launcher.sidepanel.Style;
import com.mist.launcher.sidepanel.SwitcherShape;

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
    /** How the switcher is laid out, read as the swipe begins. */
    private boolean rowSwitcher;
    private float density = 1f;
    private final Done done;

    /** Pictures taken as apps are left, for the ones the system has none of. */
    private static final java.util.LinkedHashMap<Integer, android.hardware.HardwareBuffer> PICTURES =
            new java.util.LinkedHashMap<>();

    private float shownScale = 1f, shownX, shownY;
    private boolean side;
    private int neighborId;
    private Runnable launch;
    private SurfaceControl neighbor;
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

    /** Sideways instead of up: {@code launch} opens task {@code id}, whose picture slides in. */
    void sideways(int id, Runnable launch) {
        side = true;
        neighborId = id;
        this.launch = launch;
    }

    /** The finger is {@code dx} px to the side of where it went down. */
    void slide(float dx) {
        if (dead || ending) return;
        offset = dx;
        if (ready) showSide(dx);
    }

    /** The finger lifted far enough: the other app takes over. */
    void switchOver() {
        if (dead || ending) return;
        ending = true;
        if (!ready) {
            pendingEnd = true;
            pendingHome = true;
            return;
        }
        finishSide(true);
    }

    private void finishSide(boolean over) {
        float from = offset;
        float to = over ? Math.signum(from == 0 ? 1 : from) * width : 0f;
        ValueAnimator anim = ValueAnimator.ofFloat(from, to);
        anim.setDuration(over ? 170 : 160);
        anim.setInterpolator(new DecelerateInterpolator(1.4f));
        anim.addUpdateListener(a -> showSide((float) a.getAnimatedValue()));
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if (over) {
                    // The picture now fills the screen; the real app starts up behind it.
                    launch.run();
                    main.postDelayed(() -> finish(false), 450);
                } else {
                    finish(false);
                }
            }
        });
        anim.start();
    }

    private void showSide(float dx) {
        if (app == null || app.leash == null || !app.leash.isValid()) return;
        SurfaceControl.Transaction t = new SurfaceControl.Transaction();
        t.setPosition(app.leash, dx, 0);
        if (neighbor != null && neighbor.isValid()) {
            t.setPosition(neighbor, dx > 0 ? -width : width, 0);
            t.setVisibility(neighbor, dx != 0);
        }
        t.apply();
        t.close();
    }

    /** A layer beside the app showing the other app's last picture, or plain black without one. */
    private void makeNeighbor() {
        try {
            android.hardware.HardwareBuffer buffer = snapshot(neighborId);
            SurfaceControl.Builder b = new SurfaceControl.Builder()
                    .setName("mist-neighbor")
                    .setParent(app.leash);
            if (buffer != null) {
                b.setFormat(android.graphics.PixelFormat.RGBA_8888)
                        .setBufferSize((int) width, (int) height);
            } else {
                // Without a picture, a plain dark sheet takes its place.
                call(b, "setEffectLayer", new Class<?>[0]);
            }
            neighbor = b.build();
            SurfaceControl.Transaction t = new SurfaceControl.Transaction();
            Log.i(TAG, "neighbor " + neighborId + (buffer == null ? " has no picture" : " has a picture"));
            // The leash has no size of its own, which would cut off a child beside the app.
            t.setCrop(app.leash, new Rect((int) -width, 0, (int) (width * 2), (int) height));
            t.setCrop(neighbor, new Rect(0, 0, (int) width, (int) height));
            t.setAlpha(neighbor, 1f);
            if (buffer != null) {
                t.setBuffer(neighbor, buffer);
                t.setScale(neighbor, width / buffer.getWidth(), height / buffer.getHeight());
            } else {
                call(t, "setColor", new Class<?>[] {SurfaceControl.class, float[].class},
                        neighbor, new float[] {0f, 0f, 0f});
            }
            t.setVisibility(neighbor, false);
            t.setLayer(neighbor, 1);
            t.apply();
            t.close();
        } catch (RuntimeException e) {
            Log.e(TAG, "neighbor", e);
            neighbor = null;
        }
    }

    /** Keeps a picture of the app in front, now, before it moves. */
    private void remember() {
        try {
            TaskSnapshot shot = controller.screenshotTask(app.taskId);
            android.hardware.HardwareBuffer buffer = shot == null ? null : shot.getHardwareBuffer();
            if (buffer == null) return;
            synchronized (PICTURES) {
                PICTURES.remove(app.taskId);
                PICTURES.put(app.taskId, buffer);
                while (PICTURES.size() > 8) {
                    PICTURES.remove(PICTURES.keySet().iterator().next());
                }
            }
        } catch (RemoteException | RuntimeException e) {
            Log.w(TAG, "picture", e);
        }
    }

    private static android.hardware.HardwareBuffer snapshot(int id) {
        synchronized (PICTURES) {
            android.hardware.HardwareBuffer kept = PICTURES.get(id);
            if (kept != null) return kept;
        }
        try {
            Class<?> atm = Class.forName("android.app.ActivityTaskManager");
            Object service = atm.getMethod("getService").invoke(null);
            for (Method m : service.getClass().getMethods()) {
                if (m.getName().equals("getTaskSnapshot") && m.getParameterCount() == 2) {
                    Object snap = m.invoke(service, id, false);
                    if (snap == null) return null;
                    return (android.hardware.HardwareBuffer) snap.getClass()
                            .getMethod("getHardwareBuffer").invoke(snap);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.e(TAG, "snapshot", e);
        }
        return null;
    }

    private void dropNeighbor() {
        if (neighbor == null) return;
        try {
            SurfaceControl.Transaction t = new SurfaceControl.Transaction();
            call(t, "remove", new Class<?>[] {SurfaceControl.class}, neighbor);
            t.apply();
            t.close();
        } catch (RuntimeException ignored) {
        }
        neighbor = null;
    }

    boolean alive() {
        return !dead;
    }

    /** Asks the system for the animation. False if it would not take the request. */
    boolean begin(Context context) {
        rowSwitcher = context.getSharedPreferences("mist_overlay", Context.MODE_PRIVATE)
                .getBoolean("switcherRow", false);
        density = context.getResources().getDisplayMetrics().density;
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
        if (side) finishSide(false);
        else settle(0f, false);
    }

    /**
     * The app shrinks to where the first card of the switcher will be; {@code shown} then brings the
     * switcher up, and the window is let go once that has covered it.
     */
    boolean intoCard(Runnable shown) {
        if (dead || ending || !ready || side) return false;
        ending = true;
        float fromScale = shownScale, fromX = shownX, fromY = shownY;
        boolean row = rowSwitcher;
        float toScale = row ? SwitcherShape.ROW_WIDTH : 0.3125f;
        float toX = row ? Style.MARGIN * density : width * 0.0198f;
        float toY = row ? SwitcherShape.rowTop((int) width, (int) height, density) : height * 0.1204f;
        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(170);
        anim.setInterpolator(new DecelerateInterpolator(1.6f));
        anim.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            if (app == null || !app.leash.isValid()) return;
            float scale = fromScale + (toScale - fromScale) * f;
            SurfaceControl.Transaction t = new SurfaceControl.Transaction();
            t.setScale(app.leash, scale, scale);
            t.setPosition(app.leash, fromX + (toX - fromX) * f, fromY + (toY - fromY) * f);
            t.setAlpha(app.leash, 1f);
            corners(t, app.leash, 28f * scale);
            t.apply();
            t.close();
        });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                shown.run();
                main.postDelayed(() -> {
                    if (!dead) {
                        show(0f, 0f);
                        finish(false);
                    }
                }, 380);
            }
        });
        anim.start();
        return true;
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
        dropNeighbor();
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
        shownScale = scale;
        shownX = cx - width * scale / 2f;
        shownY = cy - height * scale / 2f;
        SurfaceControl.Transaction t = new SurfaceControl.Transaction();
        t.setScale(app.leash, scale, scale);
        t.setPosition(app.leash, shownX, shownY);
        t.setAlpha(app.leash, alpha);
        corners(t, app.leash, 28f * Math.min(p * 3f, 1f) * scale);
        t.apply();
        t.close();
    }

    private static void call(Object target, String name, Class<?>[] types, Object... args) {
        try {
            target.getClass().getMethod(name, types).invoke(target, args);
        } catch (ReflectiveOperationException e) {
            Log.w(TAG, name, e);
        }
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
        remember();
        if (side) makeNeighbor();
        if (pendingEnd) {
            if (side) finishSide(pendingHome);
            else if (pendingHome) settle(END, true);
            else settle(0f, false);
        } else if (side) {
            showSide(offset);
        } else {
            show(progress, offset);
        }
    }
}
