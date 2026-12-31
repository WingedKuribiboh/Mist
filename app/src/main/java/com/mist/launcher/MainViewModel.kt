package com.mist.launcher

import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toBitmap
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mist.launcher.data.*
import com.mist.launcher.ui.Entry
import com.mist.launcher.ui.Overlay
import com.mist.launcher.ui.confirm
import com.mist.launcher.ui.menu
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import org.json.JSONObject

/** The Android app that plays Steam games. */
fun formatSpeed(bytesPerSecond: Long): String = when {
    bytesPerSecond <= 0 -> "—"
    bytesPerSecond >= 1_048_576 -> "%.1f MB/s".format(bytesPerSecond / 1_048_576.0)
    else -> "${bytesPerSecond / 1024} KB/s"
}

const val GAMENATIVE = "app.gamenative"

enum class Section(val label: String) { HOME("Home"), LIBRARY("Library"), DISCORD("Discord"), STORE("Store"), SETTINGS("Settings") }

data class Item(
    val id: String,
    val title: String,
    val platform: Platform,
    val meta: Meta,
    val rom: Rom? = null,
    val pkg: String? = null,
    val isGame: Boolean = true,
    val added: Long = 0,
    val lastPlayed: Long = meta.lastPlayed,
    /** Set for Steam games, which GameNative starts by app id. */
    val gn: com.mist.launcher.data.SteamGame? = null,
)

sealed interface Tab {
    val key: String
    val label: String

    data object All : Tab {
        override val key = "all"
        override val label = "All Games"
    }

    data object Favorites : Tab {
        override val key = "fav"
        override val label = "Favorites"
    }

    data class Collection(val id: String, override val label: String) : Tab {
        override val key = "c:$id"
    }

    data class OfPlatform(val id: String, override val label: String) : Tab {
        override val key = "p:$id"
    }
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    val context get() = getApplication<Application>()

    var data by mutableStateOf(store.load())
        private set

    private val setupPrefs = app.getSharedPreferences("mist_setup", android.content.Context.MODE_PRIVATE)

    /** The page of the guided setup on screen, or null when it is not running. */
    var setupStep by mutableStateOf(firstSetupStep())
        private set

    /** Counts returns to Mist, so that setup can read again what was changed on Android's screens. */
    var resumes by mutableIntStateOf(0)

    /**
     * A new install starts the setup and stays in it until finished, picking up where it was after a restart;
     * one that already has games never sees it.
     */
    private fun firstSetupStep(): com.mist.launcher.ui.SetupStep? {
        val fresh = data.romFolders.isEmpty() && data.meta.isEmpty() && data.settings.rommUrl.isEmpty()
        val pending = setupPrefs.getBoolean("pending", fresh)
        setupPrefs.edit().putBoolean("pending", pending).apply()
        if (!pending) return null
        val at = setupPrefs.getString("step", null)
        return com.mist.launcher.ui.SetupStep.entries.firstOrNull { it.name == at } ?: com.mist.launcher.ui.SetupStep.WELCOME
    }

    fun startSetup() {
        go(Section.HOME)
        setupStep = com.mist.launcher.ui.SetupStep.WELCOME
        focusedKey = null
        requestFocus()
    }

    fun setupMove(by: Int) {
        val step = setupStep ?: return
        val to = com.mist.launcher.ui.SetupStep.entries.getOrNull(step.ordinal + by) ?: return
        setupStep = to
        setupPrefs.edit().putString("step", to.name).apply()
        focusedKey = null
        requestFocus()
    }

    /** The modules need a restart, which setup leaves until it is over. */
    val restartNeeded get() = setupPrefs.getBoolean("restartAtEnd", false) || modules?.let { it.systemPending || it.needsRestart } == true

    fun finishSetup() {
        val restart = restartNeeded
        setupPrefs.edit().putBoolean("pending", false).remove("step").remove("restartAtEnd").apply()
        setupStep = null
        go(Section.HOME)
        refresh()
        // Once Home has settled on its first game, so that it still has it when the prompt is dismissed.
        if (restart) viewModelScope.launch {
            delay(700)
            com.mist.launcher.ui.confirmRestart(this@MainViewModel)
        }
    }

    /** One of Android's own settings screens, without the launch animation games get. */
    fun openSystem(intent: android.content.Intent) {
        runCatching { context.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { toast("This device has no screen for that.") }
    }
    var apps by mutableStateOf(emptyList<InstalledApp>())
        private set
    private var usage by mutableStateOf(emptyMap<String, Long>())
    var hasUsageAccess by mutableStateOf(false)
        private set
    var scanning by mutableStateOf(false)
        private set

    var section by mutableStateOf(Section.HOME)
        private set
    var tabKey by mutableStateOf(Tab.All.key)
    var search by mutableStateOf("")

    val overlays = mutableStateListOf<Overlay>()

    /** The game whose own achievements are shown full-screen, from its own "Achievements" game-options
     * entry; null the rest of the time. A small popup [Overlay] would cramp a list that can run past a
     * hundred rows (Vampire Survivors' own 501, say), each with its own description, so this is a whole
     * screen of its own rather than another [Overlay.Menu]. */
    var achievementsItemId by mutableStateOf<String?>(null)
        private set

    fun openAchievements(id: String) {
        closeOverlays()
        achievementsItemId = id
        syncAchievements(quiet = true)
    }

    fun closeAchievements() {
        achievementsItemId = null
        requestFocus()
    }

    /** Bumped whenever the screen should pull focus back to its remembered item. */
    var focusTick by mutableIntStateOf(0)
        private set
    var focusedKey: String? = null

    /** The focus request already carried out; a tile that scrolls back into view must not repeat it and pull focus away. */
    var focusHandledTick = -1

    /** Counts every time a screen item takes focus, so a delayed retry can tell whether focus has already moved on. */
    var focusGains = 0
    /** The colour behind the current page, when it has one of its own. */
    var pageTint by mutableStateOf<androidx.compose.ui.graphics.Color?>(null)

    /**
     * Set by the Library. Parks focus out of sight before its tiles are replaced; otherwise Android hands
     * focus to the first pill for a moment, which flashes.
     */
    var parkFocus: (() -> Unit)? = null

    /** Set by the screen that has a long alphabetical list; L2 and R2 call it to skip to the previous or next letter. */
    var letterJump: ((Int) -> Unit)? = null

    /** What the Y button does for the item that currently has focus. */
    var focusedOptions: (() -> Unit)? = null

    private var saveJob: Job? = null

    /** The game whose background art is on show. */
    var highlightId by mutableStateOf<String?>(null)

    /** Which category Settings has open, down its left column. Kept here rather than as the
     * screen's own remembered state: a setting that touches the whole theme recomposes so much of
     * the tree at once that a plain remember there can lose its value given just the wrong timing. */
    var settingsCategory by mutableIntStateOf(0)

    /** Progress text while artwork is downloading, otherwise null. */
    var artStatus by mutableStateOf<String?>(null)
        private set
    private var scrapeJob: Job? = null
    private val artwork = ArtworkStore(app)

    /** Progress text while achievements are syncing, otherwise null. */
    var achievementsStatus by mutableStateOf<String?>(null)
        private set
    private var achievementsJob: Job? = null

    fun update(change: (AppData) -> AppData) {
        data = change(data)
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(300)
            val snapshot = data
            withContext(Dispatchers.IO) { store.save(snapshot) }
        }
    }

    fun flush() {
        saveJob?.cancel()
        store.save(data)
    }

    fun settings(change: Settings.() -> Settings) = update { it.copy(settings = it.settings.change()) }

    fun refresh() {
        hasUsageAccess = Apps.hasUsageAccess(context)
        viewModelScope.launch {
            val days = data.settings.homeDays
            val (list, used) = withContext(Dispatchers.IO) { Apps.installed(context) to Apps.recentlyUsed(context, days) }
            // On first load the recents may only appear now, so let the screen pick its default again.
            if (apps.isEmpty()) focusedKey = null
            apps = list
            usage = used
            requestFocus()
            rebuildPlayingIndex()
        }
    }

    fun requestFocus() {
        focusTick++
    }

    /** Set by the Store while it shows a platform, collection or search, so B steps out of it first. */
    var storeBack: (() -> Boolean)? = null

    /** True while Discord's web app is shown inside the Discord tab. */
    var discordWeb by mutableStateOf(false)

    /** Where the web client opens, and the page it is showing now (for pinning). */
    var discordStart by mutableStateOf("https://discord.com/app")
    var discordPage by mutableStateOf<com.mist.launcher.data.DiscordLink?>(null)

    fun openDiscord(url: String = "https://discord.com/app") {
        discordStart = url
        discordPage = null
        discordWeb = true
    }

    private fun sameLink(a: com.mist.launcher.data.DiscordLink, b: com.mist.launcher.data.DiscordLink) = a.url == b.url

    /** Remembers a page the web client showed, newest first, without duplicating a pinned one. */
    fun recordDiscord(link: com.mist.launcher.data.DiscordLink) {
        discordPage = link
        update { d -> d.copy(discordRecent = (listOf(link) + d.discordRecent.filterNot { sameLink(it, link) }).take(8)) }
    }

    fun isPinned(link: com.mist.launcher.data.DiscordLink) = data.discordPins.any { sameLink(it, link) }

    fun togglePin(link: com.mist.launcher.data.DiscordLink) {
        val pinned = isPinned(link)
        update { d -> d.copy(discordPins = if (pinned) d.discordPins.filterNot { sameLink(it, link) } else d.discordPins + link) }
        toast(if (pinned) "Unpinned ${link.name}" else "Pinned ${link.name}")
    }

    var sidebarOpen by mutableStateOf(false)
        private set
    /** The menu while it is up, so that the controller can drive it. */
    var sideMenu: com.mist.launcher.sidepanel.MenuView? = null

    fun openSidebar() {
        if (overlays.isEmpty() && setupStep == null && achievementsItemId == null) sidebarOpen = true
    }

    fun closeSidebar() {
        sidebarOpen = false
        requestFocus()
    }

    fun toggleSidebar() {
        com.mist.launcher.ui.Sounds.play(if (sidebarOpen) com.mist.launcher.ui.Sounds.Cue.BACK else com.mist.launcher.ui.Sounds.Cue.OPEN)
        if (sidebarOpen) closeSidebar() else openSidebar()
    }

    /** Bumped whenever Home should start again from its first tile. */
    var homeResetTick by mutableIntStateOf(0)
        private set

    fun resetHome() {
        homeResetTick++
        focusedKey = null
        highlightId = null
        requestFocus()
    }

    fun go(target: Section) {
        if (target == Section.HOME) resetHome()
        // The Discord entry opens the Discord app itself; without it the web client opens in Mist.
        if (target == Section.DISCORD) {
            sidebarOpen = false
            if (openPackage("com.discord") == null) return
            focusedKey = null
            focusedOptions = null
            openDiscord()
            section = Section.DISCORD
            requestFocus()
            return
        }
        sidebarOpen = false
        if (target == section) {
            requestFocus()
            return
        }
        focusedKey = null
        focusedOptions = null
        discordWeb = false
        steamWeb = false
        section = target
        requestFocus()
    }

    fun cycleSection(step: Int) {
        val all = Section.entries
        go(all[(section.ordinal + step + all.size) % all.size])
    }

    fun push(overlay: Overlay) {
        com.mist.launcher.ui.Sounds.play(com.mist.launcher.ui.Sounds.Cue.OPEN)
        overlays.add(overlay)
    }

    fun pop() {
        overlays.removeLastOrNull()
        if (overlays.isEmpty()) requestFocus()
    }

    fun closeOverlays() {
        overlays.clear()
        requestFocus()
    }

    fun back() {
        if (overlays.isEmpty() && setupStep != null) {
            com.mist.launcher.ui.Sounds.play(com.mist.launcher.ui.Sounds.Cue.BACK)
            if (steamWeb) {
                steamWeb = false
                requestFocus()
            } else {
                setupMove(-1)
            }
            return
        }
        if (overlays.isNotEmpty() || sidebarOpen || discordWeb || achievementsItemId != null || section != Section.HOME) {
            com.mist.launcher.ui.Sounds.play(com.mist.launcher.ui.Sounds.Cue.BACK)
        }
        when {
            overlays.isNotEmpty() -> pop()
            achievementsItemId != null -> closeAchievements()
            sidebarOpen -> closeSidebar()
            discordWeb -> { discordWeb = false; requestFocus() }
            steamWeb -> { steamWeb = false; requestFocus() }
            section == Section.STORE && storeBack?.invoke() == true -> {}
            section == Section.LIBRARY && search.isNotEmpty() -> {
                search = ""
                requestFocus()
            }
            section != Section.HOME -> go(Section.HOME)
        }
    }

    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    /** What root or the modules are busy with, shown in place of their status. */
    var rootWork by mutableStateOf<String?>(null)
        private set

    /** The state of Mist's modules, once it has been read with root. */
    var modules by mutableStateOf<com.mist.launcher.data.Modules.State?>(null)
        private set

    private suspend fun askForRoot(): Boolean {
        rootWork = "Waiting for Magisk\u2026"
        val ok = withContext(Dispatchers.IO) { com.mist.launcher.data.Root.setUp(context) }
        rootWork = null
        if (!ok) toast("Root was refused. Allow Mist in Magisk's Superuser tab, then try again.")
        refresh()
        return ok
    }

    /** Asks Magisk for root and, if given, sets up Mist's own access. */
    fun useRoot() {
        if (rootWork != null) return
        viewModelScope.launch {
            if (askForRoot()) {
                toast("Root allowed: Mist has set up its access.")
                readModules()
            }
        }
    }

    private suspend fun readModules() {
        modules = withContext(Dispatchers.IO) { com.mist.launcher.data.Modules.state(context) }
    }

    /** Only once root has been allowed, so that looking never brings up Magisk's prompt. */
    fun checkModules() {
        if (!com.mist.launcher.data.Root.granted(context) || rootWork != null) return
        viewModelScope.launch { readModules() }
    }

    /** Magisk itself, tracked the same way the Android store tracks any other app by its release page. */
    val magiskEntry = Obtainium.Entry("com.topjohnwu.magisk", "Magisk", "https://github.com/topjohnwu/Magisk", JSONObject())

    fun magiskInstalled() = context.packageManager.getLaunchIntentForPackage(magiskEntry.id) != null

    fun checkMagisk() {
        if (!magiskInstalled() && AndroidApps.latest[magiskEntry.id] == null) AndroidApps.check(magiskEntry)
    }

    /**
     * Downloads Magisk's latest release and hands it to Android's own installer, which the user
     * approves; Mist never has root yet at this point, so there is no silent path here.
     */
    fun installMagisk() {
        val release = (AndroidApps.latest[magiskEntry.id] as? AndroidApps.Latest.Found)?.release
        if (release == null) {
            toast("Still looking for the latest Magisk release…")
            AndroidApps.check(magiskEntry)
            return
        }
        AndroidApps.download(
            context, magiskEntry, release, release.best, say = ::toast,
            mismatch = { found, goOn -> confirm("This file is $found, not Magisk. Install it anyway?", "Install") { closeOverlays(); goOn() } },
        )
    }

    /** Installs the system module and turns on the LSPosed one, asking for root first if need be. */
    fun setUpModules(reinstall: Boolean = false) {
        if (rootWork != null) return
        viewModelScope.launch {
            if (!askForRoot()) return@launch
            rootWork = "Setting up\u2026"
            val problems = mutableListOf<String>()
            var changed = false
            withContext(Dispatchers.IO) {
                val modules = com.mist.launcher.data.Modules
                val before = modules.state(context) ?: return@withContext
                if (modules.systemSupported && (reinstall || !before.systemInstalled || before.systemDisabled)) {
                    modules.installSystem(context)?.let { problems += it } ?: run { changed = true }
                }
                if (before.framework && (!before.enabled || !before.scoped)) {
                    modules.enableHooks(context)?.let { problems += it } ?: run { changed = true }
                }
                if (!before.framework) problems += "The quick panel needs LSPosed (Vector). Install it in Magisk, then run this again."
            }
            readModules()
            rootWork = null
            when {
                problems.isNotEmpty() -> toast(problems.joinToString("\n"))
                !changed -> toast("The modules are already set up.")
            }
            if (changed) {
                if (setupStep == null) {
                    com.mist.launcher.ui.confirmRestart(this@MainViewModel)
                } else {
                    setupPrefs.edit().putBoolean("restartAtEnd", true).apply()
                    toast("Done. Setup will offer a restart at the end.")
                }
            }
        }
    }

    /** The controller can change its own button layout, as the Retroid's can. */
    val hasLayoutSwitch get() = runCatching { android.provider.Settings.System.getInt(context.contentResolver, "temp_abxy_layout_mode", -1) }.getOrDefault(-1) >= 0

    /** The quick panel's "Auto Nintendo layout", which lives in Android's settings so that SystemUI can read it. */
    var autoLayout by mutableStateOf(readAutoLayout())
        private set

    private fun readAutoLayout() = runCatching { android.provider.Settings.System.getInt(context.contentResolver, "mist_auto_layout", 0) == 1 }.getOrDefault(false)

    fun checkAutoLayout() {
        autoLayout = readAutoLayout()
    }

    fun toggleAutoLayout() {
        if (!com.mist.launcher.data.Root.available() && !com.mist.launcher.data.Root.tempRootAvailable()) return toast("Auto Nintendo layout needs root.")
        if (rootWork != null) return
        viewModelScope.launch {
            if (!com.mist.launcher.data.Root.granted(context) && !askForRoot()) return@launch
            val to = !autoLayout
            val (code, _) = withContext(Dispatchers.IO) { com.mist.launcher.data.Root.shell("settings put system mist_auto_layout ${if (to) 1 else 0}") }
            if (code == 0) autoLayout = to else toast("Android would not change that.")
        }
    }

    fun restartDevice() {
        flush()
        viewModelScope.launch(Dispatchers.IO) { com.mist.launcher.data.Modules.restart() }
    }

    // ---- developer tools ----

    private val ledcalId = "com.mist.ledcal"

    fun ledcalInstalled() = context.packageManager.getLaunchIntentForPackage(ledcalId) != null

    /** Opens it if it is already on the device, else installs the copy bundled inside Mist first. */
    private fun openOrInstall(installed: Boolean, id: String, name: String, version: String, asset: String) {
        if (installed) {
            openPackage(id)?.let(::toast)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val apk = java.io.File(context.cacheDir, "$id.apk")
            runCatching { context.assets.open(asset).use { it.copyTo(apk.outputStream()) } }
                .onFailure { withContext(Dispatchers.Main) { toast("Could not read $name: ${it.message}") } }
                .onSuccess {
                    com.mist.launcher.data.AndroidApps.installLocal(context, apk, id, name, version) { msg ->
                        toast(msg)
                        if (msg.endsWith("installed.")) openPackage(id)?.let(::toast)
                    }
                }
        }
    }

    fun openOrInstallLedcal() = openOrInstall(ledcalInstalled(), ledcalId, "LED Calibrator", "1.0", "devtools/ledcal.apk")

    /** Mist Keyboard is built into Mist itself; Android stores a chosen input method as this flattened form. */
    private val keyboardComponent get() = "${context.packageName}/${context.packageName}.keyboard.MistIme"

    fun keyboardEnabled(): Boolean {
        val imm = context.getSystemService(android.view.inputmethod.InputMethodManager::class.java) ?: return false
        return imm.enabledInputMethodList.any { it.packageName == context.packageName && it.serviceName.endsWith(".keyboard.MistIme") }
    }

    fun keyboardIsDefault(): Boolean {
        val id = android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.DEFAULT_INPUT_METHOD)
        return id == keyboardComponent
    }

    fun openKeyboardSettings() = start(Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS))?.let(::toast)

    fun pickKeyboard() {
        context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showInputMethodPicker()
    }

    /** The rounded-corners overlay module; null without root. */
    var roundedCorners by mutableStateOf<Boolean?>(null)
        private set

    fun checkRoundedCorners() {
        viewModelScope.launch(Dispatchers.IO) {
            val now = com.mist.launcher.data.Modules.roundedCornersEnabled(context)
            withContext(Dispatchers.Main) { roundedCorners = now }
        }
    }

    fun toggleRoundedCorners() {
        if (!com.mist.launcher.data.Root.available() && !com.mist.launcher.data.Root.tempRootAvailable()) {
            return toast("Rounded corners needs root.")
        }
        if (rootWork != null) return
        viewModelScope.launch {
            if (!com.mist.launcher.data.Root.granted(context) && !askForRoot()) return@launch
            val to = !(roundedCorners ?: false)
            rootWork = "Changing the corners\u2026"
            val why = withContext(Dispatchers.IO) { com.mist.launcher.data.Modules.setRoundedCorners(to) }
            if (why == null) {
                roundedCorners = to
                // A dynamic overlay, unlike the rest of the system module: SystemUI picks it up
                // once restarted, no device restart needed.
                withContext(Dispatchers.IO) { com.mist.launcher.data.Root.shell("killall com.android.systemui") }
            }
            rootWork = null
            if (why != null) toast(why)
        }
    }

    // ---- library ----

    fun platform(id: String): Platform =
        data.platforms.firstOrNull { it.id == id }
            ?: data.platforms.first { it.id == PLATFORM_UNSORTED }

    fun appLabel(pkg: String) = apps.firstOrNull { it.pkg == pkg }?.label

    private val allItems by derivedStateOf {
        val d = data
        val roms = d.roms.map { rom ->
            val id = "rom:${rom.uri}"
            val meta = d.meta[id] ?: Meta()
            Item(
                id, meta.title ?: RomScanner.cleanTitle(rom.name), platform(meta.platformId ?: rom.platformId),
                meta, rom = rom, added = rom.added,
            )
        }
        val android = apps.map { app ->
            val id = "app:${app.pkg}"
            val meta = d.meta[id] ?: Meta()
            Item(
                id, meta.title ?: app.label, platform(meta.platformId ?: if (app.isGame) PLATFORM_ANDROID else PLATFORM_APPS), meta,
                pkg = app.pkg, isGame = app.isGame || meta.platformId != null, added = app.installed,
            )
        }
        val steam = d.steamGames.map { game ->
            val id = gnItemId(game)
            val meta = d.meta[id] ?: Meta()
            Item(id, meta.title ?: game.name, platform(meta.platformId ?: PLATFORM_STEAM), meta, added = game.added, gn = game)
        }
        roms + android + steam
    }

    fun item(id: String) = allItems.firstOrNull { it.id == id }

    private fun inLibrary(item: Item) =
        item.rom != null || item.isGame || data.settings.libraryAllApps || item.meta.favorite ||
            data.collections.any { item.id in it.items }

    private val libraryItems by derivedStateOf {
        allItems.filter { inLibrary(it) && (data.settings.showHidden || (!it.meta.hidden && !it.platform.hidden)) }
    }

    /** Everything that can be put in a collection, including apps not yet in the library. */
    fun collectionChoices(): List<Item> =
        allItems.filter { !it.meta.hidden }.sortedWith(compareBy({ !inLibrary(it) }, { it.title.lowercase() }))

    /** Every Library pill, including ones the user has hidden. */
    val allTabs: List<Tab>
        get() {
            val present = libraryItems.map { it.platform.id }.toSet()
            return listOf(Tab.All, Tab.Favorites) +
                data.collections.map { Tab.Collection(it.id, it.name) } +
                data.platforms.filter { it.id in present }.map { Tab.OfPlatform(it.id, it.name) }
        }

    /** The pills on show: everything not hidden, and never an empty row. */
    val tabs: List<Tab>
        get() = allTabs.filter { it.key !in data.settings.hiddenTabs }.ifEmpty { listOf(Tab.All) }

    fun toggleTabHidden(key: String) {
        val hide = key !in data.settings.hiddenTabs
        if (hide && tabs.size <= 1) {
            toast("Keep at least one pill.")
            return
        }
        // Landing on a pill that is about to vanish would leave nothing selected.
        if (hide && tabKey == key) tabKey = tabs.first { it.key != key }.key
        settings { copy(hiddenTabs = if (hide) hiddenTabs + key else hiddenTabs - key) }
        toast(if (hide) "Pill hidden. Bring it back from START, Show or hide pills." else "Pill shown.")
    }

    val currentTab: Tab get() = tabs.firstOrNull { it.key == tabKey } ?: tabs.first()

    fun cycleTab(step: Int) {
        val all = tabs
        val index = all.indexOfFirst { it.key == currentTab.key }
        parkFocus?.invoke()
        selectTab(all[(index + step + all.size) % all.size].key)
        focusedKey = null
        focusedOptions = null
        requestFocus()
    }

    /** Changes the current tab, and the hero background with it right away, rather than waiting for the
     * grid to scroll and focus to land on the new tab's first tile. */
    fun selectTab(key: String) {
        tabKey = key
        val tab = tabs.firstOrNull { it.key == key } ?: return
        highlightId = shownItems(tab).firstOrNull()?.id
    }

    /** [tab] defaults to the current one; a specific tab can be asked for too, e.g. to preview the next page. */
    fun shownItems(tab: Tab = currentTab): List<Item> {
        val filtered = libraryItems.filter {
            val inTab = when (tab) {
                Tab.All -> true
                Tab.Favorites -> it.meta.favorite
                is Tab.Collection -> data.collections.any { c -> c.id == tab.id && it.id in c.items }
                is Tab.OfPlatform -> it.platform.id == tab.id
            }
            inTab && (search.isEmpty() || it.title.contains(search, ignoreCase = true))
        }
        val byName = compareBy<Item> { it.title.lowercase() }
        val order = data.platforms.map { it.id }
        val comparator = when (data.settings.sort) {
            SortMode.NAME -> byName
            SortMode.PLATFORM -> compareBy<Item> { order.indexOf(it.platform.id) }.then(byName)
            SortMode.RECENT -> compareByDescending<Item> { it.lastPlayed }.then(byName)
            SortMode.MOST -> compareByDescending<Item> { it.meta.playCount }.then(byName)
            SortMode.ADDED -> compareByDescending<Item> { it.added }.then(byName)
        }
        val sorted = filtered.sortedWith(comparator)
        // Platform headings need each platform kept together, so reversing flips within the group order.
        return if (data.settings.sortReversed) sorted.asReversed() else sorted
    }

    fun recents(): List<Item> {
        val s = data.settings
        val since = System.currentTimeMillis() - s.homeDays * 86_400_000L
        return allItems.map { item ->
            val used = item.pkg?.let { usage[it] } ?: 0L
            if (used > item.lastPlayed) item.copy(lastPlayed = used) else item
        }.filter {
            val emulator = it.pkg != null && it.pkg in Emulators.allPackages
            it.lastPlayed >= since && !it.meta.hidden && !it.meta.hiddenFromHome &&
                (s.homeShowEmulators || !emulator) &&
                when (s.homeFilter) {
                    HomeFilter.ALL -> true
                    HomeFilter.GAMES -> it.isGame || emulator
                    HomeFilter.ROMS -> it.rom != null
                    HomeFilter.APPS -> it.pkg != null
                }
        }.sortedByDescending { it.lastPlayed }.take(s.homeLimit)
    }

    fun favorites(): List<Item> =
        libraryItems.filter { it.meta.favorite && !it.meta.hidden }.sortedBy { it.title.lowercase() }

    /** Games added in the last 30 days that are not already in Recent. */
    fun recentlyAdded(exclude: Set<String>): List<Item> {
        val since = System.currentTimeMillis() - 30 * 86_400_000L
        return libraryItems.filter {
            (it.rom != null || it.isGame) && it.added >= since && it.id !in exclude && !it.meta.hiddenFromHome
        }.sortedByDescending { it.added }.take(12)
    }

    fun hiddenItems(): List<Item> = allItems.filter { it.meta.hidden || it.meta.hiddenFromHome }

    /** Adds a Steam game to the Library and fetches its artwork from Steam's own servers. */
    fun addSteamGame(appId: Int, name: String, image: String? = null) {
        if (data.steamGames.any { it.appId == appId }) {
            toast("$name is already in your Library.")
            return
        }
        update { it.copy(steamGames = it.steamGames + com.mist.launcher.data.SteamGame(appId, name, System.currentTimeMillis())) }
        toast("Added $name to Steam.")
        fetchSteamArt(appId, image)
        if (!apps.any { it.pkg == GAMENATIVE }) toast("Install GameNative to play Steam games.")
    }

    /** Steam's own pictures for a game: tall cover, hero, logo and the wide capsule. */
    private fun fetchSteamArt(appId: Int, image: String?) {
        val id = "steam:$appId"
        viewModelScope.launch {
            val urls = mapOf(
                SteamGridDb.Kind.GRID to com.mist.launcher.data.SteamStore.cover(appId),
                SteamGridDb.Kind.HERO to com.mist.launcher.data.SteamStore.hero(appId),
                SteamGridDb.Kind.LOGO to com.mist.launcher.data.SteamStore.logo(appId),
                SteamGridDb.Kind.WIDE to (image ?: com.mist.launcher.data.SteamStore.wide(appId)),
            )
            for ((kind, url) in urls) {
                // Older games lack some pictures; whatever is missing is simply skipped.
                // A game without a tall cover falls back to its storefront picture.
                val uri = runCatching { artwork.download(id, kind, url, data.settings.artFolder) }.getOrNull()
                    ?: if (kind == SteamGridDb.Kind.GRID && image != null) runCatching { artwork.download(id, kind, image, data.settings.artFolder) }.getOrNull() else null
                    ?: continue
                editMeta(id) { withArt(kind, uri) }
            }
        }
    }

    // ---- GameNative's own library, read from the folder it exports markers to ----

    var openGnFolderPicker: () -> Unit = {}

    fun onGnFolderPicked(uri: Uri) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        settings { copy(gnFolder = uri.toString()) }
        syncGameNative()
    }

    /**
     * GameNative can export one small marker file per game into a folder ("<Title>.steam", ".gog", ".epic",
     * ".amazon", holding the game's id). Reading that folder gives Mist GameNative's own games.
     */
    fun syncGameNative(quiet: Boolean = false) {
        val folder = data.settings.gnFolder
        if (folder.isEmpty()) {
            if (!quiet) toast("Choose GameNative's export folder first.")
            return
        }
        viewModelScope.launch {
            val found = withContext(Dispatchers.IO) { runCatching { readGnMarkers(Uri.parse(folder)) }.getOrNull() }
            if (found == null) {
                if (!quiet) toast("Couldn't read that folder. Choose it again in Settings.")
                return@launch
            }
            val have = data.steamGames.map { gnItemId(it) }.toSet()
            val fresh = found.filter { gnItemId(it) !in have }
            if (fresh.isNotEmpty()) {
                update { it.copy(steamGames = it.steamGames + fresh) }
                fresh.filter { it.source == "STEAM" }.forEach { fetchSteamArt(it.appId, null) }
            }
            if (!quiet || fresh.isNotEmpty()) toast(if (found.isEmpty()) "No GameNative games found: $gnSeen." else if (fresh.isEmpty()) "Nothing new from GameNative (${found.size} games there)." else "Added ${fresh.size} games from GameNative.")
        }
    }

    /** What the last folder scan saw, shown when nothing usable was found. */
    private var gnSeen = ""

    private fun readGnMarkers(tree: Uri): List<com.mist.launcher.data.SteamGame>? {
        val resolver = context.contentResolver
                val kinds = listOf("steam" to "STEAM", "gog" to "GOG", "epic" to "EPIC", "amazon" to "AMAZON", "pcgame" to "CUSTOM_GAME")
        val now = System.currentTimeMillis()
        val out = mutableListOf<com.mist.launcher.data.SteamGame>()
        val seen = mutableListOf<String>()
        var failed = true
        fun walk(docId: String, depth: Int) {
            val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            val cursor = resolver.query(
                children,
                arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID, android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME, android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE),
                null, null, null,
            ) ?: return
            failed = false
            cursor.use {
                while (it.moveToNext()) {
                    val id = it.getString(0) ?: continue
                    val name = it.getString(1) ?: continue
                    if (it.getString(2) == android.provider.DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (depth < 3) walk(id, depth + 1)
                        continue
                    }
                    if (seen.size < 4) seen += name
                    val ext = name.substringAfterLast('.', "").lowercase()
                    val source = kinds.firstOrNull { (e, _) -> e == ext }?.second ?: continue
                    val text = runCatching {
                        resolver.openInputStream(android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id))?.use { s -> s.readBytes().take(256).toByteArray().toString(Charsets.UTF_8) }
                    }.getOrNull() ?: continue
                    // The file holds the game's numeric id; take the first number in it.
                    val appId = Regex("[0-9]+").find(text)?.value?.toLongOrNull()?.takeIf { n -> n in 1..Int.MAX_VALUE } ?: continue
                    out += com.mist.launcher.data.SteamGame(appId.toInt(), name.dropLast(ext.length + 1), now, source)
                }
            }
        }
        walk(android.provider.DocumentsContract.getTreeDocumentId(tree), 0)
        gnSeen = if (seen.isEmpty()) "the folder is empty" else "it holds ${seen.joinToString(", ")}"
        return if (failed) null else out
    }

    /** Adds every game of a Steam library, then fetches the tall covers quietly in the background. */
    fun addAllSteam(entries: List<com.mist.launcher.data.SteamStore.Entry>) {
        val have = data.steamGames.map { it.appId }.toSet()
        val fresh = entries.filter { it.appId !in have }
        if (fresh.isEmpty()) {
            toast("Everything is already in your Library.")
            return
        }
        val now = System.currentTimeMillis()
        update { d -> d.copy(steamGames = d.steamGames + fresh.map { com.mist.launcher.data.SteamGame(it.appId, it.name, now) }) }
        toast("Added ${fresh.size} Steam games. Artwork is on its way.")
        viewModelScope.launch {
            for (entry in fresh) {
                val id = "steam:${entry.appId}"
                val uri = runCatching { artwork.download(id, SteamGridDb.Kind.GRID, com.mist.launcher.data.SteamStore.cover(entry.appId), data.settings.artFolder) }.getOrNull()
                    ?: runCatching { artwork.download(id, SteamGridDb.Kind.GRID, entry.image, data.settings.artFolder) }.getOrNull()
                if (uri != null) editMeta(id) { withArt(SteamGridDb.Kind.GRID, uri) }
            }
        }
    }

    /** Hands a game to GameNative, which starts it, or offers to install it first when it isn't on the device yet. */
    fun openInGameNative(game: com.mist.launcher.data.SteamGame): String? {
        val intent = Intent("app.gamenative.LAUNCH_GAME").setPackage(GAMENATIVE).putExtra("game_source", game.source)
        if (game.appId > 0) intent.putExtra("app_id", game.appId)
        if (game.exe.isNotEmpty()) intent.putExtra("exe", game.exe)
        return start(intent)?.let { "GameNative isn't installed or couldn't open the game." }
    }

    /** The list id of a GameNative game: plain Steam games by app id, others by source and id or file. */
    private fun gnItemId(game: com.mist.launcher.data.SteamGame) =
        if (game.source == "STEAM" && game.exe.isEmpty()) "steam:${game.appId}" else "gn:${game.source.lowercase()}:${game.appId}:${game.exe.hashCode()}"

    /** Deletes the ROM file itself through the folder access Mist already has. Not what a .cue, .gdi or .m3u points to. */
    fun deleteRom(item: Item) {
        val rom = item.rom ?: return
        viewModelScope.launch {
            val uri = Uri.parse(rom.uri)
            var ok = withContext(Dispatchers.IO) {
                runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri) }.getOrDefault(false)
            }
            // Some storage providers keep a folder's write grant but still refuse to delete through it;
            // root, where there is any, reaches the same file by its real path instead.
            if (!ok && com.mist.launcher.data.Root.granted(context)) {
                val path = com.mist.launcher.data.RomScanner.realPath(uri)
                if (path != null) {
                    val (code, _) = withContext(Dispatchers.IO) {
                        com.mist.launcher.data.Root.shell("rm -f '${path.replace("'", "'\\''")}'")
                    }
                    ok = code == 0
                }
            }
            if (!ok) {
                toast("Couldn't delete ${item.title}. The folder may only allow Mist to read it.")
                return@launch
            }
            data.meta[item.id]?.let { m -> SteamGridDb.Kind.entries.forEach { artwork.discard(m.art(it)) } }
            update { d -> d.copy(roms = d.roms.filterNot { it.uri == rom.uri }, meta = d.meta - item.id) }
            toast("Deleted ${item.title}.")
            requestFocus()
        }
    }

    /** A game that only exists inside GameNative: a custom game, or one from GOG or Epic. [ref] is its id or its .exe path. */
    fun addGnGame(name: String, source: String, ref: String) {
        if (name.isBlank() || ref.isBlank()) return
        val numeric = ref.toIntOrNull()
        val game = com.mist.launcher.data.SteamGame(numeric ?: 0, name, System.currentTimeMillis(), source, if (numeric == null) ref else "")
        if (data.steamGames.any { gnItemId(it) == gnItemId(game) }) {
            toast("That game is already in your Library.")
            return
        }
        update { it.copy(steamGames = it.steamGames + game) }
        toast("Added $name. Use Artwork in its menu to find a cover.")
    }

    // ---- Steam sign-in ----

    /** True while the QR sign-in screen is up. */
    var steamWeb by mutableStateOf(false)

    /** Signs in with a QR code, or just syncs when this device is already signed in. */
    fun openSteamLogin() {
        // The guided setup shows the sign-in itself, without leaving for the Store.
        if (setupStep == null) go(Section.STORE)
        if (data.settings.steamRefresh.isNotEmpty()) syncSteam() else steamWeb = true
    }

    /** Re-reads the owned games with the saved sign-in; asks for a new scan if Steam no longer accepts it. */
    fun syncSteam() {
        val refresh = data.settings.steamRefresh
        if (refresh.isEmpty()) {
            steamWeb = true
            return
        }
        toast("Syncing your Steam library…")
        viewModelScope.launch {
            val games = withContext(Dispatchers.IO) {
                runCatching { com.mist.launcher.data.SteamAuth.owned(com.mist.launcher.data.SteamAuth.accessFrom(refresh)) }
            }
            games.onSuccess { setSteamLibrary(it) }.onFailure {
                toast("Steam wants you to sign in again.")
                settings { copy(steamRefresh = "") }
                steamWeb = true
            }
        }
    }

    /** Called with the tokens Steam hands back once the phone approves the QR code. */
    fun steamSignedIn(tokens: com.mist.launcher.data.SteamAuth.Tokens) {
        settings { copy(steamRefresh = tokens.refresh) }
        viewModelScope.launch {
            val games = withContext(Dispatchers.IO) {
                runCatching {
                    com.mist.launcher.data.SteamAuth.owned(tokens.access.ifEmpty { com.mist.launcher.data.SteamAuth.accessFrom(tokens.refresh) })
                }
            }
            games.onSuccess { setSteamLibrary(it) }.onFailure { toast("Signed in, but Steam wouldn't list the games: ${it.message}") }
        }
    }

    fun signOutOfSteam() {
        settings { copy(steamRefresh = "") }
        update { it.copy(steamLibrary = emptyList()) }
        toast("Signed out of Steam in Mist.")
    }

    fun setSteamLibrary(games: List<com.mist.launcher.data.SteamGame>) {
        update { it.copy(steamLibrary = games.distinctBy { g -> g.appId }.sortedBy { g -> g.name.lowercase() }) }
        steamWeb = false
        toast("Synced ${games.size} Steam games.")
        requestFocus()
    }

    fun play(item: Item) {
        if (canAutoSyncSave(item) && data.settings.syncOnLaunch) {
            autoDownloadThenPlay(item) { launchNow(item) }
        } else {
            launchNow(item)
        }
    }

    private fun launchNow(item: Item) {
        val error = if (item.gn != null) {
            openInGameNative(item.gn)
        } else if (item.rom != null) {
            // For emulators that run many systems, the controller layout follows what was started.
            context.getSharedPreferences("mist_overlay", android.content.Context.MODE_PRIVATE).edit()
                .putBoolean("nintendoRom", item.platform.id in NINTENDO_PLATFORMS).apply()
            Emulators.launch(context, item.rom.uri, item.meta.launch ?: defaultLaunch(item))
        } else {
            openPackage(item.pkg!!)
        }
        if (error != null) {
            toast(error)
        } else {
            editMeta(item.id) { copy(lastPlayed = System.currentTimeMillis(), playCount = playCount + 1) }
            announcePlaying(item, resolvedPackage(item))
            if (canAutoSyncSave(item) && data.settings.syncOnExit) pendingAutoUpload = item.id
            val s = data.settings
            if ((s.raUsername.isNotEmpty() && s.raApiKey.isNotEmpty()) || (s.steamRefresh.isNotEmpty() && s.steamKey.isNotEmpty())) {
                achievementsSyncPending = true
            }
        }
    }

    private var pendingAutoUpload: String? = null

    /** Called whenever Mist comes back to the front; uploads the save for whatever was last launched with
     * "Upload save on exit" on. Only fires once per launch, since it clears the pending id as it reads it. */
    fun checkAutoUploadOnResume() {
        val id = pendingAutoUpload ?: return
        pendingAutoUpload = null
        item(id)?.let { autoUploadAfterPlay(it) }
    }

    /** Which installed package playing this item actually opens, the same way for the index below. */
    private fun resolvedPackage(item: Item): String? = if (item.gn != null) GAMENATIVE
        else if (item.rom != null) Emulators.resolvePackage(context, item.meta.launch ?: defaultLaunch(item))
        else item.pkg

    /** The same cover Home and Library read their own highlight colour from. */
    private fun coverBitmapFor(item: Item): android.graphics.Bitmap? {
        val cover = item.meta.cover ?: item.rom?.cover
        if (cover != null) return runCatching { com.mist.launcher.ui.Images.decode(context, Uri.parse(cover), 192) }.getOrNull()
        item.meta.icon?.let { return runCatching { com.mist.launcher.ui.Images.decode(context, Uri.parse(it), 192) }.getOrNull() }
        return item.pkg?.let { runCatching { context.packageManager.getApplicationIcon(it).toBitmap(192, 192) }.getOrNull() }
    }

    /**
     * The same highlight colour Home and Library pick out of a game's own art, so the joystick lights
     * can wear it too while that game is the one actually running. Null when there is no art to read,
     * or "Selected game's color" is set to always use the interface's own accent instead.
     */
    private fun accentColorFor(item: Item): Int? {
        if (data.settings.accentMode == AccentMode.FIXED) return null
        val bitmap = coverBitmapFor(item) ?: return null
        val color = if (data.settings.accentMode == AccentMode.DOMINANT) com.mist.launcher.ui.commonColor(bitmap)
            else com.mist.launcher.ui.dominantColor(bitmap)
        return color.toArgb()
    }

    /**
     * Remembers the title and, when there is one, the same logo Home shows over its hero art, so the Mist
     * menu can show it while it is up over that game: its own process (the accessibility fallback) reads
     * the files directly; SystemUI's reads them through ThemeProvider, since it cannot otherwise reach
     * Mist's own storage. With no logo, the menu falls back to the title too, the same as Home does.
     * [pkg], the app this was actually handed to, lets the menu tell whether it is still the one on
     * screen rather than trusting that whatever last played this way is still what is running now.
     */
    private fun announcePlaying(item: Item, pkg: String?) {
        context.getSharedPreferences("mist_overlay", android.content.Context.MODE_PRIVATE).edit()
            .putString("playingTitle", item.title)
            .putString("playingPackage", pkg ?: "")
            .putString("playingItemId", item.id)
            .apply()
        val logo = item.meta.logo
        viewModelScope.launch(Dispatchers.IO) {
            val file = java.io.File(context.filesDir, "playing_logo.png")
            if (logo == null) {
                file.delete()
            } else {
                // A transparent logo has to stay PNG; flattening it to JPEG would fill that in black.
                val bitmap = runCatching { com.mist.launcher.ui.Images.decode(context, Uri.parse(logo), 300) }.getOrNull()
                if (bitmap != null) {
                    runCatching { java.io.FileOutputStream(file).use { out -> bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out) } }
                } else {
                    file.delete()
                }
            }
            val editor = context.getSharedPreferences("mist_overlay", android.content.Context.MODE_PRIVATE).edit()
            accentColorFor(item)?.let { editor.putInt("playingColor", it) } ?: editor.remove("playingColor")
            editor.apply()
        }
    }

    /**
     * Beyond whatever was last launched through Mist's own Play, the menu can also recognise a game
     * picked back up some other way (Android's own recents, say) when exactly one item in the whole
     * library opens the app now in front: two or more sharing it (RetroArch, GameNative, any emulator
     * with more than one ROM cataloged) makes that package too ambiguous to guess from, so it is left
     * out, same as if nothing had ever been indexed for it.
     */
    private fun rebuildPlayingIndex() {
        viewModelScope.launch(Dispatchers.IO) {
            val byPkg = allItems.mapNotNull { item -> resolvedPackage(item)?.let { it to item } }
                .groupBy({ it.first }, { it.second })
                .filterValues { it.size == 1 }
                .mapValues { it.value[0] }
            context.getSharedPreferences("mist_overlay", android.content.Context.MODE_PRIVATE).edit()
                .putString("playingIndex", JSONObject().apply {
                    byPkg.forEach { (pkg, item) ->
                        put(pkg, JSONObject().apply {
                            put("title", item.title)
                            put("id", item.id)
                            accentColorFor(item)?.let { put("color", it) }
                        })
                    }
                }.toString())
                .apply()
            val dir = java.io.File(context.filesDir, "playing_logos").apply { mkdirs() }
            val keep = HashSet<String>()
            byPkg.forEach { (pkg, item) ->
                val file = java.io.File(dir, "${pkg.hashCode()}.png")
                keep += file.name
                val logo = item.meta.logo
                if (logo == null) {
                    file.delete()
                    return@forEach
                }
                val bitmap = runCatching { com.mist.launcher.ui.Images.decode(context, Uri.parse(logo), 300) }.getOrNull()
                if (bitmap != null) {
                    runCatching { java.io.FileOutputStream(file).use { out -> bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out) } }
                } else {
                    file.delete()
                }
            }
            dir.listFiles()?.forEach { f -> if (f.name !in keep) f.delete() }
        }
    }

    private val NINTENDO_PLATFORMS = setOf("nes", "snes", "gb", "gbc", "gba", "n64", "nds", "3ds", "gc", "wii")

    private fun defaultLaunch(item: Item): String {
        val rom = item.rom ?: return item.platform.launch
        val pokemon = data.settings.pokemonInPokeDaisy && Emulators.pokeDaisyOpens(rom.name) &&
            (Emulators.looksLikePokemon(rom.name) || Emulators.looksLikePokemon(item.title))
        // Listed first, so the platform's own emulator still applies if PokeDaisy is not installed.
        return if (pokemon) "${Emulators.POKEDAISY},${item.platform.launch}" else item.platform.launch
    }

    fun openPackage(pkg: String): String? {
        val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return "App is not installed."
        return start(intent)
    }

    fun openUrl(url: String): String? = start(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    fun start(intent: Intent): String? = try {
        LaunchOrigin.start(context, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        null
    } catch (e: Exception) {
        "Nothing on this device can open that."
    }

    /** Like [start], but without the launch-tile zoom: for a system dialog (uninstall, app info), not a game. */
    fun startPlain(intent: Intent): String? = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        null
    } catch (e: Exception) {
        "Nothing on this device can open that."
    }

    fun editMeta(id: String, change: Meta.() -> Meta) =
        update { it.copy(meta = it.meta + (id to (it.meta[id] ?: Meta()).change())) }

    // ---- ROM folders ----

    /** Set by the activity, which owns Android's system pickers. */
    var openFolderPicker: () -> Unit = {}
    var openImagePicker: () -> Unit = {}
    private var coverTarget: String? = null

    var openArtFolderPicker: () -> Unit = {}

    fun onArtFolderPicked(uri: Uri) {
        val both = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(uri, both) }
            .onSuccess { setArtFolder(uri.toString()) }
            .onFailure { toast("Mist can't write to that folder.") }
    }

    /** New artwork goes to [folder] (empty: inside Mist), and what is already downloaded moves there. */
    fun setArtFolder(folder: String) {
        if (folder == data.settings.artFolder) return
        settings { copy(artFolder = folder) }
        val all = data.meta.flatMap { (id, meta) -> SteamGridDb.Kind.entries.mapNotNull { kind -> meta.art(kind)?.let { Triple(id, kind, it) } } }
        if (all.isEmpty()) return
        toast("Moving artwork…")
        viewModelScope.launch {
            var moved = 0
            for ((id, kind, uri) in all) {
                val to = withContext(Dispatchers.IO) { artwork.move(uri, folder) } ?: continue
                editMeta(id) { withArt(kind, to) }
                moved++
            }
            toast("Moved $moved pictures.")
        }
    }

    fun pickCover(id: String) {
        coverTarget = id
        openImagePicker()
    }

    fun onFolderPicked(uri: Uri) {
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        // Write access lets the Store save downloads here; fall back to read-only if refused.
        runCatching { context.contentResolver.takePersistableUriPermission(uri, read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            .onFailure { context.contentResolver.takePersistableUriPermission(uri, read) }
        val folder = uri.toString()
        if (folder !in data.romFolders) update { it.copy(romFolders = it.romFolders + folder) }
        rescan()
    }

    fun onImagePicked(uri: Uri) {
        val id = coverTarget ?: return
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        editMeta(id) { copy(cover = uri.toString()) }
    }

    var openLedCalPicker: () -> Unit = {}

    /** Reads a LED Calibrator export (its own "ledcal-1" JSON) and keeps just its per-stick correction. */
    fun onLedCalPicked(uri: Uri) {
        val outcome = runCatching {
            val text = context.contentResolver.openInputStream(uri)!!.use { it.bufferedReader().readText() }
            val root = org.json.JSONObject(text)
            if (root.optString("format") != "ledcal-1") error("Not a LED Calibrator export.")
            val suggested = root.getJSONObject("suggested")
            suggested.getJSONObject("left").toString() to suggested.getJSONObject("right").toString()
        }
        outcome.onSuccess { (left, right) ->
            settings { copy(ledCalLeft = left, ledCalRight = right) }
            toast("LED calibration imported.")
        }.onFailure { toast(it.message ?: "Couldn't read that file.") }
    }

    var openSettingsExportPicker: () -> Unit = {}
    var openSettingsImportPicker: () -> Unit = {}

    fun onSettingsExportPicked(uri: Uri) {
        runCatching { com.mist.launcher.data.SettingsExport.export(context, uri, data.settings) }
            .onSuccess { toast("Settings exported.") }
            .onFailure { toast(it.message ?: "Couldn't save that file.") }
    }

    fun onSettingsImportPicked(uri: Uri) {
        runCatching { com.mist.launcher.data.SettingsExport.import(context, uri) }
            .onSuccess { imported -> settings { imported }; toast("Settings imported.") }
            .onFailure { toast(it.message ?: "Couldn't read that file.") }
    }

    /** Forgets the folder and hands Android's access to it back. */
    fun removeRomFolder(folder: String) {
        update { d -> d.copy(romFolders = d.romFolders - folder, roms = d.roms.filter { it.root != folder }) }
        runCatching {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(folder), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        rescan()
    }

    private val afterScan = mutableListOf<() -> Unit>()

    /** Rescans the ROM folders; [then] runs once the new list is in place. */
    fun rescan(then: (() -> Unit)? = null) {
        if (then != null) afterScan.add(then)
        if (scanning) return
        scanning = true
        viewModelScope.launch {
            val snapshot = data
            val result = withContext(Dispatchers.IO) {
                RomScanner.scan(context, snapshot.romFolders, snapshot.platforms, snapshot.roms)
            }
            // An unmounted SD card must not wipe the ROMs that live on it.
            val kept = snapshot.roms.filter { it.root in result.unavailable }
            update { d -> d.copy(roms = (result.roms + kept).filter { it.root in d.romFolders }) }
            scanning = false
            val missing = result.unavailable.size
            toast("Found ${result.roms.size} games" + if (missing == 0) "" else " ($missing folder unavailable)")
            requestFocus()
            afterScan.toList().also { afterScan.clear() }.forEach { it() }
        }
    }

    // ---- RomM store ----

    /** One Store download: waiting its turn, running, or finished. */
    class Download(val game: Romm.Game) {
        enum class State { QUEUED, ACTIVE, DONE, FAILED }

        var state by mutableStateOf(State.QUEUED)
        var done by mutableLongStateOf(0L)
        var total by mutableLongStateOf(game.sizeBytes)
        /** Bytes per second, smoothed. */
        var speed by mutableLongStateOf(0L)
        var error by mutableStateOf("")
        /** Set by Cancel; the blocking transfer checks it between chunks, since coroutine cancellation can't interrupt it. */
        @Volatile var cancelled = false
        val percent get() = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else -1
    }

    /** The download queue: the first queued entry runs next, one at a time. */
    val downloads = mutableStateListOf<Download>()
    private var rommJob: Job? = null
    private var worker: Job? = null
    var requestNotifications: () -> Unit = {}

    /** Downloads still to finish, running or waiting. */
    val pendingDownloads get() = downloads.count { it.state == Download.State.QUEUED || it.state == Download.State.ACTIVE }
    val pendingAnyDownload get() = pendingDownloads + pendingFirmware

        val rommConfigured get() = data.settings.rommUrl.isNotBlank() && data.settings.rommUser.isNotBlank()

    private val storeCache by lazy {
        com.mist.launcher.data.StoreCache(java.io.File(context.cacheDir, "store"))
            .also { cache -> viewModelScope.launch(Dispatchers.IO) { cache.trim() } }
    }

    fun romm() = Romm(data.settings.rommUrl, data.settings.rommUser, data.settings.rommPass, storeCache)

    /** Adds a game to the download queue; it is saved under <ROM folder>/<platform slug>/ and then shows up in Library. */
    fun downloadRomm(game: Romm.Game) {
        if (downloads.any { it.game.id == game.id && (it.state == Download.State.QUEUED || it.state == Download.State.ACTIVE) }) {
            toast("${game.name} is already in the queue.")
            return
        }
        if (data.romFolders.isEmpty()) {
            toast("Add a ROM folder in Settings first.")
            return
        }
        downloads.removeAll { it.game.id == game.id }
        downloads.add(Download(game))
        requestNotifications()
        toast(if (pendingDownloads > 1) "Queued ${game.name}" else "Downloading ${game.name}")
        if (worker?.isActive != true) worker = viewModelScope.launch { runDownloads() }
    }

    /** How many of the queues (games, firmware) currently want the shared download notification up. */
    private var activeDownloadWorkers = 0

    private fun beginDownloadService() {
        if (activeDownloadWorkers++ == 0) DownloadService.start(context)
    }

    private fun endDownloadService() {
        if (--activeDownloadWorkers <= 0) {
            activeDownloadWorkers = 0
            DownloadService.stop(context)
        }
    }

    private suspend fun runDownloads() {
        beginDownloadService()
        try {
            while (true) {
                val next = downloads.firstOrNull { it.state == Download.State.QUEUED } ?: break
                next.state = Download.State.ACTIVE
                val job = viewModelScope.launch { runCatching { fetchOne(next) } }
                rommJob = job
                var ticks = 0
                while (job.isActive) {
                    kotlinx.coroutines.delay(500)
                    if (++ticks % 2 == 0) DownloadService.update(context, notificationText(next), next.percent)
                }
                job.join()
                if (next.state == Download.State.ACTIVE) {
                    next.state = Download.State.FAILED
                    if (next.error.isEmpty()) next.error = "Cancelled"
                }
                next.speed = 0
            }
        } finally {
            endDownloadService()
        }
    }

    private fun notificationText(d: Download): String {
        val more = pendingDownloads - 1
        return "${d.game.name}  ${if (d.percent >= 0) "${d.percent}%" else ""}  ${formatSpeed(d.speed)}" + if (more > 0) "  (+$more queued)" else ""
    }

    private suspend fun fetchOne(d: Download) {
        val game = d.game
        val root = data.romFolders.firstOrNull() ?: run {
            d.error = "Add a ROM folder in Settings first."
            d.state = Download.State.FAILED
            return
        }
        val client = romm()
        val outcome = runCatching {
            withContext(Dispatchers.IO) {
                val resolver = context.contentResolver
                val tree = Uri.parse(root)
                val rootDoc = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                    tree, android.provider.DocumentsContract.getTreeDocumentId(tree),
                )
                val folderName = game.platformSlug.ifEmpty { "romm" }
                val folder = childNamed(rootDoc, tree, folderName)
                    ?: android.provider.DocumentsContract.createDocument(
                        resolver, rootDoc, android.provider.DocumentsContract.Document.MIME_TYPE_DIR, folderName,
                    ) ?: error("Can't write to the ROM folder. Remove it and add it again in Settings.")
                val file = android.provider.DocumentsContract.createDocument(
                    resolver, folder, "application/octet-stream", game.fileName,
                ) ?: error("Can't write to the ROM folder. Remove it and add it again in Settings.")
                try {
                    resolver.openOutputStream(file)!!.use { out ->
                        var lastTime = System.nanoTime()
                        var lastBytes = 0L
                        client.download(game, out) { done, total ->
                            d.done = done
                            if (total > 0) d.total = total
                            val now = System.nanoTime()
                            if (now - lastTime > 700_000_000L) {
                                val instant = (done - lastBytes) * 1_000_000_000L / (now - lastTime)
                                d.speed = if (d.speed == 0L) instant else (d.speed * 6 + instant * 4) / 10
                                lastTime = now
                                lastBytes = done
                            }
                            !d.cancelled
                        }
                    }
                } catch (e: Exception) {
                    runCatching { android.provider.DocumentsContract.deleteDocument(resolver, file) }
                    throw e
                }
            }
        }
        d.speed = 0
        outcome.onSuccess {
            d.state = Download.State.DONE
            toast("Downloaded ${game.name}")
            rescan { fetchArtFor(game) }
        }.onFailure {
            if (it is CancellationException) {
                downloads.remove(d)
                return
            } else {
                d.error = it.message ?: "Download failed."
                toast("${game.name}: ${d.error}")
            }
            d.state = Download.State.FAILED
        }
    }

    /** Cancels the running download or takes a waiting one out of the queue. */
    fun cancelDownload(d: Download) {
        when (d.state) {
            Download.State.ACTIVE -> {
                d.cancelled = true
                toast("Cancelling ${d.game.name}…")
            }
            else -> downloads.remove(d)
        }
    }

    fun clearFinishedDownloads() {
        downloads.removeAll { it.state == Download.State.DONE || it.state == Download.State.FAILED }
    }

    /** Moves a still-queued download ahead of the ones before it, so it comes up sooner. */
    fun moveDownloadUp(d: Download) {
        if (d.state != Download.State.QUEUED) return
        val i = downloads.indexOf(d)
        var j = i - 1
        while (j >= 0 && downloads[j].state != Download.State.QUEUED) j--
        if (j < 0) return
        downloads.removeAt(i)
        downloads.add(j, d)
    }

    fun retryDownload(d: Download) {
        if (d.state != Download.State.FAILED) return
        d.error = ""
        d.done = 0
        d.state = Download.State.QUEUED
        if (worker?.isActive != true) worker = viewModelScope.launch { runDownloads() }
    }

    // ---- RomM BIOS and firmware ----

    var openBiosFolderPicker: () -> Unit = {}

    fun onBiosFolderPicked(uri: Uri) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        settings { copy(biosFolder = uri.toString()) }
    }

    var openSavesFolderPicker: () -> Unit = {}

    /** Structured the same way as the ROMs folder: one subfolder per platform, named by its id ("gb", "nds", ...). */
    fun onSavesFolderPicked(uri: Uri) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        settings { copy(savesFolder = uri.toString()) }
    }

    var openPs2MemcardFolderPicker: () -> Unit = {}

    var requestRaOfflineProxyPermission: () -> Unit = {}

    /** This should be pointed at the PS2 emulator's own folder-type memory card, not a folder Mist manages. */
    fun onPs2MemcardFolderPicked(uri: Uri) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        settings { copy(ps2MemcardFolder = uri.toString()) }
    }

    /** One BIOS or firmware download, the same shape as the game queue but kept separate: usually one or two
     * small files at a time, going to their own folder rather than beside any one platform's ROMs. */
    class FirmwareDownload(val firmware: Romm.Firmware) {
        enum class State { QUEUED, ACTIVE, DONE, FAILED }

        var state by mutableStateOf(State.QUEUED)
        var done by mutableLongStateOf(0L)
        var total by mutableLongStateOf(firmware.sizeBytes)
        var speed by mutableLongStateOf(0L)
        var error by mutableStateOf("")
        @Volatile var cancelled = false
        val percent get() = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else -1
    }

    val firmwareDownloads = mutableStateListOf<FirmwareDownload>()
    private var firmwareWorker: Job? = null
    val pendingFirmware get() = firmwareDownloads.count { it.state == FirmwareDownload.State.QUEUED || it.state == FirmwareDownload.State.ACTIVE }

    fun downloadFirmware(fw: Romm.Firmware) {
        if (data.settings.biosFolder.isEmpty()) {
            toast("Choose a BIOS folder in Settings first.")
            return
        }
        if (firmwareDownloads.any { it.firmware.id == fw.id && (it.state == FirmwareDownload.State.QUEUED || it.state == FirmwareDownload.State.ACTIVE) }) {
            toast("${fw.fileName} is already in the queue.")
            return
        }
        firmwareDownloads.removeAll { it.firmware.id == fw.id }
        firmwareDownloads.add(FirmwareDownload(fw))
        requestNotifications()
        toast("Downloading ${fw.fileName}")
        if (firmwareWorker?.isActive != true) firmwareWorker = viewModelScope.launch { runFirmwareDownloads() }
    }

    private suspend fun runFirmwareDownloads() {
        beginDownloadService()
        try {
            while (true) {
                val next = firmwareDownloads.firstOrNull { it.state == FirmwareDownload.State.QUEUED } ?: break
                next.state = FirmwareDownload.State.ACTIVE
                val job = viewModelScope.launch { runCatching { fetchFirmware(next) } }
                var ticks = 0
                while (job.isActive) {
                    kotlinx.coroutines.delay(500)
                    val more = pendingFirmware - 1
                    if (++ticks % 2 == 0) {
                        val text = "${next.firmware.fileName}  ${if (next.percent >= 0) "${next.percent}%" else ""}  ${formatSpeed(next.speed)}" +
                            if (more > 0) "  (+$more queued)" else ""
                        DownloadService.update(context, text, next.percent)
                    }
                }
                job.join()
                if (next.state == FirmwareDownload.State.ACTIVE) {
                    next.state = FirmwareDownload.State.FAILED
                    if (next.error.isEmpty()) next.error = "Cancelled"
                }
                next.speed = 0
            }
        } finally {
            endDownloadService()
        }
    }

    private suspend fun fetchFirmware(d: FirmwareDownload) {
        val folder = data.settings.biosFolder
        val client = romm()
        val outcome = runCatching {
            withContext(Dispatchers.IO) {
                val resolver = context.contentResolver
                val tree = Uri.parse(folder)
                val rootDoc = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                    tree, android.provider.DocumentsContract.getTreeDocumentId(tree),
                )
                // Replaces a stale copy instead of letting the picker's own folder end up with "file (1)".
                childNamed(rootDoc, tree, d.firmware.fileName)
                    ?.let { runCatching { android.provider.DocumentsContract.deleteDocument(resolver, it) } }
                val file = android.provider.DocumentsContract.createDocument(
                    resolver, rootDoc, "application/octet-stream", d.firmware.fileName,
                ) ?: error("Can't write to the BIOS folder. Remove it and add it again in Settings.")
                try {
                    resolver.openOutputStream(file)!!.use { out ->
                        var lastTime = System.nanoTime()
                        var lastBytes = 0L
                        client.downloadFirmware(d.firmware, out) { done, total ->
                            d.done = done
                            if (total > 0) d.total = total
                            val now = System.nanoTime()
                            if (now - lastTime > 700_000_000L) {
                                val instant = (done - lastBytes) * 1_000_000_000L / (now - lastTime)
                                d.speed = if (d.speed == 0L) instant else (d.speed * 6 + instant * 4) / 10
                                lastTime = now
                                lastBytes = done
                            }
                            !d.cancelled
                        }
                    }
                } catch (e: Exception) {
                    runCatching { android.provider.DocumentsContract.deleteDocument(resolver, file) }
                    throw e
                }
            }
        }
        d.speed = 0
        outcome.onSuccess {
            d.state = FirmwareDownload.State.DONE
            toast("Downloaded ${d.firmware.fileName}")
        }.onFailure {
            if (it is CancellationException) {
                firmwareDownloads.remove(d)
                return
            } else {
                d.error = it.message ?: "Download failed."
                toast("${d.firmware.fileName}: ${d.error}")
            }
            d.state = FirmwareDownload.State.FAILED
        }
    }

    /** Cancels the running download or takes a waiting one out of the queue. */
    fun cancelFirmwareDownload(d: FirmwareDownload) {
        when (d.state) {
            FirmwareDownload.State.ACTIVE -> {
                d.cancelled = true
                toast("Cancelling ${d.firmware.fileName}…")
            }
            else -> firmwareDownloads.remove(d)
        }
    }

    fun clearFinishedFirmware() {
        firmwareDownloads.removeAll { it.state == FirmwareDownload.State.DONE || it.state == FirmwareDownload.State.FAILED }
    }

    fun moveFirmwareUp(d: FirmwareDownload) {
        if (d.state != FirmwareDownload.State.QUEUED) return
        val i = firmwareDownloads.indexOf(d)
        var j = i - 1
        while (j >= 0 && firmwareDownloads[j].state != FirmwareDownload.State.QUEUED) j--
        if (j < 0) return
        firmwareDownloads.removeAt(i)
        firmwareDownloads.add(j, d)
    }

    fun retryFirmwareDownload(d: FirmwareDownload) {
        if (d.state != FirmwareDownload.State.FAILED) return
        d.error = ""
        d.done = 0
        d.state = FirmwareDownload.State.QUEUED
        if (firmwareWorker?.isActive != true) firmwareWorker = viewModelScope.launch { runFirmwareDownloads() }
    }

    /** Null while loading, empty on failure (or a server with none), otherwise what the server listed. */
    var rommPlatforms by mutableStateOf<List<Romm.Platform>?>(null)
        private set
    private var rommPlatformsLoading = false

    fun loadRommPlatforms() {
        if (rommPlatformsLoading || rommPlatforms != null) return
        rommPlatformsLoading = true
        val client = romm()
        viewModelScope.launch {
            rommPlatforms = withContext(Dispatchers.IO) { runCatching { client.platforms() }.getOrDefault(emptyList()) }
            rommPlatformsLoading = false
        }
    }

    /** By platform id; missing means not yet asked for, null means still loading. */
    val rommFirmware = mutableStateMapOf<Int, List<Romm.Firmware>?>()
    private val rommFirmwareLoading = HashSet<Int>()

    fun loadRommFirmware(platformId: Int) {
        if (platformId in rommFirmwareLoading || rommFirmware.containsKey(platformId)) return
        rommFirmwareLoading += platformId
        rommFirmware[platformId] = null
        val client = romm()
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { runCatching { client.firmware(platformId) }.getOrDefault(emptyList()) }
            rommFirmware[platformId] = list
            rommFirmwareLoading -= platformId
        }
    }

    /** After a download: match the new game on SteamGridDB by its RomM name and fetch its artwork. */
    private fun fetchArtFor(game: Romm.Game) {
        val item = allItems.firstOrNull { it.rom?.name.equals(game.fileName, ignoreCase = true) } ?: return
        // Remembered so a later save sync knows which RomM rom this local item came from.
        if (item.meta.rommId != game.id) editMeta(item.id) { copy(rommId = game.id) }
        if (apiKey.isEmpty()) {
            toast("Add a SteamGridDB key in Settings to get artwork for new downloads.")
            return
        }
        if (artStatus != null) return
        // RomM's title is cleaner than the file name, so search with it.
        if (item.meta.searchName.isNullOrEmpty()) editMeta(item.id) { copy(searchName = game.name) }
        autoArt(item.id)
    }

    private class LocalSave(val uri: Uri, val name: String, val modified: Long)

    /** A file under a saves-folder tree whose name, minus extension, matches [baseName] (the rom's own base name). */
    private fun findSaveFile(parentDoc: Uri, tree: Uri, baseName: String): LocalSave? {
        val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(
            tree, android.provider.DocumentsContract.getDocumentId(parentDoc),
        )
        return context.contentResolver.query(
            children,
            arrayOf(
                android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            ),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1)
                if (name.substringBeforeLast('.').equals(baseName, ignoreCase = true)) {
                    return LocalSave(android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)), name, c.getLong(2))
                }
            }
            null
        }
    }

    /** RomM only accepts a device id it issued itself, so this registers once (not a locally made-up id). */
    private fun ensureDeviceId(client: Romm): String {
        data.settings.deviceId.ifEmpty { null }?.let { return it }
        val id = client.registerDevice("Mist (${android.os.Build.MODEL})")
        settings { copy(deviceId = id) }
        return id
    }

    /** The saves folder's own subfolder for [platformId], the same layout the ROMs folder uses; created if missing. */
    private fun platformSaveFolder(tree: Uri, platformId: String): Uri {
        val rootDoc = android.provider.DocumentsContract.buildDocumentUriUsingTree(
            tree, android.provider.DocumentsContract.getTreeDocumentId(tree),
        )
        return childNamed(rootDoc, tree, platformId) ?: android.provider.DocumentsContract.createDocument(
            context.contentResolver, rootDoc, android.provider.DocumentsContract.Document.MIME_TYPE_DIR, platformId,
        ) ?: error("Can't write to the saves folder. Remove it and add it again in Settings.")
    }

    /**
     * Offers to sync [item]'s save with RomM, in whichever direction looks right: lets the user pick
     * rather than deciding for them, since a wrong guess would silently overwrite real progress.
     * A game Mist did not itself download from RomM has no rom id yet; this looks one up by file name
     * first, so a locally-scanned ROM that also happens to sit on the server can still be linked and synced.
     * When RomM doesn't have it at all, offers to upload the ROM file itself so a link becomes possible.
     */
    private fun isPs2(item: Item) = item.platform.id == "ps2"

    /** [Settings.ps2MemcardFolder] for a PS2 item, [Settings.savesFolder] for everything else. */
    fun saveFolderFor(item: Item) = if (isPs2(item)) data.settings.ps2MemcardFolder else data.settings.savesFolder

    fun syncSave(item: Item) {
        val fileName = item.rom?.name
        if (fileName == null) {
            toast("Only ROMs can sync a save with RomM.")
            return
        }
        val root = saveFolderFor(item)
        if (root.isEmpty()) {
            toast(if (isPs2(item)) "Set a PS2 memory card folder in Settings first." else "Set a saves folder in Settings first.")
            return
        }
        val baseName = fileName.substringBeforeLast('.')
        viewModelScope.launch {
            val client = romm()
            var romId = item.meta.rommId
            if (romId == 0) {
                val match = withContext(Dispatchers.IO) {
                    runCatching { client.games(null, null, baseName, 0, 25, false).firstOrNull { it.fileName.equals(fileName, ignoreCase = true) } }
                }.getOrElse {
                    toast("Couldn't search RomM: ${it.message}")
                    return@launch
                }
                if (match == null) {
                    confirm("${item.title} isn't on RomM yet. Upload its ROM file there now, so its save can sync?", "Upload") {
                        uploadRomThenOfferSync(item, client, baseName)
                    }
                    return@launch
                }
                romId = match.id
                editMeta(item.id) { copy(rommId = romId) }
            }
            if (isPs2(item)) offerSyncChoicePs2(item, client, romId, root) else offerSyncChoice(item, client, romId, baseName, root)
        }
    }

    private fun uploadRomThenOfferSync(item: Item, client: Romm, baseName: String) {
        viewModelScope.launch {
            val platformRommId = withContext(Dispatchers.IO) {
                runCatching { client.platforms().firstOrNull { it.slug.equals(item.platform.id, ignoreCase = true) }?.id }
            }.getOrNull()
            if (platformRommId == null) {
                toast("RomM doesn't have a platform matching ${item.platform.name}.")
                return@launch
            }
            toast("Uploading ${item.title} to RomM\u2026")
            val romId = withContext(Dispatchers.IO) { runCatching { uploadRomToRomM(item, client, platformRommId, baseName) } }
                .getOrElse {
                    toast("Upload failed: ${it.message}")
                    return@launch
                }
            editMeta(item.id) { copy(rommId = romId) }
            toast("Uploaded ${item.title} to RomM.")
            if (isPs2(item)) offerSyncChoicePs2(item, client, romId, data.settings.ps2MemcardFolder)
            else offerSyncChoice(item, client, romId, baseName, data.settings.savesFolder)
        }
    }

    /** Streams [item]'s ROM file to RomM in chunks; returns the new rom's id. */
    private fun uploadRomToRomM(item: Item, client: Romm, platformRommId: Int, baseName: String): Int {
        val uri = Uri.parse(item.rom!!.uri)
        val fileName = item.rom.name
        val size = context.contentResolver.query(uri, arrayOf(android.provider.DocumentsContract.Document.COLUMN_SIZE), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getLong(0) else -1 } ?: -1
        if (size <= 0) error("Can't read this ROM's size.")
        val chunkSize = 8 * 1024 * 1024
        val totalChunks = ((size + chunkSize - 1) / chunkSize).toInt().coerceAtLeast(1)
        val session = client.startRomUpload(platformRommId, fileName, size, totalChunks)
        context.contentResolver.openInputStream(uri)!!.use { input ->
            val buf = ByteArray(chunkSize)
            var index = 0
            while (true) {
                var done = 0
                while (done < buf.size) {
                    val n = input.read(buf, done, buf.size - done)
                    if (n < 0) break
                    done += n
                }
                if (done == 0) break
                client.uploadRomChunk(session, index, buf, done)
                index++
                if (done < buf.size) break
            }
        }
        val newId = client.completeRomUpload(session)
        if (newId != 0) return newId
        // The completion answer carries no id: the file is on disk but not yet a catalogued rom. RomM only
        // picks it up on a scan, which itself just queues a background job, so poll a few times afterward.
        runCatching { client.startScan(item.platform.id) }
        repeat(20) {
            Thread.sleep(1000)
            client.games(null, null, baseName, 0, 25, false).firstOrNull { it.fileName.equals(fileName, ignoreCase = true) }?.let { return it.id }
        }
        error("Uploaded, but RomM hasn't indexed it yet. Try \"Sync save\" again in a minute.")
    }

    private suspend fun offerSyncChoice(item: Item, client: Romm, romId: Int, baseName: String, root: String) {
        val tree = Uri.parse(root)
        val found = withContext(Dispatchers.IO) {
            runCatching {
                val folder = platformSaveFolder(tree, item.platform.id)
                findSaveFile(folder, tree, baseName) to client.saves(romId).maxByOrNull { it.updatedAt }
            }
        }.getOrElse {
            toast("Couldn't check saves: ${it.message}")
            return
        }
        val (local, remote) = found
        if (local == null && remote == null) {
            toast("No local save found for ${item.title}, and RomM has none yet.")
            return
        }
        menu("Sync save") {
            buildList {
                if (local != null) {
                    add(
                        Entry(
                            "Upload to RomM",
                            if (remote != null) (if (local.modified >= remote.updatedAt) "Local is newer" else "Local is older") else "Nothing on RomM yet",
                        ) { pop(); uploadSaveNow(item, local, baseName, romId) },
                    )
                }
                if (remote != null) {
                    add(
                        Entry(
                            "Download from RomM",
                            if (local != null) (if (remote.updatedAt >= local.modified) "Server is newer" else "Server is older") else "No local save yet",
                        ) { pop(); downloadSaveNow(item, tree, remote, baseName) },
                    )
                }
            }
        }
    }

    /** [offerSyncChoice]'s PS2 counterpart: the local side is a whole save folder, matched by the ROM's own
     * serial (see [Ps2Save]) rather than by file name, and what's actually synced is a zip of that folder. */
    private suspend fun offerSyncChoicePs2(item: Item, client: Romm, romId: Int, root: String) {
        val tree = Uri.parse(root)
        val found = withContext(Dispatchers.IO) {
            runCatching {
                val serial = Ps2Save.serialFor(context, Uri.parse(item.rom!!.uri)) ?: error("Couldn't read this game's PS2 serial from its ISO.")
                Triple(serial, Ps2Save.findSaveFolder(context, tree, serial), client.saves(romId).maxByOrNull { it.updatedAt })
            }
        }.getOrElse {
            toast("Couldn't check saves: ${it.message}")
            return
        }
        val (serial, local, remote) = found
        if (local == null && remote == null) {
            toast("No local save found for ${item.title} (serial $serial), and RomM has none yet.")
            return
        }
        menu("Sync save") {
            buildList {
                if (local != null) {
                    add(
                        Entry(
                            "Upload to RomM",
                            if (remote != null) (if (local.modified >= remote.updatedAt) "Local is newer" else "Local is older") else "Nothing on RomM yet",
                        ) { pop(); uploadSaveNowPs2(item, tree, local, romId) },
                    )
                }
                if (remote != null) {
                    add(
                        Entry(
                            "Download from RomM",
                            if (local != null) (if (remote.updatedAt >= local.modified) "Server is newer" else "Server is older") else "No local save yet",
                        ) { pop(); downloadSaveNowPs2(item, tree, remote, serial) },
                    )
                }
            }
        }
    }

    private fun uploadSaveNowPs2(item: Item, tree: Uri, local: Ps2Save.LocalSaveFolder, romId: Int) {
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) { runCatching { doUploadSavePs2(tree, local, romId, romm()) } }
            outcome.onSuccess { toast("Uploaded ${item.title}'s save to RomM.") }
                .onFailure { toast("Upload failed: ${it.message}") }
        }
    }

    private fun doUploadSavePs2(tree: Uri, local: Ps2Save.LocalSaveFolder, romId: Int, client: Romm) {
        val bytes = Ps2Save.zip(context, tree, local.doc)
        // The folder's own name (always carrying the serial, as the emulator itself wrote it) is round-tripped
        // through the save's file name, since it's the exact name the save must come back under to be read.
        client.uploadSave(romId, ensureDeviceId(client), "ps2", "${local.name}.zip", bytes)
    }

    private fun downloadSaveNowPs2(item: Item, tree: Uri, save: Romm.Save, serial: String) {
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) { runCatching { doDownloadSavePs2(tree, save, serial, romm()) } }
            outcome.onSuccess { toast("Downloaded ${item.title}'s save from RomM.") }
                .onFailure { toast("Download failed: ${it.message}") }
        }
    }

    private fun doDownloadSavePs2(tree: Uri, save: Romm.Save, serial: String, client: Romm) {
        val existing = Ps2Save.findSaveFolder(context, tree, serial)
        val folderName = save.fileName.removeSuffix(".zip").ifEmpty { serial }
        val bytes = java.io.ByteArrayOutputStream()
        client.downloadSave(save, ensureDeviceId(client), bytes) { _, _ -> true }
        Ps2Save.unzip(context, tree, bytes.toByteArray(), existing?.doc, folderName)
    }

    private fun uploadSaveNow(item: Item, local: LocalSave, baseName: String, romId: Int) {
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) { runCatching { doUploadSave(local, baseName, romId, romm()) } }
            outcome.onSuccess { toast("Uploaded ${item.title}'s save to RomM.") }
                .onFailure { toast("Upload failed: ${it.message}") }
        }
    }

    private fun doUploadSave(local: LocalSave, baseName: String, romId: Int, client: Romm) {
        val bytes = context.contentResolver.openInputStream(local.uri)!!.use { it.readBytes() }
        client.uploadSave(romId, ensureDeviceId(client), "mist", local.name.ifEmpty { "$baseName.sav" }, bytes)
    }

    private fun downloadSaveNow(item: Item, tree: Uri, save: Romm.Save, baseName: String) {
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) { runCatching { doDownloadSave(item, tree, save, baseName, romm()) } }
            outcome.onSuccess { toast("Downloaded ${item.title}'s save from RomM.") }
                .onFailure { toast("Download failed: ${it.message}") }
        }
    }

    private fun doDownloadSave(item: Item, tree: Uri, save: Romm.Save, baseName: String, client: Romm) {
        val folder = platformSaveFolder(tree, item.platform.id)
        val existing = findSaveFile(folder, tree, baseName)
        val target = existing?.uri ?: android.provider.DocumentsContract.createDocument(
            context.contentResolver, folder, "application/octet-stream", save.fileName.ifEmpty { "$baseName.sav" },
        ) ?: error("Can't write to the saves folder. Remove it and add it again in Settings.")
        context.contentResolver.openOutputStream(target, "wt")!!.use { out ->
            client.downloadSave(save, ensureDeviceId(client), out) { _, _ -> true }
        }
    }

    private fun canAutoSyncSave(item: Item) =
        item.rom != null && data.settings.saveSyncEnabled && saveFolderFor(item).isNotEmpty()

    /** Finds (and links, if needed) [item]'s RomM rom id by file name, without any UI; null if RomM doesn't have it. */
    private fun findRommIdFor(item: Item, client: Romm, fileName: String, baseName: String): Int? {
        item.meta.rommId.takeIf { it != 0 }?.let { return it }
        return client.games(null, null, baseName, 0, 25, false).firstOrNull { it.fileName.equals(fileName, ignoreCase = true) }?.id
    }

    /** Downloads [item]'s RomM save first when it looks newer than the local copy, then calls [then] either way;
     * silent except for a toast when it actually changed something, since this runs on every launch. */
    /** Downloads [item]'s RomM save over the local one, if RomM's is actually newer; true when it did. */
    private fun autoDownload(item: Item, romId: Int, client: Romm): Boolean {
        val remote = client.saves(romId).maxByOrNull { it.updatedAt } ?: return false
        if (isPs2(item)) {
            val tree = Uri.parse(data.settings.ps2MemcardFolder)
            val serial = Ps2Save.serialFor(context, Uri.parse(item.rom!!.uri)) ?: return false
            val local = Ps2Save.findSaveFolder(context, tree, serial)
            if (local != null && local.modified >= remote.updatedAt) return false
            doDownloadSavePs2(tree, remote, serial, client)
            return true
        }
        val baseName = item.rom!!.name.substringBeforeLast('.')
        val tree = Uri.parse(data.settings.savesFolder)
        val local = findSaveFile(platformSaveFolder(tree, item.platform.id), tree, baseName)
        if (local != null && local.modified >= remote.updatedAt) return false
        doDownloadSave(item, tree, remote, baseName, client)
        return true
    }

    /** Uploads [item]'s current local save to RomM; false when there's nothing local to upload yet. */
    private fun autoUpload(item: Item, romId: Int, client: Romm): Boolean {
        if (isPs2(item)) {
            val tree = Uri.parse(data.settings.ps2MemcardFolder)
            val serial = Ps2Save.serialFor(context, Uri.parse(item.rom!!.uri)) ?: return false
            val local = Ps2Save.findSaveFolder(context, tree, serial) ?: return false
            doUploadSavePs2(tree, local, romId, client)
            return true
        }
        val baseName = item.rom!!.name.substringBeforeLast('.')
        val tree = Uri.parse(data.settings.savesFolder)
        val local = findSaveFile(platformSaveFolder(tree, item.platform.id), tree, baseName) ?: return false
        doUploadSave(local, baseName, romId, client)
        return true
    }

    private fun autoDownloadThenPlay(item: Item, then: () -> Unit) {
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val client = romm()
                    val fileName = item.rom!!.name
                    val baseName = fileName.substringBeforeLast('.')
                    val romId = findRommIdFor(item, client, fileName, baseName) ?: return@runCatching null
                    Pair(romId, autoDownload(item, romId, client))
                }
            }
            outcome.onSuccess { result ->
                if (result != null) {
                    val (romId, downloaded) = result
                    if (item.meta.rommId == 0) editMeta(item.id) { copy(rommId = romId) }
                    if (downloaded) toast("Downloaded a newer save for ${item.title} from RomM.")
                }
            }.onFailure { toast("Couldn't check RomM for ${item.title}'s save: ${it.message}") }
            then()
        }
    }

    /** Uploads [item]'s current save to RomM, quietly; called once Mist is back in front after playing it. */
    private fun autoUploadAfterPlay(item: Item) {
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val client = romm()
                    val fileName = item.rom!!.name
                    val baseName = fileName.substringBeforeLast('.')
                    val romId = findRommIdFor(item, client, fileName, baseName) ?: return@runCatching null
                    if (!autoUpload(item, romId, client)) return@runCatching null
                    romId
                }
            }
            outcome.onSuccess { romId ->
                if (romId != null) {
                    if (item.meta.rommId == 0) editMeta(item.id) { copy(rommId = romId) }
                    toast("Uploaded ${item.title}'s save to RomM.")
                }
            }.onFailure { toast("Couldn't upload ${item.title}'s save: ${it.message}") }
        }
    }

    private fun childNamed(parentDoc: Uri, tree: Uri, name: String): Uri? {
        val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(
            tree, android.provider.DocumentsContract.getDocumentId(parentDoc),
        )
        context.contentResolver.query(
            children,
            arrayOf(
                android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            ),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(1).equals(name, ignoreCase = true)) {
                    return android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                }
            }
        }
        return null
    }

    // ---- artwork ----

    private val apiKey get() = data.settings.sgdbKey

    suspend fun searchGames(term: String) = withContext(Dispatchers.IO) { SteamGridDb.search(apiKey, term) }

    /** The game already matched to this item, or the best search result. Remembers the match. */
    private suspend fun matchedGame(id: String): Long? {
        val item = item(id) ?: return null
        if (item.meta.sgdbId != 0L) return item.meta.sgdbId
        val terms = item.meta.searchName?.let { listOf(it) } ?: SteamGridDb.searchTerms(item.title)
        for (term in terms) {
            // An ordinary app only takes art filed under its very name, or "Calendar" would get some game's.
            val found = searchGames(term)
            val game = (if (item.isGame) found.firstOrNull() else found.firstOrNull { plain(it.name) == plain(term) }) ?: continue
            editMeta(id) { copy(sgdbId = game.id, sgdbName = game.name) }
            return game.id
        }
        return null
    }

    private fun plain(name: String) = name.lowercase().filter { it.isLetterOrDigit() }

    suspend fun assetsFor(id: String, kind: SteamGridDb.Kind): List<SteamGridDb.Asset> {
        val game = matchedGame(id) ?: return emptyList()
        return withContext(Dispatchers.IO) { SteamGridDb.assets(apiKey, kind, game) }
    }

    private suspend fun saveArt(id: String, kind: SteamGridDb.Kind, url: String) {
        val uri = artwork.download(id, kind, url, data.settings.artFolder)
        val old = data.meta[id]?.art(kind)
        editMeta(id) { withArt(kind, uri) }
        artwork.discard(old)
    }

    private suspend fun fetchArt(id: String, replace: Boolean): FetchResult {
        val item = item(id) ?: return FetchResult.SKIPPED
        val wanted = SteamGridDb.Kind.entries.filter { kind ->
            // Box art already sitting beside the ROM counts as having a cover.
            // A picture Mist drew still counts as missing here, so real art can take its place.
            val have = item.meta.art(kind)
            replace || ((have == null || artwork.isDrawn(have)) && !(kind == SteamGridDb.Kind.GRID && item.rom?.cover != null))
        }
        if (wanted.isEmpty()) return FetchResult.SKIPPED
        if (matchedGame(id) == null) return FetchResult.NOT_FOUND
        var saved = 0
        for (kind in wanted) {
            val asset = assetsFor(id, kind).firstOrNull() ?: continue
            saveArt(id, kind, asset.url)
            saved++
        }
        return if (saved > 0) FetchResult.UPDATED else FetchResult.NOT_FOUND
    }

    fun useArt(id: String, kind: SteamGridDb.Kind, url: String) {
        viewModelScope.launch {
            try {
                saveArt(id, kind, url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(e.message ?: "Download failed.")
            }
        }
    }

    fun autoArt(id: String) = runArtJob(listOf(id), replace = true, single = true)

    /** Filling in covers every app and game and draws what SteamGridDB lacks; replacing keeps to the Library. */
    fun scrapeLibrary(replace: Boolean) =
        runArtJob(allItems.filter { (!replace || inLibrary(it)) && !it.meta.hidden }.map { it.id }, replace, single = false, draw = !replace)

    /** Makes whichever of the cover, banner, background, logo and icon [id] still lacks. Returns how many. */
    private suspend fun drawMissing(id: String): Int {
        val item = item(id) ?: return 0
        val meta = item.meta
        val wanted = listOfNotNull(
            SteamGridDb.Kind.GRID.takeIf { meta.cover == null && item.rom?.cover == null },
            SteamGridDb.Kind.WIDE.takeIf { meta.wide == null },
            SteamGridDb.Kind.HERO.takeIf { meta.hero == null },
            SteamGridDb.Kind.LOGO.takeIf { meta.logo == null },
            SteamGridDb.Kind.ICON.takeIf { meta.icon == null && item.pkg != null },
        )
        if (wanted.isEmpty()) return 0
        val icon = withContext(Dispatchers.IO) {
            runCatching {
                item.pkg?.let { context.packageManager.getApplicationIcon(it).toBitmap(512, 512) }
                    ?: meta.icon?.let { com.mist.launcher.ui.Images.decode(context, Uri.parse(it), 256) }
            }.getOrNull()
        }
        val color = icon?.let { com.mist.launcher.ui.dominantColor(it).toArgb() } ?: item.platform.color.toInt()
        var made = 0
        for (kind in wanted) {
            if (kind == SteamGridDb.Kind.ICON && icon == null) continue
            val bitmap = withContext(Dispatchers.Default) { ArtPainter.paint(kind, item.title, item.platform.short, icon, color) }
            val uri = artwork.keep(id, kind, bitmap, data.settings.artFolder)
            editMeta(id) { withArt(kind, uri) }
            made++
        }
        return made
    }

    private fun runArtJob(ids: List<String>, replace: Boolean, single: Boolean, draw: Boolean = false) {
        if (artStatus != null) {
            toast("Artwork is already downloading.")
            return
        }
        artStatus = "Fetching artwork…"
        scrapeJob = viewModelScope.launch {
            var updated = 0
            var missing = 0
            var failed = 0
            var inARow = 0
            var stopped: String? = null
            var drawn = 0
            try {
                for ((index, id) in ids.withIndex()) {
                    if (!single) artStatus = "Artwork ${index + 1}/${ids.size}"
                    // Once searching has had to stop, the rest are still drawn.
                    if (stopped == null) try {
                        when (fetchArt(id, replace)) {
                            FetchResult.UPDATED -> updated++
                            FetchResult.NOT_FOUND -> missing++
                            FetchResult.SKIPPED -> {}
                        }
                        inARow = 0
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed++
                        inARow++
                        if ((e as? SteamGridDb.ApiException)?.fatal == true || inARow >= 4 || single) {
                            stopped = e.message ?: "Network error."
                            if (!draw) break
                        }
                    }
                    if (draw) try {
                        if (drawMissing(id) > 0) drawn++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed++
                    }
                }
                toast(
                    stopped ?: if (single) {
                        if (updated > 0) "Artwork updated." else "No artwork found. Try another search name."
                    } else {
                        "Artwork: $updated downloaded, ${if (draw) "$drawn drawn" else "$missing not found"}, $failed failed."
                    },
                )
            } finally {
                artStatus = null
            }
        }
    }

    fun stopScrape() {
        scrapeJob?.cancel()
    }

    fun stopAchievementsSync() {
        achievementsJob?.cancel()
    }

    /** Games found on device with RetroAchievements or Steam achievement data, from the last sync. */
    fun achievementGames(): List<com.mist.launcher.data.AchievementGame> = com.mist.launcher.data.AchievementsCache.load(context)

    fun achievementsFor(itemId: String) = achievementGames().firstOrNull { it.itemId == itemId }

    /**
     * Matches every ROM and Steam game actually on the device against RetroAchievements and Steam,
     * fetches each match's achievement list and this account's unlock state, and caches the result so
     * the quick panel (and Mist itself) can show it without a live network call. Only a game whose ROM
     * is still in [data.roms], or whose Steam game is still in [data.steamGames], is ever shown — nothing
     * the account owns elsewhere but isn't actually found here.
     */
    /** [quiet] for an automatic sync (after exiting a game): no "already syncing"/no-account toasts, and
     * no result toast either, since the player isn't watching Settings for it. */
    fun syncAchievements(quiet: Boolean = false) {
        if (achievementsStatus != null) {
            if (!quiet) toast("Achievements are already syncing.")
            return
        }
        val s = data.settings
        val wantRa = s.raUsername.isNotEmpty() && s.raApiKey.isNotEmpty()
        val wantSteam = s.steamRefresh.isNotEmpty() && s.steamKey.isNotEmpty()
        if (!wantRa && !wantSteam) {
            if (!quiet) toast("Add a RetroAchievements account, or sign in to Steam and add its key, in Settings first.")
            return
        }
        achievementsStatus = "Finding games…"
        achievementsJob = viewModelScope.launch {
            val found = mutableListOf<com.mist.launcher.data.AchievementGame>()
            try {
                withContext(Dispatchers.IO) {
                    if (wantRa) syncRetroAchievements(s, found)
                    if (wantSteam) syncSteamAchievements(s, found)
                    achievementsStatus = "Fetching art…"
                    found.indices.forEach { i ->
                        val g = found[i]
                        found[i] = g.copy(
                            iconUrl = com.mist.launcher.data.AchievementsCache.cacheArtwork(context, g.iconUrl) ?: g.iconUrl,
                            achievements = g.achievements.map { a ->
                                a.copy(iconUrl = com.mist.launcher.data.AchievementsCache.cacheArtwork(context, a.iconUrl) ?: a.iconUrl)
                            },
                        )
                    }
                }
                com.mist.launcher.data.AchievementsCache.save(context, found)
                writeAchievementsBridge(found)
                if (!quiet) toast(if (found.isEmpty()) "No achievements found for games on this device." else "Achievements: ${found.size} game(s) matched.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!quiet) toast(e.message ?: "Couldn't sync achievements.")
            } finally {
                achievementsStatus = null
            }
        }
    }

    private var achievementsSyncPending = false

    init {
        watchRaOfflineProxyAwards()
    }

    /** RAOfflineProxy queues an unlock the instant it happens, even while its game is still running and
     * Mist is only sitting in the background \u2014 so watching for that, rather than waiting for the player
     * to return to Mist, is what makes an offline unlock show up close to instantly instead of on the next
     * resume or manual sync. Harmless to call again: a no-op once already watching. */
    private fun watchRaOfflineProxyAwards() {
        com.mist.launcher.data.RaOfflineProxy.observeAwards(context) { syncAchievements(quiet = true) }
    }

    /** Called whenever Mist comes back to the front, same as [checkAutoUploadOnResume]: if the last thing
     * launched could have moved achievement progress, re-sync quietly in the background now that it's
     * done, rather than waiting for the player to open Settings and press the button themselves. Also
     * retries [watchRaOfflineProxyAwards], in case its permission was only just granted. */
    fun checkAchievementsSyncOnResume() {
        watchRaOfflineProxyAwards()
        if (!achievementsSyncPending) return
        achievementsSyncPending = false
        syncAchievements(quiet = true)
    }

    /** RA has no "look this hash up" call, so each console's achievement-bearing games (with their known
     * hashes) are fetched once and matched locally against every ROM's own hash. */
    private suspend fun syncRetroAchievements(s: Settings, into: MutableList<com.mist.launcher.data.AchievementGame>) {
        val roms = allItems.filter { it.rom != null }
        if (roms.isEmpty()) {
            android.util.Log.w("Achievements", "RA: no ROMs in the library at all.")
            return
        }
        com.mist.launcher.data.NativeHash.initialize(context)
        achievementsStatus = "Looking up RetroAchievements consoles…"
        val consoles = runCatching { com.mist.launcher.data.RetroAchievements.consoleNames(s.raUsername, s.raApiKey) }
            .onFailure { android.util.Log.w("Achievements", "RA: couldn't fetch the console list.", it) }.getOrNull()
        if (consoles == null) return
        android.util.Log.w("Achievements", "RA: ${consoles.size} consoles known to this account; ${roms.size} ROMs in the library.")
        val pendingAwards = com.mist.launcher.data.RaOfflineProxy.pending(context)
        val byPlatform = roms.groupBy { it.platform.id }
        var hashed = 0
        var matched = 0
        val hashCache = com.mist.launcher.data.RomHashCache.open(context)
        for ((platformId, items) in byPlatform) {
            val platform = items.first().platform
            val consoleId = com.mist.launcher.data.RetroAchievements.consoleIdFor(platform, consoles)
            if (consoleId == null) {
                android.util.Log.w("Achievements", "RA: no console match for platform \"${platform.name}\" ($platformId, ${items.size} ROM(s)).")
                continue
            }
            achievementsStatus = "Checking ${platform.name}…"
            val games = runCatching { com.mist.launcher.data.RetroAchievements.gamesForConsole(s.raUsername, s.raApiKey, consoleId) }
                .onFailure { android.util.Log.w("Achievements", "RA: couldn't fetch the game list for console $consoleId ($platformId).", it) }.getOrNull()
            if (games == null) continue
            android.util.Log.w("Achievements", "RA: console $consoleId ($platformId) has ${games.hashToGame.size} known hashes.")
            if (games.hashToGame.isEmpty()) continue
            for (item in items) {
                val rom = item.rom ?: continue
                val uri = Uri.parse(rom.uri)
                val stat = romFileStat(uri)
                if (stat == null) {
                    android.util.Log.w("Achievements", "RA: couldn't stat \"${item.title}\"'s ROM file.")
                    continue
                }
                val (size, modified) = stat
                val cached = hashCache.has(rom.uri, size, modified)
                val hash = if (cached) {
                    hashCache.get(rom.uri, size, modified)
                } else {
                    // rcheevos reads only the bytes its console's own algorithm needs — a handful of
                    // sectors even for a multi-GB disc image — so there's no size to skip past here.
                    val fresh = runCatching { com.mist.launcher.data.NativeHash.hash(consoleId, uri) }
                        .onFailure { android.util.Log.w("Achievements", "RA: couldn't read \"${item.title}\"'s ROM file.", it) }.getOrNull()
                    hashCache.put(rom.uri, size, modified, fresh)
                    fresh
                }
                if (cached) android.util.Log.w("Achievements", "RA: \"${item.title}\" hash unchanged since last sync, skipped re-reading.")
                if (hash == null) continue
                hashed++
                val match = games.hashToGame[hash]
                if (match == null) {
                    android.util.Log.w("Achievements", "RA: \"${item.title}\" hashed to $hash, no match on console $consoleId.")
                    continue
                }
                matched++
                val progress = runCatching { com.mist.launcher.data.RetroAchievements.gameProgress(s.raUsername, s.raApiKey, match.first) }
                    .onFailure { android.util.Log.w("Achievements", "RA: matched \"${item.title}\" to game ${match.first} but couldn't fetch progress.", it) }.getOrNull()
                if (progress == null) continue
                // RAOfflineProxy's queue is specific to whichever single game it last tracked; the server
                // itself won't show these as earned until the proxy is back online and uploads them.
                val notYetUploaded = pendingAwards?.takeIf { it.gameId == match.first }?.achievementIds.orEmpty()
                val achievements = progress.achievements.map {
                    com.mist.launcher.data.AchievementEntry(
                        it.id.toString(), it.title, it.description, it.badgeUrl, it.points,
                        it.earned || it.id.toString() in notYetUploaded,
                    )
                }
                into.add(
                    com.mist.launcher.data.AchievementGame(
                        item.id, item.title, "ra", "https://media.retroachievements.org/Images/${progress.iconUrl.substringAfterLast('/')}",
                        achievements.count { it.earned }, progress.total, achievements,
                    ),
                )
            }
        }
        hashCache.flush()
        android.util.Log.w("Achievements", "RA: hashed $hashed ROM(s), matched $matched.")
    }

    /** A ROM's size and last-modified time (content-provider metadata, not a read of the file itself), used
     * to tell [com.mist.launcher.data.RomHashCache] whether a cached hash is still good. */
    private fun romFileStat(uri: Uri): Pair<Long, Long>? = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(android.provider.DocumentsContract.Document.COLUMN_SIZE, android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED),
            null, null, null,
        )?.use { c -> if (c.moveToFirst()) c.getLong(0) to c.getLong(1) else null }
    }.getOrNull()

    private suspend fun syncSteamAchievements(s: Settings, into: MutableList<com.mist.launcher.data.AchievementGame>) {
        val steamId = runCatching { com.mist.launcher.data.SteamAuth.steamId(s.steamRefresh) }
            .onFailure { android.util.Log.w("Achievements", "Steam: couldn't read the SteamID out of the sign-in.", it) }.getOrNull()
        if (steamId == null) return
        val items = allItems.filter { it.gn != null && it.gn.source == "STEAM" }
        android.util.Log.w("Achievements", "Steam: $steamId, ${items.size} Steam game(s) in the library.")
        for (item in items) {
            val appId = item.gn?.appId ?: continue
            achievementsStatus = "Checking ${item.title}…"
            val progress = runCatching { com.mist.launcher.data.SteamAchievements.progress(s.steamKey, steamId, appId) }
                .onFailure { android.util.Log.w("Achievements", "Steam: \"${item.title}\" (app $appId) failed.", it) }.getOrNull()
            if (progress == null) {
                android.util.Log.w("Achievements", "Steam: \"${item.title}\" (app $appId) returned nothing (likely no achievements, or auth failed silently).")
                continue
            }
            if (progress.total == 0) continue
            into.add(
                com.mist.launcher.data.AchievementGame(
                    item.id, item.title, "steam", progress.achievements.firstOrNull()?.iconUrl ?: "",
                    progress.unlocked, progress.total,
                    progress.achievements.map {
                        com.mist.launcher.data.AchievementEntry(it.apiName, it.name, it.description, it.iconUrl, 0, it.earned)
                    },
                ),
            )
        }
    }

    /** A compact summary SystemUI's quick-access panel can read without touching Mist's own cache file:
     * which found games have achievement data, how far along each is, and (if one is currently playing)
     * that game's own achievement list, ready to show first instead of the picker. */
    private fun writeAchievementsBridge(games: List<com.mist.launcher.data.AchievementGame>) {
        val summary = org.json.JSONArray()
        games.forEach { g ->
            summary.put(
                org.json.JSONObject().put("itemId", g.itemId).put("title", g.title)
                    .put("unlocked", g.unlocked).put("total", g.total).put("iconUrl", g.iconUrl),
            )
        }
        context.getSharedPreferences("mist_overlay", android.content.Context.MODE_PRIVATE).edit()
            .putString("achievementsIndex", summary.toString())
            .apply()
    }

    fun removeArt(id: String) {
        val meta = data.meta[id] ?: return
        SteamGridDb.Kind.entries.forEach { artwork.discard(meta.art(it)) }
        editMeta(id) { copy(cover = null, hero = null, icon = null, logo = null, wide = null) }
    }

    // ---- collections and platforms ----

    fun createCollection(name: String, firstItem: String? = null): String {
        val id = UUID.randomUUID().toString()
        update { it.copy(collections = it.collections + GameCollection(id, name, listOfNotNull(firstItem))) }
        return id
    }

    fun editCollection(id: String, change: (GameCollection) -> GameCollection) =
        update { d -> d.copy(collections = d.collections.map { if (it.id == id) change(it) else it }) }

    fun deleteCollection(id: String) = update { d -> d.copy(collections = d.collections.filter { it.id != id }) }

    fun moveCollection(id: String, step: Int) =
        update { d -> d.copy(collections = d.collections.moved(step) { it.id == id }) }

    fun createPlatform(name: String): String {
        val id = "user-" + UUID.randomUUID().toString().take(8)
        val platform = Platform(
            id, name, name.take(4).uppercase(), 0xFF2E86C1,
            folders = listOf(name.lowercase().filter { it.isLetterOrDigit() }),
        )
        update { it.copy(platforms = it.platforms + platform) }
        return id
    }

    fun editPlatform(id: String, change: Platform.() -> Platform) =
        update { d -> d.copy(platforms = d.platforms.map { if (it.id == id) it.change() else it }) }

    fun deletePlatform(id: String) = update { d ->
        d.copy(
            platforms = d.platforms.filter { it.id != id },
            roms = d.roms.map { if (it.platformId == id) it.copy(platformId = PLATFORM_UNSORTED) else it },
            meta = d.meta.mapValues { (_, m) -> if (m.platformId == id) m.copy(platformId = null) else m },
        )
    }

    fun movePlatform(id: String, step: Int) = update { d -> d.copy(platforms = d.platforms.moved(step) { it.id == id }) }

    fun restoreDefaultPlatforms() = update { d ->
        val have = d.platforms.map { it.id }.toSet()
        d.copy(platforms = d.platforms + DefaultPlatforms.filter { it.id !in have })
    }

    /**
     * Puts every platform back in Mist's own order, which groups each maker's systems together.
     * A platform this device created by hand, which that order says nothing about, keeps its
     * place right before Unsorted instead; "Move earlier"/"Move later" still work after this.
     */
    fun sortPlatformsByFamily() = update { d ->
        val order = DefaultPlatforms.map { it.id }
        val (unsorted, rest) = d.platforms.partition { it.id == PLATFORM_UNSORTED }
        val sorted = rest.sortedBy { p -> order.indexOf(p.id).let { if (it < 0) Int.MAX_VALUE else it } }
        d.copy(platforms = sorted + unsorted)
    }

    private fun <T> List<T>.moved(step: Int, match: (T) -> Boolean): List<T> {
        val from = indexOfFirst(match)
        val to = from + step
        if (from < 0 || to !in indices) return this
        return toMutableList().apply { add(to, removeAt(from)) }
    }
}
