@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mist.launcher.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mist.launcher.MainViewModel
import com.mist.launcher.data.SteamGridDb

/** [header] rows are a plain label, not a choice: the d-pad and initial focus both skip over them. */
data class Entry(
    val label: String, val value: String = "", val header: Boolean = false,
    /** Red label: an irreversible or destructive action, such as deleting a file or uninstalling an app. */
    val destructive: Boolean = false,
    val action: () -> Unit = {},
)

/** Menus and prompts drawn inside the main window, so controller input keeps working. */
sealed class Overlay {
    /** [entries] is re-read on every recomposition so toggles update in place. */
    class Menu(val title: () -> String, val entries: () -> List<Entry>) : Overlay() {
        var index = 0
    }

    class Input(val title: String, val initial: String, val onDone: (String) -> Unit) : Overlay()

    class ArtPicker(val itemId: String, val kind: SteamGridDb.Kind) : Overlay()
}

fun MainViewModel.menu(title: String, entries: () -> List<Entry>) = push(Overlay.Menu({ title }, entries))

fun MainViewModel.prompt(title: String, initial: String = "", onDone: (String) -> Unit) =
    push(Overlay.Input(title, initial, onDone))

fun MainViewModel.confirm(title: String, yes: String, action: () -> Unit) = menu(title) {
    listOf(
        Entry("Cancel") { pop() },
        Entry(yes) {
            pop()
            action()
        },
    )
}

@Composable
fun OverlayHost(vm: MainViewModel) {
    val current = vm.overlays.lastOrNull()
    // The last menu is kept while it animates away.
    var last by remember { mutableStateOf(current) }
    if (current != null) last = current
    AnimatedVisibility(current != null, enter = fadeIn(tween(180)), exit = fadeOut(tween(150))) {
    val top = last ?: return@AnimatedVisibility
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f))
            .focusProperties { canFocus = false }
            .clickable(remember { MutableInteractionSource() }, indication = null) { vm.pop() },
        // Prompts sit at the top so the on-screen keyboard does not cover them.
        contentAlignment = if (top is Overlay.Input) Alignment.TopCenter else Alignment.Center,
    ) {
        key(top) {
            // Each menu, including one opened from another, rises into place.
            val rise = remember { Animatable(0f) }
            LaunchedEffect(Unit) { rise.animateTo(1f, tween(220, easing = LinearOutSlowInEasing)) }
            Column(
                Modifier.graphicsLayer {
                    alpha = rise.value
                    scaleX = 0.96f + 0.04f * rise.value
                    scaleY = scaleX
                }.padding(top = if (top is Overlay.Input) 10.dp else 0.dp).width(if (top is Overlay.ArtPicker) 660.dp else 440.dp)
                    .heightIn(max = if (top is Overlay.ArtPicker) 420.dp else 380.dp)
                    .clip(RoundedCornerShape(12.dp)).background(Brush.verticalGradient(listOf(Palette.bgTop, Palette.bg)))
                    // Taps inside the panel must not reach the dismissing backdrop.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .focusProperties { exit = { if (vm.overlays.isNotEmpty()) FocusRequester.Cancel else FocusRequester.Default } }
                    .focusGroup(),
            ) {
                Column(Modifier.weight(1f, fill = false).padding(14.dp)) {
                    when (top) {
                        is Overlay.Menu -> MenuBody(top)
                        is Overlay.Input -> InputBody(vm, top)
                        is Overlay.ArtPicker -> ArtPickerBody(vm, top)
                    }
                }
                if (top is Overlay.Menu) MenuHints("A Select    B Back")
            }
        }
    }
    }
}

@Composable
private fun Title(text: String) = MenuHeader(text, Modifier.padding(start = 4.dp, bottom = 4.dp))

@Composable
private fun MenuBody(menu: Overlay.Menu) {
    val entries = menu.entries()
    // menu.index only ever lands on a real choice (set from onFocus below), but the menu itself
    // can still open with it at the default 0, which a leading header would sit on instead.
    val choices = entries.indices.filter { !entries[it].header }
    val target = (if (menu.index in entries.indices && !entries[menu.index].header) menu.index else choices.firstOrNull())
        ?: 0
    val list = rememberLazyListState((target - 3).coerceAtLeast(0))
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { requester.requestFocus() }
    }
    val initial = remember { target }
    Title(menu.title())
    LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp)) {
        itemsIndexed(entries) { i, entry ->
            if (entry.header) {
                SectionLabel(
                    entry.label,
                    Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = if (i == 0) 0.dp else 10.dp, bottom = 2.dp),
                    size = 11.sp,
                )
                return@itemsIndexed
            }
            Focusable(
                onClick = {
                    menu.index = i
                    entry.action()
                },
                modifier = Modifier.fillMaxWidth(),
                requester = if (i == initial) requester else null,
                onFocus = { if (it) menu.index = i },
                grow = 1f,
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        entry.label, Modifier.weight(1f), color = if (entry.destructive) Palette.danger else Palette.text,
                        fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (entry.value.isNotEmpty()) {
                        Text(
                            entry.value, Modifier.widthIn(max = 180.dp).padding(start = 10.dp),
                            color = Palette.text.copy(alpha = 0.7f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InputBody(vm: MainViewModel, input: Overlay.Input) {
    var value by remember { mutableStateOf(TextFieldValue(input.initial, TextRange(input.initial.length))) }
    val requester = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val done = {
        vm.pop()
        input.onDone(value.text.trim())
    }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { requester.requestFocus() }
    }
    Title(input.title)
    OutlinedTextField(
        value = value,
        onValueChange = { value = it },
        modifier = Modifier.fillMaxWidth().focusRequester(requester).onPreviewKeyEvent {
            // A text field would otherwise keep the d-pad to itself.
            if (it.key == Key.DirectionDown) {
                if (it.type == KeyEventType.KeyDown) focus.moveFocus(FocusDirection.Down)
                true
            } else {
                false
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { done() }),
    )
    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf<Pair<String, () -> Unit>>("OK" to done, "Cancel" to { vm.pop() }).forEach { (label, action) ->
            Focusable(onClick = action, focusedColor = Palette.accentDeep, radius = Dimens.pill) {
                Text(label, Modifier.padding(horizontal = 24.dp).height(Dimens.pillHeight + 4.dp).wrapContentHeight(Alignment.CenterVertically), color = Palette.text, fontSize = 13.sp)
            }
        }
    }
}
