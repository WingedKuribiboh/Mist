package de.robv.android.xposed;
public final class XposedBridge {
    public static void log(String text) {}
    public static void log(Throwable t) {}
    public static java.util.Set<Object> hookAllMethods(Class<?> c, String name, XC_MethodHook cb) { return null; }
    public static java.util.Set<Object> hookAllConstructors(Class<?> c, XC_MethodHook cb) { return null; }
}
