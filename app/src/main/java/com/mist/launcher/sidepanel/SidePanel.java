package com.mist.launcher.sidepanel;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ComponentCallbacks;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import de.robv.android.xposed.XposedBridge;

/** A slide-in, Steam-style quick access menu that drives SystemUI's own QS tiles. */
@android.annotation.TargetApi(33)
final class SidePanel {
    /** Share of the screen height, from the top, that opens the panel. The rest stays "back". */
    private static final int PANEL_DP = 360;
    private static final int RAIL_DP = 56;
    // WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL (hidden; SystemUI may use it).
    private static final int WINDOW_TYPE = 2024;
    private static final int STATE_UNAVAILABLE = 0;
    private static final int STATE_ACTIVE = 2;

    private final Context context;
    private final Object host;
    private final WindowManager wm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object listenToken = new Object();

    private final List<Tab> tabs = new ArrayList<>();

    private FrameLayout root;
    private View sheet;
    private Drawer drawer;
    private LinearLayout rail;
    private LinearLayout list;
    private ScrollView scroller;
    private TextView heading;
    private TextView legend;

    private int tabIndex;
    private int rowIndex;
    private boolean onRail;
    private boolean onNotes;
    private final Notifications notes;
    private final Brightness brightness;
    private final Vibration vibration;
    private static final String BRIGHTNESS = "mist:brightness";
    private static final String SETTINGS = "mist:settings";
    private static final String APPS = "mist:apps";
    private static final String AUTO_LAYOUT = "mist:autolayout";
    private static final String VIBRATION = "mist:vibration";
    /** Each row's index into [achRows]: a game's own achievements while one is playing or hand-picked
     * from the list below, else the found-on-device games and their progress. */
    private static final String ACH_PREFIX = "mist:ach:";
    /** The single row shown when an individual achievement (from [#achRows]) is picked, to see its own
     * description — a local-only view, built from [achRows] again rather than a fresh ThemeProvider call. */
    private static final String ACH_DETAIL = "mist:achdetail";
    private final List<AchRow> achRows = new ArrayList<>();
    /** The achievement picked by hand from a game's own list, to see its own description; null for "no
     * single achievement open" (showing that game's full list instead). */
    private AchRow achFocused;
    /** The game picked by hand from the achievements tab's own found-games list, to show its achievements
     * instead of whatever is currently playing; null for "nothing hand-picked" (go by [achShowList] and
     * whether a game's actually running). */
    private String achPicked;
    /** Backs out of the achievements tab's own detail view even while a game is still running, which has
     * no "back" of its own since it isn't a choice the player made — only pressing B on that view sets this,
     * and only picking a game from the list, or reopening the panel, clears it again. */
    private boolean achShowList;
    /** Whether the achievements tab is currently a single game's own list rather than the found-games
     * list, so B knows there's something to back out of; set each time [#addAchievementsTab] runs. */
    private boolean achDetail;
    /** This row's own art, decoded once from its cached local file and kept for as long as the panel's
     * open; cheap enough for the small lists involved, and spares a disk read every 300ms refresh tick. */
    private final Map<String, Bitmap> artCache = new HashMap<>();
    /** The Achievements tab's own icon, drawn once (bindIcon() runs every 300ms refresh tick, so building
     * it fresh each time would be wasted work for a drawable that never changes). */
    private Drawable achievementsIcon;

    private static final class AchRow {
        final String label;
        final String value;
        final boolean complete;
        /** Set only on a game-summary row (the found-games list), so clicking it can drill into that
         * game's own achievements; null for an individual achievement row. */
        final String itemId;
        /** A small base64 JPEG of this row's own art ([ThemeProvider]'s own thumbnail of the file
         * [com.mist.launcher.data.AchievementsCache.cacheArtwork] cached it to), or null for the generic
         * star icon. Base64 bytes, not a file path: this process (SystemUI) can't open a file of Mist's own
         * private storage directly, only read what Mist's own process (ThemeProvider) hands over by IPC. */
        final String iconData;
        /** Game-summary rows only, so the row can draw its own progress bar; -1 on an achievement row. */
        final int unlocked;
        final int total;
        /** An individual achievement's own unlock criteria; empty on a game-summary row. */
        final String description;

        AchRow(String label, String value, boolean complete, String itemId, String iconData, int unlocked, int total, String description) {
            this.label = label;
            this.value = value;
            this.complete = complete;
            this.itemId = itemId;
            this.iconData = iconData;
            this.unlocked = unlocked;
            this.description = description;
            this.total = total;
        }
    }
    private int ticks;
    private int pressed;

    SidePanel(Context context, Object host) {
        this.context = context;
        this.host = host;
        this.brightness = new Brightness(context);
        this.vibration = new Vibration(context);
        this.notes = new Notifications(context, () -> close(false));
        this.wm = context.getSystemService(WindowManager.class);
    }

    private int dp(int v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }

    private Point screen() {
        Point p = new Point();
        context.getDisplay().getRealSize(p);
        return p;
    }

    private boolean locked() {
        return context.getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    void attach() {
        applyShadeFlags(!locked());
        IntentFilter screen = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        screen.addAction(Intent.ACTION_SCREEN_ON);
        screen.addAction(Intent.ACTION_USER_PRESENT);
        context.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                safely(() -> applyShadeFlags(!Intent.ACTION_SCREEN_OFF.equals(i.getAction())
                        && !locked()));
            }
        }, screen);

        context.registerComponentCallbacks(new ComponentCallbacks() {
            @Override
            public void onConfigurationChanged(Configuration c) {
                main.post(() -> safely(() -> {
                    close(false);
                }));
            }

            @Override
            public void onLowMemory() {
            }
        });
        context.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                safely(() -> close(false));
            }
        }, new IntentFilter(Intent.ACTION_SCREEN_OFF));

        // Only holders of a system-only permission (here, system_server) can send this.
        context.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                safely(() -> {
                    if (root != null) close(true);
                    else open();
                });
            }
        }, new IntentFilter(Shortcut.ACTION_TOGGLE), "android.permission.STATUS_BAR_SERVICE",
                main, Context.RECEIVER_EXPORTED);
    }

    /**
     * Removes quick settings from the pull-down shade and, while unlocked, disables the shade
     * altogether. The lock screen is left able to use it, since unlocking by swipe goes
     * through the same view. Removing the module restores everything.
     */
    private void applyShadeFlags(boolean unlocked) {
        final int noQuickSettings = 1; // StatusBarManager.DISABLE2_QUICK_SETTINGS
        final int noShade = 4; // StatusBarManager.DISABLE2_NOTIFICATION_SHADE
        Object bar = context.getSystemService("statusbar");
        if (bar != null) {
            call(bar, "disable2", new Class<?>[]{int.class},
                    unlocked ? noQuickSettings | noShade : noQuickSettings);
        }
    }

    private WindowManager.LayoutParams params(int width, int height, int flags, String title) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(width, height,
                WINDOW_TYPE, flags | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setTitle(title);
        return lp;
    }

    /** The panel follows a finger that has come this far in from the right edge. */
    void drag(float distance) {
        safely(() -> {
            if (root == null) add();
            if (root != null) drawer.drag(distance);
        });
    }

    /** The finger has lifted: the panel either finishes coming in or goes back. */
    void release(boolean open) {
        safely(() -> {
            if (root == null) return;
            if (open) drawer.open();
            else close(true);
        });
    }

    private void open() {
        if (root != null) return;
        add();
        if (root != null) drawer.open();
    }

    private void add() {
        if (locked()) return;
        // Fresh open: fall back to natural behaviour (the running game's own list if one is playing, else
        // the found-games list) rather than remembering where a previous session's drill-down left off.
        achPicked = null;
        achShowList = false;
        achFocused = null;
        loadTabs();
        if (tabs.isEmpty()) return;
        tabIndex = Math.min(tabIndex, tabs.size() - 1);
        ThemeProvider.apply(context);
        onRail = true;
        onNotes = false;
        pressed = 0;

        SwipeAway.Listener swipe = swipeAway();
        // The menu takes a swipe at once, before a finger resting on a tile counts as a long press.
        root = new SwipeAway(context, swipe,
                ViewConfiguration.get(context).getScaledTouchSlop(), true) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent ev) {
                if (handleKey(ev)) return true;
                return super.dispatchKeyEvent(ev);
            }
        };
        // A second window under the menu's, holding the notifications. A tap on it closes both.
        // Further here, so that a notification card takes its own swipe first.
        FrameLayout behind = new SwipeAway(context, swipe, dp(24), true);
        behind.setOnClickListener(v -> safely(() -> close(true)));

        LinearLayout panel = new LinearLayout(context);
        panel.setClickable(true);

        rail = column();
        rail.setClipChildren(false);
        rail.setClipToPadding(false);
        rail.setBackgroundColor(Style.PANEL);
        rail.setGravity(Gravity.CENTER);
        panel.addView(rail, new LinearLayout.LayoutParams(
                dp(RAIL_DP), ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout body = column();
        body.setBackground(Style.backdrop());
        // The same header as a Mist screen: title on the left, battery and time in a pill.
        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(Style.MARGIN), dp(10), dp(12), dp(8));
        heading = text(15, Style.TEXT);
        header.addView(heading, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        StatusStrip status = new StatusStrip(context);
        status.setPadding(dp(10), dp(5), dp(10), dp(5));
        status.setBackground(rounded(Style.PILL_BG_FAINT, Style.PILL));
        header.addView(status);
        body.addView(header);
        scroller = new ScrollView(context);
        scroller.setVerticalScrollBarEnabled(false);
        scroller.setFillViewport(true);
        list = column();
        list.setGravity(Gravity.BOTTOM);
        list.setPadding(0, dp(4), 0, dp(4));
        // Lets the focus glow spill past a row, as it does around Mist's tiles.
        list.setClipChildren(false);
        list.setClipToPadding(false);
        scroller.addView(list);
        body.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        legend = text(11, Style.DIM);
        legend.setBackgroundColor(Style.PILL_BG_FAINT);
        legend.setPadding(dp(Style.MARGIN), dp(6), dp(Style.MARGIN), dp(6));
        body.addView(legend, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        panel.addView(body, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1));

        for (int i = 0; i < tabs.size(); i++) {
            final int index = i;
            Tab tab = tabs.get(i);
            tab.button = new FrameLayout(context);
            tab.icon = new ImageView(context);
            tab.button.addView(tab.icon, new FrameLayout.LayoutParams(
                    dp(22), dp(22), Gravity.CENTER));
            tab.button.setOnClickListener(v -> safely(() -> {
                Cues.play(Cues.Cue.MOVE);
                onRail = false;
                showTab(index);
            }));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(44), dp(44));
            lp.bottomMargin = dp(8);
            rail.addView(tab.button, lp);
        }

        int screenWidth = screen().x;
        int width = Math.min(dp(PANEL_DP), screenWidth - dp(48));
        root.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sheet = panel;

        // Notifications take the space left of the menu, when there is enough of it.
        int free = screenWidth - width;
        View noteList = notes.create();
        int columnLeft = 0;
        if (free >= dp(240)) {
            int noteWidth = Math.min(dp(400), free - dp(32));
            columnLeft = (free - noteWidth) / 2;
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    noteWidth, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT);
            // Full height, so that cards fade away at the screen's own edges.
            lp.leftMargin = columnLeft;
            behind.addView(noteList, lp);
        }
        showTab(tabIndex);
        // Selection is drawn by this class, so Android's focus (and its white haze) stays off.
        disableFocus(root);
        disableFocus(behind);

        // The notifications start stacked under the menu and spread out from it.
        final int left = columnLeft;
        drawer = new Drawer(wm, dp(PanelMotion.TRAVEL_DP),
                PanelMotion.OPEN_MS, PanelMotion.CLOSE_MS);
        WindowManager.LayoutParams under = params(screenWidth, ViewGroup.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_DIM_BEHIND, "SideQSNotes");
        drawer.add(behind, under, (shown, lp) -> {
            lp.x = PanelMotion.notesX(shown, screenWidth, width, left);
            lp.alpha = PanelMotion.notesAlpha(shown);
            lp.dimAmount = PanelMotion.dim(shown);
        });
        // Not touch modal, so that taps beside the menu reach the window underneath.
        drawer.add(root, params(width, ViewGroup.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, "SideQSPanel"),
                (shown, lp) -> lp.x = PanelMotion.menuX(shown, screenWidth, width));
        Cues.play(Cues.Cue.OPEN);
        main.post(refresh);
    }

    /** Swiping the open panel to the right brings it back out the way it came. */
    private SwipeAway.Listener swipeAway() {
        return new SwipeAway.Listener() {
            private float pulled;

            @Override
            public void start() {
                safely(() -> pulled = drawer.pulled());
            }

            @Override
            public void move(float distance) {
                safely(() -> {
                    if (root != null) drawer.drag(pulled - distance);
                });
            }

            @Override
            public void end(boolean away) {
                release(!away);
            }
        };
    }

    private void close(boolean animate) {
        if (root == null) return;
        root = null;
        main.removeCallbacks(refresh);
        for (Tab tab : tabs) {
            for (Row row : tab.rows) listen(row.tile, false);
        }
        if (animate) Cues.play(Cues.Cue.BACK);
        safely(() -> drawer.close(animate));
    }

    private void listen(Object tile, boolean on) {
        if (tile == null) return;
        call(tile, "setListening", new Class<?>[]{Object.class, boolean.class}, listenToken, on);
    }

    /** Sorts the live tiles into sub-menus. Anything not named here lands in "Other". */
    private void loadTabs() {
        tabs.clear();
        Collection<?> live = (Collection<?>) call(host, "getTiles", new Class<?>[0]);
        if (live == null) return;
        Map<String, Object> bySpec = new LinkedHashMap<>();
        for (Object tile : new ArrayList<Object>(live)) {
            if (!Boolean.TRUE.equals(call(tile, "isAvailable", new Class<?>[0]))) continue;
            bySpec.put((String) call(tile, "getTileSpec", new Class<?>[0]), tile);
        }
        addTab("System", "internet", bySpec,
                "internet", "wifi", "bt", "cast", "screenrecord");
        // Two rows of the panel's own, which are not quick settings tiles.
        if (!tabs.isEmpty()) {
            List<Row> system = tabs.get(0).rows;
            system.add(0, new Row(null, BRIGHTNESS));
            system.add(new Row(null, APPS));
            system.add(new Row(null, SETTINGS));
        }
        addTab("Controller", "controllerStyle", bySpec,
                "ledlights", "controllerStyle", "triggerInputMode");
        for (Tab tab : tabs) {
            // Beside the controller-style tile it drives.
            if (tab.name.equals("Controller")) {
                tab.rows.add(new Row(null, AUTO_LAYOUT));
                tab.rows.add(new Row(null, VIBRATION));
            }
        }
        addTab("Performance", "performancemode", bySpec,
                "performancemode", "fan", "battery");
        addTab("Other", null, bySpec, bySpec.keySet().toArray(new String[0]));
        addAchievementsTab();
    }

    /** The playing game's own achievements, or (nothing playing, or it has none) every found game's
     * progress; skipped entirely with no RetroAchievements or Steam key set, same as an empty QS tab.
     * Added first (before "System" is even built), so it shows as the panel's first tab when present. */
    private void addAchievementsTab() {
        achRows.clear();
        Bundle theme;
        try {
            Bundle extras = null;
            if (achPicked != null) {
                extras = new Bundle();
                extras.putString("requestItemId", achPicked);
            }
            theme = context.getContentResolver().call(ThemeProvider.URI, "theme", currentForegroundPackage(), extras);
        } catch (RuntimeException e) {
            XposedBridge.log("Mist achievements: ThemeProvider.call() threw: " + e);
            return;
        }
        if (theme == null) {
            XposedBridge.log("Mist achievements: ThemeProvider.call() returned null.");
            return;
        }
        try {
            String playing = theme.getString("playingAchievements", "");
            String picked = theme.getString("requestedAchievements", "");
            if (achPicked != null && !picked.isEmpty()) {
                achDetail = true;
                addAchievementRows(new org.json.JSONObject(picked));
            } else if (!achShowList && achPicked == null && !playing.isEmpty()) {
                achDetail = true;
                addAchievementRows(new org.json.JSONObject(playing));
            } else {
                achDetail = false;
                achPicked = null; // Stale (that game dropped out of the cache since it was picked), or a
                                  // deliberate "back" out of whichever list was showing.
                org.json.JSONArray list = new org.json.JSONArray(theme.getString("achievementsIndex", "[]"));
                for (int i = 0; i < list.length(); i++) {
                    org.json.JSONObject g = list.getJSONObject(i);
                    int unlocked = g.optInt("unlocked");
                    int total = g.optInt("total");
                    String icon = g.optString("iconUrl");
                    achRows.add(new AchRow(g.optString("title"), unlocked + "/" + total, total > 0 && unlocked == total,
                            g.optString("itemId"), icon.isEmpty() ? null : icon, unlocked, total, ""));
                }
            }
        } catch (org.json.JSONException e) {
            XposedBridge.log("Mist achievements: couldn't parse the achievements bundle: " + e);
            return;
        }
        if (achRows.isEmpty()) {
            XposedBridge.log("Mist achievements: bundle parsed fine but no rows came out of it.");
            return;
        }
        // Reuse the tab object if one is already in the list (a mid-session refresh via
        // [#reloadAchievementsTab]), rather than replacing it: its rail button and icon are only
        // ever created once, in [#add]'s own loop over [tabs] as they stood when the panel opened,
        // so a brand-new Tab here would carry a null button/icon forever, throwing out of
        // [Tab#bindIcon] and [#highlight] (which touches every tab's button each call) on every
        // single refresh tick and key press from then on — not just for this tab.
        Tab tab = null;
        for (Tab t : tabs) {
            if (t.name.equals("Achievements")) {
                tab = t;
                break;
            }
        }
        boolean fresh = tab == null;
        if (fresh) tab = new Tab("Achievements");
        else tab.rows.clear();
        for (int i = 0; i < achRows.size(); i++) tab.rows.add(new Row(null, ACH_PREFIX + i));
        tab.iconRow = tab.rows.get(0);
        if (fresh) tabs.add(0, tab);
        XposedBridge.log("Mist achievements: " + (fresh ? "added" : "refreshed") + " tab with " + achRows.size() + " row(s).");
    }

    /** One game's own achievement list (not the found-games summary), from a "playingAchievements" or
     * "requestedAchievements" record — both the same shape, written by [com.mist.launcher.data.AchievementsCache]. */
    private void addAchievementRows(org.json.JSONObject game) throws org.json.JSONException {
        org.json.JSONArray list = game.optJSONArray("achievements");
        for (int i = 0; list != null && i < list.length(); i++) {
            org.json.JSONObject a = list.getJSONObject(i);
            boolean earned = a.optBoolean("earned");
            String icon = a.optString("iconUrl");
            achRows.add(new AchRow(a.optString("title"), earned ? "Earned" : "Locked", earned,
                    null, icon.isEmpty() ? null : icon, -1, -1, a.optString("description")));
        }
    }

    /** Clears whatever Achievements tab is currently built and adds a fresh one from the latest bridge
     * data (a different game, if [achPicked] just changed, or back to the list if it was cleared), then
     * re-shows it so the change is visible at once rather than waiting for the next 300ms refresh tick. */
    private void reloadAchievementsTab() {
        addAchievementsTab();
        for (int i = 0; i < tabs.size(); i++) {
            if (tabs.get(i).name.equals("Achievements")) {
                showTab(i);
                return;
            }
        }
    }

    /** Swaps the currently-shown achievements tab for a single row showing [achFocused]'s own unlock
     * criteria — no ThemeProvider round trip, since [achRows] (the game's full list) already has it. */
    private void showAchievementDetail() {
        for (int i = 0; i < tabs.size(); i++) {
            if (tabs.get(i).name.equals("Achievements")) {
                Tab tab = tabs.get(i);
                tab.rows.clear();
                tab.rows.add(new Row(null, ACH_DETAIL));
                tab.iconRow = tab.rows.get(0);
                showTab(i);
                return;
            }
        }
    }

    /** Backs [showAchievementDetail] out to the game's own full list, from the same [achRows] — again, no
     * ThemeProvider round trip, since nothing about the list itself has changed. */
    private void showAchievementList() {
        for (int i = 0; i < tabs.size(); i++) {
            if (tabs.get(i).name.equals("Achievements")) {
                Tab tab = tabs.get(i);
                tab.rows.clear();
                for (int j = 0; j < achRows.size(); j++) tab.rows.add(new Row(null, ACH_PREFIX + j));
                if (!tab.rows.isEmpty()) tab.iconRow = tab.rows.get(0);
                showTab(i);
                return;
            }
        }
    }

    /** This row's own art, decoded once from its cached local file ([AchRow#iconPath]) and kept for as
     * long as the panel's open. Null for "no art" (none cached, or decoding it failed) as much as for
     * "hasn't been tried yet" — [artCache] tracks the difference by whether the key is present at all,
     * so a bad file is never retried every 300ms refresh tick. */
    /** A trophy cup, drawn flat and solid (not the system's full-colour emoji) so it tints the same way
     * every other monochrome icon in this panel does: [ImageView.setImageTintList]'s default SRC_IN mode
     * replaces every opaque pixel with the tint colour and keeps the anti-aliased edges, so this bitmap's
     * own fill colour doesn't matter — only its silhouette does. */
    private Drawable trophyIcon() {
        if (achievementsIcon != null) return achievementsIcon;
        int size = dp(22);
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        // Drawn smaller than the full canvas and centred: every other icon here is a system vector
        // drawable, which already carries its own built-in padding inside the same 22dp bounds, so a
        // shape drawn edge-to-edge (as this one originally was) reads as noticeably larger beside them.
        float scale = 0.72f;
        canvas.translate(size * (1 - scale) / 2f, size * (1 - scale) / 2f);
        canvas.scale(scale, scale);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.FILL);
        float cx = size / 2f;
        // The cup itself: a wide lip narrowing down to the neck, the classic trophy silhouette.
        float cupTop = size * 0.06f;
        float cupBottom = size * 0.5f;
        float lipHalf = size * 0.34f;
        float neckHalf = size * 0.13f;
        Path cup = new Path();
        cup.moveTo(cx - lipHalf, cupTop);
        cup.lineTo(cx + lipHalf, cupTop);
        cup.lineTo(cx + neckHalf, cupBottom);
        cup.lineTo(cx - neckHalf, cupBottom);
        cup.close();
        canvas.drawPath(cup, paint);
        // The two handles, open loops at each side of the cup.
        Paint handle = new Paint(Paint.ANTI_ALIAS_FLAG);
        handle.setStyle(Paint.Style.STROKE);
        handle.setStrokeWidth(size * 0.08f);
        handle.setStrokeCap(Paint.Cap.ROUND);
        float handleR = size * 0.13f;
        float handleCy = cupTop + (cupBottom - cupTop) * 0.4f;
        android.graphics.RectF left = new android.graphics.RectF(
                cx - lipHalf - handleR * 1.5f, handleCy - handleR, cx - lipHalf + handleR * 0.5f, handleCy + handleR);
        canvas.drawArc(left, 90, 200, false, handle);
        android.graphics.RectF right = new android.graphics.RectF(
                cx + lipHalf - handleR * 0.5f, handleCy - handleR, cx + lipHalf + handleR * 1.5f, handleCy + handleR);
        canvas.drawArc(right, -90, -200, false, handle);
        // The stem and base beneath the cup.
        float stemW = size * 0.08f;
        canvas.drawRect(cx - stemW, cupBottom, cx + stemW, size * 0.8f, paint);
        float baseW = size * 0.26f;
        canvas.drawRoundRect(cx - baseW, size * 0.8f, cx + baseW, size * 0.92f, size * 0.03f, size * 0.03f, paint);
        achievementsIcon = new BitmapDrawable(context.getResources(), bmp);
        return achievementsIcon;
    }

    private Bitmap decodeArt(String base64) {
        if (base64 == null) return null;
        if (artCache.containsKey(base64)) return artCache.get(base64);
        Bitmap decoded = null;
        try {
            byte[] bytes = android.util.Base64.decode(base64, android.util.Base64.NO_WRAP);
            decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
        artCache.put(base64, decoded);
        return decoded;
    }

    /** The package most recently brought to the front, the same way the app switcher finds its own list;
     * null with nothing to go on, which just means the panel falls back to "every found game". */
    private String currentForegroundPackage() {
        try {
            Class<?> atm = Class.forName("android.app.ActivityTaskManager");
            Object manager = atm.getMethod("getInstance").invoke(null);
            List<?> recent = (List<?>) atm.getMethod("getRecentTasks", int.class, int.class, int.class)
                    .invoke(manager, 8, android.app.ActivityManager.RECENT_IGNORE_UNAVAILABLE, 0);
            android.content.pm.PackageManager pm = context.getPackageManager();
            android.content.pm.ResolveInfo home = pm.resolveActivity(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0);
            String homePackage = home == null ? "" : home.activityInfo.packageName;
            for (Object o : recent) {
                android.app.ActivityManager.RecentTaskInfo info = (android.app.ActivityManager.RecentTaskInfo) o;
                if (info.baseIntent.getComponent() == null) continue;
                String pkg = info.baseIntent.getComponent().getPackageName();
                if (pkg.equals(homePackage) || pkg.equals("com.android.systemui")
                        || pkg.equals("com.android.launcher3") || info.baseIntent.hasCategory(Intent.CATEGORY_HOME)) {
                    continue;
                }
                return pkg;
            }
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
        return null;
    }

    private void addTab(String name, String iconSpec, Map<String, Object> bySpec,
            String... specs) {
        Tab tab = new Tab(name);
        for (String spec : specs) {
            Object tile = bySpec.remove(spec);
            if (tile == null) continue;
            Row row = new Row(tile, spec);
            tab.rows.add(row);
            if (spec.equals(iconSpec)) tab.iconRow = row;
            listen(tile, true);
            call(tile, "refreshState", new Class<?>[0]);
        }
        if (tab.rows.isEmpty()) return;
        if (tab.iconRow == null) tab.iconRow = tab.rows.get(0);
        tabs.add(tab);
    }

    private void showTab(int index) {
        onNotes = false;
        tabIndex = index;
        rowIndex = 0;
        Tab tab = tabs.get(index);
        heading.setText(tab.name);
        list.removeAllViews();
        LinearLayout pair = null;
        int line = -1;
        for (int i = 0; i < tab.rows.size(); i++) {
            Row row = tab.rows.get(i);
            // The row view outlives a tab switch.
            if (row.view.getParent() != null) ((ViewGroup) row.view.getParent()).removeView(row.view);
            Row before = i > 0 ? tab.rows.get(i - 1) : null;
            boolean joins = pair != null && before.group != null && before.group.equals(row.group);
            if (!joins) line++;
            row.line = line;
            row.column = joins ? 1 : 0;
            if (row.group == null) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        row.spec.equals(ACH_DETAIL) ? ViewGroup.LayoutParams.WRAP_CONTENT : dp(row.slider != null ? 92 : 52));
                lp.setMargins(dp(12), dp(4), dp(12), dp(4));
                list.addView(row.view, lp);
                pair = null;
            } else {
                if (!joins) {
                    pair = new LinearLayout(context);
                    pair.setClipChildren(false);
                    pair.setPadding(dp(8), 0, dp(8), 0);
                    pair.setClipToPadding(false);
                    list.addView(pair);
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(84), 1);
                lp.setMargins(dp(4), dp(4), dp(4), dp(4));
                pair.addView(row.view, lp);
                disableFocus(pair);
            }
            safely(row::bind);
        }
        scroller.scrollTo(0, 0);
        highlight();
        list.setAlpha(0);
        list.setTranslationY(dp(10));
        list.animate().alpha(1).translationY(0).setDuration(180).setInterpolator(new DecelerateInterpolator()).start();
    }

    private void highlight() {
        for (int i = 0; i < tabs.size(); i++) {
            Tab tab = tabs.get(i);
            // Same look as a Mist menu row (MenuView): every icon keeps a flat card behind it, the
            // current one tinted to the accent color, with the glow reserved for when the rail itself
            // (rather than the list or notifications) actually has focus.
            boolean current = i == tabIndex && !onNotes;
            tab.button.setBackground(current && onRail
                    ? Style.focused(context, Style.CARD, Style.RADIUS)
                    : rounded(Style.CARD, Style.RADIUS));
            tab.icon.setImageTintList(ColorStateList.valueOf(current ? Style.ACCENT : Style.DIM));
        }
        List<Row> rows = tabs.get(tabIndex).rows;
        for (int i = 0; i < rows.size(); i++) {
            View v = rows.get(i).view;
            boolean selected = !onRail && !onNotes && i == rowIndex;
            v.setBackground(selected ? Style.focused(context, Style.CARD, Style.RADIUS)
                    : rounded(Style.CARD, Style.RADIUS));
            if (selected) {
                v.post(() -> v.requestRectangleOnScreen(
                        new Rect(0, 0, v.getWidth(), v.getHeight())));
            }
        }
        notes.setActive(onNotes);
        legend.setText(onNotes
                ? "A Open    X Dismiss    Y Clear all    B Back"
                : onRail
                ? "A Open    B Close    L1/R1 Tab"
                : rows.get(rowIndex).slider != null
                ? "\u25C0 \u25B6 Adjust    B Back    L1/R1 Tab"
                : "A Select    X Settings    B Back    L1/R1 Tab");
    }

    /**
     * Steam-style navigation: up/down within a column, left to the tab rail, right or A back
     * into the list, L1/R1 to change tab from anywhere. The left stick arrives as d-pad keys.
     */
    private boolean handleKey(KeyEvent ev) {
        final int key = ev.getKeyCode();
        if (!KeyEvent.isGamepadButton(key) && key != KeyEvent.KEYCODE_BACK
                && key != KeyEvent.KEYCODE_DPAD_UP && key != KeyEvent.KEYCODE_DPAD_DOWN
                && key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_DPAD_RIGHT
                && key != KeyEvent.KEYCODE_DPAD_CENTER && key != KeyEvent.KEYCODE_ENTER) {
            return false;
        }
        if (root == null) return true;
        if (ev.getAction() == KeyEvent.ACTION_DOWN) {
            if (ev.getRepeatCount() == 0) pressed = key;
            safely(() -> {
                String before = where();
                move(key);
                if (!where().equals(before)) Cues.play(Cues.Cue.MOVE);
            });
        } else if (ev.getAction() == KeyEvent.ACTION_UP && key == pressed) {
            // Act on release, and only for presses that started while the panel was open.
            pressed = 0;
            safely(() -> press(key));
        }
        return true;
    }

    private void move(int key) {
        int rows = tabs.get(tabIndex).rows.size();
        if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN) {
            int step = key == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1;
            if (onNotes) {
                notes.move(step);
            } else if (onRail) {
                showTab(clamp(tabIndex + step, tabs.size()));
            } else {
                moveLine(step);
                highlight();
            }
        } else if (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT) {
            boolean left = key == KeyEvent.KEYCODE_DPAD_LEFT;
            Row row = tabs.get(tabIndex).rows.get(rowIndex);
            // Columns run notifications, rail, list.
            if (onNotes) {
                if (!left) {
                    onNotes = false;
                    onRail = true;
                    highlight();
                }
                return;
            }
            if (onRail && left) {
                if (!notes.isEmpty() && screen().x - sheet.getWidth() >= dp(240)) {
                    onRail = false;
                    onNotes = true;
                    highlight();
                }
                return;
            }
            // On a slider, left and right change the setting; B still reaches the rail.
            List<Row> all = tabs.get(tabIndex).rows;
            int beside = rowIndex + (left ? -1 : 1);
            if (!onRail && row.slider != null) {
                row.step(left ? -1 : 1);
            } else if (!onRail && beside >= 0 && beside < all.size() && all.get(beside).line == row.line) {
                // The other tile of a pair.
                rowIndex = beside;
                highlight();
            } else if (!onRail && !left) {
                return;
            } else {
                onRail = left;
                highlight();
            }
        }
    }

    /** Up or down a line, staying in the same column where the line has one. */
    private void moveLine(int step) {
        List<Row> rows = tabs.get(tabIndex).rows;
        Row from = rows.get(rowIndex);
        int line = from.line + step;
        for (int i = 0; i < rows.size(); i++) {
            Row to = rows.get(i);
            if (to.line == line && to.column <= from.column) rowIndex = i;
        }
    }

    /** Where the highlight and any slider are, so a sound is made only when something moved. */
    private String where() {
        List<Row> rows = tabs.get(tabIndex).rows;
        NotchSlider slider = rows.get(rowIndex).slider;
        return tabIndex + " " + rowIndex + " " + onRail + " " + onNotes + " " + notes.selected()
                + " " + (slider == null ? "" : slider.current());
    }

    private void press(int key) {
        if (key == KeyEvent.KEYCODE_BUTTON_L1 || key == KeyEvent.KEYCODE_BUTTON_R1) {
            Cues.step();
        } else if (key == KeyEvent.KEYCODE_BUTTON_B || key == KeyEvent.KEYCODE_BACK) {
            // Closing the panel makes its own sound.
            if (!onRail) Cues.play(Cues.Cue.BACK);
        } else if (key == KeyEvent.KEYCODE_BUTTON_A || key == KeyEvent.KEYCODE_DPAD_CENTER
                || key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_BUTTON_X
                || key == KeyEvent.KEYCODE_BUTTON_Y) {
            Cues.play(Cues.Cue.SELECT);
        }
        if (onNotes && key != KeyEvent.KEYCODE_BUTTON_L1 && key != KeyEvent.KEYCODE_BUTTON_R1) {
            if (key == KeyEvent.KEYCODE_BUTTON_A || key == KeyEvent.KEYCODE_DPAD_CENTER
                    || key == KeyEvent.KEYCODE_ENTER) {
                notes.openSelected();
            } else if (key == KeyEvent.KEYCODE_BUTTON_X) {
                notes.dismissSelected();
            } else if (key == KeyEvent.KEYCODE_BUTTON_Y) {
                notes.dismissAll();
            } else if (key == KeyEvent.KEYCODE_BUTTON_B || key == KeyEvent.KEYCODE_BACK) {
                onNotes = false;
                onRail = true;
                highlight();
            }
            return;
        }
        if (key == KeyEvent.KEYCODE_BUTTON_L1 || key == KeyEvent.KEYCODE_BUTTON_R1) {
            int step = key == KeyEvent.KEYCODE_BUTTON_L1 ? -1 : 1;
            showTab((tabIndex + step + tabs.size()) % tabs.size());
        } else if (key == KeyEvent.KEYCODE_BUTTON_B || key == KeyEvent.KEYCODE_BACK) {
            if (onRail) {
                close(true);
            } else if (achFocused != null && tabs.get(tabIndex).name.equals("Achievements")) {
                // Back out of one achievement's own unlock criteria to the game's full list.
                achFocused = null;
                showAchievementList();
            } else if (achDetail && tabs.get(tabIndex).name.equals("Achievements")) {
                // Back out of a game's own list (hand-picked, or shown automatically because it's the one
                // running) to the found-games list, rather than to the rail.
                achPicked = null;
                achShowList = true;
                reloadAchievementsTab();
            } else {
                onRail = true;
                highlight();
            }
        } else if (key == KeyEvent.KEYCODE_BUTTON_A || key == KeyEvent.KEYCODE_DPAD_CENTER
                || key == KeyEvent.KEYCODE_ENTER) {
            if (onRail) {
                onRail = false;
                highlight();
            } else {
                tabs.get(tabIndex).rows.get(rowIndex).click();
            }
        } else if (key == KeyEvent.KEYCODE_BUTTON_X && !onRail) {
            tabs.get(tabIndex).rows.get(rowIndex).settings();
        }
    }

    private static int clamp(int value, int size) {
        return Math.max(0, Math.min(size - 1, value));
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

    /** Tile state changes arrive off-thread; polling while open is the simple way to follow them. */
    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            if (root == null) return;
            for (Row row : tabs.get(tabIndex).rows) safely(row::bind);
            for (Tab tab : tabs) safely(tab::bindIcon);
            if (++ticks % 3 == 0) {
                safely(notes::refresh);
                // Nothing left to select: hand the controller back to the rail.
                if (onNotes && notes.isEmpty()) {
                    onNotes = false;
                    onRail = true;
                    safely(SidePanel.this::highlight);
                }
            }
            main.postDelayed(this, 300);
        }
    };

    /** Tiles that open a dialog, an activity or capture the screen need the panel gone first. */
    private static boolean leavesPanel(String spec) {
        return spec.startsWith("custom(") || spec.equals("internet") || spec.equals("wifi")
                || spec.equals("cast") || spec.equals("screenrecord")
                || spec.equals("screenshot") || spec.equals("performancemode")
                || spec.equals("fan");
    }

    private static String title(String spec) {
        switch (spec) {
            case "ledlights": return "Joystick lights";
            case "controllerStyle": return "Controller style";
            case "triggerInputMode": return "L2/R2 mode";
            case "performancemode": return "Performance";
            case "fan": return "Fan";
            case "internet":
            case "wifi": return "Wi-Fi";
            case "bt": return "Bluetooth";
            case "cast": return "Screen cast";
            case "screenrecord": return "Screen record";
            case "battery": return "Battery saver";
            default: return null;
        }
    }

    private static boolean isSwitch(String spec) {
        return spec.equals("ledlights") || spec.equals("bt") || spec.equals("dark")
                || spec.equals("battery") || spec.equals(AUTO_LAYOUT)
                || spec.contains("KeepScreenOn");
    }

    /**
     * SystemUI's dialog animator rejects any view that is not "launchable". A detached one is
     * accepted and simply shows the dialog without animating.
     */
    private View launchSource() {
        try {
            Class<?> c = Class.forName(
                    "com.android.systemui.animation.view.LaunchableLinearLayout",
                    true, host.getClass().getClassLoader());
            return (View) c.getConstructor(Context.class).newInstance(context);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(context);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private TextView text(int sp, int color) {
        TextView t = new TextView(context);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private Drawable drawableOf(Object state) {
        Object source = field(state, "iconSupplier");
        Object icon = source != null ? ((Supplier<?>) source).get() : field(state, "icon");
        if (icon == null) return null;
        Drawable d = (Drawable) call(icon, "getDrawable",
                new Class<?>[]{Context.class}, context);
        return d == null ? null : d.mutate();
    }

    private final class Tab {
        final String name;
        final List<Row> rows = new ArrayList<>();
        Row iconRow;
        FrameLayout button;
        ImageView icon;

        Tab(String name) {
            this.name = name;
        }

        void bindIcon() {
            if (name.equals("Achievements")) {
                // Not from a QS tile at all, so this tab needs its own fixed icon rather than one read off
                // iconRow (which, for this tab, is always one of its own non-tile achievement rows).
                icon.setImageDrawable(trophyIcon());
                icon.setImageTintList(ColorStateList.valueOf(Style.TEXT));
                return;
            }
            if (iconRow == null || iconRow.tile == null) return;
            Object state = call(iconRow.tile, "getState", new Class<?>[0]);
            if (state != null) icon.setImageDrawable(drawableOf(state));
        }
    }

    /** One setting: icon, name, then either its current value or a switch. */
    private final class Row {
        final Object tile;
        final String spec;
        final LinearLayout view = new LinearLayout(context);
        /** Rows of the same group share a line, as two smaller tiles. */
        String group;
        int line;
        int column;
        private final ImageView icon = new ImageView(context);
        private final TextView label = text(15, Style.TEXT);
        private final TextView value = text(12, Style.DIM);
        private final FrameLayout toggle = new FrameLayout(context);
        private final View knob = new View(context);
        private Levels levels;
        private Levels.Snapshot snapshot;
        NotchSlider slider;
        /** A game-summary achievements row's own progress bar; null everywhere else. */
        private View achBarTrack;
        private View achBarFill;

        Row(Object tile, String spec) {
            this.tile = tile;
            this.spec = spec;
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setPadding(dp(16), 0, dp(16), 0);
            view.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));

            LinearLayout texts = column();
            texts.setPadding(dp(12), 0, dp(8), 0);
            texts.addView(label);
            texts.addView(value);
            view.addView(texts, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

            if (spec.equals("performancemode") || spec.equals("fan")) addSlider(texts);
            if (spec.equals(BRIGHTNESS)) addBrightness(texts);
            if (spec.equals(VIBRATION)) addVibration(texts);
            if (spec.startsWith(ACH_PREFIX)) addAchievementBar(texts, spec);
            if (spec.equals(ACH_DETAIL)) {
                // Its own description can run to a sentence or two, unlike every other row's one-liner.
                value.setSingleLine(false);
                value.setMaxLines(6);
                value.setEllipsize(null);
                texts.setPadding(dp(12), dp(10), dp(8), dp(10));
            }

            if (slider != null) {
                // The slider replaces the pop-up and its chevron.
            } else if (isSwitch(spec)) {
                GradientDrawable dot = rounded(0xFFFFFFFF, 8);
                knob.setBackground(dot);
                toggle.addView(knob);
                view.addView(toggle, new LinearLayout.LayoutParams(dp(36), dp(20)));
            } else if (leavesPanel(spec) || spec.equals(SETTINGS) || spec.equals(APPS)) {
                TextView chevron = text(20, Style.DIM);
                chevron.setText("\u203A");
                view.addView(chevron);
            }
            group = spec.equals("internet") || spec.equals("wifi") || spec.equals("bt") ? "radio"
                    : spec.equals("cast") || spec.equals("screenrecord") ? "screen" : null;
            if (group != null) {
                // Icon above the name, with the state beneath instead of a switch or chevron.
                view.removeAllViews();
                view.setOrientation(LinearLayout.VERTICAL);
                view.setGravity(Gravity.CENTER);
                view.setPadding(dp(6), 0, dp(6), 0);
                view.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));
                texts.setPadding(0, dp(4), 0, 0);
                label.setGravity(Gravity.CENTER);
                label.setTextSize(13);
                value.setGravity(Gravity.CENTER);
                view.addView(texts, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            view.setOnClickListener(v -> safely(() -> {
                Cues.play(Cues.Cue.SELECT);
                select();
                click();
            }));
            view.setOnLongClickListener(v -> {
                safely(this::settings);
                return true;
            });
            disableFocus(view);
        }

        private void addBrightness(LinearLayout texts) {
            slider = new NotchSlider(context, index -> safely(() -> {
                select();
                brightness.set(index);
                slider.set(brightness.names(), brightness.current());
            }));
            slider.plain = true;
            slider.set(brightness.names(), brightness.current());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
            lp.topMargin = dp(4);
            texts.addView(slider, lp);
        }

        private void addVibration(LinearLayout texts) {
            slider = new NotchSlider(context, index -> safely(() -> {
                select();
                vibration.set(index);
                vibration.buzz(index);
                slider.set(vibration.names(), vibration.current());
            }));
            slider.plain = true;
            slider.set(vibration.names(), vibration.current());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
            lp.topMargin = dp(4);
            texts.addView(slider, lp);
        }

        /** A game-summary row's own thin progress bar, under its "x/y" text; nothing on an individual
         * achievement row (an [AchRow] with no total of its own, [AchRow#total] < 0). */
        private void addAchievementBar(LinearLayout texts, String spec) {
            AchRow row = achRows.get(Integer.parseInt(spec.substring(ACH_PREFIX.length())));
            if (row.total < 0) return;
            achBarTrack = new FrameLayout(context);
            achBarTrack.setBackground(rounded(Style.TRACK, 3));
            achBarFill = new View(context);
            achBarFill.setBackground(rounded(Style.ACCENT_DEEP, 3));
            ((FrameLayout) achBarTrack).addView(achBarFill, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5));
            lp.topMargin = dp(5);
            texts.addView(achBarTrack, lp);
        }

        /** Leaves the row as a pop-up opener if the firmware internals have changed. */
        private void addSlider(LinearLayout texts) {
            try {
                levels = new Levels(tile, spec);
                snapshot = levels.read();
                if (snapshot.names.isEmpty()) return;
            } catch (Throwable t) {
                XposedBridge.log(t);
                return;
            }
            slider = new NotchSlider(context, index -> safely(() -> {
                select();
                pick(index);
            }));
            slider.set(snapshot.names, snapshot.current);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
            lp.topMargin = dp(4);
            texts.addView(slider, lp);
        }

        void step(int delta) {
            if (spec.equals(BRIGHTNESS)) {
                brightness.set(SidePanel.clamp(brightness.current() + delta, brightness.names().size()));
                slider.set(brightness.names(), brightness.current());
                return;
            }
            if (spec.equals(VIBRATION)) {
                int step = SidePanel.clamp(vibration.current() + delta, vibration.names().size());
                vibration.set(step);
                vibration.buzz(step);
                slider.set(vibration.names(), vibration.current());
                return;
            }
            reload();
            int from = Math.max(0, snapshot.current);
            pick(SidePanel.clamp(from + delta, snapshot.names.size()));
        }

        private void pick(int index) {
            if (index >= snapshot.names.size() || index == snapshot.current) return;
            try {
                levels.select(snapshot, index);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
            reload();
        }

        private void reload() {
            try {
                snapshot = levels.read();
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
            slider.set(snapshot.names, snapshot.current);
        }

        private void select() {
            onRail = false;
            onNotes = false;
            rowIndex = tabs.get(tabIndex).rows.indexOf(this);
            highlight();
        }

        void click() {
            if (slider != null) return;
            if (spec.startsWith(ACH_PREFIX)) {
                AchRow row = achRows.get(Integer.parseInt(spec.substring(ACH_PREFIX.length())));
                if (row.itemId != null) {
                    // A game-summary row: open its own achievement list.
                    achPicked = row.itemId;
                    achShowList = false;
                    achFocused = null;
                    reloadAchievementsTab();
                } else {
                    // An individual achievement: show its own unlock criteria, right here — no need to
                    // refetch anything, [achRows] (the game's full list) already has it.
                    achFocused = row;
                    showAchievementDetail();
                }
                return;
            }
            if (spec.equals(ACH_DETAIL)) return;
            if (spec.equals(APPS)) {
                close(false);
                if (Hook.switcher != null) Hook.switcher.toggle();
                return;
            }
            if (spec.equals(SETTINGS)) {
                settings();
                return;
            }
            if (spec.equals(AUTO_LAYOUT)) {
                AutoLayout.setEnabled(context, !AutoLayout.enabled(context));
                bind();
                return;
            }
            Runnable action = () ->
                    call(tile, "click", new Class<?>[]{View.class}, launchSource());
            if (leavesPanel(spec)) {
                close(false);
                main.postDelayed(() -> safely(action), 250);
            } else {
                action.run();
            }
        }

        void settings() {
            if (spec.equals(AUTO_LAYOUT) || spec.startsWith(ACH_PREFIX) || spec.equals(ACH_DETAIL)) return;
            if (spec.equals(APPS)) {
                click();
                return;
            }
            close(false);
            if (tile == null) {
                context.startActivity(new Intent(spec.equals(BRIGHTNESS)
                        ? Settings.ACTION_DISPLAY_SETTINGS : Settings.ACTION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            }
            call(tile, "longClick", new Class<?>[]{View.class}, launchSource());
        }

        void bind() {
            if (spec.startsWith(ACH_PREFIX)) {
                AchRow row = achRows.get(Integer.parseInt(spec.substring(ACH_PREFIX.length())));
                label.setText(row.label);
                value.setText(row.value);
                value.setVisibility(View.VISIBLE);
                Bitmap art = decodeArt(row.iconData);
                boolean locked = row.total < 0 && !row.complete;
                if (art != null) {
                    icon.setImageDrawable(new BitmapDrawable(context.getResources(), art));
                    icon.setImageTintList(null);
                    // An individual achievement's own badge art is greyed out, not just dimmed, while
                    // locked — same idea as RA's own site and most other achievement UIs.
                    if (locked) {
                        ColorMatrix grey = new ColorMatrix();
                        grey.setSaturation(0f);
                        icon.setColorFilter(new ColorMatrixColorFilter(grey));
                        icon.setAlpha(0.6f);
                    } else {
                        icon.setColorFilter(null);
                        icon.setAlpha(1f);
                    }
                } else {
                    icon.setColorFilter(null);
                    icon.setImageDrawable(context.getDrawable(row.complete ? android.R.drawable.btn_star_big_on : android.R.drawable.btn_star_big_off));
                    icon.setImageTintList(ColorStateList.valueOf(row.complete ? Style.ACCENT : Style.DIM));
                    icon.setAlpha(1f);
                }
                if (achBarTrack != null && row.total >= 0) {
                    int w = achBarTrack.getWidth();
                    if (w > 0) {
                        int filled = Math.max(0, Math.min(row.unlocked, row.total));
                        FrameLayout.LayoutParams fillLp = (FrameLayout.LayoutParams) achBarFill.getLayoutParams();
                        fillLp.width = Math.round(w * (filled / (float) Math.max(row.total, 1)));
                        achBarFill.setLayoutParams(fillLp);
                    }
                }
                return;
            }
            if (spec.equals(ACH_DETAIL)) {
                AchRow row = achFocused;
                if (row == null) return;
                label.setText(row.label);
                value.setText(row.description.isEmpty() ? (row.complete ? "Earned." : "Locked.") : row.description);
                value.setVisibility(View.VISIBLE);
                Bitmap art = decodeArt(row.iconData);
                if (art != null) {
                    icon.setImageDrawable(new BitmapDrawable(context.getResources(), art));
                    icon.setImageTintList(null);
                    if (!row.complete) {
                        ColorMatrix grey = new ColorMatrix();
                        grey.setSaturation(0f);
                        icon.setColorFilter(new ColorMatrixColorFilter(grey));
                        icon.setAlpha(0.6f);
                    } else {
                        icon.setColorFilter(null);
                        icon.setAlpha(1f);
                    }
                } else {
                    icon.setColorFilter(null);
                    icon.setImageDrawable(context.getDrawable(row.complete ? android.R.drawable.btn_star_big_on : android.R.drawable.btn_star_big_off));
                    icon.setImageTintList(ColorStateList.valueOf(row.complete ? Style.ACCENT : Style.DIM));
                    icon.setAlpha(1f);
                }
                return;
            }
            if (spec.equals(AUTO_LAYOUT)) {
                label.setText("Auto Nintendo layout");
                value.setVisibility(View.GONE);
                icon.setImageDrawable(context.getDrawable(android.R.drawable.ic_menu_rotate));
                icon.setImageTintList(ColorStateList.valueOf(Style.TEXT));
                showSwitch(AutoLayout.enabled(context));
                return;
            }
            if (tile == null) {
                boolean light = spec.equals(BRIGHTNESS);
                boolean rumble = spec.equals(VIBRATION);
                label.setText(light ? "Brightness" : rumble ? "Vibration"
                        : spec.equals(APPS) ? "Switch apps" : "Android settings");
                value.setVisibility(View.GONE);
                icon.setImageDrawable(light ? Brightness.icon(context) : rumble ? Vibration.icon(context)
                        : context.getDrawable(spec.equals(APPS) ? android.R.drawable.ic_menu_sort_by_size
                        : android.R.drawable.ic_menu_preferences));
                icon.setImageTintList(ColorStateList.valueOf(Style.TEXT));
                if (light) slider.set(brightness.names(), brightness.current());
                if (rumble) slider.set(vibration.names(), vibration.current());
                return;
            }
            Object state = call(tile, "getState", new Class<?>[0]);
            if (state == null) return;
            int s = (Integer) field(state, "state");
            CharSequence name = (CharSequence) field(state, "label");
            if (TextUtils.isEmpty(name)) {
                name = (CharSequence) call(tile, "getTileLabel", new Class<?>[0]);
            }
            String title = title(spec);
            CharSequence sub = (CharSequence) field(state, "secondaryLabel");
            if (TextUtils.isEmpty(sub) || "null".contentEquals(sub)) {
                sub = title != null && !TextUtils.isEmpty(name)
                        && !title.contentEquals(name) ? name : null;
            }
            label.setText(title != null ? title : name);
            value.setText(sub);
            value.setVisibility(slider != null || isSwitch(spec) || TextUtils.isEmpty(sub)
                    ? View.GONE : View.VISIBLE);
            if (slider != null) reload();
            view.setAlpha(s == STATE_UNAVAILABLE && slider == null ? 0.4f : 1f);

            icon.setImageDrawable(drawableOf(state));
            icon.setImageTintList(ColorStateList.valueOf(Style.TEXT));

            if (group != null && isSwitch(spec)) {
                boolean on = s == STATE_ACTIVE;
                value.setText(on ? "On" : "Off");
                value.setVisibility(View.VISIBLE);
                icon.setImageTintList(ColorStateList.valueOf(on ? Style.ACCENT : Style.TEXT));
            } else if (isSwitch(spec)) {
                showSwitch(s == STATE_ACTIVE);
            }
        }

        private void showSwitch(boolean on) {
                toggle.setBackground(rounded(on ? Style.ACCENT_DEEP : Style.TRACK, 10));
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(16), dp(16),
                        Gravity.CENTER_VERTICAL | (on ? Gravity.RIGHT : Gravity.LEFT));
                lp.setMargins(dp(2), 0, dp(2), 0);
                knob.setLayoutParams(lp);
        }
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    /** Nothing thrown here may reach SystemUI's main loop. */
    private static void safely(Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    private static Object call(Object target, String name, Class<?>[] types, Object... args) {
        try {
            Method m = target.getClass().getMethod(name, types);
            m.setAccessible(true);
            return m.invoke(target, args);
        } catch (Throwable t) {
            XposedBridge.log(t);
            return null;
        }
    }

    private static Object field(Object target, String name) {
        try {
            Field f = target.getClass().getField(name);
            f.setAccessible(true);
            return f.get(target);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
