package de.isolarwidget.logic

import de.isolarwidget.data.cache.PvValues
import de.isolarwidget.ui.Format
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/*
 * Live-Prüfung: Widget-Stand gegen frische Werte von iSolarCloud. Reine Logik ohne Android, ändert keine Werte.
 */

/** Ein Messpunkt so, wie iSolarCloud ihn liefert; [value] null = nicht geliefert. */
data class RawPoint(val id: String, val name: String, val value: String?)

/** Frisch abgerufene Werte. Netz: + Bezug / − Einspeisung, Akku: + laden / − entladen. */
data class LiveFresh(
    val atMs: Long,
    val pvW: Double?,
    val loadW: Double?,
    val socPct: Double?,
    /** Momentaner Netzwert; null, wenn weder Anlage noch Gerät einen liefern. */
    val gridW: Double?,
    val batteryW: Double?,
    /** false = Akkuleistung nur als Mittel aus den Tageszählern. */
    val batteryLive: Boolean,
    val points: List<RawPoint> = emptyList(),
)

enum class LiveStatus { GLEICH, ANDERS, UNKLAR }

data class LiveRow(val label: String, val widget: String, val cloud: String, val status: LiveStatus, val note: String? = null)

data class LiveReason(val title: String, val text: String, val detail: String? = null)

object LiveCompare {
    /** Bis hier gelten zwei Leistungen als gleich: 50 W oder 10 %, je nachdem, was größer ist. */
    fun samePower(a: Double, b: Double): Boolean = abs(a - b) <= max(50.0, 0.1 * max(abs(a), abs(b)))

    fun rows(v: PvValues?, f: LiveFresh): List<LiveRow> = listOf(
        power("PV", v?.pvPowerW, f.pvW),
        power("Haus", v?.loadPowerW, f.loadW),
        soc(v?.batterySocPct, f.socPct),
        grid(v, f),
    )

    private fun power(label: String, w: Double?, c: Double?): LiveRow {
        val s = if (w == null || c == null) LiveStatus.UNKLAR else if (samePower(w, c)) LiveStatus.GLEICH else LiveStatus.ANDERS
        return LiveRow(label, Format.power(w), Format.power(c), s, changed(s))
    }

    private fun soc(w: Double?, c: Double?): LiveRow {
        val s = if (w == null || c == null) LiveStatus.UNKLAR else if (abs(w - c) <= 2.0) LiveStatus.GLEICH else LiveStatus.ANDERS
        return LiveRow("Akku", Format.percent(w), Format.percent(c), s, changed(s))
    }

    private fun changed(s: LiveStatus) =
        if (s == LiveStatus.ANDERS) "Kann sich seit dem Stand des Widgets geändert haben." else null

    fun gridText(w: Double?): String = when {
        w == null -> "–"
        Math.round(w) == 0L -> "0 W"
        w > 0 -> "${Format.power(w)} Bezug"
        else -> "${Format.power(-w)} Einsp."
    }

    /** Netz aus der Energiebilanz: Haus + Akku-Ladung − PV. Unbekannter Akku zählt als 0. */
    fun controlW(f: LiveFresh): Double? {
        val pv = f.pvW ?: return null
        val load = f.loadW ?: return null
        return load + (f.batteryW ?: 0.0) - pv
    }

    private fun grid(v: PvValues?, f: LiveFresh): LiveRow {
        val w = v?.gridPowerW
        if (f.gridW != null) {
            val s = if (w == null) LiveStatus.UNKLAR else if (samePower(w, f.gridW)) LiveStatus.GLEICH else LiveStatus.ANDERS
            return LiveRow("Netz", gridText(w), gridText(f.gridW), s, changed(s))
        }
        val control = controlW(f)
        val status = when {
            w == null || control == null -> LiveStatus.UNKLAR
            samePower(w, control) -> LiveStatus.GLEICH
            // Ohne Akkuwert kann die Abweichung auch vom Laden/Entladen kommen
            f.batteryW == null -> LiveStatus.UNKLAR
            else -> LiveStatus.ANDERS
        }
        val note = control?.let {
            val b = f.batteryW
            val batt = when {
                b == null || Math.round(b) == 0L -> ""
                b > 0 -> " − Akku lädt ${Format.power(b)}"
                else -> " + Akku gibt ${Format.power(-b)}"
            }
            "Kontrolle: PV ${Format.power(f.pvW)} − Haus ${Format.power(f.loadW)}$batt = ${gridText(it)}" + when {
                b == null -> "\n(ohne Akku gerechnet, kann deshalb abweichen)"
                !f.batteryLive -> "\n(Akku als Durchschnitt der letzten Minuten)"
                else -> ""
            }
        }
        return LiveRow("Netz", gridText(w), "kein Live-Wert", status, note)
    }

    /** Erklärt, woher der Netzwert im Widget stammt. */
    fun reason(v: PvValues?, updatedMs: Long?): LiveReason {
        val w = v?.gridPowerW ?: return LiveReason(
            "Warum fehlt der Netzwert?",
            "iSolarCloud hat beim letzten Abruf weder einen Live-Wert noch brauchbare Zählerstände geliefert.",
        )
        val title = "Woher kommen die ${Format.power(abs(w))}?"
        if (!v.gridFromCounters) return LiveReason(title, "Live-Wert von iSolarCloud, abgerufen um ${Format.time(updatedMs)}.")
        return LiveReason(
            title, "Kein Messwert von jetzt, sondern ein Durchschnitt aus den Tageszählern:",
            v.gridBasis?.let { "$it = ${Format.power(abs(w))}" } ?: "Der genaue Zeitraum steht nach dem nächsten Abruf des Widgets hier.",
        )
    }

    /** „11:28 → 11:58: +29 Wh Bezug in 30 min“ */
    fun basisText(fromMs: Long, toMs: Long, buyKwh: Double, feedKwh: Double, zone: ZoneId = ZoneId.systemDefault()): String {
        val tf = DateTimeFormatter.ofPattern("HH:mm")
        fun t(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).format(tf)
        fun wh(k: Double) = String.format(Locale.GERMANY, "%,d Wh", Math.round(k * 1000))
        val parts = listOfNotNull(
            "+${wh(buyKwh)} Bezug".takeIf { buyKwh > 0 || feedKwh <= 0 },
            "+${wh(feedKwh)} Einspeisung".takeIf { feedKwh > 0 },
        )
        return "${t(fromMs)} → ${t(toMs)}: ${parts.joinToString(", ")} in ${Math.round((toMs - fromMs) / 60_000.0)} min"
    }
}
