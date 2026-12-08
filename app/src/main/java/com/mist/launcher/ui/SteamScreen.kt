package com.mist.launcher.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.mist.launcher.MainViewModel
import com.mist.launcher.data.SteamAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private fun qrBitmap(text: String): Bitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 1))
    val pixels = IntArray(matrix.width * matrix.height) { i -> if (matrix.get(i % matrix.width, i / matrix.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
}

/** Steam sign-in as a native screen: a QR code to approve in the Steam mobile app, no browser involved. */
@Composable
fun SteamWeb(vm: MainViewModel) {
    var qr by remember { mutableStateOf<Bitmap?>(null) }
    var status by remember { mutableStateOf("Getting a sign-in code from Steam…") }
    LaunchedEffect(Unit) {
        while (true) {
            val session = runCatching { withContext(Dispatchers.IO) { SteamAuth.begin() } }.getOrNull()
            if (session == null) {
                status = "Couldn't reach Steam. Check the connection; trying again…"
                delay(4_000)
                continue
            }
            qr = qrBitmap(session.challengeUrl)
            status = "Waiting for you to approve it on your phone…"
            // A code only lives a few minutes, so a fresh one is made when it runs out.
            val until = System.currentTimeMillis() + 150_000
            while (System.currentTimeMillis() < until) {
                delay(session.intervalMs)
                val tokens = runCatching { withContext(Dispatchers.IO) { SteamAuth.poll(session) } }.getOrNull()
                if (tokens != null) {
                    status = "Approved. Reading your library…"
                    vm.steamSignedIn(tokens)
                    return@LaunchedEffect
                }
            }
        }
    }
    Row(
        Modifier.fillMaxSize().padding(horizontal = Dimens.margin * 2), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(36.dp, Alignment.CenterHorizontally),
    ) {
        Box(Modifier.size(210.dp).clip(RoundedCornerShape(14.dp)).background(Color.White).padding(10.dp), contentAlignment = Alignment.Center) {
            qr?.let { Image(it.asImageBitmap(), "Steam sign-in code", Modifier.fillMaxSize(), contentScale = ContentScale.Fit, filterQuality = FilterQuality.None) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Sign in to Steam", color = Palette.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("1  Open the Steam app on your phone.", color = Palette.text, fontSize = 14.sp)
            Text("2  Tap the Steam Guard tab, then Scan a QR code.", color = Palette.text, fontSize = 14.sp)
            Text("3  Scan this code and approve the sign-in.", color = Palette.text, fontSize = 14.sp)
            Text(status, Modifier.padding(top = 10.dp), color = Palette.accent, fontSize = 13.sp)
            Text("Your password never goes through Mist. B cancels.", color = Palette.dim, fontSize = 12.sp)
        }
    }
}
