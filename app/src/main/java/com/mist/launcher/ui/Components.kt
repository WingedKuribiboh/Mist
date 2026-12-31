@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mist.launcher.ui

import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.foundation.gestures.animateScrollBy
import kotlinx.coroutines.flow.first
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.graphics.drawable.toBitmap
import com.mist.launcher.Item
import com.mist.launcher.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 0..1..0 on a slow cycle while [active]; idle tiles run no animation at all. */
@Composable
private fun rememberGlowPulse(active: Boolean): State<Float> =
    if (active) {
        rememberInfiniteTransition(label = "pulse").animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1700, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse",
        )
    } else {
        remember { mutableStateOf(0.5f) }
    }

/** Tells the system module which color is glowing, so the joystick lights can wear it too. */
object Lights {
    /** The "Joystick lights match accent" setting. */
    var enabled by mutableStateOf(false)
    private var last = 0

    fun show(context: Context, color: Color) {
        val argb = color.toArgb()
        if (argb == last) return
        last = argb
        context.getSharedPreferences("mist_overlay", Context.MODE_PRIVATE).edit().putInt("ledColor", argb).apply()
        context.contentResolver.notifyChange(Uri.parse("content://com.mist.launcher.theme/led"), null)
    }

    fun forget() {
        last = 0
    }
}

/** Controller-friendly clickable surface: grows and gets a bright border while focused. */
@Composable
fun Focusable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    requester: FocusRequester? = null,
    onFocus: (Boolean) -> Unit = {},
    grow: Float = 1.06f,
    color: Color = Palette.card,
    focusedColor: Color = color,
    radius: Dp = Dimens.card,
    accent: Color? = null,
    /** Shows the focus ring and glow even without real focus, for the one tab or pill that is active. */
    glow: Boolean = false,
    content: @Composable BoxScope.(Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val showGlow = focused || glow
    // A game's own colour, when it has one, replaces the usual blue for the highlight and glow.
    val highlight by androidx.compose.animation.animateColorAsState(accent?.let { androidx.compose.ui.graphics.lerp(it, Color.White, 0.2f) } ?: Palette.accent, label = "highlight")
    val pulse = rememberGlowPulse(showGlow)
    val glowColor by androidx.compose.animation.animateColorAsState(accent ?: Palette.accentDeep, label = "glow")
    val scale by animateFloatAsState(if (focused) grow else 1f, label = "focus")
    // The sticks take the selected item's color: a cover's own, otherwise the interface's.
    val lit = accent ?: Palette.accentDeep
    val appContext = LocalContext.current.applicationContext
    LaunchedEffect(focused, lit, Lights.enabled) {
        if (!Lights.enabled) {
            Lights.forget()
        } else if (focused) {
            // Not for every cover flicked past.
            kotlinx.coroutines.delay(120)
            Lights.show(appContext, lit)
        }
    }
    val shape = RoundedCornerShape(radius)
    val hostView = androidx.compose.ui.platform.LocalView.current
    var bounds by remember { mutableStateOf(android.graphics.Rect()) }
    Box(
        modifier
            .onGloballyPositioned { c ->
                val r = c.boundsInWindow()
                bounds = android.graphics.Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
            }
            // Drawn above its neighbours, or the next tile paints over the glow.
            .zIndex(if (showGlow) 1f else 0f)
            .scale(scale)
            .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
            .onFocusChanged {
                if (it.isFocused != focused) {
                    if (it.isFocused) Sounds.play(Sounds.Cue.MOVE)
                    focused = it.isFocused
                    onFocus(it.isFocused)
                }
            }
            // A blue glow around whatever has focus, or whichever one is active even without it.
            .then(
                if (showGlow) Modifier.drawBehind {
                    val r = radius.toPx()
                    // A slow pulse: the glow swells and brightens a little, then eases back.
                    val beat = pulse.value
                    val step = 1.25.dp.toPx() * (0.9f + 0.2f * beat)
                    for (i in 8 downTo 1) {
                        val grow = i * step
                        drawRoundRect(
                            glowColor.copy(alpha = 0.06f * (0.8f + 0.45f * beat)),
                            Offset(-grow, -grow), Size(size.width + 2 * grow, size.height + 2 * grow),
                            CornerRadius(r + grow),
                        )
                    }
                } else Modifier,
            )
            .clip(shape)
            .background(if (focused) focusedColor else color)
            .border(2.dp, if (showGlow) highlight else Color.Transparent, shape)
            // clickable alone is not focusable until the first d-pad press; the controller needs focus from the start.
            .focusProperties { canFocus = true }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = { Sounds.play(Sounds.Cue.SELECT); com.mist.launcher.LaunchOrigin.mark(hostView, bounds, lit.toArgb()); onClick() }),
    ) { content(focused) }
}

/**
 * A Focusable on a main screen that remembers focus, so it comes back after a menu closes
 * or the app resumes. [isTarget] marks the one that should take focus on the next tick.
 */
@Composable
fun ScreenFocusable(
    vm: MainViewModel,
    key: String,
    isTarget: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    options: (() -> Unit)? = null,
    onFocus: () -> Unit = {},
    grow: Float = 1.06f,
    color: Color = Palette.card,
    focusedColor: Color = color,
    radius: Dp = Dimens.card,
    accent: Color? = null,
    glow: Boolean = false,
    content: @Composable BoxScope.(Boolean) -> Unit,
) {
    val requester = remember { FocusRequester() }
    LaunchedEffect(vm.focusTick, isTarget) {
        // A tile that scrolls back into view after focus has moved on still carries an out-of-date "target" flag;
        // only act on a request that has not been handled yet, or focus would snap back to it.
        if (isTarget && vm.overlays.isEmpty() && !vm.sidebarOpen && vm.achievementsItemId == null && (vm.focusHandledTick != vm.focusTick || vm.focusedKey == key)) {
            vm.focusHandledTick = vm.focusTick
            withFrameNanos { }
            val gainsBefore = vm.focusGains
            runCatching { requester.requestFocus() }
            // A request made while the menu is still fading out can be lost; ask again once it has gone.
            // Only if nothing at all took focus meanwhile, or this would pull focus back from where the user moved on to.
            kotlinx.coroutines.delay(450)
            if (vm.focusGains == gainsBefore && vm.overlays.isEmpty() && !vm.sidebarOpen && vm.achievementsItemId == null) runCatching { requester.requestFocus() }
        }
    }
    val currentOptions by rememberUpdatedState(options)
    Focusable(
        onClick = onClick,
        modifier = modifier,
        requester = requester,
        onFocus = { has ->
            if (has) {
                vm.focusGains++
                vm.focusedKey = key
                vm.focusedOptions = { currentOptions?.invoke() }
                onFocus()
            } else if (vm.focusedKey == key) {
                vm.focusedOptions = null
            }
        },
        grow = grow,
        color = color,
        focusedColor = focusedColor,
        radius = radius,
        accent = accent,
        glow = glow,
        content = content,
    )
}

internal object Images {
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun get(key: String): Bitmap? = cache.get(key)

    fun load(key: String, decode: () -> Bitmap?): Bitmap? =
        cache.get(key) ?: runCatching(decode).getOrNull()?.also { cache.put(key, it) }

    fun decode(context: Context, uri: Uri, target: Int = 480): Bitmap? {
        fun read(options: BitmapFactory.Options) =
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        read(bounds)
        var sample = 1
        while (bounds.outHeight / (sample * 2) >= target) sample *= 2
        return read(BitmapFactory.Options().apply { inSampleSize = sample })
    }
}

/** Decodes a local image off the main thread. */
@Composable
fun rememberImage(uri: String?, target: Int): Bitmap? {
    val context = LocalContext.current
    val key = "$uri@$target"
    val state = produceState(uri?.let { Images.get(key) }, key) {
        value = uri?.let { withContext(Dispatchers.IO) { Images.load(key) { Images.decode(context, Uri.parse(it), target) } } }
    }
    return state.value
}

private data class Art(val bitmap: Bitmap?, val isCover: Boolean)

@Composable
private fun art(item: Item): Art {
    val context = LocalContext.current
    val key = "${item.id}|${item.meta.cover}|${item.meta.icon}"
    val state = produceState(Art(null, false), key) {
        value = withContext(Dispatchers.IO) {
            val cover = item.meta.cover ?: item.rom?.cover
            val bitmap = Images.load(key) {
                if (cover != null) Images.decode(context, Uri.parse(cover))
                else item.meta.icon?.let { Images.decode(context, Uri.parse(it), 192) }
                    ?: item.pkg?.let { context.packageManager.getApplicationIcon(it).toBitmap(192, 192) }
            }
            Art(bitmap, cover != null)
        }
    }
    return state.value
}

/** The most vivid colour in a picture, brightened so it reads as a highlight. */
internal fun dominantColor(source: Bitmap): Color {
    val small = Bitmap.createScaledBitmap(source, 24, 24, true)
    val hsv = FloatArray(3)
    var r = 0.0; var g = 0.0; var b = 0.0; var total = 0.0
    for (y in 0 until small.height) for (x in 0 until small.width) {
        val px = small.getPixel(x, y)
        if (android.graphics.Color.alpha(px) < 128) continue
        android.graphics.Color.colorToHSV(px, hsv)
        val weight = (hsv[1] * hsv[2]).toDouble().let { it * it } + 0.001
        r += android.graphics.Color.red(px) * weight
        g += android.graphics.Color.green(px) * weight
        b += android.graphics.Color.blue(px) * weight
        total += weight
    }
    if (total == 0.0) return Palette.accentDeep
    android.graphics.Color.colorToHSV(android.graphics.Color.rgb((r / total).toInt(), (g / total).toInt(), (b / total).toInt()), hsv)
    // Black and white art has no hue to strengthen; forcing one would turn it red.
    if (hsv[1] > 0.08f) hsv[1] = hsv[1].coerceAtLeast(0.55f)
    hsv[2] = hsv[2].coerceAtLeast(0.9f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

/** A colour whose brightest channel is below this makes too dim a glow. */
private const val TOO_DARK = 0.45f

/**
 * The most common colour in a picture (grouped into coarse bins), lifted just enough to show as a highlight.
 * A picture that is mostly dark gets its most vivid colour instead.
 */
internal fun commonColor(source: Bitmap): Color {
    val small = Bitmap.createScaledBitmap(source, 24, 24, true)
    val counts = HashMap<Int, IntArray>()
    for (y in 0 until small.height) for (x in 0 until small.width) {
        val px = small.getPixel(x, y)
        if (android.graphics.Color.alpha(px) < 128) continue
        val bin = (android.graphics.Color.red(px) shr 5 shl 6) or (android.graphics.Color.green(px) shr 5 shl 3) or (android.graphics.Color.blue(px) shr 5)
        val c = counts.getOrPut(bin) { IntArray(4) }
        c[0]++; c[1] += android.graphics.Color.red(px); c[2] += android.graphics.Color.green(px); c[3] += android.graphics.Color.blue(px)
    }
    val top = counts.values.maxByOrNull { it[0] } ?: return Palette.accentDeep
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(android.graphics.Color.rgb(top[1] / top[0], top[2] / top[0], top[3] / top[0]), hsv)
    if (hsv[2] < TOO_DARK) return dominantColor(source)
    hsv[2] = hsv[2].coerceAtLeast(0.6f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

/** The highlight colour for a game, taken from its artwork once that has loaded. */
@Composable
fun rememberArtAccent(item: Item, mode: com.mist.launcher.data.AccentMode): Color? {
    if (mode == com.mist.launcher.data.AccentMode.FIXED) return null
    val bitmap = art(item).bitmap ?: return null
    return remember(bitmap, mode) { if (mode == com.mist.launcher.data.AccentMode.DOMINANT) commonColor(bitmap) else dominantColor(bitmap) }
}

/** The SteamGridDB icon, when the game has one. */
@Composable
fun GameIcon(item: Item?, size: Dp) {
    val bitmap = rememberImage(item?.meta?.icon, 96) ?: return
    Image(bitmap.asImageBitmap(), null, Modifier.padding(end = 10.dp).size(size))
}

/** Box art, app icon, or a platform-coloured placeholder with the title. */
@Composable
fun Cover(item: Item, modifier: Modifier = Modifier) {
    val art = art(item)
    val base = Color(item.platform.color)
    Box(modifier.background(Brush.verticalGradient(listOf(base.copy(alpha = 0.85f), Palette.panel)))) {
        val bitmap = art.bitmap
        if (bitmap != null && art.isCover) {
            Image(bitmap.asImageBitmap(), item.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Column(
                Modifier.fillMaxSize().padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (bitmap != null) {
                    Image(bitmap.asImageBitmap(), null, Modifier.fillMaxWidth(0.65f).aspectRatio(1f))
                } else {
                    WordmarkText(item.platform, Color.White.copy(alpha = 0.6f), 18.sp, short = true)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    item.title, color = Color.White, fontSize = 12.sp, textAlign = TextAlign.Center,
                    maxLines = 3, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp,
                )
            }
        }
        if (item.meta.favorite) {
            Text("★", Modifier.align(Alignment.TopEnd).padding(4.dp), color = Color(0xFFFFD54F), fontSize = 14.sp)
        }
    }
}

/** Fades content out towards the top and bottom edges, so it slides away under the bars. */
fun Modifier.edgeFade(top: Dp, bottom: Dp): Modifier = this
    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val upper = top.toPx()
        val lower = bottom.toPx()
        drawRect(
            Brush.verticalGradient(listOf(Color.Transparent, Color.Black), 0f, upper),
            size = Size(size.width, upper), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
        )
        drawRect(
            Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - lower, size.height),
            topLeft = Offset(0f, size.height - lower), size = Size(size.width, lower),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
        )
    }

/**
 * Keeps an Up or Down d-pad move from leaving this list for whatever else sits beside it: Compose's
 * default focus search is purely spatial, so pressing Up from a list's own first row (nothing left
 * above it there) can otherwise jump sideways into a neighbouring column just because something in it
 * happens to sit higher on screen — landing focus somewhere the user never meant to go. Left and
 * right still cross normally, so moving between adjacent columns on purpose still works.
 */
fun Modifier.verticalFocusBoundary(): Modifier = this.focusProperties {
    exit = { direction ->
        if (direction == androidx.compose.ui.focus.FocusDirection.Up || direction == androidx.compose.ui.focus.FocusDirection.Down) {
            FocusRequester.Cancel
        } else {
            FocusRequester.Default
        }
    }
}

/**
 * For d-pad moves to something not drawn yet: if the list is still gliding, waits for the glide to bring it in
 * rather than jumping there. False if it is still not drawn, when the caller has to scroll to it.
 */
suspend fun androidx.compose.foundation.gestures.ScrollableState.glidesTo(drawn: () -> Boolean): Boolean {
    // A press right behind another can arrive before that one's glide has started.
    repeat(2) { if (!drawn() && !isScrollInProgress) androidx.compose.runtime.withFrameNanos {} }
    if (!drawn() && isScrollInProgress) {
        kotlinx.coroutines.withTimeoutOrNull(350) {
            androidx.compose.runtime.snapshotFlow { drawn() || !isScrollInProgress }.first { it }
        }
    }
    return drawn()
}

/** Same idea for a vertical list: keeps room below the focused row so its glow is not cut off. */
suspend fun androidx.compose.foundation.lazy.LazyListState.revealBelow(index: Int, room: Float) {
    kotlinx.coroutines.delay(60)
    val info = layoutInfo
    val shown = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return
    val over = shown.offset + shown.size + room - info.viewportSize.height
    if (over > 1f) this.animateScrollBy(over)
}

suspend fun androidx.compose.foundation.lazy.grid.LazyGridState.revealBelow(key: Any, room: Float) {
    kotlinx.coroutines.delay(60)
    val info = layoutInfo
    val shown = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return
    val over = shown.offset.y + shown.size.height + room - info.viewportSize.height
    if (over > 1f) this.animateScrollBy(over)
}

/**
 * Scrolls a row a little further after focus lands on [index], so the focused tile's glow and growth
 * are not cut off by the edge of the screen. Only the end of the row matters; the start has its padding.
 */
suspend fun androidx.compose.foundation.lazy.LazyListState.revealWithRoom(index: Int, room: Float) {
    kotlinx.coroutines.delay(60)
    val info = layoutInfo
    val shown = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return
    val over = shown.offset + shown.size + room - info.viewportSize.width
    if (over > 1f) {
        this.animateScrollBy(over)
        return
    }
    // Moving back left: keep the tile clear of the left edge too, and snap to the very start for the first one.
    if (index == 0) {
        animateScrollToItem(0)
        return
    }
    val under = shown.offset - room * 0.5f
    if (under < -1f) this.animateScrollBy(under)
}

/**
 * Asks the scrolling list to keep [horizontal] and [vertical] of space around this item when it takes focus, so its
 * glow and growth are not cut off. It rides on the one scroll Compose already makes for focus, so movement is a
 * single smooth glide rather than a scroll followed by a second correcting one.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun Modifier.revealRoom(horizontal: androidx.compose.ui.unit.Dp = 0.dp, vertical: androidx.compose.ui.unit.Dp = 0.dp): Modifier {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val h = with(density) { horizontal.toPx() }
    val v = with(density) { vertical.toPx() }
    val responder = remember(h, v) {
        object : androidx.compose.foundation.relocation.BringIntoViewResponder {
            override fun calculateRectForParent(localRect: androidx.compose.ui.geometry.Rect) =
                androidx.compose.ui.geometry.Rect(localRect.left - h, localRect.top - v, localRect.right + h, localRect.bottom + v)

            override suspend fun bringChildIntoView(localRect: () -> androidx.compose.ui.geometry.Rect?) {}
        }
    }
    return this.bringIntoViewResponder(responder)
}

/**
 * How lists scroll to keep the focused item on screen: a spring damped so that it never overshoots. It has to be a
 * spring: Compose moves this one frame by frame, carrying the speed over, so it eases in, glides on through quick
 * presses and comes to rest. A timed curve there starts at full speed and then crawls.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
val MistScrollSpec = object : androidx.compose.foundation.gestures.BringIntoViewSpec {
    override val scrollAnimationSpec: androidx.compose.animation.core.AnimationSpec<Float> =
        androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 220f, visibilityThreshold = 0.5f)

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val trailing = offset + size
        return when {
            offset >= 0f && trailing <= containerSize -> 0f
            offset < 0f && trailing > containerSize -> 0f
            kotlin.math.abs(offset) < kotlin.math.abs(trailing - containerSize) -> offset
            else -> trailing - containerSize
        }
    }
}
