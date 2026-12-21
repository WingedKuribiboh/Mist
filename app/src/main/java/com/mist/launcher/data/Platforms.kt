package com.mist.launcher.data

/** Logo-inspired lettering, drawn with system fonts. */
enum class LogoFont(val key: String, val label: String) {
    PLAIN("plain", "Plain"),
    BLOCK("block", "Heavy block"),
    BLOCK_ITALIC("block_italic", "Heavy italic"),
    WIDE("wide", "Wide spaced"),
    ROUND("round", "Rounded"),
    CONDENSED("condensed", "Condensed"),
    RETRO("retro", "Retro mono");

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key } ?: PLAIN
    }
}

private fun p(
    id: String, name: String, short: String, color: Long, ext: String, folders: String, launch: String,
    wordmark: String, font: LogoFont,
) = Platform(id, name, short, color, splitList(ext), splitList(folders), launch, wordmark = wordmark, font = font.key)

fun splitList(s: String): List<String> =
    s.split(',', ' ').map { it.trim().trimStart('.').lowercase() }.filter { it.isNotEmpty() }.distinct()

/**
 * Each platform's colour follows the console's own branding. Grouped by family (Nintendo, Sony, Sega, SNK,
 * Microsoft, Atari, then everything else), so the list reads the same way in every menu that shows it:
 * all of one maker's systems together, not scattered in whatever order they were added to Mist.
 */
val DefaultPlatforms: List<Platform> = listOf(
    Platform(PLATFORM_ANDROID, "Android", "AND", 0xFF3DDC84, wordmark = "Android", font = LogoFont.ROUND.key),
    Platform(PLATFORM_APPS, "Apps", "APP", 0xFF5C7C99, wordmark = "Apps", font = LogoFont.PLAIN.key),
    Platform(PLATFORM_STEAM, "Steam", "STM", 0xFF1B2838, wordmark = "STEAM", font = LogoFont.BLOCK.key),
    // Nintendo.
    p("nes", "Nintendo Entertainment System", "NES", 0xFFE60012, "nes,fds,unf,zip,7z", "nes,famicom,fds", "ra:fceumm,ra:nestopia", "NES", LogoFont.BLOCK),
    p("snes", "Super Nintendo", "SNES", 0xFF6B4C9A, "sfc,smc,zip,7z", "snes,sfc,superfamicom", "ra:snes9x", "SUPER NES", LogoFont.BLOCK_ITALIC),
    p("gb", "Game Boy", "GB", 0xFF8BAC0F, "gb,zip,7z", "gb,gameboy", "ra:gambatte", "GAME BOY", LogoFont.BLOCK_ITALIC),
    p("gbc", "Game Boy Color", "GBC", 0xFF1FA39A, "gbc,zip,7z", "gbc,gameboycolor", "ra:gambatte", "GAME BOY COLOR", LogoFont.BLOCK_ITALIC),
    p("gba", "Game Boy Advance", "GBA", 0xFF5B3FA8, "gba,zip,7z", "gba,gameboyadvance", "ra:mgba", "GAME BOY ADVANCE", LogoFont.BLOCK_ITALIC),
    p("n64", "Nintendo 64", "N64", 0xFF0A8F3C, "n64,z64,v64,zip,7z", "n64,nintendo64", "emu:m64plus,ra:mupen64plus_next_gles3", "NINTENDO 64", LogoFont.BLOCK),
    p("nds", "Nintendo DS", "NDS", 0xFF9AA3AD, "nds,zip,7z", "nds,ds,nintendods", "emu:melonds,emu:drastic,ra:melonds", "Nintendo DS", LogoFont.CONDENSED),
    p("3ds", "Nintendo 3DS", "3DS", 0xFFCE181E, "3ds,cci,cxi,3dsx", "3ds,n3ds,nintendo3ds", "emu:azahar,emu:lime3ds,emu:citra", "NINTENDO 3DS", LogoFont.BLOCK),
    p("gc", "GameCube", "GC", 0xFF6459C4, "iso,gcm,gcz,rvz,ciso,m3u", "gc,gamecube,ngc", "emu:dolphin", "GAMECUBE", LogoFont.WIDE),
    p("wii", "Wii", "WII", 0xFF00A2DF, "iso,wbfs,rvz,gcz,wad", "wii", "emu:dolphin", "Wii", LogoFont.ROUND),
    p("switch", "Nintendo Switch", "SWI", 0xFFE60012, "nsp,xci", "switch,nx,nintendoswitch", "", "Switch", LogoFont.CONDENSED),
    p("wiiu", "Wii U", "WIIU", 0xFF009AC7, "wux,wud,rpx", "wiiu", "", "Wii U", LogoFont.ROUND),
    p("virtualboy", "Virtual Boy", "VB", 0xFFC8102E, "vb", "virtualboy,vb", "", "VIRTUAL BOY", LogoFont.BLOCK),
    // Sony.
    p("psx", "PlayStation", "PS1", 0xFF8E8E9A, "cue,chd,pbp,m3u,iso,bin,img", "psx,ps1,playstation", "emu:duckstation,ra:pcsx_rearmed", "PlayStation", LogoFont.BLOCK_ITALIC),
    p("ps2", "PlayStation 2", "PS2", 0xFF0A3C9E, "iso,chd,cso,gz,bin,cue", "ps2,playstation2", "emu:nethersx2", "PlayStation 2", LogoFont.BLOCK_ITALIC),
    p("psp", "PlayStation Portable", "PSP", 0xFF2F2F3A, "iso,cso,pbp,chd", "psp,playstationportable", "emu:ppssppgold,emu:ppsspp,ra:ppsspp", "PSP", LogoFont.BLOCK_ITALIC),
    // From here down, no Android emulator plays these yet; each platform exists so its files are
    // sorted correctly instead of landing in Unsorted, and so it can be picked by hand.
    p("ps3", "PlayStation 3", "PS3", 0xFF2B2F3A, "iso,pkg", "ps3,playstation3", "", "PlayStation 3", LogoFont.BLOCK_ITALIC),
    p("ps4", "PlayStation 4", "PS4", 0xFF0070D1, "", "ps4,playstation4", "", "PlayStation 4", LogoFont.BLOCK_ITALIC),
    p("ps5", "PlayStation 5", "PS5", 0xFF0070D1, "", "ps5,playstation5", "", "PlayStation 5", LogoFont.BLOCK_ITALIC),
    p("vita", "PlayStation Vita", "VITA", 0xFF0070CC, "vpk", "vita,psvita,playstationvita", "", "PS Vita", LogoFont.BLOCK_ITALIC),
    // Sega.
    p("genesis", "Sega Genesis", "GEN", 0xFF17479E, "md,gen,smd,bin,zip,7z", "genesis,megadrive,md", "ra:genesis_plus_gx", "GENESIS", LogoFont.BLOCK),
    p("sms", "Master System", "SMS", 0xFFB5121B, "sms,zip,7z", "sms,mastersystem", "ra:genesis_plus_gx", "MASTER SYSTEM", LogoFont.WIDE),
    p("gg", "Game Gear", "GG", 0xFF2D6CDF, "gg,zip,7z", "gg,gamegear", "ra:genesis_plus_gx", "GAME GEAR", LogoFont.BLOCK),
    p("saturn", "Sega Saturn", "SAT", 0xFF5A6B8C, "cue,chd,m3u,iso", "saturn", "ra:yabasanshiro,ra:mednafen_saturn", "SEGA SATURN", LogoFont.WIDE),
    p("dc", "Dreamcast", "DC", 0xFFFF6A00, "gdi,cdi,chd,cue,m3u", "dc,dreamcast", "emu:flycast,ra:flycast", "Dreamcast", LogoFont.ROUND),
    // SNK.
    p("neogeo", "Neo Geo", "NEO", 0xFFC9A227, "neo,zip,7z", "neogeo,aes,mvs", "", "NEO GEO", LogoFont.RETRO),
    p("ngp", "Neo Geo Pocket", "NGP", 0xFFC9A227, "ngp,ngc,zip,7z", "ngp,neogeopocket", "", "NEO GEO POCKET", LogoFont.RETRO),
    // Microsoft.
    p("xbox", "Xbox", "XBOX", 0xFF107C10, "", "xbox", "", "XBOX", LogoFont.BLOCK),
    p("xbox360", "Xbox 360", "X360", 0xFF52B043, "", "xbox360", "", "XBOX 360", LogoFont.BLOCK),
    p("xboxone", "Xbox One", "XB1", 0xFF107C10, "", "xboxone", "", "XBOX ONE", LogoFont.BLOCK),
    p("xboxseries", "Xbox Series", "XBS", 0xFF107C10, "", "xboxseries", "", "XBOX SERIES", LogoFont.BLOCK),
    // Atari.
    p("atari2600", "Atari 2600", "2600", 0xFFC8402A, "a26,bin,zip,7z", "atari2600,2600", "", "ATARI 2600", LogoFont.BLOCK),
    p("atari5200", "Atari 5200", "5200", 0xFFB03A2E, "a52,bin,zip,7z", "atari5200,5200", "", "ATARI 5200", LogoFont.BLOCK),
    p("atari7800", "Atari 7800", "7800", 0xFFB03A2E, "a78,bin,zip,7z", "atari7800,7800", "", "ATARI 7800", LogoFont.BLOCK),
    p("jaguar", "Atari Jaguar", "JAG", 0xFFB5121B, "j64,jag,zip,7z", "jaguar,atarijaguar", "", "JAGUAR", LogoFont.BLOCK),
    p("lynx", "Atari Lynx", "LYNX", 0xFFF58220, "lnx,zip,7z", "lynx,atarilynx", "", "LYNX", LogoFont.BLOCK),
    // NEC.
    p("pce", "PC Engine", "PCE", 0xFFD99A00, "pce,cue,chd,zip,7z", "pce,pcengine,tg16,turbografx16", "ra:mednafen_pce_fast", "PC ENGINE", LogoFont.RETRO),
    // Home computers and the rest.
    p("3do", "3DO", "3DO", 0xFFE0522D, "iso,cue,chd", "3do", "", "3DO", LogoFont.WIDE),
    p("amiga", "Commodore Amiga", "AMIGA", 0xFFE2451F, "adf,lha,zip,7z", "amiga", "", "AMIGA", LogoFont.RETRO),
    p("c64", "Commodore 64", "C64", 0xFF6C5EB5, "d64,t64,crt,zip,7z", "c64,commodore64", "", "COMMODORE 64", LogoFont.RETRO),
    p("spectrum", "ZX Spectrum", "SPEC", 0xFFD62828, "tzx,tap,z80,zip,7z", "spectrum,zxspectrum", "", "ZX SPECTRUM", LogoFont.RETRO),
    p("msx", "MSX", "MSX", 0xFF0066B3, "rom,dsk,zip,7z", "msx", "", "MSX", LogoFont.RETRO),
    p("colecovision", "ColecoVision", "COL", 0xFF1B6EC2, "col,zip,7z", "colecovision,coleco", "", "COLECOVISION", LogoFont.RETRO),
    p("intellivision", "Intellivision", "INTV", 0xFF8B5A2B, "int,bin,zip,7z", "intellivision", "", "INTELLIVISION", LogoFont.RETRO),
    p("wonderswan", "WonderSwan", "WS", 0xFF3A6FB0, "ws,wsc,zip,7z", "wonderswan,ws", "", "WONDERSWAN", LogoFont.BLOCK),
    p("scummvm", "ScummVM", "SCVM", 0xFF8B5A2B, "", "scummvm", "", "ScummVM", LogoFont.PLAIN),
    p("arcade", "Arcade", "ARC", 0xFFB033E0, "zip,7z", "arcade,mame,fbneo,fba,neogeo", "ra:fbneo,ra:mame2003_plus", "ARCADE", LogoFont.RETRO),
    Platform(PLATFORM_UNSORTED, "Unsorted", "???", 0xFF566573, wordmark = "Unsorted", font = LogoFont.PLAIN.key),
)

/** The colours earlier versions gave each default platform, so untouched ones can be upgraded. */
private val LegacyColors = mapOf(
    "nes" to 0xFFC0392BL, "snes" to 0xFF7D5BA6L, "gb" to 0xFF6B8E23L, "gbc" to 0xFF16A085L, "gba" to 0xFF4B3F9EL,
    "n64" to 0xFF1E8449L, "nds" to 0xFF5D6D7EL, "3ds" to 0xFFCB4335L, "gc" to 0xFF5B4A9BL, "wii" to 0xFF2E86C1L,
    "psx" to 0xFF707B7CL, "ps2" to 0xFF1F4E9AL, "psp" to 0xFF34495EL, "genesis" to 0xFF212F3DL, "sms" to 0xFFB03A2EL,
    "gg" to 0xFF2874A6L, "saturn" to 0xFF515A5AL, "dc" to 0xFFD35400L, "pce" to 0xFFB9770EL, "arcade" to 0xFFAF7AC5L,
)

/** Moves saved platforms onto the brand style unless the user already picked their own colour or lettering. */
fun withBrandStyle(saved: List<Platform>): List<Platform> {
    // Data saved before the Apps platform existed gets it right after Android.
    var platforms = if (saved.any { it.id == PLATFORM_APPS }) saved else {
        val apps = DefaultPlatforms.first { it.id == PLATFORM_APPS }
        val at = saved.indexOfFirst { it.id == PLATFORM_ANDROID } + 1
        saved.toMutableList().apply { add(at, apps) }
    }
    // Likewise Steam, placed after Apps.
    if (platforms.none { it.id == PLATFORM_STEAM }) {
        val steam = DefaultPlatforms.first { it.id == PLATFORM_STEAM }
        val at = platforms.indexOfFirst { it.id == PLATFORM_APPS } + 1
        platforms = platforms.toMutableList().apply { add(at, steam) }
    }
    // Any platform added to Mist since (such as PS3) joins an older save too, ahead of Unsorted.
    val known = platforms.map { it.id }.toSet()
    val missing = DefaultPlatforms.filter { it.id !in known && it.id != PLATFORM_UNSORTED }
    if (missing.isNotEmpty()) {
        val at = platforms.indexOfFirst { it.id == PLATFORM_UNSORTED }.let { if (it < 0) platforms.size else it }
        platforms = platforms.toMutableList().apply { addAll(at, missing) }
    }
    return platforms.map { p ->
    val brand = DefaultPlatforms.firstOrNull { it.id == p.id } ?: return@map p
    p.copy(
        color = if (p.color == LegacyColors[p.id]) brand.color else p.color,
        wordmark = p.wordmark.ifEmpty { brand.wordmark },
        font = p.font.ifEmpty { brand.font },
    )
}
}
