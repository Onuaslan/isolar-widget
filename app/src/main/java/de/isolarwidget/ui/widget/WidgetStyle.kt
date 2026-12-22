package de.isolarwidget.ui.widget

import android.content.Context
import android.content.res.Configuration
import androidx.compose.ui.graphics.Color
import androidx.glance.unit.ColorProvider
import de.isolarwidget.R
import de.isolarwidget.settings.Accent
import de.isolarwidget.settings.Settings
import de.isolarwidget.settings.ThemeMode

/** Akzentfarben als Verlaufs-Stopps (einfarbige doppelt, damit Verläufe immer gehen). */
fun Accent.colors(): IntArray = when (this) {
    Accent.VERLAUF -> WidgetGraphics.GRADIENT
    Accent.TUERKIS -> intArrayOf(0xFF6FD6B8.toInt(), 0xFF6FD6B8.toInt())
    Accent.SONNE -> intArrayOf(0xFFF4C95D.toInt(), 0xFFF4C95D.toInt())
    Accent.ORANGE -> intArrayOf(0xFFF07F4F.toInt(), 0xFFF07F4F.toInt())
    Accent.BLAULILA -> intArrayOf(0xFF7AA7FF.toInt(), 0xFFB48CFF.toInt())
}

fun Settings.isDark(context: Context): Boolean = when (theme) {
    ThemeMode.DUNKEL -> true
    ThemeMode.HELL -> false
    ThemeMode.SYSTEM -> (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
}

/** Farben der Widgets für Dunkel (Petrol, Standard) und Hell. Layout und Größen sind in beiden gleich. */
data class WidgetStyle(
    val dark: Boolean,
    val bg: Int,
    val title: ColorProvider, val label: ColorProvider, val value: ColorProvider,
    val stale: ColorProvider, val offline: ColorProvider, val live: ColorProvider,
    val pillBg: ColorProvider,
    val orange: Int, val turquoise: Int,
    val graphCard: Int, val graphDash: Int, val graphLabel: Int,
    val ringTrack: Int, val ringText: Int, val housing: Int, val refresh: Int, val refreshActive: Int,
    val accent: IntArray,
) {
    companion object {
        fun of(context: Context, s: Settings): WidgetStyle = if (s.isDark(context)) WidgetStyle(
            dark = true, bg = R.drawable.widget_bg,
            title = ColorProvider(Color(0xFFEEF3F3)), label = ColorProvider(Color(0xFF9FADB0)), value = ColorProvider(Color(0xFFEEF3F3)),
            stale = ColorProvider(Color(0xFFF4C95D)), offline = ColorProvider(Color(0xFFF07F4F)), live = ColorProvider(Color(0xFF86D8C3)),
            pillBg = ColorProvider(Color(0xFF16201F)),
            orange = WidgetGraphics.ORANGE, turquoise = WidgetGraphics.TURQUOISE,
            graphCard = 0xFF222E32.toInt(), graphDash = 0xFF3B4A4E.toInt(), graphLabel = 0xFF8B989B.toInt(),
            ringTrack = 0xFF33403F.toInt(), ringText = 0xFFEEF3F3.toInt(), housing = 0xFF141C1E.toInt(),
            refresh = 0xFF9FADB0.toInt(), refreshActive = 0xFFE0E8E9.toInt(),
            accent = s.accent.colors(),
        ) else WidgetStyle(
            dark = false, bg = R.drawable.widget_bg_light,
            title = ColorProvider(Color(0xFF17262A)), label = ColorProvider(Color(0xFF5F6E72)), value = ColorProvider(Color(0xFF17262A)),
            stale = ColorProvider(Color(0xFFB07A00)), offline = ColorProvider(Color(0xFFD25A26)), live = ColorProvider(Color(0xFF1F7F69)),
            pillBg = ColorProvider(Color(0xFFE3ECEA)),
            orange = 0xFFE8892B.toInt(), turquoise = 0xFF2FA58A.toInt(),
            graphCard = 0xFFF1F5F4.toInt(), graphDash = 0xFFC5D0CE.toInt(), graphLabel = 0xFF5F6E72.toInt(),
            ringTrack = 0xFFD8E1DF.toInt(), ringText = 0xFF17262A.toInt(), housing = 0xFF2A3437.toInt(),
            refresh = 0xFF8A979A.toInt(), refreshActive = 0xFF2FA58A.toInt(),
            accent = s.accent.colors(),
        )
    }
}
