package com.mist.launcher.data

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicLong

/**
 * JNI bridge into a vendored copy of RetroAchievements' own rcheevos library (src/main/cpp/rcheevos),
 * so every platform is hashed with RA's exact algorithm — including disc platforms (PS2, PSX...), which
 * read only the handful of sectors their scheme actually needs rather than the whole image. rcheevos
 * does its own file I/O through a swappable reader (see native-hash.c); the methods below are that
 * reader's Android side, backed by a real positioned read through ContentResolver — the SAF content://
 * URIs this app's ROMs live behind have no real path for rcheevos' own default (fopen-based) reader to
 * open.
 */
object NativeHash {
    init { System.loadLibrary("mistrcheevos") }

    private external fun nativeInit(bridge: Any)
    private external fun nativeHash(consoleId: Int, path: String): String?

    private lateinit var appContext: Context
    private var initialized = false

    private class OpenFile(val pfd: ParcelFileDescriptor, val channel: FileChannel)
    private val open = HashMap<Long, OpenFile>()
    private val nextHandle = AtomicLong(1)
    // The ROM [hash] itself was called with, so [openFile] can tell "the ROM" (a content:// URI) from a
    // sibling filename a multi-track .cue's own text references (rcheevos opens those by the plain name
    // it read out of the .cue, not a URI Mist could open directly).
    private var currentUri: Uri? = null

    fun initialize(context: Context) {
        if (initialized) return
        initialized = true
        appContext = context.applicationContext
        nativeInit(this)
    }

    /** RA's hash for [uri] on [consoleId] (RA's own numeric console id, from [RetroAchievements.consoleIdFor]),
     * or null if it couldn't be read or the console's algorithm found nothing to hash. */
    fun hash(consoleId: Int, uri: Uri): String? {
        currentUri = uri
        return try {
            nativeHash(consoleId, uri.toString())
        } finally {
            currentUri = null
        }
    }

    // Called from native-hash.c by name; kept from R8 renaming/stripping by proguard-rules.pro.

    @Suppress("unused")
    private fun openFile(path: String): Long {
        val uri = resolveUri(path) ?: return -1L
        return try {
            val pfd = appContext.contentResolver.openFileDescriptor(uri, "r") ?: return -1L
            val channel = ParcelFileDescriptor.AutoCloseInputStream(pfd).channel
            val handle = nextHandle.getAndIncrement()
            synchronized(open) { open[handle] = OpenFile(pfd, channel) }
            handle
        } catch (e: Exception) {
            -1L
        }
    }

    @Suppress("unused")
    private fun sizeOf(handle: Long): Long = synchronized(open) { open[handle] }?.channel?.size() ?: 0L

    @Suppress("unused")
    private fun readAt(handle: Long, position: Long, buffer: ByteArray, length: Int): Int {
        val channel = synchronized(open) { open[handle] }?.channel ?: return -1
        return try {
            val buf = ByteBuffer.wrap(buffer, 0, length)
            var total = 0
            while (total < length) {
                val n = channel.read(buf, position + total)
                if (n <= 0) break
                total += n
            }
            total
        } catch (e: Exception) {
            -1
        }
    }

    @Suppress("unused")
    private fun closeFile(handle: Long) {
        synchronized(open) { open.remove(handle) }?.pfd?.close()
    }

    private fun resolveUri(path: String): Uri? {
        val main = currentUri ?: return null
        if (path == main.toString()) return main
        return runCatching { siblingDocument(main, path) }.getOrNull()
    }

    /** A document named [name] next to [main] in its own parent folder — the SAF tree is derived from
     * [main] itself (its document id embeds the tree's), rather than needing the original root URI. */
    private fun siblingDocument(main: Uri, name: String): Uri? {
        val treeId = DocumentsContract.getTreeDocumentId(main)
        val tree = DocumentsContract.buildTreeDocumentUri(main.authority, treeId)
        val docId = DocumentsContract.getDocumentId(main)
        val parentId = docId.substringBeforeLast('/', missingDelimiterValue = "")
        if (parentId.isEmpty()) return null
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        return appContext.contentResolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == name) return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
            }
            null
        }
    }
}
