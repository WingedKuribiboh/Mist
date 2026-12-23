package com.mist.launcher.ui

import android.text.format.DateUtils
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.ui.geometry.Offset
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlinx.coroutines.launch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mist.launcher.Item
import com.mist.launcher.MainViewModel
import com.mist.launcher.Section
import com.mist.launcher.data.HomeFilter

@Composable
fun HomeScreen(vm: MainViewModel) {
    val recents = vm.recents()
    // Focus is not state: read the tick so the screen works out again where focus belongs after a menu closes.
    @Suppress("UNUSED_VARIABLE") val focusRequests = vm.focusTick
    val favorites = if (vm.data.settings.homeShowFavorites) vm.favorites() else emptyList()
    val added = if (vm.data.settings.homeShowAdded) vm.recentlyAdded(recents.map { it.id }.toSet()) else emptyList()
    val shown = (recents + added + favorites).firstOrNull { it.id == vm.highlightId }
        ?: recents.firstOrNull() ?: added.firstOrNull() ?: favorites.firstOrNull()
    SideEffect { vm.highlightId = shown?.id }

    // One shelf per page: Recent first, then Recently added and Favorites once you page down.
    val pages = buildList {
        add(HomePage("Recent", "r", recents))
        if (added.isNotEmpty()) add(HomePage("Recently added", "a", added))
        if (favorites.isNotEmpty()) add(HomePage("Favorites", "f", favorites))
    }
    val resetTick = vm.homeResetTick
    var page by remember(resetTick) { mutableIntStateOf(0) }
    page = page.coerceIn(0, pages.lastIndex)
    // Focus restored onto a shelf (after a menu, say) brings that page into view.
    LaunchedEffect(vm.focusedKey) {
        val at = pages.indexOfFirst { p -> vm.focusedKey?.startsWith(p.prefix + ":") == true }
        if (at >= 0) page = at
    }
    fun firstKey(i: Int) = pages[i].items.firstOrNull()?.let { "${pages[i].prefix}:${it.id}" } ?: "go-library"
    fun goToPage(i: Int) {
        page = i
        vm.focusedKey = firstKey(i)
        vm.requestFocus()
    }

    val keys = pages[page].items.map { "${pages[page].prefix}:${it.id}" } +
        (if (recents.isEmpty() && page == 0) listOf("go-library") else emptyList()) + "filter"
    val target = vm.focusedKey?.takeIf { it in keys } ?: keys.first()

    val shelfState = rememberLazyListState()
    val shelfScope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        // The game's logo artwork sits top-left; the title is only a fallback when there is none.
        // A new logo swoops in, then floats gently with a glint sweeping across it now and then.
        Box(Modifier.fillMaxWidth().height(152.dp).padding(horizontal = Dimens.margin, vertical = 6.dp), contentAlignment = Alignment.CenterStart) {
            AnimatedContent(
                targetState = shown,
                transitionSpec = {
                    (fadeIn(tween(380)) + scaleIn(tween(380), initialScale = 0.9f) + slideInHorizontally(tween(380)) { -it / 6 }) togetherWith
                        (fadeOut(tween(160)))
                },
                contentAlignment = Alignment.CenterStart,
                label = "home-logo",
            ) { game ->
                val logo = rememberImage(game?.meta?.logo, 900)
                if (logo != null) {
                    AnimatedLogo(logo.asImageBitmap(), game?.title)
                } else {
                    Text(
                        game?.title ?: "Nothing played yet", color = Palette.text, fontSize = 24.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            AnimatedContent(
                targetState = page,
                modifier = Modifier.fillMaxSize().onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when {
                        e.key == Key.DirectionDown && page < pages.lastIndex -> { goToPage(page + 1); true }
                        e.key == Key.DirectionUp && page > 0 -> { goToPage(page - 1); true }
                        else -> false
                    }
                },
                contentAlignment = Alignment.BottomStart,
                transitionSpec = {
                    // The next shelf slides up into the place the last one held.
                    val down = targetState > initialState
                    (slideInVertically { if (down) it / 2 else -it / 2 } + fadeIn()) togetherWith
                        (slideOutVertically { if (down) -it / 2 else it / 2 } + fadeOut())
                },
                label = "home-page",
            ) { current ->
                val pg = pages.getOrNull(current) ?: pages.first()
                Column(Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
                    if (pg.items.isEmpty()) {
                        Box(Modifier.padding(Dimens.margin)) {
                            CtaButton(vm, "go-library", target == "go-library", "Open Library") { vm.go(Section.LIBRARY) }
                        }
                    } else {
                        Shelf(vm, resetTick, pg.prefix, pg.items, target, 122.dp, 168.dp, wideFirst = pg.prefix == "r", state = shelfState) { vm.highlightId = it.id }
                    }
                }
            }

            // The filter floats over the bottom of the viewport so a focused tile's glow is never cut off above it.
            Row(Modifier.align(Alignment.BottomStart).padding(start = Dimens.margin, end = Dimens.margin, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(
                    vm, "filter", target == "filter", "Showing: ${vm.data.settings.homeFilter.label}",
                    modifier = Modifier.onPreviewKeyEvent { e ->
                        // Up from the filter returns to the shelf, to the game that was highlighted; scrolling
                        // it back into view first, since it may have drifted off-screen while down here.
                        if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp) {
                            val pg = pages[page]
                            val to = pg.items.indexOfFirst { it.id == vm.highlightId }.coerceAtLeast(0)
                            val key = pg.items.getOrNull(to)?.let { "${pg.prefix}:${it.id}" } ?: firstKey(page)
                            shelfScope.launch {
                                if (pg.items.isNotEmpty() && shelfState.layoutInfo.visibleItemsInfo.none { it.key == pg.items[to].id }) {
                                    shelfState.scrollToItem(to)
                                }
                                vm.focusedKey = key
                                vm.requestFocus()
                            }
                            true
                        } else {
                            false
                        }
                    },
                ) { homeFilterMenu(vm) }
                if (!vm.hasUsageAccess) {
                    PillButton(vm, "usage", false, "Allow usage access to list recent apps") { requestUsageAccess(vm) }
                }
            }
        }
    }
}

private val REFLECTION_HEIGHT = 40.dp

private class HomePage(val label: String, val prefix: String, val items: List<Item>)

@Composable
private fun Shelf(
    vm: MainViewModel, resetTick: Int, prefix: String, items: List<Item>, target: String,
    width: Dp, height: Dp, wideFirst: Boolean, state: androidx.compose.foundation.lazy.LazyListState, onHighlight: (Item) -> Unit,
) {
    fun isWide(item: Item) = wideFirst && item === items.first() && item.meta.wide != null
    // Back to the far left whenever Home is reset, or this shelf (shared across pages) shows a different one.
    LaunchedEffect(resetTick, prefix) { state.scrollToItem(0) }
    val scope = rememberCoroutineScope()
    val room = with(androidx.compose.ui.platform.LocalDensity.current) { 38.dp.toPx() }
    LazyRow(
        state = state,
        contentPadding = PaddingValues(start = Dimens.margin, end = 52.dp, top = 20.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(items, key = { it.id }) { item ->
            val key = "$prefix:${item.id}"
            val tileWidth = if (isWide(item)) height * 2.14f else width
            val grow = if (isWide(item)) 1.03f else 1.09f
            val accent = rememberArtAccent(item, vm.data.settings.accentMode)
            var focused by remember { mutableStateOf(false) }
            // The reflection follows its tile: the same growth, rounded corners and highlight, upside down.
            val lift by androidx.compose.animation.core.animateFloatAsState(if (focused) 1f else 0f, label = "reflection")
            Column {
            ScreenFocusable(
                vm, key, key == target,
                onClick = { vm.play(item) },
                modifier = Modifier.size(tileWidth, height).revealRoom(horizontal = 38.dp)
                    .onFocusChanged { focused = it.hasFocus },
                options = { gameMenu(vm, item.id) },
                onFocus = { onHighlight(item) },
                grow = grow,
                accent = accent,
            ) { if (isWide(item)) WideCover(item, Modifier.fillMaxSize()) else Cover(item, Modifier.fillMaxSize()) }
            // The art mirrored under the tile, fading out like a polished shelf.
            Box(
                Modifier.padding(top = 5.dp).size(tileWidth, REFLECTION_HEIGHT)
                    .graphicsLayer {
                        val scale = 1f + (grow - 1f) * lift
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)
                        // A grown tile reaches lower; its reflection moves down with its edge.
                        translationY = height.toPx() * (grow - 1f) / 2f * lift
                        compositingStrategy = CompositingStrategy.Offscreen
                        alpha = 0.4f + 0.15f * lift
                    }
                    .drawWithContent {
                        drawContent()
                        // The highlight and its glow, mirrored too.
                        if (lift > 0f) {
                            val edge = (accent?.let { androidx.compose.ui.graphics.lerp(it, Color.White, 0.2f) } ?: Palette.accent)
                            val radius = Dimens.card.toPx()
                            for (i in 4 downTo 0) {
                                val line = (2 + i * 3).dp.toPx()
                                drawRoundRect(
                                    edge.copy(alpha = (if (i == 0) 1f else 0.12f) * lift),
                                    size = androidx.compose.ui.geometry.Size(size.width, size.height * 2),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius),
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(line),
                                )
                            }
                        }
                        drawRect(
                            Brush.verticalGradient(0f to Color.White, 1f to Color.Transparent),
                            blendMode = BlendMode.DstIn,
                        )
                    }
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(topStart = Dimens.card, topEnd = Dimens.card)),
            ) {
                // Aligned at the top, so that what shows is the mirror of the tile's bottom edge.
                val flipped = Modifier.wrapContentHeight(Alignment.Top, unbounded = true).requiredSize(tileWidth, height).graphicsLayer { scaleY = -1f }
                if (isWide(item)) WideCover(item, flipped) else Cover(item, flipped)
            }
            }
        }
    }
}

/** The most recent game as a wide capsule: its horizontal SteamGridDB grid, with the title along the bottom. */
@Composable
private fun WideCover(item: Item, modifier: Modifier) {
    val wide = rememberImage(item.meta.wide, 900)
    if (wide == null) {
        Cover(item, modifier)
        return
    }
    Image(wide.asImageBitmap(), item.title, modifier, contentScale = ContentScale.Crop)
}

/** Smooth random drift: a curve through random points that never stops or turns sharply (Catmull-Rom). */
private class Wander(seed: Int, private val pointsPerSecond: Float) {
    private val points = kotlin.random.Random(seed).let { r -> FloatArray(256) { r.nextFloat() * 2f - 1f } }

    fun at(seconds: Float): Float {
        val position = seconds * pointsPerSecond
        val i = kotlin.math.floor(position).toInt()
        val u = position - i
        fun p(k: Int) = points[Math.floorMod(i + k, points.size)]
        val p0 = p(-1); val p1 = p(0); val p2 = p(1); val p3 = p(2)
        return 0.5f * (2f * p1 + (-p0 + p2) * u + (2f * p0 - 5f * p1 + 4f * p2 - p3) * u * u + (-p0 + 3f * p1 - 3f * p2 + p3) * u * u * u)
    }
}

/** The logo drifting and breathing along smooth random curves, so it never repeats and never stops and starts. */
@Composable
private fun AnimatedLogo(image: androidx.compose.ui.graphics.ImageBitmap, description: String?) {
    val rise = remember { Wander(kotlin.random.Random.nextInt(), 0.3f) }
    val sway = remember { Wander(kotlin.random.Random.nextInt(), 0.22f) }
    val breath = remember { Wander(kotlin.random.Random.nextInt(), 0.26f) }
    var seconds by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) withFrameNanos { seconds = (it - start) / 1_000_000_000f }
    }
    Image(
        image, description,
        Modifier.fillMaxHeight().graphicsLayer {
            translationY = rise.at(seconds).coerceIn(-1.2f, 1.2f) * 3.5.dp.toPx()
            translationX = sway.at(seconds).coerceIn(-1.2f, 1.2f) * 2.dp.toPx()
            // Grows from the left edge so it stays anchored to the margin.
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
            val scale = 1f + 0.018f * breath.at(seconds).coerceIn(-1.2f, 1.2f)
            scaleX = scale
            scaleY = scale
        },
        contentScale = ContentScale.Fit, alignment = Alignment.CenterStart,
    )
}
