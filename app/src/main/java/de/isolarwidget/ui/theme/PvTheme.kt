package de.isolarwidget.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import de.isolarwidget.settings.Accent
import de.isolarwidget.settings.ThemeMode

/** Farbsatz der App. Dunkel = Stil von „WP Control“ (Standard), Hell = gleiche Aufteilung auf hellem Grund. */
data class PvPalette(
    val dark: Boolean,
    val bgTop: Color, val bgMid: Color, val bgBottom: Color,
    val card: Color, val cardBorder: Color, val tile: Color, val tileInHero: Color,
    val button: Color, val buttonBorder: Color, val text: Color, val sub: Color,
    val heroColors: List<Color>, val heroBorder: Color, val track: Color, val iconBox: Color, val refreshBg: Color,
)

val DarkPalette = PvPalette(
    dark = true,
    bgTop = Color(0xFF25393E), bgMid = Color(0xFF1A2427), bgBottom = Color(0xFF121A1D),
    card = Color(0xFF1F292D), cardBorder = Color(0xFF2B373B), tile = Color(0xFF263237), tileInHero = Color(0x33000000),
    button = Color(0xFF35403F), buttonBorder = Color(0xFF485457), text = Color(0xFFEEF3F3), sub = Color(0xFF9FADB0),
    heroColors = listOf(Color(0xFF2F4548), Color(0xFF2C3A3C), Color(0xFF3D3431)), heroBorder = Color(0xFF3A4A4E),
    track = Color(0xFF2D393D), iconBox = Color(0xFF2A373B), refreshBg = Color(0xFF4A5558),
)

val LightPalette = PvPalette(
    dark = false,
    bgTop = Color(0xFFE6F0EE), bgMid = Color(0xFFF2F6F5), bgBottom = Color(0xFFF7F9F8),
    card = Color(0xFFFFFFFF), cardBorder = Color(0xFFDCE5E3), tile = Color(0xFFEEF3F2), tileInHero = Color(0x14000000),
    button = Color(0xFFE6EEEC), buttonBorder = Color(0xFFCCD8D5), text = Color(0xFF17262A), sub = Color(0xFF5F6E72),
    heroColors = listOf(Color(0xFFE3F1EE), Color(0xFFF1F5F4), Color(0xFFF8EEE7)), heroBorder = Color(0xFFD5E0DD),
    track = Color(0xFFDCE5E3), iconBox = Color(0xFFE6EEEC), refreshBg = Color(0xFFDCE5E3),
)

/**
 * Farben im Stil von „WP Control“: dunkles Petrol, Verlauf türkis → gelb → orange.
 * Die Werte folgen dem gewählten Erscheinungsbild und der Akzentfarbe (Einstellungen).
 */
object Pv {
    var palette by mutableStateOf(DarkPalette)
    var accent by mutableStateOf(Accent.VERLAUF)

    val BgTop get() = palette.bgTop
    val BgMid get() = palette.bgMid
    val BgBottom get() = palette.bgBottom
    val Card get() = palette.card
    val CardBorder get() = palette.cardBorder
    val Tile get() = palette.tile
    val TileInHero get() = palette.tileInHero
    val Button get() = palette.button
    val ButtonBorder get() = palette.buttonBorder
    val Text get() = palette.text
    val Sub get() = palette.sub
    val Track get() = palette.track
    val IconBox get() = palette.iconBox
    val RefreshBg get() = palette.refreshBg
    val HeroBorder get() = palette.heroBorder

    // Feste Kennfarben: Erzeugung orange, Verbrauch türkis (auch im hellen Design, etwas kräftiger)
    val Turquoise get() = if (palette.dark) Color(0xFF86D8C3) else Color(0xFF2FA58A)
    val Yellow get() = if (palette.dark) Color(0xFFF4C45C) else Color(0xFFC99A1E)
    val Orange get() = if (palette.dark) Color(0xFFF4A24C) else Color(0xFFE8892B)
    val Salmon get() = if (palette.dark) Color(0xFFF08B74) else Color(0xFFD9603F)
    val Green get() = if (palette.dark) Color(0xFF4FD27A) else Color(0xFF2E9E55)
    val OnGradient = Color(0xFF14201F)

    /** Akzent: färbt „Ertrag heute“, Balken, Ringe, Akku-Balken und Hauptknöpfe. */
    val accentColors: List<Color> get() = when (accent) {
        Accent.VERLAUF -> listOf(Color(0xFF7FD6C2), Color(0xFFF4C45C), Color(0xFFEE7448))
        Accent.TUERKIS -> listOf(Color(0xFF6FD6B8), Color(0xFF6FD6B8))
        Accent.SONNE -> listOf(Color(0xFFF4C95D), Color(0xFFF4C95D))
        Accent.ORANGE -> listOf(Color(0xFFF07F4F), Color(0xFFF07F4F))
        Accent.BLAULILA -> listOf(Color(0xFF7AA7FF), Color(0xFFB48CFF))
    }

    // Logo und Startanimation bleiben immer im WP-Control-Verlauf
    val GradStart = Color(0xFF7FD6C2)
    val GradMid = Color(0xFFF4C45C)
    val GradEnd = Color(0xFFEE7448)

    val gradient: Brush get() = Brush.linearGradient(accentColors)
    val accentVertical: Brush get() = Brush.verticalGradient(accentColors.reversed())
    val logoGradient: Brush get() = Brush.linearGradient(listOf(GradStart, GradMid, GradEnd))
    val background: Brush get() = Brush.verticalGradient(listOf(BgTop, BgMid, BgBottom))
    val hero: Brush get() = Brush.linearGradient(palette.heroColors)
}

@Composable
fun PvTheme(mode: ThemeMode = ThemeMode.DUNKEL, accent: Accent = Accent.VERLAUF, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.DUNKEL -> true
        ThemeMode.HELL -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val palette = if (dark) DarkPalette else LightPalette
    SideEffect { Pv.palette = palette; Pv.accent = accent }
    Pv.palette = palette
    Pv.accent = accent
    val scheme = if (dark) darkColorScheme(
        primary = Color(0xFF86D8C3), onPrimary = Pv.OnGradient, secondary = Color(0xFFF4A24C),
        background = palette.bgBottom, surface = palette.card, surfaceVariant = palette.tile,
        onSurface = palette.text, onSurfaceVariant = palette.sub, outline = palette.cardBorder, error = Color(0xFFF08B74),
    ) else lightColorScheme(
        primary = Color(0xFF2FA58A), onPrimary = Color.White, secondary = Color(0xFFE8892B),
        background = palette.bgBottom, surface = palette.card, surfaceVariant = palette.tile,
        onSurface = palette.text, onSurfaceVariant = palette.sub, outline = palette.cardBorder, error = Color(0xFFD9603F),
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
