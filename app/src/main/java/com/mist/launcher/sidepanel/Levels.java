package com.mist.launcher.sidepanel;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The firmware's performance and fan modes, read and written the way its own pop-ups do it.
 */
final class Levels {
    private static final String LIB = "com.android.settingslib.MoorechipSettingsLib";

    static final class Snapshot {
        final List<String> names = new ArrayList<>();
        final List<Integer> values = new ArrayList<>();
        int current = -1;
    }

    private final Object tile;
    private final boolean fan;
    private final ClassLoader loader;

    Levels(Object tile, String spec) {
        this.tile = tile;
        this.fan = spec.equals("fan");
        this.loader = tile.getClass().getClassLoader();
    }

    Snapshot read() throws ReflectiveOperationException {
        Snapshot s = new Snapshot();
        int performance = value(setting("performanceMode"));
        int now = fan ? value(setting("fanModeControl")) : performance;
        for (Map.Entry<?, ?> e : options().entrySet()) {
            // Each value is a Pair of (mode number, icon).
            Object pair = e.getValue();
            int mode = (Integer) pair.getClass().getField("first").get(pair);
            if (fan && !allowed(mode, performance)) continue;
            if (mode == now) s.current = s.values.size();
            s.names.add((String) e.getKey());
            s.values.add(mode);
        }
        return s;
    }

    /** Which fan modes the stock pop-up offers in each performance mode. */
    private boolean allowed(int mode, int performance) throws ReflectiveOperationException {
        boolean off = mode == state("FanState", "DISABLED");
        boolean custom = mode == state("FanState", "CUSTOM");
        if (performance == state("PerformanceState", "NORMAL")) return !custom;
        if (performance == state("PerformanceState", "STANDARD")) return !off && !custom;
        if (performance == state("PerformanceState", "HIGH")) {
            return !off && mode != state("FanState", "QUIET");
        }
        return true;
    }

    void select(Snapshot s, int index) throws ReflectiveOperationException {
        if (fan && s.values.get(index) == state("FanState", "DISABLED")) {
            // The pop-up's own item handler has no "off"; that is a plain setting write.
            Object setting = setting("fanModeControl");
            method(setting.getClass(), "set", int.class).invoke(setting, s.values.get(index));
            method(tile.getClass(), "refreshState").invoke(tile);
            return;
        }
        method(tile.getClass(), fan ? "onItemSelect" : "onItemSelect$1", String.class)
                .invoke(tile, s.names.get(index));
    }

    private Map<?, ?> options() throws ReflectiveOperationException {
        if (fan) {
            // {true} asks for the list including "off".
            return (Map<?, ?>) method(tile.getClass(), "makeDetailModeTextValues",
                    boolean[].class).invoke(tile, (Object) new boolean[]{true});
        }
        return (Map<?, ?>) method(tile.getClass(), "makeDetailModeTextValues").invoke(tile);
    }

    private Object setting(String name) throws ReflectiveOperationException {
        Field f = Class.forName(LIB, true, loader).getDeclaredField(name);
        f.setAccessible(true);
        return f.get(null);
    }

    private static int value(Object setting) throws ReflectiveOperationException {
        return (Integer) method(setting.getClass(), "value").invoke(setting);
    }

    private int state(String type, String name) throws ReflectiveOperationException {
        Field f = Class.forName(LIB + "$" + type, true, loader).getDeclaredField(name);
        f.setAccessible(true);
        Object constant = f.get(null);
        return (Integer) method(constant.getClass(), "get" + type).invoke(constant);
    }

    private static Method method(Class<?> c, String name, Class<?>... types)
            throws NoSuchMethodException {
        for (; c != null; c = c.getSuperclass()) {
            try {
                Method m = c.getDeclaredMethod(name, types);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException e) {
                // Look in the superclass.
            }
        }
        throw new NoSuchMethodException(name);
    }
}
