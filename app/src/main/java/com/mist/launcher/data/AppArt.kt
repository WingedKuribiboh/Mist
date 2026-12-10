package com.mist.launcher.data

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Artwork for the Android store's capsules from SteamGridDB: a square for the tile and a hero
 * behind its details. Fetched once per app and kept; an app it has nothing for shows its icon.
 */
object AppArt {
    class Art(val square: String?, val hero: String?)

    val art = mutableStateMapOf<String, Art>()
    private val asked = HashSet<String>()
    private val scope = MainScope()
    private val fetches = Semaphore(2)

    /** [key] is the user's SteamGridDB key; without one only what is already kept is used. */
    fun load(context: Context, entry: Obtainium.Entry, key: String) {
        if (!asked.add(entry.id)) return
        val dir = File(context.filesDir, "appart")
        scope.launch {
            try {
                art[entry.id] = fetches.withPermit { withContext(Dispatchers.IO) { fetch(dir, entry, key) } } ?: return@launch
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No network, say: try again next time the page is opened.
                asked.remove(entry.id)
            }
        }
    }

    private fun plain(name: String) = name.lowercase().filter { it.isLetterOrDigit() }

    private fun fetch(dir: File, entry: Obtainium.Entry, key: String): Art? {
        val stem = "%08x".format(entry.id.hashCode())
        val square = File(dir, "$stem-square")
        val hero = File(dir, "$stem-hero")
        // Left behind when SteamGridDB had nothing, so it is not asked again.
        val none = File(dir, "$stem-none")
        fun kept() = Art(
            square.takeIf { it.exists() }?.let { Uri.fromFile(it).toString() },
            hero.takeIf { it.exists() }?.let { Uri.fromFile(it).toString() },
        )
        if (square.exists() || none.exists()) return kept()
        // A list may name what to search for, or "-" where the name belongs to some unrelated game.
        val term = entry.settings.optString("artName").ifEmpty { entry.name }
        if (term == "-" || key.isEmpty()) return null
        dir.mkdirs()
        // Only an exact name: a near one would put a stranger's picture on the app.
        val game = SteamGridDb.search(key, term).firstOrNull { plain(it.name) == plain(term) }
        if (game != null) {
            SteamGridDb.squares(key, game.id).firstOrNull()?.let { SteamGridDb.download(it.thumb, square) }
            SteamGridDb.assets(key, SteamGridDb.Kind.HERO, game.id).firstOrNull()?.let { SteamGridDb.download(it.thumb, hero) }
        }
        if (!square.exists()) none.createNewFile()
        return kept()
    }
}
