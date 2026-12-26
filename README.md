# Mist

A controller-first, big-picture style game launcher for Android, built for the Retroid Pocket Flip 2.

## Install

There's no prebuilt APK to download — build it yourself (see **Build** below), then install the APK it produces:

```powershell
adb install -r app\build\outputs\apk\release\app-release.apk
```

On first launch, Mist's own guided setup walks through access, folders, controls and accounts step by step; run it
again any time from **Settings > System > Guided setup**. To do it by hand instead:

1. **Settings > Library > ROMs folder**, pick your folder, and allow access. Mist can only read the folders you pick.
2. Optional: **Settings > System > Usage access** lists recently used Android apps on Home.
3. Optional: **Settings > System > Default home app** makes Mist your launcher.
4. Optional: **Settings > Achievements**, add a RetroAchievements and/or Steam account to see your progress as you play.

## Uninstall

1. If Mist is your default home app, pick a different one first, so you aren't left without a launcher: Android's
   own **Settings > Apps > Default apps > Home app**.
2. If you ever set up the side panel (see **Side panel** below), its two root-level pieces live outside the APK and
   survive uninstalling it, so remove them first: in **Magisk** (or your root manager), remove the **Mist** module
   under Modules, and in the **LSPosed/Vector** manager turn Mist off under Modules, then reboot.
3. If you switched to Mist Keyboard, pick another default first: Android's own **Settings > System > Languages &
   input > On-screen keyboard**.
4. Uninstall the app itself:

   ```powershell
   adb uninstall com.mist.launcher
   ```

   or, on the device, long-press its icon and choose **Uninstall**, or **App info > Uninstall**. This also removes
   every Mist setting and cache, since they're kept in its own private app data — export your settings first
   (**Settings > System > Export settings**) if you want to bring them back later or onto another device.

## Controls

| Button | Action |
|---|---|
| D-pad / left stick | Move |
| A / B | Select / back (swappable in Settings) |
| Home | Show or hide the section menu (Home, Library, Discord, Store, Settings) |
| L1 / R1 / L2 / R2 | Previous / next library category tab |
| X | Cycle library sort |
| Y | Options for the highlighted game |
| Start | Library menu (Settings elsewhere) |
| Select | Search the library |

The section menu is hidden until you press Home. For the system Home button to reach it, set Mist as your default
home app (**Settings > Default home app**). The controller's Guide/Mode button and a swipe in from the left edge also open it.

## Library

ROMs are sorted into platforms by folder name (`roms/gba`, `roms/ps2`, ...), then by file extension.
Platforms (name, label, color, extensions, folder names, emulator, order), collections and individual
games (title, platform, artwork, emulator, favorite, hidden) are all editable. Platform tabs use each console's brand
color and logo-inspired lettering (system fonts, not the official logos). Color, wordmark and font style are editable
per platform, with a reset to brand style (**Start > Platform-colored tabs** turns the colors off).

Box art is picked up from `covers`, `boxart`, `images` or `media/covers` beside the ROMs, matched by file name.

## Artwork (SteamGridDB)

1. Get a free API key from your SteamGridDB account and save it under **Settings > API key**.
2. **Settings > Scrape whole library** fills in missing covers, hero backgrounds and icons, or replaces them all.
3. Per game, **Y > Artwork** lets you change the search name, pick the matched game, and choose each image.
   Automatic matching takes the first search result, so check titles that share a name.

The API key is stored in Mist's private app data.

## Emulators

Each platform has a default emulator, changeable per platform or per game.

- Pokémon GB, GBC, GBA and DS games can open in PokeDaisy: per game with **Y > Always open with PokeDaisy**, or for
  every title containing "Pokemon" in **Settings**. ROM hacks without that word need the per-game option.
- RetroArch needs the matching core downloaded inside RetroArch, and its own storage access.
- Standalone emulators receive access to the single ROM file. Multi-file games (`.cue` + `.bin`, `.m3u`)
  may also need the folder added inside the emulator.

## Build

Needs JDK 17 and the Android SDK (platform 34, build-tools 34.0.0); set `sdk.dir` in `local.properties`.

```powershell
.\gradlew.bat assembleRelease
```

The APK lands in `app\build\outputs\apk\release`. It is signed with the local debug key, which is fine for
sideloading but not for store distribution.

If Gradle fails with `Unable to establish loopback connection` on Windows, point Java's socket directory at a
path that does not exist, so it falls back to TCP:

```powershell
$env:JAVA_TOOL_OPTIONS = "-Djdk.net.unixdomain.tmpdir=C:\no-such-dir"
```

## Store (RomM)

The Store section browses your own [RomM](https://romm.app) server, laid out like a storefront: a banner for the
highlighted game, then pages for **Recently added**, **Platforms** and **Collections** (Down moves between them).
Artwork comes from the server. A platform or collection opens a grid of its games; B steps back out. Choose **Connect to RomM**, enter the server
address, username and password, then pick a platform and a game. Downloads are saved into your ROM folder under a
folder named after the platform, and Mist rescans so the game appears in Library. Passwords are kept in Mist's private
app storage on the device.

## Discord

The Discord section can run Discord's web app inside Mist (**Chat here**, B returns), or open the Discord app.
Android does not allow embedding another app's own window, so the embedded view is the web version.

## Library tabs

Android games sit under **Android**; every other installed app sits under **Apps**. Games with SteamGridDB artwork
show their logo on Home; run Settings, Scrape whole library, Fill in missing to fetch logos.

## Side panel (optional, needs root and LSPosed)

The APK is also an LSPosed module: swipe in from the upper right edge, or hold Select and press R3, for quick
settings and notifications. The module also hides the system status bar. Enable **Mist** in the LSPosed/Vector manager with **System UI** and **System
Framework** in scope, then reboot. Reboot again after installing a new Mist build to load panel changes.
Disable the older "Flip2 Side Quick Settings" module so only one panel runs. Built against firmware
`RPFlip2_V1.0.0.130`; the code is in `app/src/main/java/com/mist/launcher/sidepanel`.

## Achievements (RetroAchievements and Steam)

Add a [RetroAchievements](https://retroachievements.org) username and Web API key, and/or sign in to Steam with a
[Steam Web API key](https://steamcommunity.com/dev/apikey), under **Settings > Achievements**, then **Sync
achievements**. Every ROM is hashed with RetroAchievements' own algorithm for its platform — including disc-based
consoles like PS2 and PSX, which only need a handful of sectors read rather than the whole image — through a vendored
copy of their [rcheevos](https://github.com/RetroAchievements/rcheevos) library (see "Third-party code" below). A
game's own achievement list opens from its options menu (**Y > Achievements**), and the side panel has a summary tab
when a RetroAchievements or Steam account is set.

## License

Mist itself is released under the [MIT License](LICENSE).

### Third-party code

- [**rcheevos**](https://github.com/RetroAchievements/rcheevos) (`app/src/main/cpp/rcheevos`) — RetroAchievements'
  own hashing library, vendored and built as a native (NDK/CMake) library so every platform is hashed with their
  exact algorithm. © RetroAchievements.org, [MIT License](app/src/main/cpp/rcheevos/LICENSE).
- **[LSPosed](https://github.com/LSPosed/LSPosed)** — the module framework the side panel (`app/src/main/java/com/mist/launcher/sidepanel`)
  hooks into at runtime; Mist only compiles against its API signatures (`app/libs/xposed-stubs.jar`,
  `framework-stubs.jar`), none of its code is included here.
- Open-source libraries used as ordinary Gradle dependencies: [Jetpack Compose](https://developer.android.com/jetpack/compose)
  and [AndroidX](https://developer.android.com/jetpack/androidx) (Apache License 2.0), and
  [ZXing](https://github.com/zxing/zxing) (Apache License 2.0), for the Steam sign-in QR code.
