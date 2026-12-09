# The side panel is loaded by name inside SystemUI and system_server.
-keep class com.mist.launcher.sidepanel.** { *; }
-dontwarn de.robv.android.xposed.**

# The gesture service overrides hidden framework methods.
-keep class com.mist.launcher.recents.** { *; }
