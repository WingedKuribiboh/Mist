package com.mist.launcher.sidepanel;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;

/** Tells the side panel, which runs inside SystemUI, which theme is chosen. Read-only. */
public final class ThemeProvider extends ContentProvider {
    static final Uri URI = Uri.parse("content://com.mist.launcher.theme");

    /** Whether the app switcher is a sideways row; as of the last {@link #apply}. */
    static boolean switcherRow;

    static boolean muteSystemSounds(Context context) {
        Bundle theme = context.getContentResolver().call(URI, "theme", null, null);
        return theme != null && theme.getBoolean("muteSystem");
    }

    /** Applies the launcher's theme choices in the calling process. */
    static void apply(Context context) {
        try {
            Bundle theme = context.getContentResolver().call(URI, "theme", null, null);
            if (theme == null) return;
            Style.oled(theme.getBoolean("oled"));
            switcherRow = theme.getBoolean("switcherRow");
            Style.glow(theme.getInt("accent", Style.ACCENT), theme.getInt("accentDeep", Style.ACCENT_DEEP));
            Cues.enabled = theme.getBoolean("sounds", true);
            ArrayList<String> hidden = theme.getStringArrayList("hiddenIcons");
            if (hidden != null) StatusStrip.hide(new HashSet<>(hidden));
        } catch (RuntimeException e) {
            // The launcher cannot be reached; keep the current look.
        }
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Bundle theme = new Bundle();
        SharedPreferences prefs = getContext().getSharedPreferences("mist_overlay", Context.MODE_PRIVATE);
        theme.putBoolean("oled", prefs.getBoolean("oled", false));
        theme.putBoolean("nintendoRom", prefs.getBoolean("nintendoRom", false));
        theme.putBoolean("switcherRow", prefs.getBoolean("switcherRow", false));
        theme.putBoolean("sounds", prefs.getBoolean("sounds", true));
        theme.putInt("accent", prefs.getInt("accent", 0xFF66C0F4));
        theme.putInt("accentDeep", prefs.getInt("accentDeep", 0xFF1A9FFF));
        theme.putBoolean("ledGlow", prefs.getBoolean("ledGlow", false));
        theme.putInt("ledColor", prefs.getInt("ledColor", prefs.getInt("accentDeep", 0xFF1A9FFF)));
        theme.putBoolean("muteSystem", prefs.getBoolean("muteSystem", false));
        theme.putStringArrayList("hiddenIcons",
                new ArrayList<>(prefs.getStringSet("hiddenIcons", Collections.emptySet())));
        return theme;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
        return 0;
    }
}
