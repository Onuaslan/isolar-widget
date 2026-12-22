package de.isolarwidget.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.isolarwidget.logic.WpAnswer
import de.isolarwidget.logic.WpOutcome
import de.isolarwidget.logic.WpTest
import de.isolarwidget.logic.WpTestRun
import de.isolarwidget.logic.WpTestValues
import de.isolarwidget.ui.theme.Pv
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Livetest für Entwickler: Testwerte an WP Control senden und dessen Antwort zeigen. */
@Composable
fun WpTestScreen(runs: List<WpTestRun>, linkOn: Boolean, onSend: (WpTestValues, Boolean) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val first = WpTest.PRESETS.first().second
    var grid by rememberSaveable { mutableIntStateOf(first.gridW) }
    var battery by rememberSaveable { mutableIntStateOf(first.batteryW) }
    var pv by rememberSaveable { mutableIntStateOf(first.pvW) }
    var soc by rememberSaveable { mutableIntStateOf(first.socPct) }
    var dryRun by rememberSaveable { mutableStateOf(true) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    val values = WpTestValues(grid, battery, pv, soc)
    val scroll = rememberScrollState()
    // Das Ergebnis steht oben, der Knopf unten: nach dem Senden hochscrollen
    LaunchedEffect(runs.firstOrNull()?.atMs) { if (runs.isNotEmpty()) scroll.animateScrollTo(0) }
    val waiting = runs.firstOrNull()?.let { it.answers == null } == true
    val send = { if (!waiting) { if (dryRun) onSend(values, true) else confirm = true } }

    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Echten Test senden?") },
        text = { Text("WP Control behandelt die Testwerte wie echte. Die Wärmepumpe kann wirklich schalten und läuft dann mindestens die eingestellte Mindestlaufzeit.") },
        confirmButton = { TextButton({ confirm = false; onSend(values, false) }) { Text("Senden") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Abbrechen") } },
    )

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 600.dp).fillMaxSize().verticalScroll(scroll)
                .windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                "‹ Livetest WP Control", color = Pv.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onBack).padding(6.dp),
            )
            Text(
                "TEST: Deine echten PV-Werte bleiben unverändert", color = Pv.OnGradient, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Pv.Yellow).padding(horizontal = 14.dp, vertical = 10.dp),
            )
            runs.firstOrNull()?.let { ResultCard(it) }
            PresetCard(values) { grid = it.gridW; battery = it.batteryW; pv = it.pvW; soc = it.socPct }
            PvCard {
                CardTitle("Werte")
                ValueSlider("Netz", WpTest.gridLabel(grid), grid, -5000..5000, 100) { grid = it }
                ValueSlider("Akku", WpTest.batteryLabel(battery), battery, -5000..5000, 100) { battery = it }
                ValueSlider("PV-Leistung", WpTest.watt(pv), pv, 0..10000, 100) { pv = it }
                ValueSlider("Ladestand", "$soc %", soc, 0..100, 5) { soc = it }
            }
            PvCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Nur prüfen", color = Pv.Text, fontSize = 16.sp)
                        Text(
                            if (dryRun) "WP Control sagt, was es tun würde. Die Wärmepumpe wird nicht geschaltet."
                            else "Echter Test: Die Wärmepumpe kann wirklich schalten. Die Testwerte gelten in WP Control bis zum nächsten echten Abruf.",
                            color = if (dryRun) Pv.Sub else Pv.Salmon, fontSize = 13.sp, lineHeight = 18.sp,
                        )
                    }
                    Switch(dryRun, { dryRun = it }, colors = SwitchDefaults.colors(checkedTrackColor = Pv.Turquoise, checkedThumbColor = Color.White))
                }
                if (!linkOn) Text(
                    "„PV-Werte an WP Control senden“ ist ausgeschaltet. Der Test geht trotzdem, echte Werte kommen aber nicht an.",
                    color = Pv.Yellow, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 8.dp),
                )
                GradientButton(if (waiting) "Warte auf Antwort …" else "Test senden", Modifier.fillMaxWidth().padding(top = 14.dp), enabled = !waiting) { send() }
            }
            if (runs.isNotEmpty()) HistoryCard(runs, onAgain = { if (!waiting) runs.first().let { r ->
                grid = r.values.gridW; battery = r.values.batteryW; pv = r.values.pvW; soc = r.values.socPct; dryRun = r.dryRun
                if (r.dryRun) onSend(r.values, true) else confirm = true
            } })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetCard(current: WpTestValues, onPick: (WpTestValues) -> Unit) = PvCard {
    CardTitle("Voreinstellung")
    FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WpTest.PRESETS.forEach { (label, v) ->
            val on = v == current
            val shape = RoundedCornerShape(16.dp)
            Text(
                label, color = if (on) Pv.OnGradient else Pv.Text, fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.clip(shape).background(if (on) Pv.Turquoise else Pv.Tile).border(1.dp, if (on) Pv.Turquoise else Pv.ButtonBorder, shape)
                    .clickable { onPick(v) }.padding(horizontal = 12.dp, vertical = 9.dp),
            )
        }
    }
}

@Composable
private fun ValueSlider(label: String, text: String, value: Int, range: IntRange, step: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Text(label, Modifier.weight(1f), color = Pv.Text, fontSize = 15.sp)
        Text(text, color = Pv.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
    Slider(
        value = value.toFloat(), onValueChange = { onChange(Math.round(it / step) * step) },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        colors = SliderDefaults.colors(thumbColor = Pv.Turquoise, activeTrackColor = Pv.Track, inactiveTrackColor = Pv.Track),
    )
}

private fun outcomeColor(o: WpOutcome): Color = when (o) {
    WpOutcome.START, WpOutcome.STOP -> Pv.Turquoise
    WpOutcome.NOTHING, WpOutcome.ABANDON -> Pv.Yellow
    else -> Pv.Salmon
}

@Composable
private fun ResultCard(run: WpTestRun) = PvCard {
    val time = SimpleDateFormat("HH:mm:ss", Locale.GERMANY).format(Date(run.atMs))
    CardTitle("Ergebnis")
    Text("${if (run.dryRun) "Nur geprüft" else "Echt gesendet"} · $time", color = Pv.Sub, fontSize = 13.sp, modifier = Modifier.padding(top = 3.dp, bottom = 8.dp))
    if (run.answers == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth(), color = Pv.Turquoise, trackColor = Pv.Tile)
        Text("Warte auf WP Control, das kann bis zu einer Minute dauern …", color = Pv.Sub, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
    }
    run.answers?.forEach { a ->
        a.variant?.let { Text(it, color = Pv.Sub, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 6.dp)) }
        AnswerRows(a, run.dryRun)
    }
}

@Composable
private fun AnswerRows(a: WpAnswer, dryRun: Boolean) {
    if (WpTest.answered(a.outcome)) StepRow("✓", Pv.Turquoise, "WP Control hat geantwortet", a.tookMs?.let { String.format(Locale.GERMANY, "%.1f s", it / 1000.0) }, null)
    val mark = when (a.outcome) { WpOutcome.START, WpOutcome.STOP -> "✓"; WpOutcome.NOTHING, WpOutcome.ABANDON -> "–"; else -> "✕" }
    StepRow(mark, outcomeColor(a.outcome), WpTest.headline(a.outcome, dryRun), null, a.reason ?: WpTest.hint(a.outcome))
}

@Composable
private fun StepRow(mark: String, color: Color, text: String, right: String?, sub: String?) {
    HorizontalDivider(color = Pv.CardBorder)
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(mark, Modifier.width(26.dp), color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Column(Modifier.weight(1f)) {
            Text(text, color = Pv.Text, fontSize = 15.sp)
            sub?.let { Text(it, color = Pv.Sub, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 3.dp)) }
        }
        right?.let { Text(it, color = Pv.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun HistoryCard(runs: List<WpTestRun>, onAgain: () -> Unit) = PvCard {
    val clipboard = LocalClipboardManager.current
    CardTitle("Letzte Tests")
    Column(Modifier.padding(top = 8.dp, bottom = 12.dp)) {
        runs.forEach { r ->
            HorizontalDivider(color = Pv.CardBorder)
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Text(Format.time(r.atMs), Modifier.width(50.dp), color = Pv.Sub, fontSize = 13.sp)
                Text(WpTest.gridLabel(r.values.gridW), Modifier.weight(1f), color = Pv.Text, fontSize = 13.sp)
                val o = r.answers?.firstOrNull()?.outcome
                Text(
                    if (o == null) "wartet" else WpTest.headline(o, r.dryRun), Modifier.weight(1.3f),
                    color = o?.let { outcomeColor(it) } ?: Pv.Sub, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                )
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        SoftButton("Nochmal", Modifier.weight(1f), onAgain)
        SoftButton("Kopieren", Modifier.weight(1f)) { clipboard.setText(AnnotatedString(WpTest.shareText(runs))) }
    }
}
