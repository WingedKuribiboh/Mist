package com.mist.launcher.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mist.launcher.MainViewModel
import com.mist.launcher.data.AchievementEntry

/**
 * One game's full achievement list, opened from its own "Achievements" game-options entry. Its own whole
 * screen rather than another [Overlay.Menu]: that popup is capped at 440dp wide and ~380dp tall, which
 * cramps a list that can run past a hundred rows (Vampire Survivors' own 501, say), each with its own
 * description. No page in Mist draws its own back button — B always backs out (wired through
 * [MainViewModel.back]) — so this one doesn't either; its header and bottom hint follow the same dark-pill
 * look every other page (Library, Settings, Store) uses.
 */
@Composable
fun AchievementsScreen(vm: MainViewModel, itemId: String) {
    val item = vm.item(itemId)
    val game = vm.achievementsFor(itemId)
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Palette.bgTop, Palette.bg)))) {
        Row(
            Modifier.fillMaxWidth().padding(start = Dimens.margin, end = Dimens.margin, top = 10.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (game != null && game.iconUrl.isNotEmpty()) {
                val bitmap = rememberImage(game.iconUrl, 160)
                if (bitmap != null) {
                    Image(
                        bitmap.asImageBitmap(), null,
                        Modifier.heightIn(max = 48.dp).clip(RoundedCornerShape(Dimens.card)),
                        contentScale = ContentScale.Fit,
                    )
                }
            }
            Column(
                Modifier.padding(start = 12.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(
                    item?.title ?: game?.title ?: "Achievements", color = Palette.text, fontSize = 17.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (game != null) {
                    Text("${game.unlocked}/${game.total} unlocked", color = Palette.text.copy(alpha = 0.75f), fontSize = 12.sp)
                }
            }
        }
        if (game != null && game.total > 0) {
            Box(
                Modifier.fillMaxWidth().padding(horizontal = Dimens.margin).height(6.dp)
                    .clip(RoundedCornerShape(3.dp)).background(Palette.card),
            ) {
                Box(
                    Modifier.fillMaxHeight().fillMaxWidth((game.unlocked / game.total.toFloat()).coerceIn(0f, 1f))
                        .background(Palette.accentDeep),
                )
            }
            Spacer(Modifier.height(14.dp))
        } else {
            Spacer(Modifier.height(4.dp))
        }
        when {
            game == null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    "No achievement data yet for this game \u2014 sync in Settings \u2192 Achievements.",
                    color = Palette.dim, fontSize = 13.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 40.dp),
                )
            }
            game.achievements.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("This game has no achievements.", color = Palette.dim, fontSize = 13.sp)
            }
            else -> {
                val firstRequester = remember { FocusRequester() }
                LaunchedEffect(game.achievements.firstOrNull()?.id) {
                    withFrameNanos { }
                    runCatching { firstRequester.requestFocus() }
                }
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = Dimens.margin, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(game.achievements, key = { _, a -> a.id }) { i, a ->
                        AchievementRow(a, requester = if (i == 0) firstRequester else null)
                    }
                }
            }
        }
        // The same small floating pill every other page's bottom hint uses, not the full-width bar a
        // popup menu's own hints draw (MenuHints) — this is a whole page, not a popup.
        Text(
            "B Back",
            Modifier.padding(start = Dimens.margin, top = 2.dp, bottom = 6.dp)
                .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
            color = Palette.text, fontSize = 11.sp, maxLines = 1,
        )
    }
}

@Composable
private fun AchievementRow(a: AchievementEntry, requester: FocusRequester? = null) {
    // Focusable (even with nothing of its own to do on click) rather than a plain Row: a d-pad has
    // nowhere to move the highlight to on an unfocusable row, so without this the list could not be
    // scrolled by controller at all, only by touch.
    Focusable(onClick = {}, modifier = Modifier.fillMaxWidth(), requester = requester, radius = Dimens.card, grow = 1.01f) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val bitmap = rememberImage(a.iconUrl.ifEmpty { null }, 80)
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(6.dp)).background(Palette.bgTop), contentAlignment = Alignment.Center) {
                if (bitmap != null) {
                    Image(
                        // Fit, not Crop: a badge keeps its own shape (RA's own are square, but Steam's
                        // aren't all the same aspect ratio) rather than being cropped to fill a circle.
                        bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                        alpha = if (a.earned) 1f else 0.6f,
                        // Greyed out while locked, the same treatment the quick-access panel gives its own
                        // badge art, rather than just dimmed — so a still-colourful locked badge doesn't read
                        // as already earned at a glance.
                        colorFilter = if (a.earned) null else ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }),
                    )
                } else {
                    Text(if (a.earned) "\u2605" else "\u2606", color = if (a.earned) Palette.accent else Palette.dim, fontSize = 18.sp)
                }
            }
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text(a.title, color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    a.description.ifEmpty { if (a.earned) "Earned." else "Locked." },
                    color = Palette.dim, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
            }
            if (a.points > 0) {
                Text(
                    "${a.points}", color = if (a.earned) Palette.accent else Palette.dim, fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 10.dp),
                )
            }
        }
    }
}
