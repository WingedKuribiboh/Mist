package com.mist.launcher.sidepanel;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import de.robv.android.xposed.XposedBridge;

/** The window that shows Mist's side menu over any app, from the left edge. */
final class MistMenu {
    // WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL (hidden; SystemUI may use it).
    private static final int WINDOW_TYPE = 2024;

    private final Context context;
    private final WindowManager wm;
    private FrameLayout root;
    private MenuView sheet;

    MistMenu(Context context) {
        this.context = context;
        this.wm = context.getSystemService(WindowManager.class);
    }

    private int dp(int v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }

    void show() {
        if (root != null) return;
        ThemeProvider.apply(context);
        root = new FrameLayout(context) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent ev) {
                if (sheet.handleKey(ev)) return true;
                return super.dispatchKeyEvent(ev);
            }
        };
        root.setBackgroundColor(0x66000000);
        root.setDefaultFocusHighlightEnabled(false);
        root.setOnClickListener(v -> close());
        sheet = new MenuView(context, null, false, this::open, this::close);
        root.addView(sheet, new FrameLayout.LayoutParams(
                dp(MenuView.WIDTH_DP), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.LEFT));

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                WINDOW_TYPE, WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setTitle("MistMenu");
        wm.addView(root, lp);
        Cues.play(Cues.Cue.OPEN);
        sheet.setTranslationX(-dp(MenuView.WIDTH_DP));
        sheet.animate().translationX(0).setDuration(240)
                .setInterpolator(new DecelerateInterpolator(2f)).start();
    }

    private void close() {
        if (root == null) return;
        final View closing = root;
        root = null;
        Cues.play(Cues.Cue.BACK);
        sheet.animate().translationX(-dp(MenuView.WIDTH_DP)).setDuration(190).withEndAction(() -> {
            try {
                wm.removeView(closing);
            } catch (RuntimeException e) {
                XposedBridge.log(e);
            }
        }).start();
    }

    private void open(String section) {
        close();
        context.startActivity(new Intent()
                .setComponent(new ComponentName("com.mist.launcher", "com.mist.launcher.MainActivity"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                .putExtra("mist.section", section));
    }
}
