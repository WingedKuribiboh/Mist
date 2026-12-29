package com.mist.launcher.sidepanel;

import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import de.robv.android.xposed.XposedBridge;

/**
 * Mist's touch gestures, fed by SystemUI's back-gesture input monitor in place of the stock back
 * swipe: right edge for the quick panel, left edge for the Mist menu, up from either bottom corner
 * for back, down from the top for the status pill. Other bottom swipes are left to Android.
 * The left edge is really the Home button's own toggle wearing a swipe: over Mist's own screens the
 * menu already exists in there, so it is that same one which opens, not a second copy laid over it.
 */
final class Gestures {
    // WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL (hidden; SystemUI may use it).
    private static final int WINDOW_TYPE = 2024;
    private static final String MIST = "com.mist.launcher";

    private enum Zone {
        PANEL, MENU, HOME, BACK, STATUS
    }

    private final Context context;
    private final WindowManager wm;
    private final SidePanel panel;
    private final MistMenu menu;
    private final Handler main = new Handler(Looper.getMainLooper());

    private Zone zone;
    private float downX, downY;
    private boolean claimed;
    /** The finger's speed along the swipe, in pixels a millisecond, from its last movement. */
    private float speed;
    private float lastTravel;
    private long lastTime;
    private View toast;
    private final Runnable hideToast = this::hideToast;

    Gestures(Context context, SidePanel panel) {
        this.context = context;
        this.wm = context.getSystemService(WindowManager.class);
        this.panel = panel;
        this.menu = new MistMenu(context);
    }

    private int dp(int v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }

    /** Called on SystemUI's main thread for every touch on the screen. */
    void onTouch(Object backHandler, MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getRawX();
                downY = ev.getRawY();
                claimed = false;
                speed = 0;
                lastTravel = 0;
                lastTime = ev.getEventTime();
                zone = context.getSystemService(KeyguardManager.class).isKeyguardLocked()
                        ? null : zoneAt(downX, downY);
                break;
            case MotionEvent.ACTION_MOVE:
                if (zone == null) return;
                if (claimed) {
                    follow(ev);
                    return;
                }
                float slop = ViewConfiguration.get(context).getScaledTouchSlop();
                float along = travel(ev);
                float across = zone == Zone.PANEL || zone == Zone.MENU || zone == Zone.HOME
                        ? Math.abs(ev.getRawY() - downY) : Math.abs(ev.getRawX() - downX);
                if (along > slop && along > across) {
                    // The app, and Android's home gesture, are told the touch is over.
                    claimed = pilfer(backHandler);
                    if (claimed) {
                        hideToast();
                        follow(ev);
                    }
                } else if (across > slop * 2) {
                    zone = null;
                }
                break;
            case MotionEvent.ACTION_UP:
                if (zone != null && claimed) {
                    if (zone == Zone.PANEL || zone == Zone.MENU) {
                        // A flick opens it, as does bringing it well out; a flick back does not.
                        float flick = context.getResources().getDisplayMetrics().density * 0.4f;
                        release(speed > flick || speed > -flick && travel(ev) > dp(110));
                    } else if (travel(ev) > dp(36)) {
                        act(zone);
                    }
                }
                zone = null;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
                if (zone != null && claimed) release(false);
                zone = null;
                break;
            default:
                break;
        }
    }

    /** The panel and the menu come out with the finger. */
    private void follow(MotionEvent ev) {
        if (zone != Zone.PANEL && zone != Zone.MENU) return;
        float travel = travel(ev);
        long time = ev.getEventTime();
        if (time > lastTime) speed = (travel - lastTravel) / (time - lastTime);
        lastTravel = travel;
        lastTime = time;
        if (zone == Zone.PANEL) panel.drag(travel);
        else menu.drag(travel);
    }

    private void release(boolean open) {
        if (zone == Zone.PANEL) panel.release(open);
        else if (zone == Zone.MENU) menu.release(open);
    }

    /** How far the finger has moved in the direction this zone asks for. */
    private float travel(MotionEvent ev) {
        switch (zone) {
            case PANEL:
                return downX - ev.getRawX();
            case MENU:
            case HOME:
                return ev.getRawX() - downX;
            case STATUS:
                return ev.getRawY() - downY;
            default:
                return downY - ev.getRawY();
        }
    }

    static boolean isCorner(float x, float y, int width, int height, float density) {
        return y > height - 32 * density && (x < 110 * density || x > width - 110 * density);
    }

    private Zone zoneAt(float x, float y) {
        Point screen = new Point();
        context.getDisplay().getRealSize(screen);
        if (isCorner(x, y, screen.x, screen.y, context.getResources().getDisplayMetrics().density)) {
            return Zone.BACK;
        }
        if (y > screen.y - dp(32)) return null;
        if (x < dp(24)) return onMist() ? Zone.HOME : Zone.MENU;
        if (x > screen.x - dp(24)) return Zone.PANEL;
        if (y < dp(24)) return Zone.STATUS;
        return null;
    }

    private void act(Zone which) {
        hideToast();
        switch (which) {
            case BACK:
                back();
                break;
            case HOME:
                // The same toggle a real Home press sends, so the one menu that is already inside
                // Mist answers it, instead of a second window from here laid over that same screen.
                injectKey(KeyEvent.KEYCODE_BACK, InputDevice.SOURCE_GAMEPAD);
                break;
            case STATUS:
                // The launcher already shows the status there.
                if (onMist()) break;
                ThemeProvider.apply(context);
                // The launcher's own pill, in its place.
                show(StatusStrip.pill(context), Gravity.TOP | Gravity.RIGHT, 3500);
                break;
        }
    }

    private boolean onMist() {
        List<ActivityManager.RunningTaskInfo> tasks =
                context.getSystemService(ActivityManager.class).getRunningTasks(1);
        return !tasks.isEmpty() && tasks.get(0).topActivity != null
                && MIST.equals(tasks.get(0).topActivity.getPackageName());
    }

    private void show(View view, int gravity, int millis) {
        hideToast();
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                WINDOW_TYPE, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = gravity;
        lp.x = dp(18);
        lp.y = dp(8);
        lp.setFitInsetsTypes(0);
        lp.setTitle("MistPill");
        wm.addView(view, lp);
        toast = view;
        view.setAlpha(0);
        view.animate().alpha(1).setDuration(150).start();
        main.postDelayed(hideToast, millis);
    }

    private void hideToast() {
        main.removeCallbacks(hideToast);
        final View closing = toast;
        if (closing == null) return;
        toast = null;
        closing.animate().alpha(0).setDuration(150).withEndAction(() -> {
            try {
                wm.removeView(closing);
            } catch (RuntimeException e) {
                XposedBridge.log(e);
            }
        }).start();
    }

    private static boolean pilfer(Object backHandler) {
        try {
            Field field = backHandler.getClass().getDeclaredField("mInputMonitor");
            field.setAccessible(true);
            Object monitor = field.get(backHandler);
            monitor.getClass().getMethod("pilferPointers").invoke(monitor);
            return true;
        } catch (ReflectiveOperationException | NullPointerException e) {
            XposedBridge.log(e);
            return false;
        }
    }

    private void back() {
        injectKey(KeyEvent.KEYCODE_BACK, InputDevice.SOURCE_KEYBOARD);
    }

    /** As if a real key with this source had been pressed and released just now. */
    private void injectKey(int keyCode, int source) {
        try {
            Class<?> type = Class.forName("android.hardware.input.InputManager");
            Object input = type.getMethod("getInstance").invoke(null);
            Method inject = type.getMethod("injectInputEvent", InputEvent.class, int.class);
            long now = SystemClock.uptimeMillis();
            for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
                inject.invoke(input, new KeyEvent(now, now, action, keyCode, 0, 0,
                        KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
                        KeyEvent.FLAG_FROM_SYSTEM | KeyEvent.FLAG_VIRTUAL_HARD_KEY, source), 0);
            }
        } catch (ReflectiveOperationException e) {
            XposedBridge.log(e);
        }
    }
}
