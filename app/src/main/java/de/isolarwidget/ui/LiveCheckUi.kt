package de.isolarwidget.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.logic.LiveCompare
import de.isolarwidget.logic.LiveFresh
import de.isolarwidget.logic.LiveRow
import de.isolarwidget.logic.LiveStatus
import de.isolarwidget.ui.theme.Pv
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ergebnis einer Live-Prüfung: Widget-Stand zum Zeitpunkt der Prüfung, frische Werte (null bei Fehler) und alles als Text. */
data class LiveCheckResult(val widget: PvSnapshot, val fresh: LiveFresh?, val error: String?, val text: String)

/** Einstieg auf der Startseite; „NEU“ und gelber Rand nur bis zum ersten Öffnen. */
@Composable
fun LiveCheckEntry(isNew: Boolean, onOpen: () -> Unit) {
    val shape = RoundedCornerShape(26.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Pv.Card)
            .border(if (isNew) 2.dp else 1.dp, if (isNew) Pv.Yellow else Pv.CardBorder, shape)
            .clickable(onClick = onOpen).padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CardTitle("Live-Prüfung")
                if (isNew) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "NEU", color = Pv.OnGradient, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(9.dp)).background(Pv.Yellow).padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            Text("Widget mit iSolarCloud vergleichen", color = Pv.Sub, fontSize = 13.sp, modifier = Modifier.padding(top = 3.dp))
        }
        Text("›", color = Pv.Sub, fontSize = 26.sp)
    }
}

@Composable
fun LiveCheckScreen(result: LiveCheckResult?, busy: Boolean, onRefresh: () -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val clipboard = LocalClipboardManager.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 600.dp).fillMaxSize().verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                "‹ Live-Prüfung", color = Pv.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onBack).padding(6.dp),
            )
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = Pv.Turquoise, trackColor = Pv.Tile)
                Text("Rufe Live-Daten ab …", color = Pv.Sub, fontSize = 13.sp)
            }
            result?.error?.let { PvCard { CardTitle("Abruf fehlgeschlagen"); Text(it, color = Pv.Salmon, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp)) } }
            result?.fresh?.let { f ->
                CompareCard(result.widget, f)
                ReasonCard(result.widget)
                RawCard(f, result.text)
            }
            if (result != null) Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                SoftButton("Neu abrufen", Modifier.weight(1f)) { if (!busy) onRefresh() }
                SoftButton("Kopieren", Modifier.weight(1f)) { clipboard.setText(AnnotatedString(result.text)) }
            }
            Text("PV Control Version ${Format.appVersion}", color = Pv.Sub, fontSize = 13.sp, modifier = Modifier.padding(start = 6.dp))
        }
    }
}

private const val LABEL = 0.7f
private const val VALUE = 1.2f

@Composable
private fun CompareCard(widget: PvSnapshot, f: LiveFresh) = PvCard {
    CardTitle("Was ist anders?")
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Spacer(Modifier.weight(LABEL))
        Text("Widget\nStand ${Format.time(widget.lastUpdatedEpochMs)}", Modifier.weight(VALUE), color = Pv.Sub, fontSize = 12.sp, lineHeight = 16.sp)
        Text("iSolarCloud\njetzt ${Format.time(f.atMs)}", Modifier.weight(VALUE), color = Pv.Sub, fontSize = 12.sp, lineHeight = 16.sp)
        Spacer(Modifier.width(22.dp))
    }
    LiveCompare.rows(widget.values, f).forEach { CompareRow(it) }
}

@Composable
private fun CompareRow(r: LiveRow) {
    val bad = r.status == LiveStatus.ANDERS
    val dark = Pv.palette.dark
    val shape = RoundedCornerShape(14.dp)
    val box = if (bad) Modifier.padding(vertical = 4.dp).clip(shape).background(if (dark) Color(0xFF4A2522) else Color(0xFFFBE4DF))
        .border(1.dp, if (dark) Color(0xFFA24A40) else Color(0xFFE0A196), shape).padding(horizontal = 8.dp) else Modifier
    if (!bad) HorizontalDivider(color = Pv.CardBorder)
    Column(Modifier.fillMaxWidth().then(box).padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(r.label, Modifier.weight(LABEL), color = Pv.Text, fontSize = 15.sp)
            Text(r.widget, Modifier.weight(VALUE), color = if (bad) Pv.Salmon else Pv.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            val missing = r.cloud == LiveCompare.NO_LIVE
            Text(
                r.cloud, Modifier.weight(VALUE), color = if (missing) Pv.Sub else Pv.Text,
                fontSize = if (missing) 13.sp else 15.sp, fontWeight = if (missing) FontWeight.Normal else FontWeight.Bold,
            )
            val (mark, color) = when (r.status) {
                LiveStatus.GLEICH -> "✓" to Pv.Turquoise
                LiveStatus.ANDERS -> "✕" to Pv.Salmon
                LiveStatus.UNKLAR -> "?" to Pv.Yellow
            }
            Text(mark, Modifier.width(22.dp), color = color, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        r.note?.let { Text(it, color = if (bad) Pv.Text else Pv.Sub, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 6.dp)) }
    }
}

@Composable
private fun ReasonCard(widget: PvSnapshot) = PvCard {
    val r = LiveCompare.reason(widget.values, widget.lastUpdatedEpochMs)
    CardTitle(r.title)
    Text(r.text, color = Pv.Text, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 6.dp))
    r.detail?.let { Text(it, color = Pv.Text, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 2.dp)) }
}

@Composable
private fun RawCard(f: LiveFresh, fullText: String) = PvCard {
    var all by rememberSaveable { mutableStateOf(false) }
    CardTitle("Rohdaten von iSolarCloud")
    val at = SimpleDateFormat("HH:mm:ss", Locale.GERMANY).format(Date(f.atMs))
    Text("Nummer, Name, Wert · abgerufen $at", color = Pv.Sub, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp, bottom = 8.dp))
    f.points.forEach { p ->
        HorizontalDivider(color = Pv.CardBorder)
        Row(Modifier.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(p.id, Modifier.width(56.dp), color = Pv.Sub, fontSize = 13.sp)
            Text(p.name, Modifier.weight(1f), color = Pv.Text, fontSize = 13.sp)
            Text(p.value ?: "nicht geliefert", color = if (p.value == null) Pv.Salmon else Pv.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
    HorizontalDivider(color = Pv.CardBorder)
    Text(
        if (all) "Weniger anzeigen" else "Alle Werte und Geräte anzeigen", color = Pv.Turquoise, fontSize = 13.sp,
        modifier = Modifier.fillMaxWidth().clickable { all = !all }.padding(vertical = 10.dp),
    )
    if (all) SelectionContainer { Text(fullText, color = Pv.Text, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }

}
