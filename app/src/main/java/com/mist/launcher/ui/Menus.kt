package com.mist.launcher.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.mist.launcher.MainViewModel
import com.mist.launcher.formatSpeed
import com.mist.launcher.Tab
import com.mist.launcher.data.DefaultPlatforms
import com.mist.launcher.data.Emulators
import com.mist.launcher.data.LogoFont
import com.mist.launcher.data.Platform
import com.mist.launcher.data.RomScanner
import com.mist.launcher.data.SortMode
import com.mist.launcher.data.splitList

private fun onOff(v: Boolean) = if (v) "On" else "Off"

/** A dropdown: lists every choice with a tick on the current one, instead of cycling through them. */
fun <T> choiceMenu(vm: MainViewModel, title: String, options: List<Pair<String, T>>, current: () -> T, pick: (T) -> Unit) =
    vm.push(
        Overlay.Menu({ title }) {
            options.map { (label, value) -> Entry(label, if (value == current()) "✓" else "") { vm.pop(); pick(value) } }
        }.also { menu -> menu.index = options.indexOfFirst { it.second == current() }.coerceAtLeast(0) },
    )

fun homeFilterMenu(vm: MainViewModel) = choiceMenu(
    vm, "Show on Home", com.mist.launcher.data.HomeFilter.entries.map { it.label to it }, { vm.data.settings.homeFilter },
) { f -> vm.settings { copy(homeFilter = f) } }

private fun <T> List<T>.next(current: T) = this[(indexOf(current) + 1) % size]

// ---- a single game ----

fun gameMenu(vm: MainViewModel, id: String) {
    vm.push(
        Overlay.Menu({ vm.item(id)?.title ?: "Game" }) {
            val item = vm.item(id) ?: return@Menu listOf(Entry("Back") { vm.pop() })
            val meta = item.meta
            buildList {
                if (item.rom != null && vm.data.settings.saveSyncEnabled && vm.data.settings.savesFolder.isNotEmpty()) {
                    add(Entry("Sync save with RomM") { vm.syncSave(item) })
                }
                if (item.rom != null || item.gn != null) {
                    val progress = vm.achievementsFor(id)
                    add(Entry("Achievements", progress?.let { "${it.unlocked}/${it.total}" } ?: "Not synced yet") { vm.openAchievements(id) })
                }
                add(Entry("Favorite", onOff(meta.favorite)) { vm.editMeta(id) { copy(favorite = !favorite) } })
                add(Entry("Rename", item.title) {
                    vm.prompt("Title (blank resets)", item.title) { t -> vm.editMeta(id) { copy(title = t.ifEmpty { null }) } }
                })
                add(Entry("Platform", item.platform.name) {
                    platformPicker(vm, "Move to platform") { p -> vm.editMeta(id) { copy(platformId = p) } }
                })
                add(Entry("Artwork", meta.sgdbName ?: "") { artworkMenu(vm, id) })
                if (item.rom != null) {
                    add(Entry("Emulator", meta.launch?.let { Emulators.describe(it, vm::appLabel) } ?: "Platform default") {
                        emulatorPicker(vm, "Emulator for this game", "Platform default") { s -> vm.editMeta(id) { copy(launch = s) } }
                    })
                }
                add(Entry("Collections", "${vm.data.collections.count { id in it.items }}") { membershipMenu(vm, id) })
                add(Entry("Hide", hideLabel(meta)) { hideMenu(vm, id) })
                if (item.pkg != null) {
                    add(Entry("App info") {
                        vm.closeOverlays()
                        val uri = Uri.parse("package:${item.pkg}")
                        vm.startPlain(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))?.let(vm::toast)
                    })
                    add(Entry("Uninstall", destructive = true) {
                        vm.closeOverlays()
                        vm.startPlain(Intent(Intent.ACTION_DELETE, Uri.parse("package:${item.pkg}")))?.let(vm::toast)
                    })
                }
                if (item.rom != null) {
                    add(Entry("Delete ROM file", destructive = true) {
                        vm.confirm(
                            "Permanently delete “${item.title}” from your ROMs folder? Files it references, " +
                                "such as .bin or .img data for a .cue, .gdi or .m3u, are not removed. This cannot be undone.",
                            "Delete",
                        ) {
                            vm.closeOverlays()
                            vm.deleteRom(item)
                        }
                    })
                }
            }
        },
    )
}

private fun hideLabel(meta: com.mist.launcher.data.Meta) = when {
    meta.hidden -> "Everywhere"
    meta.hiddenFromHome -> "From Home"
    else -> "Shown"
}

private fun hideMenu(vm: MainViewModel, id: String) = choiceMenu(
    vm, "Hide", listOf("Shown" to 0, "From Home" to 1, "Everywhere" to 2),
    { vm.item(id)?.meta?.let { m -> if (m.hidden) 2 else if (m.hiddenFromHome) 1 else 0 } ?: 0 },
) { v -> vm.editMeta(id) { copy(hiddenFromHome = v >= 1, hidden = v == 2) } }

private fun membershipMenu(vm: MainViewModel, id: String) = vm.menu("Collections") {
    vm.data.collections.map { c ->
        Entry(c.name, if (id in c.items) "✓" else "") {
            vm.editCollection(c.id) { it.copy(items = if (id in it.items) it.items - id else it.items + id) }
        }
    } + Entry("+ New collection") {
        vm.prompt("Collection name") { if (it.isNotEmpty()) vm.createCollection(it, id) }
    } + Entry("Done") { vm.pop() }
}

/** Platforms grouped under a header for each maker, in the order [DefaultPlatforms] itself groups them. */
private val platformFamilies = listOf(
    "Nintendo" to setOf("nes", "snes", "gb", "gbc", "gba", "n64", "nds", "3ds", "gc", "wii", "switch", "wiiu", "virtualboy"),
    "Sony" to setOf("psx", "ps2", "psp", "ps3", "ps4", "ps5", "vita"),
    "Sega" to setOf("genesis", "sms", "gg", "saturn", "dc"),
    "SNK" to setOf("neogeo", "ngp"),
    "Microsoft" to setOf("xbox", "xbox360", "xboxone", "xboxseries"),
    "Atari" to setOf("atari2600", "atari5200", "atari7800", "jaguar", "lynx"),
    "Other systems" to setOf("pce", "3do", "amiga", "c64", "spectrum", "msx", "colecovision", "intellivision", "wonderswan", "scummvm", "arcade"),
)

private fun familyOf(id: String): String? = platformFamilies.firstOrNull { id in it.second }?.first

/** A header before the first of each family, by whatever order the platforms are actually in. */
private fun List<Platform>.withFamilyHeaders(entry: (Platform) -> Entry): List<Entry> {
    var last: String? = null
    return flatMap { p ->
        val family = familyOf(p.id)
        val header = if (family != null && family != last) listOf(Entry(family.uppercase(), header = true)) else emptyList()
        last = family
        header + entry(p)
    }
}

private fun platformPicker(vm: MainViewModel, title: String, pick: (String) -> Unit) = vm.menu(title) {
    vm.data.platforms.withFamilyHeaders { p -> Entry(p.name, p.short) { vm.pop(); pick(p.id) } }
}

private fun emulatorPicker(vm: MainViewModel, title: String, defaultLabel: String?, pick: (String?) -> Unit) = vm.menu(title) {
    buildList {
        if (defaultLabel != null) add(Entry(defaultLabel) { vm.pop(); pick(null) })
        Emulators.standalone.forEach { e ->
            add(Entry(e.name, if (vm.appLabel(e.pkg) != null) "Installed" else "") { vm.pop(); pick("emu:${e.id}") })
        }
        add(Entry("RetroArch core…") {
            vm.pop()
            vm.menu("RetroArch core") {
                Emulators.commonCores.map { core -> Entry(core) { vm.pop(); pick("ra:$core") } } +
                    Entry("Type a core name…") {
                        vm.pop()
                        vm.prompt("Core name, e.g. snes9x") { if (it.isNotEmpty()) pick("ra:$it") }
                    }
            }
        })
        add(Entry("Another app…") {
            vm.pop()
            vm.menu("Open ROMs with") {
                vm.apps.sortedBy { it.label.lowercase() }.map { a -> Entry(a.label) { vm.pop(); pick("view:${a.pkg}") } }
            }
        })
    }
}

// ---- library ----

private fun nextSort(vm: MainViewModel) = vm.settings { copy(sort = SortMode.entries.next(sort)) }

fun cycleSort(vm: MainViewModel) {
    nextSort(vm)
    vm.focusedKey = null
    vm.requestFocus()
}

fun searchLibrary(vm: MainViewModel) = vm.prompt("Search library", vm.search) {
    vm.search = it
    vm.focusedKey = null
    vm.requestFocus()
}

/** Adds a game that lives in GameNative: asks for a name, where GameNative keeps it, then its id or file. */
/** The download queue: what is running with its speed, what is waiting, and what has finished. */
fun downloadsMenu(vm: MainViewModel) {
    vm.menu("Downloads") {
        val games = vm.downloads.toList()
        val firmware = vm.firmwareDownloads.toList()
        val active = (games.firstOrNull { it.state == MainViewModel.Download.State.ACTIVE }?.speed ?: 0L) +
            (firmware.firstOrNull { it.state == MainViewModel.FirmwareDownload.State.ACTIVE }?.speed ?: 0L)
        buildList {
            if (games.isEmpty() && firmware.isEmpty()) add(Entry("Nothing in the queue") { vm.pop() })
            if (firmware.isNotEmpty()) add(Entry("Games", header = true))
            games.forEach { d ->
                val value = when (d.state) {
                    MainViewModel.Download.State.ACTIVE -> (if (d.percent >= 0) "${d.percent}%  " else "") + formatSpeed(d.speed)
                    MainViewModel.Download.State.QUEUED -> "Waiting"
                    MainViewModel.Download.State.DONE -> "Done"
                    MainViewModel.Download.State.FAILED -> d.error.ifEmpty { "Failed" }
                }
                add(Entry(d.game.name, value) {
                    vm.menu(d.game.name) {
                        buildList {
                            add(Entry("Back") { vm.pop() })
                            if (d.state == MainViewModel.Download.State.QUEUED) {
                                add(Entry("Download next") { vm.pop(); vm.moveDownloadUp(d) })
                            }
                            if (d.state == MainViewModel.Download.State.FAILED) {
                                add(Entry("Retry") { vm.pop(); vm.retryDownload(d) })
                            }
                            val running = d.state == MainViewModel.Download.State.ACTIVE || d.state == MainViewModel.Download.State.QUEUED
                            add(Entry(if (running) "Cancel download" else "Remove from list") { vm.pop(); vm.cancelDownload(d) })
                        }
                    }
                })
            }
            if (firmware.isNotEmpty()) {
                add(Entry("BIOS and firmware", header = true))
                firmware.forEach { d ->
                    val value = when (d.state) {
                        MainViewModel.FirmwareDownload.State.ACTIVE -> (if (d.percent >= 0) "${d.percent}%  " else "") + formatSpeed(d.speed)
                        MainViewModel.FirmwareDownload.State.QUEUED -> "Waiting"
                        MainViewModel.FirmwareDownload.State.DONE -> "Done"
                        MainViewModel.FirmwareDownload.State.FAILED -> d.error.ifEmpty { "Failed" }
                    }
                    add(Entry(d.firmware.fileName, value) {
                        vm.menu(d.firmware.fileName) {
                            buildList {
                                add(Entry("Back") { vm.pop() })
                                if (d.state == MainViewModel.FirmwareDownload.State.QUEUED) {
                                    add(Entry("Download next") { vm.pop(); vm.moveFirmwareUp(d) })
                                }
                                if (d.state == MainViewModel.FirmwareDownload.State.FAILED) {
                                    add(Entry("Retry") { vm.pop(); vm.retryFirmwareDownload(d) })
                                }
                                val running = d.state == MainViewModel.FirmwareDownload.State.ACTIVE || d.state == MainViewModel.FirmwareDownload.State.QUEUED
                                add(Entry(if (running) "Cancel download" else "Remove from list") { vm.pop(); vm.cancelFirmwareDownload(d) })
                            }
                        }
                    })
                }
            }
            if (games.any { it.state == MainViewModel.Download.State.DONE || it.state == MainViewModel.Download.State.FAILED } ||
                firmware.any { it.state == MainViewModel.FirmwareDownload.State.DONE || it.state == MainViewModel.FirmwareDownload.State.FAILED }
            ) {
                add(Entry("Clear finished") { vm.clearFinishedDownloads(); vm.clearFinishedFirmware() })
            }
            if (active > 0) add(Entry("Total speed", formatSpeed(active)) {})
        }
    }
}

/** Platforms with BIOS or firmware listed on the RomM server; pick one to see its files. */
fun biosMenu(vm: MainViewModel) {
    if (!vm.rommConfigured) {
        vm.toast("Connect to RomM in Settings first.")
        return
    }
    vm.loadRommPlatforms()
    vm.menu("BIOS and firmware") {
        val platforms = vm.rommPlatforms
        when {
            platforms == null -> listOf(Entry("Looking\u2026") {})
            platforms.isEmpty() -> listOf(Entry("Couldn't reach RomM") {})
            else -> platforms.map { p -> Entry(p.name, "${p.count} games") { biosFirmwareMenu(vm, p) } }
        }
    }
}

private fun biosFirmwareMenu(vm: MainViewModel, platform: com.mist.launcher.data.Romm.Platform) {
    vm.loadRommFirmware(platform.id)
    vm.menu(platform.name) {
        val list = vm.rommFirmware[platform.id]
        buildList {
            when {
                list == null -> add(Entry("Looking\u2026") {})
                list.isEmpty() -> add(Entry("Nothing listed for this platform") {})
                else -> list.forEach { fw ->
                    add(
                        Entry(fw.fileName, (if (fw.verified) "Verified \u00b7 " else "") + size(fw.sizeBytes)) {
                            vm.downloadFirmware(fw)
                        },
                    )
                }
            }
        }
    }
}

fun addGnFlow(vm: MainViewModel) = vm.prompt("Game name") { name ->
    if (name.isNotBlank()) {
        choiceMenu(
            vm, "Where does GameNative list it?",
            listOf("Custom game" to "CUSTOM_GAME", "Steam" to "STEAM", "GOG" to "GOG", "Epic" to "EPIC"), { "CUSTOM_GAME" },
        ) { source ->
            vm.prompt("GameNative id (a number), or the game's .exe path as GameNative has it") { ref -> vm.addGnGame(name.trim(), source, ref.trim()) }
        }
    }
}

fun libraryMenu(vm: MainViewModel) = vm.menu("Library") {
    val s = vm.data.settings
    val tab = vm.currentTab
    buildList {
        add(Entry("Sort by", s.sort.label + if (s.sortReversed) " (reversed)" else "") { sortMenu(vm) })
        add(Entry("+ New collection") {
            vm.prompt("Collection name") { if (it.isNotEmpty()) vm.tabKey = "c:" + vm.createCollection(it) }
        })
        if (tab is Tab.Collection) add(Entry("Edit this collection") { collectionMenu(vm, tab.id) })
        if (tab is Tab.OfPlatform) add(Entry("Edit this platform") { platformMenu(vm, tab.id) })
        add(Entry("Manage collections") { collectionsMenu(vm) })
        add(Entry("Manage platforms") { platformsMenu(vm) })
        add(Entry("Rescan ROMs") { vm.closeOverlays(); vm.rescan() })
        add(Entry("Show or hide pills", "${vm.allTabs.size - vm.tabs.size} hidden") { tabsMenu(vm) })
        add(Entry("Platform-colored tabs", onOff(s.coloredTabs)) { vm.settings { copy(coloredTabs = !coloredTabs) } })
        add(Entry("Scrape artwork", vm.artStatus ?: "") { scrapeMenu(vm) })
        add(Entry("Show hidden", onOff(s.showHidden)) { vm.settings { copy(showHidden = !showHidden) } })
    }
}

private fun sortMenu(vm: MainViewModel) = vm.menu("Sort by") {
    val s = vm.data.settings
    buildList {
        add(Entry("Reverse order", onOff(s.sortReversed)) { vm.settings { copy(sortReversed = !sortReversed) } })
        addAll(SortMode.entries.map { m -> Entry(m.label, if (m == s.sort) "✓" else "") { vm.settings { copy(sort = m) }; vm.pop() } })
        add(Entry("Back") { vm.pop() })
    }
}

/** Every Library pill with whether it is on show; A flips it. */
fun tabsMenu(vm: MainViewModel) = vm.menu("Library pills") {
    vm.allTabs.map { t ->
        Entry(t.label, if (t.key in vm.data.settings.hiddenTabs) "Hidden" else "Shown") { vm.toggleTabHidden(t.key) }
    } + Entry("Back") { vm.pop() }
}

fun collectionsMenu(vm: MainViewModel) = vm.menu("Collections") {
    vm.data.collections.map { c -> Entry(c.name, "${c.items.size} games") { collectionMenu(vm, c.id) } } +
        Entry("+ New collection") { vm.prompt("Collection name") { if (it.isNotEmpty()) vm.createCollection(it) } } +
        Entry("Back") { vm.pop() }
}

fun collectionMenu(vm: MainViewModel, id: String) {
    fun current() = vm.data.collections.firstOrNull { it.id == id }
    vm.push(
        Overlay.Menu({ current()?.name ?: "Collection" }) {
            val c = current() ?: return@Menu listOf(Entry("Back") { vm.pop() })
            listOf(
                Entry("Rename", c.name) {
                    vm.prompt("Collection name", c.name) { n -> if (n.isNotEmpty()) vm.editCollection(id) { it.copy(name = n) } }
                },
                Entry("Add or remove games", "${c.items.size}") { collectionGames(vm, id) },
                Entry("Move earlier") { vm.moveCollection(id, -1) },
                Entry("Move later") { vm.moveCollection(id, 1) },
                Entry("Delete collection") {
                    vm.confirm("Delete \"${c.name}\"? Games stay in your library.", "Delete") {
                        vm.pop()
                        vm.deleteCollection(id)
                    }
                },
                Entry("Back") { vm.pop() },
            )
        },
    )
}

private fun collectionGames(vm: MainViewModel, id: String) = vm.menu("Games in collection") {
    val c = vm.data.collections.firstOrNull { it.id == id }
    listOf(Entry("Done") { vm.pop() }) + vm.collectionChoices().map { item ->
        val member = c != null && item.id in c.items
        Entry(item.title, (if (member) "✓ " else "") + item.platform.short) {
            vm.editCollection(id) { it.copy(items = if (item.id in it.items) it.items - item.id else it.items + item.id) }
        }
    }
}

fun platformsMenu(vm: MainViewModel) = vm.menu("Platforms") {
    vm.data.platforms.withFamilyHeaders { p -> Entry(p.name, if (p.hidden) "Hidden" else p.short) { platformMenu(vm, p.id) } } +
        Entry("+ New platform") { vm.prompt("Platform name") { if (it.isNotEmpty()) platformMenu(vm, vm.createPlatform(it)) } } +
        Entry("Group by family") { vm.sortPlatformsByFamily() } +
        Entry("Restore deleted defaults") { vm.restoreDefaultPlatforms() } +
        Entry("Back") { vm.pop() }
}

private val tileColors = listOf(
    0xFFC0392B, 0xFFD35400, 0xFFB9770E, 0xFF6B8E23, 0xFF1E8449, 0xFF16A085,
    0xFF2E86C1, 0xFF1F4E9A, 0xFF4B3F9E, 0xFF7D5BA6, 0xFFAF7AC5, 0xFF566573,
)
private val colorNames = listOf(
    "Red", "Orange", "Amber", "Olive", "Green", "Teal", "Blue", "Navy", "Indigo", "Purple", "Lilac", "Slate",
)

fun platformMenu(vm: MainViewModel, id: String) {
    fun current() = vm.data.platforms.firstOrNull { it.id == id }
    vm.push(
        Overlay.Menu({ current()?.name ?: "Platform" }) {
            val p = current() ?: return@Menu listOf(Entry("Back") { vm.pop() })
            buildList {
                add(Entry("Name", p.name) {
                    vm.prompt("Platform name", p.name) { v -> if (v.isNotEmpty()) vm.editPlatform(id) { copy(name = v) } }
                })
                add(Entry("Short label", p.short) {
                    vm.prompt("Short label", p.short) { v -> if (v.isNotEmpty()) vm.editPlatform(id) { copy(short = v.take(6)) } }
                })
                val brand = DefaultPlatforms.firstOrNull { it.id == id }
                val palette = listOfNotNull(brand?.color) + tileColors
                add(Entry("Color", if (p.color == brand?.color) "Brand" else colorNames.getOrElse(tileColors.indexOf(p.color)) { "Custom" }) {
                    val labelled = palette.mapIndexed { i, c ->
                        (if (brand != null && i == 0) "Brand" else colorNames[tileColors.indexOf(c).coerceAtLeast(0)]) to c
                    }
                    choiceMenu(vm, "Color", labelled, { current()?.color ?: p.color }) { c -> vm.editPlatform(id) { copy(color = c) } }
                })
                add(Entry("Wordmark", p.display) {
                    vm.prompt("Logo-style name", p.display) { v -> if (v.isNotEmpty()) vm.editPlatform(id) { copy(wordmark = v) } }
                })
                add(Entry("Font style", LogoFont.of(p.font).label) {
                    choiceMenu(vm, "Font style", LogoFont.entries.map { it.label to it.key }, { current()?.font ?: p.font }) { k ->
                        vm.editPlatform(id) { copy(font = k) }
                    }
                })
                if (brand != null && (p.color != brand.color || p.wordmark != brand.wordmark || p.font != brand.font)) {
                    add(Entry("Reset to brand style") {
                        vm.editPlatform(id) { copy(color = brand.color, wordmark = brand.wordmark, font = brand.font) }
                    })
                }
                if (!p.builtIn) {
                    add(Entry("File extensions", p.extensions.joinToString(" ")) {
                        vm.prompt("Extensions, space separated", p.extensions.joinToString(" ")) { v ->
                            vm.editPlatform(id) { copy(extensions = splitList(v)) }
                        }
                    })
                    add(Entry("Folder names", p.folders.joinToString(" ")) {
                        vm.prompt("Folder names, space separated", p.folders.joinToString(" ")) { v ->
                            val names = splitList(v).map { f -> f.filter { it.isLetterOrDigit() } }
                            vm.editPlatform(id) { copy(folders = names) }
                        }
                    })
                    val first = p.launch.split(',').first()
                    add(Entry("Emulator", if (first.isEmpty()) "None" else Emulators.describe(first, vm::appLabel)) {
                        emulatorPicker(vm, "Emulator for ${p.name}", null) { s -> if (s != null) vm.editPlatform(id) { copy(launch = s) } }
                    })
                    val default = DefaultPlatforms.firstOrNull { it.id == id }
                    if (default != null && default.launch != p.launch) {
                        add(Entry("Reset emulator to automatic") { vm.editPlatform(id) { copy(launch = default.launch) } })
                    }
                }
                add(Entry("Hidden in library", onOff(p.hidden)) { vm.editPlatform(id) { copy(hidden = !hidden) } })
                add(Entry("Move earlier") { vm.movePlatform(id, -1) })
                add(Entry("Move later") { vm.movePlatform(id, 1) })
                if (!p.builtIn) {
                    add(Entry("Delete platform") {
                        vm.confirm("Delete \"${p.name}\"? Its games move to Unsorted.", "Delete") {
                            vm.pop()
                            vm.deletePlatform(id)
                        }
                    })
                    add(Entry("Rescan ROMs to apply") { vm.closeOverlays(); vm.rescan() })
                }
                add(Entry("Back") { vm.pop() })
            }
        },
    )
}

// ---- folders ----

fun romFoldersMenu(vm: MainViewModel) = vm.menu("ROM folders (Mist can only read these)") {
    vm.data.romFolders.map { folder ->
        Entry(RomScanner.folderLabel(folder), "Remove") {
            vm.confirm("Remove this folder and give up access to it? No files are deleted.", "Remove") {
                vm.removeRomFolder(folder)
            }
        }
    } + Entry("+ Choose ROMs folder") { vm.openFolderPicker() } +
        Entry("Rescan now") { vm.closeOverlays(); vm.rescan() } +
        Entry("Back") { vm.pop() }
}

fun hiddenMenu(vm: MainViewModel) = vm.menu("Hidden items (select to unhide)") {
    vm.hiddenItems().map { item ->
        Entry(item.title, if (item.meta.hidden) "Everywhere" else "Home") {
            vm.editMeta(item.id) { copy(hidden = false, hiddenFromHome = false) }
        }
    } + Entry("Back") { vm.pop() }
}
