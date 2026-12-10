package de.isolarwidget.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.data.cache.PvValues
import de.isolarwidget.logic.Ampel
import de.isolarwidget.logic.DayEnergy
import de.isolarwidget.logic.HistoryAgg
import de.isolarwidget.logic.Quotas
import de.isolarwidget.logic.Savings
import de.isolarwidget.logic.SavingsCalc
import de.isolarwidget.logic.Surplus
import de.isolarwidget.settings.Settings
import de.isolarwidget.ui.theme.Pv
import java.time.LocalDate
import java.time.format.TextStyle as JTextStyle
import java.util.Locale

/** Tageswerte von heute aus dem Live-Cache. */
fun PvValues?.today(): DayEnergy =
    DayEnergy(this?.dailyYieldKwh, this?.consumptionTodayKwh, this?.feedInTodayKwh, this?.gridBuyTodayKwh)

/** Historie plus heute (live) als eine Tabelle. */
fun withToday(history: Map<LocalDate, DayEnergy>, v: PvValues?): Map<LocalDate, DayEnergy> =
    if (v == null) history else history + (LocalDate.now() to v.today())

private val DE = Locale.GERMANY

private fun monthName(m: Int) = java.time.Month.of(m).getDisplayName(JTextStyle.FULL, DE)

// ---------------- „Jetzt“ (aufgeklappt) ----------------

@Composable
fun NowCard(snap: PvSnapshot, cfg: Settings, modifier: Modifier = Modifier) {
    val v = snap.values
    val amp = Surplus.ampel(v?.pvPowerW, v?.loadPowerW, cfg.ampelGreenW, snap.lastUpdatedEpochMs, System.currentTimeMillis())
    val (color, text) = when (amp.ampel) {
        Ampel.GRUEN -> Pv.Green to "Überschuss ${Format.powerShort(amp.surplusW)}"
        Ampel.GELB -> Pv.Yellow to "Knapp ${Format.powerShort(amp.surplusW)}"
        Ampel.ROT -> Pv.Salmon to "Bezug ${Format.powerShort(amp.surplusW?.let { -it })}"
        Ampel.GRAU -> Pv.Sub to "nicht aktuell"
    }
    val saved = SavingsCalc.forDay(LocalDate.now(), v.today(), cfg.tariffs).totalEuro
    PvCard(modifier) {
        CardTitle("Jetzt")
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(color))
                Spacer(Modifier.width(6.dp))
                Text(text, style = TextStyle(color = Pv.Text, fontSize = 14.sp), maxLines = 1)
            }
            LabeledValue("Autarkie", Format.percent(Quotas.autarky(v?.consumptionTodayKwh, v?.gridBuyTodayKwh)))
            LabeledValue("Gespart", Format.euro(saved))
        }
    }
}

@Composable
private fun LabeledValue(label: String, value: String) {
    Row {
        Text("$label ", style = TextStyle(color = Pv.Sub, fontSize = 14.sp), maxLines = 1)
        Text(value, style = TextStyle(color = Pv.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

// ---------------- Balkendiagramm ----------------

@Composable
private fun BarChart(bars: HistoryAgg.Bars, height: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    val accent = Pv.accentVertical
    val grey = if (Pv.palette.dark) Color(0xFF4B5A5C) else Color(0xFFC5D0CE)
    val track = Pv.Track
    val highlight = Pv.Text
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(height)) {
            val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 10f))
            for (k in 1..3) {
                val y = size.height - size.height * k / 3.2f
                drawLine(track, Offset(0f, y), Offset(size.width, y), strokeWidth = 2f, pathEffect = dash)
            }
            val max = (bars.current + bars.previous).filterNotNull().maxOrNull()?.coerceAtLeast(0.1) ?: return@Canvas
            val n = bars.labels.size
            val slot = size.width / n
            val bw = slot * 0.32f
            val r = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            for (i in 0 until n) {
                val x = i * slot + slot * 0.16f
                bars.previous[i]?.let { p ->
                    val h = (p / max * size.height).toFloat()
                    drawRoundRect(grey, Offset(x, size.height - h), Size(bw, h), r)
                }
                bars.current[i]?.let { c ->
                    val h = (c / max * size.height).toFloat().coerceAtLeast(2f)
                    val left = x + bw + 2.dp.toPx()
                    drawRoundRect(accent, Offset(left, size.height - h), Size(bw, h), r)
                    if (i == bars.highlight) drawRoundRect(highlight, Offset(left, size.height - h), Size(bw, h), r, style = Stroke(1.5.dp.toPx()))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            bars.labels.forEachIndexed { i, l ->
                Text(
                    l, modifier = Modifier.weight(1f), textAlign = TextAlign.Center, maxLines = 1,
                    style = TextStyle(
                        color = if (i == bars.highlight) Pv.Text else Pv.Sub, fontSize = 12.sp,
                        fontWeight = if (i == bars.highlight) FontWeight.Bold else FontWeight.Normal,
                    ),
                )
            }
        }
    }
}

@Composable
private fun BarLegend(cur: String, prev: String) {
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(11.dp).clip(RoundedCornerShape(3.dp)).background(Pv.gradient)); Spacer(Modifier.width(6.dp))
            Text(cur, style = TextStyle(color = Pv.Sub, fontSize = 13.sp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(11.dp).clip(RoundedCornerShape(3.dp)).background(if (Pv.palette.dark) Color(0xFF4B5A5C) else Color(0xFFC5D0CE)))
            Spacer(Modifier.width(6.dp))
            Text(prev, style = TextStyle(color = Pv.Sub, fontSize = 13.sp))
        }
    }
}

@Composable
private fun Tabs(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Pv.palette.bgBottom).padding(4.dp)) {
        options.forEachIndexed { i, o ->
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                    .background(if (i == selected) Pv.Button else Color.Transparent)
                    .clickable { onSelect(i) }.padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(o, style = TextStyle(
                    color = if (i == selected) Pv.Text else Pv.Sub, fontSize = 15.sp,
                    fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Normal,
                ))
            }
        }
    }
}

@Composable
private fun TotalsHeader(caption: String, total: Double?, prev: Double?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(caption, style = TextStyle(color = Pv.Sub, fontSize = 14.sp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(Format.energy(total), style = TextStyle(color = Pv.Text, fontSize = 30.sp, fontWeight = FontWeight.Bold))
                Text(" kWh", style = TextStyle(color = Pv.Text, fontSize = 17.sp), modifier = Modifier.padding(bottom = 4.dp))
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("Vorjahr", style = TextStyle(color = Pv.Sub, fontSize = 14.sp))
            Text(if (prev == null) "–" else "${Format.energy(prev)} kWh", style = TextStyle(color = Pv.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold))
            val ch = HistoryAgg.change(total, prev)
            if (ch != null) Text(Format.change(ch), style = TextStyle(color = if (ch >= 0) Pv.Green else Pv.Salmon, fontSize = 14.sp, fontWeight = FontWeight.Bold))
        }
    }
}

@Composable
private fun KeyValue(label: String, value: String, change: Double? = null, first: Boolean = false) {
    if (!first) HorizontalDivider(color = Pv.CardBorder)
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = TextStyle(color = Pv.Sub, fontSize = 15.sp), modifier = Modifier.weight(1f))
        Text(value, style = TextStyle(color = Pv.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold))
        if (change != null) Text(
            " " + Format.change(change),
            style = TextStyle(color = if (change >= 0) Pv.Green else Pv.Salmon, fontSize = 14.sp, fontWeight = FontWeight.Bold),
        )
    }
}

// ---------------- Erträge (Woche / Monat / Jahr) ----------------

/**
 * Erträge als Balken: bunt = dieses Jahr, grau = gleicher Zeitraum im Vorjahr.
 * Wischen blättert zur vorherigen Woche bzw. zum vorherigen Jahr.
 */
@Composable
fun YieldsCard(history: Map<LocalDate, DayEnergy>, v: PvValues?, modifier: Modifier = Modifier) {
    val days = withToday(history, v)
    val today = LocalDate.now()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    val yieldOf: (LocalDate) -> Double? = { d -> days[d]?.yieldKwh }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Erträge", style = TextStyle(color = Pv.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold), modifier = Modifier.padding(start = 4.dp, top = 4.dp))
        Tabs(listOf("Woche", "Monat", "Jahr"), tab) { tab = it; page = 0 }
        var drag by remember { mutableStateOf(0f) }
        val swipe = Modifier.pointerInput(tab) {
            detectHorizontalDragGestures(
                onDragStart = { drag = 0f },
                onDragEnd = {
                    if (drag > 80f) page -= 1 else if (drag < -80f && page < 0) page += 1
                    drag = 0f
                },
            ) { _, amount -> drag += amount }
        }
        when (tab) {
            0 -> {
                val monday = HistoryAgg.mondayOf(today).plusWeeks(page.toLong())
                val sunday = monday.plusDays(6)
                val bars = HistoryAgg.week(monday, today, yieldOf)
                val total = HistoryAgg.sumNullable(bars.current)
                val prevTotal = HistoryAgg.sumNullable(bars.previous)
                PvCard(swipe) {
                    val range = if (monday.month == sunday.month) "${monday.dayOfMonth}.–${sunday.dayOfMonth}. ${shortMonth(sunday)}"
                    else "${monday.dayOfMonth}. ${shortMonth(monday)} – ${sunday.dayOfMonth}. ${shortMonth(sunday)}"
                    TotalsHeader("KW ${HistoryAgg.weekNumber(monday)} · $range", total, prevTotal)
                    Spacer(Modifier.height(14.dp))
                    BarChart(bars, 150.dp)
                    BarLegend("${sunday.year}", "${sunday.year - 1}")
                    val ref = bars.highlight ?: bars.current.indexOfLast { it != null }.takeIf { it >= 0 }
                    if (ref != null) {
                        val d = monday.plusDays(ref.toLong())
                        val dayName = d.dayOfWeek.getDisplayName(JTextStyle.SHORT, DE).removeSuffix(".")
                        Text(
                            "$dayName${if (d == today) " (heute)" else ""}: ${Format.energy(bars.current[ref])} kWh · Vorjahr ${Format.energy(bars.previous[ref])} kWh",
                            style = TextStyle(color = Pv.Sub, fontSize = 13.sp), modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
                PvCard {
                    val cons = (0..6).mapNotNull { days[monday.plusDays(it.toLong())]?.consumptionKwh }.takeIf { it.isNotEmpty() }?.sum()
                    KeyValue("Verbrauch Woche", if (cons == null) "–" else "${Format.energy(cons)} kWh", first = true)
                    val best = bars.current.withIndex().filter { it.value != null }.maxByOrNull { it.value!! }
                    KeyValue("Bester Tag", if (best == null) "–" else "${bars.labels[best.index]} · ${Format.energy(best.value)} kWh")
                }
            }
            1 -> {
                val year = today.year + page
                val bars = HistoryAgg.months(year, today, yieldOf)
                val total = HistoryAgg.sumNullable(bars.current)
                // Vorjahr: gleicher Zeitraum (bis heute vor einem Jahr), damit der Vergleich fair ist
                val cut = if (year == today.year) today.minusYears(1) else LocalDate.of(year - 1, 12, 31)
                val prevTotal = sumRange(LocalDate.of(year - 1, 1, 1), cut, yieldOf)
                PvCard(swipe) {
                    TotalsHeader("$year · Jan–Dez", total, prevTotal)
                    Spacer(Modifier.height(14.dp))
                    BarChart(bars, 150.dp)
                    BarLegend("$year", "${year - 1}")
                    val m = bars.highlight ?: bars.current.indexOfLast { it != null }.takeIf { it >= 0 }
                    if (m != null) Text(
                        "${monthName(m + 1)} ${if (year == today.year && m + 1 == today.monthValue) "bisher" else "gesamt"}: " +
                            "${Format.energy(bars.current[m])} kWh · Vorjahr gesamt ${Format.energy(bars.previous[m])} kWh",
                        style = TextStyle(color = Pv.Sub, fontSize = 13.sp), modifier = Modifier.padding(top = 8.dp),
                    )
                }
                PvCard {
                    val best = bars.current.withIndex().filter { it.value != null }.maxByOrNull { it.value!! }
                    KeyValue(
                        "Bester Monat" + (best?.let { " (${monthName(it.index + 1)})" } ?: ""),
                        if (best == null) "–" else "${Format.energy(best.value)} kWh",
                        best?.let { HistoryAgg.change(it.value, bars.previous[it.index]) }, first = true,
                    )
                    val last = (if (year == today.year) today.monthValue - 2 else 11).takeIf { it >= 0 }
                    if (last != null) KeyValue(
                        monthName(last + 1), if (bars.current[last] == null) "–" else "${Format.energy(bars.current[last])} kWh",
                        HistoryAgg.change(bars.current[last], bars.previous[last]),
                    )
                }
            }
            else -> {
                val years = (days.keys.map { it.year } + today.year).distinct()
                val bars = HistoryAgg.years(years, today, yieldOf)
                val total = days.filterKeys { it.year == today.year }.values.mapNotNull { it.yieldKwh }.takeIf { it.isNotEmpty() }?.sum()
                val prevTotal = sumRange(LocalDate.of(today.year - 1, 1, 1), today.minusYears(1), yieldOf)
                PvCard {
                    TotalsHeader("${today.year} bisher", total, prevTotal)
                    Spacer(Modifier.height(14.dp))
                    BarChart(bars, 150.dp)
                    BarLegend("Jahr", "Vorjahr")
                }
            }
        }
        Text(
            "Die Werte kommen aus der Sungrow-Historie. Ist die Anlage jünger als ein Jahr, bleiben die grauen Vorjahresbalken leer.",
            style = TextStyle(color = Pv.Sub, fontSize = 12.sp), modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

private fun shortMonth(d: LocalDate) = d.month.getDisplayName(JTextStyle.SHORT, DE).removeSuffix(".")

private fun sumRange(from: LocalDate, to: LocalDate, value: (LocalDate) -> Double?): Double? {
    var d = from; var t = 0.0; var any = false
    while (!d.isAfter(to)) { value(d)?.let { t += it; any = true }; d = d.plusDays(1) }
    return if (any) t else null
}

/** Kleine Wochenübersicht für das aufgeklappte Layout. */
@Composable
fun WeekMiniCard(history: Map<LocalDate, DayEnergy>, v: PvValues?, modifier: Modifier = Modifier) {
    val days = withToday(history, v)
    val today = LocalDate.now()
    val bars = HistoryAgg.week(HistoryAgg.mondayOf(today), today) { days[it]?.yieldKwh }
    PvCard(modifier) {
        Row(verticalAlignment = Alignment.Bottom) {
            CardTitle("Diese Woche")
            Text(
                "  ${Format.energy(HistoryAgg.sumNullable(bars.current))} kWh · Vorjahr ${Format.energy(HistoryAgg.sumNullable(bars.previous))}",
                style = TextStyle(color = Pv.Sub, fontSize = 13.sp), maxLines = 1,
            )
        }
        Spacer(Modifier.height(10.dp))
        BarChart(bars, 80.dp)
    }
}

// ---------------- Ersparnis ----------------

@Composable
fun SavingsSection(history: Map<LocalDate, DayEnergy>, v: PvValues?, cfg: Settings, modifier: Modifier = Modifier) {
    val days = withToday(history, v)
    val today = LocalDate.now()
    val t = cfg.tariffs
    val todayS = SavingsCalc.forDay(today, v.today(), t)
    val monthS = SavingsCalc.forDays(days, t) { it.year == today.year && it.month == today.month }
    val yearS = SavingsCalc.forDays(days, t) { it.year == today.year }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Ersparnis", style = TextStyle(color = Pv.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold), modifier = Modifier.padding(start = 4.dp, top = 4.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Pv.gradient).padding(20.dp),
        ) {
            Text("Heute gespart", style = TextStyle(color = Pv.OnGradient, fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
            Text(Format.euro(todayS.totalEuro), style = TextStyle(color = Pv.OnGradient, fontSize = 44.sp, fontWeight = FontWeight.ExtraBold))
            Text(
                "${monthName(today.monthValue)} bisher ${Format.euro(monthS.totalEuro)} · ${today.year} bisher ${Format.euro(yearS.totalEuro)}",
                style = TextStyle(color = Pv.OnGradient.copy(alpha = 0.8f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
            )
        }
        PvCard {
            Tabs(listOf("Heute", "Monat", "Jahr"), tab) { tab = it }
            Spacer(Modifier.height(8.dp))
            val s: Savings = when (tab) { 0 -> todayS; 1 -> monthS; else -> yearS }
            fun perKwh(euro: Double, kwh: Double) = if (kwh > 0) String.format(DE, "%.2f €", euro / kwh) else "–"
            fun perKwh3(euro: Double, kwh: Double) = if (kwh > 0) String.format(DE, "%.3f €", euro / kwh) else "–"
            val avg = if (tab == 0) "" else "Ø "
            SavingsRow("Eigenverbrauch ${Format.number(s.selfUseKwh)} kWh × $avg${perKwh(s.selfUseEuro, s.selfUseKwh)}", Format.euro(s.selfUseEuro))
            SavingsRow("Einspeisung ${Format.number(s.feedInKwh)} kWh × $avg${perKwh3(s.feedInEuro, s.feedInKwh)}", Format.euro(s.feedInEuro))
            HorizontalDivider(color = Pv.CardBorder, modifier = Modifier.padding(vertical = 6.dp))
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text("Ersparnis", style = TextStyle(color = Pv.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold), modifier = Modifier.weight(1f))
                Text(Format.euro(s.totalEuro), style = TextStyle(brush = Pv.gradient, fontSize = 18.sp, fontWeight = FontWeight.Bold))
            }
            SavingsRow("Netzbezug ${Format.number(s.gridBuyKwh)} kWh kostete", Format.euro(s.gridCostEuro), bold = false)
        }
    }
}

@Composable
private fun SavingsRow(label: String, value: String, bold: Boolean = true) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = TextStyle(color = Pv.Sub, fontSize = 15.sp), modifier = Modifier.weight(1f))
        Text(value, style = TextStyle(color = Pv.Text, fontSize = 15.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal))
    }
}

/** Kleine Markierung für Schalter-Zeilen in den Einstellungen. */
@Composable
fun SwatchBox(colors: List<Color>, selected: Boolean, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(onClick = onClick)) {
        Box(
            Modifier.size(52.dp).clip(RoundedCornerShape(16.dp))
                .background(Brush.linearGradient(if (colors.size == 1) listOf(colors[0], colors[0]) else colors))
                .then(if (selected) Modifier.border(3.dp, Pv.Text, RoundedCornerShape(16.dp)) else Modifier),
        )
        Text(label, style = TextStyle(color = Pv.Sub, fontSize = 12.sp), modifier = Modifier.padding(top = 4.dp))
    }
}
