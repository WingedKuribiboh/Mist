package com.mist.launcher.data

/** Picture addresses on Steam's public image servers. */
object SteamStore {
    class Entry(val appId: Int, val name: String, val image: String)

    private const val CDN = "https://cdn.cloudflare.steamstatic.com/steam/apps"
    fun cover(appId: Int) = "$CDN/$appId/library_600x900.jpg"
    fun hero(appId: Int) = "$CDN/$appId/library_hero.jpg"
    fun logo(appId: Int) = "$CDN/$appId/logo.png"
    fun wide(appId: Int) = "$CDN/$appId/header.jpg"
}
