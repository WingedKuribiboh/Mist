package com.mist.launcher.data

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * A small client for a self-hosted RomM server (https://romm.app), using HTTP basic auth.
 * With a [cache], answers and pictures are kept; [saved] is a client that reads only those.
 */
class Romm(
    private val url: String, private val user: String, private val pass: String,
    private val cache: StoreCache? = null, private val savedOnly: Boolean = false,
) {
    /** The same server as it was last seen, without asking it anything. */
    val saved: Romm get() = Romm(url, user, pass, cache, savedOnly = true)

    class Platform(val id: Int, val name: String, val slug: String, val count: Int, val logo: String?)

    class Collection(val id: Int, val name: String, val count: Int, val covers: List<String>)

    class Game(
        val id: Int,
        val name: String,
        val fileName: String,
        val sizeBytes: Long,
        val platformSlug: String,
        val platformName: String,
        /** Artwork paths or URLs; null when the server has none. */
        val cover: String?,
        val hero: String?,
        val summary: String,
        /** When the server got it, in milliseconds; 0 if it does not say. */
        val added: Long = 0,
    )

    private val base = url.trim().trimEnd('/').let { if ("://" in it) it else "http://$it" }

    private fun open(path: String): HttpURLConnection {
        val conn = URL(if (path.startsWith("http")) path else base + path).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 30_000
        // Credentials only go to the RomM server, never to an artwork host it points at.
        if (!path.startsWith("http") || path.startsWith(base)) {
            val token = Base64.encodeToString("$user:$pass".toByteArray(), Base64.NO_WRAP)
            conn.setRequestProperty("Authorization", "Basic $token")
        }
        conn.setRequestProperty("Accept", "application/json")
        return conn
    }

    /** Kept apart by server and account, so changing either never shows the other's games. */
    private fun kept(path: String) = "$base|$user|$path"

    private fun getText(path: String): String {
        if (savedOnly) return cache?.read("lists", kept(path))?.decodeToString() ?: throw IllegalStateException("Not saved yet.")
        val conn = open(path)
        try {
            val code = conn.responseCode
            if (code == 401 || code == 403) throw IllegalStateException("RomM rejected the username or password.")
            if (code !in 200..299) throw IllegalStateException("RomM answered HTTP $code.")
            return conn.inputStream.bufferedReader().use { it.readText() }
                .also { cache?.write("lists", kept(path), it.encodeToByteArray()) }
        } finally {
            conn.disconnect()
        }
    }

    /** A path RomM stores under its resources folder, or an absolute artwork link. */
    private fun art(o: JSONObject, vararg keys: String): String? {
        for (key in keys) {
            val v = o.optString(key)
            if (v.isEmpty() || v == "null") continue
            return when {
                v.startsWith("http") -> v
                v.startsWith("/") -> v
                else -> "/assets/romm/resources/" + v.substringBefore('?')
            }
        }
        return null
    }

    fun platforms(): List<Platform> {
        val arr = JSONArray(getText("/api/platforms"))
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            val slug = o.optString("slug").ifEmpty { o.optString("fs_slug") }
            Platform(
                o.getInt("id"),
                o.optString("display_name").ifEmpty { o.optString("name") },
                slug,
                o.optInt("rom_count"),
                art(o, "url_logo", "logo_path"),
            )
        }.filter { it.count > 0 }.sortedBy { it.name.lowercase() }
    }

    fun collections(): List<Collection> = runCatching {
        val text = getText("/api/collections")
        val arr = JSONArray(text)
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            val covers = o.optJSONArray("path_covers_small") ?: o.optJSONArray("path_covers_large")
            val list = covers?.let { c -> (0 until c.length()).mapNotNull { i -> art(JSONObject().put("p", c.getString(i)), "p") } }.orEmpty()
            Collection(
                o.getInt("id"), o.optString("name"),
                o.optInt("rom_count", o.optJSONArray("rom_ids")?.length() ?: 0),
                list.ifEmpty { listOfNotNull(art(o, "path_cover_l", "path_cover_s", "url_cover")) },
            )
        }.filter { it.count > 0 }
    }.onFailure { android.util.Log.w("MistRomm", "collections failed", it) }.getOrDefault(emptyList())

    private fun query(filter: String, search: String, offset: Int, limit: Int, order: String): String =
        "/api/roms?$filter&limit=$limit&offset=$offset$order" +
            if (search.isNotEmpty()) "&search_term=" + URLEncoder.encode(search, "UTF-8") else ""

    /** One page of games; newer servers wrap the list in {"items": [...]}. */
    fun games(platformId: Int?, collectionId: Int?, search: String, offset: Int, limit: Int, newestFirst: Boolean = false): List<Game> {
        val filter = listOfNotNull(platformId?.let { "platform_ids=$it" }, collectionId?.let { "collection_id=$it" }).joinToString("&")
        val order = if (newestFirst) "&order_by=created_at&order_dir=desc" else "&order_by=name&order_dir=asc"
        val text = runCatching { getText(query(filter, search, offset, limit, order)) }
            .getOrElse { if (newestFirst) getText(query(filter, search, offset, limit, "")) else throw it }.trim()
        val arr = if (text.startsWith("[")) JSONArray(text) else JSONObject(text).getJSONArray("items")
        return (0 until arr.length()).map { arr.getJSONObject(it) }.filter { isGameFile(it.optString("fs_name")) }.map { o ->
            val shots = o.optJSONArray("merged_screenshots") ?: o.optJSONArray("path_screenshots")
            val shot = shots?.takeIf { s -> s.length() > 0 }?.getString(0)?.let { p ->
                if (p.startsWith("http")) p else "/assets/romm/resources/" + p.substringBefore('?')
            }
            Game(
                o.getInt("id"),
                o.optString("name").ifEmpty { o.optString("fs_name_no_ext") },
                o.optString("fs_name"),
                o.optLong("fs_size_bytes"),
                o.optString("platform_slug").ifEmpty { o.optString("platform_fs_slug") },
                o.optString("platform_display_name").ifEmpty { o.optString("platform_name") },
                art(o, "path_cover_l", "path_cover_s", "url_cover"),
                shot,
                o.optString("summary").takeIf { s -> s != "null" }.orEmpty(),
                time(o.optString("created_at")),
            )
        }
    }

    private fun time(text: String): Long = runCatching { java.time.OffsetDateTime.parse(text).toInstant().toEpochMilli() }
        // Some versions leave the zone off; those are UTC.
        .recoverCatching { java.time.LocalDateTime.parse(text).toInstant(java.time.ZoneOffset.UTC).toEpochMilli() }
        .getOrDefault(0)

    /** Hides macOS "._" copies, hidden files and metadata or artwork that sits beside the games. */
    private fun isGameFile(fileName: String): Boolean {
        if (fileName.isEmpty()) return true
        val name = fileName.substringAfterLast('/')
        if (name.startsWith(".") || name.startsWith("~") || name.endsWith("~")) return false
        if (name.equals("Thumbs.db", true) || name.equals("desktop.ini", true)) return false
        val ext = if ('.' in name) name.substringAfterLast('.').lowercase() else ""
        return ext !in NON_GAME_EXTENSIONS
    }

    /** A picture, from the phone if it was fetched in the last week, otherwise from where it lives. */
    fun coverBytes(path: String): ByteArray? {
        val age = cache?.age("pictures", kept(path))
        if (age != null && age < 7 * 86_400_000L) cache?.read("pictures", kept(path))?.let { return it }
        val fresh = runCatching {
            val conn = open(if (path.startsWith("http") || path.startsWith("/")) path else "/$path")
            try {
                if (conn.responseCode !in 200..299) null else conn.inputStream.use(InputStream::readBytes)
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
        if (fresh != null) cache?.write("pictures", kept(path), fresh)
        // An old copy beats a gap when the server cannot be reached.
        return fresh ?: cache?.read("pictures", kept(path))
    }

    /** Streams the game file into [sink]; [progress] receives bytes so far and the total (or -1). */
    fun download(game: Game, sink: java.io.OutputStream, progress: (Long, Long) -> Boolean) {
        val name = URLEncoder.encode(game.fileName, "UTF-8").replace("+", "%20")
        val conn = open("/api/roms/${game.id}/content/$name")
        conn.readTimeout = 60_000
        try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("RomM answered HTTP ${conn.responseCode}.")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: game.sizeBytes.takeIf { it > 0 } ?: -1
            var done = 0L
            val buf = ByteArray(64 * 1024)
            conn.inputStream.use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    sink.write(buf, 0, n)
                    done += n
                    if (!progress(done, total)) throw java.util.concurrent.CancellationException("Cancelled")
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private companion object {
        val NON_GAME_EXTENSIONS = setOf(
            "txt", "nfo", "xml", "json", "ini", "cfg", "log", "md", "url", "pdf", "html", "htm", "db", "dat", "bak", "tmp",
            "jpg", "jpeg", "png", "gif", "bmp", "webp", "mp4", "mp3", "srm", "sav", "state", "nv", "sig", "sfv", "md5", "sha1",
        )
    }
}
