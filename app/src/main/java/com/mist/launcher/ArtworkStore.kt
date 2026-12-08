package com.mist.launcher

import android.net.Uri
import com.mist.launcher.data.Meta
import com.mist.launcher.data.SteamGridDb
import com.mist.launcher.data.SteamGridDb.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

enum class FetchResult { UPDATED, SKIPPED, NOT_FOUND }

/** Downloads SteamGridDB images into app storage and keeps one file per game and kind. */
class ArtworkStore(filesDir: File) {
    private val dir = File(filesDir, "art")

    suspend fun download(itemId: String, kind: Kind, url: String): String = withContext(Dispatchers.IO) {
        val hash = MessageDigest.getInstance("SHA-1").digest(itemId.toByteArray()).joinToString("") { "%02x".format(it) }
        val extension = url.substringBefore('?').substringAfterLast('.', "png").take(4)
        // The timestamp gives replaced art a new uri, so cached bitmaps are not reused.
        val target = File(dir, "$hash-${kind.name.lowercase()}-${System.currentTimeMillis()}.$extension")
        SteamGridDb.download(url, target)
        Uri.fromFile(target).toString()
    }

    /** Deletes a file this store created; art picked from elsewhere is left alone. */
    fun discard(uri: String?) {
        val path = uri?.let { Uri.parse(it) }?.takeIf { it.scheme == "file" }?.path ?: return
        val file = File(path)
        if (file.parentFile == dir) file.delete()
    }
}

fun Meta.art(kind: Kind) = when (kind) {
    Kind.GRID -> cover
    Kind.HERO -> hero
    Kind.ICON -> icon
    Kind.LOGO -> logo
    Kind.WIDE -> wide
}

fun Meta.withArt(kind: Kind, uri: String?) = when (kind) {
    Kind.GRID -> copy(cover = uri)
    Kind.HERO -> copy(hero = uri)
    Kind.ICON -> copy(icon = uri)
    Kind.LOGO -> copy(logo = uri)
    Kind.WIDE -> copy(wide = uri)
}
