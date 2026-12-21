package com.mist.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.mist.launcher.data.LogoFont
import com.mist.launcher.data.Platform

private fun system(name: String, style: Int = Typeface.NORMAL) = FontFamily(Typeface.create(name, style))

private val heavy by lazy { system("sans-serif-black") }
private val heavyItalic by lazy { system("sans-serif-black", Typeface.ITALIC) }
private val medium by lazy { system("sans-serif-medium") }
private val condensed by lazy { system("sans-serif-condensed") }

fun LogoFont.textStyle(): TextStyle = when (this) {
    LogoFont.PLAIN -> TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium)
    LogoFont.BLOCK -> TextStyle(fontFamily = heavy, fontWeight = FontWeight.Black, letterSpacing = 0.5.sp)
    LogoFont.BLOCK_ITALIC -> TextStyle(fontFamily = heavyItalic, fontWeight = FontWeight.Black, letterSpacing = 0.3.sp)
    LogoFont.WIDE -> TextStyle(fontFamily = medium, fontWeight = FontWeight.Medium, letterSpacing = 2.5.sp)
    LogoFont.ROUND -> TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)
    LogoFont.CONDENSED -> TextStyle(fontFamily = condensed, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp)
    LogoFont.RETRO -> TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
}

/** White console logos shipped in assets/logos, by platform id; null when a platform has none. */
object PlatformLogos {
    private val cache = HashMap<String, Bitmap?>()

    fun load(context: Context, id: String, white: Boolean = false): Bitmap? = synchronized(cache) {
        cache.getOrPut(if (white) "w:$id" else id) {
            runCatching {
                val bytes = context.assets.open((if (white) "logos_white/" else "logos/") + "$id.png").use { it.readBytes() }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 560) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
        }
    }
}

/** Logos are colored everywhere except PSP, PS3 and Steam, whose black logos vanish on their dark tiles. */
fun usesWhiteLogo(vararg names: String): Boolean {
    val key = names.joinToString("") { it.lowercase().filter { c -> c.isLetterOrDigit() } }
    return listOf("psp", "playstationportable", "playstation3", "ps3", "steam").any { key.contains(it) }
}

/** Logos in assets/platforms, found by the platform's name however a server spells it. */
object PlatformNameLogos {
    private val vendors = setOf("nintendo", "sony", "sega", "microsoft", "nec", "snk", "magnavox", "mattel", "commodore", "sinclair", "fujitsu", "sharp")
    private val aliases = mapOf(
        "playstationportable" to "psp", "playstationvita" to "psvita", "psvita" to "psvita", "segamegadrive" to "megadrive",
        "supernintendo" to "supernintendoentertainmentsystem", "snes" to "supernintendoentertainmentsystem",
        "nes" to "nintendoentertainmentsystem", "pcengine" to "pcengine", "turbografx16" to "turbografx16",
        "windows" to "windows", "pcmicrosoftwindows" to "windows", "pc" to "windows", "dos" to "msdos", "mac" to "macos",
    )
    private val indexes = HashMap<String, Map<String, String>>()
    private val cache = HashMap<String, Bitmap?>()

    fun norm(s: String) = s.lowercase().replace("&", "and").filter { it.isLetterOrDigit() }

    private fun stripVendor(words: List<String>) = if (words.size > 1 && words.first() in vendors) words.drop(1) else words

    private fun keys(name: String): List<String> {
        val words = name.lowercase().replace(Regex("[^a-z0-9 ]"), " ").split(' ').filter { it.isNotEmpty() }
        return listOf(words.joinToString(""), stripVendor(words).joinToString("")).distinct()
    }

    private fun index(context: Context, dir: String): Map<String, String> = indexes[dir] ?: run {
        val map = HashMap<String, String>()
        context.assets.list(dir).orEmpty().forEach { file ->
            val stem = file.removeSuffix(".png")
            keys(stem).forEach { map.putIfAbsent(it, file) }
        }
        map
    }.also { indexes[dir] = it }

    fun find(context: Context, white: Boolean, vararg names: String): Bitmap? = synchronized(this) {
        val dir = if (white) "platforms_white" else "platforms"
        val idx = index(context, dir)
        val candidates = names.flatMap { n ->
            val parts = n.split('/', '(').map { it.trim(' ', ')') }.filter { it.isNotEmpty() }
            (listOf(n) + parts).flatMap { keys(it) }
        }.flatMap { k -> listOfNotNull(k, aliases[k]) }
        val file = candidates.firstNotNullOfOrNull { idx[it] } ?: return null
        cache.getOrPut("$dir/$file") {
            runCatching {
                val bytes = context.assets.open("$dir/$file").use { it.readBytes() }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 560) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
        }
    }
}

@Composable
fun rememberLogoByName(white: Boolean, vararg names: String): Bitmap? {
    val context = LocalContext.current.applicationContext
    return remember(names.toList(), white) { PlatformNameLogos.find(context, white, *names) }
}

@Composable
fun rememberPlatformLogo(id: String, white: Boolean = false): Bitmap? {
    val context = LocalContext.current.applicationContext
    return remember(id, white) { PlatformLogos.load(context, id, white) }
}

/** A platform's logo when there is one, otherwise its name in lettering inspired by the original. */
@Composable
fun WordmarkText(
    platform: Platform,
    color: Color,
    size: TextUnit,
    modifier: Modifier = Modifier,
    short: Boolean = false,
    onDark: Boolean = false,
) {
    // Mist's own small logo set first; the much larger one built for the Store's own platform
    // names next, for a platform that only has that. Both are always asked, so Compose always
    // sees the same shape of calls here; only the plain Kotlin choice between them is conditional.
    val byId = rememberPlatformLogo(platform.id, onDark)
    val byName = rememberLogoByName(onDark, platform.name)
    val logo = if (short) null else (byId ?: byName)
    if (logo != null) {
        val h = (size.value * 1.3f).dp
        Box(modifier, contentAlignment = Alignment.CenterStart) {
            Image(
                logo.asImageBitmap(), platform.name, Modifier.height(h).widthIn(max = h * 4f),
                contentScale = ContentScale.Fit, alignment = Alignment.CenterStart,
            )
        }
    } else {
        Text(
            if (short) platform.short else platform.display,
            modifier,
            color = color,
            fontSize = size,
            style = LogoFont.of(platform.font).textStyle().copy(lineHeight = 24.sp),
            maxLines = 1,
        )
    }
}
