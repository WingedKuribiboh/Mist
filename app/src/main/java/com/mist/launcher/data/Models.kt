package com.mist.launcher.data

const val PLATFORM_ANDROID = "android"
const val PLATFORM_STEAM = "steam"
const val PLATFORM_APPS = "apps"
const val PLATFORM_UNSORTED = "unsorted"

data class Platform(
    val id: String,
    val name: String,
    val short: String,
    val color: Long,
    val extensions: List<String> = emptyList(),
    val folders: List<String> = emptyList(),
    /** Comma separated launch specs, first installed one wins. See Emulators. */
    val launch: String = "",
    val hidden: Boolean = false,
    /** Name as lettered on the console's logo; empty means [name]. */
    val wordmark: String = "",
    val font: String = "",
) {
    val display get() = wordmark.ifEmpty { name }
    val builtIn get() = id == PLATFORM_ANDROID || id == PLATFORM_APPS || id == PLATFORM_UNSORTED
}

/** [uri] is a document inside the picked folder [root]; [cover] is box art found beside it. */
data class Rom(
    val uri: String,
    val name: String,
    val root: String,
    val platformId: String,
    val added: Long,
    val cover: String? = null,
)

/** Everything the user (or play history) has attached to a library item. Survives rescans. */
data class Meta(
    val title: String? = null,
    val platformId: String? = null,
    val cover: String? = null,
    val hero: String? = null,
    val icon: String? = null,
    val logo: String? = null,
    /** Horizontal capsule art, used for the most recent game on Home. */
    val wide: String? = null,
    /** SteamGridDB: the user's search phrase, and the game matched (0 = not yet). */
    val searchName: String? = null,
    val sgdbId: Long = 0,
    val sgdbName: String? = null,
    val launch: String? = null,
    val favorite: Boolean = false,
    val hidden: Boolean = false,
    val hiddenFromHome: Boolean = false,
    val lastPlayed: Long = 0,
    val playCount: Int = 0,
    /** The RomM rom id this was downloaded from, so its save can be matched there later; 0 when not from RomM. */
    val rommId: Int = 0,
)

data class GameCollection(val id: String, val name: String, val items: List<String> = emptyList())

enum class SortMode(val label: String) {
    NAME("Name"), PLATFORM("Platform"), RECENT("Recently played"), MOST("Most played"), ADDED("Date added")
}

enum class HomeFilter(val label: String) {
    ALL("Everything"), GAMES("Games only"), ROMS("ROMs only"), APPS("Android only")
}

/** Where the highlight colour on a selected game comes from. */
enum class AccentMode(val label: String) {
    VIVID("Most vivid color in the art"), DOMINANT("Dominant color of the art"), FIXED("Always the accent color")
}

/** The interface's own highlight and glow: a light shade for edges and a deeper one for fills and glow. */
enum class AccentColor(val label: String, val light: Long, val deep: Long) {
    BLUE("Blue", 0xFF66C0F4, 0xFF1A9FFF),
    TEAL("Teal", 0xFF5EE6D6, 0xFF00BFA5),
    GREEN("Green", 0xFF8BE36B, 0xFF3DBE29),
    YELLOW("Yellow", 0xFFFFE066, 0xFFF2B705),
    ORANGE("Orange", 0xFFFFB066, 0xFFFF7A1A),
    RED("Red", 0xFFFF7A7A, 0xFFE5383B),
    PINK("Pink", 0xFFFF8AC9, 0xFFFF3D9A),
    PURPLE("Purple", 0xFFC49BFF, 0xFF8B4DFF),
    WHITE("White", 0xFFF2F5F8, 0xFFB8C4D0),
}

data class Settings(
    val homeFilter: HomeFilter = HomeFilter.GAMES,
    val homeShowEmulators: Boolean = false,
    val homeShowFavorites: Boolean = true,
    val homeShowAdded: Boolean = true,
    val homeDays: Int = 30,
    val homeLimit: Int = 20,
    val sort: SortMode = SortMode.NAME,
    val sortReversed: Boolean = false,
    val libraryAllApps: Boolean = false,
    val showHidden: Boolean = false,
    val swapAB: Boolean = false,
    val coloredTabs: Boolean = true,
    /** Keys of the Library pills the user has hidden (never "all"). */
    val hiddenTabs: Set<String> = emptySet(),
    val heroBackgrounds: Boolean = true,
    val mistOverHero: Boolean = false,
    val heroThemeTint: Boolean = true,
    val uiSounds: Boolean = true,
    val ambient: Boolean = true,
    val muteSystemSounds: Boolean = false,
    val oled: Boolean = true,
    val hiddenIcons: Set<String> = emptySet(),
    val appMenuOverlay: Boolean = true,
    /** Whether the developer tools section (LED calibration) is shown at all. */
    val devTools: Boolean = false,
    val accentMode: AccentMode = AccentMode.VIVID,
    val accentColor: AccentColor = AccentColor.BLUE,
    /** The app switcher is one row that scrolls sideways, rather than a grid. */
    val switcherRow: Boolean = false,
    /** The joystick lights take the accent color. */
    val ledGlow: Boolean = false,
    /** Per-stick color correction from a LED Calibrator export ("suggested.left"/"suggested.right" as JSON); empty sends colors raw, uncorrected. */
    val ledCalLeft: String = "",
    val ledCalRight: String = "",
    /** A folder (tree uri) for downloaded artwork; empty keeps it inside Mist. */
    val artFolder: String = "",
    val pokemonInPokeDaisy: Boolean = false,
    val sgdbKey: String = "",
    val rommUrl: String = "",
    val rommUser: String = "",
    val rommPass: String = "",
    /** The Steam profile (name, id or link) whose game list the Store shows. */
    val steamProfile: String = "",
    /** A free key from steamcommunity.com/dev/apikey, used to read achievement progress. */
    val steamKey: String = "",
    /** A RetroAchievements username and its site-generated Web API key, used to read ROM achievement progress. */
    val raUsername: String = "",
    val raApiKey: String = "",
    /** The folder GameNative exports its game markers to (a tree uri); Mist reads it to find GameNative's games. */
    val gnFolder: String = "",
    /** Where downloaded BIOS and firmware files are written (a tree uri); wherever the emulators expect them. */
    val biosFolder: String = "",
    /** Random, generated once, so RomM can tell this device's saves apart from others syncing the same account. */
    val deviceId: String = "",
    /** Where save files live (a tree uri), structured the same way as the ROMs folder: one subfolder per platform. */
    val savesFolder: String = "",
    /** The PS2 emulator's own folder-type memory card (a tree uri) — not a folder Mist creates itself. It
     * holds one real subdirectory per game's save, named by the emulator (see [Ps2Save]), alongside the
     * emulator's own "_pcsx2_superblock" file; PS2 saves can't live under [savesFolder] like other platforms'
     * do, since a PS2 memory card is a single shared image with no per-ROM file to point at. */
    val ps2MemcardFolder: String = "",
    /** Library-wide switch for "Sync save with RomM"; off hides it everywhere, regardless of [savesFolder]. */
    val saveSyncEnabled: Boolean = false,
    /** Checks RomM for a newer save before a game starts, and downloads it quietly if there is one. */
    val syncOnLaunch: Boolean = false,
    /** Uploads a game's save to RomM as soon as you return to Mist from playing it. */
    val syncOnExit: Boolean = false,
    /** Steam's long-lived sign-in token, kept on the device so the library can sync again without a new scan. */
    val steamRefresh: String = "",
)

/** A Discord page worth coming back to: a server channel, a direct message or the friends list. */
data class DiscordLink(val name: String, val url: String)

/** A Steam game added to the Library; it is played through GameNative. */
data class SteamGame(
    val appId: Int,
    val name: String,
    val added: Long,
    /** GameNative's source for the game: STEAM, CUSTOM_GAME, GOG or EPIC. */
    val source: String = "STEAM",
    /** An executable path GameNative already knows, for games launched by file instead of id. */
    val exe: String = "",
)

data class AppData(
    val settings: Settings = Settings(),
    val platforms: List<Platform> = DefaultPlatforms,
    val romFolders: List<String> = emptyList(),
    val roms: List<Rom> = emptyList(),
    val meta: Map<String, Meta> = emptyMap(),
    val collections: List<GameCollection> = emptyList(),
    val discordPins: List<DiscordLink> = emptyList(),
    val discordRecent: List<DiscordLink> = emptyList(),
    val steamGames: List<SteamGame> = emptyList(),
    /** Everything the signed-in Steam account owns, as last synced. */
    val steamLibrary: List<SteamGame> = emptyList(),
)
