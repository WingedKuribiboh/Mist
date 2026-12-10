package com.mist.launcher

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import com.mist.launcher.data.Meta
import com.mist.launcher.data.SteamGridDb
import com.mist.launcher.data.SteamGridDb.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

enum class FetchResult { UPDATED, SKIPPED, NOT_FOUND }

/** Downloads SteamGridDB images, into Mist's own storage or a folder the user chose, one file per game and kind. */
class ArtworkStore(private val context: Context) {
    private val dir = File(context.filesDir, "art")
    /** The names this store gives its files; only those are ever moved or deleted. */
    private val ownName = Regex("[0-9a-f]{40}-(grid|hero|icon|logo|wide)-[0-9]+( \\([0-9]+\\))?\\.[A-Za-z0-9]+")

    suspend fun download(itemId: String, kind: Kind, url: String, folder: String): String = withContext(Dispatchers.IO) {
        val hash = MessageDigest.getInstance("SHA-1").digest(itemId.toByteArray()).joinToString("") { "%02x".format(it) }
        val extension = url.substringBefore('?').substringAfterLast('.', "png").take(4)
        // The timestamp gives replaced art a new uri, so cached bitmaps are not reused.
        val target = File(dir, "$hash-${kind.name.lowercase()}-${System.currentTimeMillis()}.$extension")
        SteamGridDb.download(url, target)
        val own = Uri.fromFile(target).toString()
        // A folder that has gone (a removed card, say) leaves the picture inside Mist.
        if (folder.isEmpty()) own else move(own, folder) ?: own
    }

    /** Saves a picture Mist drew itself; the 0 before the time marks it, so real art may replace it. */
    suspend fun keep(itemId: String, kind: Kind, bitmap: Bitmap, folder: String): String = withContext(Dispatchers.IO) {
        val hash = MessageDigest.getInstance("SHA-1").digest(itemId.toByteArray()).joinToString("") { "%02x".format(it) }
        // Icons and logos keep their transparency.
        val clear = kind == Kind.ICON || kind == Kind.LOGO
        val target = File(dir, "$hash-${kind.name.lowercase()}-0${System.currentTimeMillis()}.${if (clear) "png" else "jpg"}")
        dir.mkdirs()
        target.outputStream().use { bitmap.compress(if (clear) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, it) }
        val own = Uri.fromFile(target).toString()
        if (folder.isEmpty()) own else move(own, folder) ?: own
    }

    fun isDrawn(uri: String?): Boolean =
        uri != null && name(Uri.parse(uri))?.matches(Regex("[0-9a-f]{40}-[a-z]+-0[0-9]+.*")) == true

    private fun name(uri: Uri): String? = when (uri.scheme) {
        "file" -> uri.path?.let { File(it).name }
        else -> runCatching { DocumentsContract.getDocumentId(uri).substringAfterLast('/').substringAfterLast(':') }.getOrNull()
    }

    /** Whether this store created the picture; art picked from elsewhere is left alone. */
    private fun ours(uri: Uri): Boolean {
        if (name(uri)?.matches(ownName) != true) return false
        return uri.scheme != "file" || uri.path?.let { File(it).parentFile } == dir
    }

    /** Moves one of this store's pictures to [folder] (empty: back inside Mist). Null if it stays where it is. */
    fun move(from: String, folder: String): String? = runCatching {
        val source = Uri.parse(from)
        if (!ours(source)) return null
        val name = name(source) ?: return null
        val resolver = context.contentResolver
        val target = if (folder.isEmpty()) {
            if (source.scheme == "file") return null
            dir.mkdirs()
            Uri.fromFile(File(dir, name))
        } else {
            val tree = Uri.parse(folder)
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            if (source.scheme != "file" && from.startsWith("$folder/document/")) return null
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.')) ?: "application/octet-stream"
            DocumentsContract.createDocument(resolver, parent, mime, name) ?: return null
        }
        val output = if (target.scheme == "file") File(target.path!!).outputStream() else resolver.openOutputStream(target)!!
        output.use { out -> resolver.openInputStream(source)!!.use { it.copyTo(out) } }
        discard(from)
        target.toString()
    }.getOrNull()

    fun discard(uri: String?) {
        val parsed = uri?.let { Uri.parse(it) } ?: return
        if (!ours(parsed)) return
        runCatching {
            if (parsed.scheme == "file") File(parsed.path!!).delete()
            else DocumentsContract.deleteDocument(context.contentResolver, parsed)
        }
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
