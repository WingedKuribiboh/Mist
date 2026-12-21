package com.mist.launcher.data

import android.content.Context
import android.os.IBinder
import android.os.Parcel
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

    /** Whether there is a su to ask at all. */
    fun available() = (System.getenv("PATH").orEmpty().split(':') + listOf("/system/bin", "/system/xbin", "/sbin", "/debug_ramdisk"))
        .any { it.isNotEmpty() && File(it, "su").exists() }

    /**
     * A manufacturer debug service some handhelds leave reachable ("PServerBinder"), which runs one shell
     * command as root with no Magisk prompt and no su. Mist turns to it only when there is no su at all,
     * the same way O2P Tweaks (github.com/FeralAI/o2ptweaks.app) does for that family of devices. It has
     * no way to feed a command its own input, so it never stands in for the APK-install path below.
     */
    private object TempRoot {
        private val binder: IBinder? = runCatching {
            val manager = Class.forName("android.os.ServiceManager")
            manager.getDeclaredMethod("getService", String::class.java).invoke(null, "PServerBinder") as IBinder?
        }.getOrNull()

        val available get() = binder != null

        fun run(command: String): Pair<Int, String> {
            val b = binder ?: return -1 to "Not available."
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeStringArray(arrayOf(command, "1"))
                b.transact(0, data, reply, 0)
                0 to (reply.createByteArray()?.toString(Charsets.UTF_8)?.trim().orEmpty())
            } catch (e: Exception) {
                -1 to (e.message ?: "The device refused that command.")
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    /** True on the few devices with no su but a reachable [TempRoot], where setup can still ask for root. */
    fun tempRootAvailable() = TempRoot.available

    /** Runs [command] as root, feeding it [input]; the exit code and what it printed. */
    private fun run(command: String, input: File? = null): Pair<Int, String> {
        if (input == null && !available() && TempRoot.available) return TempRoot.run(command)
        return try {
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            // Read alongside, so that a prompt nobody answers cannot hold this up for good.
            var said = ""
            val reader = kotlin.concurrent.thread { said = runCatching { process.inputStream.bufferedReader().readText() }.getOrDefault("") }
            process.outputStream.use { out -> input?.inputStream()?.use { it.copyTo(out) } }
            if (process.waitFor(120, TimeUnit.SECONDS)) {
                reader.join(5000)
                process.exitValue() to said.trim()
            } else {
                process.destroy()
                -1 to "Timed out."
            }
        } catch (e: Exception) {
            -1 to (e.message ?: "Root is not available.")
        }
    }

    /** For the other parts of setup; only once root has been allowed, so that nothing prompts by surprise. */
    fun shell(command: String): Pair<Int, String> = run(command)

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

    /** Installs or updates from [apk] with no questions. Needs real su: [TempRoot] cannot carry its bytes. Null on success. */
    fun install(apk: File): String? {
        val (code, said) = run("pm install -r -S ${apk.length()}", apk)
        return if (code == 0 && "Success" in said) null else said.lineSequence().lastOrNull { it.isNotBlank() } ?: "Install failed."
    }
}
