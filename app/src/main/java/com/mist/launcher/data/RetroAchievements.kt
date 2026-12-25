package com.mist.launcher.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * RetroAchievements' own API (https://api-docs.retroachievements.org). There is no "look this hash up"
 * endpoint, so matching a ROM to a game works backwards: fetch every achievement-bearing game for a
 * console, with its known hashes, then check the ROM's own hash against that list. Consoles are resolved
 * by name rather than a hardcoded id, since RA's numeric console ids are not published anywhere stable
 * enough to hardcode safely.
 */
object RetroAchievements {
    private const val BASE = "https://retroachievements.org/API"

    class Achievement(
        val id: Int, val title: String, val description: String, val points: Int, val badgeName: String,
        val earned: Boolean, val earnedHardcore: Boolean,
    ) {
        val badgeUrl get() = "https://media.retroachievements.org/Badge/$badgeName.png"
    }

    class GameProgress(val gameId: Int, val title: String, val iconUrl: String, val achievements: List<Achievement>) {
        val unlocked get() = achievements.count { it.earned }
        val total get() = achievements.size
    }

    /** One console's games, each with the hashes RA recognizes for it; built once per console and cached. */
    class ConsoleGames(val consoleId: Int, val hashToGame: Map<String, Pair<Int, String>>)

    /** Every RA call needs both of these, always — even ones that also take a separate "target user"
     * parameter of their own (RA's official clients send this pair on literally every request). */
    private fun get(username: String, apiKey: String, path: String, params: Map<String, String> = emptyMap()): JSONObject {
        val all = mapOf("z" to username, "y" to apiKey) + params
        val query = all.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        val conn = URL("$BASE/$path?$query").openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("User-Agent", "Mist")
        try {
            if (conn.responseCode != 200) throw IOException("RetroAchievements answered ${conn.responseCode}.")
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            // A couple of endpoints answer with a bare array; wrap it so every caller can stay JSONObject-based.
            return if (text.trim().startsWith("[")) JSONObject().put("Results", JSONArray(text)) else JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    /** Every system RA tracks achievements for, by name (so platforms can be matched without a hardcoded id table). */
    fun consoleNames(username: String, apiKey: String): Map<Int, String> {
        val arr = get(username, apiKey, "API_GetConsoleIDs.php", mapOf("g" to "1")).optJSONArray("Results") ?: return emptyMap()
        val out = LinkedHashMap<Int, String>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out[o.getInt("ID")] = o.getString("Name")
        }
        return out
    }

    /** Only where a Mist platform's own name genuinely differs from what RA calls it; everything else is
     * matched generically, by name, in [consoleIdFor] below — so a platform RA adds support for later
     * (PlayStation 2, say) is found automatically, with nothing here to update. */
    private val PLATFORM_ALIASES = mapOf(
        "nes" to listOf("nes/famicom", "famicom"),
        "snes" to listOf("super nintendo entertainment system"),
        "genesis" to listOf("mega drive", "sega genesis/mega drive"),
        "pce" to listOf("pc engine", "turbografx-16", "turbografx-16/pc engine"),
        "neogeo" to listOf("neo geo aes", "neo geo cd"),
    )

    /** Tries every platform in the library against RA's own live console list: first this platform's
     * aliases (if any), then its own name and short label as they stand, matched loosely (equal, or one
     * containing the other) so small wording differences ("PlayStation 2" vs "Sony PlayStation 2")
     * don't miss a real match. [consoles] is [consoleNames]'s result. */
    fun consoleIdFor(platform: Platform, consoles: Map<Int, String>): Int? {
        // Short labels ("GB", "VB"...) are left out of the fuzzy match: short enough to collide with an
        // unrelated console name as a substring, where the full name is not.
        val candidates = (PLATFORM_ALIASES[platform.id] ?: emptyList()) + platform.name
        // An exact match is checked across every console first, before any "contains" fuzzy match: RA's
        // own "PlayStation" (PSX) would otherwise win over "PlayStation 2" merely because the shorter
        // name is a substring of the longer one, whichever of the two happens to iterate first.
        consoles.entries.firstOrNull { (_, name) -> candidates.any { c -> name.equals(c, ignoreCase = true) } }
            ?.let { return it.key }
        return consoles.entries.firstOrNull { (_, name) ->
            candidates.any { c -> name.contains(c, ignoreCase = true) || c.contains(name, ignoreCase = true) }
        }?.key
    }

    /** Every achievement-bearing game RA knows for one console, with its hashes; cache this, it rarely changes. */
    fun gamesForConsole(username: String, apiKey: String, consoleId: Int): ConsoleGames {
        val arr = get(username, apiKey, "API_GetGameList.php", mapOf("i" to consoleId.toString(), "f" to "1", "h" to "1")).optJSONArray("Results")
            ?: return ConsoleGames(consoleId, emptyMap())
        val map = HashMap<String, Pair<Int, String>>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.getInt("ID")
            val title = o.getString("Title")
            val hashes = o.optJSONArray("Hashes") ?: continue
            for (j in 0 until hashes.length()) map[hashes.getString(j).lowercase()] = id to title
        }
        return ConsoleGames(consoleId, map)
    }

    /** The full achievement list for one game, with [username]'s unlock state baked in. */
    fun gameProgress(username: String, apiKey: String, gameId: Int): GameProgress? {
        val o = get(username, apiKey, "API_GetGameInfoAndUserProgress.php", mapOf("u" to username, "g" to gameId.toString()))
        if (o.optInt("ID", 0) == 0) return null
        val achievements = o.optJSONObject("Achievements") ?: JSONObject()
        val list = achievements.keys().asSequence().map { key ->
            val a = achievements.getJSONObject(key)
            Achievement(
                id = a.getInt("ID"), title = a.getString("Title"), description = a.optString("Description"),
                points = a.optInt("Points"), badgeName = a.optString("BadgeName"),
                earned = a.has("DateEarned"), earnedHardcore = a.has("DateEarnedHardcore"),
            )
        }.sortedBy { it.id }.toList()
        return GameProgress(gameId, o.getString("Title"), "https://media.retroachievements.org/Images/${o.optString("ImageIcon").substringAfterLast('/')}", list)
    }

    // Hashing itself now goes through rcheevos directly (see [com.mist.launcher.data.NativeHash]) rather
    // than a hand-ported scheme per platform: it covers every platform RA supports, cartridge or disc,
    // with the exact algorithm RA's own clients use, instead of this file guessing at one.
}
