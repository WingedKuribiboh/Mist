package com.mist.launcher.sidepanel;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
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

    /** What the launcher last opened, for the Mist menu to show while it is up over that game. Null for nothing. */
    static final class Playing {
        final String title;
        final Bitmap art;
        /** The app it was actually handed to; empty when that could not be worked out. */
        final String pkg;

        Playing(String title, Bitmap art, String pkg) {
            this.title = title;
            this.art = art;
            this.pkg = pkg;
        }
    }

    /** @param front the package actually on screen, so a game picked back up outside Mist can be found too. */
    static Playing playing(Context context, String front) {
        try {
            Bundle theme = context.getContentResolver().call(URI, "theme", front, null);
            if (theme == null) return null;
            String title = theme.getString("playingTitle", "");
            if (title.isEmpty()) return null;
            byte[] art = theme.getByteArray("playingArt");
            Bitmap bitmap = art == null ? null : BitmapFactory.decodeByteArray(art, 0, art.length);
            return new Playing(title, bitmap, theme.getString("playingPackage", ""));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * [arg], when given, is the package actually on screen. It is checked first against whatever was
     * last launched through Mist's own Play, since that one is known to be exactly right; failing
     * that, against the index of library entries that are each the only thing their own package could
     * mean, built in {@code MainViewModel.rebuildPlayingIndex}, so a game picked back up some other
     * way (Android's own recents, say) can still be found. With no [arg] (callers that just want the
     * rest of the theme), or no match either way, nothing is put and the menu stays blank. When a
     * match carries the same highlight colour Home and Library read from its art, and the joystick
     * lights are asked to follow the accent at all, that colour replaces {@code ledColor} too, so the
     * sticks wear whatever is actually running rather than whatever was last focused inside Mist.
     */
    private static void putPlaying(Context context, Bundle theme, SharedPreferences prefs, String arg) {
        if (arg == null || arg.isEmpty()) return;
        String title = prefs.getString("playingTitle", "");
        File logo;
        Integer color = null;
        if (!title.isEmpty() && arg.equals(prefs.getString("playingPackage", ""))) {
            logo = new File(context.getFilesDir(), "playing_logo.png");
            if (prefs.contains("playingColor")) color = prefs.getInt("playingColor", 0);
        } else {
            try {
                org.json.JSONObject index = new org.json.JSONObject(prefs.getString("playingIndex", "{}"));
                if (!index.has(arg)) return;
                org.json.JSONObject entry = index.getJSONObject(arg);
                title = entry.getString("title");
                if (entry.has("color")) color = entry.getInt("color");
            } catch (org.json.JSONException e) {
                return;
            }
            logo = new File(new File(context.getFilesDir(), "playing_logos"), arg.hashCode() + ".png");
        }
        theme.putString("playingTitle", title);
        if (logo.exists()) {
            byte[] art = readAll(logo);
            if (art != null) theme.putByteArray("playingArt", art);
        }
        if (color != null && prefs.getBoolean("ledGlow", false)) theme.putInt("ledColor", color);
    }

    private static byte[] readAll(File file) {
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) >= 0) out.write(buffer, 0, read);
            return out.toByteArray();
        } catch (IOException e) {
            return null;
        }
    }

    /** Applies the launcher's theme choices in the calling process. */
    static void apply(Context context) {
        try {
            Bundle theme = context.getContentResolver().call(URI, "theme", null, null);
            if (theme == null) return;
            Style.oled(theme.getBoolean("oled"));
            switcherRow = theme.getBoolean("switcherRow");
            Style.accent(theme.getInt("accent", Style.ACCENT), theme.getInt("accentDeep", Style.ACCENT_DEEP));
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
        theme.putString("ledCalLeft", prefs.getString("ledCalLeft", ""));
        theme.putString("ledCalRight", prefs.getString("ledCalRight", ""));
        theme.putBoolean("muteSystem", prefs.getBoolean("muteSystem", false));
        theme.putStringArrayList("hiddenIcons",
                new ArrayList<>(prefs.getStringSet("hiddenIcons", Collections.emptySet())));
        theme.putString("playingPackage", prefs.getString("playingPackage", ""));
        putPlaying(getContext(), theme, prefs, arg);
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
