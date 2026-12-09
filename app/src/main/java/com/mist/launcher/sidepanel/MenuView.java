package com.mist.launcher.sidepanel;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.mist.launcher.R;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Mist's side menu. The one menu: the launcher shows it on its own screens, and SystemUI and the
 * accessibility service show it over other apps, so it uses nothing that exists in only one of them.
 */
public final class MenuView extends LinearLayout {
    public static final int WIDTH_DP = 304;

    /** Label, then the name of the launcher's section. */
    private static final String[][] ENTRIES = {
            {"Home", "HOME"}, {"Library", "LIBRARY"}, {"Discord", "DISCORD"},
            {"Store", "STORE"}, {"Settings", "SETTINGS"},
    };
    private static final int[] ICONS = {
            R.drawable.ic_menu_home, R.drawable.ic_menu_library, R.drawable.ic_menu_discord,
            R.drawable.ic_menu_store, R.drawable.ic_menu_settings,
    };

    private final Consumer<String> choose;
    private final Runnable close;
    private final String current;
    private final int confirm;
    private final int cancel;
    private final List<View> rows = new ArrayList<>();
    private final List<ImageView> icons = new ArrayList<>();
    private int selected;
    private int pressed;
    private float downX, downY;

    /**
     * @param current the section on screen, or null when the menu is over another app
     * @param swapAB  whether B confirms and A cancels
     */
    public MenuView(Context context, String current, boolean swapAB, Consumer<String> choose,
            Runnable close) {
        super(context);
        this.current = current;
        this.choose = choose;
        this.close = close;
        this.confirm = swapAB ? KeyEvent.KEYCODE_BUTTON_B : KeyEvent.KEYCODE_BUTTON_A;
        this.cancel = swapAB ? KeyEvent.KEYCODE_BUTTON_A : KeyEvent.KEYCODE_BUTTON_B;

        setOrientation(VERTICAL);
        setBackground(Style.backdrop());
        setClickable(true);

        LinearLayout column = new LinearLayout(context);
        column.setOrientation(VERTICAL);
        column.setGravity(Gravity.CENTER_VERTICAL);
        column.setPadding(dp(12), dp(4), dp(12), dp(4));
        // Room for the selected row's glow.
        column.setClipChildren(false);
        column.setClipToPadding(false);
        for (int i = 0; i < ENTRIES.length; i++) {
            final int index = i;
            if (ENTRIES[i][1].equals(current)) selected = i;
            LinearLayout row = new LinearLayout(context);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), 0, dp(16), 0);
            row.setOnClickListener(v -> choose.accept(ENTRIES[index][1]));
            ImageView icon = new ImageView(context);
            icon.setImageDrawable(icon(ICONS[i]));
            row.addView(icon, new LayoutParams(dp(20), dp(20)));
            TextView label = new TextView(context);
            label.setText(ENTRIES[i][0]);
            label.setTextSize(15);
            label.setTextColor(Style.TEXT);
            label.setPadding(dp(12), 0, 0, 0);
            row.addView(label);
            LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
            if (i > 0) lp.topMargin = dp(8);
            column.addView(row, lp);
            rows.add(row);
            icons.add(icon);
        }
        ScrollView scroller = new ScrollView(context);
        scroller.setVerticalScrollBarEnabled(false);
        scroller.setFillViewport(true);
        scroller.setClipChildren(false);
        scroller.addView(column);
        addView(scroller, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        TextView hints = new TextView(context);
        hints.setText(swapAB ? "B Select    A Close" : "A Select    B Close");
        hints.setTextSize(11);
        hints.setTextColor(Style.DIM);
        hints.setBackgroundColor(0x59000000);
        hints.setPadding(dp(Style.MARGIN), dp(6), dp(Style.MARGIN), dp(6));
        addView(hints, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        highlight();
        // Selection is drawn here, so Android's focus (and its white haze) stays off.
        disableFocus(this);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** A finger that travels is swiping, not tapping; a swipe to the left puts the menu away. */
    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downX = ev.getRawX();
            downY = ev.getRawY();
            return false;
        }
        int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        // Vertical drags are left to the list, which cancels the tap itself.
        return ev.getActionMasked() == MotionEvent.ACTION_MOVE
                && Math.abs(ev.getRawX() - downX) > slop
                && Math.abs(ev.getRawX() - downX) > Math.abs(ev.getRawY() - downY);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_UP && downX - ev.getRawX() > dp(48)) {
            close.run();
        }
        return true;
    }

    /** The host passes its key events here; true means the menu used it. */
    public boolean handleKey(KeyEvent ev) {
        int key = ev.getKeyCode();
        boolean vertical = key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN;
        boolean sideways = key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT;
        boolean press = KeyEvent.isGamepadButton(key) || key == KeyEvent.KEYCODE_BACK
                || key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER;
        if (!vertical && !sideways && !press) return false;
        if (ev.getAction() == KeyEvent.ACTION_DOWN) {
            if (vertical) {
                int next = selected + (key == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
                if (next >= 0 && next < rows.size()) {
                    selected = next;
                    highlight();
                    Cues.play(Cues.Cue.MOVE);
                }
            } else if (ev.getRepeatCount() == 0) {
                pressed = key;
            }
        } else if (pressed == key) {
            // Only a press that began here counts.
            pressed = 0;
            if (key == confirm || key == KeyEvent.KEYCODE_DPAD_CENTER
                    || key == KeyEvent.KEYCODE_ENTER) {
                choose.accept(ENTRIES[selected][1]);
            } else if (key == cancel || key == KeyEvent.KEYCODE_BACK) {
                close.run();
            }
        }
        return true;
    }

    /** The icon by way of the launcher's package, since this may be running inside SystemUI. */
    private Drawable icon(int id) {
        try {
            return getContext().getPackageManager()
                    .getResourcesForApplication("com.mist.launcher").getDrawable(id, null);
        } catch (PackageManager.NameNotFoundException e) {
            Log.w("Mist", e);
            return null;
        }
    }

    private void highlight() {
        for (int i = 0; i < rows.size(); i++) {
            boolean here = ENTRIES[i][1].equals(current);
            icons.get(i).setImageTintList(ColorStateList.valueOf(
                    here ? Style.ACCENT : i == selected ? Style.TEXT : Style.DIM));
            GradientDrawable plain = new GradientDrawable();
            plain.setColor(Style.CARD);
            plain.setCornerRadius(dp(Style.RADIUS));
            rows.get(i).setBackground(i == selected
                    ? Style.focused(getContext(), Style.CARD, Style.RADIUS) : plain);
        }
        View row = rows.get(selected);
        row.post(() -> row.requestRectangleOnScreen(
                new Rect(0, 0, row.getWidth(), row.getHeight())));
    }

    private static void disableFocus(View v) {
        v.setFocusable(false);
        v.setDefaultFocusHighlightEnabled(false);
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            group.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            for (int i = 0; i < group.getChildCount(); i++) disableFocus(group.getChildAt(i));
        }
    }
}
