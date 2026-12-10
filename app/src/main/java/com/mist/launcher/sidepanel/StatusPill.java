package com.mist.launcher.sidepanel;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PixelFormat;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/**
 * Mist's Wi-Fi, battery and clock pill over apps that are not full screen, in place of Android's
 * status bar. SystemUI says when the app in front wants one.
 */
@android.annotation.TargetApi(33)
final class StatusPill {
    static final String ACTION = "com.mist.launcher.sidepanel.STATUS_PILL";

    private final Context context;
    private final WindowManager wm;
    private View view;

    StatusPill(Context context) {
        this.context = context;
        this.wm = context.getSystemService(WindowManager.class);
    }

    void attach() {
        context.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                try {
                    if (i.getBooleanExtra("show", false)) show();
                    else hide();
                } catch (Throwable t) {
                    Logs.e(t);
                }
            }
            // Only SystemUI and the system hold this permission.
        }, new IntentFilter(ACTION), "android.permission.STATUS_BAR_SERVICE", null,
                Context.RECEIVER_EXPORTED);
    }

    private void show() {
        if (view != null) return;
        ThemeProvider.apply(context);
        view = StatusStrip.pill(context);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.RIGHT;
        float density = context.getResources().getDisplayMetrics().density;
        lp.x = Math.round(18 * density);
        lp.y = Math.round(8 * density);
        // Android only lets touches through an app's overlay when it is somewhat see-through.
        lp.alpha = 0.8f;
        lp.setFitInsetsTypes(0);
        lp.setTitle("MistStatusPill");
        Overlays.asSystem(lp);
        wm.addView(view, lp);
    }

    private void hide() {
        if (view == null) return;
        wm.removeView(view);
        view = null;
    }
}
