package com.mist.launcher.sidepanel;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;

/** The window that shows Mist's side menu over any app, from the left edge. */
final class MistMenu {
    // WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL (hidden; SystemUI may use it).
    private static final int WINDOW_TYPE = 2024;

    private final Context context;
    private final WindowManager wm;
    private FrameLayout root;
    private MenuView sheet;
    private Drawer drawer;

    MistMenu(Context context) {
        this.context = context;
        this.wm = context.getSystemService(WindowManager.class);
    }

    private int dp(int v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }

    void show() {
        if (root != null) return;
        add();
        drawer.open();
    }

    /** The menu follows a finger that has come this far in from the left edge. */
    void drag(float distance) {
        if (root == null) add();
        drawer.drag(distance);
    }

    /** The finger has lifted: the menu either finishes coming in or goes back. */
    void release(boolean open) {
        if (root == null) return;
        if (open) drawer.open();
        else close();
    }

    private void add() {
        ThemeProvider.apply(context);
        sheet = new MenuView(context, null, false, this::open, this::close);
        // Only the strip the sheet actually sits in is swiped away by its own edge; the rest of the
        // window, behind it, just closes on any touch, so a drag started there is not half-mistaken
        // for an unfinished swipe of the sheet and snapped back open.
        SwipeAway panel = new SwipeAway(context, swipeAway(),
                ViewConfiguration.get(context).getScaledTouchSlop(), false);
        panel.setDefaultFocusHighlightEnabled(false);
        panel.addView(sheet, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        root = new FrameLayout(context) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent ev) {
                if (sheet.handleKey(ev)) return true;
                return super.dispatchKeyEvent(ev);
            }
        };
        root.setDefaultFocusHighlightEnabled(false);
        root.setOnClickListener(v -> close());
        root.addView(panel, new FrameLayout.LayoutParams(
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
        lp.width = wm.getMaximumWindowMetrics().getBounds().width();
        lp.flags |= WindowManager.LayoutParams.FLAG_DIM_BEHIND;
        int width = dp(MenuView.WIDTH_DP);
        drawer = new Drawer(wm, dp(PanelMotion.TRAVEL_DP),
                PanelMotion.OPEN_MS, PanelMotion.CLOSE_MS);
        drawer.add(root, lp, (shown, at) -> {
            at.x = -Math.round(width * (1 - PanelMotion.ease(shown)));
            at.dimAmount = PanelMotion.dim(shown);
        });
        Cues.play(Cues.Cue.OPEN);
    }

    /** Swiping the open menu to the left takes it back out the way it came. */
    private SwipeAway.Listener swipeAway() {
        return new SwipeAway.Listener() {
            private float pulled;

            @Override
            public void start() {
                pulled = drawer.pulled();
            }

            @Override
            public void move(float distance) {
                if (root != null) drawer.drag(pulled - distance);
            }

            @Override
            public void end(boolean away) {
                release(!away);
            }
        };
    }

    private void close() {
        if (root == null) return;
        root = null;
        Cues.play(Cues.Cue.BACK);
        drawer.close(true);
    }

    private void open(String section) {
        close();
        context.startActivity(new Intent()
                .setComponent(new ComponentName("com.mist.launcher", "com.mist.launcher.MainActivity"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                .putExtra("mist.section", section));
    }
}
