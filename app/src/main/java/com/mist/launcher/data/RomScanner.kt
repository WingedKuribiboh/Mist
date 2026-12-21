package com.mist.launcher.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document

/**
 * Scans only the folders the user picked in Android's folder picker. Everything is read
 * through that grant, so Mist needs no storage permission of its own.
 */
object RomScanner {
    /** Extensions too generic to count unless the file sits in a platform folder. */
    private val weakExtensions = setOf("zip", "7z", "bin", "img", "gz", "md")
    private val skipDirs = setOf("media", "images", "covers", "boxart", "downloaded_media", "bios", "saves", "states")
    private val artDirs = listOf("media/covers", "media/box2dfront", "covers", "boxart", "images")
    private val artExtensions = setOf("png", "jpg", "jpeg", "webp")
    private const val MAX_DEPTH = 8

    private class Node(val id: String, val name: String, val isDir: Boolean)

    class Result(val roms: List<Rom>, val unavailable: List<String>)

    /**
     * Platform is decided by the closest parent folder named after a platform, then by an
     * extension only one platform claims. Ambiguous disc images land in Unsorted.
     */
    fun scan(context: Context, roots: List<String>, platforms: List<Platform>, known: List<Rom>): Result {
        val previous = known.associateBy { it.uri }
        val usable = platforms.filter { !it.builtIn }
        val byFolder = usable.flatMap { p -> p.folders.map { it to p } }.toMap()
        val byExtension = usable.flatMap { p -> p.extensions.map { it to p } }.groupBy({ it.first }, { it.second })
        val granted = context.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri.toString() }.toSet()
        val now = System.currentTimeMillis()
        val found = LinkedHashMap<String, Rom>()
        val unavailable = ArrayList<String>()

        for (root in roots) {
            val tree = Uri.parse(root)
            val rootId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull()
            val top = if (root in granted && rootId != null) children(context, tree, rootId) else null
            if (rootId == null || top == null) {
                unavailable += root
                continue
            }

            fun walk(entries: List<Node>, match: Platform?, depth: Int) {
                val files = entries.filter { !it.isDir && !it.name.startsWith(".") }
                val referenced = files.flatMap { references(context, tree, it) }.map { it.lowercase() }.toSet()
                val art by lazy { artIn(context, tree, entries) }
                for (file in files) {
                    if (file.name.lowercase() in referenced) continue
                    val ext = extension(file.name)
                    val candidates = byExtension[ext] ?: continue
                    val platform = when {
                        match != null -> if (ext in match.extensions) match.id else continue
                        ext in weakExtensions -> continue
                        candidates.size == 1 -> candidates[0].id
                        else -> PLATFORM_UNSORTED
                    }
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, file.id).toString()
                    val cover = art[file.name.substringBeforeLast('.').lowercase()]
                    found[uri] = Rom(uri, file.name, root, platform, previous[uri]?.added ?: now, cover)
                }
                if (depth >= MAX_DEPTH) return
                entries.filter { it.isDir && !it.name.startsWith(".") && it.name.lowercase() !in skipDirs }.forEach { dir ->
                    val inside = children(context, tree, dir.id) ?: return@forEach
                    walk(inside, byFolder[normalise(dir.name)] ?: match, depth + 1)
                }
            }

            val rootName = rootId.substringAfter(':').substringAfterLast('/')
            walk(top, byFolder[normalise(rootName)], 0)
        }
        return Result(found.values.toList(), unavailable)
    }

    private fun children(context: Context, tree: Uri, id: String): List<Node>? = runCatching {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        context.contentResolver.query(uri, columns, null, null, null)?.use { c ->
            buildList {
                while (c.moveToNext()) add(Node(c.getString(0), c.getString(1) ?: "", c.getString(2) == Document.MIME_TYPE_DIR))
            }
        }
    }.getOrNull()

    private fun extension(name: String) = name.substringAfterLast('.', "").lowercase()

    private fun normalise(name: String) = name.lowercase().filter { it.isLetterOrDigit() }

    /** File names listed by a cue/gdi/m3u, so only the sheet shows up as a game. */
    private fun references(context: Context, tree: Uri, sheet: Node): List<String> {
        val kind = extension(sheet.name)
        if (kind != "cue" && kind != "gdi" && kind != "m3u") return emptyList()
        return runCatching {
            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, sheet.id)
            val lines = context.contentResolver.openInputStream(uri)!!.bufferedReader().useLines { it.take(500).toList() }
            lines.mapNotNull { raw ->
                val line = raw.trim()
                val name = when (kind) {
                    "cue" -> if (line.startsWith("FILE", true)) line.substringAfter('"', "").substringBeforeLast('"') else null
                    "gdi" -> Regex("\"([^\"]+)\"|(\\S+\\.(?:bin|raw))", RegexOption.IGNORE_CASE).find(line)
                        ?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
                    else -> line.takeIf { !it.startsWith("#") }
                }
                name?.takeIf { it.isNotBlank() }?.substringAfterLast('/')
            }
        }.getOrDefault(emptyList())
    }

    /** Box art found beside the ROMs: base file name -> image uri. */
    private fun artIn(context: Context, tree: Uri, entries: List<Node>): Map<String, String> {
        val art = HashMap<String, String>()
        for (path in artDirs) {
            var level = entries
            var reached = true
            for (part in path.split('/')) {
                val dir = level.firstOrNull { it.isDir && it.name.equals(part, ignoreCase = true) }
                val inside = dir?.let { children(context, tree, it.id) }
                if (inside == null) {
                    reached = false
                    break
                }
                level = inside
            }
            if (!reached) continue
            level.filter { !it.isDir && extension(it.name) in artExtensions }.forEach {
                val base = it.name.substringBeforeLast('.').lowercase().removeSuffix("-image").removeSuffix("-thumb")
                art.putIfAbsent(base, DocumentsContract.buildDocumentUriUsingTree(tree, it.id).toString())
            }
        }
        return art
    }

    fun cleanTitle(fileName: String): String {
        val base = fileName.substringBeforeLast('.')
        return base.replace(Regex("\\s*[(\\[][^)\\]]*[)\\]]"), "").replace('_', ' ').trim().ifEmpty { base }
    }

    /** "Internal storage/roms" style label for a picked folder. */
    fun folderLabel(treeUri: String): String = runCatching {
        val id = DocumentsContract.getTreeDocumentId(Uri.parse(treeUri))
        val volume = id.substringBefore(':')
        (if (volume == "primary") "Internal storage" else "SD card $volume") + "/" + id.substringAfter(':')
    }.getOrDefault(treeUri)

    /**
     * The real path behind a document uri from internal or SD storage, for root to act on when the
     * Storage Access Framework itself refuses to (some providers accept a write grant but still
     * refuse to delete through it). Null for a document uri this guess does not fit.
     */
    fun realPath(uri: Uri): String? {
        if (uri.authority != "com.android.externalstorage.documents") return null
        val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
        val volume = id.substringBefore(':', "")
        val path = id.substringAfter(':', "")
        if (volume.isEmpty() || path.isEmpty()) return null
        val root = if (volume == "primary") "/storage/emulated/0" else "/storage/$volume"
        return "$root/$path"
    }
}
