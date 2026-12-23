package com.mist.launcher.data

import android.content.Context
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The two halves of Mist that live inside Android: the Magisk module that makes it the app switcher, and the
 * LSPosed (Vector) module, which is Mist's own APK, that draws the quick panel and gestures. Both are set up
 * with root. Everything here blocks, so call it off the main thread.
 */
object Modules {
    private const val ID = "mist_system"
    private const val CLI = "/data/adb/lspd/cli"
    private const val SWITCHER_PERMISSION = "android.permission.STATUS_BAR"

    /** One overlay per accent color, in each of normal and OLED; theme-sync.sh enables whichever matches. */
    private val THEME_OVERLAYS = listOf("5EE6D6", "66C0F4", "8BE36B", "C49BFF", "F2F5F8", "FF7A7A", "FF8AC9", "FFB066", "FFE066")
        .flatMap { c -> listOf("normal", "oled").map { "MistTheme_c${c}_$it.apk" } }

    /** The system module is built for this release of Android and no other. */
    val systemSupported get() = Build.VERSION.SDK_INT == 33

    data class State(
        val systemInstalled: Boolean,
        val systemDisabled: Boolean,
        val systemPending: Boolean,
        /** Whether Android really did give Mist the switcher, which only the system module can do. */
        val systemActive: Boolean,
        val framework: Boolean,
        val enabled: Boolean,
        val scoped: Boolean,
        val needsRestart: Boolean,
    )

    /** What Mist must be able to reach inside; the old launcher only where there is one. */
    private fun scope(context: Context) = listOfNotNull(
        "system",
        "com.android.systemui",
        "com.android.launcher3".takeIf { runCatching { context.packageManager.getPackageInfo(it, 0) }.isSuccess },
    )

    private fun prefs(context: Context) = context.getSharedPreferences("mist_modules", Context.MODE_PRIVATE)

    private fun boot(context: Context) = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    private fun data(said: String, marker: String): List<JSONObject> = runCatching {
        val part = said.substringAfter("##$marker").substringBefore("##")
        val array = JSONObject(part.substring(part.indexOf('{'), part.lastIndexOf('}') + 1)).getJSONArray("data")
        List(array.length()) { array.getJSONObject(it) }
    }.getOrDefault(emptyList())

    /** Null without root. */
    fun state(context: Context): State? {
        val mist = context.packageName
        val (code, said) = Root.shell(
            """
            d=/data/adb/modules/$ID
            [ -f ${'$'}d/module.prop ] && echo has=installed
            [ -f ${'$'}d/disable ] && echo has=disabled
            { [ -f ${'$'}d/update ] || [ -d /data/adb/modules_update/$ID ]; } && echo has=pending
            if [ -x $CLI ]; then
              echo has=framework
              echo '##modules'; $CLI --json modules ls
              echo '##scope'; $CLI --json scope ls $mist
            fi
            true
            """.trimIndent(),
        )
        if (code != 0) return null
        fun has(what: String) = said.lineSequence().any { it == "has=$what" }
        val reached = data(said, "scope").map { it.optString("APP_PACKAGE") }
        val pending = has("pending")
        return State(
            systemInstalled = has("installed") || pending,
            systemDisabled = has("disabled"),
            systemPending = pending,
            systemActive = context.checkSelfPermission(SWITCHER_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED,
            framework = has("framework"),
            enabled = data(said, "modules").any { it.optString("PACKAGE") == mist && it.optString("STATUS") == "enabled" },
            scoped = reached.containsAll(scope(context)),
            needsRestart = prefs(context).getInt("hooksChangedAtBoot", -1) == boot(context),
        )
    }

    /** Hooks load at boot and nothing says whether they have, so remember when they were changed. */
    private fun hooksChanged(context: Context) = prefs(context).edit().putInt("hooksChangedAtBoot", boot(context)).apply()

    /** The module as Magisk takes it: the files shipped inside Mist, and Mist itself as the system app. */
    private fun pack(context: Context): File {
        val zip = File(context.cacheDir, "mist-system.zip")
        ZipOutputStream(zip.outputStream().buffered()).use { out ->
            fun add(name: String, from: java.io.InputStream) {
                out.putNextEntry(ZipEntry(name))
                from.use { it.copyTo(out) }
                out.closeEntry()
            }
            listOf(
                "module.prop",
                "post-fs-data.sh",
                "service.sh",
                "lights.sh",
                "bootanim-sync.sh",
                "theme-sync.sh",
                "changed.sh",
                "system/system_ext/etc/permissions/privapp-permissions-mist.xml",
                "system/product/overlay/MistRecentsOverlay.apk",
                "system/product/overlay/RoundedCornersOverlay.apk",
                "system/product/overlay/RoundedCornersSystemUI.apk",
                "system/product/overlay/ScreenFadeOverlay.apk",
                "system/product/media/bootanimation.zip",
                "system/usr/idc/Vendor_2022_Product_3002.idc",
            ).plus(THEME_OVERLAYS.map { "system/product/overlay/$it" }).forEach { add(it, context.assets.open(it)) }
            add("system/system_ext/priv-app/Mist/Mist.apk", File(context.applicationInfo.sourceDir).inputStream())
        }
        return zip
    }

    /** Null on success, otherwise why not. It takes effect at the next restart. */
    fun installSystem(context: Context): String? {
        if (!systemSupported) return "The system module is only built for Android 13."
        val zip = runCatching { pack(context) }.getOrElse { return "Could not build the module: ${it.message}" }
        val (code, said) = Root.shell("magisk --install-module '${zip.absolutePath}'")
        zip.delete()
        if (code != 0) return said.lineSequence().lastOrNull { it.isNotBlank() } ?: "Magisk refused the module."
        return null
    }

    /** Turns Mist on in LSPosed and lets it into the parts of Android it changes. Null on success. */
    fun enableHooks(context: Context): String? {
        val mist = context.packageName
        val targets = scope(context).joinToString(" ") { "$it/0" }
        val (code, said) = Root.shell("$CLI modules enable $mist && $CLI scope add $mist $targets")
        if (code != 0) return said.lineSequence().lastOrNull { it.isNotBlank() } ?: "LSPosed refused."
        hooksChanged(context)
        return null
    }

    fun restart() {
        Root.shell("svc power reboot || reboot")
    }

    /** The two overlay packages that round the screen's corners, shipped inside the system module itself. */
    private val ROUNDED_CORNERS_OVERLAYS = listOf(
        "io.github.wingedkuribiboh.roundedcorners.overlay",
        "io.github.wingedkuribiboh.roundedcorners.systemui",
    )

    /**
     * Whether Android has both overlays turned on; null without root. `cmd overlay list`'s summary
     * leaves the one targeting "android" itself out of its grouped view even while it is genuinely
     * active, so this reads `dumpsys overlay`'s own per-package state instead, which does not.
     */
    fun roundedCornersEnabled(context: Context): Boolean? {
        val (code, said) = Root.shell("dumpsys overlay")
        if (code != 0) return null
        return ROUNDED_CORNERS_OVERLAYS.all { pkg ->
            val block = said.substringAfter("$pkg:0 {", "").substringBefore("}")
            block.isNotEmpty() && block.lineSequence().any { it.trim().startsWith("mIsEnabled") && it.contains("true") }
        }
    }

    /**
     * Turns the rounded-corners overlays on or off with Android's own overlay manager: they ride
     * inside the system module, installed the same time as the rest of it, so there is nothing to
     * install or remove here, only to enable or disable. Dynamic overlays, not static ones (Android
     * refuses "enable" and "disable" on a static one at runtime, with "cannot enable immutable
     * overlay packages in runtime"), so this takes effect once SystemUI restarts, with no device
     * restart needed.
     */
    fun setRoundedCorners(on: Boolean): String? {
        val verb = if (on) "enable" else "disable"
        val (code, said) = Root.shell(ROUNDED_CORNERS_OVERLAYS.joinToString(" && ") { "cmd overlay $verb $it" })
        return if (code == 0) null else said.lineSequence().lastOrNull { it.isNotBlank() } ?: "Android would not change that."
    }
}
