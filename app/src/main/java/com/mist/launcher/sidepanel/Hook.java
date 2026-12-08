package com.mist.launcher.sidepanel;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.graphics.Point;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.view.MotionEvent;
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
            // Android's own recent-apps screen lives here, behind the swipe-up-and-hold gesture.
            try {
                replaceOverview(p.classLoader);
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
            // The panel still opens; the back gesture may also fire on the right edge.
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
                        SystemSounds.start(context);
                        volume = new VolumeOverlay(context);
                        banner = new Banner(context);
                        AppSwitcher apps = new AppSwitcher(context);
                        apps.attach();
                        switcher = apps;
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
     * Asks SystemUI for the grid when a swipe is judged to mean "recent apps", and blanks Android's
     * recents screen if it comes to the front.
     */
    private void replaceOverview(ClassLoader cl) throws ClassNotFoundException {
        // The screen is often only started, never resumed, during a swipe, so watch the decision too.
        XposedBridge.hookAllMethods(Class.forName("com.android.quickstep.GestureState", false, cl),
                "setEndTarget", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (launcher == null || !"RECENTS".equals(String.valueOf(param.args[0]))) return;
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
            activity.getWindow().getDecorView().setAlpha(0);
            activity.sendBroadcast(new Intent(Shortcut.ACTION_OVERVIEW).setPackage(SYSUI));
            XposedBridge.log("SideQS: recents replaced");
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
                    if (banner == null || !Boolean.TRUE.equals(param.getResult())) return;
                    banner.post((StatusBarNotification) get(param.args[0], "mSbn"));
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

    /**
     * Keeps the back gesture away from touches that start in the panel's zone.
     * On this firmware the handler's onMotionEvent is inlined into its input-event lambda.
     */
    private void hookBackGesture(ClassLoader cl) throws ClassNotFoundException {
        Class<?> receiver = Class.forName(BACK + "$$ExternalSyntheticLambda1", false, cl);
        XposedBridge.hookAllMethods(receiver, "onInputEvent", new XC_MethodHook() {
            private boolean swallowing;

            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    if (!(param.args[0] instanceof MotionEvent)) return;
                    MotionEvent ev = (MotionEvent) param.args[0];
                    int action = ev.getActionMasked();
                    if (action == MotionEvent.ACTION_DOWN) {
                        swallowing = inZone(param.thisObject, ev);
                    }
                    if (swallowing) param.setResult(null);
                } catch (Throwable t) {
                    swallowing = false;
                    XposedBridge.log(t);
                }
            }
        });
    }

    private static boolean inZone(Object lambda, MotionEvent ev) throws Exception {
        if (panel == null) return false;
        for (Field f : lambda.getClass().getDeclaredFields()) {
            f.setAccessible(true);
            Object handler = f.get(lambda);
            if (handler == null || !BACK.equals(handler.getClass().getName())) continue;
            Point size = (Point) get(handler, "mDisplaySize");
            int edge = (Integer) get(handler, "mEdgeWidthRight") + (Integer) get(handler, "mRightInset");
            return ev.getX() >= size.x - Math.max(edge, panel.handleWidth())
                    && panel.claims(ev.getY());
        }
        return false;
    }

    private static Object get(Object o, String name) throws Exception {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }
}
