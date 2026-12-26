package com.mist.launcher.data

import android.content.Context
import android.net.Uri
import org.json.JSONObject

/** Saves and loads every Mist setting as one JSON file, separate from `mist.json` (which also holds the
 * library itself) so it can be carried between devices, or just kept as a backup, without any of that. */
object SettingsExport {
    private const val FORMAT = "mist-settings-1"

    fun suggestedFileName() = "mist-settings.json"

    fun export(context: Context, uri: Uri, settings: Settings) {
        context.contentResolver.openOutputStream(uri)?.use { out ->
            val json = JSONObject().put("format", FORMAT).put("settings", encodeSettings(settings))
            out.write(json.toString(2).toByteArray())
        } ?: error("Couldn't open that location.")
    }

    /** @throws Exception if the file can't be read or isn't a settings export. */
    fun import(context: Context, uri: Uri): Settings {
        val text = context.contentResolver.openInputStream(uri)!!.use { it.bufferedReader().readText() }
        val root = JSONObject(text)
        if (root.optString("format") != FORMAT) error("Not a Mist settings file.")
        return decodeSettings(root.getJSONObject("settings"))
    }
}
