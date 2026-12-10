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
        Entry("Highlight color", s.accentMode.label) {
            choiceMenu(vm, "Highlight color", com.mist.launcher.data.AccentMode.entries.map { it.label to it }, { vm.data.settings.accentMode }) { m ->
                vm.settings { copy(accentMode = m) }
            }
        },
        Entry("Recently added row", onOff(s.homeShowAdded)) { vm.settings { copy(homeShowAdded = !homeShowAdded) } },
        Entry("Favorites row", onOff(s.homeShowFavorites)) { vm.settings { copy(homeShowFavorites = !homeShowFavorites) } },
        Entry("Hidden items", "${vm.hiddenItems().size}") { hiddenMenu(vm) },
    )
}

private fun libraryMenuSettings(vm: MainViewModel): List<Entry> {
    val s = vm.data.settings
    return listOf(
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
        Entry("Collections", "${vm.data.collections.size}") { collectionsMenu(vm) },
        Entry("Include all Android apps", onOff(s.libraryAllApps)) { vm.settings { copy(libraryAllApps = !libraryAllApps) } },
        Entry("Show hidden games", onOff(s.showHidden)) { vm.settings { copy(showHidden = !showHidden) } },
        Entry("Platform-colored tabs", onOff(s.coloredTabs)) { vm.settings { copy(coloredTabs = !coloredTabs) } },
        Entry("Open Pok\u00e9mon games with PokeDaisy", onOff(s.pokemonInPokeDaisy)) { vm.settings { copy(pokemonInPokeDaisy = !pokemonInPokeDaisy) } },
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

private fun controlsMenu(vm: MainViewModel): List<Entry> {
    val s = vm.data.settings
    return listOf(
        Entry("Swap A and B", onOff(s.swapAB)) { vm.settings { copy(swapAB = !swapAB) } },
        Entry("Interface sounds", onOff(s.uiSounds)) { vm.settings { copy(uiSounds = !uiSounds) } },
        Entry("Ambient background sound", onOff(s.ambient)) { vm.settings { copy(ambient = !ambient) } },
        Entry("Android system sounds", onOff(!s.muteSystemSounds)) { vm.settings { copy(muteSystemSounds = !muteSystemSounds) } },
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
    return listOf(
        Entry("Root access", if (com.mist.launcher.data.Root.granted(vm.context)) "Granted" else "Not used") { vm.useRoot() },
        Entry("Usage access", if (vm.hasUsageAccess) "Granted" else "Needed") { requestUsageAccess(vm) },
        Entry("Default home app", "Choose") { vm.start(Intent(Settings.ACTION_HOME_SETTINGS))?.let(vm::toast) },
        Entry("Android settings", "Open") { vm.start(Intent(Settings.ACTION_SETTINGS))?.let(vm::toast) },
    )
}

private class Category(val label: String, val entries: () -> List<Entry>)

/** Main menu down the left fifth, the options of the selected entry across the right four fifths. */
@Composable
fun SettingsScreen(vm: MainViewModel) {
    val s = vm.data.settings
    // Focus is not state: read the tick so the screen works out again where focus belongs after a menu closes.
    @Suppress("UNUSED_VARIABLE") val focusRequests = vm.focusTick
    val categories = listOf(
        Category("Home screen") { homeMenu(vm) },
        Category("Library") { libraryMenuSettings(vm) },
        Category("Artwork") { artworkMenuSettings(vm) },
        Category("Store") { storeMenu(vm) },
        Category("Controller and sound") { controlsMenu(vm) },
        Category("Theme") { themeMenu(vm) },
        Category("System") { systemMenu(vm) },
    )
    var selected by remember { mutableIntStateOf(0) }
    val options = categories[selected].entries()
    val keys = categories.map { "s:${it.label}" } + options.map { "o:${categories[selected].label}:${it.label}" }
    val target = vm.focusedKey?.takeIf { it in keys } ?: keys.first()

    Row(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.weight(0.2f).fillMaxHeight(),
            contentPadding = PaddingValues(start = Dimens.margin, end = 14.dp, top = 52.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(categories) { i, c ->
                val key = "s:${c.label}"
                ScreenFocusable(
                    vm, key, key == target, onClick = { selected = i }, modifier = Modifier.fillMaxWidth().revealRoom(vertical = 48.dp),
                    grow = 1.02f, focusedColor = Palette.accentDeep,
                    color = if (i == selected) androidx.compose.ui.graphics.lerp(Palette.card, Palette.accentDeep, 0.4f) else Palette.card,
                    onFocus = { selected = i },
                ) {
                    Text(c.label, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 14.dp), color = Palette.text, fontSize = 13.sp)
                }
            }
        }
        LazyColumn(
            Modifier.weight(0.8f).fillMaxHeight(),
            contentPadding = PaddingValues(start = 6.dp, end = 40.dp, top = 52.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(options, key = { "${categories[selected].label}:${it.label}" }) { o ->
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
        Entry("Server address", s.rommUrl.ifEmpty { "Not set" }) {
            vm.prompt("RomM address, for example http://192.168.1.20:8080") { v -> vm.settings { copy(rommUrl = v.trim()) } }
        },
        Entry("Username", s.rommUser.ifEmpty { "Not set" }) {
            vm.prompt("RomM username") { v -> vm.settings { copy(rommUser = v.trim()) } }
        },
        Entry("Password", if (s.rommPass.isEmpty()) "Not set" else "Saved") {
            vm.prompt("RomM password") { v -> vm.settings { copy(rommPass = v) } }
        },
        Entry("GameNative export folder", s.gnFolder.let { if (it.isEmpty()) "Not set" else RomScanner.folderLabel(it) }) { vm.openGnFolderPicker() },
        Entry("Sync GameNative library", "") { vm.syncGameNative() },
        Entry(
            "Steam account",
            when {
                s.steamRefresh.isEmpty() -> "Sign in with a QR code"
                else -> "${vm.data.steamLibrary.size} games, sync again"
            },
        ) { vm.openSteamLogin() },
        Entry("Sign out of Steam", "") { vm.signOutOfSteam() },
        Entry("Add GameNative game", "") { addGnFlow(vm) },
    ) + (if (s.rommUrl.isNotEmpty()) listOf(Entry("Disconnect") { vm.settings { copy(rommUrl = "", rommUser = "", rommPass = "") } }) else emptyList())
}

private fun themeMenu(vm: MainViewModel): List<Entry> {
    val s = vm.data.settings
    return listOf(
        Entry("OLED black menus", if (s.oled) "On" else "Off") { vm.settings { copy(oled = !oled) } },
        Entry("Glow color", s.glow.label) {
            choiceMenu(vm, "Glow color", com.mist.launcher.data.GlowColor.entries.map { it.label to it }, { vm.data.settings.glow }) { g ->
                vm.settings { copy(glow = g) }
            }
        },
        Entry("Joystick lights match glow", onOff(s.ledGlow)) { vm.settings { copy(ledGlow = !ledGlow) } },
        Entry("App switcher layout", if (s.switcherRow) "Sideways row" else "Grid") { vm.settings { copy(switcherRow = !switcherRow) } },
    ) +
        com.mist.launcher.sidepanel.StatusStrip.Icon.values().map { icon ->
            Entry("Status icon: ${icon.label}", if (icon.name in s.hiddenIcons) "Hidden" else "Shown") {
                vm.settings { copy(hiddenIcons = if (icon.name in hiddenIcons) hiddenIcons - icon.name else hiddenIcons + icon.name) }
            }
        }
}
