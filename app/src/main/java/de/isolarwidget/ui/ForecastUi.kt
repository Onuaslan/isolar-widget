package de.isolarwidget.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.data.forecast.SunOutlook
import de.isolarwidget.logic.DayForecast
import de.isolarwidget.logic.Strictness
import de.isolarwidget.logic.SunForecast
import de.isolarwidget.logic.SunLevel
import de.isolarwidget.logic.TodayYield
import de.isolarwidget.logic.WashNow
import de.isolarwidget.logic.YieldForecast
import de.isolarwidget.settings.Roof
import de.isolarwidget.settings.Settings
import de.isolarwidget.ui.theme.Pv
import de.isolarwidget.ui.widget.WidgetGraphics
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.TextStyle as DayStyle
import java.util.Locale
import kotlin.math.roundToInt

private fun levelColor(l: SunLevel): Color = when (l) {
    SunLevel.GUT -> if (Pv.palette.dark) Color(0xFF7FE0B4) else Color(0xFF2E9E6E)
    SunLevel.MITTEL -> Pv.Yellow
    SunLevel.WENIG -> Pv.Sub
}

@Composable
private fun WeatherIcon(level: SunLevel, size: Dp, icon: SunLevel = level) {
    val px = with(LocalDensity.current) { size.roundToPx() }
    val color = levelColor(level)
    val bmp = remember(icon, px, color) { WidgetGraphics.weather(icon.ordinal, px, color.toArgb()).asImageBitmap() }
    Image(bmp, contentDescription = null, modifier = Modifier.size(size))
}

@Composable
private fun ChanceRing(pct: Int, color: Color, size: Dp) {
    val px = with(LocalDensity.current) { size.roundToPx() }
    val track = Pv.Track.toArgb(); val text = Pv.Text.toArgb()
    val bmp = remember(pct, px, color, track, text) {
        WidgetGraphics.ring(pct.toDouble(), px, intArrayOf(color.toArgb()), track, text).asImageBitmap()
    }
    Image(bmp, contentDescription = "Wasch-Chance $pct Prozent", modifier = Modifier.size(size))
}

/**
 * Karte „Sonnen-Prognose“ auf der Startseite: Empfehlung, wie viel vom erwarteten Ertrag schon da ist,
 * und die nächsten 3 Tage. Ohne Standort ein Hinweis zum Einrichten.
 */
@Composable
fun SunForecastCard(outlook: SunOutlook, cfg: Settings, snap: PvSnapshot, onSetup: () -> Unit, modifier: Modifier = Modifier) {
    if (!cfg.forecast.enabled) return
    PvCard(modifier) {
        CardTitle("Sonnen-Prognose")
        Spacer(Modifier.height(10.dp))
        if (!cfg.forecast.hasLocation) {
            Text(
                "Damit die App sagen kann, ob sich Waschen heute lohnt, braucht sie einmal deinen ungefähren Standort.",
                style = TextStyle(color = Pv.Sub, fontSize = 14.sp),
            )
            Spacer(Modifier.height(10.dp))
            SoftButton("Standort festlegen", onClick = onSetup)
            return@PvCard
        }
        val rec = LocalDateTime.now().let { now ->
            SunForecast.recommend(outlook.days, now, WashNow.live(snap, now, System.currentTimeMillis()), cfg.forecast.strictness)
        }
        if (rec == null) {
            Text("Prognose wird geladen …", style = TextStyle(color = Pv.Sub, fontSize = 14.sp))
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (rec.chancePct != null) ChanceRing(rec.chancePct, levelColor(rec.level), 56.dp) else WeatherIcon(rec.level, 44.dp, if (rec.live) SunLevel.GUT else rec.level)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(rec.headline, style = TextStyle(color = levelColor(rec.level), fontSize = 21.sp, fontWeight = FontWeight.Bold))
                    Text(rec.sub, style = TextStyle(color = Pv.Sub, fontSize = 13.sp))
                    rec.detail?.let {
                        Text(it, style = TextStyle(color = rec.detailLevel?.let { l -> levelColor(l) } ?: Pv.Sub, fontSize = 13.sp))
                    }
                }
            }
        }
        val now = LocalDateTime.now()
        val today = outlook.days.firstOrNull { it.date == now.toLocalDate() }
        // Zählerstand nur, wenn er von heute ist (kurz nach Mitternacht steht im Cache noch der von gestern)
        val measuredAt = (snap.values?.measuredAtMs ?: snap.lastUpdatedEpochMs)
            ?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), ZoneId.systemDefault()) }
            ?.takeIf { it.toLocalDate() == now.toLocalDate() }
        val yieldKwh = snap.values?.dailyYieldKwh?.takeIf { measuredAt != null }
        val sun = today?.let { d ->
            val range = d.range; val hours = d.hourlyW
            when {
                range == null -> null
                yieldKwh == null || hours == null || measuredAt == null -> TodayYield(range, done = false)
                else -> YieldForecast.today(range, hours, yieldKwh, measuredAt)
            }
        }
        Spacer(Modifier.height(12.dp))
        if (sun != null) TodayYieldBlock(sun, yieldKwh, outlook)
        else if (outlook.factor == null) {
            Text(
                "Erwarteter Ertrag in kWh erscheint, sobald die App ein paar Tage deiner Anlage kennt.",
                style = TextStyle(color = Pv.Sub, fontSize = 13.sp),
            )
        }
        if (outlook.days.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                outlook.days.forEach { d ->
                    val isToday = d.date == now.toLocalDate()
                    DayTile(d, isToday, now, sun.takeIf { isToday }, live = rec?.live == true, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
        Text(
            when {
                outlook.days.any { it.range != null } -> "kWh = erwarteter Ertrag, darunter die Spanne aus mehreren Wettermodellen. Uhrzeit = Start der 2 sonnigsten Stunden mit Chance auf Sonne. "
                outlook.days.any { it.chancePct != null } -> "Uhrzeit = Start der 2 sonnigsten Stunden. Chance = an wie vielen ähnlichen Tagen es dann wirklich sonnig war. "
                else -> "Grobe Schätzung aus der Wettervorhersage. "
            } + "Wetterdaten: Open-Meteo.com (CC BY 4.0)",
            style = TextStyle(color = Pv.Sub.copy(alpha = 0.8f), fontSize = 11.sp), modifier = Modifier.padding(top = 10.dp),
        )
    }
}

/** Erwarteter Ertrag heute mit Spanne und Fortschritt, abends der fertige Ertrag im Vergleich zur Prognose vom Morgen. */
@Composable
private fun TodayYieldBlock(today: TodayYield, yieldKwh: Double?, outlook: SunOutlook) {
    val r = today.range
    val small = TextStyle(color = Pv.Sub, fontSize = 13.sp)
    val value = if (today.done) Format.number1(r.kwh) else "≈ ${r.kwh.roundToInt()}"
    Text("$value kWh heute", style = TextStyle(color = Pv.Text, fontSize = 21.sp, fontWeight = FontWeight.Bold))
    if (today.done) outlook.morning?.let { Text(YieldForecast.verdict(it, r.kwh), style = small) }
    else Text("zwischen ${r.low.roundToInt()} und ${r.high.roundToInt()} kWh" + if (r.uncertain) " · Wetter unsicher" else "", style = small)
    val frac = if (today.done) 1f else if (r.kwh > 0.05) ((yieldKwh ?: 0.0) / r.kwh).coerceIn(0.0, 1.0).toFloat() else 0f
    Spacer(Modifier.height(8.dp))
    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(5.dp)).background(Pv.Track)) {
        Box(Modifier.fillMaxWidth(frac).height(8.dp).clip(RoundedCornerShape(5.dp)).background(Pv.gradient))
    }
    if (!today.done && yieldKwh != null) Text("Ertrag bisher ${Format.number1(yieldKwh)} kWh", style = small, modifier = Modifier.padding(top = 4.dp))
    outlook.hits?.let { (hit, of) ->
        Text("Prognose traf an $hit der letzten $of Tage", style = small, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun DayTile(d: DayForecast, isToday: Boolean, now: LocalDateTime, today: TodayYield?, live: Boolean, modifier: Modifier) {
    val small = TextStyle(color = Pv.Sub, fontSize = 12.sp, textAlign = TextAlign.Center)
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(Pv.Tile).padding(vertical = 10.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val name = if (isToday) "Heute" else d.date.dayOfWeek.getDisplayName(DayStyle.SHORT, Locale.GERMANY).trimEnd('.')
        Text(name, style = TextStyle(color = Pv.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold))
        val done = today?.done == true
        val range = today?.range ?: d.range
        if (range != null) {
            Text(
                if (done) Format.number1(range.kwh) else "≈ ${range.kwh.roundToInt()}",
                style = TextStyle(color = Pv.Yellow, fontSize = 20.sp, fontWeight = FontWeight.Bold), modifier = Modifier.padding(top = 4.dp),
            )
            Text(if (done) "kWh" else "${YieldForecast.rangeText(range)} kWh", style = small)
            Spacer(Modifier.height(4.dp))
        }
        // Heute: bester Block ab jetzt, sonst bester Block des Tages
        val block = SunForecast.bestBlock(d, if (isToday) now.hour else 0)
        val pct = block?.chancePct ?: d.chancePct
        when {
            // Nach Sonnenuntergang zählt die Chance nur noch dunkle Stunden, das wäre immer 5 %
            done || (isToday && SunForecast.isOver(d, now)) -> Text("fertig", style = small)
            pct != null -> {
                val text = when {
                    block == null -> d.window
                    // Neben „Jetzt waschen“ (echte Produktion) kein „nicht waschen“ aus der Prognose
                    pct < SunForecast.MIN_CHANCE && live && isToday -> "laut Prognose"
                    pct < SunForecast.MIN_CHANCE -> "nicht waschen"
                    else -> "${block.startHour} Uhr"
                }
                val color = levelColor(SunForecast.levelOf(pct))
                if (range == null) Text("$pct %", style = TextStyle(color = color, fontSize = 22.sp, fontWeight = FontWeight.Bold), modifier = Modifier.padding(vertical = 4.dp))
                Text(if (range != null && pct >= SunForecast.MIN_CHANCE) "$text · $pct\u00A0%" else text, style = if (range != null) small.copy(color = color) else small)
            }
            else -> {
                WeatherIcon(d.level, 40.dp)
                Text(d.level.label, style = TextStyle(color = levelColor(d.level), fontSize = 13.sp, fontWeight = FontWeight.Bold))
            }
        }
    }
}

// ---------------- Einstellungen ----------------

@Composable
private fun Chips(options: List<String>, selected: Int, enabled: Boolean = true, onPick: (Int) -> Unit) {
    // Zeilen à 3, damit es auch im schmalen Hochformat passt
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        options.indices.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { i ->
                    val on = i == selected
                    Box(
                        Modifier.clip(RoundedCornerShape(12.dp))
                            .background(if (on && enabled) Pv.Yellow else Pv.Tile)
                            .clickable(enabled = enabled) { onPick(i) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(
                            options[i],
                            style = TextStyle(
                                color = when { on && enabled -> Pv.OnGradient; enabled -> Pv.Text; else -> Pv.Sub },
                                fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = TextStyle(color = Pv.Text, fontSize = 16.sp), modifier = Modifier.weight(1f))
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Pv.Turquoise, checkedThumbColor = Color.White),
        )
    }
}

@Composable
private fun Hint(text: String, top: Dp = 4.dp) =
    Text(text, style = TextStyle(color = Pv.Sub, fontSize = 13.sp), modifier = Modifier.padding(top = top))

/** Einstellungen der Sonnen-Prognose: Anzeige, Standort (gerundet), Dach optional, Strenge. */
@Composable
fun ForecastSettingsCard(
    cfg: Settings, update: ((Settings) -> Settings) -> Unit,
    onUsePhoneLocation: () -> Unit, locationMessage: String?,
) {
    val f = cfg.forecast
    PvCard {
        CardTitle("Sonnen-Prognose")
        Spacer(Modifier.height(6.dp))
        SwitchRow("Im Widget anzeigen", f.enabled) { v -> update { it.copy(forecast = it.forecast.copy(enabled = v)) } }
        HorizontalDivider(color = Pv.CardBorder)
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            Text("Standort", style = TextStyle(color = Pv.Text, fontSize = 16.sp), modifier = Modifier.weight(1f))
            Text(if (f.hasLocation) "ungefähr · gesetzt ✓" else "fehlt", style = TextStyle(color = if (f.hasLocation) Pv.Sub else Pv.Salmon, fontSize = 15.sp))
        }
        SoftButton("Standort vom Handy übernehmen", onClick = onUsePhoneLocation)
        locationMessage?.let { Text(it, style = TextStyle(color = Pv.Turquoise, fontSize = 13.sp), modifier = Modifier.padding(top = 6.dp)) }
        Hint("Nur grob gerundet (ca. 1 km), bleibt auf dem Handy und wird nur für die Wetterabfrage genutzt.", 6.dp)
    }
    PvCard {
        CardTitle("Dach (optional)")
        Text("Ausrichtung", style = TextStyle(color = Pv.Sub, fontSize = 14.sp), modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
        Chips(Roof.entries.map { it.label }, f.roof.ordinal, enabled = !f.autoLearn) { i ->
            update { it.copy(forecast = it.forecast.copy(roof = Roof.entries[i])) }
        }
        Text("Neigung", style = TextStyle(color = Pv.Sub, fontSize = 14.sp), modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
        val tilts = listOf(15, 30, 45)
        Chips(tilts.map { "$it°" }, tilts.indexOf(f.tilt), enabled = !f.autoLearn) { i ->
            update { it.copy(forecast = it.forecast.copy(tilt = tilts[i])) }
        }
        Spacer(Modifier.height(8.dp))
        HorizontalDivider(color = Pv.CardBorder)
        SwitchRow("Weiß ich nicht – automatisch lernen", f.autoLearn) { v -> update { it.copy(forecast = it.forecast.copy(autoLearn = v)) } }
        Hint("Die App vergleicht jeden Tag Prognose und echten Ertrag deiner Anlage und passt sich nach ca. 2 Wochen an.")
    }
    PvCard {
        CardTitle("Ab wann „lohnt sich“")
        Spacer(Modifier.height(10.dp))
        Chips(Strictness.entries.map { it.label }, f.strictness.ordinal) { i ->
            update { it.copy(forecast = it.forecast.copy(strictness = Strictness.entries[i])) }
        }
        Hint("„Streng“ empfiehlt Waschen nur bei sicher sonnigen Tagen (sinnvoll bei viel Hochnebel).", 8.dp)
    }
}
