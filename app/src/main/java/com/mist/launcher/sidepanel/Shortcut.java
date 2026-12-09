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
 * Holding MODIFIER and pressing the right stick toggles the panel; holding Home, the app switcher.
 */
final class Shortcut {
    static final String ACTION_TOGGLE = "com.mist.launcher.sidepanel.TOGGLE";
    private static final int MODIFIER = KeyEvent.KEYCODE_BUTTON_SELECT;
    private static final int TRIGGER = KeyEvent.KEYCODE_BUTTON_THUMBR;
    static final String ACTION_SWITCHER = "com.mist.launcher.sidepanel.SWITCHER";
    /** Sent by the hook inside the app that draws Android's recents screen. */
    static final String ACTION_OVERVIEW = "com.mist.launcher.sidepanel.OVERVIEW";

    static void hook(ClassLoader cl) throws ClassNotFoundException {
        holdHome(cl);
        Class<?> policy = Class.forName(
                "com.android.server.policy.PhoneWindowManager", false, cl);
        XposedBridge.hookAllMethods(policy, "interceptKeyBeforeQueueing", new XC_MethodHook() {
            private boolean modifierHeld;
            private int taken;

            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    KeyEvent ev = (KeyEvent) param.args[0];
                    boolean down = ev.getAction() == KeyEvent.ACTION_DOWN;
                    if (ev.getKeyCode() == MODIFIER) {
                        modifierHeld = down;
                    } else if (ev.getKeyCode() == TRIGGER) {
                        if (down && modifierHeld && ev.getRepeatCount() == 0) {
                            taken = ev.getKeyCode();
                            send(param.thisObject, ACTION_TOGGLE);
                        }
                        // Returning 0 keeps the press away from the foreground app.
                        if (taken == ev.getKeyCode()) {
                            param.setResult(0);
                            if (!down) taken = 0;
                        }
                    }
                } catch (Throwable t) {
                    XposedBridge.log(t);
                }
            }
        });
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

    private static void send(Object policy, String action) throws ReflectiveOperationException {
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
        Context context = (Context) f.get(policy);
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
