package app.clay.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.clay.AppSettings

@Immutable
data class Palette(
    val dark: Boolean,
    val background: Color,
    val sidebar: Color,
    val userBubble: Color,
    val composer: Color,
    val border: Color,
    val code: Color,
    val accent: Color,
    val text: Color,
    val text2: Color,
    val text3: Color,
    val divider: Color,
)

private val Light = Palette(
    dark = false,
    background = Color(0xFFFAF9F6), sidebar = Color(0xFFF4F3EF), userBubble = Color(0xFFF0EEE9),
    composer = Color(0xFFFFFFFF), border = Color(0xFFE7E5DF), code = Color(0xFFF4F3EF),
    accent = Color(0xFFC96442), text = Color(0xFF1A1A19), text2 = Color(0xFF7A786F), text3 = Color(0xFFA9A79F),
    divider = Color(0xFFEAE8E2),
)

private val Dark = Palette(
    dark = true,
    background = Color(0xFF1C1C1B), sidebar = Color(0xFF161615), userBubble = Color(0xFF2C2C2A),
    composer = Color(0xFF262625), border = Color(0xFF353533), code = Color(0xFF141413),
    accent = Color(0xFFD97757), text = Color(0xFFEDECE8), text2 = Color(0xFF8F8D86), text3 = Color(0xFF62615C),
    divider = Color(0xFF2E2E2C),
)

val LocalPalette = staticCompositionLocalOf { Dark }

/** Shortcut: C.accent, C.text … */
val C: Palette
    @Composable @ReadOnlyComposable get() = LocalPalette.current

/** Chat themes: Clay (default) and Love (pink). */
data class ChatTheme(val key: String, val label: String, val accent: Color, val bubble: Color, val gradient: List<Color>?)

@Composable
fun chatTheme(key: String): ChatTheme {
    val p = C
    return if (key == "love") ChatTheme(
        "love", "Love",
        accent = if (p.dark) Color(0xFFFF6B9D) else Color(0xFFF0457F),
        bubble = if (p.dark) Color(0xFF4A2335) else Color(0xFFFFD6E4),
        gradient = if (p.dark) listOf(Color(0xFF2A1520), Color(0xFF1C1C1B)) else listOf(Color(0xFFFFEEF4), Color(0xFFFFF8FA)),
    ) else ChatTheme("clay", "Clay", p.accent, p.userBubble, null)
}

val Serif = FontFamily.Serif

@Composable
fun ClayTheme(content: @Composable () -> Unit) {
    val dark = when (AppSettings.appearance) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    val p = if (dark) Dark else Light
    val scheme = if (dark) darkColorScheme(
        primary = p.accent, background = p.background, surface = p.composer, onSurface = p.text, onBackground = p.text,
        surfaceVariant = p.composer, outline = p.border,
    ) else lightColorScheme(
        primary = p.accent, background = p.background, surface = p.composer, onSurface = p.text, onBackground = p.text,
        surfaceVariant = p.composer, outline = p.border,
    )
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(
            colorScheme = scheme,
            typography = MaterialTheme.typography.copy(
                bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, color = p.text),
                titleLarge = TextStyle(fontFamily = Serif, fontSize = 26.sp, fontWeight = FontWeight.Normal, color = p.text),
            ),
            content = content,
        )
    }
}
