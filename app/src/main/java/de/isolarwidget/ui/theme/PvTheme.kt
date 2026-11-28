package de.isolarwidget.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/** Farben im Stil von „WP Control“: dunkles Petrol, Verlauf türkis → gelb → orange. */
object Pv {
    val BgTop = Color(0xFF25393E)
    val BgMid = Color(0xFF1A2427)
    val BgBottom = Color(0xFF121A1D)
    val Card = Color(0xFF1F292D)
    val CardBorder = Color(0xFF2B373B)
    val Tile = Color(0xFF263237)
    val TileInHero = Color(0x33000000)
    val Button = Color(0xFF35403F)
    val Text = Color(0xFFEEF3F3)
    val Sub = Color(0xFF9FADB0)
    val Turquoise = Color(0xFF86D8C3)
    val Yellow = Color(0xFFF4C45C)
    val Orange = Color(0xFFF4A24C)
    val Salmon = Color(0xFFF08B74)
    val OnGradient = Color(0xFF14201F)

    val GradStart = Color(0xFF7FD6C2)
    val GradMid = Color(0xFFF4C45C)
    val GradEnd = Color(0xFFEE7448)

    val gradient: Brush get() = Brush.linearGradient(listOf(GradStart, GradMid, GradEnd))
    val background: Brush get() = Brush.verticalGradient(listOf(BgTop, BgMid, BgBottom))
    val hero: Brush get() = Brush.linearGradient(listOf(Color(0xFF2F4548), Color(0xFF2C3A3C), Color(0xFF3D3431)))
}

private val scheme = darkColorScheme(
    primary = Pv.Turquoise,
    onPrimary = Pv.OnGradient,
    secondary = Pv.Orange,
    background = Pv.BgBottom,
    surface = Pv.Card,
    surfaceVariant = Pv.Tile,
    onSurface = Pv.Text,
    onSurfaceVariant = Pv.Sub,
    outline = Pv.CardBorder,
    error = Pv.Salmon,
)

@Composable
fun PvTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, content = content)
