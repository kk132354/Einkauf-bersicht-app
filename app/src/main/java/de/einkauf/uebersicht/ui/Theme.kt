package de.einkauf.uebersicht.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import de.einkauf.uebersicht.core.ThemeMode

private val Light = lightColorScheme(
    primary = Color(0xFF3F51B5), onPrimary = Color.White, primaryContainer = Color(0xFFE3E7FF), onPrimaryContainer = Color(0xFF0E1B6B),
    secondary = Color(0xFF5B6478), secondaryContainer = Color(0xFFE6E9F2),
    background = Color(0xFFFAFAFC), surface = Color(0xFFFFFFFF), surfaceVariant = Color(0xFFF0F1F6), onSurface = Color(0xFF1B1C20), onSurfaceVariant = Color(0xFF5A5D68),
    outline = Color(0xFFC9CCD6), error = Color(0xFFB3261E),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFB7C0FF), onPrimary = Color(0xFF1A2678), primaryContainer = Color(0xFF2E3A93), onPrimaryContainer = Color(0xFFE0E4FF),
    secondary = Color(0xFFC0C6DC), secondaryContainer = Color(0xFF343A4D),
    background = Color(0xFF121317), surface = Color(0xFF1A1B20), surfaceVariant = Color(0xFF26282F), onSurface = Color(0xFFE4E2E9), onSurfaceVariant = Color(0xFFC6C6D0),
    outline = Color(0xFF45474F), error = Color(0xFFFFB4AB),
)

@Composable
fun EinkaufTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.LIGHT -> false; ThemeMode.DARK -> true; ThemeMode.SYSTEM -> isSystemInDarkTheme() }
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}

/** Statusfarben (zusätzlich zu Symbol und Text, nie als einziges Merkmal). */
object StatusColors {
    val ok = Color(0xFF2E7D32)
    val warn = Color(0xFFB26A00)
    val bad = Color(0xFFC62828)
    val info = Color(0xFF3F51B5)
    val neutral = Color(0xFF6B7280)
}
