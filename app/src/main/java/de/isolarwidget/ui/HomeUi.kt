package de.isolarwidget.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.isolarwidget.data.home.HomeAccess
import de.isolarwidget.logic.HomeReading
import de.isolarwidget.logic.LiveCompare
import de.isolarwidget.ui.theme.Pv
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ergebnis von „Verbindung testen“: entweder Messwerte oder ein Grund, warum es nicht ging. */
data class HomeTestResult(val reading: HomeReading?, val device: String, val error: String?)

/** Einstellung „Zu Hause direkt auslesen“. */
@Composable
fun HomeModeCard(a: HomeAccess, onEdit: (HomeAccess) -> Unit, onEnable: (Boolean) -> Unit, onTest: () -> Unit) = PvCard {
    CardTitle("Zu Hause direkt auslesen")
    SettingSwitch(
        "Direkt vom Wechselrichter", a.enabled, { on -> if (!on || a.pin != null) onEnable(on) else onTest() },
        divider = false, sub = "Beim Tippen auf Aktualisieren, zu Hause oder über VPN. Sonst Cloud",
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(a.host, { onEdit(a.copy(host = it)) }, label = { Text("Adresse des Moduls") }, singleLine = true,
            placeholder = { Text("192.168.178.85") }, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false))
        OutlinedTextField(a.user, { onEdit(a.copy(user = it)) }, label = { Text("Benutzer") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
        OutlinedTextField(a.password, { onEdit(a.copy(password = it)) }, label = { Text("Passwort") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        Text("Das Passwort bleibt verschlüsselt auf diesem Handy. PV Control liest nur und ändert nichts an der Anlage.",
            color = Pv.Sub, fontSize = 13.sp)
        GradientButton("Verbindung testen", enabled = a.host.isNotBlank() && a.user.isNotBlank() && a.password.isNotBlank(), onClick = onTest)
    }
}

@Composable
fun HomeTestScreen(result: HomeTestResult?, busy: Boolean, enabled: Boolean, onEnable: () -> Unit, onRetry: () -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val clipboard = LocalClipboardManager.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 600.dp).fillMaxSize().verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                "‹ Verbindung testen", color = Pv.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onBack).padding(6.dp),
            )
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = Pv.Turquoise, trackColor = Pv.Tile)
                Text("Frage das Modul …", color = Pv.Sub, fontSize = 13.sp)
            }
            result?.error?.let {
                PvCard { CardTitle("Nicht verbunden"); Text(it, color = Pv.Salmon, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 4.dp)) }
            }
            result?.reading?.let { r ->
                PvCard {
                    CardTitle(if (r.complete) "Verbunden" else "Verbunden, aber nicht vollständig")
                    Text("Direkt vom Wechselrichter · gemessen ${clock(r.atMs)}", color = Pv.Sub, fontSize = 13.sp, modifier = Modifier.padding(top = 3.dp, bottom = 8.dp))
                    ValueRow("PV", Format.power(r.pvW), r.pvW != null)
                    ValueRow(if (r.calculatedFromW != null) "Haus (berechnet)" else "Haus", Format.power(r.loadW), r.loadW != null)
                    if (r.socPct != null) ValueRow("Akku", LiveCompare.batteryText(r.batteryW), r.batteryW != null)
                    ValueRow(if (r.calculatedFromW != null) "Netz (berechnet)" else "Netz", LiveCompare.gridText(r.gridW), r.gridW != null)
                    if (r.socPct != null) ValueRow("Ladestand", Format.percent(r.socPct), true)
                    HorizontalDivider(color = Pv.CardBorder)
                    Text(
                        if (r.complete) "Vergleiche die Werte mit der iSolarCloud-App, sie ist bis zu 10 Minuten älter. Passen sie, schalte den Direktabruf ein."
                        else "Es fehlt: ${r.missing.joinToString()}. Der Direktabruf bleibt deshalb aus, das Widget nimmt weiter die Cloud.",
                        color = Pv.Text, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(vertical = 10.dp),
                    )
                    if (r.complete) {
                        if (enabled) Text("● Direktabruf ist eingeschaltet", color = Pv.Green, fontSize = 14.sp)
                        else GradientButton("Werte passen, einschalten", enabled = !busy, onClick = onEnable)
                    }
                }
                PvCard {
                    CardTitle("Rohdaten vom Modul")
                    r.raw.forEach { p ->
                        HorizontalDivider(color = Pv.CardBorder)
                        Row(Modifier.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(HomeReading.label(p.name), Modifier.weight(1f), color = Pv.Sub, fontSize = 12.sp)
                            Text("${p.value} ${p.unit}".trim(), color = Pv.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
            if (result != null || !busy) Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                SoftButton("Nochmal", Modifier.weight(1f)) { if (!busy) onRetry() }
                if (result != null) SoftButton("Kopieren", Modifier.weight(1f)) { clipboard.setText(AnnotatedString(homeTestText(result))) }
            }
        }
    }
}

@Composable
private fun ValueRow(label: String, value: String, ok: Boolean) {
    HorizontalDivider(color = Pv.CardBorder)
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (ok) "✓" else "✕", Modifier.width(26.dp), color = if (ok) Pv.Turquoise else Pv.Salmon, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(label, Modifier.weight(1f), color = Pv.Text, fontSize = 15.sp)
        Text(if (ok) value else "nicht geliefert", color = if (ok) Pv.Text else Pv.Salmon, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

private fun clock(ms: Long) = SimpleDateFormat("HH:mm:ss", Locale.GERMANY).format(Date(ms))

/** Text zum Kopieren; enthält weder Adresse noch Benutzer oder Passwort. */
fun homeTestText(t: HomeTestResult): String = buildString {
    append("Verbindungstest Heimnetz, PV Control ${Format.appVersion}\n")
    t.error?.let { append("Fehler: $it\n") }
    t.reading?.let { r ->
        append("Gemessen ${clock(r.atMs)} · ${t.device}\n")
        append("PV ${Format.power(r.pvW)} · Haus ${Format.power(r.loadW)} · Akku ${LiveCompare.batteryText(r.batteryW)} · Netz ${LiveCompare.gridText(r.gridW)} · Ladestand ${Format.percent(r.socPct)}\n")
        r.balanceErrorW?.let { append("Kontrolle Haus − PV + Akku: weicht ${Math.round(it)} W vom gemessenen Netz ab\n") }
        r.basis?.let { append("Rechnung: $it\n") }
        append("\n").append(r.raw.joinToString("\n") { "${it.name} = ${it.value} ${it.unit}".trim() })
    }
}
