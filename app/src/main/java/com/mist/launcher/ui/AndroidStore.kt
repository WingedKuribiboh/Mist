package com.mist.launcher.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.mist.launcher.MainViewModel
import com.mist.launcher.data.Obtainium
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

private const val COLUMNS = 4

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

/** Apps from Obtainium lists. A opens an installed app, otherwise hands it to Obtainium. */
@Composable
fun AndroidStore(vm: MainViewModel, back: () -> Unit) {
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
    val own = mine.orEmpty().filter { it.id !in inPack }

    fun installed(entry: Obtainium.Entry) = context.packageManager.getLaunchIntentForPackage(entry.id) != null
    fun manage(entry: Obtainium.Entry) {
        val error = when {
            !hasObtainium -> {
                vm.confirm("Obtainium installs these apps, and it is not installed. Open its download page?", "Open") {
                    vm.openUrl(Obtainium.DOWNLOAD_PAGE)?.let(vm::toast)
                }
                null
            }
            entry.id in tracked -> vm.openPackage(Obtainium.PACKAGE)
            else -> vm.start(Intent(Intent.ACTION_VIEW, entry.addLink()).setPackage(Obtainium.PACKAGE))
        }
        error?.let(vm::toast)
    }

    val sections = listOf("Joey's emulation pack" to pack, "Also in your Obtainium" to own).filter { it.second.isNotEmpty() }
    val keys = sections.flatMap { (_, apps) -> apps.map { "s:a:${it.id}" } }
    val target = vm.focusedKey?.takeIf { it in keys || it == "s:back" || it == "s:mine" } ?: keys.firstOrNull()

    LazyColumn(
        Modifier.fillMaxSize().edgeFade(40.dp, 56.dp),
        contentPadding = PaddingValues(start = Dimens.margin, end = Dimens.margin, top = 46.dp, bottom = 80.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item("header") {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Android apps", color = Palette.text, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    Text(
                        when {
                            !hasObtainium -> "Obtainium is needed to install these."
                            !asked -> "Reading your Obtainium…"
                            wanted && mine == null -> "Root was refused: allow Mist in Magisk's Superuser tab."
                            !wanted -> "\"Show my apps\" adds your own list; Magisk will ask to allow Mist."
                            else -> "Installed and updated through Obtainium. Y manages an app there."
                        },
                        color = Palette.text.copy(alpha = 0.7f), fontSize = 12.sp,
                    )
                }
                if (hasObtainium && mine == null) {
                    PillButton(vm, "s:mine", false, "Show my apps", modifier = Modifier.padding(end = 8.dp)) {
                        // Pressing again after a refusal asks again.
                        if (wanted) wanted = false
                        wanted = true
                    }
                }
                PillButton(vm, "s:back", false, "Store") { back() }
            }
        }
        sections.forEach { (title, apps) ->
            item(title) { Text(title, color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
            apps.chunked(COLUMNS).forEach { row ->
                item(row.first().id + title) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { entry ->
                            val here = installed(entry)
                            val icon = rememberAppIcon(entry, here)
                            val key = "s:a:${entry.id}"
                            ScreenFocusable(
                                vm, key, key == target,
                                onClick = { if (here) vm.openPackage(entry.id)?.let(vm::toast) else manage(entry) },
                                options = { manage(entry) },
                                modifier = Modifier.weight(1f).height(64.dp).revealRoom(vertical = 56.dp),
                                grow = 1.04f,
                            ) {
                                Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(Palette.panel),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (icon != null) Image(icon.asImageBitmap(), null, Modifier.fillMaxSize())
                                        else Text(entry.name.take(1), color = Palette.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                    }
                                    Column(Modifier.padding(start = 10.dp)) {
                                        Text(entry.name, color = Palette.text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            when {
                                                here -> "Installed"
                                                entry.id in tracked -> "In Obtainium"
                                                else -> "Get"
                                            },
                                            color = if (here) Palette.accent else Palette.dim, fontSize = 11.sp,
                                        )
                                    }
                                }
                            }
                        }
                        // Empty places keep a short last row's cards the same width.
                        repeat(COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}
