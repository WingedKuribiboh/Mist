package com.mist.launcher.data

import java.io.File
import java.security.MessageDigest

/**
 * What the Store has already fetched, kept on the phone so a page can be shown at once and then
 * refreshed. It lives in Mist's cache folder, which Android may empty when space runs short.
 */
class StoreCache(private val root: File) {
    private fun file(folder: String, key: String): File {
        val name = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(File(root, folder), name)
    }

    fun read(folder: String, key: String): ByteArray? = runCatching { file(folder, key).takeIf { it.isFile }?.readBytes() }.getOrNull()

    /** How long ago, in milliseconds, it was saved; null if it was not. */
    fun age(folder: String, key: String): Long? =
        file(folder, key).takeIf { it.isFile }?.let { System.currentTimeMillis() - it.lastModified() }

    /** Failing to save is not an error: the next visit fetches it again. */
    fun write(folder: String, key: String, bytes: ByteArray) {
        runCatching {
            val target = file(folder, key)
            target.parentFile?.mkdirs()
            // Written aside first, so a half-written file is never read back.
            val part = File.createTempFile("save", ".part", target.parentFile)
            part.writeBytes(bytes)
            if (!part.renameTo(target)) part.delete()
        }
    }

    /** Removes the oldest files once the whole is over [limit] bytes. */
    fun trim(limit: Long = 150L * 1024 * 1024) {
        var total = 0L
        for (file in root.walk().filter { it.isFile }.sortedByDescending { it.lastModified() }.toList()) {
            total += file.length()
            if (total > limit) file.delete()
        }
    }
}
