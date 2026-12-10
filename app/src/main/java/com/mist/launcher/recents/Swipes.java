package com.mist.launcher.recents;

import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import com.mist.launcher.R;
import android.view.Display;
import android.view.HapticFeedbackConstants;
import android.view.InputChannel;
import android.view.InputEvent;
import android.view.InputEventReceiver;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * The swipes along the bottom of the screen: up for home, up and hold for the switcher, sideways for
 * the previous app. The two corners are left to SystemUI's side of Mist, which makes them Back.
 */
final class Swipes {
    private static final String TAG = "MistRecents";
    private static final String MIST = "com.mist.launcher";
    private static final String SYSUI = "com.android.systemui";
    private static final int HOLD_MS = 180;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable held = this::hold;
    private Object monitor;
    private InputEventReceiver receiver;

    private boolean tracking;
    private boolean up;
    private boolean sideways;
    private boolean done;
    private RecentsAnim anim;
    private boolean wantHome;
    private float downX, downY, restX, restY;

    Swipes(Context context) {
        this.context = context;
    }

    /** Needs MONITOR_INPUT, which the system grants to its recents app. */
    void start() {
        if (monitor != null) return;
        try {
            Class<?> type = Class.forName("android.hardware.input.InputManager");
            Object input = type.getMethod("getInstance").invoke(null);
            monitor = type.getMethod("monitorGestureInput", String.class, int.class)
                    .invoke(input, "mist-swipes", Display.DEFAULT_DISPLAY);
            InputChannel channel = (InputChannel) monitor.getClass()
                    .getMethod("getInputChannel").invoke(monitor);
            receiver = new InputEventReceiver(channel, Looper.getMainLooper()) {
                @Override
                public void onInputEvent(InputEvent event) {
                    try {
                        if (event instanceof MotionEvent) onTouch((MotionEvent) event);
                    } catch (RuntimeException e) {
                        Log.e(TAG, "gesture", e);
                    } finally {
                        finishInputEvent(event, true);
                    }
                }
            };
            Log.i(TAG, "watching swipes");
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.e(TAG, "no input monitor", e);
        }
    }

    private float dp(int v) {
        return v * context.getResources().getDisplayMetrics().density;
    }

    private void onTouch(MotionEvent ev) {
        float x = ev.getRawX();
        float y = ev.getRawY();
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                Point screen = new Point();
                context.getSystemService(DisplayManager.class)
                        .getDisplay(Display.DEFAULT_DISPLAY).getRealSize(screen);
                up = sideways = done = false;
                anim = null;
                wantHome = false;
                downX = restX = x;
                downY = restY = y;
                tracking = y > screen.y - dp(32) && x >= dp(110) && x <= screen.x - dp(110)
                        && !context.getSystemService(KeyguardManager.class).isKeyguardLocked();
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!tracking || done) return;
                float slop = ViewConfiguration.get(context).getScaledTouchSlop();
                if (!up && !sideways) {
                    float rise = downY - y;
                    float run = Math.abs(x - downX);
                    if (rise > slop && rise >= run) {
                        up = pilfer();
                        if (up) startAnimation();
                    }
                    else if (run > slop * 2 && run > rise) {
                        sideways = pilfer();
                        if (sideways) startSlide(x > downX);
                    }
                }
                if (up && anim != null) anim.drag(downY - y, x - downX);
                if (sideways && anim != null) anim.slide(x - downX);
                // A finger that stops moving, well up the screen, is asking for the switcher.
                if (up && (Math.abs(x - restX) > slop || Math.abs(y - restY) > slop)) {
                    restX = x;
                    restY = y;
                    main.removeCallbacks(held);
                    if (downY - y > dp(48)) main.postDelayed(held, HOLD_MS);
                }
                break;
            }
            case MotionEvent.ACTION_UP:
                main.removeCallbacks(held);
                if (tracking && !done) {
                    if (up && downY - y > dp(40)) {
                        wantHome = true;
                        if (anim != null && anim.alive()) anim.commit();
                        else goHome();
                    } else if (up && anim != null) anim.cancel();
                    else if (sideways && Math.abs(x - downX) > dp(60)) {
                        if (anim != null && anim.alive()) anim.switchOver();
                        else previousApp(x > downX);
                    } else if (sideways && anim != null) anim.cancel();
                }
                tracking = false;
                break;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_POINTER_DOWN:
                main.removeCallbacks(held);
                if (tracking && anim != null) anim.cancel();
                tracking = false;
                break;
            default:
                break;
        }
    }

    private void hold() {
        done = true;
        vibrate();
        if (anim != null && anim.intoCard(this::showSwitcher)) return;
        if (anim != null) anim.abort();
        showSwitcher();
    }

    private void showSwitcher() {
        // SystemUI draws the switcher; only holders of STATUS_BAR are heeded.
        context.sendBroadcast(new Intent("com.mist.launcher.sidepanel.OVERVIEW")
                .setPackage(SYSUI).addFlags(Intent.FLAG_RECEIVER_FOREGROUND));
        Log.i(TAG, "switcher");
    }

    private void vibrate() {
        android.os.Vibrator vibrator = context.getSystemService(android.os.Vibrator.class);
        if (vibrator != null) {
            vibrator.vibrate(android.os.VibrationEffect.createPredefined(
                    android.os.VibrationEffect.EFFECT_TICK));
        }
    }

    /** Starts moving the app's window with the finger, unless Mist itself is what is in front. */
    private void startAnimation() {
        List<ActivityManager.RecentTaskInfo> tasks = recent();
        if (tasks.isEmpty() || MIST.equals(packageOf(tasks.get(0)))) return;
        Point screen = new Point();
        context.getSystemService(DisplayManager.class)
                .getDisplay(Display.DEFAULT_DISPLAY).getRealSize(screen);
        RecentsAnim started = new RecentsAnim(screen.x, screen.y, played -> {
            // If the window could not be moved, home still has to be reached.
            if (!played && wantHome) goHome();
        });
        if (started.begin(context)) anim = started;
    }

    private boolean pilfer() {
        try {
            monitor.getClass().getMethod("pilferPointers").invoke(monitor);
            return true;
        } catch (ReflectiveOperationException e) {
            Log.e(TAG, "pilfer", e);
            return false;
        }
    }

    private void goHome() {
        List<ActivityManager.RecentTaskInfo> tasks = recent();
        // Sent to Mist while it is already in front, "home" would open its menu instead.
        if (!tasks.isEmpty() && MIST.equals(packageOf(tasks.get(0)))) return;
        context.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Log.i(TAG, "home");
    }

    // Swiping again soon after a switch carries on along the same list of apps, even though each
    // switch moves the app to the front of the system's own list.
    private static final long STEP_WINDOW_MS = 3000;
    private final List<Integer> order = new ArrayList<>();
    private int cursor;
    private long lastStep;

    /** The app one step older (or newer) than the one showing, or -1 at either end of the list. */
    private int step(boolean older) {
        if (order.isEmpty() || android.os.SystemClock.uptimeMillis() - lastStep > STEP_WINDOW_MS) {
            List<ActivityManager.RecentTaskInfo> tasks = recent();
            order.clear();
            for (ActivityManager.RecentTaskInfo task : tasks) {
                String pkg = packageOf(task);
                if (!pkg.isEmpty() && !MIST.equals(pkg) && !SYSUI.equals(pkg)
                        && !task.baseIntent.hasCategory(Intent.CATEGORY_HOME)) {
                    order.add(task.taskId);
                }
            }
            // At home nothing is showing, so the first step lands on the newest app.
            cursor = !tasks.isEmpty() && !order.isEmpty() && tasks.get(0).taskId == order.get(0) ? 0 : -1;
        }
        int to = cursor + (older ? 1 : -1);
        return to < 0 || to >= order.size() ? -1 : order.get(to);
    }

    private boolean inApp() {
        List<ActivityManager.RecentTaskInfo> tasks = recent();
        return !tasks.isEmpty() && !MIST.equals(packageOf(tasks.get(0)));
    }

    /** Starts the picture of the other app sliding in with the finger, when there is one. */
    private void startSlide(boolean older) {
        if (!inApp()) return;
        int id = step(older);
        if (id < 0) return;
        Point screen = new Point();
        context.getSystemService(DisplayManager.class)
                .getDisplay(Display.DEFAULT_DISPLAY).getRealSize(screen);
        RecentsAnim started = new RecentsAnim(screen.x, screen.y, played -> { });
        started.sideways(id, () -> switchTo(id, android.app.ActivityOptions
                .makeCustomAnimation(context, 0, 0).toBundle()));
        if (started.begin(context)) anim = started;
    }

    private void previousApp(boolean fromLeft) {
        int id = step(fromLeft);
        if (id < 0) return;
        // The app dragged away leaves in the direction of the finger; the other comes in behind it.
        android.os.Bundle options = android.app.ActivityOptions.makeCustomAnimation(context,
                fromLeft ? R.anim.slide_in_from_left : R.anim.slide_in_from_right,
                fromLeft ? R.anim.slide_out_to_right : R.anim.slide_out_to_left).toBundle();
        switchTo(id, options);
    }

    private void switchTo(int id, android.os.Bundle options) {
        cursor = Math.max(order.indexOf(id), 0);
        lastStep = android.os.SystemClock.uptimeMillis();
        try {
            Class<?> atm = Class.forName("android.app.ActivityTaskManager");
            Object service = atm.getMethod("getService").invoke(null);
            for (Method m : service.getClass().getMethods()) {
                if (m.getName().equals("startActivityFromRecents")) {
                    m.invoke(service, id, options);
                    break;
                }
            }
            Log.i(TAG, "previous app");
        } catch (ReflectiveOperationException e) {
            Log.e(TAG, "switch", e);
        }
    }

    private static String packageOf(ActivityManager.RecentTaskInfo task) {
        return task.baseIntent.getComponent() == null
                ? "" : task.baseIntent.getComponent().getPackageName();
    }

    /** Newest first, the one in front included. */
    @SuppressWarnings("unchecked")
    private List<ActivityManager.RecentTaskInfo> recent() {
        try {
            Class<?> atm = Class.forName("android.app.ActivityTaskManager");
            Object manager = atm.getMethod("getInstance").invoke(null);
            return (List<ActivityManager.RecentTaskInfo>) atm
                    .getMethod("getRecentTasks", int.class, int.class, int.class)
                    .invoke(manager, 12, ActivityManager.RECENT_IGNORE_UNAVAILABLE, 0);
        } catch (ReflectiveOperationException e) {
            Log.e(TAG, "recent tasks", e);
            return new ArrayList<>();
        }
    }
}
