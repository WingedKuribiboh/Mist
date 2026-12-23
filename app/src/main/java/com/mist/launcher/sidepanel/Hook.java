package com.mist.launcher.sidepanel;

import android.app.Activity;
import android.app.Application;
import android.graphics.Rect;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import java.lang.reflect.Field;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class Hook implements IXposedHookLoadPackage {
    private static final String SYSUI = "com.android.systemui";
    private static final String BACK = SYSUI + ".navigationbar.gestural.EdgeBackGestureHandler";

    private static SidePanel panel;
    private static VolumeOverlay volume;
    private static Banner banner;
    private static Gestures gestures;
    static AppSwitcher switcher;
    private static Application launcher;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam p) {
        if ("android".equals(p.packageName)) {
            // System framework: only needed for the controller shortcut.
            try {
                Shortcut.hook(p.classLoader);
            } catch (Throwable t) {
                XposedBridge.log(t);
            }
            return;
        }
        if ("com.android.launcher3".equals(p.packageName)) {
            // With Mist installed as the system's recents app, Android's launcher no longer
            // handles gestures at all, so there is nothing here to bend.
            if (new java.io.File("/system/system_ext/priv-app/Mist/Mist.apk").exists()) {
                XposedBridge.log("SideQS: Mist is the system recents app; leaving the stock launcher alone");
                return;
            }
            // Without it, Android's own recent-apps screen lives here, behind the swipe-up-and-hold gesture.
            try {
                replaceOverview(p.classLoader);
                leaveCorners(p.classLoader);
            } catch (Throwable t) {
                XposedBridge.log(t);
            }
            return;
        }
        if (!SYSUI.equals(p.packageName)) return;
        try {
            hideStatusBar(p.classLoader);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
        try {
            hideGestureHandle(p.classLoader);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
        try {
            hideBarShading(p.classLoader);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
        try {
            watchStatusBar(p.classLoader);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
        try {
            hideKeyguardStatusBar(p.classLoader);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
        try {
            replaceVolumeDialog(p.classLoader);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
        try {
            hookTileHost(p.classLoader);
        } catch (Throwable t) {
            XposedBridge.log(t);
            return;
        }
        try {
            hookNotificationListener(p.classLoader);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
        try {
            keepHeadsUp(p.classLoader);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
        try {
            replaceHeadsUp(p.classLoader);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
        try {
            replaceRecents(p.classLoader);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
        try {
            hookBackGesture(p.classLoader);
        } catch (Throwable t) {
            // Controller shortcuts still work.
            XposedBridge.log(t);
        }
    }

    /**
     * Gives the status bar window no height, so it is not drawn and apps get its space. The
     * launcher and the side panel show the status themselves. The lock screen draws its own.
     */
    private void hideStatusBar(ClassLoader cl) throws ClassNotFoundException {
        Class<?> window = Class.forName(
                SYSUI + ".statusbar.window.StatusBarWindowController", false, cl);
        XposedBridge.hookAllMethods(window, "getBarLayoutParamsForRotation", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                Object lp = param.getResult();
                if (lp instanceof WindowManager.LayoutParams) {
                    ((WindowManager.LayoutParams) lp).height = 0;
                }
            }
        });
        // Later updates copy the height from this field.
        XposedBridge.hookAllMethods(window, "apply", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    Field height = param.thisObject.getClass().getDeclaredField("mBarHeight");
                    height.setAccessible(true);
                    height.setInt(param.thisObject, 0);
                } catch (ReflectiveOperationException e) {
                    XposedBridge.log(e);
                }
            }
        });
    }

    /** Only the drawing of the bar at the bottom is skipped; the gestures work as before. */
    private void hideGestureHandle(ClassLoader cl) throws ClassNotFoundException {
        Class<?> handle = Class.forName(
                SYSUI + ".navigationbar.gestural.NavigationHandle", false, cl);
        XposedBridge.hookAllMethods(handle, "onDraw", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                param.setResult(null);
            }
        });
    }

    /** The dark band behind the gesture bar when a full-screen app is swiped. */
    private void hideBarShading(ClassLoader cl) throws ClassNotFoundException {
        Class<?> background = Class.forName(
                SYSUI + ".statusbar.phone.BarTransitions$BarBackgroundDrawable", false, cl);
        XposedBridge.hookAllMethods(background, "draw", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                param.setResult(null);
            }
        });
    }

    /**
     * Tells Mist whether the app in front wants a status bar, so Mist can show its pill there.
     * Android's own bar stays hidden.
     */
    private void watchStatusBar(ClassLoader cl) throws ClassNotFoundException {
        Class<?> queue = Class.forName(SYSUI + ".statusbar.CommandQueue", false, cl);
        XposedBridge.hookAllMethods(queue, "onSystemBarAttributesChanged", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    Context context = (Context) Class.forName("android.app.ActivityThread")
                            .getMethod("currentApplication").invoke(null);
                    Boolean wanted = null;
                    String app = "";
                    for (Object arg : param.args) {
                        if (arg instanceof String) app = (String) arg;
                        if (arg != null && arg.getClass().getSimpleName().equals("InsetsVisibilities")) {
                            // 0 is InsetsState.ITYPE_STATUS_BAR.
                            wanted = (Boolean) arg.getClass().getMethod("getVisibility", int.class)
                                    .invoke(arg, 0);
                        }
                    }
                    if (wanted == null) return;
                    boolean show = wanted && !app.equals(SYSUI) && !app.equals("com.mist.launcher");
                    context.sendBroadcast(new Intent(StatusPill.ACTION).setPackage("com.mist.launcher")
                            .putExtra("show", show).addFlags(Intent.FLAG_RECEIVER_FOREGROUND));
                } catch (Throwable t) {
                    XposedBridge.log(t);
                }
            }
        });
    }

    /**
     * The lock screen's own slim status row, a separate view from the one {@link #hideStatusBar}
     * reaches: hidden the same way, with Mist's pill shown in its place whenever Android would have
     * shown this one, so the lock screen matches everywhere else instead of drawing its own.
     */
    private void hideKeyguardStatusBar(ClassLoader cl) throws ClassNotFoundException {
        Class<?> view = Class.forName(SYSUI + ".statusbar.phone.KeyguardStatusBarView", false, cl);
        XposedBridge.hookAllMethods(view, "onDraw", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                param.setResult(null);
            }
        });
        // The view's own visibility toggles with animations the keyguard runs while already showing;
        // whether it is attached to a window at all is what actually tracks the lock screen being up.
        XposedBridge.hookAllMethods(view, "onAttachedToWindow", keyguardShown(true));
        XposedBridge.hookAllMethods(view, "onDetachedFromWindow", keyguardShown(false));
    }

    private static XC_MethodHook keyguardShown(boolean show) {
        return new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    View v = (View) param.thisObject;
                    v.getContext().sendBroadcast(new Intent(StatusPill.ACTION).setPackage("com.mist.launcher")
                            .putExtra("show", show).addFlags(Intent.FLAG_RECEIVER_FOREGROUND));
                } catch (Throwable t) {
                    XposedBridge.log(t);
                }
            }
        };
    }

    /** Shows the panel's volume pop-up whenever SystemUI is asked to show its own. */
    private void replaceVolumeDialog(ClassLoader cl) throws ClassNotFoundException {
        Class<?> callbacks = Class.forName(SYSUI + ".volume.VolumeDialogImpl$7", false, cl);
        XposedBridge.hookAllMethods(callbacks, "onShowRequested", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                // Until the overlay exists, the stock dialog still appears.
                if (volume == null) return;
                volume.show();
                param.setResult(null);
            }
        });
    }

    /** The tile host owns the live tiles, so the panel is created alongside it. */
    private void hookTileHost(ClassLoader cl) throws ClassNotFoundException {
        Class<?> host = Class.forName(SYSUI + ".qs.QSTileHost", false, cl);
        XposedBridge.hookAllConstructors(host, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                final Object tileHost = param.thisObject;
                final Context context = (Context) param.args[0];
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    try {
                        if (panel != null) return;
                        SidePanel created = new SidePanel(context, tileHost);
                        created.attach();
                        panel = created;
                        LedSync.start(context);
                        new AutoLayout(context, tileHost).start();
                        SystemSounds.start(context);
                        volume = new VolumeOverlay(context);
                        banner = new Banner(context, 2024);
                        AppSwitcher apps = new AppSwitcher(context);
                        apps.attach();
                        switcher = apps;
                        gestures = new Gestures(context, created);
                        XposedBridge.log("SideQS: panel attached");
                    } catch (Throwable t) {
                        XposedBridge.log(t);
                    }
                }, 3000);
            }
        });
    }

    private void hookNotificationListener(ClassLoader cl) throws ClassNotFoundException {
        Class<?> listener = Class.forName(SYSUI + ".statusbar.NotificationListener", false, cl);
        XposedBridge.hookAllConstructors(listener, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                Notifications.listener = (NotificationListenerService) param.thisObject;
            }
        });
    }

    /**
     * SystemUI also drops pop-up (heads-up) notifications when the shade is disabled. While it
     * is deciding that, tell it the shade is available; its other reasons still apply.
     */
    private void keepHeadsUp(ClassLoader cl) throws ClassNotFoundException {
        Class<?> suppressor = Class.forName(
                SYSUI + ".statusbar.phone.StatusBarNotificationPresenter$4", false, cl);
        Class<?> queue = Class.forName(SYSUI + ".statusbar.CommandQueue", false, cl);
        final ThreadLocal<Boolean> deciding = new ThreadLocal<>();
        XposedBridge.hookAllMethods(queue, "panelsEnabled", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (Boolean.TRUE.equals(deciding.get())) param.setResult(true);
            }
        });
        XposedBridge.hookAllMethods(suppressor, "suppressAwakeHeadsUp", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                deciding.set(true);
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                deciding.set(false);
            }
        });
    }

    /**
     * Swipes up from the two bottom corners are Mist's (back). The launcher is not
     * shown their upward movement, so it cannot claim them first; sideways ones still reach it.
     */
    private void leaveCorners(ClassLoader cl) throws ClassNotFoundException {
        Class<?> receiver = Class.forName(
                "com.android.quickstep.TouchInteractionService$$ExternalSyntheticLambda9", false, cl);
        XposedBridge.hookAllMethods(receiver, "onInputEvent", new XC_MethodHook() {
            private boolean corner;
            private float downX, downY;

            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (launcher == null || !(param.args[0] instanceof MotionEvent)) return;
                MotionEvent ev = (MotionEvent) param.args[0];
                if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    Rect screen = launcher.getSystemService(WindowManager.class)
                            .getMaximumWindowMetrics().getBounds();
                    downX = ev.getRawX();
                    downY = ev.getRawY();
                    corner = Gestures.isCorner(downX, downY, screen.width(), screen.height(),
                            launcher.getResources().getDisplayMetrics().density);
                } else if (corner && ev.getActionMasked() == MotionEvent.ACTION_MOVE
                        && downY - ev.getRawY() >= Math.abs(ev.getRawX() - downX)) {
                    param.setResult(null);
                }
            }
        });
    }

    /**
     * Opens Mist's switcher when a swipe is judged to mean "recent apps". The launcher is told to
     * put the app back instead, so its animation finishes: a grid drawn over a running one could
     * strand it when the animated app was closed.
     */
    private void replaceOverview(ClassLoader cl) throws ClassNotFoundException {
        Class<?> handler = Class.forName("com.android.quickstep.AbsSwipeUpHandler", false, cl);
        Class<?> targets = Class.forName(
                "com.android.quickstep.GestureState$GestureEndTarget", false, cl);
        XposedBridge.hookAllMethods(handler, "calculateEndTarget", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (launcher == null || !"RECENTS".equals(String.valueOf(param.getResult()))) return;
                for (Object target : targets.getEnumConstants()) {
                    if ("LAST_TASK".equals(String.valueOf(target))) param.setResult(target);
                }
                launcher.sendBroadcast(new Intent(Shortcut.ACTION_OVERVIEW).setPackage(SYSUI)
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND));
                XposedBridge.log("SideQS: swipe to recents");
            }
        });
        // Lifecycle callbacks rather than a hook on onResume, which this prebuilt app may have inlined.
        XposedBridge.hookAllMethods(Application.class, "attach", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                XposedBridge.log("SideQS: watching recents");
                launcher = (Application) param.thisObject;
                launcher.registerActivityLifecycleCallbacks(new Overview());
            }
        });
    }

    private static final class Overview implements Application.ActivityLifecycleCallbacks {
        @Override
        public void onActivityResumed(Activity activity) {
            if (!"com.android.quickstep.RecentsActivity".equals(activity.getClass().getName())) return;
            // Mist never uses this screen; if closing an app uncovers it, move on to home.
            activity.startActivity(new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            XposedBridge.log("SideQS: left Android's recents");
        }

        @Override
        public void onActivityCreated(Activity activity, Bundle state) {
        }

        @Override
        public void onActivityStarted(Activity activity) {
        }

        @Override
        public void onActivityPaused(Activity activity) {
        }

        @Override
        public void onActivityStopped(Activity activity) {
        }

        @Override
        public void onActivitySaveInstanceState(Activity activity, Bundle state) {
        }

        @Override
        public void onActivityDestroyed(Activity activity) {
        }
    }

    /** Whatever SystemUI would pop up, the launcher's banner shows instead. */
    private void replaceHeadsUp(ClassLoader cl) throws ClassNotFoundException {
        Class<?> provider = Class.forName(SYSUI
                + ".statusbar.notification.interruption.NotificationInterruptStateProviderImpl", false, cl);
        XposedBridge.hookAllMethods(provider, "shouldHeadsUp", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    if (!Boolean.TRUE.equals(param.getResult())) return;
                    // As the system app, Mist draws its own banner; Android's pop-up is only silenced.
                    if (!mistIsSystem()) {
                        if (banner == null) return;
                        banner.post((StatusBarNotification) get(param.args[0], "mSbn"));
                    }
                    param.setResult(false);
                } catch (Throwable t) {
                    XposedBridge.log(t);
                }
            }
        });
    }

    /** The recent-apps button opens the launcher's grid. The swipe gesture belongs to another app. */
    private void replaceRecents(ClassLoader cl) throws ClassNotFoundException {
        Class<?> recents = Class.forName(SYSUI + ".recents.Recents", false, cl);
        XC_MethodHook open = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (switcher == null) return;
                switcher.toggle();
                param.setResult(null);
            }
        };
        XposedBridge.hookAllMethods(recents, "toggleRecentApps", open);
        XposedBridge.hookAllMethods(recents, "showRecentApps", open);
    }

    /** Takes the whole of SystemUI's back swipe and feeds its touches to Mist's gestures. */
    private void hookBackGesture(ClassLoader cl) throws ClassNotFoundException {
        Class<?> receiver = Class.forName(BACK + "$$ExternalSyntheticLambda1", false, cl);
        XposedBridge.hookAllMethods(receiver, "onInputEvent", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                // Until Mist's gestures exist, the stock back swipe stays.
                if (gestures == null || !(param.args[0] instanceof MotionEvent)) return;
                try {
                    for (Field f : param.thisObject.getClass().getDeclaredFields()) {
                        f.setAccessible(true);
                        Object handler = f.get(param.thisObject);
                        if (handler == null || !BACK.equals(handler.getClass().getName())) continue;
                        gestures.onTouch(handler, (MotionEvent) param.args[0]);
                        param.setResult(null);
                    }
                } catch (Throwable t) {
                    XposedBridge.log(t);
                }
            }
        });
    }

    /** Whether the system module has made Mist the system's recents app. */
    static boolean mistIsSystem() {
        return new java.io.File("/system/system_ext/priv-app/Mist/Mist.apk").exists();
    }

    private static Object get(Object o, String name) throws Exception {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }
}
