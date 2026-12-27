package com.mist.launcher.sidepanel;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.LinkedHashMap;
import java.util.Map;


/** The pop-up for a new notification, shown in place of SystemUI's heads-up. Touch only: a game keeps the pad. */
final class Banner {
    // Inside SystemUI the hidden navigation-bar panel type (2024) is allowed; Mist itself uses
    // the ordinary overlay type, which needs the "draw over other apps" permission.
    private final int windowType;
    private static final int SHOWN_MS = 4500;

    private final Context context;
    private final WindowManager wm;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** What was last shown for each notification, so that re-checks stay quiet. */
    private final Map<String, String> seen = new LinkedHashMap<String, String>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > 60;
        }
    };
    private View card;
    private final Runnable hide = this::hide;

    Banner(Context context, int windowType) {
        this.context = context;
        this.windowType = windowType;
        this.wm = context.getSystemService(WindowManager.class);
    }

    private int dp(int v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }

    void post(StatusBarNotification n) {
        main.post(() -> {
            try {
                show(n);
            } catch (Throwable t) {
                Logs.e(t);
            }
        });
    }

    private void show(StatusBarNotification n) {
        Notification note = n.getNotification();
        CharSequence title = note.extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence body = note.extras.getCharSequence(Notification.EXTRA_TEXT);
        if (TextUtils.isEmpty(title) && TextUtils.isEmpty(body)) return;
        String content = title + "\n" + body;
        String before = seen.put(n.getKey(), content);
        if (content.equals(before)) return;
        if (before != null && (note.flags & Notification.FLAG_ONLY_ALERT_ONCE) != 0) return;

        ThemeProvider.apply(context);
        remove();
        LinearLayout view = new LinearLayout(context);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setPadding(dp(14), dp(10), dp(16), dp(10));
        GradientDrawable back = new GradientDrawable();
        back.setColor(Style.CARD);
        back.setCornerRadius(dp(Style.PILL));
        back.setStroke(dp(1), Style.STROKE);
        view.setBackground(back);

        ImageView icon = new ImageView(context);
        Notifications.icon(context, n, icon);
        view.addView(icon, new LinearLayout.LayoutParams(dp(34), dp(34)));

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, 0, 0);
        TextView app = line(11, Style.DIM, 1);
        app.setText(appName(n.getPackageName()));
        texts.addView(app);
        if (!TextUtils.isEmpty(title)) {
            TextView head = line(14, Style.TEXT, 1);
            head.setTypeface(Typeface.DEFAULT_BOLD);
            head.setText(title);
            texts.addView(head);
        }
        if (!TextUtils.isEmpty(body)) {
            TextView text = line(12, Style.TEXT_SOFT, 2);
            text.setText(body);
            texts.addView(text);
        }
        view.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        view.setOnTouchListener(new View.OnTouchListener() {
            private float downY;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    downY = ev.getRawY();
                } else if (ev.getActionMasked() == MotionEvent.ACTION_UP) {
                    // A flick upwards puts it away; a tap opens it.
                    if (downY - ev.getRawY() < dp(16)) open(note.contentIntent);
                    hide();
                }
                return true;
            }
        });

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                dp(420), ViewGroup.LayoutParams.WRAP_CONTENT, windowType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(8);
        lp.setFitInsetsTypes(0);
        lp.setTitle("MistBanner");
        Overlays.asSystem(lp);
        wm.addView(view, lp);
        card = view;
        view.setAlpha(0);
        view.setTranslationY(-dp(24));
        view.animate().alpha(1).translationY(0).setDuration(220)
                .setInterpolator(new DecelerateInterpolator()).start();
        main.removeCallbacks(hide);
        main.postDelayed(hide, SHOWN_MS);
    }

    private void open(PendingIntent intent) {
        if (intent == null) return;
        try {
            intent.send();
        } catch (PendingIntent.CanceledException e) {
            Logs.e(e);
        }
    }

    private void hide() {
        final View closing = card;
        if (closing == null) return;
        card = null;
        main.removeCallbacks(hide);
        closing.animate().alpha(0).translationY(-dp(24)).setDuration(170)
                .withEndAction(() -> detach(closing)).start();
    }

    private void remove() {
        if (card != null) detach(card);
        card = null;
    }

    private void detach(View v) {
        try {
            wm.removeView(v);
        } catch (RuntimeException e) {
            Logs.e(e);
        }
    }

    private CharSequence appName(String pkg) {
        try {
            PackageManager pm = context.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    private TextView line(int sp, int color, int lines) {
        TextView t = new TextView(context);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setMaxLines(lines);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }
}
