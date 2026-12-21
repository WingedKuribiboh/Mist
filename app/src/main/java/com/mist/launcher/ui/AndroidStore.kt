package com.mist.launcher.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.mist.launcher.MainViewModel
import com.mist.launcher.data.AndroidApps
import com.mist.launcher.data.ApkFile
import com.mist.launcher.data.Obtainium
import com.mist.launcher.data.Release
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

// The height and opened width of a game capsule on a console page; four fit beside an open one.
private const val COLUMNS = 4
private val SQUARE = 144.dp
private val WIDE = 300.dp

/** The app's own icon once installed; before that, its GitHub author's picture, if it has one. */
@Composable
private fun rememberAppIcon(entry: Obtainium.Entry, installed: Boolean): Bitmap? {
    val context = LocalContext.current
    val key = "obtainium:${entry.id}:$installed"
    return produceState(Images.get(key), key) {
        value = withContext(Dispatchers.IO) {
            Images.load(key) {
                if (installed) {
                    context.packageManager.getApplicationIcon(entry.id).toBitmap(128, 128)
                } else {
                    val owner = Regex("^https://github\\.com/([A-Za-z0-9-]+)/").find(entry.url)?.groupValues?.get(1)
                    owner?.let {
                        val connection = URL("https://github.com/$it.png?size=128").openConnection() as HttpURLConnection
                        connection.connectTimeout = 10_000
                        connection.readTimeout = 10_000
                        connection.inputStream.use(BitmapFactory::decodeStream)
                    }
                }
            }
        }
    }.value
}

/** Apps from Obtainium lists and addresses the user adds. Mist downloads them; Android asks before installing. */
@Composable
fun AndroidStore(vm: MainViewModel, show: String? = null, back: () -> Unit) {
    val context = LocalContext.current
    // Focus is not state: read the tick so installs and focus are looked at again on coming back.
    @Suppress("UNUSED_VARIABLE") val focusRequests = vm.focusTick
    val pack = remember { Obtainium.pack(context.applicationContext) }
    var mine by remember { mutableStateOf<List<Obtainium.Entry>?>(null) }
    var asked by remember { mutableStateOf(false) }
    // Reading the user's list asks for root, so it waits for them to ask for it; after that it is automatic.
    val prefs = remember { context.getSharedPreferences("mist_obtainium", android.content.Context.MODE_PRIVATE) }
    var wanted by remember { mutableStateOf(prefs.getBoolean("mine", false)) }
    val hasObtainium = context.packageManager.getLaunchIntentForPackage(Obtainium.PACKAGE) != null
    LaunchedEffect(wanted) {
        if (wanted && hasObtainium) {
            asked = false
            mine = withContext(Dispatchers.IO) { Obtainium.mine() }
            prefs.edit().putBoolean("mine", mine != null).apply()
        }
        asked = true
        // The cards have to be on screen before one can take focus.
        kotlinx.coroutines.delay(250)
        vm.requestFocus()
    }
    val tracked = mine.orEmpty().map { it.id }.toSet()
    val inPack = pack.map { it.id }.toSet()
    // Read again after adding or removing one, and on coming back (a first download names its package).
    var addedTick by remember { mutableIntStateOf(0) }
    val added = remember(addedTick, vm.focusTick) { AndroidApps.added(context) }
    val addedIds = added.map { it.id }.toSet()
    val own = mine.orEmpty().filter { it.id !in inPack && it.id !in addedIds }

    fun installed(entry: Obtainium.Entry) = context.packageManager.getLaunchIntentForPackage(entry.id) != null

    fun get(entry: Obtainium.Entry, release: Release, file: ApkFile) {
        vm.closeOverlays()
        val silently = com.mist.launcher.data.Root.granted(context) && com.mist.launcher.data.Root.available()
        if (!silently && !context.packageManager.canRequestPackageInstalls()) {
            vm.toast("Allow Mist to install apps, then try again.")
            val allow = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            vm.start(allow)?.let(vm::toast)
            return
        }
        AndroidApps.download(
            context, entry, release, file,
            say = vm::toast,
            mismatch = { found, goOn ->
                vm.confirm("This file is $found, not ${entry.id}. Install it anyway?", "Install") { vm.closeOverlays(); goOn() }
            },
        )
    }

    /** Everything that can be done with one app. */
    fun appMenu(entry: Obtainium.Entry) {
        if (AndroidApps.latest[entry.id] !is AndroidApps.Latest.Found) AndroidApps.check(entry)
        vm.menu(entry.name) {
            buildList {
                val latest = AndroidApps.latest[entry.id]
                val here = installed(entry)
                val release = (latest as? AndroidApps.Latest.Found)?.release
                val shown = when (latest) {
                    is AndroidApps.Latest.Found -> latest.release.version
                    is AndroidApps.Latest.Failed -> latest.why
                    else -> "Looking\u2026"
                }
                add(Entry("Latest version", shown) { AndroidApps.check(entry) })
                if (here) add(Entry("Installed version", AndroidApps.installedVersion(context, entry.id).orEmpty()) {})
                if (release != null) {
                    val verb = when {
                        !here -> "Download and install"
                        AndroidApps.hasUpdate(context, entry) -> "Update"
                        else -> "Download again"
                    }
                    add(Entry(verb, release.best.name) { get(entry, release, release.best) })
                    if (release.files.size > 1) {
                        add(
                            Entry("Choose the file", "${release.files.size} to pick from") {
                                vm.menu("${entry.name} ${release.version}") {
                                    release.files.map { f ->
                                        Entry(f.name, if (f === release.best) "Suggested" else "") { get(entry, release, f) }
                                    } + Entry("Back") { vm.pop() }
                                }
                            },
                        )
                    }
                }
                if (here) add(Entry("Open") { vm.closeOverlays(); vm.openPackage(entry.id)?.let(vm::toast) })
                if (hasObtainium && !entry.id.startsWith("https://")) {
                    add(
                        Entry(if (entry.id in tracked) "Open Obtainium" else "Add to Obtainium") {
                            vm.closeOverlays()
                            val error = if (entry.id in tracked) vm.openPackage(Obtainium.PACKAGE)
                            else vm.start(Intent(Intent.ACTION_VIEW, entry.addLink()).setPackage(Obtainium.PACKAGE))
                            error?.let(vm::toast)
                        },
                    )
                }
                if (entry.id in addedIds) {
                    add(Entry("Remove from this list") { AndroidApps.remove(context, entry.id); addedTick++; vm.closeOverlays() })
                }
                add(Entry("Close") { vm.closeOverlays() })
            }
        }
    }

    val everything = (pack + added + own).distinctBy { it.id }
    remember { AndroidApps.restore(context, everything) }
    // Arriving from "Recently added": select that app and open what can be done with it.
    LaunchedEffect(show) {
        val entry = everything.firstOrNull { it.id == show } ?: return@LaunchedEffect
        kotlinx.coroutines.delay(400)
        vm.focusedKey = "s:a:${entry.id}"
        vm.requestFocus()
        appMenu(entry)
    }
    val updates = everything.filter { AndroidApps.hasUpdate(context, it) }

    // The page is laid out like a console's page: its colour from the top, its logo, a count, the
    // buttons on the right, and square tiles that open out into a capsule.
    var search by remember { mutableStateOf("") }
    fun matching(apps: List<Obtainium.Entry>) = apps.filter { search.isBlank() || it.name.contains(search, ignoreCase = true) }
    val sections = listOf(
        "Added by you" to matching(added),
        "Emulators and tools" to matching(pack.filter { it.id !in addedIds }),
        "Also in your Obtainium" to matching(own),
    ).filter { it.second.isNotEmpty() }
    // A console's page has no headings; they are only needed to tell several lists apart.
    val titled = sections.size > 1
    val keys = sections.flatMap { (_, apps) -> apps.map { "s:a:${it.id}" } }
    val buttons = setOf("s:back", "s:mine", "s:check", "s:all", "s:add", "s:search")
    val target = vm.focusedKey?.takeIf { it in keys || it in buttons } ?: keys.firstOrNull() ?: "s:search"

    val tint = Color(0xFF3DDC84)
    val tileAccent = if (vm.data.settings.accentMode == com.mist.launcher.data.AccentMode.FIXED) null
    else androidx.compose.ui.graphics.lerp(tint, Color.White, 0.25f)
    DisposableEffect(Unit) {
        vm.pageTint = tint
        onDispose { vm.pageTint = null }
    }
    val logo = rememberLogoByName(usesWhiteLogo("Android", "android"), "Android", "android")

    var open by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // Each row of tiles with its position in the list: after the header, and a heading where there is one.
    val rows = buildList {
        var index = 1
        for ((_, apps) in sections) {
            if (titled) index++
            for (row in apps.chunked(COLUMNS)) add(index++ to row.map { "s:a:${it.id}" })
        }
    }
    fun go(row: Int, column: Int) {
        val (index, inRow) = rows[row]
        scope.launch {
            val before = vm.focusedKey
            if (!list.glidesTo { list.layoutInfo.visibleItemsInfo.any { it.index == index } }) list.scrollToItem(index)
            if (vm.focusedKey != before) return@launch
            vm.focusedKey = inRow[column.coerceIn(0, inRow.lastIndex)]
            vm.requestFocus()
        }
    }
    // Moving is by place in the grid: tiles change width, so searching by where they are drawn would drift.
    val steer = Modifier.onPreviewKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        val row = rows.indexOfFirst { vm.focusedKey in it.second }
        if (row < 0) {
            // Down from the buttons above goes back to the app that was selected.
            if (e.key != Key.DirectionDown || vm.focusedKey !in buttons || rows.isEmpty()) return@onPreviewKeyEvent false
            val last = rows.indexOfFirst { open in it.second }.coerceAtLeast(0)
            go(last, rows[last].second.indexOf(open))
            return@onPreviewKeyEvent true
        }
        val column = rows[row].second.indexOf(vm.focusedKey)
        when (e.key) {
            // Up from the first row goes to the buttons.
            Key.DirectionUp -> if (row == 0) return@onPreviewKeyEvent false else go(row - 1, column)
            Key.DirectionDown -> if (row < rows.lastIndex) go(row + 1, column)
            Key.DirectionRight -> if (column < rows[row].second.lastIndex) go(row, column + 1) else if (row < rows.lastIndex) go(row + 1, 0)
            Key.DirectionLeft -> if (column > 0) go(row, column - 1) else if (row > 0) go(row - 1, COLUMNS - 1)
            else -> return@onPreviewKeyEvent false
        }
        true
    }

    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize().edgeFade(40.dp, 56.dp).then(steer),
        contentPadding = PaddingValues(top = 40.dp, bottom = 80.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item("header") {
            Row(
                Modifier.fillMaxWidth().padding(start = Dimens.margin, end = Dimens.margin, top = 6.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (logo != null) {
                        Image(
                            logo.asImageBitmap(), "Android", Modifier.height(72.dp).widthIn(max = 230.dp),
                            contentScale = androidx.compose.ui.layout.ContentScale.Fit, alignment = Alignment.CenterStart,
                        )
                    } else {
                        Text("Android", color = Palette.text, fontSize = 40.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    val note = when {
                        !asked -> "reading your Obtainium\u2026"
                        wanted && mine == null -> "root refused"
                        updates.size == 1 -> "1 update"
                        updates.isNotEmpty() -> "${updates.size} updates"
                        else -> null
                    }
                    val count = if (everything.size == 1) "1 app" else "${everything.size} apps"
                    Text(
                        if (note == null) count else "$count  \u00b7  $note",
                        color = Palette.text.copy(alpha = 0.75f), fontSize = 13.sp, maxLines = 2,
                    )
                }
                if (updates.isNotEmpty()) {
                    PillButton(vm, "s:all", false, "Update all") {
                        updates.forEach { entry ->
                            (AndroidApps.latest[entry.id] as? AndroidApps.Latest.Found)?.let { get(entry, it.release, it.release.best) }
                        }
                    }
                }
                PillButton(vm, "s:check", false, "Check updates") {
                    everything.filter { installed(it) }.forEach { AndroidApps.check(it) }
                }
                if (hasObtainium && mine == null) {
                    PillButton(vm, "s:mine", false, "My apps") {
                        // Pressing again after a refusal asks again.
                        if (wanted) wanted = false
                        wanted = true
                    }
                }
                PillButton(vm, "s:add", false, "Add app") {
                    vm.prompt("GitHub, Codeberg or download page address") { address ->
                        if (AndroidApps.add(context, address, vm::toast)) addedTick++
                    }
                }
                PillButton(vm, "s:search", target == "s:search", if (search.isEmpty()) "Search" else "Search: $search") {
                    vm.prompt("Search apps") { search = it.trim() }
                }
                PillButton(vm, "s:back", false, "Store") { back() }
            }
        }
        if (keys.isEmpty()) {
            item("none") { Text("Nothing found.", color = Palette.dim, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp, start = Dimens.margin)) }
        }
        sections.forEach { (title, apps) ->
            if (titled) {
                item(title) {
                    Text(title, Modifier.padding(start = Dimens.margin), color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
            apps.chunked(COLUMNS).forEachIndexed { index, row ->
                item(row.first().id + title) {
                    Row(Modifier.padding(start = Dimens.margin, end = 40.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        row.forEach { entry ->
                            val key = "s:a:${entry.id}"
                            AppTile(
                                vm, entry, key, key == target,
                                expanded = key == open,
                                installed = installed(entry),
                                accent = tileAccent,
                                onFocus = {
                                    open = key
                                    // The first row brings the header back with it.
                                    if (index == 0 && title == sections.first().first) {
                                        scope.launch { kotlinx.coroutines.delay(250); if (open == key) list.animateScrollToItem(0) }
                                    }
                                },
                            ) { appMenu(entry) }
                        }
                    }
                }
            }
        }
    }
}

/** A square with the app's icon; selected, it opens out into a capsule, as a game's cover does. */
@Composable
internal fun AppTile(
    vm: MainViewModel, entry: Obtainium.Entry, key: String, isTarget: Boolean, expanded: Boolean,
    installed: Boolean, accent: Color?, onFocus: () -> Unit, size: androidx.compose.ui.unit.Dp = SQUARE,
    opened: androidx.compose.ui.unit.Dp = WIDE, onClick: () -> Unit,
) {
    val context = LocalContext.current
    val icon = rememberAppIcon(entry, installed)
    val color = remember(icon) { icon?.let { dominantColor(it) } } ?: Color(0xFF3DDC84)
    val width by androidx.compose.animation.core.animateDpAsState(if (expanded) opened else size, label = "capsule")
    val latest = AndroidApps.latest[entry.id]
    val loading = AndroidApps.progress[entry.id]
    val update = installed && AndroidApps.hasUpdate(context, entry)
    val art = com.mist.launcher.data.AppArt.art[entry.id]
    LaunchedEffect(entry.id) { com.mist.launcher.data.AppArt.load(context.applicationContext, entry, vm.data.settings.sgdbKey) }
    val square = rememberImage(art?.square, 400)
    val hero = rememberImage(art?.hero, 500)
    // Resting on an app looks up its newest release; flicking past does not.
    if (expanded && latest == null) {
        LaunchedEffect(entry.id) {
            kotlinx.coroutines.delay(700)
            AndroidApps.check(entry)
        }
    }
    ScreenFocusable(
        vm, key, isTarget, onClick = onClick, options = onClick, onFocus = onFocus,
        modifier = Modifier.size(width, size).revealRoom(vertical = 60.dp),
        focusedColor = Palette.accentDeep, grow = 1.03f, accent = accent,
    ) {
        Row(Modifier.fillMaxSize()) {
            // The square is the app's "cover", filled edge to edge: SteamGridDB's art, or its own icon.
            Box(
                Modifier.size(size).background(
                    Brush.verticalGradient(listOf(androidx.compose.ui.graphics.lerp(color, Palette.panel, 0.45f), Palette.panel)),
                ),
                contentAlignment = Alignment.Center,
            ) {
                val cover = square ?: icon
                if (cover != null) {
                    Image(cover.asImageBitmap(), entry.name, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                } else {
                    Text(entry.name.take(1), color = Palette.text, fontSize = 56.sp, fontWeight = FontWeight.Bold)
                }
                // Real artwork carries its own title; an icon needs the name written on it.
                if (square == null) {
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.85f))))
                    Text(
                        entry.name, Modifier.align(Alignment.BottomCenter).padding(horizontal = 8.dp, vertical = 7.dp),
                        color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (expanded) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    // Behind the details, where a game shows its screenshot.
                    val behind = hero ?: square ?: icon
                    if (behind != null) {
                        Image(behind.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                    }
                    Box(Modifier.fillMaxSize().background(Palette.panel.copy(alpha = if (behind == null) 1f else if (hero != null) 0.82f else 0.92f)))
                    Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 12.dp)) {
                        Text(entry.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(from(entry), Modifier.padding(top = 4.dp), color = Palette.accent, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val version = when (latest) {
                            is AndroidApps.Latest.Found -> latest.release.version + ago(latest.release.published)
                            is AndroidApps.Latest.Failed -> "Version unknown"
                            else -> "Looking up\u2026"
                        }
                        Text(version, color = Palette.text.copy(alpha = 0.7f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val about = entry.settings.optString("about")
                        if (about.isNotEmpty()) {
                            Text(about, Modifier.padding(top = 4.dp), color = Palette.text.copy(alpha = 0.6f), fontSize = 10.sp, lineHeight = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        // The same corner badge games use for "In library".
        val badge = when {
            loading != null -> if (loading < 0) "Working\u2026" else "$loading%"
            update -> "Update"
            installed -> "Installed"
            else -> null
        }
        if (badge != null) {
            Text(
                badge, Modifier.align(Alignment.TopEnd).padding(6.dp)
                    .background(Palette.accentDeep, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
            )
        }
    }
}

private fun ago(time: Long): String {
    if (time <= 0) return ""
    val days = (System.currentTimeMillis() - time) / 86_400_000
    return "  \u00b7  " + when {
        days < 1 -> "today"
        days == 1L -> "yesterday"
        days < 60 -> "$days days ago"
        else -> "${days / 30} months ago"
    }
}

/** Who the app comes from: a project's owner, or the site it is downloaded from. */
private fun from(entry: Obtainium.Entry): String {
    val uri = runCatching { java.net.URI(entry.url) }.getOrNull() ?: return entry.url
    val host = uri.host.orEmpty().removePrefix("www.")
    val owner = uri.path.orEmpty().trim('/').substringBefore('/')
    return if (host == "github.com" || host == "codeberg.org") "$owner on ${if (host == "github.com") "GitHub" else "Codeberg"}" else host
}
