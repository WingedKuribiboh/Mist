@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mist.launcher.ui

import androidx.compose.animation.core.tween
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawBehind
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
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.abs
import com.mist.launcher.sidepanel.SwipeAway
import com.mist.launcher.sidepanel.PanelMotion
import com.mist.launcher.sidepanel.MenuView
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.Animatable
import android.widget.FrameLayout
import android.view.ViewConfiguration

@Composable
fun AppRoot(vm: MainViewModel) = MistTheme {
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Sounds.init(appContext) } }
    // Read here, not inside the effect, so that changing a setting runs the effect again.
    val settings = vm.data.settings
    LaunchedEffect(settings.muteSystemSounds, settings.accentColor, settings.ledGlow, settings.ledCalLeft, settings.ledCalRight) {
        // The system module applies these; tell it the values have changed.
        appContext.getSharedPreferences("mist_overlay", android.content.Context.MODE_PRIVATE).edit()
            .putBoolean("muteSystem", settings.muteSystemSounds)
            .putInt("accent", settings.accentColor.light.toInt())
            .putInt("accentDeep", settings.accentColor.deep.toInt())
            .putBoolean("ledGlow", settings.ledGlow)
            .putString("ledCalLeft", settings.ledCalLeft)
            .putString("ledCalRight", settings.ledCalRight).apply()
        appContext.contentResolver.notifyChange(android.net.Uri.parse("content://com.mist.launcher.theme"), null)
    }
    SideEffect {
        Sounds.enabled = settings.uiSounds
        com.mist.launcher.sidepanel.Ambient.setWanted(settings.ambient)
        Palette.oled = settings.oled
        Palette.accentColor = settings.accentColor
        Lights.enabled = settings.ledGlow
        com.mist.launcher.sidepanel.Style.accent(settings.accentColor.light.toInt(), settings.accentColor.deep.toInt())
        com.mist.launcher.sidepanel.Style.oled(settings.oled)
        com.mist.launcher.sidepanel.StatusStrip.hide(settings.hiddenIcons)
        MenuOverlayService.enabled = settings.appMenuOverlay
        appContext.getSharedPreferences("mist_overlay", android.content.Context.MODE_PRIVATE).edit()
            .putBoolean("enabled", settings.appMenuOverlay)
            .putBoolean("oled", settings.oled)
            .putBoolean("switcherRow", settings.switcherRow)
            .putBoolean("sounds", settings.uiSounds)
            .putStringSet("hiddenIcons", settings.hiddenIcons).apply()
    }
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides MistScrollSpec) {
    Box(Modifier.fillMaxSize()) {
        // The general backdrop: screens with their own art (a hero image, a store page's tint) paint
        // over this; everywhere else — Settings, Guided Setup, Achievements, Discord — it shows through.
        // The corner glow (same pool Guided Setup always had, now everywhere) is baked into its own
        // shader pass rather than drawn here in Compose: this is a full-screen SurfaceView, whose
        // surface sits behind the window's normal content and silently erases anything drawn behind
        // it in Compose — including a drawBehind on this very Box — no matter the declared z-order.
        MistBackground(Modifier.fillMaxSize())
        val setup = vm.setupStep
        if (setup != null) {
            if (vm.steamWeb) SteamWeb(vm) else SetupScreen(vm, setup)
            OverlayHost(vm)
            return@Box
        }
        val achievementsItemId = vm.achievementsItemId
        if (achievementsItemId != null) {
            AchievementsScreen(vm, achievementsItemId)
            OverlayHost(vm)
            return@Box
        }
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
        // A thin strip on the left edge opens the menu by touch, where the system module is not there
        // to do it. The module takes the touch over, which cancels this one; so open only on release,
        // or the swipe would bring up both menus.
        Box(
            Modifier.fillMaxHeight().width(18.dp).pointerInput(Unit) {
                var across = 0f
                detectHorizontalDragGestures(
                    onDragStart = { across = 0f },
                    onDragEnd = { if (across > 24.dp.toPx()) vm.openSidebar() },
                ) { _, drag -> across += drag }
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
    val item = vm.highlightId?.let { vm.item(it) }
    val hero = item?.meta?.hero
    val artAccent = item?.let { rememberArtAccent(it, vm.data.settings.accentMode) }
    Crossfade(hero, label = "hero") { uri ->
        val bitmap = rememberImage(uri, 600)
        if (bitmap != null) {
            // The whole screen is painted, so the art fades out with no seam against the backdrop.
            // Hero art replaces the root Box's own background outright, so it carries the same corner
            // glow itself — in the game's own highlight colour, like the mist already does over it. The
            // glow is drawn last, over the hero art rather than behind it: drawn behind, it was hidden
            // wherever the art's own opaque content covers it (nearly the whole screen), surviving only
            // below the art's own box — where, on a screen with nothing else to cover that seam (Library,
            // unlike Home's shelf row), the art's fade-to-background met a background that, just past the
            // seam, abruptly picked up a glow tint the fade never accounted for.
            Box(Modifier.fillMaxSize().background(Palette.bg)) {
                Box(Modifier.fillMaxWidth().fillMaxHeight(0.72f)) {
                    Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    // The theme's own fade over the art, darkening it in Dark mode and lightening it in
                    // Light mode, same as everywhere else, rather than always toward a plain backdrop. Off,
                    // the art keeps its own colour, but the bottom edge still eases into the backdrop below
                    // it — just over a shorter stretch, with no wash over the rest of the art.
                    Box(
                        Modifier.fillMaxSize().background(
                            if (vm.data.settings.heroThemeTint) {
                                Brush.verticalGradient(
                                    0f to Palette.bg.copy(alpha = 0.25f),
                                    0.45f to Palette.bg.copy(alpha = 0.3f),
                                    1f to Palette.bg,
                                )
                            } else {
                                Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    0.82f to Color.Transparent,
                                    1f to Palette.bg,
                                )
                            },
                        ),
                    )
                }
                // Over a game's own hero art, the mist glows in that game's highlight colour, not the
                // theme's — the full screen now, not just the art's own box, so it does not hard-clip at
                // that box's own bottom edge the same way the corner glow above once did.
                if (vm.data.settings.mistOverHero) MistBackground(Modifier.fillMaxSize(), overlay = true, accent = artAccent ?: Palette.accent)
                Box(
                    Modifier.fillMaxSize().drawBehind {
                        drawRect(
                            Brush.radialGradient(
                                listOf((artAccent ?: Palette.accentDeep).copy(alpha = 0.28f), Color.Transparent),
                                center = androidx.compose.ui.geometry.Offset(size.width * 0.85f, 0f), radius = size.width * 0.7f,
                            ),
                        )
                    },
                )
            }
        }
    }
}

/**
 * The section menu: hidden until Home is pressed. It is the view shown over other apps, moving the
 * same way, and a swipe to the left takes it away under the finger.
 */
@Composable
private fun Sidebar(vm: MainViewModel) {
    val shown = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    suspend fun glide(to: Float) {
        val full = if (to > shown.value) PanelMotion.OPEN_MS else PanelMotion.CLOSE_MS
        val time = maxOf(100, (full * abs(to - shown.value)).toInt())
        shown.animateTo(to, tween(time, easing = Easing { PanelMotion.settle(it) }))
    }
    LaunchedEffect(vm.sidebarOpen) { glide(if (vm.sidebarOpen) 1f else 0f) }
    val present by remember { derivedStateOf { vm.sidebarOpen || shown.value > 0f } }
    if (!present) return
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { context ->
            val density = context.resources.displayMetrics.density
            val travel = PanelMotion.TRAVEL_DP * density
            val swipe = object : SwipeAway.Listener {
                var from = 0f

                override fun start() {
                    from = shown.value
                }

                override fun move(distance: Float) {
                    scope.launch { shown.snapTo((from - distance / travel).coerceIn(0f, 1f)) }
                }

                override fun end(away: Boolean) {
                    if (away) vm.closeSidebar() else scope.launch { glide(1f) }
                }
            }
            // The scrim behind the panel: any touch there, tap or drag, just closes the menu, rather
            // than being picked up as a half-finished swipe of the panel and snapping it back open.
            // Only the panel strip itself (its own child, below) is swiped away by its own edge.
            FrameLayout(context).apply {
                isFocusable = false
                defaultFocusHighlightEnabled = false
                setOnClickListener { vm.closeSidebar() }
                val panel = SwipeAway(context, swipe, ViewConfiguration.get(context).scaledTouchSlop, false).apply {
                    isFocusable = false
                    defaultFocusHighlightEnabled = false
                    val menu = MenuView(
                        context, vm.section.name, vm.data.settings.swapAB,
                        { vm.go(Section.valueOf(it)) }, { vm.toggleSidebar() },
                    )
                    vm.sideMenu = menu
                    addView(menu, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                }
                addView(panel, FrameLayout.LayoutParams((MenuView.WIDTH_DP * density).roundToInt(), FrameLayout.LayoutParams.MATCH_PARENT))
            }
        },
        update = { view ->
            val panel = view.getChildAt(0)
            val width = MenuView.WIDTH_DP * view.resources.displayMetrics.density
            panel.translationX = -width * (1f - PanelMotion.ease(shown.value))
            view.setBackgroundColor(android.graphics.Color.argb((255 * PanelMotion.dim(shown.value)).roundToInt(), 0, 0, 0))
        },
        modifier = Modifier.fillMaxSize().focusProperties { canFocus = false },
    )
}

@Composable
private fun TopBar(vm: MainViewModel) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        // The Store has its own banner, which scrolls with its main page.
        if (vm.section != Section.HOME && vm.section != Section.STORE) {
            // In a pill of its own where the page scrolls behind it.
            val pill = if (vm.section == Section.LIBRARY || vm.section == Section.SETTINGS) {
                Modifier.background(Palette.pill, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 3.dp)
            } else {
                Modifier
            }
            SectionHeader(vm.section, pill)
        }
        val busy = if (vm.scanning) "Scanning…" else vm.artStatus
        if (busy != null) Text(busy, Modifier.padding(start = 14.dp), color = Palette.accent, fontSize = 12.sp)
        Spacer(Modifier.weight(1f))
        DownloadsPill(vm)
        // A dark pill keeps the status readable over bright hero art.
        androidx.compose.ui.viewinterop.AndroidView(factory = { com.mist.launcher.sidepanel.StatusStrip.pill(it) })
    }
}

/** Sits beside the battery and clock on every page while anything is downloading; A opens the queue. */
@Composable
private fun DownloadsPill(vm: MainViewModel) {
    val pending = vm.pendingAnyDownload
    if (pending == 0) return
    val active = vm.downloads.firstOrNull { it.state == MainViewModel.Download.State.ACTIVE }
    val activeFirmware = vm.firmwareDownloads.firstOrNull { it.state == MainViewModel.FirmwareDownload.State.ACTIVE }
    Focusable(
        onClick = { downloadsMenu(vm) },
        modifier = Modifier.padding(end = 8.dp),
        color = Palette.pill,
        focusedColor = Palette.accentDeep,
        radius = 12.dp,
        grow = 1.05f,
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.KeyboardArrowDown, "Downloads", Modifier.size(14.dp), tint = Palette.accent)
            Text(
                buildString {
                    when {
                        active != null -> append(if (active.percent >= 0) "${active.percent}%  ${formatSpeed(active.speed)}" else formatSpeed(active.speed))
                        activeFirmware != null -> append(if (activeFirmware.percent >= 0) "${activeFirmware.percent}%  ${formatSpeed(activeFirmware.speed)}" else formatSpeed(activeFirmware.speed))
                    }
                    if (pending > 1) append("  +${pending - 1}")
                },
                Modifier.padding(start = 6.dp), color = Palette.text, fontSize = 13.sp, fontWeight = FontWeight.Medium,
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
            .background(Palette.pill, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
        color = Palette.text, fontSize = 11.sp, maxLines = 1,
    )
}
