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
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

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
        /** The library item id (e.g. "rom:…"), so achievement data cached under it can be found too; empty if unknown. */
        final String itemId;

        Playing(String title, Bitmap art, String pkg, String itemId) {
            this.title = title;
            this.art = art;
            this.pkg = pkg;
            this.itemId = itemId;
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
            return new Playing(title, bitmap, theme.getString("playingPackage", ""), theme.getString("playingItemId", ""));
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
        String itemId = "";
        if (!title.isEmpty() && arg.equals(prefs.getString("playingPackage", ""))) {
            logo = new File(context.getFilesDir(), "playing_logo.png");
            if (prefs.contains("playingColor")) color = prefs.getInt("playingColor", 0);
            itemId = prefs.getString("playingItemId", "");
        } else {
            try {
                org.json.JSONObject index = new org.json.JSONObject(prefs.getString("playingIndex", "{}"));
                if (!index.has(arg)) return;
                org.json.JSONObject entry = index.getJSONObject(arg);
                title = entry.getString("title");
                if (entry.has("color")) color = entry.getInt("color");
                itemId = entry.optString("id", "");
            } catch (org.json.JSONException e) {
                return;
            }
            logo = new File(new File(context.getFilesDir(), "playing_logos"), arg.hashCode() + ".png");
        }
        theme.putString("playingTitle", title);
        theme.putString("playingItemId", itemId);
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
        theme.putString("achievementsIndex", embedIndexArt(prefs.getString("achievementsIndex", "[]")));
        putPlaying(getContext(), theme, prefs, arg);
        String playingItemId = theme.getString("playingItemId", "");
        if (!playingItemId.isEmpty()) {
            String game = com.mist.launcher.data.AchievementsCache.forItemJson(getContext(), playingItemId);
            if (game != null) theme.putString("playingAchievements", embedGameArt(game));
        }
        // The panel asking for one specific game's own achievements, picked by hand from its found-games
        // list rather than whatever's currently running (which playingAchievements, above, already covers).
        String requestItemId = extras == null ? null : extras.getString("requestItemId");
        if (requestItemId != null && !requestItemId.isEmpty()) {
            String game = com.mist.launcher.data.AchievementsCache.forItemJson(getContext(), requestItemId);
            if (game != null) theme.putString("requestedAchievements", embedGameArt(game));
        }
        return theme;
    }

    /** Replaces a cached game or achievement's own "iconUrl" (a `file://` path into Mist's own private
     * storage) with a small base64 thumbnail of that same file's own content, since the panel runs inside
     * SystemUI — a different process and UID — which cannot open a file of Mist's own private storage no
     * matter its path; only an IPC call like this one, answered from Mist's own process, can reach it. */
    private static String embedGameArt(String gameJson) {
        try {
            JSONObject g = new JSONObject(gameJson);
            g.put("iconUrl", thumbnail(g.optString("iconUrl")));
            JSONArray list = g.optJSONArray("achievements");
            for (int i = 0; list != null && i < list.length(); i++) {
                JSONObject a = list.getJSONObject(i);
                a.put("iconUrl", thumbnail(a.optString("iconUrl")));
            }
            return g.toString();
        } catch (JSONException e) {
            return gameJson;
        }
    }

    private static String embedIndexArt(String indexJson) {
        try {
            JSONArray arr = new JSONArray(indexJson);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject g = arr.getJSONObject(i);
                g.put("iconUrl", thumbnail(g.optString("iconUrl")));
            }
            return arr.toString();
        } catch (JSONException e) {
            return indexJson;
        }
    }

    /** A tiny base64 JPEG of a cached local art file's own content; empty on any failure (missing file,
     * decode failure, no url at all) — the panel must never be handed a bare file:// path, which it has no
     * way to open itself. Small on purpose: a game list or achievement list can run to 100+ rows, and all
     * of their thumbnails travel in one Binder call, which has its own (much smaller) size ceiling. */
    private static String thumbnail(String fileUrl) {
        if (fileUrl == null || fileUrl.isEmpty()) return "";
        try {
            String path = Uri.parse(fileUrl).getPath();
            if (path == null) return "";
            Bitmap full = BitmapFactory.decodeFile(path);
            if (full == null) return "";
            Bitmap scaled = Bitmap.createScaledBitmap(full, 40, 40, true);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            scaled.compress(Bitmap.CompressFormat.JPEG, 65, out);
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (Throwable t) {
            return "";
        }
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
