package com.mist.launcher.data

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract

/**
 * Launch specs:
 *   ra:<core>      RetroArch with a libretro core
 *   emu:<id>       a known standalone emulator
 *   view:<package> any app that can open the file
 */
object Emulators {
    class Standalone(
        val id: String,
        val name: String,
        val pkg: String,
        val activity: String,
        val action: String = Intent.ACTION_VIEW,
        /** Extra that carries the ROM uri; null means it goes in the intent data. */
        val extra: String? = null,
    )

    val standalone = listOf(
        Standalone("ppsspp", "PPSSPP", "org.ppsspp.ppsspp", "org.ppsspp.ppsspp.PpssppActivity"),
        Standalone("ppssppgold", "PPSSPP Gold", "org.ppsspp.ppssppgold", "org.ppsspp.ppsspp.PpssppActivity"),
        Standalone("dolphin", "Dolphin", "org.dolphinemu.dolphinemu", "org.dolphinemu.dolphinemu.ui.main.MainActivity", Intent.ACTION_MAIN, "AutoStartFile"),
        Standalone("duckstation", "DuckStation", "com.github.stenzek.duckstation", "com.github.stenzek.duckstation.EmulationActivity", Intent.ACTION_MAIN, "bootPath"),
        Standalone("nethersx2", "NetherSX2 / AetherSX2", "xyz.aethersx2.android", "xyz.aethersx2.android.EmulationActivity", Intent.ACTION_MAIN, "bootPath"),
        Standalone("melonds", "melonDS", "me.magnum.melonds", "me.magnum.melonds.ui.emulator.EmulatorActivity", "me.magnum.melonds.LAUNCH_ROM", "uri"),
        Standalone("drastic", "DraStic", "com.dsemu.drastic", "com.dsemu.drastic.DraSticActivity"),
        Standalone("m64plus", "M64Plus FZ", "org.mupen64plusae.v3.fzurita", "paulscode.android.mupen64plusae.SplashActivity"),
        Standalone("azahar", "Azahar", "org.azahar_emu.azahar", "org.citra.citra_emu.activities.EmulationActivity"),
        Standalone("lime3ds", "Lime3DS", "io.github.lime3ds.android", "org.citra.citra_emu.activities.EmulationActivity"),
        Standalone("citra", "Citra", "org.citra.citra_emu", "org.citra.citra_emu.activities.EmulationActivity"),
        Standalone("flycast", "Flycast", "com.flycast.emulator", "com.flycast.emulator.MainActivity"),
        Standalone("pokedaisy", "PokeDaisy", "com.pokedaisy.app", "com.pokedaisy.app.LibraryActivity"),
    )

    const val POKEDAISY = "emu:pokedaisy"

    /** The ROM types PokeDaisy registers for. */
    fun pokeDaisyOpens(fileName: String) = fileName.substringAfterLast('.').lowercase() in setOf("gb", "gbc", "gba", "nds")

    fun looksLikePokemon(name: String) = Regex("pok[e\u00e9]mon", RegexOption.IGNORE_CASE).containsMatchIn(name)

    val retroArchPackages = listOf("com.retroarch.aarch64", "com.retroarch", "com.retroarch.ra32")

    val allPackages: Set<String> = (standalone.map { it.pkg } + retroArchPackages).toSet()

    val commonCores = listOf(
        "fceumm", "nestopia", "snes9x", "gambatte", "mgba", "mupen64plus_next_gles3", "melonds",
        "pcsx_rearmed", "swanstation", "ppsspp", "genesis_plus_gx", "yabasanshiro", "mednafen_saturn",
        "flycast", "mednafen_pce_fast", "fbneo", "mame2003_plus",
    )

    fun describe(spec: String, appLabel: (String) -> String?): String {
        val value = spec.substringAfter(':')
        return when (spec.substringBefore(':')) {
            "ra" -> "RetroArch ($value)"
            "emu" -> standalone.firstOrNull { it.id == value }?.name ?: value
            "view" -> appLabel(value) ?: value
            else -> "Automatic"
        }
    }

    private fun isInstalled(context: Context, pkg: String) =
        context.packageManager.getLaunchIntentForPackage(pkg) != null

    /** Which installed package a launch would actually open, so the menu can tell if it is still the one on screen. */
    fun resolvePackage(context: Context, specs: String): String? {
        val list = specs.split(',').filter { it.isNotBlank() }
        return list.firstNotNullOfOrNull { packageFor(context, it) }
    }

    private fun packageFor(context: Context, spec: String): String? {
        val value = spec.substringAfter(':')
        val pkg = when (spec.substringBefore(':')) {
            "ra" -> retroArchPackages.firstOrNull { isInstalled(context, it) }
            "emu" -> standalone.firstOrNull { it.id == value }?.pkg
            "view" -> value
            else -> null
        }
        return pkg?.takeIf { isInstalled(context, it) }
    }

    private fun exists(context: Context, uri: Uri) = runCatching {
        context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)
            ?.use { it.count > 0 } == true
    }.getOrDefault(false)

    /** Returns null on success, otherwise a message for the user. */
    fun launch(context: Context, rom: String, specs: String): String? {
        val uri = Uri.parse(rom)
        if (!exists(context, uri)) return "File not found. Rescan your library."
        val list = specs.split(',').filter { it.isNotBlank() }
        if (list.isEmpty()) return "No emulator set. Press Y to choose one."
        val spec = list.firstOrNull { packageFor(context, it) != null }
            ?: return "Not installed: " + list.joinToString(" or ") { describe(it) { null } }
        val pkg = packageFor(context, spec)!!
        val value = spec.substringAfter(':')
        return try {
            val intent = when (spec.substringBefore(':')) {
                // RetroArch only takes a plain path and reads it with its own storage access.
                "ra" -> retroArch(pkg, value, filePath(uri) ?: return "RetroArch needs ROMs on internal storage or an SD card.")
                "emu" -> {
                    val e = standalone.first { it.id == value }
                    Intent(e.action).setComponent(ComponentName(pkg, e.activity)).also {
                        if (e.extra == null) it.setDataAndType(uri, "application/octet-stream")
                        else it.putExtra(e.extra, uri.toString())
                        share(it, uri)
                    }
                }
                else -> share(Intent(Intent.ACTION_VIEW).setPackage(pkg).setDataAndType(uri, "application/octet-stream"), uri)
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            com.mist.launcher.LaunchOrigin.start(context, intent)
            null
        } catch (e: Exception) {
            "Could not launch ${describe(spec) { null }}: ${e.javaClass.simpleName}"
        }
    }

    /** Passes read access to this one ROM on to the emulator. */
    private fun share(intent: Intent, uri: Uri): Intent {
        intent.clipData = ClipData.newRawUri("rom", uri)
        return intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    private fun filePath(uri: Uri): String? {
        if (uri.authority != "com.android.externalstorage.documents") return null
        val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
        val relative = id.substringAfter(':')
        return when (val volume = id.substringBefore(':')) {
            "primary" -> "/storage/emulated/0/$relative"
            "home" -> "/storage/emulated/0/Documents/$relative"
            else -> "/storage/$volume/$relative"
        }
    }

    private fun retroArch(pkg: String, core: String, path: String) = Intent(Intent.ACTION_MAIN)
        .setComponent(ComponentName(pkg, "com.retroarch.browser.retroactivity.RetroActivityFuture"))
        .putExtra("ROM", path)
        .putExtra("LIBRETRO", "/data/data/$pkg/cores/${core}_libretro_android.so")
        .putExtra("CONFIGFILE", "/storage/emulated/0/Android/data/$pkg/files/retroarch.cfg")
}
