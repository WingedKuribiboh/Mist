package com.mist.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mist.launcher.MainViewModel

/** Sizes shared by every screen, so spacing and corners match everywhere. */
object Dimens {
    /** Left and right margin of every screen. */
    val margin = 18.dp
    /** Corner radius of tiles, cards and list rows. */
    val card = 8.dp
    /** Corner radius of pills (tabs and buttons). */
    val pill = 15.dp
    val pillHeight = 30.dp
}

/** Heading above a group: Home pages, Settings groups, dialog titles. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, size: TextUnit = 13.sp, color: Color = Palette.accent) =
    Text(text, modifier, color = color, fontSize = size, fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp)

/** Large heading inside a screen. */
@Composable
fun ScreenTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = Palette.text, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1)

/** Small button used in toolbars: Home filter, Library tools, Store actions. */
@Composable
fun PillButton(
    vm: MainViewModel, key: String, isTarget: Boolean, label: String,
    modifier: Modifier = Modifier, labelColor: Color = Palette.text, onClick: () -> Unit,
) = ScreenFocusable(
    vm, key, isTarget, onClick = onClick, modifier = modifier,
    // The same dark pill as the status bar.
    color = Color.Black.copy(alpha = 0.6f), focusedColor = Palette.accentDeep, radius = 12.dp,
) {
    Text(
        label, Modifier.padding(horizontal = 10.dp).height(24.dp).wrapContentHeight(Alignment.CenterVertically),
        color = labelColor, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1,
    )
}

/** Main action on a screen that has little else: Connect, Chat here, Try again. */
@Composable
fun CtaButton(vm: MainViewModel, key: String, isTarget: Boolean, label: String, onClick: () -> Unit) =
    ScreenFocusable(vm, key, isTarget, onClick = onClick, focusedColor = Palette.accentDeep, radius = 22.dp) {
        Text(label, Modifier.padding(horizontal = 28.dp, vertical = 12.dp), color = Palette.text, fontSize = 14.sp)
    }

/** Title of a menu: the same in Mist's menus and the side panel. */
@Composable
fun MenuHeader(text: String, modifier: Modifier = Modifier) =
    Text(text.uppercase(), modifier, color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1)

/** Button hints along the bottom of a menu. */
@Composable
fun MenuHints(text: String) =
    Text(
        text, Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.35f)).padding(horizontal = Dimens.margin, vertical = 6.dp),
        color = Palette.dim, fontSize = 11.sp, maxLines = 1,
    )
