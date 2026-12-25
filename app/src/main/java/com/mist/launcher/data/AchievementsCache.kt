package com.mist.launcher.data

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** One achievement, with this account's unlock state as of the last sync. */
data class AchievementEntry(
    val id: String, val title: String, val description: String, val iconUrl: String, val points: Int, val earned: Boolean,
)

/** One game found on the device with achievement data, as of the last sync. [itemId] is the same id the
 * rest of Mist uses for its library (`"rom:…"` or the GameNative id), so this can be matched straight
 * back to an [com.mist.launcher.Item]. */
data class AchievementGame(
    val itemId: String, val title: String, val source: String, val iconUrl: String,
    val unlocked: Int, val total: Int, val achievements: List<AchievementEntry>,
)

/** Written by [com.mist.launcher.MainViewModel.syncAchievements], read by Mist's own screens and (through
 * [ThemeProvider]) by the rooted quick-access panel. Never fetched live from either reader, since both
 * may run with no network of their own (the panel) or want to open instantly (both). */
object AchievementsCache {
    private const val FILE = "achievements_cache.json"

    @JvmStatic
    fun load(context: Context): List<AchievementGame> {
        val file = File(context.filesDir, FILE)
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).map { fromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    fun save(context: Context, games: List<AchievementGame>) {
        val arr = JSONArray()
        games.forEach { arr.put(toJson(it)) }
        File(context.filesDir, FILE).writeText(arr.toString())
    }

    /** The one cached game's full record as JSON text, for a caller (the quick-access panel, through
     * [ThemeProvider]) that just wants to pass it on rather than parse it into these classes itself. */
    @JvmStatic
    fun forItemJson(context: Context, itemId: String): String? = load(context).firstOrNull { it.itemId == itemId }?.let { toJson(it).toString() }

    /** Downloads a game's or achievement's own artwork once and keeps a local copy, since the quick-access
     * panel (SystemUI, not Mist's own process) has no network calls of its own and needs an instant,
     * already-local file to decode. Harmless to call again later: the same URL always lands on the same
     * file name, so a second sync just finds it already there. Null (not the original URL) on any failure,
     * so a caller never mistakes a remote URL for a path it can [android.graphics.BitmapFactory.decodeFile].
     */
    fun cacheArtwork(context: Context, url: String): String? {
        if (url.isEmpty()) return null
        val hash = MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
        val ext = url.substringBefore('?').substringAfterLast('.', "png").take(4)
        val dir = File(context.filesDir, "achievement_art")
        val file = File(dir, "$hash.$ext")
        if (file.exists()) return Uri.fromFile(file).toString()
        return runCatching {
            dir.mkdirs()
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            if (conn.responseCode != 200) throw java.io.IOException("art server answered ${conn.responseCode}")
            conn.inputStream.use { input -> file.outputStream().use { input.copyTo(it) } }
            Uri.fromFile(file).toString()
        }.getOrNull()
    }

    private fun toJson(g: AchievementGame) = JSONObject().apply {
        put("itemId", g.itemId)
        put("title", g.title)
        put("source", g.source)
        put("iconUrl", g.iconUrl)
        put("unlocked", g.unlocked)
        put("total", g.total)
        put(
            "achievements",
            JSONArray().apply {
                g.achievements.forEach { a ->
                    put(
                        JSONObject()
                            .put("id", a.id).put("title", a.title).put("description", a.description)
                            .put("iconUrl", a.iconUrl).put("points", a.points).put("earned", a.earned),
                    )
                }
            },
        )
    }

    private fun fromJson(o: JSONObject): AchievementGame {
        val achArr = o.optJSONArray("achievements") ?: JSONArray()
        val achievements = (0 until achArr.length()).map {
            val a = achArr.getJSONObject(it)
            AchievementEntry(
                a.getString("id"), a.getString("title"), a.optString("description"), a.optString("iconUrl"),
                a.optInt("points"), a.optBoolean("earned"),
            )
        }
        return AchievementGame(
            o.getString("itemId"), o.getString("title"), o.getString("source"), o.optString("iconUrl"),
            o.optInt("unlocked"), o.optInt("total"), achievements,
        )
    }
}

/** The RA hash for each ROM, keyed by its content URI plus the file's size and last-modified time at the
 * time it was hashed — so a changed or replaced file (same URI, different content) is caught and rehashed,
 * but an unchanged library of any size only ever gets hashed once, not on every sync. Hashing is the slow
 * part of a sync (it has to read the whole file), so this is what makes a repeat sync fast. */
object RomHashCache {
    private const val FILE = "rom_hash_cache.json"
    class Entry(val size: Long, val modified: Long, val hash: String?)

    private fun load(context: Context): MutableMap<String, Entry> {
        val file = File(context.filesDir, FILE)
        if (!file.exists()) return mutableMapOf()
        return runCatching {
            val obj = JSONObject(file.readText())
            val out = mutableMapOf<String, Entry>()
            obj.keys().forEach { uri ->
                val e = obj.getJSONObject(uri)
                out[uri] = Entry(e.getLong("size"), e.getLong("modified"), e.optString("hash").ifEmpty { null })
            }
            out
        }.getOrDefault(mutableMapOf())
    }

    private fun save(context: Context, cache: Map<String, Entry>) {
        val obj = JSONObject()
        cache.forEach { (uri, e) ->
            obj.put(uri, JSONObject().put("size", e.size).put("modified", e.modified).put("hash", e.hash ?: ""))
        }
        File(context.filesDir, FILE).writeText(obj.toString())
    }

    /** Null means "not cached, or the file changed since it was"; the caller should hash it and call
     * [put]. A cached null [hash] (the file was read fine but didn't hash to anything usable) still counts
     * as a cache hit, so a file RA simply doesn't recognize isn't re-read every sync either. */
    class Lookup(private val context: Context, private val cache: MutableMap<String, Entry>) {
        var dirty = false
            private set

        fun get(uri: String, size: Long, modified: Long): String? {
            val e = cache[uri]
            return if (e != null && e.size == size && e.modified == modified) e.hash else null
        }

        fun has(uri: String, size: Long, modified: Long): Boolean {
            val e = cache[uri]
            return e != null && e.size == size && e.modified == modified
        }

        fun put(uri: String, size: Long, modified: Long, hash: String?) {
            cache[uri] = Entry(size, modified, hash)
            dirty = true
        }

        fun flush() {
            if (dirty) save(context, cache)
        }
    }

    fun open(context: Context) = Lookup(context, load(context))
}
