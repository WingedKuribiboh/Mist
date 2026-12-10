package com.mist.launcher.data

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar

/** Minimal client for the SteamGridDB v2 API. All calls block, so run them off the main thread. */
object SteamGridDb {
    const val KEY_PAGE = "https://www.steamgriddb.com/profile/preferences/api"
    private const val BASE = "https://www.steamgriddb.com/api/v2/"
    private const val MAX_BYTES = 25L * 1024 * 1024

    class Game(val id: Long, val name: String, val year: String)

    class Asset(val url: String, val thumb: String)

    enum class Kind(val label: String, val path: String, val query: String) {
        GRID("cover", "grids", "dimensions=600x900,342x482,660x930&mimes=image/png,image/jpeg"),
        HERO("hero background", "heroes", "mimes=image/png,image/jpeg"),
        ICON("icon", "icons", "mimes=image/png"),
    LOGO("logo", "logos", "mimes=image/png"),
        WIDE("wide capsule", "grids", "dimensions=920x430,460x215&mimes=image/png,image/jpeg"),
    }

    /** [fatal] means every further request would fail the same way. */
    class ApiException(message: String, val fatal: Boolean = false) : IOException(message)

    fun search(key: String, term: String): List<Game> = get(key, "search/autocomplete/${Uri.encode(term)}").map {
        val released = it.optLong("release_date")
        val year = if (released == 0L) "" else Calendar.getInstance().apply { timeInMillis = released * 1000 }[Calendar.YEAR].toString()
        Game(it.getLong("id"), it.getString("name"), year)
    }

    fun assets(key: String, kind: Kind, gameId: Long): List<Asset> =
        get(key, "${kind.path}/game/$gameId?${kind.query}&types=static&nsfw=false&humor=false").map {
            Asset(it.getString("url"), it.optString("thumb").ifEmpty { it.getString("url") })
        }

    /** Square capsules, which have no [Kind] of their own. */
    fun squares(key: String, gameId: Long): List<Asset> =
        get(key, "grids/game/$gameId?dimensions=1024x1024,512x512&mimes=image/png,image/jpeg&types=static&nsfw=false&humor=false").map {
            Asset(it.getString("url"), it.optString("thumb").ifEmpty { it.getString("url") })
        }

    /** Search phrases to try for a ROM title, best first. */
    fun searchTerms(title: String): List<String> {
        // No-Intro style "Simpsons Game, The" reads "The Simpsons Game" on SteamGridDB.
        val natural = Regex("^(.*?), (The|An|A)\\b(.*)$").replace(title) { m ->
            "${m.groupValues[2]} ${m.groupValues[1]}${m.groupValues[3]}"
        }.replace(" - ", " ").replace(Regex("\\s+"), " ").trim()
        return listOf(natural, natural.removeSuffix(" Version")).filter { it.isNotBlank() }.distinct()
    }

    fun open(url: String): HttpURLConnection {
        if (!url.startsWith("https://")) throw ApiException("Refusing a non-HTTPS download.")
        return (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", "Mist")
        }
    }

    fun download(url: String, target: File) {
        val connection = open(url)
        val partial = File(target.path + ".part")
        try {
            if (connection.responseCode != 200) throw ApiException("Download failed (${connection.responseCode}).")
            target.parentFile?.mkdirs()
            connection.inputStream.use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_BYTES) throw ApiException("Image is too large.")
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (!partial.renameTo(target)) throw ApiException("Could not save the image.")
        } finally {
            partial.delete()
            connection.disconnect()
        }
    }

    private fun get(key: String, path: String): List<JSONObject> {
        repeat(3) { attempt ->
            val connection = open(BASE + path)
            connection.setRequestProperty("Authorization", "Bearer $key")
            try {
                when (val code = connection.responseCode) {
                    200 -> {
                        val body = connection.inputStream.bufferedReader().use { it.readText() }
                        val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
                        return (0 until data.length()).map { data.getJSONObject(it) }
                    }
                    404 -> return emptyList()
                    401, 403 -> throw ApiException("SteamGridDB rejected the API key.", fatal = true)
                    429 -> Thread.sleep(3_000L * (attempt + 1))
                    else -> throw ApiException("SteamGridDB error $code.")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw ApiException("SteamGridDB is rate limiting requests. Try again later.", fatal = true)
    }
}
