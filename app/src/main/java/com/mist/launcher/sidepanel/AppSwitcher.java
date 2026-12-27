package com.mist.launcher.sidepanel;

import android.animation.ValueAnimator;
import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.hardware.HardwareBuffer;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.View;
import android.view.ViewGroup;
import android.view.TextureView;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import com.mist.launcher.PortalView;
import com.mist.launcher.R;
import com.mist.launcher.ui.MistGL;
import com.mist.launcher.ui.MistTextureRenderer;

import de.robv.android.xposed.XposedBridge;

/** Recent apps as a grid in the launcher's style. Runs in SystemUI, which may list and move tasks. */
@android.annotation.TargetApi(33)
final class AppSwitcher {
    private static final int COLUMNS = 3;
    /** The cards on screen at first; the rest are built once the opening animation is over. */
    private static final int FIRST = 3 * COLUMNS;
    private static final float SELECTED_SCALE = 1.04f;
    // WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL (hidden; SystemUI may use it).
    private static final int WINDOW_TYPE = 2024;

    private final Context context;
    private final WindowManager wm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Handler worker;
    private final List<Task> tasks = new ArrayList<>();

    private FrameLayout root;
    private LinearLayout grid;
    private TextView empty;
    private int selected;
    /** How many of the tasks have cards so far. */
    private int built;
    private int pressed;
    /** Waiting for the first pictures before showing. */
    private boolean opening;
    /** One sideways row instead of the grid. */
    private boolean row;
    /** A card is growing into its app; buttons wait. */
    private boolean launching;
    /** Opened over Android's recents screen, which must not be what is left behind. */

    private static final class Task {
        int id;
        String pkg;
        CharSequence label;
        Drawable icon;
        View card;
        ImageView picture;
        Bitmap shot;
    }

    AppSwitcher(Context context) {
        this.context = context;
        this.wm = context.getSystemService(WindowManager.class);
        HandlerThread thread = new HandlerThread("MistSwitcher");
        thread.start();
        this.worker = new Handler(thread.getLooper());
    }

    /** Listens for the controller shortcut, which arrives from system_server. */
    void attach() {
        context.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                safely(AppSwitcher.this::toggle);
            }
        }, new IntentFilter(Shortcut.ACTION_SWITCHER), "android.permission.STATUS_BAR_SERVICE",
                main, Context.RECEIVER_EXPORTED);
        // From the app holding Android's recents screen; STATUS_BAR is a system-only permission.
        context.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                safely(() -> {
                    if (root != null) return;
                    open(true);
                });
            }
        }, new IntentFilter(Shortcut.ACTION_OVERVIEW), "android.permission.STATUS_BAR",
                main, Context.RECEIVER_EXPORTED);
        context.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                safely(AppSwitcher.this::close);
            }
        }, new IntentFilter(Intent.ACTION_SCREEN_OFF));
    }

    /** Opens it if it is not already up. */
    void show() {
        main.post(() -> safely(() -> {
            if (root != null) return;
            open(false);
        }));
    }

    /** May be called from any thread. */
    void toggle() {
        main.post(() -> safely(() -> {
            if (root != null) {
                close();
            } else {
                open(false);
            }
        }));
    }

    private int dp(int v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }

    /** An ARGB int as the plain 0..1 RGB triple MistGL's uniforms take. */
    private static float[] rgb(int color) {
        return new float[]{
                ((color >> 16) & 0xFF) / 255f,
                ((color >> 8) & 0xFF) / 255f,
                (color & 0xFF) / 255f,
        };
    }

    /**
     * Takes the first screenful of pictures before appearing, so cards do not fill in afterwards.
     * {@code fromSwipe}: the app has just been shrunk to where the first card sits.
     */
    private void open(boolean fromSwipe) {
        if (opening) return;
        opening = true;
        ThemeProvider.apply(context);
        load();
        List<Task> first = new ArrayList<>(tasks.subList(0, Math.min(tasks.size(), FIRST)));
        worker.post(() -> {
            for (Task task : first) task.shot = snapshot(task.id);
            main.post(() -> safely(() -> {
                if (!opening) return;
                opening = false;
                present(fromSwipe);
            }));
        });
    }

    private void present(boolean fromSwipe) {
        launching = false;
        selected = 0;
        pressed = 0;

        root = new FrameLayout(context) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent ev) {
                if (handleKey(ev)) return true;
                return super.dispatchKeyEvent(ev);
            }
        };
        // The same background Mist's own screens have: a corner glow and drifting motes, not just
        // the plain gradient every other native panel still uses.
        MistGL gl = new MistGL(false);
        gl.setAccent(rgb(Style.ACCENT));
        gl.setGlow(rgb(Style.ACCENT_DEEP));
        gl.setBg(rgb(Style.BG));
        TextureView backdrop = new TextureView(context);
        backdrop.setOpaque(true);
        backdrop.setSurfaceTextureListener(new MistTextureRenderer(gl));
        root.addView(backdrop, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        row = ThemeProvider.switcherRow;
        ViewGroup scroller;
        grid = new LinearLayout(context);
        if (row) {
            HorizontalScrollView sideways = new HorizontalScrollView(context);
            sideways.setHorizontalScrollBarEnabled(false);
            scroller = sideways;
            Point screen = new Point();
            context.getDisplay().getRealSize(screen);
            int top = Math.round(SwitcherShape.rowTop(screen.x, screen.y,
                    context.getResources().getDisplayMetrics().density));
            grid.setPadding(dp(Style.MARGIN - 6), top - dp(6), dp(Style.MARGIN - 6), 0);
        } else {
            ScrollView down = new ScrollView(context);
            down.setVerticalScrollBarEnabled(false);
            scroller = down;
            grid.setOrientation(LinearLayout.VERTICAL);
            grid.setPadding(dp(Style.MARGIN - 6), dp(52), dp(Style.MARGIN - 6), dp(44));
        }
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        scroller.setClipToPadding(false);
        scroller.addView(grid);
        root.addView(scroller);

        empty = text(14, Style.DIM);
        empty.setText("No recent apps");
        root.addView(empty, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        // The same pills as a launcher screen: status and button hints.
        StatusStrip status = new StatusStrip(context);
        pill(status);
        root.addView(status, corner(Gravity.TOP | Gravity.RIGHT, 8));
        TextView hints = text(11, Style.TEXT);
        hints.setText("A Switch    X Close    Y Close all    B Back");
        pill(hints);
        root.addView(hints, corner(Gravity.BOTTOM | Gravity.LEFT, 6));

        fill();
        // On the whole window, or Android lays its white focus haze over it.
        disableFocus(root);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                WINDOW_TYPE, WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setTitle("MistSwitcher");
        // The window manager moves the finished picture on the graphics chip. SystemUI draws in
        // software here, so animating the views themselves would redraw the screen every frame.
        // After a swipe it only fades: the first card is already where the shrunk app is. Otherwise
        // a quick fade matching the rest of Mist's own overlays, not the system dialog style's
        // slower scale-and-fade pop.
        lp.windowAnimations = fromSwipe
                ? android.R.style.Animation_Toast : R.style.Animation_MistSwitcher;
        wm.addView(root, lp);
        Cues.play(Cues.Cue.OPEN);
        enter();
    }

    /** Puts the cards in their places at once; the window's own animation brings them in. */
    private void enter() {
        for (int i = 0; i < built; i++) {
            View card = tasks.get(i).card;
            float size = i == selected ? SELECTED_SCALE : 1f;
            card.animate().cancel();
            card.setScaleX(size);
            card.setScaleY(size);
        }
        final View showing = root;
        main.postDelayed(() -> safely(() -> {
            if (root == showing) buildRest();
        }), 400);
    }

    private void pill(View v) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(Style.PILL_BG);
        d.setCornerRadius(dp(12));
        v.setBackground(d);
        v.setPadding(dp(10), dp(4), dp(10), dp(4));
    }

    private FrameLayout.LayoutParams corner(int gravity, int edge) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, gravity);
        lp.setMargins(dp(Style.MARGIN), dp(edge), dp(Style.MARGIN), dp(edge));
        return lp;
    }

    private void close() {
        opening = false;
        if (root == null) return;
        Cues.play(Cues.Cue.BACK);
        dismiss();
    }

    private void dismiss() {
        if (root == null) return;
        final View closing = root;
        root = null;
        launching = false;
        safely(() -> wm.removeView(closing));
    }

    /** Newest first, without the launcher itself or system screens. */
    private void load() {
        tasks.clear();
        try {
            Class<?> atm = Class.forName("android.app.ActivityTaskManager");
            Object manager = atm.getMethod("getInstance").invoke(null);
            List<?> recent = (List<?>) atm.getMethod("getRecentTasks", int.class, int.class, int.class)
                    .invoke(manager, 24, ActivityManager.RECENT_IGNORE_UNAVAILABLE, 0);
            PackageManager pm = context.getPackageManager();
            ResolveInfo home = pm.resolveActivity(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0);
            String homePackage = home == null ? "" : home.activityInfo.packageName;
            for (Object o : recent) {
                ActivityManager.RecentTaskInfo info = (ActivityManager.RecentTaskInfo) o;
                if (info.baseIntent.getComponent() == null) continue;
                String pkg = info.baseIntent.getComponent().getPackageName();
                if (pkg.equals(homePackage) || pkg.equals("com.android.systemui")
                        || pkg.equals("com.android.launcher3")
                        || info.baseIntent.hasCategory(Intent.CATEGORY_HOME)) {
                    continue;
                }
                Task task = new Task();
                task.id = info.taskId;
                task.pkg = pkg;
                try {
                    task.label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
                    task.icon = pm.getApplicationIcon(pkg);
                } catch (PackageManager.NameNotFoundException e) {
                    continue;
                }
                tasks.add(task);
            }
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    private void fill() {
        grid.removeAllViews();
        empty.setVisibility(tasks.isEmpty() ? View.VISIBLE : View.GONE);
        built = 0;
        build(Math.min(tasks.size(), FIRST));
        highlight();
    }

    private void buildRest() {
        if (built >= tasks.size()) return;
        build(tasks.size());
        disableFocus(grid);
        highlight();
    }

    private void build(int upTo) {
        Point screen = new Point();
        context.getDisplay().getRealSize(screen);
        int cardWidth = row ? Math.round(screen.x * SwitcherShape.ROW_WIDTH)
                : (screen.x - 2 * dp(Style.MARGIN - 6)) / COLUMNS - 2 * dp(6);
        int pictureHeight = cardWidth * screen.y / screen.x;
        for (; built < upTo; built++) {
            if (!row && built % COLUMNS == 0) {
                LinearLayout line = new LinearLayout(context);
                line.setClipChildren(false);
                grid.addView(line);
            }
            Task task = tasks.get(built);
            task.card = card(task, pictureHeight);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(dp(6), dp(6), dp(6), dp(6));
            LinearLayout into = row ? grid : (LinearLayout) grid.getChildAt(grid.getChildCount() - 1);
            into.addView(task.card, lp);
        }
    }

    private View card(Task task, int pictureHeight) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(4), dp(4), dp(4), dp(4));

        ImageView picture = new ImageView(context);
        picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
        picture.setBackgroundColor(Style.CARD);
        picture.setClipToOutline(true);
        picture.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(Style.RADIUS - 2));
            }
        });
        card.addView(picture, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, pictureHeight - dp(4)));
        task.picture = picture;
        if (task.shot != null) {
            picture.setImageBitmap(task.shot);
        } else {
            worker.post(() -> {
                Bitmap shot = snapshot(task.id);
                if (shot != null) main.post(() -> picture.setImageBitmap(task.shot = shot));
            });
        }

        LinearLayout name = new LinearLayout(context);
        name.setGravity(Gravity.CENTER_VERTICAL);
        name.setPadding(dp(6), dp(6), dp(6), dp(2));
        ImageView icon = new ImageView(context);
        icon.setImageDrawable(task.icon);
        name.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView label = text(13, Style.TEXT);
        label.setText(task.label);
        label.setPadding(dp(8), 0, 0, 0);
        name.addView(label);
        card.addView(name);

        card.setOnClickListener(v -> safely(() -> {
            selected = tasks.indexOf(task);
            switchTo();
        }));
        card.setOnTouchListener(swipeToClose(task));
        return card;
    }

    /**
     * A card dragged far enough across the way the list scrolls closes its app: sideways in the
     * grid, up or down in the row.
     */
    private View.OnTouchListener swipeToClose(Task task) {
        final int slop = ViewConfiguration.get(context).getScaledTouchSlop();
        return new View.OnTouchListener() {
            private float downX, downY;
            private boolean swiping;
            private boolean moved;

            @Override
            public boolean onTouch(View card, MotionEvent ev) {
                if (launching) return true;
                // Raw coordinates, because the card itself moves under the finger.
                float dx = ev.getRawX() - downX;
                float dy = ev.getRawY() - downY;
                // Along the way a card is thrown, and along the way the list scrolls.
                float across = row ? dy : dx;
                float along = row ? dx : dy;
                float size = row ? card.getHeight() : card.getWidth();
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = ev.getRawX();
                        downY = ev.getRawY();
                        swiping = false;
                        moved = false;
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.abs(dx) > slop || Math.abs(dy) > slop) moved = true;
                        if (!swiping && Math.abs(across) > slop && Math.abs(across) > Math.abs(along)) {
                            swiping = true;
                            card.getParent().requestDisallowInterceptTouchEvent(true);
                        }
                        if (swiping) {
                            if (row) card.setTranslationY(across);
                            else card.setTranslationX(across);
                            card.setAlpha(Math.max(0.2f, 1 - Math.abs(across) / size));
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                        if (!swiping) {
                            if (!moved) card.performClick();
                        } else if (Math.abs(across) > size * 0.35f) {
                            float gone = Math.signum(across) * size * 1.4f;
                            card.animate().translationX(row ? 0 : gone).translationY(row ? gone : 0)
                                    .alpha(0).setDuration(150)
                                    .withEndAction(() -> safely(() -> closeTask(task))).start();
                        } else {
                            card.animate().translationX(0).translationY(0).alpha(1).setDuration(150).start();
                        }
                        break;
                    case MotionEvent.ACTION_CANCEL:
                        card.animate().translationX(0).translationY(0).alpha(1).setDuration(150).start();
                        break;
                    default:
                        break;
                }
                return true;
            }
        };
    }

    private void closeTask(Task task) {
        int at = tasks.indexOf(task);
        if (at < 0 || root == null) return;
        remove(tasks.remove(at));
        if (selected > at) selected--;
        selected = Math.max(0, Math.min(selected, tasks.size() - 1));
        Cues.play(Cues.Cue.SELECT);
        fill();
        buildRest();
        disableFocus(grid);
    }

    /** The last picture the system took of a task. */
    private static Bitmap snapshot(int taskId) {
        try {
            Object service = service();
            for (Method m : service.getClass().getMethods()) {
                if (!m.getName().equals("getTaskSnapshot")) continue;
                Object[] args = new Object[m.getParameterTypes().length];
                args[0] = taskId;
                for (int i = 1; i < args.length; i++) args[i] = false;
                Object snapshot = m.invoke(service, args);
                if (snapshot == null) return null;
                HardwareBuffer buffer = (HardwareBuffer)
                        snapshot.getClass().getMethod("getHardwareBuffer").invoke(snapshot);
                ColorSpace space = (ColorSpace)
                        snapshot.getClass().getMethod("getColorSpace").invoke(snapshot);
                if (buffer == null) return null;
                // SystemUI's windows draw in software, which cannot show a hardware bitmap. Half
                // size is plenty for a card and much quicker to draw.
                Bitmap wrapped = Bitmap.wrapHardwareBuffer(buffer, space);
                if (wrapped == null) return null;
                Bitmap copy = wrapped.copy(Bitmap.Config.ARGB_8888, false);
                return Bitmap.createScaledBitmap(copy, copy.getWidth() / 2, copy.getHeight() / 2, true);
            }
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
        return null;
    }

    private static Object service() throws ReflectiveOperationException {
        return Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
    }

    private void highlight() {
        for (int i = 0; i < built; i++) {
            View card = tasks.get(i).card;
            boolean current = i == selected;
            GradientDrawable plain = new GradientDrawable();
            plain.setColor(Style.CARD);
            plain.setCornerRadius(dp(Style.RADIUS));
            card.setBackground(current ? Style.focused(context, Style.CARD, Style.RADIUS) : plain);
            float size = current ? SELECTED_SCALE : 1f;
            card.animate().scaleX(size).scaleY(size).setStartDelay(0).setDuration(130)
                    .setInterpolator(new DecelerateInterpolator()).start();
            if (current) {
                // Room above and below, so the floating pills do not cover the selection.
                card.post(() -> card.requestRectangleOnScreen(
                        row ? new Rect(-dp(Style.MARGIN), 0, card.getWidth() + dp(Style.MARGIN), card.getHeight())
                                : new Rect(0, -dp(52), card.getWidth(), card.getHeight() + dp(44))));
            }
        }
    }

    private boolean handleKey(KeyEvent ev) {
        int key = ev.getKeyCode();
        boolean arrow = key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN
                || key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT;
        if (!arrow && !KeyEvent.isGamepadButton(key) && key != KeyEvent.KEYCODE_BACK
                && key != KeyEvent.KEYCODE_DPAD_CENTER && key != KeyEvent.KEYCODE_ENTER) {
            return false;
        }
        if (root == null || launching) return true;
        if (ev.getAction() == KeyEvent.ACTION_DOWN) {
            safely(this::buildRest);
            if (ev.getRepeatCount() == 0) pressed = key;
            if (arrow) safely(() -> move(key));
        } else if (ev.getAction() == KeyEvent.ACTION_UP && key == pressed) {
            pressed = 0;
            safely(() -> press(key));
        }
        return true;
    }

    private void move(int key) {
        if (row && (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN)) return;
        int step = key == KeyEvent.KEYCODE_DPAD_LEFT ? -1
                : key == KeyEvent.KEYCODE_DPAD_RIGHT ? 1
                : key == KeyEvent.KEYCODE_DPAD_UP ? -COLUMNS : COLUMNS;
        int next = selected + step;
        // Down onto a short last row lands on its end.
        if (key == KeyEvent.KEYCODE_DPAD_DOWN && next >= tasks.size()
                && selected / COLUMNS < (tasks.size() - 1) / COLUMNS) {
            next = tasks.size() - 1;
        }
        if (next < 0 || next >= tasks.size()) return;
        selected = next;
        Cues.play(Cues.Cue.MOVE);
        highlight();
    }

    private void press(int key) {
        if (key == KeyEvent.KEYCODE_BUTTON_B || key == KeyEvent.KEYCODE_BACK) {
            close();
        } else if (key == KeyEvent.KEYCODE_BUTTON_A || key == KeyEvent.KEYCODE_DPAD_CENTER
                || key == KeyEvent.KEYCODE_ENTER) {
            switchTo();
        } else if (key == KeyEvent.KEYCODE_BUTTON_X) {
            if (selected < tasks.size()) closeTask(tasks.get(selected));
        } else if (key == KeyEvent.KEYCODE_BUTTON_Y) {
            for (Task task : tasks) remove(task);
            tasks.clear();
            Cues.play(Cues.Cue.SELECT);
            fill();
        }
    }

    /** Same dive duration and start point as {@link com.mist.launcher.LaunchOrigin}, so a resumed app
     * surfaces through its portal at the same moment a freshly launched one would. */
    private static final long DIVE_MS = 760L;
    private static final float START_AT = 0.45f;

    /**
     * The selected card becomes the same portal Home's own launch does ({@link PortalView}), diving
     * into the already-running app instead of starting a new one, so resuming reads as the same jump
     * as launching a fresh one rather than its own separate effect.
     */
    private void switchTo() {
        if (selected >= tasks.size() || launching || root == null) return;
        Task task = tasks.get(selected);
        if (task.shot == null) {
            // Nothing to dive into yet (no snapshot loaded): resume plainly rather than not at all.
            launching = true;
            bringUp(task);
            dismiss();
            return;
        }
        launching = true;
        int[] at = new int[2];
        task.picture.getLocationOnScreen(at);
        RectF from = new RectF(at[0], at[1], at[0] + task.picture.getWidth(), at[1] + task.picture.getHeight());
        PortalView portal = new PortalView(context, task.shot, from, root.getWidth(), root.getHeight(), Style.ACCENT_DEEP);
        root.addView(portal, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        final View showing = root;
        // ValueAnimator scales its own real duration by the system's animator-duration setting
        // automatically; a Handler delay doesn't, so every wait timed off the dive has to be scaled
        // by hand, or the portal sits frozen at its last frame until the unscaled ones catch up (the
        // "hang" this was scaled for in the first place, e.g. the 2x-faster 0.5x most handhelds ship with).
        float speed = Settings.Global.getFloat(context.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
        long diveMs = (long) (DIVE_MS * speed);
        main.postDelayed(() -> safely(() -> {
            if (root == showing) bringUp(task);
        }), (long) (diveMs * START_AT));
        ValueAnimator dive = ValueAnimator.ofFloat(0f, 1f);
        dive.setDuration(DIVE_MS);
        dive.setInterpolator(new LinearInterpolator());
        dive.addUpdateListener(a -> portal.setFraction((Float) a.getAnimatedValue()));
        dive.start();
        main.postDelayed(() -> safely(() -> {
            if (root == showing) dismiss();
        }), diveMs + 40);
    }

    private void bringUp(Task task) {
        try {
            Object service = service();
            Bundle options = android.app.ActivityOptions
                    .makeCustomAnimation(context, R.anim.launch_in, R.anim.launch_hold).toBundle();
            service.getClass().getMethod("startActivityFromRecents", int.class, Bundle.class)
                    .invoke(service, task.id, options);
        } catch (Throwable t) {
            XposedBridge.log(t);
            // A task left over from before a restart can be gone; start the app afresh.
            Intent launch = context.getPackageManager().getLaunchIntentForPackage(task.pkg);
            if (launch != null) context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }

    private static void remove(Task task) {
        try {
            Object service = service();
            service.getClass().getMethod("removeTask", int.class).invoke(service, task.id);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    private TextView text(int sp, int color) {
        TextView t = new TextView(context);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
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

    private static void safely(Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }
}
