package com.mist.launcher.ui

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import com.mist.launcher.data.DiscordLink
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.mist.launcher.MainViewModel

private const val DISCORD = "com.discord"
private const val WEB = "https://discord.com/app"

// Discord's web app serves a "get the app" page to phone browsers, so present as a desktop browser.
private const val DESKTOP_UA =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

@Composable
fun DiscordScreen(vm: MainViewModel) {
    if (vm.discordWeb) {
        DiscordWeb(vm)
        return
    }
    @Suppress("UNUSED_VARIABLE") val focusRequests = vm.focusTick
    val installed = vm.apps.any { it.pkg == DISCORD }
    val pins = vm.data.discordPins
    val recents = vm.data.discordRecent
    val keys = listOf("d:chat", "d:friends", "d:app") + pins.map { "dp:${it.url}" } + recents.map { "dr:${it.url}" }
    val target = vm.focusedKey?.takeIf { it in keys } ?: keys.first()

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Dimens.margin, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Chat in Mist", Modifier.padding(end = 6.dp), color = Palette.dim, fontSize = 13.sp)
            PillButton(vm, "d:chat", target == "d:chat", "Open Discord") { vm.openDiscord() }
            PillButton(vm, "d:friends", target == "d:friends", "Friends online") { vm.openDiscord("https://discord.com/channels/@me") }
            if (installed) {
                PillButton(vm, "d:app", target == "d:app", "Discord app") { vm.openPackage(DISCORD)?.let(vm::toast) }
            } else {
                PillButton(vm, "d:app", target == "d:app", "Get the app") { vm.openUrl("market://details?id=$DISCORD")?.let(vm::toast) }
            }
        }
        Row(Modifier.weight(1f).fillMaxWidth()) {
            DiscordList(vm, Modifier.weight(1f), "Pinned", "dp", pins, target, "Press Y inside Discord, or on a recent chat, to pin it here.")
            DiscordList(vm, Modifier.weight(1f), "Recent chats", "dr", recents, target, "Servers and chats you open will show up here.")
        }
    }
}

@Composable
private fun DiscordList(
    vm: MainViewModel, modifier: Modifier, title: String, prefix: String, links: List<DiscordLink>, target: String, empty: String,
) {
    LazyColumn(
        modifier, contentPadding = PaddingValues(start = Dimens.margin, end = 14.dp, top = 10.dp, bottom = 44.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item { SectionLabel(title, Modifier.padding(bottom = 2.dp)) }
        if (links.isEmpty()) item { Text(empty, color = Palette.dim, fontSize = 12.sp, lineHeight = 16.sp) }
        items(links, key = { "$prefix:${it.url}" }) { link ->
            val key = "$prefix:${link.url}"
            ScreenFocusable(
                vm, key, key == target, onClick = { vm.openDiscord(link.url) }, modifier = Modifier.fillMaxWidth(),
                options = { vm.togglePin(link) }, grow = 1.01f, focusedColor = Palette.accentDeep,
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(link.name, Modifier.weight(1f), color = Palette.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (prefix == "dr" && vm.isPinned(link)) Text("★", color = Color(0xFFFFD54F), fontSize = 13.sp)
                }
            }
        }
    }
}

/** Discord's web client in a WebView. The page keeps its own login between visits. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun DiscordWeb(vm: MainViewModel) {
    // Y pins the page on show; the list on the Discord screen offers it again from there.
    DisposableEffect(Unit) {
        vm.focusedOptions = { vm.discordPage?.let(vm::togglePin) ?: vm.toast("Open a server or chat first.") }
        onDispose { vm.focusedOptions = null }
    }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.userAgentString = DESKTOP_UA
                settings.mediaPlaybackRequiresUserGesture = false
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                webViewClient = object : WebViewClient() {
                    // The web app changes address without reloading, so each move to a channel or chat is noted.
                    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                        val page = url?.substringBefore('?')?.substringBefore('#') ?: return
                        if (!page.contains("discord.com/channels/") || Regex("/channels/@me/?$").containsMatchIn(page)) return
                        // The page title follows the address a moment later.
                        view.postDelayed({
                            val name = view.title.orEmpty().removePrefix("Discord | ").trim().ifEmpty { "Discord" }
                            vm.recordDiscord(DiscordLink(name, page))
                        }, 1500)
                    }
                }
                webChromeClient = WebChromeClient()
                isFocusable = true
                isFocusableInTouchMode = true
                loadUrl(vm.discordStart)
                requestFocus()
            }
        },
        onRelease = { it.destroy() },
    )
}
