# The side panel is loaded by name inside SystemUI and system_server.
-keep class com.mist.launcher.sidepanel.** { *; }
-dontwarn de.robv.android.xposed.**

# The gesture service overrides hidden framework methods.
-keep class com.mist.launcher.recents.** { *; }

# Named and called by the native rcheevos bridge (JNI function names and reflection both encode the
# class name and method signatures literally; R8 renaming either would break the native lookup).
-keep class com.mist.launcher.data.NativeHash { *; }
