package de.isolarwidget.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.isolarwidget.logic.HeatPumpGate
import de.isolarwidget.logic.HeatPumpStatus
import de.isolarwidget.logic.Tariff
import de.isolarwidget.settings.Accent
import de.isolarwidget.settings.InfoLine
import de.isolarwidget.settings.Settings
import de.isolarwidget.settings.ThemeMode
import de.isolarwidget.ui.theme.Pv
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy")

@Composable
internal fun SettingSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit, divider: Boolean = true, sub: String? = null) {
    if (divider) HorizontalDivider(color = Pv.CardBorder)
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            Text(label, style = TextStyle(color = Pv.Text, fontSize = 16.sp))
            if (sub != null) Text(sub, style = TextStyle(color = Pv.Sub, fontSize = 13.sp))
        }
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Pv.Turquoise, checkedThumbColor = Color.White),
        )
    }
}

/** Zeile mit Wert rechts; Tippen öffnet eine Auswahl. */
@Composable
private fun <T> SettingChoice(label: String, value: T, options: List<T>, text: (T) -> String, onPick: (T) -> Unit, enabled: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    HorizontalDivider(color = Pv.CardBorder)
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { open = true }.padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = TextStyle(color = Pv.Sub, fontSize = 16.sp), modifier = Modifier.weight(1f))
        Box {
            Text(text(value), style = TextStyle(color = if (enabled) Pv.Text else Pv.Sub, fontSize = 16.sp, fontWeight = FontWeight.Bold))
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { o -> DropdownMenuItem(text = { Text(text(o)) }, onClick = { onPick(o); open = false }) }
            }
        }
    }
}

/** Zeile mit frei wählbarer Leistung rechts. Leer oder 0 wird nicht übernommen, beim Verlassen steht wieder der letzte Wert da. */
@Composable
private fun SettingWatts(label: String, value: Int, onValue: (Int) -> Unit, enabled: Boolean) {
    var text by remember { mutableStateOf(value.toString()) }
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    // Während des Tippens nicht vom (verzögert) gespeicherten Wert überschreiben lassen
    LaunchedEffect(value, focused) { if (!focused) text = value.toString() }
    HorizontalDivider(color = Pv.CardBorder)
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = TextStyle(color = Pv.Sub, fontSize = 16.sp), modifier = Modifier.weight(1f))
        Row(
            Modifier.border(1.dp, if (enabled) Pv.Turquoise else Pv.CardBorder, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = text,
                onValueChange = { v ->
                    text = v.filter { it in '0'..'9' }.take(5)
                    text.toIntOrNull()?.takeIf { it > 0 }?.let(onValue)
                },
                enabled = enabled, singleLine = true,
                textStyle = TextStyle(color = if (enabled) Pv.Text else Pv.Sub, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End),
                cursorBrush = SolidColor(Pv.Turquoise),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                modifier = Modifier.width(52.dp).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = "$label in Watt" },
            )
            Text(" W", style = TextStyle(color = Pv.Sub, fontSize = 16.sp))
        }
    }
}

private fun kw(w: Int) = String.format(Locale.GERMANY, "%.1f kW", w / 1000.0)

// ---------------- Benachrichtigungen ----------------

@Composable
fun NotificationsCard(cfg: Settings, update: ((Settings) -> Settings) -> Unit) {
    val n = cfg.notify
    PvCard {
        CardTitle("Benachrichtigungen")
        Spacer8()
        SettingSwitch(
            "Daueranzeige mit PV-Werten", cfg.liveNotification, { v -> update { it.copy(liveNotification = v) } },
            divider = false, sub = "„PV 2,8 kW · Haus 606 W · Akku 78 %“ + Ampel",
        )
        SettingSwitch("Akku voll", n.full, { v -> update { it.copy(notify = it.notify.copy(full = v)) } })
        SettingChoice("Ab Ladestand", n.fullSoc, listOf(90, 95, 98, 100), { "$it %" }, { v -> update { it.copy(notify = it.notify.copy(fullSoc = v)) } }, n.full)
        SettingSwitch("Akku fast leer", n.low, { v -> update { it.copy(notify = it.notify.copy(low = v)) } })
        SettingChoice("Unter Ladestand", n.lowSoc, listOf(5, 10, 15, 20, 25, 30), { "$it %" }, { v -> update { it.copy(notify = it.notify.copy(lowSoc = v)) } }, n.low)
        SettingSwitch("Viel Überschuss", n.surplus, { v -> update { it.copy(notify = it.notify.copy(surplus = v)) } })
        SettingChoice("Ab Überschuss", n.surplusW, listOf(1000, 1500, 2000, 2500, 3000, 4000, 5000), ::kw, { v -> update { it.copy(notify = it.notify.copy(surplusW = v)) } }, n.surplus)
        SettingChoice("mindestens", n.surplusMinutes, listOf(5, 10, 15, 20, 30), { "$it min lang" }, { v -> update { it.copy(notify = it.notify.copy(surplusMinutes = v)) } }, n.surplus)
        SettingSwitch("Nachtruhe 22–7 Uhr", n.quietHours, { v -> update { it.copy(notify = it.notify.copy(quietHours = v)) } })
        Text(
            "Alles aus = keine Meldungen mehr. Der Live-Abruf alle 5 Minuten läuft trotzdem weiter, nur ohne Daueranzeige. " +
                "Bereits sichtbare Hinweise verschwinden sofort beim Ausschalten." +
                if (cfg.liveMode) "" else " Ohne Live-Modus prüft die App nur alle 15–30 Minuten, Hinweise können dann verspätet kommen.",
            style = TextStyle(color = Pv.Sub, fontSize = 13.sp), modifier = Modifier.padding(top = 6.dp),
        )
    }
}

// ---------------- WP Control ----------------

@Composable
fun WpControlCard(
    cfg: Settings, status: HeatPumpStatus, backgroundAllowed: Boolean, pauseText: String?, allowBackground: () -> Unit,
    update: ((Settings) -> Settings) -> Unit,
) {
    PvCard {
        CardTitle("WP Control (Wärmepumpe)")
        Spacer8()
        SettingSwitch(
            "PV-Werte an WP Control senden", cfg.heatPumpLink, { v -> update { it.copy(heatPumpLink = v) } },
            divider = false, sub = "für „PV-Überschuss → Warmwasser“",
        )
        SettingWatts("Senden ab Überschuss", cfg.heatPumpMinSurplusW, { v -> update { it.copy(heatPumpMinSurplusW = v) } }, cfg.heatPumpLink)
        HorizontalDivider(color = Pv.CardBorder)
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
            Text("Akku mindestens", style = TextStyle(color = Pv.Sub, fontSize = 16.sp), modifier = Modifier.weight(1f))
            Text(
                "${HeatPumpGate.MIN_SOC_PCT.toInt()} %",
                style = TextStyle(color = if (cfg.heatPumpLink) Pv.Text else Pv.Sub, fontSize = 16.sp, fontWeight = FontWeight.Bold),
            )
        }
        HeatPumpStatusBox(status)
        if (cfg.heatPumpLink) BackgroundBoxes(backgroundAllowed, pauseText, allowBackground)
    }
}

@Composable
private fun HeatPumpStatusBox(status: HeatPumpStatus) {
    val color = when (status.kind) {
        HeatPumpStatus.Kind.SENT -> Pv.Green
        HeatPumpStatus.Kind.BLOCKED -> Pv.Yellow
        HeatPumpStatus.Kind.NEUTRAL -> Pv.Sub
    }
    InfoBox("● ${status.title}", color, status.lines)
}

@Composable
private fun InfoBox(title: String, color: androidx.compose.ui.graphics.Color, lines: List<String>, top: Int = 4, extra: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(top = top.dp).border(1.dp, color, RoundedCornerShape(14.dp)).padding(12.dp)) {
        Text(title, style = TextStyle(color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold))
        lines.forEach { Text(it, style = TextStyle(color = Pv.Text, fontSize = 14.sp), modifier = Modifier.padding(top = 3.dp)) }
        extra()
    }
}

/** Darf die App im Hintergrund arbeiten, und kamen heute durchgehend Werte an? */
@Composable
private fun BackgroundBoxes(allowed: Boolean, pauseText: String?, allow: () -> Unit) {
    if (!allowed) InfoBox("● Hintergrund eingeschränkt", Pv.Yellow, listOf("Bei ausgeschaltetem Bildschirm kann das Signal zu spät kommen."), top = 10) {
        Button(
            onClick = allow, modifier = Modifier.padding(top = 8.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Pv.Turquoise, contentColor = androidx.compose.ui.graphics.Color(0xFF10201D)),
        ) { Text("Hintergrund erlauben", fontWeight = FontWeight.Bold) }
        Text(
            "In der Liste PV Control antippen und „Nicht zulassen“ (nicht optimieren) wählen.",
            style = TextStyle(color = Pv.Sub, fontSize = 13.sp), modifier = Modifier.padding(top = 6.dp),
        )
    }
    if (pauseText != null) InfoBox("● Abruf hat pausiert", Pv.Yellow, listOf(pauseText), top = 10)
    else if (allowed) InfoBox("Hintergrund erlaubt", Pv.Sub, listOf("Heute keine Pause beim Abrufen"), top = 10)
}

@Composable
private fun Spacer8() = androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 6.dp))

// ---------------- Live-Modus ----------------

@Composable
fun LiveCard(cfg: Settings, update: ((Settings) -> Settings) -> Unit, openBatterySettings: () -> Unit) {
    PvCard {
        CardTitle("Live-Modus")
        Spacer8()
        SettingSwitch("Alle 5 min abrufen", cfg.liveMode, { v -> update { it.copy(liveMode = v) } }, divider = false)
        Text(
            "Solange die Anlage erzeugt, holt die App alle 5 Minuten neue Werte (sonst alle 15, nachts alle 30 Minuten). " +
                "Die stille Daueranzeige mit dem aktuellen Wert schaltest du unter Benachrichtigungen ein oder aus.",
            style = TextStyle(color = Pv.Sub, fontSize = 13.sp),
        )
        Text(
            "Honor/MagicOS: Einstellungen → Akku → App-Start → PV Control → „Manuell verwalten“ und alle Schalter an.",
            style = TextStyle(color = Pv.Sub, fontSize = 13.sp), modifier = Modifier.padding(top = 8.dp),
        )
        TextButton(onClick = openBatterySettings) { Text("App-Einstellungen öffnen", color = Pv.Turquoise) }
    }
}

// ---------------- Preise ----------------

@Composable
fun PricesCard(cfg: Settings, update: ((Settings) -> Settings) -> Unit) {
    val sorted = cfg.tariffs.sortedBy { it.validFrom }
    val current = sorted.last()
    PvCard {
        CardTitle("Preise")
        Spacer8()
        TariffEditor(current, onChange = { t -> update { s -> s.copy(tariffs = s.tariffs.filter { it.validFrom != current.validFrom } + t) } })
        HorizontalDivider(color = Pv.CardBorder)
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
            Text("Grundgebühr einrechnen", style = TextStyle(color = Pv.Text, fontSize = 16.sp), modifier = Modifier.weight(1f))
            Text("nein", style = TextStyle(color = Pv.Sub, fontSize = 16.sp))
        }
        if (sorted.size > 1) {
            HorizontalDivider(color = Pv.CardBorder)
            Text("Frühere Tarife", style = TextStyle(color = Pv.Sub, fontSize = 14.sp), modifier = Modifier.padding(top = 10.dp))
            sorted.dropLast(1).reversed().forEach { t ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "ab ${t.validFrom.format(DATE)}: ${ct(t.priceCt)} / ${ct(t.feedInCt)} ct",
                        style = TextStyle(color = Pv.Text, fontSize = 14.sp), modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { update { s -> s.copy(tariffs = s.tariffs.filter { it.validFrom != t.validFrom }) } }) {
                        Text("Entfernen", color = Pv.Salmon)
                    }
                }
            }
        }
        TextButton(onClick = {
            val today = LocalDate.now()
            if (current.validFrom != today) update { s -> s.copy(tariffs = s.tariffs + current.copy(validFrom = today)) }
        }) { Text("Neuer Tarif ab heute", color = Pv.Turquoise) }
        Text(
            "Ändert sich der Tarif, trägst du einfach einen neuen Preis mit Datum ein. Ältere Tage werden weiter mit dem alten Preis gerechnet.",
            style = TextStyle(color = Pv.Sub, fontSize = 13.sp),
        )
    }
}

private fun ct(v: Double) = String.format(Locale.GERMANY, "%.1f", v)

private fun parseDecimal(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()

@Composable
private fun TariffEditor(t: Tariff, onChange: (Tariff) -> Unit) {
    // Eingaben lokal halten und nur gültige Werte übernehmen (Tippen von „30,“ soll nicht springen)
    var price by remember(t.validFrom) { mutableStateOf(ct(t.priceCt)) }
    var feed by remember(t.validFrom) { mutableStateOf(ct(t.feedInCt)) }
    var date by remember(t.validFrom) { mutableStateOf(t.validFrom.format(DATE)) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PriceField("Strompreis (Bezug)", price, "ct/kWh") { v ->
            price = v; parseDecimal(v)?.takeIf { it in 0.0..200.0 }?.let { onChange(t.copy(priceCt = it)) }
        }
        PriceField("Einspeisevergütung", feed, "ct/kWh") { v ->
            feed = v; parseDecimal(v)?.takeIf { it in 0.0..200.0 }?.let { onChange(t.copy(feedInCt = it)) }
        }
        PriceField("Gültig ab", date, "", KeyboardType.Text) { v ->
            date = v
            runCatching { LocalDate.parse(v.trim(), DATE) }.getOrNull()?.let { if (it != t.validFrom) onChange(t.copy(validFrom = it)) }
        }
    }
}

@Composable
private fun PriceField(label: String, value: String, unit: String, type: KeyboardType = KeyboardType.Decimal, onValue: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onValue, label = { Text(label) }, singleLine = true,
        suffix = { if (unit.isNotEmpty()) Text(unit) },
        keyboardOptions = KeyboardOptions(keyboardType = type),
        modifier = Modifier.fillMaxWidth(),
    )
}

// ---------------- Darstellung & Widgets ----------------

@Composable
fun AppearanceCard(cfg: Settings, update: ((Settings) -> Settings) -> Unit) {
    PvCard {
        CardTitle("Darstellung & Widgets")
        Text("Erscheinungsbild", style = TextStyle(color = Pv.Sub, fontSize = 14.sp), modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Pv.palette.bgBottom).padding(4.dp)) {
            listOf(ThemeMode.HELL, ThemeMode.DUNKEL, ThemeMode.SYSTEM).forEach { m ->
                val on = cfg.theme == m
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (on) Pv.Button else Color.Transparent)
                        .clickable { update { it.copy(theme = m) } }.padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(m.label, style = TextStyle(color = if (on) Pv.Text else Pv.Sub, fontSize = 15.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal))
                }
            }
        }
        Text("„Wie System“ folgt dem Dunkelmodus des Handys, auch für die Widgets.", style = TextStyle(color = Pv.Sub, fontSize = 13.sp), modifier = Modifier.padding(top = 6.dp))
        Text("Akzentfarbe", style = TextStyle(color = Pv.Sub, fontSize = 14.sp), modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Accent.entries.forEach { a ->
                SwatchBox(accentPreview(a), cfg.accent == a, a.label.replace("WP-", "WP-­")) { update { it.copy(accent = a) } }
            }
        }
        Text(
            "Die Akzentfarbe färbt Akku-Symbol, „Ertrag heute“, Balken und Ringe. Erzeugung bleibt immer orange und Verbrauch türkis.",
            style = TextStyle(color = Pv.Sub, fontSize = 13.sp), modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
        )
        SettingSwitch("Ampel im 4×2-Widget", cfg.ampelInWidget, { v -> update { it.copy(ampelInWidget = v) } })
        SettingChoice("Grün ab Überschuss", cfg.ampelGreenW, listOf(500, 1000, 1500, 2000, 3000), ::kw, { v -> update { it.copy(ampelGreenW = v) } })
        SettingChoice("Zeile oben rechts im 4×2", cfg.infoLine, InfoLine.entries.toList(), { it.label }, { v -> update { it.copy(infoLine = v) } })
        SettingChoice("„Stand“ gelb ab", cfg.staleMin, listOf(30, 45, 60, 90), { "$it min" }, { v -> update { it.copy(staleMin = v, offlineMin = maxOf(it.offlineMin, v + 15)) } })
        SettingChoice("„offline“ ab", cfg.offlineMin, listOf(120, 180, 240, 360), { "${it / 60} h" }, { v -> update { it.copy(offlineMin = v) } })
    }
}

private fun accentPreview(a: Accent): List<Color> = when (a) {
    Accent.VERLAUF -> listOf(Color(0xFF7FD6C2), Color(0xFFF4C45C), Color(0xFFEE7448))
    Accent.TUERKIS -> listOf(Color(0xFF6FD6B8))
    Accent.SONNE -> listOf(Color(0xFFF4C95D))
    Accent.ORANGE -> listOf(Color(0xFFF07F4F))
    Accent.BLAULILA -> listOf(Color(0xFF7AA7FF), Color(0xFFB48CFF))
}
