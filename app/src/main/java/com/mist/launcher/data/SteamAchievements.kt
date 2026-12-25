package com.mist.launcher.data

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Steam's own achievement endpoints (ISteamUserStats), which need a classic Web API key from
 * steamcommunity.com/dev/apikey. The mobile sign-in's access token looked like it could stand in for
 * one here, the way it already does for the Store's own library sync (IPlayerService/GetOwnedGames) —
 * but renewing that token calls GenerateAccessTokenForApp, which Steam only answers over an
 * authenticated CM (WebSocket) session, not a plain HTTPS request; tried over plain HTTPS, it comes
 * back 200 OK with an empty body, no error. A full CM client is a much bigger thing than this needs,
 * so the key stays the one way in.
 */
object SteamAchievements {
    private const val BASE = "https://api.steampowered.com"

    class Achievement(val apiName: String, val name: String, val description: String, val iconUrl: String, val earned: Boolean)

    class GameProgress(val appId: Int, val achievements: List<Achievement>) {
        val unlocked get() = achievements.count { it.earned }
        val total get() = achievements.size
    }

    private fun get(path: String, appId: Int, apiKey: String, extra: String = ""): JSONObject {
        val url = "$BASE/$path/?appid=$appId&key=${URLEncoder.encode(apiKey, "UTF-8")}$extra"
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 20_000
        try {
            if (conn.responseCode != 200) throw IOException("Steam answered ${conn.responseCode}.")
            return JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }

    /** Null when the game simply has no achievements (a very common, non-error case), not just on failure. */
    fun progress(apiKey: String, steamId: String, appId: Int): GameProgress? {
        if (apiKey.isEmpty()) return null
        val schema = runCatching { get("ISteamUserStats/GetSchemaForGame/v2", appId, apiKey) }.getOrNull()
            ?.optJSONObject("game")?.optJSONObject("availableGameStats")?.optJSONArray("achievements") ?: return null
        val display = HashMap<String, Triple<String, String, String>>()
        for (i in 0 until schema.length()) {
            val a = schema.getJSONObject(i)
            display[a.getString("name")] = Triple(a.optString("displayName"), a.optString("description"), a.optString("icon"))
        }
        if (display.isEmpty()) return null
        val earned = runCatching { get("ISteamUserStats/GetPlayerAchievements/v0001", appId, apiKey, "&steamid=$steamId") }.getOrNull()
            ?.optJSONObject("playerstats")?.optJSONArray("achievements")
        val earnedSet = HashSet<String>()
        if (earned != null) for (i in 0 until earned.length()) {
            val a = earned.getJSONObject(i)
            if (a.optInt("achieved") == 1) earnedSet.add(a.getString("apiname"))
        }
        val list = display.map { (apiName, info) ->
            Achievement(apiName, info.first, info.second, info.third, apiName in earnedSet)
        }.sortedByDescending { it.earned }
        return GameProgress(appId, list)
    }
}
