package com.mist.launcher.data

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * App lists in Obtainium's own format: the pack built into Mist (Joey's Retro Handhelds) and the
 * apps already in the installed Obtainium. Obtainium does the downloading and installing.
 */
object Obtainium {
    const val PACKAGE = "dev.imranr.obtainium"
    const val DOWNLOAD_PAGE = "https://github.com/ImranR98/Obtainium/releases/latest"

    /** [id] is the Android package name. */
    class Entry(val id: String, val name: String, val url: String, private val json: JSONObject) {
        /** The kind of source when the list names it; otherwise it is told from [url]. */
        val source: String? get() = json.optString("overrideSource").takeIf { it.isNotEmpty() && it != "null" }

        /** Obtainium's per-app rules for finding the right file. */
        val settings: JSONObject get() = runCatching { JSONObject(json.optString("additionalSettings")) }.getOrElse { JSONObject() }

        /** Opens Obtainium offering to add this app with the pack's settings for it. */
        fun addLink(): Uri = Uri.parse("obtainium://app/" + Uri.encode(json.toString()))
    }

    private fun entry(o: JSONObject): Entry? {
        val id = o.optString("id")
        if (!id.contains('.')) return null
        o.remove("changeLog")
        o.remove("installedVersion")
        return Entry(id, o.optString("name").ifEmpty { id }, o.optString("url"), o)
    }

    fun pack(context: Context): List<Entry> {
        val text = context.assets.open("obtainium-pack.json").bufferedReader().use { it.readText() }
        val apps = JSONObject(text).getJSONArray("apps")
        return (0 until apps.length()).mapNotNull { entry(apps.getJSONObject(it)) }.sortedBy { it.name.lowercase() }
    }

    /**
     * What the installed Obtainium tracks. Its files are private to it, so this asks for root;
     * null if that was refused or failed.
     */
    fun mine(): List<Entry>? = runCatching {
        val mark = "--mist-next--"
        val command = "cd /storage/emulated/0/Android/data/$PACKAGE/files/app_data && " +
            "for f in *.json; do cat \"\$f\"; echo; echo $mark; done"
        val process = ProcessBuilder("su", "-c", command).start()
        val text = process.inputStream.bufferedReader().use { it.readText() }
        if (!process.waitFor(30, TimeUnit.SECONDS) || process.exitValue() != 0) return null
        text.split(mark).mapNotNull { part ->
            part.trim().takeIf { it.startsWith("{") }?.let { runCatching { entry(JSONObject(it)) }.getOrNull() }
        }.sortedBy { it.name.lowercase() }
    }.getOrNull()
}
