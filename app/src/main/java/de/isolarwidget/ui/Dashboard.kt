package de.isolarwidget.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.isolarwidget.data.cache.DayCurve
import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.data.cache.PvValues
import de.isolarwidget.ui.theme.Pv
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs

// ---------------- Kopf ----------------

@Composable
fun AppHeader(snap: PvSnapshot, plantName: String?, staleMin: Int = 45, offlineMin: Int = 180) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(54.dp).clip(RoundedCornerShape(16.dp)).background(Pv.IconBox),
            contentAlignment = Alignment.Center,
        ) { Canvas(Modifier.size(38.dp)) { drawSunLogo() } }
        Spacer(Modifier.width(14.dp))
        Column {
            Text("PV Control", style = TextStyle(color = Pv.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold))
            val fresh = de.isolarwidget.logic.FreshnessCalc.of(snap.lastUpdatedEpochMs, System.currentTimeMillis(), staleMin, offlineMin)
            val t = Format.time(snap.lastUpdatedEpochMs)
            val (stand, color) = when {
                snap.syncing -> "aktualisiere…" to Pv.Sub
                fresh == de.isolarwidget.logic.Freshness.OFFLINE -> "⚠ Stand $t · offline" to Pv.Salmon
                fresh == de.isolarwidget.logic.Freshness.ALT -> "Stand $t · alt" to Pv.Yellow
                else -> Format.stand(snap) to if (snap.values?.fromHome == true) Pv.Turquoise else Pv.Sub
            }
            val style = TextStyle(color = color, fontSize = 15.sp)
            val name = plantName ?: "Mein Zuhause"
            BoxWithConstraints {
                val measurer = rememberTextMeasurer()
                val oneLine = "$name · $stand"
                // Die Uhrzeit muss immer ganz zu sehen sein: Passt sie nicht neben den Namen, bekommt sie eine eigene Zeile
                if (measurer.width(oneLine, style) <= constraints.maxWidth) Text(oneLine, style = style, maxLines = 1)
                else Column { FitText(name, style); FitText(stand, style) }
            }
        }
    }
}

// ---------------- „Gerade“-Karte ----------------

private enum class Mode(val label: String, val color: Color, val sun: Boolean) {
    FEED_IN("Speist ein", Pv.Orange, true),
    PRODUCING("Erzeugt Strom", Pv.Orange, true),
    BATTERY("Akku versorgt", Pv.Salmon, false),
    GRID("Bezieht Strom", Pv.Turquoise, false),
    UNKNOWN("Keine Daten", Pv.Sub, false),
}

private fun PvValues?.mode(): Mode {
    if (this == null) return Mode.UNKNOWN
    val pv = pvPowerW ?: 0.0
    val grid = gridPowerW
    val bat = batteryPowerW ?: 0.0
    return when {
        pv > 50 && grid != null && grid < -50 -> Mode.FEED_IN
        pv > 50 -> Mode.PRODUCING
        bat < -50 -> Mode.BATTERY
        else -> Mode.GRID
    }
}

@Composable
fun HeroCard(snap: PvSnapshot, onRefresh: () -> Unit) {
    val v = snap.values
    val mode = v.mode()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(30.dp)).background(Pv.hero)
            .border(1.dp, Pv.HeroBorder, RoundedCornerShape(30.dp)).padding(20.dp),
    ) {
        Text("Gerade", style = TextStyle(color = Pv.Sub, fontSize = 15.sp))
        Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(30.dp)) { if (mode.sun) drawSunIcon(mode.color) else drawDot(mode.color) }
            Spacer(Modifier.width(12.dp))
            FitText(
                mode.label, TextStyle(color = Pv.Text, fontSize = 34.sp, fontWeight = FontWeight.Bold),
                Modifier.weight(1f).padding(end = 8.dp),
            )
            Box(
                Modifier.size(52.dp).clip(CircleShape).background(Pv.RefreshBg).clickable(onClick = onRefresh),
                contentAlignment = Alignment.Center,
            ) { Canvas(Modifier.size(24.dp)) { drawRefresh(if (snap.syncing) Pv.Sub else Pv.Text) } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            val (pvNum, pvUnit) = powerParts(v?.pvPowerW)
            val (loadNum, loadUnit) = powerParts(v?.loadPowerW)
            val live = "Live".takeIf { v?.fromHome == true }
            ValueTile("☀ PV", Pv.Yellow, pvNum, pvUnit, live)
            ValueTile("⌂ Haus", Pv.Turquoise, loadNum, loadUnit, v.calculatedNote() ?: live)
            ValueTile("▮ Akku", Pv.Salmon, v?.batterySocPct?.let { String.format(Locale.GERMANY, "%.0f", it) } ?: "–", "%", live)
        }
    }
}

/** Hinweis unter Haus und Netz, wenn sie aus Live-Werten des Wechselrichters berechnet sind; sonst null. */
private fun PvValues?.calculatedNote(): String? = "Live, berechnet".takeIf { this?.fromHome == true && gridCalculated }

@Composable
private fun LiveNote(text: String?) {
    if (text == null) return
    // Feste Zeilenhöhe: Auch wenn ein langer Text schrumpft, bleiben die Kacheln gleich hoch
    Box(Modifier.height(with(LocalDensity.current) { 16.sp.toDp() }), contentAlignment = Alignment.CenterStart) {
        FitText(text, TextStyle(color = Pv.Turquoise, fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
    }
}

@Composable
private fun RowScope.ValueTile(label: String, color: Color, number: String, unit: String, note: String? = null) {
    Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(Pv.TileInHero).padding(12.dp)) {
        FitText(label, TextStyle(color = color, fontSize = 14.sp))
        Spacer(Modifier.height(6.dp))
        NumberWithUnit(number, unit, 24.sp)
        LiveNote(note)
    }
}

@Composable
private fun NumberWithUnit(number: String, unit: String, size: TextUnit, color: Color = Pv.Text, unitColor: Color = Pv.Sub) = BoxWithConstraints {
    val measurer = rememberTextMeasurer()
    val big = TextStyle(color = color, fontSize = size, fontWeight = FontWeight.Bold)
    val small = TextStyle(color = unitColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    // Zahl und Einheit gemeinsam verkleinern: Eine Zahl ohne „kWh“ wäre nicht zu verstehen
    val scale = fitScale { measurer.width(number, big.scaled(it)) + measurer.width(" $unit", small.scaled(it)) <= constraints.maxWidth }
    Row(verticalAlignment = Alignment.Bottom) {
        Text(number, style = big.scaled(scale), maxLines = 1, softWrap = false)
        Text(" $unit", style = small.scaled(scale), maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 3.dp))
    }
}

/** "2,8" + "kW" bzw. "606" + "W". */
private fun powerParts(w: Double?): Pair<String, String> = when {
    w == null -> "–" to "W"
    abs(w) >= 1000 -> String.format(Locale.GERMANY, "%.1f", w / 1000) to "kW"
    else -> String.format(Locale.GERMANY, "%.0f", w) to "W"
}

// ---------------- Kachelreihe ----------------

@Composable
fun DayTiles(v: PvValues?) {
    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        val live = v?.fromHome == true
        // Platz für die Zeile „Live“ in der Netz-Kachel, alle drei bleiben gleich hoch
        val height = if (live) 104.dp else 84.dp
        DayTile("Ertrag heute", Format.number(v?.dailyYieldKwh), "kWh", height, highlighted = true)
        DayTile("Verbrauch", Format.number(v?.consumptionTodayKwh), "kWh", height)
        val g = v?.gridPowerW
        val (num, unit) = powerParts(g?.let { abs(it) })
        DayTile(
            when { g == null -> "Netz"; g < 0 -> "Einspeisung"; g > 0 -> "Netzbezug"; else -> "Netz" },
            num, unit, height, note = v.calculatedNote() ?: "Live".takeIf { live },
        )
    }
}

@Composable
private fun RowScope.DayTile(label: String, number: String, unit: String, height: Dp, highlighted: Boolean = false, note: String? = null) {
    val shape = RoundedCornerShape(20.dp)
    val bg = if (highlighted) Modifier.background(Pv.gradient, shape) else Modifier.background(Pv.Tile, shape)
    Column(Modifier.weight(1f).height(height).clip(shape).then(bg).padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
        FitText(label, TextStyle(color = if (highlighted) Color(0xFF1B2A28) else Pv.Sub, fontSize = 13.sp))
        NumberWithUnit(
            number, unit, 20.sp,
            color = if (highlighted) Pv.OnGradient else Pv.Text,
            unitColor = if (highlighted) Pv.OnGradient else Pv.Sub,
        )
        LiveNote(note)
    }
}

// ---------------- Karten ----------------

@Composable
fun PvCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Pv.Card)
            .border(1.dp, Pv.CardBorder, RoundedCornerShape(26.dp)).padding(18.dp),
        content = content,
    )
}

@Composable
fun CardTitle(text: String) =
    Text(text, style = TextStyle(color = Pv.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold))

@Composable
fun DayCurveCard(snap: PvSnapshot, modifier: Modifier = Modifier) {
    val curve = if (snap.curve.date == LocalDate.now().toString()) snap.curve else DayCurve.EMPTY
    PvCard(modifier) {
        CardTitle("Tagesverlauf")
        Spacer(Modifier.height(10.dp))
        Canvas(Modifier.fillMaxWidth().height(130.dp)) { drawDayChart(curve) }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            listOf("0", "6", "12", "18", "24").forEachIndexed { i, l ->
                Text(
                    l, style = TextStyle(color = Pv.Sub, fontSize = 11.sp), modifier = Modifier.weight(1f),
                    textAlign = when (i) { 0 -> androidx.compose.ui.text.style.TextAlign.Start; 4 -> androidx.compose.ui.text.style.TextAlign.End; else -> androidx.compose.ui.text.style.TextAlign.Center },
                )
            }
        }
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Legend(Pv.Orange, "Erzeugung"); Legend(Pv.Turquoise, "Verbrauch")
        }
    }
}

@Composable
private fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(label, style = TextStyle(color = Pv.Sub, fontSize = 13.sp))
    }
}

@Composable
fun TodayCard(v: PvValues?, modifier: Modifier = Modifier) {
    PvCard(modifier) {
        CardTitle("Heute")
        Spacer(Modifier.height(4.dp))
        TodayRow("Netzbezug", Format.number(v?.gridBuyTodayKwh) + " kWh", first = true)
        TodayRow("Einspeisung", Format.number(v?.feedInTodayKwh) + " kWh")
        TodayRow("Akku geladen / entladen", "${Format.number1(v?.batteryChargeTodayKwh)} / ${Format.number1(v?.batteryDischargeTodayKwh)} kWh")
        val soc = v?.batterySocPct
        Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(Pv.Track)) {
            if (soc != null) Box(
                Modifier.fillMaxWidth((soc / 100.0).toFloat().coerceIn(0f, 1f)).height(10.dp).background(Pv.gradient),
            )
        }
        val bp = v?.batteryPowerW
        val state = when {
            bp == null -> null
            bp > 20 -> "lädt mit ${Format.power(bp)}"
            bp < -20 -> "entlädt mit ${Format.power(-bp)}"
            else -> "Ruhe"
        }
        Text(
            listOfNotNull("Batterie ${Format.percent(soc)}", state).joinToString(" · "),
            style = TextStyle(color = Pv.Sub, fontSize = 14.sp), modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun TodayRow(label: String, value: String, first: Boolean = false) {
    if (!first) HorizontalDivider(color = Pv.CardBorder)
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = TextStyle(color = Pv.Text, fontSize = 15.sp), modifier = Modifier.weight(1f))
        Text(value, style = TextStyle(color = Pv.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold))
    }
}

/** Großer, dezenter Knopf wie „Warmwasser einschalten“ in WP Control. */
@Composable
fun SoftButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Pv.Button)
            .border(1.dp, Pv.ButtonBorder, RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(14.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = TextStyle(color = Pv.Text, fontSize = 16.sp)) }
}

/** Hauptknopf im Verlauf (wie aktive Kachel). */
@Composable
fun GradientButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(18.dp)).background(Pv.gradient)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 20.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = TextStyle(color = Pv.OnGradient, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)) }
}

// ---------------- Zeichnen ----------------

private fun DrawScope.drawDayChart(curve: DayCurve) {
    val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 8f))
    for (k in 0..2) {
        val y = size.height * (0.1f + 0.4f * k)
        drawLine(Pv.Track, Offset(0f, y), Offset(size.width, y), strokeWidth = 2f, pathEffect = dash)
    }
    val all = (curve.pv + curve.load).filterNotNull()
    if (all.isEmpty()) return
    val max = all.max().coerceAtLeast(1f)
    val base = size.height * 0.9f
    val top = size.height * 0.08f
    fun pts(values: List<Float?>) = values.indices.filter { values[it] != null }.map { i ->
        Offset(i.toFloat() / (DayCurve.SLOTS - 1) * size.width, base - values[i]!!.coerceAtLeast(0f) / max * (base - top))
    }
    fun path(p: List<Offset>) = Path().apply {
        moveTo(p[0].x, p[0].y)
        for (k in 1 until p.size) {
            val mx = (p[k - 1].x + p[k].x) / 2
            cubicTo(mx, p[k - 1].y, mx, p[k].y, p[k].x, p[k].y)
        }
    }
    val pv = pts(curve.pv)
    if (pv.size >= 2) {
        val line = path(pv)
        val area = Path().apply { addPath(line); lineTo(pv.last().x, base); lineTo(pv.first().x, base); close() }
        drawPath(area, Brush.verticalGradient(listOf(Pv.Orange.copy(alpha = 0.45f), Pv.Orange.copy(alpha = 0f)), top, base))
        drawPath(line, Pv.Orange, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
    }
    val load = pts(curve.load)
    if (load.size >= 2) drawPath(path(load), Pv.Turquoise, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
}

private fun DrawScope.drawSunIcon(color: Color) {
    val c = Offset(size.width / 2, size.height / 2)
    val r = size.minDimension * 0.21f
    drawCircle(color, r, c)
    for (i in 0 until 8) {
        val a = Math.toRadians(i * 45.0)
        val cos = Math.cos(a).toFloat(); val sin = Math.sin(a).toFloat()
        drawLine(
            color, Offset(c.x + cos * r * 1.6f, c.y + sin * r * 1.6f), Offset(c.x + cos * r * 2.3f, c.y + sin * r * 2.3f),
            strokeWidth = size.minDimension * 0.08f, cap = StrokeCap.Round,
        )
    }
}

private fun DrawScope.drawDot(color: Color) = drawCircle(color, size.minDimension * 0.3f)

private fun DrawScope.drawRefresh(color: Color) {
    val s = size.minDimension
    val stroke = s * 0.11f
    val r = s / 2 - stroke * 1.6f
    drawArc(
        color, startAngle = -60f, sweepAngle = 300f, useCenter = false,
        topLeft = Offset(s / 2 - r, s / 2 - r), size = Size(2 * r, 2 * r),
        style = Stroke(width = stroke, cap = StrokeCap.Round),
    )
    val t = Math.toRadians(240.0)
    val ex = s / 2 + r * Math.cos(t).toFloat(); val ey = s / 2 + r * Math.sin(t).toFloat()
    val dx = -Math.sin(t).toFloat(); val dy = Math.cos(t).toFloat()
    val nx = Math.cos(t).toFloat(); val ny = Math.sin(t).toFloat()
    val h = stroke * 2.2f
    drawPath(Path().apply {
        moveTo(ex + dx * h, ey + dy * h); lineTo(ex + nx * h * 0.85f, ey + ny * h * 0.85f)
        lineTo(ex - nx * h * 0.85f, ey - ny * h * 0.85f); close()
    }, color)
}

