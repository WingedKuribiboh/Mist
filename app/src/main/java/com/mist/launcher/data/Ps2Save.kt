package com.mist.launcher.data

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * PS2 saves don't fit the save-sync scheme every other platform uses (one file, named after the ROM, under
 * [com.mist.launcher.data.Settings.savesFolder]): a PS2 memory card is a single shared image holding every
 * game's save together, with nothing in it named after a ROM file. ARMSX2 (and PCSX2 upstream, which it's
 * built on) offers a "folder" memory card instead — a real directory it treats as the card, with one real
 * subdirectory per game's save, named however the game itself named its own save directory on a real card
 * (by convention starting with the game's own serial, e.g. "BASLUS-20312..."). That directory is pointed to
 * by [com.mist.launcher.data.Settings.ps2MemcardFolder], set directly to the emulator's own folder card
 * rather than anything Mist creates.
 *
 * To sync one game's save through RomM's own per-ROM save API, the matching subdirectory (serial matched
 * against the ROM's own SYSTEM.CNF, not its file name) is zipped whole — metadata files the emulator keeps
 * alongside the save data included — and the zip is what's actually uploaded/downloaded, named after the
 * original folder so the exact name can be restored.
 */
object Ps2Save {
    private const val SECTOR = 2048

    class LocalSaveFolder(val doc: Uri, val name: String, val modified: Long)

    private class Child(val doc: Uri, val name: String, val isDir: Boolean, val modified: Long)

    /**
     * The game's own PS2 serial (e.g. "SLUS-20312"), read out of its ISO's SYSTEM.CNF \u2014 the same thing
     * the disc itself boots by, so this works regardless of how the ROM file happens to be named. Only a
     * plain ISO9660 image (2048-byte sectors) is understood; a multi-track .bin/.cue dump returns null.
     */
    fun serialFor(context: Context, uri: Uri): String? = runCatching {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return@runCatching null
        ParcelFileDescriptor.AutoCloseInputStream(pfd).use { stream ->
            val channel = stream.channel
            val sector = ByteArray(SECTOR)
            fun readSector(lba: Long, into: ByteArray = sector): ByteArray {
                val buf = ByteBuffer.wrap(into)
                var total = 0
                while (total < into.size) {
                    val n = channel.read(buf, lba * SECTOR + total)
                    if (n <= 0) break
                    total += n
                }
                return into
            }

            readSector(16) // the Primary Volume Descriptor
            if (String(sector, 1, 5, Charsets.US_ASCII) != "CD001") return@use null
            val rootLba = leUInt32(sector, 156 + 2)
            val rootLen = leUInt32(sector, 156 + 10)

            var cnfLba = -1L
            var cnfLen = 0L
            val dirSectors = ((rootLen + SECTOR - 1) / SECTOR).toInt().coerceAtLeast(1)
            outer@ for (i in 0 until dirSectors) {
                readSector(rootLba + i)
                var pos = 0
                while (pos < SECTOR) {
                    val len = sector[pos].toInt() and 0xFF
                    if (len == 0) break
                    val idLen = sector[pos + 32].toInt() and 0xFF
                    if (pos + 33 + idLen > SECTOR) break
                    val name = String(sector, pos + 33, idLen, Charsets.US_ASCII)
                    if (name.substringBefore(';').equals("SYSTEM.CNF", ignoreCase = true)) {
                        cnfLba = leUInt32(sector, pos + 2)
                        cnfLen = leUInt32(sector, pos + 10)
                        break@outer
                    }
                    pos += len
                }
            }
            if (cnfLba < 0) return@use null

            val text = readSector(cnfLba, ByteArray(minOf(cnfLen, SECTOR.toLong()).toInt())).toString(Charsets.US_ASCII)
            val boot = Regex("""BOOT2?\s*=\s*cdrom0?:?\\?([A-Za-z]{4}[_-]\d{3}\.\d{2})""", RegexOption.IGNORE_CASE).find(text)
                ?: return@use null
            normalizeSerial(boot.groupValues[1])
        }
    }.getOrNull()

    /** "SLUS_200.01" (the 8.3 form a PS2 executable's name is stuck with) to "SLUS-20001" (the serial every
     * compatibility list, and the real memory card's own save-folder names, actually use). */
    private fun normalizeSerial(raw: String) = raw.uppercase().replace('_', '-').replace(".", "")

    private fun leUInt32(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFF) or ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 16) or ((bytes[offset + 3].toLong() and 0xFF) shl 24)

    private fun listChildren(context: Context, tree: Uri, parent: Uri): List<Child> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent))
        val out = mutableListOf<Child>()
        context.contentResolver.query(
            children,
            arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_LAST_MODIFIED),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                out.add(
                    Child(
                        DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)),
                        c.getString(1), c.getString(2) == Document.MIME_TYPE_DIR, c.getLong(3),
                    ),
                )
            }
        }
        return out
    }

    /** The memory card folder's own subdirectory for [serial] \u2014 a real PS2 save folder always carries the
     * game's serial somewhere in its own name \u2014 or null if this game has no save on the card yet. */
    fun findSaveFolder(context: Context, tree: Uri, serial: String): LocalSaveFolder? {
        val rootDoc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val match = listChildren(context, tree, rootDoc).firstOrNull { it.isDir && it.name.contains(serial, ignoreCase = true) }
            ?: return null
        return LocalSaveFolder(match.doc, match.name, latestModified(context, tree, match.doc))
    }

    /** The newest modification time across every file under [folder], recursively, so a local save can be
     * told apart from a stale one when deciding which side of a sync is newer. */
    fun latestModified(context: Context, tree: Uri, folder: Uri): Long {
        var max = 0L
        fun walk(dir: Uri) {
            for (child in listChildren(context, tree, dir)) {
                if (child.isDir) walk(child.doc) else if (child.modified > max) max = child.modified
            }
        }
        walk(folder)
        return max
    }

    /** Zips [folder]'s whole contents, recursively \u2014 the emulator's own "_pcsx2_meta" bookkeeping files
     * included, since those are needed to rebuild the save correctly \u2014 into one file RomM can hold. */
    fun zip(context: Context, tree: Uri, folder: Uri): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip -> addToZip(context, tree, folder, "", zip) }
        return bytes.toByteArray()
    }

    private fun addToZip(context: Context, tree: Uri, dir: Uri, prefix: String, zip: ZipOutputStream) {
        for (child in listChildren(context, tree, dir)) {
            val path = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
            if (child.isDir) {
                addToZip(context, tree, child.doc, path, zip)
            } else {
                zip.putNextEntry(ZipEntry(path))
                context.contentResolver.openInputStream(child.doc)?.use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /** Replaces (or creates) [folderName] under the memory card folder [tree] with the contents of
     * [zipBytes], deleting whatever [existing] folder was there first. */
    fun unzip(context: Context, tree: Uri, zipBytes: ByteArray, existing: Uri?, folderName: String) {
        existing?.let { runCatching { DocumentsContract.deleteDocument(context.contentResolver, it) } }
        val rootDoc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val folder = DocumentsContract.createDocument(context.contentResolver, rootDoc, Document.MIME_TYPE_DIR, folderName)
            ?: error("Can't write to the PS2 memory card folder. Remove it and add it again in Settings.")
        val dirs = HashMap<String, Uri>().apply { put("", folder) }
        fun dirFor(path: String): Uri = dirs.getOrPut(path) {
            val parent = dirFor(path.substringBeforeLast('/', ""))
            DocumentsContract.createDocument(context.contentResolver, parent, Document.MIME_TYPE_DIR, path.substringAfterLast('/'))
                ?: error("Can't recreate $path in the PS2 memory card folder.")
        }
        ZipInputStream(zipBytes.inputStream()).use { zin ->
            var entry = zin.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val parent = dirFor(entry.name.substringBeforeLast('/', ""))
                    val name = entry.name.substringAfterLast('/')
                    val target = DocumentsContract.createDocument(context.contentResolver, parent, "application/octet-stream", name)
                        ?: error("Can't write ${entry.name} into the PS2 memory card folder.")
                    context.contentResolver.openOutputStream(target)!!.use { out -> zin.copyTo(out) }
                }
                zin.closeEntry()
                entry = zin.nextEntry
            }
        }
    }
}
