package com.mist.launcher.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mist.launcher.MainViewModel
import com.mist.launcher.data.AccentMode
import com.mist.launcher.data.AndroidApps
import com.mist.launcher.data.AccentColor
import com.mist.launcher.data.Modules
import com.mist.launcher.data.Root
import com.mist.launcher.data.RomScanner

/** The pages of the guided setup, in order. */
enum class SetupStep(val label: String, val title: String, val about: String) {
    WELCOME(
        "Welcome", "Welcome to Mist",
        "A few short steps to get your games on screen. Everything here can be changed later in Settings, and you can skip anything you do not need.",
    ),
    ACCESS(
        "Access", "Let Mist do its job",
        "These let Mist list recent games, show your notifications in its quick panel and draw over games. Select one to turn it on.",
    ),
    MODULES(
        "Modules", "Add Mist to Android",
        "With root, Mist can become the app switcher and add its quick panel and edge gestures. This installs a Magisk module and turns Mist on in LSPosed. A restart finishes it, and the module turns itself off if the device cannot start properly with it.",
    ),
    HOME(
        "Home app", "Make Mist your home screen",
        "So that the Home button brings you back to your games.",
    ),
    CONTROLS(
        "Controller", "Set up your buttons and sounds",
        "Use the d-pad or stick to move, A to select and B to go back. Auto Nintendo layout switches the controller to match while you play a Nintendo system; it needs root and the quick panel module.",
    ),
    KEYBOARD(
        "Keyboard", "A keyboard for the controller",
        "Mist Keyboard, modeled on the SteamOS on-screen keyboard, is built in, for typing with the d-pad or sticks instead of touch. Turning it on and switching to it both happen in Android's own settings.",
    ),
    GAMES(
        "Games", "Where are your games?",
        "Choose the folder that holds your ROMs. Mist only reads from it, apart from saving Store downloads there. Android games are found on their own.",
    ),
    ARTWORK(
        "Artwork", "Covers and backgrounds",
        "With a free SteamGridDB key Mist downloads covers, logos and backgrounds. Without one it draws its own from your game's icon. The artwork can be kept inside Mist or in a folder you choose.",
    ),
    STORE(
        "Store", "Connect your library",
        "Connect a RomM server to download from, sign in to Steam to see your library, and point Mist at GameNative's export folder to play those games from here.",
    ),
    ACHIEVEMENTS(
        "Achievements", "Track your progress",
        "Add a RetroAchievements username and Web API key, and/or a Steam Web API key, to see achievements as you play.",
    ),
    LOOK("Look", "Make it yours", "Pick the colors Mist uses for the selected item."),
    DONE("Done", "You're all set", "Press the Home button at any time for the Mist menu."),
}

private fun hasNotificationAccess(context: Context) =
    Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")?.contains("${context.packageName}/") == true

private fun isHomeApp(context: Context): Boolean {
    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    return context.packageManager.resolveActivity(home, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
        ?.activityInfo?.packageName == context.packageName
}

private fun onOff(v: Boolean) = if (v) "On" else "Off"

fun confirmRestart(vm: MainViewModel) = vm.confirm("Restart now to finish?", "Restart") { vm.restartDevice() }

private fun moduleOptions(vm: MainViewModel, context: Context): List<Entry> = buildList {
    if (!Root.available() && !Root.tempRootAvailable()) {
        add(Entry("Root access", "This device is not rooted") { vm.toast("Mist works without root; this page is only for rooted devices.") })
        return@buildList
    }
    val state = vm.modules
    val work = vm.rootWork
    if (!Root.granted(context) || state == null) {
        add(Entry("Set up the modules", work ?: "Asks for root") { vm.setUpModules() })
        return@buildList
    }
    val system = when {
        !Modules.systemSupported -> "Needs Android 13"
        !state.systemInstalled -> "Not installed"
        state.systemDisabled -> "Turned off"
        state.systemPending -> "Restart to finish"
        state.systemActive -> "Working"
        else -> "Installed, not working"
    }
    val hooks = when {
        !state.framework -> "Needs LSPosed (Vector)"
        !state.enabled || !state.scoped -> "Off"
        state.needsRestart -> "Restart to finish"
        else -> "On"
    }
    val missing = (Modules.systemSupported && (!state.systemInstalled || state.systemDisabled)) ||
        (state.framework && (!state.enabled || !state.scoped))
    if (missing) add(Entry("Set up the modules", work ?: "Install and turn on") { vm.setUpModules() })
    add(
        Entry("System module (app switcher)", work ?: system) {
            if (Modules.systemSupported) vm.confirm("Install the system module again?", "Install") { vm.setUpModules(reinstall = true) }
        },
    )
    add(Entry("LSPosed module (quick panel, gestures)", work ?: hooks) { vm.setUpModules() })
}

/** The choices on one page. */
private fun options(vm: MainViewModel, context: Context, step: SetupStep): List<Entry> {
    val s = vm.data.settings
    val own = Uri.parse("package:${context.packageName}")
    return when (step) {
        SetupStep.WELCOME -> listOf(
            Entry("Import settings from a file", "") {
                vm.confirm("Replace every current setting with the ones in that file?", "Choose file") { vm.openSettingsImportPicker() }
            },
        )
        SetupStep.DONE -> emptyList()
        SetupStep.ACCESS -> buildList {
            if (!vm.magiskInstalled()) {
                val status = when (val latest = AndroidApps.latest[vm.magiskEntry.id]) {
                    is AndroidApps.Latest.Found -> latest.release.version
                    is AndroidApps.Latest.Failed -> latest.why
                    else -> "Looking…"
                }
                add(Entry("Install Magisk", if (vm.magiskEntry.id in AndroidApps.progress) "Installing…" else status) { vm.installMagisk() })
            }
            if (Root.available() || Root.tempRootAvailable()) {
                add(Entry("Do it all with root", vm.rootWork ?: if (Root.granted(context)) "Done" else "Recommended") { vm.useRoot() })
            }
            add(Entry("Usage access", if (vm.hasUsageAccess) "On" else "Off") { vm.openSystem(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) })
            add(Entry("Notification access", onOff(hasNotificationAccess(context))) { vm.openSystem(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) })
            add(Entry("Draw over other apps", onOff(Settings.canDrawOverlays(context))) { vm.openSystem(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, own)) })
        }
        SetupStep.MODULES -> moduleOptions(vm, context)
        SetupStep.HOME -> listOf(
            Entry("Default home app", if (isHomeApp(context)) "Mist" else "Choose") { vm.openSystem(Intent(Settings.ACTION_HOME_SETTINGS)) },
        )
        SetupStep.CONTROLS -> listOfNotNull(
            Entry("Swap A and B", onOff(s.swapAB)) { vm.settings { copy(swapAB = !swapAB) } },
            if (vm.hasLayoutSwitch) Entry("Auto Nintendo layout", onOff(vm.autoLayout)) { vm.toggleAutoLayout() } else null,
            run {
                val vib = com.mist.launcher.sidepanel.Vibration(context)
                Entry("Vibration strength", vib.names()[vib.current()]) {
                    choiceMenu(vm, "Vibration strength", vib.names().mapIndexed { i, label -> label to i }, { vib.current() }) { i -> vib.set(i); vib.buzz(i) }
                }
            },
            Entry("Interface sounds", onOff(s.uiSounds)) { vm.settings { copy(uiSounds = !uiSounds) } },
            Entry("Ambient background sound", onOff(s.ambient)) { vm.settings { copy(ambient = !ambient) } },
        )
        SetupStep.KEYBOARD -> listOf(
            Entry("Enabled", onOff(vm.keyboardEnabled())) { vm.openKeyboardSettings() },
            Entry("Default input method", if (vm.keyboardIsDefault()) "Mist Keyboard" else "Something else") { vm.pickKeyboard() },
        )
        SetupStep.GAMES -> buildList {
            val folders = vm.data.romFolders
            add(
                Entry(
                    "ROMs folder",
                    when (folders.size) {
                        0 -> "Choose"
                        1 -> RomScanner.folderLabel(folders[0])
                        else -> "${folders.size} folders"
                    },
                ) { if (folders.isEmpty()) vm.openFolderPicker() else romFoldersMenu(vm) },
            )
            if (folders.isNotEmpty()) {
                add(Entry("Games found", if (vm.scanning) "Scanning…" else "${vm.data.roms.size}") { vm.rescan() })
            }
            if (context.packageManager.getLaunchIntentForPackage("com.pokedaisy.app") != null) {
                add(Entry("Open Pokémon games with PokeDaisy", onOff(s.pokemonInPokeDaisy)) { vm.settings { copy(pokemonInPokeDaisy = !pokemonInPokeDaisy) } })
            }
        }
        SetupStep.ARTWORK -> listOfNotNull(
            Entry("SteamGridDB key", if (s.sgdbKey.isEmpty()) "Not set" else "Saved") { apiKeyMenu(vm) },
            Entry("Artwork folder", if (s.artFolder.isEmpty()) "Inside Mist" else RomScanner.folderLabel(s.artFolder)) { vm.openArtFolderPicker() },
            if (s.artFolder.isEmpty()) null else Entry("Keep artwork inside Mist again") { vm.setArtFolder("") },
            Entry("Hero backgrounds", onOff(s.heroBackgrounds)) { vm.settings { copy(heroBackgrounds = !heroBackgrounds) } },
        )
        SetupStep.STORE -> listOfNotNull(
            Entry("RomM server", s.rommUrl.ifEmpty { "Not set" }) { rommConnectMenu(vm) },
            Entry("Steam account", if (s.steamRefresh.isEmpty()) "Sign in with a QR code" else "${vm.data.steamLibrary.size} games, sync again") { vm.openSteamLogin() },
            Entry("GameNative export folder", if (s.gnFolder.isEmpty()) "Not set" else RomScanner.folderLabel(s.gnFolder)) { vm.openGnFolderPicker() },
            if (s.gnFolder.isEmpty()) null else Entry("Sync GameNative library", countLabel(vm.data.steamGames.size)) { vm.syncGameNative() },
        )
        SetupStep.ACHIEVEMENTS -> listOfNotNull(
            Entry("RetroAchievements username", s.raUsername.ifEmpty { "Not set" }) {
                vm.prompt("RetroAchievements username") { v -> vm.settings { copy(raUsername = v.trim()) } }
            },
            Entry("RetroAchievements Web API key", if (s.raApiKey.isEmpty()) "Not set" else "Saved") {
                vm.prompt("Web API key, from your RetroAchievements Settings page") { v -> vm.settings { copy(raApiKey = v.trim()) } }
            },
            Entry("Steam Web API key", if (s.steamKey.isEmpty()) "Needed \u2014 get one free" else "Saved") {
                vm.prompt("Web API key, from steamcommunity.com/dev/apikey") { v -> vm.settings { copy(steamKey = v.trim()) } }
            },
            Entry("Sync achievements", vm.achievementsStatus ?: "${vm.achievementGames().size} game(s) found") { vm.syncAchievements() },
            if (com.mist.launcher.data.RaOfflineProxy.isInstalled(context)) Entry(
                "RAOfflineProxy",
                if (!com.mist.launcher.data.RaOfflineProxy.hasPermission(context)) "Permission needed \u2014 tap to grant" else "Offline RetroAchievements awards included",
            ) { vm.requestRaOfflineProxyPermission() } else null,
        )
        SetupStep.LOOK -> listOf(
            Entry("Accent color", s.accentColor.label) {
                choiceMenu(vm, "Accent color", AccentColor.entries.map { it.label to it }, { vm.data.settings.accentColor }) { c -> vm.settings { copy(accentColor = c) } }
            },
            Entry("Selected game's color", s.accentMode.label) {
                choiceMenu(vm, "Selected game's color", AccentMode.entries.map { it.label to it }, { vm.data.settings.accentMode }) { m -> vm.settings { copy(accentMode = m) } }
            },
            Entry("OLED black menus", onOff(s.oled)) { vm.settings { copy(oled = !oled) } },
            Entry("Joystick lights match accent", onOff(s.ledGlow)) { vm.settings { copy(ledGlow = !ledGlow) } },
        )
    }
}

/** The guided setup: the steps down the left, the current one's choices on the right. */
@Composable
fun SetupScreen(vm: MainViewModel, step: SetupStep) {
    val context = LocalContext.current
    // Access is granted on Android's own screens, so read it all again on the way back.
    @Suppress("UNUSED_VARIABLE") val returned = vm.resumes
    @Suppress("UNUSED_VARIABLE") val focusRequests = vm.focusTick
    // Reading the modules takes root, which may have been given on another page.
    LaunchedEffect(step, vm.resumes) {
        if (step == SetupStep.ACCESS) vm.checkMagisk()
        if (step == SetupStep.MODULES) vm.checkModules()
        if (step == SetupStep.CONTROLS) vm.checkAutoLayout()
    }
    val entries = options(vm, context, step)
    val keys = entries.map { "setup:$step:${it.label}" }
    val forward = "setup:$step:next"
    val back = "setup:$step:back"
    val skip = "setup:$step:skip"
    val target = vm.focusedKey?.takeIf { it in keys || it == forward || it == back || it == skip } ?: keys.firstOrNull() ?: forward

    Box(
        Modifier.fillMaxSize().drawBehind {
            // A pool of the glow color, so that choosing one shows at once.
            drawRect(
                Brush.radialGradient(
                    listOf(Palette.accentDeep.copy(alpha = 0.28f), Color.Transparent),
                    center = Offset(size.width * 0.85f, 0f), radius = size.width * 0.7f,
                ),
            )
        },
    ) {
        Row(Modifier.fillMaxSize()) {
            Column(
                Modifier.width(190.dp).fillMaxHeight().background(Color.Black.copy(alpha = 0.35f)).padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text("MIST", color = Palette.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
                Spacer(Modifier.height(20.dp))
                SetupStep.entries.forEach { item ->
                    val here = item == step
                    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        val dot = when {
                            here -> Palette.accent
                            item.ordinal < step.ordinal -> Palette.accent.copy(alpha = 0.45f)
                            else -> Palette.text.copy(alpha = 0.18f)
                        }
                        Box(Modifier.size(if (here) 10.dp else 8.dp).background(dot, CircleShape))
                        Spacer(Modifier.width(12.dp))
                        Text(
                            item.label, color = if (here) Palette.text else Palette.dim, fontSize = 13.sp,
                            fontWeight = if (here) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }
            key(step) {
                val enter = remember { Animatable(0f) }
                LaunchedEffect(Unit) { enter.animateTo(1f, tween(260)) }
                Column(
                    Modifier.weight(1f).fillMaxHeight().graphicsLayer {
                        alpha = enter.value
                        translationX = (1f - enter.value) * 24.dp.toPx()
                    }.padding(start = 36.dp, end = 40.dp, top = 36.dp, bottom = 20.dp),
                ) {
                    Text(step.title, color = Palette.text, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    val about = if (step == SetupStep.DONE && vm.restartNeeded) "${step.about} The modules need a restart, which is offered when you finish." else step.about
                    Text(about, Modifier.widthIn(max = 520.dp), color = Palette.dim, fontSize = 14.sp, lineHeight = 20.sp)
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(entries) { i, entry ->
                            ScreenFocusable(
                                vm, keys[i], keys[i] == target, onClick = entry.action,
                                modifier = Modifier.fillMaxWidth().revealRoom(vertical = 20.dp), grow = 1.01f, focusedColor = Palette.accentDeep,
                            ) {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(entry.label, Modifier.weight(1f), color = Palette.text, fontSize = 14.sp)
                                    Text(entry.value, color = Palette.text.copy(alpha = 0.7f), fontSize = 13.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (step == SetupStep.WELCOME) {
                            PillButton(vm, skip, skip == target, "Skip setup") { vm.finishSetup() }
                        } else {
                            PillButton(vm, back, back == target, "Back") { vm.setupMove(-1) }
                        }
                        Spacer(Modifier.weight(1f))
                        val label = when (step) {
                            SetupStep.WELCOME -> "Get started"
                            SetupStep.DONE -> if (vm.restartNeeded) "Finish" else "Go to my games"
                            else -> "Next"
                        }
                        CtaButton(vm, forward, forward == target, label) {
                            if (step == SetupStep.DONE) vm.finishSetup() else vm.setupMove(1)
                        }
                    }
                }
            }
        }
        Text(
            "A Select    B Back", Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 12.dp)
                .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
            color = Palette.text, fontSize = 11.sp,
        )
    }
}
