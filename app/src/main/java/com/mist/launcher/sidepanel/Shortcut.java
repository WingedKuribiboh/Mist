package com.mist.launcher.sidepanel;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.view.KeyEvent;

import java.lang.reflect.Field;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * Runs in system_server, the only place that sees controller buttons while a game has focus.
 * Holding MODIFIER and pressing the right stick toggles the panel; holding Home, the app switcher;
 * holding MODIFIER and a volume key steps the screen's brightness instead of the volume.
 */
final class Shortcut {
    static final String ACTION_TOGGLE = "com.mist.launcher.sidepanel.TOGGLE";
    private static final int MODIFIER = KeyEvent.KEYCODE_BUTTON_SELECT;
    private static final int TRIGGER = KeyEvent.KEYCODE_BUTTON_THUMBR;
    static final String ACTION_SWITCHER = "com.mist.launcher.sidepanel.SWITCHER";
    /** Sent by the hook inside the app that draws Android's recents screen. */
    static final String ACTION_OVERVIEW = "com.mist.launcher.sidepanel.OVERVIEW";

    private static Brightness brightness;

    static void hook(ClassLoader cl) throws ClassNotFoundException {
        holdHome(cl);
        Class<?> policy = Class.forName(
                "com.android.server.policy.PhoneWindowManager", false, cl);
        XposedBridge.hookAllMethods(policy, "interceptKeyBeforeQueueing", new XC_MethodHook() {
            private static final long REPEAT_DELAY = 350;
            private static final long REPEAT_INTERVAL = 120;

            private boolean modifierHeld;
            private int taken;
            private int volumeHeld;
            private final Handler handler = new Handler(Looper.getMainLooper());
            private final Runnable repeat = new Runnable() {
                @Override
                public void run() {
                    if (volumeHeld == 0) return;
                    step(volumeHeld);
                    handler.postDelayed(this, REPEAT_INTERVAL);
                }
            };

            private void step(int key) {
                try {
                    Brightness b = brightness;
                    if (b == null) return;
                    int next = b.current() + (key == KeyEvent.KEYCODE_VOLUME_UP ? 1 : -1);
                    b.set(Math.max(0, Math.min(b.names().size() - 1, next)));
                } catch (Throwable t) {
                    XposedBridge.log(t);
                }
            }

            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    KeyEvent ev = (KeyEvent) param.args[0];
                    boolean down = ev.getAction() == KeyEvent.ACTION_DOWN;
                    int key = ev.getKeyCode();
                    if (key == MODIFIER) {
                        modifierHeld = down;
                        if (!down && volumeHeld != 0) {
                            volumeHeld = 0;
                            handler.removeCallbacks(repeat);
                        }
                    } else if (key == TRIGGER) {
                        if (down && modifierHeld && ev.getRepeatCount() == 0) {
                            taken = key;
                            send(param.thisObject, ACTION_TOGGLE);
                        }
                        // Returning 0 keeps the press away from the foreground app.
                        if (taken == key) {
                            param.setResult(0);
                            if (!down) taken = 0;
                        }
                    } else if (modifierHeld && (key == KeyEvent.KEYCODE_VOLUME_UP || key == KeyEvent.KEYCODE_VOLUME_DOWN)) {
                        // Held, so a volume press steps brightness instead, the same steps as the quick
                        // panel's slider, and keeps stepping while it stays held, the way volume itself does.
                        if (down && ev.getRepeatCount() == 0) {
                            ensureBrightness(param.thisObject);
                            volumeHeld = key;
                            step(key);
                            handler.removeCallbacks(repeat);
                            handler.postDelayed(repeat, REPEAT_DELAY);
                        } else if (!down && volumeHeld == key) {
                            volumeHeld = 0;
                            handler.removeCallbacks(repeat);
                        }
                        param.setResult(0);
                    }
                } catch (Throwable t) {
                    XposedBridge.log(t);
                }
            }
        });
    }

    private static void ensureBrightness(Object policy) throws ReflectiveOperationException {
        if (brightness == null) brightness = new Brightness(context(policy));
    }

    /** Android does nothing on a long press of Home here, so the press is free to use. */
    private static void holdHome(ClassLoader cl) {
        XC_MethodHook open = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    Object handler = param.thisObject;
                    // So that releasing the button does not also go home.
                    Field consumed = handler.getClass().getDeclaredField("mHomeConsumed");
                    consumed.setAccessible(true);
                    consumed.setBoolean(handler, true);
                    Field outer = handler.getClass().getDeclaredField("this$0");
                    outer.setAccessible(true);
                    send(outer.get(handler), ACTION_SWITCHER);
                    param.setResult(null);
                } catch (Throwable t) {
                    XposedBridge.log(t);
                }
            }
        };
        try {
            int found = XposedBridge.hookAllMethods(Class.forName(
                    "com.android.server.policy.PhoneWindowManager$DisplayHomeButtonHandler",
                    false, cl), "handleLongPressOnHome", open).size();
            XposedBridge.log("SideQS: hold-Home hooks " + found);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    private static Context context(Object policy) throws ReflectiveOperationException {
        Field f = null;
        for (Class<?> c = policy.getClass(); f == null; c = c.getSuperclass()) {
            if (c == null) throw new NoSuchFieldException("mContext");
            try {
                f = c.getDeclaredField("mContext");
            } catch (NoSuchFieldException e) {
                // Look in the superclass.
            }
        }
        f.setAccessible(true);
        return (Context) f.get(policy);
    }

    private static void send(Object policy, String action) throws ReflectiveOperationException {
        Context context = context(policy);
        // Off the input thread.
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                context.sendBroadcastAsUser(
                        new Intent(action).setPackage("com.android.systemui"),
                        Process.myUserHandle());
            } catch (Throwable t) {
                XposedBridge.log(t);
            }
        });
    }
}
