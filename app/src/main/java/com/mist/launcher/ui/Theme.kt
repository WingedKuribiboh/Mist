package com.mist.launcher.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

object Palette {
    /** Dark mode: pure black menus (the launcher's old "OLED" look, now just dark mode). Light mode
     * inverts it: white in place of black, a light gray card in place of the dark one. */
    var oled by mutableStateOf(true)

    val bg: Color get() = Color(if (oled) 0xFF000000 else 0xFFFFFFFF)
    val bgTop: Color get() = Color(if (oled) 0xFF000000 else 0xFFFFFFFF)
    val panel: Color get() = Color(if (oled) 0xFF000000 else 0xFFFFFFFF)
    val card: Color get() = Color(if (oled) 0xFF101317 else 0xFFE4E7EB)
    var accentColor by mutableStateOf(com.mist.launcher.data.AccentColor.BLUE)

    val accent: Color get() = Color(accentColor.light)
    val accentDeep: Color get() = Color(accentColor.deep)
    val text: Color get() = Color(if (oled) 0xFFE8EEF3 else 0xFF14181D)
    val dim: Color get() = Color(if (oled) 0xFF8F98A0 else 0xFF5B6570)
    /** The floating chip/pill background behind status text, hints and small badges over the general
     * backdrop: dark in dark mode, light in light mode — always readable under [text] drawn on it. */
    val pill: Color get() = if (oled) Color.Black.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.82f)
    /** The same, fainter: a whole panel tinted rather than one small chip (Guided Setup's own sidebar). */
    val pillFaint: Color get() = if (oled) Color.Black.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.55f)
    /** Destructive actions: uninstalling, deleting a file. */
    val danger = Color(0xFFE5484D)
}

@Composable
fun MistTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = (if (Palette.oled) darkColorScheme() else lightColorScheme()).copy(
        primary = Palette.accent, background = Palette.bg, surface = Palette.panel,
        onBackground = Palette.text, onSurface = Palette.text,
    ),
    content = content,
)
