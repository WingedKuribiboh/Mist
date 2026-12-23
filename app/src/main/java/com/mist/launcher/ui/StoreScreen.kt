package com.mist.launcher.ui

import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.Icons
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mist.launcher.MainViewModel
import com.mist.launcher.data.Romm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun rommConnectMenu(vm: MainViewModel) = vm.menu("RomM server") {
    val s = vm.data.settings
    buildList {
        add(Entry("Server address", s.rommUrl.ifEmpty { "Not set" }) {
            vm.prompt("RomM address, for example http://192.168.1.20:8080") { v -> vm.settings { copy(rommUrl = v.trim()) } }
        })
        add(Entry("Username", s.rommUser.ifEmpty { "Not set" }) {
            vm.prompt("RomM username") { v -> vm.settings { copy(rommUser = v.trim()) } }
        })
        add(Entry("Password", if (s.rommPass.isEmpty()) "Not set" else "Saved") {
            vm.prompt("RomM password") { v -> vm.settings { copy(rommPass = v) } }
        })
        if (s.rommUrl.isNotEmpty()) add(Entry("Disconnect") {
            vm.settings { copy(rommUrl = "", rommUser = "", rommPass = "") }
            vm.pop()
        })
        add(Entry("Back") { vm.pop() })
    }
}

private const val PLATFORM_COLUMNS = 3

/** Steam sits among the server's platforms in the Store, though it comes from Steam's own storefront. */
private val STEAM_PLATFORM = Romm.Platform(-1000, "Steam", "steam", 0, null)
/** Not on the RomM server: Obtainium lists of Android apps. */
private val ANDROID_PLATFORM = Romm.Platform(-1001, "Android", "android", 0, null)

/** Covers per row on a console's page: four closed ones plus one open capsule fit the screen. */
private const val GAMES_PER_ROW = 5

internal fun countLabel(n: Int) = if (n == 1) "1 game" else "$n games"

internal fun size(bytes: Long) = when {
    bytes <= 0 -> ""
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / 1073741824.0)
    else -> "${bytes / 1048576 + 1} MB"
}

// ---- artwork ----

private object StoreImages {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val inFlight = HashMap<String, kotlinx.coroutines.Deferred<Bitmap?>>()
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bitmap: Bitmap) { cache.put(key, bitmap) }

    /** Loads a picture once, however many tiles ask for it at the same time. */
    suspend fun load(client: Romm, path: String, maxDim: Int): Bitmap? {
        cache.get(path)?.let { return it }
        val job = synchronized(inFlight) {
            inFlight.getOrPut(path) {
                scope.async {
                    try {
                        client.coverBytes(path)?.let { decode(it, maxDim) }?.also { cache.put(path, it) }
                    } finally {
                        synchronized(inFlight) { inFlight.remove(path) }
                    }
                }
            }
        }
        return job.await()
    }

    fun decode(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxDim || bounds.outHeight / (sample * 2) >= maxDim) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}

@Composable
private fun StoreImage(client: Romm, path: String?, modifier: Modifier, maxDim: Int = 500, fit: Boolean = false, fallback: String? = null) {
    val bitmap by produceState<Bitmap?>((path ?: fallback)?.let { StoreImages.get(it) }, path, fallback) {
        // Tries the preferred picture first and falls back when the server does not have it.
        value = listOfNotNull(path, fallback).firstNotNullOfOrNull { p -> StoreImages.load(client, p, maxDim) }
    }
    bitmap?.let { Image(it.asImageBitmap(), null, modifier, contentScale = if (fit) ContentScale.Fit else ContentScale.Crop) }
}

/** The highlight colour for a Store game, taken from its cover the same way the library does. */
@Composable
private fun rememberStoreAccent(client: Romm, path: String?, mode: com.mist.launcher.data.AccentMode): Color? {
    if (path == null || mode == com.mist.launcher.data.AccentMode.FIXED) return null
    val accent by produceState<Color?>(null, path, mode) {
        val bitmap = StoreImages.load(client, path, 500)
        value = bitmap?.let { if (mode == com.mist.launcher.data.AccentMode.DOMINANT) commonColor(it) else dominantColor(it) }
    }
    return accent
}

@Composable
private fun StoreBanner() {
    SectionHeader(com.mist.launcher.Section.STORE, Modifier.fillMaxWidth().padding(start = Dimens.margin, top = 4.dp, bottom = 12.dp))
}

/** One place in "Recently added": a game the server got, or an app with a new release. */
private class Recent(
    val key: String, val time: Long,
    val game: Romm.Game? = null, val app: com.mist.launcher.data.Obtainium.Entry? = null,
)

// ---- what the page is showing ----

private sealed interface Source {
    data object Main : Source
    class OnPlatform(val platform: Romm.Platform) : Source
    class OnCollection(val collection: Romm.Collection) : Source
    class Results(val term: String) : Source
    /** Steam's storefront, to find games to add to the Library. */
    data object Steam : Source
    /** Android apps, installed through Obtainium. */
    data object Android : Source
}

/** Browse a RomM server the way a storefront does: newest games, platforms, collections. */
@Composable
fun StoreScreen(vm: MainViewModel) {
    if (vm.steamWeb) {
        SteamWeb(vm)
        return
    }
    if (!vm.rommConfigured) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            SectionHeader(com.mist.launcher.Section.STORE, Modifier.padding(bottom = 12.dp))
            Text(
                "Connect to your RomM server to browse and download games.",
                Modifier.padding(top = 6.dp, bottom = 20.dp), color = Palette.dim, fontSize = 13.sp, textAlign = TextAlign.Center,
            )
            CtaButton(vm, "s:connect", true, "Connect to RomM") { rommConnectMenu(vm) }
        }
        return
    }

    // Focus moves are not state, so the page re-reads where focus should land whenever one is requested.
    @Suppress("UNUSED_VARIABLE") val focusRequests = vm.focusTick
    // Kept above the early returns so a platform page, and coming back from it, do not reset the main page.
    var lastShelf by remember { mutableStateOf<String?>(null) }
    var focusedRecent by remember { mutableStateOf<String?>(null) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val rowState = androidx.compose.foundation.lazy.rememberLazyListState()
    val collectionState = androidx.compose.foundation.lazy.rememberLazyListState()
    val shelfColumns = remember { mutableMapOf<String, Int>() }
    val scope = rememberCoroutineScope()
    val room = with(androidx.compose.ui.platform.LocalDensity.current) { 38.dp.toPx() }
    val client = remember(vm.data.settings.rommUrl, vm.data.settings.rommUser, vm.data.settings.rommPass) { vm.romm() }
    var source by remember { mutableStateOf<Source>(Source.Main) }
    var reload by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var platforms by remember { mutableStateOf<List<Romm.Platform>>(emptyList()) }
    var collections by remember { mutableStateOf<List<Romm.Collection>>(emptyList()) }
    var newest by remember { mutableStateOf<List<Romm.Game>>(emptyList()) }
    var games by remember { mutableStateOf<List<Romm.Game>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(0) }
    // Android apps with a new release sit among the new games. What was saved shows at once.
    val context = androidx.compose.ui.platform.LocalContext.current
    val apps = remember {
        (com.mist.launcher.data.Obtainium.pack(context) + com.mist.launcher.data.AndroidApps.added(context))
            .distinctBy { it.id }.also { com.mist.launcher.data.AndroidApps.restore(context, it) }
    }
    LaunchedEffect(Unit) { com.mist.launcher.data.AndroidApps.refresh(context, apps) }
    var showApp by remember { mutableStateOf<String?>(null) }

    // B leaves a platform, collection or search before it leaves the Store.
    SideEffect { vm.storeBack = { if (source != Source.Main) { source = Source.Main; search = ""; vm.focusedKey = lastShelf; vm.requestFocus(); true } else false } }
    DisposableEffect(Unit) { onDispose { vm.storeBack = null } }

    LaunchedEffect(client, reload) {
        error = null
        suspend fun front(from: Romm) = withContext(Dispatchers.IO) {
            kotlinx.coroutines.coroutineScope {
                val p = async { from.platforms() }
                val c = async { from.collections() }
                val n = async { from.games(null, null, "", 0, 20, newestFirst = true) }
                Triple(p.await(), c.await(), n.await())
            }
        }
        fun show(it: Triple<List<Romm.Platform>, List<Romm.Collection>, List<Romm.Game>>) {
            platforms = listOf(STEAM_PLATFORM, ANDROID_PLATFORM) + it.first
            collections = it.second
            newest = it.third
        }
        // What was there last time appears at once; the server's answer then replaces it.
        val before = runCatching { front(client.saved) }.getOrNull()
        if (before != null) show(before)
        loading = before == null
        runCatching { front(client) }.onSuccess { show(it) }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            if (before == null) error = it.message ?: "Couldn't reach the server."
            else vm.toast("Showing the saved Store: ${it.message ?: "the server did not answer"}")
        }
        loading = false
    }
    val steamLibrary = vm.data.steamLibrary
    val steamReady = steamLibrary.isNotEmpty()
    LaunchedEffect(client, source, search, reload, steamLibrary) {
        val src = source
        if (src == Source.Main || src == Source.Android) return@LaunchedEffect
        if (src == Source.Steam && !steamReady) return@LaunchedEffect
        loading = true
        error = null
        games = emptyList()
        suspend fun listed(from: Romm) =
            withContext(Dispatchers.IO) {
                when (src) {
                    is Source.OnPlatform -> from.games(src.platform.id, null, search, 0, 120)
                    is Source.OnCollection -> from.games(null, src.collection.id, search, 0, 120)
                    is Source.Results -> from.games(null, null, src.term, 0, 120)
                    Source.Steam -> steamLibrary.sortedBy { it.name.lowercase() }
                        .filter { search.isBlank() || it.name.contains(search, ignoreCase = true) }.map { e ->
                        Romm.Game(
                            e.appId, e.name, "steam-${e.appId}", 0, "steam", "Steam",
                            com.mist.launcher.data.SteamStore.cover(e.appId), com.mist.launcher.data.SteamStore.wide(e.appId), "",
                        )
                    }
                    Source.Main, Source.Android -> emptyList()
                }
            }
        fun show(list: List<Romm.Game>) {
            games = list.sortedWith(compareBy(titleOrder) { it.name })
        }
        // Steam's list is on the phone already; the server's are shown as saved while it answers.
        val before = if (src == Source.Steam) null else runCatching { listed(client.saved) }.getOrNull()
        if (before != null) {
            show(before)
            loading = false
        }
        runCatching { listed(client) }.onSuccess { show(it) }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            if (before == null) error = it.message ?: "Couldn't load games."
        }
        loading = false
    }

    val owned = vm.data.roms.map { it.name.lowercase() }.toSet() + vm.data.steamGames.filter { it.source == "STEAM" && it.exe.isEmpty() }.map { "steam-${it.appId}" }
    fun download(g: Romm.Game) {
        if (g.platformSlug == "steam") {
            if (g.fileName in owned) vm.confirm("${g.name} is already in your Library. Open it in GameNative?", "Open") { vm.openInGameNative(com.mist.launcher.data.SteamGame(g.id, g.name, 0))?.let(vm::toast) }
            else vm.confirm("Add ${g.name} to your Library and open GameNative to install it?", "Add and open") {
                vm.addSteamGame(g.id, g.name, g.hero)
                // GameNative can't be told to download from outside, so it opens for you to press Install.
                vm.openPackage(com.mist.launcher.GAMENATIVE)?.let(vm::toast)
            }
            return
        }
        if (g.fileName.lowercase() in owned) {
            vm.toast("${g.name} is already in your library.")
            return
        }
        vm.confirm("Download ${g.name}${size(g.sizeBytes).let { if (it.isEmpty()) "" else " ($it)" }}?", "Download") { vm.downloadRomm(g) }
    }

    if (source == Source.Android) {
        AndroidStore(vm, showApp) { showApp = null; source = Source.Main; vm.focusedKey = lastShelf; vm.requestFocus() }
        return
    }

    if (source == Source.Steam && !steamReady) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("Show your own Steam library here.", color = Palette.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(
                "Sign in on Steam's own page and your games sync. Your password is typed into Steam, never into Mist.",
                Modifier.padding(top = 6.dp, bottom = 18.dp), color = Palette.dim, fontSize = 13.sp, textAlign = TextAlign.Center,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CtaButton(vm, "s:steamprofile", true, "Sign in to Steam") { vm.openSteamLogin() }
                CtaButton(vm, "s:steamback", false, "Back") { source = Source.Main }
            }
        }
        return
    }

    val message = error ?: if (loading && (source != Source.Main || newest.isEmpty())) "Loading…" else null
    if (message != null) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(message, color = if (error != null) Palette.accent else Palette.dim, fontSize = 14.sp, textAlign = TextAlign.Center)
            if (error != null) {
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CtaButton(vm, "s:retry", true, "Try again") { reload++ }
                    CtaButton(vm, "s:server", false, "Server") { rommConnectMenu(vm) }
                }
            }
        }
        return
    }

    if (source != Source.Main) {
        val title = when (val src = source) {
            is Source.OnPlatform -> src.platform.name
            is Source.OnCollection -> src.collection.name
            is Source.Results -> "Results for “${src.term}”"
            Source.Steam -> "Steam"
            Source.Main, Source.Android -> ""
        }
        val keys = games.map { "s:g:${it.id}" }
        val target = vm.focusedKey?.takeIf { it in keys || it == "s:search" || it == "s:back" || it == "s:stop" || it == "s:addall" || it == "s:sync" } ?: keys.firstOrNull()
        // A console's page wears that console's colour and logo.
        val platform = (source as? Source.OnPlatform)?.platform ?: if (source == Source.Steam) STEAM_PLATFORM else null
        val platformColor = platform?.let { p -> brandFor(p)?.let { Color(it.color) } ?: brandColor(p) ?: hashColor(p.slug) }
        val platformLogo = rememberLogoByName(platform?.let { usesWhiteLogo(it.name, it.slug) } ?: false, platform?.name.orEmpty(), platform?.slug.orEmpty())
        val tileAccent = if (vm.data.settings.accentMode == com.mist.launcher.data.AccentMode.FIXED) null else platformColor?.let { androidx.compose.ui.graphics.lerp(it, Color.White, 0.25f) }
        var focusedGame by remember(source) { mutableStateOf<String?>(null) }
        val pageState = androidx.compose.foundation.lazy.rememberLazyListState()
        val pageScope = rememberCoroutineScope()
        val pageRoom = with(androidx.compose.ui.platform.LocalDensity.current) { 38.dp.toPx() }
        // A page that has just loaded selects its first game.
        LaunchedEffect(games.firstOrNull()?.id) {
            kotlinx.coroutines.delay(200)
            val first = keys.firstOrNull() ?: return@LaunchedEffect
            if (vm.focusedKey !in keys && vm.overlays.isEmpty()) {
                vm.focusedKey = first
                vm.requestFocus()
            }
        }
        // Painted by AppRoot, so that the colour reaches the top edge behind the status bar.
        DisposableEffect(platformColor) {
            vm.pageTint = platformColor
            onDispose { vm.pageTint = null }
        }
        // Moves focus to a game by position, scrolling its row into view first if it is not on screen.
        fun focusGame(index: Int) {
            val row = index / GAMES_PER_ROW
            pageScope.launch {
                val from = vm.focusedKey
                if (!pageState.glidesTo { pageState.layoutInfo.visibleItemsInfo.any { it.index == row + 1 } }) pageState.scrollToItem(row + 1)
                // Another press got there first.
                if (vm.focusedKey != from) return@launch
                vm.focusedKey = "s:g:${games[index].id}"
                vm.requestFocus()
            }
        }
        // L2 and R2 skip by letter.
        val gamesNow by rememberUpdatedState(games)
        DisposableEffect(Unit) {
            vm.letterJump = jump@{ step ->
                val list = gamesNow
                val from = list.indexOfFirst { "s:g:${it.id}" == vm.focusedKey }.coerceAtLeast(0)
                letterTarget(list.map { it.name }, from, step)?.let { focusGame(it) }
            }
            onDispose { vm.letterJump = null }
        }
        // Up and Down keep the column, Left and Right carry on into the next or previous row.
        val rowKeys = Modifier.onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown || games.isEmpty()) return@onPreviewKeyEvent false
            val i = games.indexOfFirst { "s:g:${it.id}" == vm.focusedKey }
            if (i < 0) return@onPreviewKeyEvent false
            val last = games.lastIndex
            val next = when (e.key) {
                Key.DirectionDown -> if ((i / GAMES_PER_ROW + 1) * GAMES_PER_ROW <= last) minOf(i + GAMES_PER_ROW, last) else -1
                Key.DirectionUp -> if (i >= GAMES_PER_ROW) i - GAMES_PER_ROW else return@onPreviewKeyEvent false
                Key.DirectionRight -> if (i < last) i + 1 else -1
                Key.DirectionLeft -> if (i > 0) i - 1 else -1
                else -> return@onPreviewKeyEvent false
            }
            if (next >= 0) focusGame(next)
            true
        }
        // Down from the buttons above goes back to the game that was selected.
        val fromHeader = Modifier.onPreviewKeyEvent { e ->
            if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown && games.isNotEmpty()) {
                focusGame(games.indexOfFirst { "s:g:${it.id}" == focusedGame }.coerceAtLeast(0))
                true
            } else {
                false
            }
        }
        // The header scrolls away with the games.
        androidx.compose.foundation.lazy.LazyColumn(
            state = pageState,
            modifier = Modifier.fillMaxSize().edgeFade(40.dp, 56.dp).then(rowKeys),
            contentPadding = PaddingValues(top = 40.dp, bottom = 80.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item("header") {
                    Row(Modifier.fillMaxWidth().padding(start = Dimens.margin, end = Dimens.margin, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            if (platformLogo != null) {
                                androidx.compose.foundation.Image(
                                    platformLogo.asImageBitmap(), title, Modifier.height(72.dp).widthIn(max = 400.dp),
                                    contentScale = ContentScale.Fit, alignment = Alignment.CenterStart,
                                )
                            } else {
                                Text(title, color = Palette.text, fontSize = 40.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (platform != null) Text(countLabel(games.size), color = Palette.text.copy(alpha = 0.75f), fontSize = 13.sp)
                        }
                        if (source == Source.Steam) {
                            PillButton(vm, "s:sync", false, "Sync", modifier = fromHeader) { vm.syncSteam() }
                        }
                        if (source == Source.Steam && games.isNotEmpty() && search.isEmpty()) {
                            PillButton(vm, "s:addall", false, "Add all", modifier = fromHeader) {
                                vm.confirm("Add all ${games.size} games from your Steam library to Mist?", "Add all") {
                                    vm.addAllSteam(games.map { com.mist.launcher.data.SteamStore.Entry(it.id, it.name, it.hero ?: com.mist.launcher.data.SteamStore.wide(it.id)) })
                                }
                            }
                        }
                        if (source !is Source.Results) {
                            PillButton(vm, "s:search", false, if (search.isEmpty()) "Search" else "Search: $search", modifier = fromHeader) {
                                vm.prompt("Search $title") { search = it.trim() }
                            }
                        }
                        PillButton(vm, "s:back", false, "Store", modifier = fromHeader) { source = Source.Main; search = ""; vm.focusedKey = lastShelf; vm.requestFocus() }
                    }
            }
            if (games.isEmpty()) {
                item("none") { Text("Nothing found.", color = Palette.dim, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp, start = Dimens.margin)) }
            }
            // Covers on their own, the selected one opens out into its capsule, as in Recently added.
            itemsIndexed(games.chunked(GAMES_PER_ROW), key = { _, row -> row.first().id }) { index, row ->
                Row(Modifier.padding(start = Dimens.margin, end = 40.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    row.forEach { g ->
                        val key = "s:g:${g.id}"
                        val width by androidx.compose.animation.core.animateDpAsState(if (key == focusedGame) 300.dp else 104.dp, label = "capsule")
                        GameTile(
                            vm, client, g, key, key == target, owned, Modifier.size(width, 144.dp).revealRoom(vertical = 60.dp), wide = true,
                            expanded = key == focusedGame, accentOverride = tileAccent,
                            onFocus = {
                                focusedGame = key
                                // The first row brings the header back with it.
                                if (index == 0) pageScope.launch { kotlinx.coroutines.delay(250); if (focusedGame == key) pageState.animateScrollToItem(0) }
                            },
                        ) { download(g) }
                    }
                }
            }
        }
        return
    }

    // The main page: Recently added, Platforms and Collections are all on one scrolling screen.
    if (newest.isEmpty() && platforms.isEmpty() && collections.isEmpty()) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("This server has no games yet.", color = Palette.dim, fontSize = 14.sp)
            Spacer(Modifier.height(14.dp))
            CtaButton(vm, "s:server", true, "Server") { rommConnectMenu(vm) }
        }
        return
    }
    val platformRows = platforms.chunked(PLATFORM_COLUMNS)
    val monthAgo = System.currentTimeMillis() - 30L * 86_400_000
    val updated = apps.mapNotNull { app ->
        val release = (com.mist.launcher.data.AndroidApps.latest[app.id] as? com.mist.launcher.data.AndroidApps.Latest.Found)?.release
        if (release == null || release.published < monthAgo) null else Recent("s:r:app:${app.id}", release.published, app = app)
    }.sortedByDescending { it.time }.take(10)
    // Newest first, games and apps together.
    val recent = (newest.map { Recent("s:r:${it.id}", it.added, game = it) } + updated).sortedByDescending { it.time }
    // Every item of the list in order, so focus can be scrolled back to wherever it was.
    val layout = buildList {
        add("banner")
        if (recent.isNotEmpty()) { add("h-r"); add("r") }
        if (platforms.isNotEmpty()) { add("h-p"); platformRows.forEach { add("pr:${it.first().id}") } }
        if (collections.isNotEmpty()) { add("h-c"); add("c") }
    }
    val allKeys = recent.map { it.key } + platforms.map { "s:p:${it.id}" } + collections.map { "s:c:${it.id}" }
    val target = vm.focusedKey?.takeIf { it in allKeys || it.startsWith("s:search") || it == "s:stop" || it == "s:server" }
        ?: lastShelf?.takeIf { it in allKeys } ?: allKeys.first()

    // Up and Down between the shelves go by position in each shelf rather than by where tiles happen to be drawn
    // (the Recently added capsules change width), and each shelf remembers the column you were last in.
    val shelves = buildList<Pair<String, List<String>>> {
        if (recent.isNotEmpty()) add("r" to recent.map { it.key })
        platformRows.forEachIndexed { i, row -> add("p$i" to row.map { "s:p:${it.id}" }); Unit }
        if (collections.isNotEmpty()) add("c" to collections.map { "s:c:${it.id}" })
    }
    val shelfKeys = Modifier.onPreviewKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown || (e.key != Key.DirectionDown && e.key != Key.DirectionUp)) return@onPreviewKeyEvent false
        val from = shelves.indexOfFirst { vm.focusedKey in it.second }
        if (from < 0) return@onPreviewKeyEvent false
        val to = from + if (e.key == Key.DirectionDown) 1 else -1
        if (to !in shelves.indices) return@onPreviewKeyEvent false
        fun group(name: String) = if (name.startsWith("p")) "p" else name
        val column = shelves[from].second.indexOf(vm.focusedKey)
        shelfColumns[group(shelves[from].first)] = column
        val (name, keys) = shelves[to]
        val target = keys[(if (group(shelves[from].first) == "p" && group(name) == "p") column else shelfColumns[group(name)] ?: 0).coerceIn(0, keys.lastIndex)]
        scope.launch {
            val row = layout.indexOf(if (name == "r" || name == "c") name else "pr:${platformRows[name.drop(1).toInt()].first().id}")
            val before = vm.focusedKey
            if (!listState.glidesTo { listState.layoutInfo.visibleItemsInfo.any { it.index == row } }) listState.scrollToItem(row)
            if (vm.focusedKey != before) return@launch
            val inner = when (name) { "r" -> rowState; "c" -> collectionState; else -> null }
            val index = keys.indexOf(target)
            if (inner != null && inner.layoutInfo.visibleItemsInfo.none { it.index == index }) inner.scrollToItem(index)
            vm.focusedKey = target
            vm.requestFocus()
        }
        true
    }
    Box(Modifier.fillMaxSize().then(shelfKeys)) {
        androidx.compose.foundation.lazy.LazyColumn(
            state = listState, modifier = Modifier.fillMaxSize().edgeFade(40.dp, 56.dp),
            contentPadding = PaddingValues(top = 40.dp, bottom = 80.dp),
        ) {
            item("banner") { StoreBanner() }
            if (recent.isNotEmpty()) {
                item("h-r") {
                    Row(Modifier.fillMaxWidth().padding(end = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { StoreHeading("Recently added") }
                        PillButton(
                            vm, "s:search", target == "s:search", "Search",
                            // Back to the very top, so the pill's glow has the list's padding above it.
                            modifier = Modifier.onFocusChanged { if (it.isFocused) { focusedRecent = null; scope.launch { listState.animateScrollToItem(0) } } },
                        ) {
                            vm.prompt("Search the whole server") { if (it.isNotBlank()) source = Source.Results(it.trim()) }
                        }
                    }
                }
                item("r") {
                    LazyRow(
                        state = rowState,
                        contentPadding = PaddingValues(start = Dimens.margin, end = 52.dp, top = 12.dp, bottom = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        items(recent, key = { it.key }) { entry ->
                            val key = entry.key
                            val onFocus = {
                                lastShelf = key
                                focusedRecent = key
                                // The top shelf brings the banner back with it.
                                scope.launch { kotlinx.coroutines.delay(250); if (focusedRecent == key) listState.animateScrollToItem(0) }
                                scope.launch {
                                    rowState.revealWithRoom(recent.indexOf(entry), room)
                                    kotlinx.coroutines.delay(320)
                                    rowState.revealWithRoom(recent.indexOf(entry), room)
                                }
                                Unit
                            }
                            val g = entry.game
                            if (g == null) {
                                val app = entry.app!!
                                AppTile(
                                    vm, app, key, key == target, expanded = key == focusedRecent,
                                    installed = context.packageManager.getLaunchIntentForPackage(app.id) != null,
                                    accent = null, onFocus = onFocus, size = 132.dp, opened = 320.dp,
                                ) {
                                    showApp = app.id
                                    source = Source.Android
                                }
                                return@items
                            }
                            // Just the cover until selected, then it opens out into the capsule.
                            val width by androidx.compose.animation.core.animateDpAsState(if (key == focusedRecent) 320.dp else 96.dp, label = "capsule")
                            GameTile(
                                vm, client, g, key, key == target, owned, Modifier.size(width, 132.dp), wide = true, expanded = key == focusedRecent,
                                onFocus = onFocus,
                            ) { download(g) }
                        }
                    }
                }
            }
            if (platforms.isNotEmpty()) {
                item("h-p") { StoreHeading("Platforms") }
                items(platformRows, key = { "pr:${it.first().id}" }) { row ->
                    Row(
                        Modifier.fillMaxWidth().padding(start = Dimens.margin, end = 40.dp, top = 6.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        row.forEach { p ->
                            val key = "s:p:${p.id}"
                            PlatformTile(
                                vm, client, key, key == target, p, Modifier.weight(1f).aspectRatio(2.6f).revealRoom(vertical = 38.dp),
                                onFocus = { lastShelf = key; focusedRecent = null },
                            ) {
                                source = when (p.id) {
                                    STEAM_PLATFORM.id -> Source.Steam
                                    ANDROID_PLATFORM.id -> Source.Android
                                    else -> Source.OnPlatform(p)
                                }
                            }
                        }
                        repeat(PLATFORM_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            if (collections.isNotEmpty()) {
                item("h-c") { StoreHeading("Collections") }
                item("c") {
                    LazyRow(
                        state = collectionState,
                        contentPadding = PaddingValues(start = Dimens.margin, end = 52.dp, top = 12.dp, bottom = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(collections, key = { it.id }) { c ->
                            val key = "s:c:${c.id}"
                            WideTile(
                                vm, client, key, key == target, c.name, countLabel(c.count), c.covers.take(3), hashColor(c.name),
                                onFocus = { lastShelf = key; focusedRecent = null },
                            ) { source = Source.OnCollection(c) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StoreHeading(text: String) {
    SectionLabel(text, Modifier.padding(start = Dimens.margin, top = 6.dp), size = 14.sp, color = Color.White)
}

private fun hashColor(seed: String): Color {
    val hue = (seed.hashCode().mod(360)).toFloat()
    return Color.hsv(hue, 0.55f, 0.45f)
}

/** A game's cover with its name over the bottom, a badge when it is already in the library. */
@Composable
private fun GameTile(
    vm: MainViewModel, client: Romm, g: Romm.Game, key: String, isTarget: Boolean, owned: Set<String>,
    modifier: Modifier, wide: Boolean = false, expanded: Boolean = true, accentOverride: Color? = null, onFocus: () -> Unit = {}, onClick: () -> Unit,
) {
    ScreenFocusable(
        vm, key, isTarget, onClick = onClick, modifier = modifier, focusedColor = Palette.accentDeep, grow = if (wide) 1.03f else 1.08f,
        accent = accentOverride ?: rememberStoreAccent(client, g.cover, vm.data.settings.accentMode),
        onFocus = onFocus,
    ) {
        if (wide) {
            // Cover on the left at its own proportions, the screenshot behind the details on the right.
            Row(Modifier.fillMaxSize()) {
                StoreImage(client, g.cover, Modifier.fillMaxHeight().aspectRatio(0.72f), maxDim = 400, fallback = g.hero)
                if (expanded) Box(Modifier.weight(1f).fillMaxHeight()) {
                    StoreImage(client, g.hero ?: g.cover, Modifier.fillMaxSize(), maxDim = 500)
                    Box(Modifier.fillMaxSize().background(Palette.panel.copy(alpha = 0.82f)))
                    Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 12.dp)) {
                        Text(g.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(g.platformName, Modifier.padding(top = 4.dp), color = Palette.accent, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val sz = size(g.sizeBytes)
                        if (sz.isNotEmpty()) Text(sz, color = Palette.text.copy(alpha = 0.7f), fontSize = 11.sp)
                        if (g.summary.isNotEmpty()) {
                            Text(g.summary, Modifier.padding(top = 4.dp), color = Palette.text.copy(alpha = 0.6f), fontSize = 10.sp, lineHeight = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        } else {
            StoreImage(client, g.cover, Modifier.fillMaxSize())
        }
        // Games without artwork show their name; the banner names the rest.
        if (g.cover == null && (!wide || !expanded)) {
            Text(
                g.name, Modifier.align(Alignment.Center).padding(8.dp), color = Palette.text, fontSize = 12.sp,
                lineHeight = 15.sp, textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis,
            )
        }
        if (g.fileName.lowercase() in owned) {
            Text(
                "In library", Modifier.align(Alignment.TopEnd).padding(6.dp)
                    .background(Palette.accentDeep, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** A wide card for a platform or collection: artwork behind, name and size in front. */
@Composable
private fun WideTile(
    vm: MainViewModel, client: Romm, key: String, isTarget: Boolean, title: String, subtitle: String,
    art: List<String>, tint: Color, onFocus: () -> Unit, onClick: () -> Unit,
) {
    ScreenFocusable(
        vm, key, isTarget, onClick = onClick, modifier = Modifier.size(180.dp, 100.dp), focusedColor = Palette.accentDeep,
        grow = 1.06f, onFocus = onFocus,
    ) {
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(tint, Palette.panel))))
        if (art.isNotEmpty()) {
            Row(Modifier.fillMaxSize()) { art.forEach { StoreImage(client, it, Modifier.weight(1f).fillMaxHeight(), maxDim = 300) } }
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.8f))))
        Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Palette.text.copy(alpha = 0.75f), fontSize = 11.sp)
        }
    }
}

/** Brand colours for consoles and systems Mist has no styled platform for, by words in the name or slug. */
private val brandColors = listOf(
    "xbox360" to 0xFF52B043, "xboxone" to 0xFF107C10, "xboxseries" to 0xFF107C10, "xbox" to 0xFF107C10,
    "windows" to 0xFF0078D4, "pc" to 0xFF0078D4, "linux" to 0xFFE0A800, "msdos" to 0xFF4A4A4A, "macintosh" to 0xFF8E8E93, "mac" to 0xFF8E8E93,
    "playstation5" to 0xFF0070D1, "ps5" to 0xFF0070D1, "playstation4" to 0xFF0070D1, "ps4" to 0xFF0070D1,
    "playstation3" to 0xFF2B2F3A, "ps3" to 0xFF2B2F3A, "vita" to 0xFF0070CC, "psp" to 0xFF2F2F3A,
    "wiiu" to 0xFF009AC7, "switch" to 0xFFE60012, "virtualboy" to 0xFFC8102E, "neogeo" to 0xFFC9A227, "ngp" to 0xFFC9A227,
    "atari2600" to 0xFFC8402A, "atari7800" to 0xFFB03A2E, "atari5200" to 0xFFB03A2E, "jaguar" to 0xFFB5121B, "lynx" to 0xFFF58220, "atari" to 0xFFC8402A,
    "3do" to 0xFFE0522D, "amiga" to 0xFFE2451F, "commodore" to 0xFF6C5EB5, "c64" to 0xFF6C5EB5, "spectrum" to 0xFFD62828,
    "msx" to 0xFF0066B3, "colecovision" to 0xFF1B6EC2, "intellivision" to 0xFF8B5A2B, "steam" to 0xFF1B2838, "scummvm" to 0xFF8B5A2B,
    "wonderswan" to 0xFF3A6FB0, "pico" to 0xFFFF77A8, "tic80" to 0xFFE0A800,
)

private fun brandColor(p: Romm.Platform): Color? {
    val key = (p.name + p.slug).lowercase().filter { it.isLetterOrDigit() }
    return brandColors.firstOrNull { key.contains(it.first) }?.second?.let { Color(it) }
}

/** The Mist platform whose branding matches a RomM platform, if there is one. */
private fun brandFor(p: Romm.Platform): com.mist.launcher.data.Platform? {
    val slug = p.slug.lowercase()
    val defaults = com.mist.launcher.data.DefaultPlatforms.filter { !it.builtIn }
    return defaults.firstOrNull { it.id == slug || slug in it.folders || it.name.equals(p.name, ignoreCase = true) }
        ?: defaults.firstOrNull { d -> d.folders.any { f -> f.length > 2 && slug.contains(f) } }
}

private val platformCovers = HashMap<Int, List<String>>()

/**
 * A platform card in the console's own colours and lettering, with a fan of covers from its games.
 * Platforms Mist doesn't know get a colour of their own and the server's name.
 */
@Composable
private fun PlatformTile(
    vm: MainViewModel, client: Romm, key: String, isTarget: Boolean, p: Romm.Platform, modifier: Modifier,
    onFocus: () -> Unit, onClick: () -> Unit,
) {
    val brand = remember(p.id) { brandFor(p) }
    val color = brand?.let { Color(it.color) } ?: brandColor(p) ?: hashColor(p.slug)
    val covers by produceState(platformCovers[p.id].orEmpty(), p.id) {
        if (value.isEmpty()) {
            value = withContext(Dispatchers.IO) {
                if (p.id == STEAM_PLATFORM.id || p.id == ANDROID_PLATFORM.id) return@withContext emptyList<String>()
                fun fan(from: Romm) = runCatching { from.games(p.id, null, "", 0, 6).mapNotNull { it.cover }.take(3) }.getOrNull()
                // Which covers a card wears is not worth asking about every time.
                fan(client.saved) ?: fan(client).orEmpty()
            }.also { platformCovers[p.id] = it }
        }
    }
    ScreenFocusable(
        vm, key, isTarget, onClick = onClick, modifier = modifier, focusedColor = color,
        grow = 1.06f, onFocus = onFocus,
        accent = if (vm.data.settings.accentMode == com.mist.launcher.data.AccentMode.FIXED) null else androidx.compose.ui.graphics.lerp(color, Color.White, 0.25f),
    ) {
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(color, Color.Black.copy(alpha = 0.9f).compositeOver(color)))))
        // Covers fan out from the right edge.
        Box(Modifier.align(Alignment.CenterEnd).padding(end = 14.dp)) {
            covers.forEachIndexed { i, cover ->
                StoreImage(
                    client, cover,
                    Modifier.offset(x = (-(covers.lastIndex - i) * 24).dp).size(52.dp, 74.dp)
                        .graphicsLayer { rotationZ = (i - covers.lastIndex / 2f) * 7f }
                        .clip(RoundedCornerShape(5.dp)),
                    maxDim = 240,
                )
            }
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.45f), 0.55f to Color.Transparent)))
        Column(Modifier.align(Alignment.CenterStart).padding(start = 14.dp, end = 116.dp)) {
            // Colored logos, except PSP and PS3 which are white.
            val logo = rememberLogoByName(usesWhiteLogo(p.name, p.slug), p.name, p.slug)
            if (logo != null) {
                androidx.compose.foundation.Image(
                    logo.asImageBitmap(), p.name, Modifier.height(26.dp).widthIn(max = 130.dp),
                    contentScale = ContentScale.Fit, alignment = Alignment.CenterStart,
                )
            } else if (brand != null) {
                Text(
                    brand.display, color = Color.White, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = com.mist.launcher.data.LogoFont.of(brand.font).textStyle().copy(lineHeight = 19.sp),
                )
            } else {
                Text(p.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(
                when (p.id) {
                    STEAM_PLATFORM.id -> "Your Steam library"
                    ANDROID_PLATFORM.id -> "Apps through Obtainium"
                    else -> countLabel(p.count)
                }, Modifier.padding(top = 4.dp), color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp)
        }
    }
}
