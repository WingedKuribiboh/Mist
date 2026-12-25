package com.mist.launcher.data

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The whole app state as one JSON file. */
class Store(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "mist.json"))

    fun load(): AppData {
        if (!file.baseFile.exists()) return AppData()
        return try {
            decode(JSONObject(String(file.readFully())))
        } catch (e: Exception) {
            // Keep the unreadable file around rather than silently overwriting the user's edits.
            file.baseFile.copyTo(File(file.baseFile.path + ".broken"), overwrite = true)
            AppData()
        }
    }

    @Synchronized
    fun save(data: AppData) {
        val out = file.startWrite()
        try {
            out.write(encode(data).toString().toByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
        }
    }

    private fun encode(d: AppData) = JSONObject().apply {
        val s = d.settings
        put(
            "settings",
            JSONObject()
                .put("homeFilter", s.homeFilter.name)
                .put("homeShowEmulators", s.homeShowEmulators)
                .put("homeShowFavorites", s.homeShowFavorites)
                .put("homeShowAdded", s.homeShowAdded)
                .put("uiSounds", s.uiSounds)
                .put("ambient", s.ambient)
                .put("muteSystemSounds", s.muteSystemSounds)
                .put("accentColor", s.accentColor.name)
                .put("switcherRow", s.switcherRow)
                .put("ledGlow", s.ledGlow)
                .put("ledCalLeft", s.ledCalLeft)
                .put("ledCalRight", s.ledCalRight)
                .put("artFolder", s.artFolder)
                .put("oled", s.oled)
                .put("hiddenIcons", JSONArray(s.hiddenIcons.toList()))
                .put("appMenuOverlay", s.appMenuOverlay)
                .put("devTools", s.devTools)
                .put("accentMode", s.accentMode.name)
                .put("homeDays", s.homeDays)
                .put("homeLimit", s.homeLimit)
                .put("sort", s.sort.name)
                .put("sortReversed", s.sortReversed)
                .put("libraryAllApps", s.libraryAllApps)
                .put("showHidden", s.showHidden)
                .put("swapAB", s.swapAB)
                .put("coloredTabs", s.coloredTabs)
                .put("hiddenTabs", JSONArray(s.hiddenTabs.toList()))
                .put("heroBackgrounds", s.heroBackgrounds)
                .put("pokemonInPokeDaisy", s.pokemonInPokeDaisy)
                .put("sgdbKey", s.sgdbKey)
                .put("rommUrl", s.rommUrl)
                .put("rommUser", s.rommUser)
                .put("rommPass", s.rommPass)
                .put("steamProfile", s.steamProfile)
                .put("steamKey", s.steamKey)
                .put("raUsername", s.raUsername)
                .put("raApiKey", s.raApiKey)
                .put("gnFolder", s.gnFolder)
                .put("biosFolder", s.biosFolder)
                .put("deviceId", s.deviceId)
                .put("savesFolder", s.savesFolder)
                .put("saveSyncEnabled", s.saveSyncEnabled)
                .put("syncOnLaunch", s.syncOnLaunch)
                .put("syncOnExit", s.syncOnExit)
                .put("steamRefresh", s.steamRefresh),
        )
        put("platforms", array(d.platforms) {
            JSONObject().put("id", it.id).put("name", it.name).put("short", it.short).put("color", it.color)
                .put("extensions", JSONArray(it.extensions)).put("folders", JSONArray(it.folders))
                .put("launch", it.launch).put("hidden", it.hidden).put("wordmark", it.wordmark).put("font", it.font)
        })
        put("discordPins", array(d.discordPins) { JSONObject().put("name", it.name).put("url", it.url) })
        put("discordRecent", array(d.discordRecent) { JSONObject().put("name", it.name).put("url", it.url) })
        put("steamGames", array(d.steamGames) { JSONObject().put("appId", it.appId).put("name", it.name).put("added", it.added).put("source", it.source).put("exe", it.exe) })
        put("steamLibrary", array(d.steamLibrary) { JSONObject().put("appId", it.appId).put("name", it.name) })
        put("romFolders", JSONArray(d.romFolders))
        put("roms", array(d.roms) {
            JSONObject().put("uri", it.uri).put("name", it.name).put("root", it.root)
                .put("platform", it.platformId).put("added", it.added).putOpt("cover", it.cover)
        })
        put("meta", JSONObject().also { all ->
            d.meta.forEach { (id, m) ->
                all.put(
                    id,
                    JSONObject().putOpt("title", m.title).putOpt("platform", m.platformId)
                        .putOpt("cover", m.cover).putOpt("launch", m.launch).put("favorite", m.favorite)
                        .put("hidden", m.hidden).put("hiddenFromHome", m.hiddenFromHome)
                        .put("lastPlayed", m.lastPlayed).put("playCount", m.playCount).put("rommId", m.rommId)
                        .putOpt("hero", m.hero).putOpt("icon", m.icon).putOpt("logo", m.logo).putOpt("wide", m.wide).putOpt("searchName", m.searchName)
                        .put("sgdbId", m.sgdbId).putOpt("sgdbName", m.sgdbName),
                )
            }
        })
        put("collections", array(d.collections) {
            JSONObject().put("id", it.id).put("name", it.name).put("items", JSONArray(it.items))
        })
    }

    private fun decode(o: JSONObject): AppData {
        val s = o.getJSONObject("settings")
        val def = Settings()
        val meta = o.getJSONObject("meta")
        return AppData(
            settings = Settings(
                homeFilter = enumOr(s.optString("homeFilter"), def.homeFilter),
                homeShowEmulators = s.optBoolean("homeShowEmulators", def.homeShowEmulators),
                homeShowFavorites = s.optBoolean("homeShowFavorites", def.homeShowFavorites),
                homeShowAdded = s.optBoolean("homeShowAdded", def.homeShowAdded),
                uiSounds = s.optBoolean("uiSounds", def.uiSounds),
                ambient = s.optBoolean("ambient", def.ambient),
                muteSystemSounds = s.optBoolean("muteSystemSounds", def.muteSystemSounds),
                // "glow" is the old key, from before the setting was renamed to "accent".
                accentColor = enumOr(s.optString("accentColor").ifEmpty { s.optString("glow") }, def.accentColor),
                switcherRow = s.optBoolean("switcherRow", def.switcherRow),
                ledGlow = s.optBoolean("ledGlow", def.ledGlow),
                ledCalLeft = s.optString("ledCalLeft", def.ledCalLeft),
                ledCalRight = s.optString("ledCalRight", def.ledCalRight),
                artFolder = s.optString("artFolder", def.artFolder),
                oled = s.optBoolean("oled", def.oled),
                hiddenIcons = s.optJSONArray("hiddenIcons")?.let { a -> strings(a).toSet() } ?: emptySet(),
                appMenuOverlay = s.optBoolean("appMenuOverlay", def.appMenuOverlay),
                devTools = s.optBoolean("devTools", def.devTools),
                accentMode = enumOr(s.optString("accentMode"), def.accentMode),
                homeDays = s.optInt("homeDays", def.homeDays),
                homeLimit = s.optInt("homeLimit", def.homeLimit),
                sort = enumOr(s.optString("sort"), def.sort),
                sortReversed = s.optBoolean("sortReversed"),
                libraryAllApps = s.optBoolean("libraryAllApps"),
                showHidden = s.optBoolean("showHidden"),
                swapAB = s.optBoolean("swapAB"),
                coloredTabs = s.optBoolean("coloredTabs", def.coloredTabs),
                hiddenTabs = s.optJSONArray("hiddenTabs")?.let { a -> strings(a).toSet() } ?: emptySet(),
                heroBackgrounds = s.optBoolean("heroBackgrounds", def.heroBackgrounds),
                pokemonInPokeDaisy = s.optBoolean("pokemonInPokeDaisy"),
                sgdbKey = s.optString("sgdbKey"),
                rommUrl = s.optString("rommUrl"),
                rommUser = s.optString("rommUser"),
                rommPass = s.optString("rommPass"),
                steamProfile = s.optString("steamProfile"),
                steamKey = s.optString("steamKey"),
                raUsername = s.optString("raUsername"),
                raApiKey = s.optString("raApiKey"),
                gnFolder = s.optString("gnFolder"),
                biosFolder = s.optString("biosFolder"),
                deviceId = s.optString("deviceId"),
                savesFolder = s.optString("savesFolder"),
                saveSyncEnabled = s.optBoolean("saveSyncEnabled"),
                syncOnLaunch = s.optBoolean("syncOnLaunch"),
                syncOnExit = s.optBoolean("syncOnExit"),
                steamRefresh = s.optString("steamRefresh"),
            ),
            platforms = withBrandStyle(objects(o.getJSONArray("platforms")) {
                Platform(
                    it.getString("id"), it.getString("name"), it.getString("short"), it.getLong("color"),
                    strings(it.getJSONArray("extensions")), strings(it.getJSONArray("folders")),
                    it.optString("launch"), it.optBoolean("hidden"), it.optString("wordmark"), it.optString("font"),
                )
            }),
            discordPins = o.optJSONArray("discordPins")?.let { a -> objects(a) { DiscordLink(it.getString("name"), it.getString("url")) } }.orEmpty(),
            discordRecent = o.optJSONArray("discordRecent")?.let { a -> objects(a) { DiscordLink(it.getString("name"), it.getString("url")) } }.orEmpty(),
            steamGames = o.optJSONArray("steamGames")?.let { a -> objects(a) { SteamGame(it.getInt("appId"), it.getString("name"), it.optLong("added"), it.optString("source").ifEmpty { "STEAM" }, it.optString("exe")) } }.orEmpty(),
            steamLibrary = o.optJSONArray("steamLibrary")?.let { a -> objects(a) { SteamGame(it.getInt("appId"), it.getString("name"), 0) } }.orEmpty(),
            romFolders = strings(o.getJSONArray("romFolders")),
            roms = objects(o.getJSONArray("roms")) {
                Rom(
                    it.getString("uri"), it.getString("name"), it.getString("root"),
                    it.getString("platform"), it.getLong("added"), it.str("cover"),
                )
            },
            meta = meta.keys().asSequence().associateWith { key ->
                val m = meta.getJSONObject(key)
                Meta(
                    title = m.str("title"), platformId = m.str("platform"), cover = m.str("cover"),
                    hero = m.str("hero"), icon = m.str("icon"), logo = m.str("logo"), wide = m.str("wide"), searchName = m.str("searchName"),
                    sgdbId = m.optLong("sgdbId"), sgdbName = m.str("sgdbName"), launch = m.str("launch"),
                    favorite = m.optBoolean("favorite"), hidden = m.optBoolean("hidden"),
                    hiddenFromHome = m.optBoolean("hiddenFromHome"),
                    lastPlayed = m.optLong("lastPlayed"), playCount = m.optInt("playCount"), rommId = m.optInt("rommId"),
                )
            },
            collections = objects(o.getJSONArray("collections")) {
                GameCollection(it.getString("id"), it.getString("name"), strings(it.getJSONArray("items")))
            },
        )
    }

    private fun JSONObject.str(key: String) = if (has(key)) getString(key) else null

    private fun <T> array(list: List<T>, f: (T) -> JSONObject) = JSONArray().also { a -> list.forEach { a.put(f(it)) } }

    private fun <T> objects(a: JSONArray, f: (JSONObject) -> T) = (0 until a.length()).map { f(a.getJSONObject(it)) }

    private fun strings(a: JSONArray) = (0 until a.length()).map { a.getString(it) }

    private inline fun <reified E : Enum<E>> enumOr(name: String, fallback: E) =
        enumValues<E>().firstOrNull { it.name == name } ?: fallback
}
