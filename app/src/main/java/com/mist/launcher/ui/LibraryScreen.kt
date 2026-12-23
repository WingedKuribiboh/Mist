package com.mist.launcher.ui

import androidx.compose.ui.zIndex
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import com.mist.launcher.Item
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import com.mist.launcher.MainViewModel
import com.mist.launcher.Tab
import com.mist.launcher.data.SortMode

@Composable
fun LibraryScreen(vm: MainViewModel) {
    val tabs = vm.tabs
    // Focus is not state: read the tick so the screen works out again where focus belongs after a menu closes.
    @Suppress("UNUSED_VARIABLE") val focusRequests = vm.focusTick
    val tab = vm.currentTab
    val items = vm.shownItems()
    val sort = vm.data.settings.sort

    val keys = items.map { it.id }
    val target = vm.focusedKey?.takeIf { it in keys || it.startsWith("tool:") || it.startsWith("tab:") }
        ?: keys.firstOrNull() ?: "tool:menu"

    val tabList = rememberLazyListState()
    // Only scroll the pills when some are hidden; if they all fit, they stay put.
    LaunchedEffect(tab.key) {
        if (tabList.canScrollForward || tabList.canScrollBackward) tabList.animateScrollToItem(tabs.indexOfFirst { it.key == tab.key }.coerceAtLeast(0))
    }
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val room = with(androidx.compose.ui.platform.LocalDensity.current) { 40.dp.toPx() }
    LaunchedEffect(tab.key, sort, vm.search) { grid.scrollToItem(0) }
    // L2 and R2 skip by letter through the order currently on screen.
    val shown by rememberUpdatedState(items)
    DisposableEffect(Unit) {
        vm.letterJump = jump@{ step ->
            val list = shown
            val from = list.indexOfFirst { it.id == vm.focusedKey }.coerceAtLeast(0)
            val to = letterTarget(list.map { it.title }, from, step) ?: return@jump
            val gridIndex = if (sort == SortMode.PLATFORM) {
                to + list.subList(0, to + 1).map { it.platform.id }.distinct().size
            } else {
                to
            }
            scope.launch {
                grid.scrollToItem(gridIndex)
                vm.focusedKey = list[to].id
                vm.requestFocus()
            }
        }
        onDispose { vm.letterJump = null }
    }

    // Down from the pills, or up from the buttons below, returns to the game that was selected. The grid runs
    // behind both, so Compose's own search finds no tile "below" a pill.
    fun backToGrid(direction: Key) = Modifier.onPreviewKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown || e.key != direction || items.isEmpty()) return@onPreviewKeyEvent false
        val to = items.indexOfFirst { it.id == vm.highlightId }.coerceAtLeast(0)
        val gridIndex = if (sort == SortMode.PLATFORM) to + items.subList(0, to + 1).map { it.platform.id }.distinct().size else to
        scope.launch {
            if (grid.layoutInfo.visibleItemsInfo.none { it.key == items[to].id }) grid.scrollToItem(gridIndex)
            vm.focusedKey = items[to].id
            vm.requestFocus()
        }
        true
    }

    val park = remember { androidx.compose.ui.focus.FocusRequester() }
    val parking = remember { booleanArrayOf(false) }
    DisposableEffect(Unit) {
        vm.parkFocus = {
            // Stays focusable until focus has moved on: switching it off sooner drops focus again.
            parking[0] = true
            runCatching { park.requestFocus() }
        }
        onDispose { vm.parkFocus = null }
    }

    // The tabs and the tools float over the grid, between the status bar above and the hints below.
    Box(
        Modifier.fillMaxSize().pointerInput(tabs) {
            var across = 0f
            detectHorizontalDragGestures(
                onDragStart = { across = 0f },
                onDragEnd = {
                    if (kotlin.math.abs(across) > 80.dp.toPx()) vm.cycleTab(if (across < 0) 1 else -1)
                },
            ) { _, drag -> across += drag }
        },
    ) {
      // Nothing to see; the d-pad cannot reach it.
      Box(
          Modifier.focusRequester(park).onFocusChanged { if (!it.isFocused) parking[0] = false }
              .focusProperties { canFocus = parking[0] }.focusable(),
      )
      Row(Modifier.fillMaxWidth().padding(top = 40.dp).zIndex(1f), verticalAlignment = Alignment.CenterVertically) {
        LazyRow(
            modifier = Modifier.weight(1f),
            state = tabList,
            contentPadding = PaddingValues(start = 18.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(tabs, key = { it.key }) { t ->
                val selected = t.key == tab.key
                val tint = if (vm.data.settings.coloredTabs && t is Tab.OfPlatform) Color(vm.platform(t.id).color) else null
                val fill = when {
                    tint == null -> if (selected) Palette.accent else Palette.card
                    selected -> tint
                    else -> lerp(tint, Palette.bg, 0.45f)
                }
                val ink = when {
                    tint == null -> if (selected) Palette.bg else Palette.text
                    selected && tint.luminance() > 0.35f -> Palette.bg
                    else -> Color.White
                }
                ScreenFocusable(
                    vm, "tab:${t.key}", target == "tab:${t.key}",
                    modifier = backToGrid(Key.DirectionDown),
                    onClick = { vm.selectTab(t.key) },
                    options = { vm.toggleTabHidden(t.key) },
                    color = fill,
                    focusedColor = tint ?: Palette.accentDeep,
                    radius = Dimens.pill,
                    accent = if (t is Tab.OfPlatform && vm.data.settings.accentMode != com.mist.launcher.data.AccentMode.FIXED) {
                        lerp(Color(vm.platform(t.id).color), Color.White, 0.25f)
                    } else {
                        null
                    },
                    // The active pill glows even once focus has moved down into the grid, so it stays easy to spot.
                    glow = selected,
                ) {
                    val pad = Modifier.padding(horizontal = 14.dp).height(Dimens.pillHeight).wrapContentHeight(Alignment.CenterVertically)
                    if (t is Tab.OfPlatform && t.id == com.mist.launcher.data.PLATFORM_APPS) {
                        Row(Modifier.padding(horizontal = 14.dp).height(Dimens.pillHeight), verticalAlignment = Alignment.CenterVertically) {
                            AppDrawerIcon(15.dp, ink)
                            Spacer(Modifier.width(7.dp))
                            WordmarkText(vm.platform(t.id), ink, 12.sp, onDark = false)
                        }
                    } else if (t is Tab.OfPlatform) {
                        WordmarkText(vm.platform(t.id), ink, 12.sp, pad, onDark = usesWhiteLogo(t.id))
                    } else {
                        Text(
                            t.label, pad, color = ink, fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
        // Search sits at the top right, long enough to read the current search and with an icon.
        ScreenFocusable(
            vm, "tool:search", target == "tool:search", onClick = { searchLibrary(vm) },
            modifier = backToGrid(Key.DirectionDown).padding(end = 18.dp).width(230.dp), focusedColor = Palette.accentDeep, radius = Dimens.pill,
        ) {
            Row(Modifier.padding(horizontal = 14.dp).height(Dimens.pillHeight), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Search, "Search", Modifier.size(18.dp), tint = Palette.text)
                Text(
                    if (vm.search.isEmpty()) "Search" else "“${vm.search}”", Modifier.padding(start = 8.dp),
                    color = Palette.text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
      }

        // The grid slides in from whichever side the new tab came from, so switching tabs reads as a
        // page turn rather than an instant cut; the actual content underneath swaps right away, in sync
        // with the hero background behind it, which vm.selectTab/cycleTab already move on to at once.
        val tabIndex = tabs.indexOfFirst { it.key == tab.key }.coerceAtLeast(0)
        var lastTabIndex by remember { mutableIntStateOf(tabIndex) }
        val slide = remember { androidx.compose.animation.core.Animatable(1f) }
        val slideRoom = with(androidx.compose.ui.platform.LocalDensity.current) { 420.dp.toPx() }
        LaunchedEffect(tab.key) {
            val dir = if (tabIndex >= lastTabIndex) 1f else -1f
            lastTabIndex = tabIndex
            slide.snapTo(dir)
            slide.animateTo(0f, androidx.compose.animation.core.tween(260, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        }
        Box(
            Modifier.fillMaxSize().graphicsLayer { translationX = slide.value * slideRoom },
        ) {
        if (items.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    if (vm.data.roms.isEmpty()) "No ROMs yet. Press START, then ROM folders, to choose your ROMs folder." else "Nothing here yet.",
                    color = Palette.dim,
                )
            }
        } else {
            // Headings follow the sorted order, so a reversed platform sort stays grouped.
            val groups = if (sort == SortMode.PLATFORM) items.groupBy { it.platform.id }.values.toList() else listOf(items)
            // A whole number of columns, so the leftover width is shared by the two sides instead of piling up on the right.
            BoxWithConstraints(Modifier.fillMaxSize()) {
            val columnCount = ((maxWidth - 36.dp + 12.dp) / (104.dp + 12.dp)).toInt().coerceAtLeast(1)
            LazyVerticalGrid(
                columns = GridCells.Fixed(columnCount),
                state = grid,
                // Up and Down move exactly one row in the same column, however fast they are pressed. Compose's own
                // search works from where tiles are drawn at that instant, which drifts sideways while a scroll runs.
                modifier = Modifier.fillMaxSize().edgeFade(92.dp, 80.dp).onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown || (e.key != Key.DirectionDown && e.key != Key.DirectionUp) || sort == SortMode.PLATFORM) {
                        return@onPreviewKeyEvent false
                    }
                    val from = items.indexOfFirst { it.id == vm.focusedKey }
                    val columns = grid.layoutInfo.visibleItemsInfo.maxOfOrNull { it.column + 1 } ?: 0
                    if (from < 0 || columns == 0) return@onPreviewKeyEvent false
                    val to = if (e.key == Key.DirectionDown) {
                        if ((from / columns + 1) * columns <= items.lastIndex) minOf(from + columns, items.lastIndex) else return@onPreviewKeyEvent false
                    } else {
                        if (from >= columns) from - columns else return@onPreviewKeyEvent false
                    }
                    scope.launch {
                        val before = vm.focusedKey
                        if (!grid.glidesTo { grid.layoutInfo.visibleItemsInfo.any { it.key == items[to].id } }) grid.scrollToItem(to)
                        if (vm.focusedKey != before) return@launch
                        vm.focusedKey = items[to].id
                        vm.requestFocus()
                    }
                    true
                },
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 92.dp, bottom = 80.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                groups.forEach { group ->
                    if (sort == SortMode.PLATFORM) {
                        item(key = "head:${group.first().platform.id}", span = { GridItemSpan(maxLineSpan) }) {
                            val platform = group.first().platform
                            WordmarkText(platform, lerp(Color(platform.color), Color.White, 0.35f), 15.sp, onDark = usesWhiteLogo(platform.id))
                        }
                    }
                    items(group.size, key = { group[it].id }) { i ->
                        val item = group[i]
                        ScreenFocusable(
                            vm, item.id, item.id == target,
                            onClick = { vm.play(item) },
                            modifier = Modifier.aspectRatio(0.72f).revealRoom(vertical = 90.dp),
                            options = { gameMenu(vm, item.id) },
                            onFocus = {
                                vm.highlightId = item.id
                            },
                            grow = 1.08f,
                            accent = rememberArtAccent(item, vm.data.settings.accentMode),
                        ) { Cover(item, Modifier.fillMaxSize()) }
                    }
                }
            }
            }
        }
        }
        // Sort at the bottom left, the menu at the bottom right.
        Row(Modifier.align(Alignment.BottomCenter).then(backToGrid(Key.DirectionUp)).fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 32.dp), verticalAlignment = Alignment.CenterVertically) {
            Tool(vm, "tool:sort", target, "Sort: ${sort.label}") { cycleSort(vm) }
            Spacer(Modifier.weight(1f))
            Text(
                "${items.size} items", Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
                color = Palette.text, fontSize = 11.sp,
            )
            Spacer(Modifier.weight(1f))
            Tool(vm, "tool:menu", target, "Menu") { libraryMenu(vm) }
        }
    }
}

@Composable
private fun Tool(vm: MainViewModel, key: String, target: String, label: String, action: () -> Unit) {
    PillButton(vm, key, key == target, label, onClick = action)
}

/** The usual app-drawer glyph: a three by three grid of dots. */
@Composable
fun AppDrawerIcon(size: androidx.compose.ui.unit.Dp, color: Color) {
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val cell = this.size.width / 3f
        val radius = cell * 0.3f
        for (row in 0..2) for (col in 0..2) {
            drawCircle(color, radius, androidx.compose.ui.geometry.Offset(cell * (col + 0.5f), cell * (row + 0.5f)))
        }
    }
}
