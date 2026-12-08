@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mist.launcher.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.graphicsLayer
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mist.launcher.MainViewModel
import com.mist.launcher.formatSpeed
import com.mist.launcher.Section
import com.mist.launcher.MenuOverlayService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Date

@Composable
fun AppRoot(vm: MainViewModel) = MistTheme {
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Sounds.init(appContext) } }
    // Read here, not inside the effect, so that changing a setting runs the effect again.
    val settings = vm.data.settings
    LaunchedEffect(settings.muteSystemSounds) {
        // The side panel module applies this one; tell it the value has changed.
        appContext.getSharedPreferences("mist_overlay", android.content.Context.MODE_PRIVATE).edit()
            .putBoolean("muteSystem", settings.muteSystemSounds).apply()
        appContext.contentResolver.notifyChange(android.net.Uri.parse("content://com.mist.launcher.theme"), null)
    }
    SideEffect {
        Sounds.enabled = settings.uiSounds
        com.mist.launcher.sidepanel.Ambient.setWanted(settings.ambient)
        Palette.oled = settings.oled
        com.mist.launcher.sidepanel.StatusStrip.hide(settings.hiddenIcons)
        MenuOverlayService.enabled = settings.appMenuOverlay
        appContext.getSharedPreferences("mist_overlay", android.content.Context.MODE_PRIVATE).edit()
            .putBoolean("enabled", settings.appMenuOverlay)
            .putBoolean("oled", settings.oled)
            .putBoolean("sounds", settings.uiSounds)
            .putStringSet("hiddenIcons", settings.hiddenIcons).apply()
    }
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides MistScrollSpec) {
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Palette.bgTop, Palette.bg)))) {
        HeroBackground(vm)
        // A Store platform page's colour, from the very top of the screen down.
        vm.pageTint?.let {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to it.copy(alpha = 0.6f), 0.55f to it.copy(alpha = 0.14f), 1f to Color.Transparent)))
        }
        Column(Modifier.fillMaxSize()) {
            // On these pages both bars float, so lists scroll to the screen's edges behind them.
            val floating = (vm.section == Section.STORE && !vm.steamWeb) || vm.section == Section.LIBRARY || vm.section == Section.SETTINGS
            if (!floating) TopBar(vm)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                key(vm.section) {
                    // The new page eases in. Only one page is composed, so focus is never shared with the old one.
                    val enter = remember { androidx.compose.animation.core.Animatable(0f) }
                    LaunchedEffect(Unit) { enter.animateTo(1f, androidx.compose.animation.core.tween(220)) }
                    Box(
                        Modifier.fillMaxSize().graphicsLayer {
                            alpha = enter.value
                            translationY = (1f - enter.value) * 10.dp.toPx()
                        },
                    ) {
                    when (vm.section) {
                        Section.HOME -> HomeScreen(vm)
                        Section.LIBRARY -> LibraryScreen(vm)
                        Section.SETTINGS -> SettingsScreen(vm)
                        Section.DISCORD -> DiscordScreen(vm)
                        Section.STORE -> StoreScreen(vm)
                    }
                    }
                }
                if (floating) {
                    TopBar(vm)
                    Box(Modifier.align(Alignment.BottomStart)) { HintBar(vm.section) }
                }
            }
            if (!floating) HintBar(vm.section)
        }
        // A thin strip on the left edge opens the menu by touch.
        Box(
            Modifier.fillMaxHeight().width(18.dp).pointerInput(Unit) {
                detectHorizontalDragGestures { _, drag -> if (drag > 6f) vm.openSidebar() }
            },
        )
        Sidebar(vm)
        OverlayHost(vm)
    }
    }
}

/** SteamGridDB hero art for the highlighted game, fading into the normal backdrop. */
@Composable
private fun HeroBackground(vm: MainViewModel) {
    if (!vm.data.settings.heroBackgrounds || (vm.section != Section.HOME && vm.section != Section.LIBRARY)) return
    val hero = vm.highlightId?.let { vm.item(it) }?.meta?.hero
    Crossfade(hero, label = "hero") { uri ->
        val bitmap = rememberImage(uri, 600)
        if (bitmap != null) {
            // The whole screen is painted, so the art fades out with no seam against the backdrop.
            Box(Modifier.fillMaxSize().background(Palette.bg)) {
                Box(Modifier.fillMaxWidth().fillMaxHeight(0.72f)) {
                    Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(
                                0f to Palette.bg.copy(alpha = 0.25f),
                                0.45f to Palette.bg.copy(alpha = 0.3f),
                                1f to Palette.bg,
                            ),
                        ),
                    )
                }
            }
        }
    }
}

/** The section menu: hidden until Home is pressed. Laid out like the side panel, from the other edge. */
@Composable
private fun Sidebar(vm: MainViewModel) {
    AnimatedVisibility(vm.sidebarOpen, enter = fadeIn(tween(200)), exit = fadeOut(tween(190))) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f))
                .focusProperties { canFocus = false }
                .clickable(remember { MutableInteractionSource() }, indication = null) { vm.closeSidebar() },
        ) {
            val selectedRequester = remember { FocusRequester() }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                runCatching { selectedRequester.requestFocus() }
            }
            Column(
                Modifier.animateEnterExit(
                    enter = slideInHorizontally(tween(240, easing = LinearOutSlowInEasing)) { -it },
                    exit = slideOutHorizontally(tween(190, easing = FastOutLinearInEasing)) { -it },
                ).width(304.dp).fillMaxHeight().background(Brush.verticalGradient(listOf(Palette.bgTop, Palette.bg)))
                    .pointerInput(Unit) { detectTapGestures { } }
                    .focusProperties { exit = { if (vm.sidebarOpen) FocusRequester.Cancel else FocusRequester.Default } }
                    .focusGroup(),
            ) {
                Column(
                    Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                ) {
                    Section.entries.forEach { section ->
                        val selected = vm.section == section
                        val icon = when (section) {
                            Section.HOME -> Icons.Filled.Home
                            Section.LIBRARY -> Icons.Filled.List
                            Section.SETTINGS -> Icons.Filled.Settings
                            Section.DISCORD -> Icons.Filled.Email
                            Section.STORE -> Icons.Filled.ShoppingCart
                        }
                        Focusable(
                            onClick = { vm.go(section) },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            requester = if (selected) selectedRequester else null,
                            grow = 1f,
                        ) { focused ->
                            Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(icon, section.label, Modifier.size(20.dp), tint = if (selected) Palette.accent else if (focused) Color.White else Palette.dim)
                                Text(section.label, Modifier.padding(start = 12.dp), color = Palette.text, fontSize = 15.sp, maxLines = 1)
                            }
                        }
                    }
                }
                MenuHints("A Select    B Close")
            }
        }
    }
}

@Composable
private fun TopBar(vm: MainViewModel) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        // The Store has its own banner, which scrolls with its main page.
        if (vm.section != Section.HOME && vm.section != Section.STORE) {
            // In a pill of its own where the page scrolls behind it.
            val pill = if (vm.section == Section.LIBRARY || vm.section == Section.SETTINGS) {
                Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 3.dp)
            } else {
                Modifier
            }
            Text(vm.section.label.uppercase(), pill, color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        }
        val busy = if (vm.scanning) "Scanning…" else vm.artStatus
        if (busy != null) Text(busy, Modifier.padding(start = 14.dp), color = Palette.accent, fontSize = 12.sp)
        Spacer(Modifier.weight(1f))
        DownloadsPill(vm)
        // A dark pill keeps the status readable over bright hero art.
        androidx.compose.ui.viewinterop.AndroidView(
            factory = { com.mist.launcher.sidepanel.StatusStrip(it) },
            modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

/** Sits beside the battery and clock on every page while anything is downloading; A opens the queue. */
@Composable
private fun DownloadsPill(vm: MainViewModel) {
    val pending = vm.pendingDownloads
    if (pending == 0) return
    val active = vm.downloads.firstOrNull { it.state == MainViewModel.Download.State.ACTIVE }
    Focusable(
        onClick = { downloadsMenu(vm) },
        modifier = Modifier.padding(end = 8.dp),
        color = Color.Black.copy(alpha = 0.6f),
        focusedColor = Palette.accentDeep,
        radius = 12.dp,
        grow = 1.05f,
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.KeyboardArrowDown, "Downloads", Modifier.size(14.dp), tint = Palette.accent)
            Text(
                buildString {
                    if (active != null) append(if (active.percent >= 0) "${active.percent}%  ${formatSpeed(active.speed)}" else formatSpeed(active.speed))
                    if (pending > 1) append("  +${pending - 1}")
                },
                Modifier.padding(start = 6.dp), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun HintBar(section: Section) {
    val hints = when (section) {
        Section.HOME -> "A Play    Y Options    HOME Menu    START Settings"
        Section.LIBRARY -> "A Play    Y Options    X Sort    L/R Category    START Menu    SELECT Search    HOME Menu"
        Section.STORE -> "A Download    B Back    SELECT Downloads    HOME Menu"
        Section.DISCORD -> "A Open    Y Pin or unpin    B Back    HOME Menu"
        else -> "A Select    B Back    HOME Menu"
    }
    Text(
        // The same pill as the battery and clock.
        hints, Modifier.padding(start = 18.dp, top = 2.dp, bottom = 6.dp)
            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
        color = Palette.text, fontSize = 11.sp, maxLines = 1,
    )
}
