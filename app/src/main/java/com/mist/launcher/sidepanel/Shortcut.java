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
 * Holding MODIFIER and pressing TRIGGER asks SystemUI to toggle the panel.
 */
final class Shortcut {
    static final String ACTION_TOGGLE = "com.mist.launcher.sidepanel.TOGGLE";
    private static final int MODIFIER = KeyEvent.KEYCODE_BUTTON_SELECT;
    private static final int TRIGGER = KeyEvent.KEYCODE_BUTTON_THUMBR;

    static void hook(ClassLoader cl) throws ClassNotFoundException {
        Class<?> policy = Class.forName(
                "com.android.server.policy.PhoneWindowManager", false, cl);
        XposedBridge.hookAllMethods(policy, "interceptKeyBeforeQueueing", new XC_MethodHook() {
            private boolean modifierHeld;
            private boolean triggerTaken;

            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    KeyEvent ev = (KeyEvent) param.args[0];
                    boolean down = ev.getAction() == KeyEvent.ACTION_DOWN;
                    if (ev.getKeyCode() == MODIFIER) {
                        modifierHeld = down;
                    } else if (ev.getKeyCode() == TRIGGER) {
                        if (down && modifierHeld && ev.getRepeatCount() == 0) {
                            triggerTaken = true;
                            send(param.thisObject);
                        }
                        // Returning 0 keeps the press away from the foreground app.
                        if (triggerTaken) param.setResult(0);
                        if (!down) triggerTaken = false;
                    }
                } catch (Throwable t) {
                    XposedBridge.log(t);
                }
            }
        });
    }

    private static void send(Object policy) throws ReflectiveOperationException {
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
                        new Intent(ACTION_TOGGLE).setPackage("com.android.systemui"),
                        Process.myUserHandle());
            } catch (Throwable t) {
                XposedBridge.log(t);
            }
        });
    }
}
