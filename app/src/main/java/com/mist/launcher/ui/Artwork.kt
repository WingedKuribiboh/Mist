package com.mist.launcher.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import com.mist.launcher.MainViewModel
import com.mist.launcher.data.SteamGridDb
import com.mist.launcher.data.SteamGridDb.Kind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Runs [action] only once a key is saved; otherwise offers to add one. */
private fun withKey(vm: MainViewModel, action: () -> Unit) {
    if (vm.data.settings.sgdbKey.isEmpty()) apiKeyMenu(vm) else action()
}

fun apiKeyMenu(vm: MainViewModel) = vm.menu("SteamGridDB API key (free account needed)") {
    val saved = vm.data.settings.sgdbKey.isNotEmpty()
    buildList {
        add(Entry(if (saved) "Replace key" else "Enter key", if (saved) "Saved" else "") {
            vm.prompt("Paste your SteamGridDB API key") { key ->
                if (key.isNotEmpty()) vm.settings { copy(sgdbKey = key) }
            }
        })
        add(Entry("Get a key in the browser") { vm.openUrl(SteamGridDb.KEY_PAGE)?.let(vm::toast) })
        if (saved) add(Entry("Remove key") { vm.settings { copy(sgdbKey = "") } })
        add(Entry("Back") { vm.pop() })
    }
}

fun scrapeMenu(vm: MainViewModel) = withKey(vm) {
    vm.menu("Scrape artwork for the whole library") {
        val running = vm.artStatus
        if (running != null) {
            listOf(Entry("Stop", running) { vm.stopScrape() }, Entry("Keep going in background") { vm.closeOverlays() })
        } else {
            listOf(
                Entry("Fill in missing artwork") { vm.closeOverlays(); vm.scrapeLibrary(replace = false) },
                Entry("Replace all artwork") {
                    vm.confirm("Replace every cover, background and icon, including ones you chose?", "Replace all") {
                        vm.closeOverlays()
                        vm.scrapeLibrary(replace = true)
                    }
                },
                Entry("Cancel") { vm.pop() },
            )
        }
    }
}

fun artworkMenu(vm: MainViewModel, id: String) {
    vm.push(
        Overlay.Menu({ "Artwork: " + (vm.item(id)?.title ?: "") }) {
            val item = vm.item(id) ?: return@Menu listOf(Entry("Back") { vm.pop() })
            val meta = item.meta
            val term = meta.searchName ?: SteamGridDb.searchTerms(item.title).firstOrNull() ?: item.title
            buildList {
                add(Entry("Search name", term) {
                    vm.prompt("Name to search for (blank resets)", term) { name ->
                        // A new name invalidates whichever game was matched before.
                        vm.editMeta(id) { copy(searchName = name.ifEmpty { null }, sgdbId = 0, sgdbName = null) }
                    }
                })
                add(Entry("Matched game", meta.sgdbName ?: "Automatic") { withKey(vm) { matchMenu(vm, id, term) } })
                add(Entry("Fetch all artwork") { withKey(vm) { vm.autoArt(id) } })
                Kind.entries.forEach { kind ->
                    add(Entry("Choose ${kind.label}") { withKey(vm) { vm.push(Overlay.ArtPicker(id, kind)) } })
                }
                add(Entry("Cover from a file") { vm.pickCover(id) })
                add(Entry("Remove artwork") { vm.removeArt(id) })
                vm.artStatus?.let { add(Entry(it) {}) }
                add(Entry("Back") { vm.pop() })
            }
        },
    )
}

private fun matchMenu(vm: MainViewModel, id: String, term: String) {
    var results by mutableStateOf(listOf(Entry("Searching…") {}))
    vm.menu("Matches for \"$term\"") { results + Entry("Back") { vm.pop() } }
    vm.viewModelScope.launch {
        results = try {
            vm.searchGames(term).map { game ->
                Entry(game.name, game.year) {
                    vm.editMeta(id) { copy(sgdbId = game.id, sgdbName = game.name) }
                    vm.pop()
                }
            }.ifEmpty { listOf(Entry("No matches. Change the search name.") {}) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            listOf(Entry(e.message ?: "Search failed.") {})
        }
    }
}

@Composable
fun ArtPickerBody(vm: MainViewModel, picker: Overlay.ArtPicker) {
    val result by produceState<Result<List<SteamGridDb.Asset>>?>(null) {
        value = try {
            Result.success(vm.assetsFor(picker.itemId, picker.kind))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    Text("Choose ${picker.kind.label}", Modifier.padding(bottom = 10.dp), color = Palette.accent, fontSize = 17.sp)
    val assets = result?.getOrNull()
    if (assets.isNullOrEmpty()) {
        val message = when {
            result == null -> "Loading…"
            result?.isFailure == true -> result?.exceptionOrNull()?.message ?: "Could not reach SteamGridDB."
            else -> "Nothing found. Try another search name or matched game."
        }
        Text(message, Modifier.padding(bottom = 12.dp), color = Palette.text, fontSize = 13.sp)
        val requester = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { requester.requestFocus() }
        }
        Focusable(onClick = { vm.pop() }, requester = requester, focusedColor = Palette.accentDeep) {
            Text("Close", Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Palette.text)
        }
        return
    }
    val (columns, ratio) = when (picker.kind) {
        Kind.GRID -> 4 to 0.667f
        Kind.HERO -> 2 to 3.1f
        Kind.ICON -> 6 to 1f
        Kind.LOGO -> 3 to 1.6f
        Kind.WIDE -> 2 to 2.14f
    }
    // Up and Down move exactly one row in the same column, however fast they are pressed.
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val requesters = remember(assets.size) { List(assets.size) { FocusRequester() } }
    var at by remember { mutableIntStateOf(0) }
    LaunchedEffect(requesters) {
        withFrameNanos { }
        runCatching { requesters.firstOrNull()?.requestFocus() }
    }
    val pickerScope = rememberCoroutineScope()
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = gridState,
        modifier = Modifier.onPreviewKeyEvent { e ->
            if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val to = when (e.key) {
                androidx.compose.ui.input.key.Key.DirectionDown -> if (at + columns < assets.size) at + columns else return@onPreviewKeyEvent false
                androidx.compose.ui.input.key.Key.DirectionUp -> if (at >= columns) at - columns else return@onPreviewKeyEvent false
                else -> return@onPreviewKeyEvent false
            }
            pickerScope.launch {
                // A smooth scroll into place, not an instant snap, when the row isn't drawn yet.
                if (!gridState.glidesTo { gridState.layoutInfo.visibleItemsInfo.any { it.index == to } }) gridState.animateScrollToItem(to)
                withFrameNanos { }
                runCatching { requesters[to].requestFocus() }
            }
            true
        },
        contentPadding = PaddingValues(6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(assets) { i, asset ->
            Focusable(
                onClick = {
                    vm.useArt(picker.itemId, picker.kind, asset.url)
                    vm.pop()
                },
                modifier = Modifier.aspectRatio(ratio),
                requester = requesters.getOrNull(i),
                onFocus = { if (it) at = i },
            ) { Thumbnail(asset.thumb) }
        }
    }
}

@Composable
private fun Thumbnail(url: String) {
    val bitmap by produceState(Images.get(url), url) {
        value = withContext(Dispatchers.IO) {
            Images.load(url) { SteamGridDb.open(url).inputStream.use { BitmapFactory.decodeStream(it) } }
        }
    }
    bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
}
