package com.mist.launcher.sidepanel;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import de.robv.android.xposed.XposedBridge;

/** The notification list shown beside the menu, fed by SystemUI's own notification listener. */
final class Notifications {
    private static final int FADE_DP = 56;

    /** Set by the hook when SystemUI creates its listener. */
    static volatile NotificationListenerService listener;

    private final Context context;
    private final Runnable closePanel;
    private final List<StatusBarNotification> shown = new ArrayList<>();
    private final List<View> cards = new ArrayList<>();

    private ScrollView scroller;
    private LinearLayout list;
    private String signature;
    private int selected;
    private boolean active;
    private boolean dragging;

    Notifications(Context context, Runnable closePanel) {
        this.context = context;
        this.closePanel = closePanel;
    }

    private int dp(int v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }

    /** A fresh view for each opening of the panel. Only as tall as its cards need. */
    View create() {
        scroller = new ScrollView(context);
        scroller.setVerticalScrollBarEnabled(false);
        // Cards fade away at the edges, as the Store's and Library's capsules do.
        scroller.setVerticalFadingEdgeEnabled(true);
        scroller.setFadingEdgeLength(dp(FADE_DP));
        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        // Room around the cards for the focus glow, and clear of the screen's top and bottom.
        list.setPadding(dp(8), dp(24), dp(8), dp(24));
        list.setClipChildren(false);
        list.setClipToPadding(false);
        scroller.addView(list);
        signature = null;
        selected = 0;
        active = false;
        dragging = false;
        refresh();
        return scroller;
    }

    int selected() {
        return selected;
    }

    boolean isEmpty() {
        return shown.isEmpty();
    }

    /** Whether the controller is currently in this column. */
    void setActive(boolean active) {
        this.active = active;
        highlight();
    }

    void move(int step) {
        selected = Math.max(0, Math.min(shown.size() - 1, selected + step));
        highlight();
    }

    void openSelected() {
        if (selected < shown.size()) open(shown.get(selected));
    }

    void dismissSelected() {
        if (selected < shown.size()) dismiss(shown.get(selected));
    }

    void dismissAll() {
        for (StatusBarNotification n : new ArrayList<>(shown)) dismiss(n);
    }

    /** Rebuilds the cards only when something visible has changed. */
    void refresh() {
        // Rebuilding would pull the card out from under the finger.
        if (list == null || dragging) return;
        List<StatusBarNotification> current = load();
        StringBuilder next = new StringBuilder();
        for (StatusBarNotification n : current) {
            Lines b = new Lines(n.getNotification());
            next.append(n.getKey()).append(b.title).append(b.text).append('\n');
        }
        if (next.toString().equals(signature)) return;
        signature = next.toString();

        String keep = selected < shown.size() ? shown.get(selected).getKey() : null;
        shown.clear();
        shown.addAll(current);
        for (int i = 0; i < shown.size(); i++) {
            if (shown.get(i).getKey().equals(keep)) selected = i;
        }
        selected = Math.max(0, Math.min(selected, shown.size() - 1));

        list.removeAllViews();
        cards.clear();
        if (shown.isEmpty()) {
            TextView none = text(13, Style.DIM);
            none.setText("No notifications");
            none.setGravity(Gravity.CENTER);
            list.addView(none);
            return;
        }
        for (StatusBarNotification n : shown) {
            View card = card(n);
            cards.add(card);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            list.addView(card, lp);
        }
        highlight();
    }

    /**
     * The sending app's own icon, in colour. Android's own notices all share one dull icon, so
     * those keep their symbol, in the notification's colour on a circle of it.
     */
    static void icon(Context context, StatusBarNotification n, ImageView view) {
        String pkg = n.getPackageName();
        if (!pkg.equals("android") && !pkg.equals("com.android.systemui")) {
            try {
                view.setImageDrawable(context.getPackageManager().getApplicationIcon(pkg));
                return;
            } catch (PackageManager.NameNotFoundException e) {
                XposedBridge.log(e);
            }
        }
        Icon small = n.getNotification().getSmallIcon();
        Drawable symbol = small == null ? null : small.loadDrawable(context);
        if (symbol == null) return;
        int color = n.getNotification().color != 0
                ? n.getNotification().color | 0xFF000000 : Style.ACCENT_DEEP;
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(color);
        view.setBackground(circle);
        symbol = symbol.mutate();
        symbol.setTint(0xFFFFFFFF);
        view.setImageDrawable(symbol);
        int inset = Math.round(5 * context.getResources().getDisplayMetrics().density);
        view.setPadding(inset, inset, inset, inset);
    }

    /** Newest first. A group's summary is left out when its members are listed. */
    private List<StatusBarNotification> load() {
        List<StatusBarNotification> result = new ArrayList<>();
        NotificationListenerService source = listener;
        if (source == null) return result;
        try {
            StatusBarNotification[] all = source.getActiveNotifications();
            if (all == null) return result;
            Set<String> groupsWithMembers = new HashSet<>();
            for (StatusBarNotification n : all) {
                if (!isSummary(n)) groupsWithMembers.add(n.getGroupKey());
            }
            for (StatusBarNotification n : all) {
                if (isSummary(n) && groupsWithMembers.contains(n.getGroupKey())) continue;
                result.add(n);
            }
            result.sort((a, b) -> Long.compare(b.getPostTime(), a.getPostTime()));
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
        return result;
    }

    private static boolean isSummary(StatusBarNotification n) {
        return (n.getNotification().flags & Notification.FLAG_GROUP_SUMMARY) != 0;
    }

    private View card(StatusBarNotification n) {
        Lines b = new Lines(n.getNotification());
        LinearLayout card = new LinearLayout(context);
        card.setPadding(dp(12), dp(10), dp(4), dp(10));

        ImageView icon = new ImageView(context);
        icon(context, n, icon);
        card.addView(icon, new LinearLayout.LayoutParams(dp(26), dp(26)));

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(10), 0, dp(4), 0);
        TextView app = text(11, Style.DIM);
        app.setText(appName(n.getPackageName()));
        texts.addView(app);
        if (!TextUtils.isEmpty(b.title)) {
            TextView title = text(14, Style.TEXT);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setSingleLine(true);
            title.setText(b.title);
            texts.addView(title);
        }
        if (!TextUtils.isEmpty(b.text)) {
            TextView body = text(12, Style.TEXT_SOFT);
            body.setMaxLines(3);
            body.setText(b.text);
            texts.addView(body);
        }
        card.addView(texts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        if (n.isClearable()) {
            TextView x = text(18, Style.DIM);
            x.setText("\u00D7");
            x.setGravity(Gravity.CENTER);
            x.setOnClickListener(v -> guard(() -> dismiss(n)));
            card.addView(x, new LinearLayout.LayoutParams(dp(32), dp(32)));
        }
        card.setOnClickListener(v -> guard(() -> open(n)));
        // Ongoing cards need this too, so that a swipe on one is not taken for a tap.
        card.setOnTouchListener(swipeToDismiss(n));
        card.setFocusable(false);
        card.setDefaultFocusHighlightEnabled(false);
        return card;
    }

    /** Drag a card far enough to either side to dismiss it. Ongoing ones do not move. */
    private View.OnTouchListener swipeToDismiss(StatusBarNotification n) {
        final int slop = ViewConfiguration.get(context).getScaledTouchSlop();
        return new View.OnTouchListener() {
            private float downX, downY;
            private boolean swiping;
            private boolean moved;

            @Override
            public boolean onTouch(View card, MotionEvent ev) {
                // Raw coordinates, because the card itself moves under the finger.
                float dx = ev.getRawX() - downX;
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = ev.getRawX();
                        downY = ev.getRawY();
                        swiping = false;
                        moved = false;
                        break;
                    case MotionEvent.ACTION_MOVE:
                        float dy = ev.getRawY() - downY;
                        if (Math.abs(dx) > slop || Math.abs(dy) > slop) moved = true;
                        if (!swiping && n.isClearable()
                                && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy)) {
                            swiping = true;
                            dragging = true;
                            card.getParent().requestDisallowInterceptTouchEvent(true);
                        }
                        if (swiping) {
                            card.setTranslationX(dx);
                            card.setAlpha(Math.max(0.2f, 1 - Math.abs(dx) / card.getWidth()));
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                        if (!swiping) {
                            if (!moved) card.performClick();
                        } else if (Math.abs(dx) > card.getWidth() * 0.35f) {
                            card.animate().translationX(Math.signum(dx) * card.getWidth())
                                    .alpha(0).setDuration(150).withEndAction(() -> guard(() -> {
                                        dragging = false;
                                        dismiss(n);
                                    })).start();
                        } else {
                            settle(card);
                        }
                        break;
                    case MotionEvent.ACTION_CANCEL:
                        if (swiping) settle(card);
                        break;
                    default:
                        break;
                }
                return true;
            }
        };
    }

    private void settle(View card) {
        dragging = false;
        card.animate().translationX(0).alpha(1).setDuration(150).start();
    }

    private void highlight() {
        for (int i = 0; i < cards.size(); i++) {
            View card = cards.get(i);
            boolean current = active && i == selected;
            GradientDrawable plain = new GradientDrawable();
            plain.setColor(Style.CARD);
            plain.setCornerRadius(dp(Style.RADIUS));
            card.setBackground(current
                    ? Style.focused(context, Style.CARD, Style.RADIUS) : plain);
            if (current) {
                // With room to spare, so the selected card is never in the fade.
                card.post(() -> card.requestRectangleOnScreen(new Rect(
                        0, -dp(FADE_DP), card.getWidth(), card.getHeight() + dp(FADE_DP))));
            }
        }
    }

    private void open(StatusBarNotification n) {
        PendingIntent intent = n.getNotification().contentIntent;
        if (intent == null) return;
        closePanel.run();
        try {
            intent.send();
        } catch (PendingIntent.CanceledException e) {
            XposedBridge.log(e);
            return;
        }
        if ((n.getNotification().flags & Notification.FLAG_AUTO_CANCEL) != 0) dismiss(n);
    }

    private void dismiss(StatusBarNotification n) {
        NotificationListenerService source = listener;
        if (source != null && n.isClearable()) source.cancelNotification(n.getKey());
    }

    private CharSequence appName(String pkg) {
        try {
            PackageManager pm = context.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    private TextView text(int sp, int color) {
        TextView t = new TextView(context);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private static void guard(Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    /** The two lines of a notification that get shown. */
    private static final class Lines {
        final CharSequence title;
        final CharSequence text;

        Lines(Notification n) {
            title = n.extras.getCharSequence(Notification.EXTRA_TITLE);
            text = n.extras.getCharSequence(Notification.EXTRA_TEXT);
        }
    }
}
