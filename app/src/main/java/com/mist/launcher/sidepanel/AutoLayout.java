package com.mist.launcher.sidepanel;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Puts the controller in its Retro (Nintendo) layout while a Nintendo system is being played, and
 * puts it back afterwards. Runs in SystemUI, which owns the controller-style tile. It acts when
 * the kind of app in front changes, so a change made by hand during a game is left alone.
 */
@android.annotation.TargetApi(33)
final class AutoLayout {
    private static final String ENABLED = "mist_auto_layout";
    /** Set while Mist is the one that chose Retro, so it knows to go back. */
    private static final String SWITCHED = "mist_auto_layout_switched";
    /**
     * The firmware's current layout: 0 XBox, 1 Retro, 2 "Disconnect", which cuts the controller
     * off from games. Pressing the tile goes round them in that order.
     */
    private static final String MODE = "temp_abxy_layout_mode";
    private static final int XBOX = 0;
    private static final int RETRO = 1;

    /** Emulators that only run Nintendo systems. */
    private static final Set<String> NINTENDO = new HashSet<>(Arrays.asList(
            "org.dolphinemu.dolphinemu", "org.dolphinemu.mmjr", "org.mm.jr",
            "me.magnum.melonds", "me.magnum.melonds.nightly", "com.dsemu.drastic",
            "org.mupen64plusae.v3.fzurita", "org.mupen64plusae.v3.fzurita.pro",
            "org.mupen64plusae.v3.alpha",
            "org.azahar_emu.azahar", "io.github.lime3ds.android", "org.citra.citra_emu",
            "io.github.mandarine3ds.mandarine",
            "org.yuzu.yuzu_emu", "dev.eden.eden_emulator", "org.citron.citron_emu",
            "org.sudachi.sudachi_emu", "info.cemu.cemu",
            "it.dbtecno.pizzaboy", "it.dbtecno.pizzaboypro",
            "it.dbtecno.pizzaboygba", "it.dbtecno.pizzaboygbapro",
            "com.fastemulator.gba", "com.fastemulator.gbc",
            "com.explusalpha.GbaEmu", "com.explusalpha.GbcEmu", "com.explusalpha.NesEmu",
            "com.explusalpha.Snes9xPlus", "com.pokedaisy.app"));
    /** These run many systems; what Mist last started in them decides. */
    private static final Set<String> MANY = new HashSet<>(Arrays.asList(
            "com.retroarch.aarch64", "com.retroarch", "com.retroarch.ra32"));

    private final Context context;
    private final Object host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Object tile;
    private boolean wanted;
    /** Presses left to bring the controller in line; the first pass also undoes a leftover switch. */
    private int tries = 4;
    private int wait;

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            wait = 1000;
            try {
                check();
            } catch (Throwable t) {
                Logs.e(t);
            }
            main.postDelayed(this, wait);
        }
    };

    AutoLayout(Context context, Object host) {
        this.context = context;
        this.host = host;
    }

    void start() {
        main.postDelayed(poll, 1000);
    }

    static boolean enabled(Context context) {
        return Settings.System.getInt(context.getContentResolver(), ENABLED, 0) == 1;
    }

    static void setEnabled(Context context, boolean on) {
        Settings.System.putInt(context.getContentResolver(), ENABLED, on ? 1 : 0);
    }

    private void check() throws ReflectiveOperationException {
        boolean now = enabled(context) && nintendoInFront();
        if (now != wanted) {
            wanted = now;
            tries = 4;
        }
        if (tries == 0) return;
        boolean switched = Settings.System.getInt(context.getContentResolver(), SWITCHED, 0) == 1;
        int mode = Settings.System.getInt(context.getContentResolver(), MODE, -1);
        if (mode < 0) return;
        if (wanted) {
            // A "Disconnect" chosen by hand stays; only XBox, or Mist's own half-done change, moves.
            if (mode == RETRO || mode != XBOX && !switched) {
                tries = 0;
                return;
            }
        } else if (!switched || mode == XBOX) {
            tries = 0;
            if (switched) mark(false);
            return;
        }
        if (tile == null) {
            tile = find();
            if (tile == null) return;
        }
        tries--;
        if (wanted) mark(true);
        press();
        // Going back takes two presses; "Disconnect" in between must be brief.
        wait = 250;
    }

    private void mark(boolean switched) {
        Settings.System.putInt(context.getContentResolver(), SWITCHED, switched ? 1 : 0);
    }

    private boolean nintendoInFront() {
        List<ActivityManager.RunningTaskInfo> tasks =
                context.getSystemService(ActivityManager.class).getRunningTasks(1);
        if (tasks.isEmpty() || tasks.get(0).topActivity == null) return false;
        String app = tasks.get(0).topActivity.getPackageName();
        if (NINTENDO.contains(app)) return true;
        if (!MANY.contains(app)) return false;
        Bundle theme = context.getContentResolver().call(ThemeProvider.URI, "theme", null, null);
        return theme != null && theme.getBoolean("nintendoRom");
    }

    private Object find() throws ReflectiveOperationException {
        Collection<?> live = (Collection<?>) call(host, "getTiles", new Class<?>[0]);
        for (Object each : live) {
            if ("controllerStyle".equals(call(each, "getTileSpec", new Class<?>[0]))) return each;
        }
        return null;
    }

    private void press() throws ReflectiveOperationException {
        Class<?> launchable = Class.forName("com.android.systemui.animation.view.LaunchableLinearLayout",
                true, host.getClass().getClassLoader());
        Object source = launchable.getConstructor(Context.class).newInstance(context);
        call(tile, "click", new Class<?>[]{View.class}, source);
    }

    private static Object call(Object target, String name, Class<?>[] types, Object... args)
            throws ReflectiveOperationException {
        Method m = target.getClass().getMethod(name, types);
        m.setAccessible(true);
        return m.invoke(target, args);
    }
}
