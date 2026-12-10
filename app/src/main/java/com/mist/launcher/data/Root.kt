package com.mist.launcher.data

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Root, asked for once through Magisk. With it Mist turns on the access it needs by itself and
 * installs store downloads without Android asking each time. Without it everything still works
 * through Android's own screens.
 */
object Root {
    private fun prefs(context: Context) = context.getSharedPreferences("mist_root", Context.MODE_PRIVATE)

    fun granted(context: Context) = prefs(context).getBoolean("granted", false)

    /** Whether the user has been offered it, so they are not asked again on every start. */
    fun offered(context: Context) = prefs(context).getBoolean("offered", false)

    fun markOffered(context: Context) = prefs(context).edit().putBoolean("offered", true).apply()

    /** Runs [command] as root, feeding it [input]; the exit code and what it printed. */
    private fun run(command: String, input: File? = null): Pair<Int, String> = try {
        val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        process.outputStream.use { out -> input?.inputStream()?.use { it.copyTo(out) } }
        val said = process.inputStream.bufferedReader().use { it.readText() }
        if (process.waitFor(120, TimeUnit.SECONDS)) process.exitValue() to said.trim() else -1 to "Timed out."
    } catch (e: Exception) {
        -1 to (e.message ?: "Root is not available.")
    }

    /**
     * Asks Magisk (it shows its own prompt the first time) and, if allowed, grants Mist usage
     * access, notification access and drawing over apps. Call off the main thread.
     */
    fun setUp(context: Context): Boolean {
        val (code, said) = run("id")
        val ok = code == 0 && "uid=0" in said
        prefs(context).edit().putBoolean("granted", ok).putBoolean("offered", true).apply()
        if (!ok) return false
        val mist = context.packageName
        run(
            listOf(
                "appops set $mist GET_USAGE_STATS allow",
                "appops set $mist SYSTEM_ALERT_WINDOW allow",
                "cmd notification allow_listener $mist/$mist.sidepanel.NotesService",
                // Only where Android and this build know them.
                "pm grant $mist android.permission.POST_NOTIFICATIONS 2>/dev/null",
                "pm grant $mist android.permission.BLUETOOTH_CONNECT 2>/dev/null",
                "true",
            ).joinToString("; "),
        )
        return true
    }

    /** Installs or updates from [apk] with no questions. Null on success, otherwise why not. */
    fun install(apk: File): String? {
        val (code, said) = run("pm install -r -S ${apk.length()}", apk)
        return if (code == 0 && "Success" in said) null else said.lineSequence().lastOrNull { it.isNotBlank() } ?: "Install failed."
    }
}
