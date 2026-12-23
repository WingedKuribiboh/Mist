package com.mist.launcher.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

object Palette {
    /** Pure black backgrounds for OLED screens. */
    var oled by mutableStateOf(false)

    val bg: Color get() = Color(if (oled) 0xFF000000 else 0xFF0E141B)
    val bgTop: Color get() = Color(if (oled) 0xFF000000 else 0xFF1B2838)
    val panel: Color get() = Color(if (oled) 0xFF000000 else 0xFF171D25)
    val card: Color get() = Color(if (oled) 0xFF101317 else 0xFF23303F)
    var accentColor by mutableStateOf(com.mist.launcher.data.AccentColor.BLUE)

    val accent: Color get() = Color(accentColor.light)
    val accentDeep: Color get() = Color(accentColor.deep)
    val text = Color(0xFFE8EEF3)
    val dim = Color(0xFF8F98A0)
    /** Destructive actions: uninstalling, deleting a file. */
    val danger = Color(0xFFE5484D)
}

@Composable
fun MistTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Palette.accent, background = Palette.bg, surface = Palette.panel,
        onBackground = Palette.text, onSurface = Palette.text,
    ),
    content = content,
)
