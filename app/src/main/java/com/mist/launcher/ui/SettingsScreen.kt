package com.mist.launcher.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mist.launcher.MainViewModel
import com.mist.launcher.MenuOverlayService
import com.mist.launcher.data.RomScanner

fun requestUsageAccess(vm: MainViewModel) = vm.confirm(
    "To list recently used apps, turn on usage access for Mist.", "Open Android settings",
) { vm.start(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))?.let(vm::toast) }

private fun onOff(v: Boolean) = if (v) "On" else "Off"

private fun daysLabel(d: Int) = if (d == 1) "1 day" else "$d days"

private fun homeMenu(vm: MainViewModel): List<Entry> {
    val s = vm.data.settings
    return listOf(
        Entry("Recents", header = true),
        Entry("Recents filter", s.homeFilter.label) { homeFilterMenu(vm) },
        Entry("Show emulators in recents", onOff(s.homeShowEmulators)) { vm.settings { copy(homeShowEmulators = !homeShowEmulators) } },
        Entry("Recents go back", daysLabel(s.homeDays)) {
            choiceMenu(vm, "Recents go back", listOf(1, 7, 30, 90, 365).map { daysLabel(it) to it }, { vm.data.settings.homeDays }) { d ->
                vm.settings { copy(homeDays = d) }
                vm.refresh()
            }
        },
        Entry("Maximum recents", "${s.homeLimit}") {
            choiceMenu(vm, "Maximum recents", listOf(10, 20, 30, 50).map { "$it" to it }, { vm.data.settings.homeLimit }) { n ->
                vm.settings { copy(homeLimit = n) }
            }
        },
        Entry("Rows", header = true),
        Entry("Recently added row", onOff(s.homeShowAdded)) { vm.settings { copy(homeShowAdded = !homeShowAdded) } },
        Entry("Favorites row", onOff(s.homeShowFavorites)) { vm.settings { copy(homeShowFavorites = !homeShowFavorites) } },
        Entry("Hidden items", "${vm.hiddenItems().size}") { hiddenMenu(vm) },
    )
}

private fun libraryMenuSettings(vm: MainViewModel): List<Entry> {
    val s = vm.data.settings
    return listOf(
        Entry("ROMs", header = true),
        Entry(
            "ROMs folder",
            when (vm.data.romFolders.size) {
                0 -> "Not set"
                1 -> RomScanner.folderLabel(vm.data.romFolders[0])
                else -> "${vm.data.romFolders.size} folders"
            },
        ) { romFoldersMenu(vm) },
        Entry("Rescan ROMs", "${vm.data.roms.size} found") { vm.rescan() },
        Entry("Platforms and emulators", "${vm.data.platforms.size}") { platformsMenu(vm) },
        Entry("Saves folder", s.savesFolder.let { if (it.isEmpty()) "Not set" else RomScanner.folderLabel(it) }) { vm.openSavesFolderPicker() },
        Entry(
            "PS2 memory card folder",
            s.ps2MemcardFolder.let { if (it.isEmpty()) "Not set" else RomScanner.folderLabel(it) },
        ) { vm.openPs2MemcardFolderPicker() },
        Entry("Sync saves with RomM", onOff(s.saveSyncEnabled)) { vm.settings { copy(saveSyncEnabled = !saveSyncEnabled) } },
        Entry("Download save on launch", onOff(s.syncOnLaunch)) { vm.settings { copy(syncOnLaunch = !syncOnLaunch) } },
        Entry("Upload save on exit", onOff(s.syncOnExit)) { vm.settings { copy(syncOnExit = !syncOnExit) } },
        Entry("Open Pok\u00e9mon games with PokeDaisy", onOff(s.pokemonInPokeDaisy)) { vm.settings { copy(pokemonInPokeDaisy = !pokemonInPokeDaisy) } },
        Entry("BIOS folder", s.biosFolder.let { if (it.isEmpty()) "Not set" else RomScanner.folderLabel(it) }) { vm.openBiosFolderPicker() },
        Entry("Browsing", header = true),
        Entry("Collections", "${vm.data.collections.size}") { collectionsMenu(vm) },
        Entry("Include all Android apps", onOff(s.libraryAllApps)) { vm.settings { copy(libraryAllApps = !libraryAllApps) } },
        Entry("Show hidden games", onOff(s.showHidden)) { vm.settings { copy(showHidden = !showHidden) } },
        Entry("Platform-colored tabs", onOff(s.coloredTabs)) { vm.settings { copy(coloredTabs = !coloredTabs) } },
    )
}

private fun artworkMenuSettings(vm: MainViewModel): List<Entry> {
    val s = vm.data.settings
    return listOf(
        Entry("API key", if (s.sgdbKey.isEmpty()) "Not set" else "Saved") { apiKeyMenu(vm) },
        Entry("Artwork folder", if (s.artFolder.isEmpty()) "Inside Mist" else RomScanner.folderLabel(s.artFolder)) { vm.openArtFolderPicker() },
    ) + (if (s.artFolder.isEmpty()) emptyList() else listOf(Entry("Keep artwork inside Mist again", "") { vm.setArtFolder("") })) + listOf(
        Entry("Scrape whole library", vm.artStatus ?: "") { scrapeMenu(vm) },
        Entry("Hero backgrounds", onOff(s.heroBackgrounds)) { vm.settings { copy(heroBackgrounds = !heroBackgrounds) } },
    )
}

private fun vibration(vm: MainViewModel) = com.mist.launcher.sidepanel.Vibration(vm.context)

private fun controlsMenu(vm: MainViewModel): List<Entry> {
    val s = vm.data.settings
    return listOfNotNull(
        Entry("Controller", header = true),
        Entry("Swap A and B", onOff(s.swapAB)) { vm.settings { copy(swapAB = !swapAB) } },
        if (vm.hasLayoutSwitch) Entry("Auto Nintendo layout", onOff(vm.autoLayout)) { vm.toggleAutoLayout() } else null,
        Entry("Vibration strength", vibration(vm).names()[vibration(vm).current()]) {
            choiceMenu(vm, "Vibration strength", vibration(vm).names().mapIndexed { i, label -> label to i }, { vibration(vm).current() }) { i ->
                vibration(vm).set(i)
                vibration(vm).buzz(i)
            }
        },
        Entry("Sound", header = true),
        Entry("Interface sounds", onOff(s.uiSounds)) { vm.settings { copy(uiSounds = !uiSounds) } },
        Entry("Ambient background sound", onOff(s.ambient)) { vm.settings { copy(ambient = !ambient) } },
        Entry("Android system sounds", onOff(!s.muteSystemSounds)) { vm.settings { copy(muteSystemSounds = !muteSystemSounds) } },
        Entry("Menu", header = true),
        Entry("Menu over other apps", if (!MenuOverlayService.isRunning(vm.context)) "Needs setup" else onOff(s.appMenuOverlay)) {
            if (MenuOverlayService.isRunning(vm.context)) {
                vm.settings { copy(appMenuOverlay = !appMenuOverlay) }
            } else {
                vm.confirm(
                    "Turn on the Mist menu service in Accessibility. It only watches the Back button and which app is in front. If Android blocks it, open Mist's App info, tap the three dots and choose Allow restricted settings.",
                    "Open Accessibility",
                ) { vm.start(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))?.let(vm::toast) }
            }
        },
    )
}

private fun systemMenu(vm: MainViewModel): List<Entry> {
    val s = vm.data.settings
    return listOf(
        Entry("Root access", if (com.mist.launcher.data.Root.granted(vm.context)) "Granted" else "Not used") { vm.useRoot() },
        Entry("Usage access", if (vm.hasUsageAccess) "Granted" else "Needed") { requestUsageAccess(vm) },
        Entry("Default home app", "Choose") { vm.start(Intent(Settings.ACTION_HOME_SETTINGS))?.let(vm::toast) },
        Entry("Android settings", "Open") { vm.start(Intent(Settings.ACTION_SETTINGS))?.let(vm::toast) },
        Entry("Guided setup", "Run again") { vm.startSetup() },
        Entry("Export settings", "Save to a file") { vm.openSettingsExportPicker() },
        Entry("Import settings", "Load from a file") {
            vm.confirm("Replace every current setting with the ones in that file?", "Choose file") { vm.openSettingsImportPicker() }
        },
        Entry("Developer tools", onOff(s.devTools)) { vm.settings { copy(devTools = !devTools) } },
    )
}

/** LED calibration and anything else only worth showing once "Developer tools" is on. */
private fun devToolsMenu(vm: MainViewModel): List<Entry> = listOf(
    Entry("LED calibration", if (vm.ledcalInstalled()) "Open" else "Install") { vm.openOrInstallLedcal() },
)

/** Turning the keyboard on and switching to it; it's built into Mist, so there's nothing to install. */
private fun keyboardMenu(vm: MainViewModel): List<Entry> = listOf(
    Entry("Enabled", onOff(vm.keyboardEnabled())) { vm.openKeyboardSettings() },
    Entry("Default input method", if (vm.keyboardIsDefault()) "Mist Keyboard" else "Something else") { vm.pickKeyboard() },
)

private class Category(val label: String, val entries: () -> List<Entry>)

/** Main menu down the left fifth, the options of the selected entry across the right four fifths. */
@Composable
fun SettingsScreen(vm: MainViewModel) {
    val s = vm.data.settings
    // Focus is not state: read the tick so the screen works out again where focus belongs after a menu closes.
    @Suppress("UNUSED_VARIABLE") val focusRequests = vm.focusTick
    LaunchedEffect(Unit) { vm.checkRoundedCorners() }
    val categories = buildList {
        add(Category("Home screen") { homeMenu(vm) })
        add(Category("Library") { libraryMenuSettings(vm) })
        add(Category("Artwork") { artworkMenuSettings(vm) })
        add(Category("Store") { storeMenu(vm) })
        add(Category("Achievements") { achievementsMenu(vm) })
        add(Category("Controller and sound") { controlsMenu(vm) })
        add(Category("Keyboard") { keyboardMenu(vm) })
        add(Category("Theme") { themeMenu(vm) })
        add(Category("System") { systemMenu(vm) })
        if (s.devTools) add(Category("Developer tools") { devToolsMenu(vm) })
    }
    // Turning developer tools off while it is the one shown must not leave this pointing past the end.
    val selected = vm.settingsCategory.coerceIn(categories.indices)
    LaunchedEffect(selected) { if (categories[selected].label == "Achievements") vm.syncAchievements(quiet = true) }
    val options = categories[selected].entries()
    val keys = categories.map { "s:${it.label}" } + options.map { "o:${categories[selected].label}:${it.label}" }
    val target = vm.focusedKey?.takeIf { it in keys } ?: keys.first()

    Row(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.weight(0.2f).fillMaxHeight().edgeFade(52.dp, 48.dp).verticalFocusBoundary(),
            contentPadding = PaddingValues(start = Dimens.margin, end = 14.dp, top = 52.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(categories, key = { _, c -> c.label }) { i, c ->
                val key = "s:${c.label}"
                ScreenFocusable(
                    vm, key, key == target, onClick = { vm.settingsCategory = i }, modifier = Modifier.fillMaxWidth().revealRoom(vertical = 48.dp),
                    grow = 1.02f, focusedColor = Palette.accentDeep,
                    color = if (i == selected) androidx.compose.ui.graphics.lerp(Palette.card, Palette.accentDeep, 0.4f) else Palette.card,
                    onFocus = { vm.settingsCategory = i },
                ) {
                    Text(c.label, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 14.dp), color = Palette.text, fontSize = 13.sp)
                }
            }
        }
        LazyColumn(
            Modifier.weight(0.8f).fillMaxHeight().edgeFade(52.dp, 48.dp).verticalFocusBoundary(),
            contentPadding = PaddingValues(start = 6.dp, end = 40.dp, top = 52.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(options, key = { _, o -> "${categories[selected].label}:${o.label}" }) { i, o ->
                if (o.header) {
                    SectionLabel(
                        o.label,
                        Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = if (i == 0) 0.dp else 10.dp, bottom = 2.dp),
                        size = 11.sp,
                    )
                    return@itemsIndexed
                }
                val key = "o:${categories[selected].label}:${o.label}"
                ScreenFocusable(
                    vm, key, key == target, onClick = o.action, modifier = Modifier.fillMaxWidth().revealRoom(vertical = 48.dp),
                    grow = 1.01f, focusedColor = Palette.accentDeep,
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(o.label, Modifier.weight(1f), color = Palette.text, fontSize = 14.sp)
                        Text(o.value, color = Palette.text.copy(alpha = 0.7f), fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

private fun storeMenu(vm: MainViewModel): List<Entry> {
    val s = vm.data.settings
    return listOf(
        Entry("RomM", header = true),
        Entry("Server address", s.rommUrl.ifEmpty { "Not set" }) {
            vm.prompt("RomM address, for example http://192.168.1.20:8080") { v -> vm.settings { copy(rommUrl = v.trim()) } }
        },
        Entry("Username", s.rommUser.ifEmpty { "Not set" }) {
            vm.prompt("RomM username") { v -> vm.settings { copy(rommUser = v.trim()) } }
        },
        Entry("Password", if (s.rommPass.isEmpty()) "Not set" else "Saved") {
            vm.prompt("RomM password") { v -> vm.settings { copy(rommPass = v) } }
        },
    ) + (if (s.rommUrl.isNotEmpty()) listOf(Entry("Disconnect") { vm.settings { copy(rommUrl = "", rommUser = "", rommPass = "") } }) else emptyList()) + listOf(
        Entry("Download BIOS and firmware", "") { biosMenu(vm) },
        Entry("GameNative", header = true),
        Entry("GameNative export folder", s.gnFolder.let { if (it.isEmpty()) "Not set" else RomScanner.folderLabel(it) }) { vm.openGnFolderPicker() },
        Entry("Sync GameNative library", "") { vm.syncGameNative() },
        Entry("Add GameNative game", "") { addGnFlow(vm) },
        Entry("Steam", header = true),
        Entry(
            "Steam account",
            when {
                s.steamRefresh.isEmpty() -> "Sign in with a QR code"
                else -> "${vm.data.steamLibrary.size} games, sync again"
            },
        ) { vm.openSteamLogin() },
        Entry("Sign out of Steam", "") { vm.signOutOfSteam() },
    )
}

private fun achievementsMenu(vm: MainViewModel): List<Entry> {
    val s = vm.data.settings
    val games = vm.achievementGames()
    return listOf(
        Entry("RetroAchievements", header = true),
        Entry("Username", s.raUsername.ifEmpty { "Not set" }) {
            vm.prompt("RetroAchievements username") { v -> vm.settings { copy(raUsername = v.trim()) } }
        },
        Entry("RetroAchievements Web API key", if (s.raApiKey.isEmpty()) "Not set" else "Saved") {
            vm.prompt("Web API key, from your RetroAchievements Settings page") { v -> vm.settings { copy(raApiKey = v.trim()) } }
        },
        Entry("Steam", header = true),
        Entry("Account", if (s.steamRefresh.isEmpty()) "Sign in under Store first" else "Signed in") {},
        Entry("Steam Web API key", if (s.steamKey.isEmpty()) "Needed \u2014 get one free" else "Saved") {
            vm.prompt("Web API key, from steamcommunity.com/dev/apikey") { v -> vm.settings { copy(steamKey = v.trim()) } }
        },
        Entry("Sync", header = true),
        Entry("Sync achievements", vm.achievementsStatus ?: "${games.size} game(s) found") { vm.syncAchievements() },
        Entry(
            "RAOfflineProxy",
            when {
                !com.mist.launcher.data.RaOfflineProxy.isInstalled(vm.context) -> "Not installed"
                !com.mist.launcher.data.RaOfflineProxy.hasPermission(vm.context) -> "Permission needed \u2014 tap to grant"
                else -> "Offline RetroAchievements awards included"
            },
        ) { vm.requestRaOfflineProxyPermission() },
    )
}

private fun themeMenu(vm: MainViewModel): List<Entry> {
    val s = vm.data.settings
    return listOf(
        Entry("Colors", header = true),
        Entry("Theme", if (s.oled) "Dark" else "Light") { vm.settings { copy(oled = !oled) } },
        Entry("Accent color", s.accentColor.label) {
            choiceMenu(vm, "Accent color", com.mist.launcher.data.AccentColor.entries.map { it.label to it }, { vm.data.settings.accentColor }) { c ->
                vm.settings { copy(accentColor = c) }
            }
        },
        Entry("Highlight color", s.accentMode.label) {
            choiceMenu(vm, "Highlight color", com.mist.launcher.data.AccentMode.entries.map { it.label to it }, { vm.data.settings.accentMode }) { m ->
                vm.settings { copy(accentMode = m) }
            }
        },
        Entry("Joystick lights match accent", onOff(s.ledGlow)) { vm.settings { copy(ledGlow = !ledGlow) } },
        Entry("LED calibration", if (s.ledCalLeft.isEmpty() && s.ledCalRight.isEmpty()) "Not set" else "Calibrated") { ledCalMenu(vm) },
        Entry("App switcher layout", if (s.switcherRow) "Sideways row" else "Grid") { vm.settings { copy(switcherRow = !switcherRow) } },
        Entry("Mist effect over hero art", onOff(s.mistOverHero)) { vm.settings { copy(mistOverHero = !mistOverHero) } },
        Entry("Theme tint on hero art", onOff(s.heroThemeTint)) { vm.settings { copy(heroThemeTint = !heroThemeTint) } },
        Entry("Shape", header = true),
        Entry(
            "Rounded corners",
            when (vm.roundedCorners) {
                null -> if (com.mist.launcher.data.Root.available() || com.mist.launcher.data.Root.tempRootAvailable()) "Checking…" else "Needs root"
                true -> "On"
                false -> "Off"
            },
        ) { vm.toggleRoundedCorners() },
        Entry("Status icons", header = true),
    ) +
        com.mist.launcher.sidepanel.StatusStrip.Icon.values().map { icon ->
            Entry("Status icon: ${icon.label}", if (icon.name in s.hiddenIcons) "Hidden" else "Shown") {
                vm.settings { copy(hiddenIcons = if (icon.name in hiddenIcons) hiddenIcons - icon.name else hiddenIcons + icon.name) }
            }
        }
}

private fun ledCalMenu(vm: MainViewModel) = vm.menu("LED calibration") {
    val s = vm.data.settings
    val set = s.ledCalLeft.isNotEmpty() || s.ledCalRight.isNotEmpty()
    buildList {
        add(
            Entry("Import from LED Calibrator", if (set) "Replace" else "") { vm.openLedCalPicker() },
        )
        if (set) add(Entry("Clear calibration", destructive = true) { vm.settings { copy(ledCalLeft = "", ledCalRight = "") } })
        add(Entry("Back") { vm.pop() })
    }
}
