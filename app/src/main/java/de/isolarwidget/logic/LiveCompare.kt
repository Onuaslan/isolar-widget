package de.isolarwidget.logic

import de.isolarwidget.data.cache.PvValues
import de.isolarwidget.ui.Format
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
    val points: List<RawPoint> = emptyList(),
)

enum class LiveStatus { GLEICH, ANDERS, UNKLAR }

data class LiveRow(val label: String, val widget: String, val cloud: String, val status: LiveStatus, val note: String? = null)

data class LiveReason(val title: String, val text: String, val detail: String? = null)

object LiveCompare {
    const val NO_LIVE = "kein Live-Wert"

    /** Bis hier gelten zwei Leistungen als gleich: 50 W oder 10 %, je nachdem, was größer ist. */
    fun samePower(a: Double, b: Double): Boolean = abs(a - b) <= max(50.0, 0.1 * max(abs(a), abs(b)))

    fun rows(v: PvValues?, f: LiveFresh): List<LiveRow> = listOf(
        power("PV", v?.pvPowerW, f.pvW),
        power("Haus", v?.loadPowerW, f.loadW),
        soc(v?.batterySocPct, f.socPct),
    ) + listOfNotNull(battery(v, f).takeIf { v?.batterySocPct != null || f.socPct != null }) + listOf(
        grid(v, f),
    )

    private fun power(label: String, w: Double?, c: Double?): LiveRow {
        val s = if (w == null || c == null) LiveStatus.UNKLAR else if (samePower(w, c)) LiveStatus.GLEICH else LiveStatus.ANDERS
        return LiveRow(label, Format.power(w), Format.power(c), s, changed(s))
    }

    private fun soc(w: Double?, c: Double?): LiveRow {
        val s = if (w == null || c == null) LiveStatus.UNKLAR else if (abs(w - c) <= 2.0) LiveStatus.GLEICH else LiveStatus.ANDERS
        return LiveRow("Akku %", Format.percent(w), Format.percent(c), s, changed(s))
    }

    private fun battery(v: PvValues?, f: LiveFresh): LiveRow {
        val w = v?.batteryPowerW; val c = f.batteryW
        val s = if (w == null || c == null) LiveStatus.UNKLAR else if (samePower(w, c)) LiveStatus.GLEICH else LiveStatus.ANDERS
        return LiveRow("Akku W", batteryText(w), batteryText(c), s, changed(s))
    }

    /** Akku-Leistung mit Richtung: „lädt 389 W“, „gibt 800 W“, „0 W“. */
    fun batteryText(w: Double?): String = when {
        w == null -> "–"
        Math.round(w) == 0L -> "0 W"
        w > 0 -> "lädt ${Format.power(w)}"
        else -> "gibt ${Format.power(-w)}"
    }

    private fun changed(s: LiveStatus) =
        if (s == LiveStatus.ANDERS) "Kann sich seit dem Stand des Widgets geändert haben." else null

    fun gridText(w: Double?): String = when {
        w == null -> "–"
        Math.round(w) == 0L -> "0 W"
        w > 0 -> "${Format.power(w)} Bezug"
        else -> "${Format.power(-w)} Einsp."
    }

    private fun grid(v: PvValues?, f: LiveFresh): LiveRow {
        val w = v?.gridPowerW
        val calculated = if (f.gridW == null) GridBalance.gridW(f.pvW, f.loadW, f.batteryW, f.socPct != null) else null
        val c = f.gridW ?: calculated
        val s = if (w == null || c == null) LiveStatus.UNKLAR else if (samePower(w, c)) LiveStatus.GLEICH else LiveStatus.ANDERS
        val calc = calculated?.let {
            "Berechnet, iSolarCloud liefert keinen Live-Netzwert:\n" + balanceText(f.pvW!!, f.loadW!!, f.batteryW, it)
        }
        return LiveRow("Netz", gridText(w), if (c == null) NO_LIVE else gridText(c), s,
            listOfNotNull(calc, changed(s)).joinToString("\n").ifEmpty { null })
    }

    /** „Haus 1,37 kW − PV 807 W + Akku 0 W = 567 W Bezug“ */
    fun balanceText(pvW: Double, loadW: Double, batteryW: Double?, gridW: Double): String {
        val batt = when {
            batteryW == null -> ""
            batteryW < 0 && Math.round(batteryW) != 0L -> " − Akku gibt ${Format.power(-batteryW)}"
            Math.round(batteryW) == 0L -> " + Akku 0 W"
            else -> " + Akku lädt ${Format.power(batteryW)}"
        }
        return "Haus ${Format.power(loadW)} − PV ${Format.power(pvW)}$batt = ${gridText(gridW)}"
    }

    /** Erklärt, woher der Netzwert im Widget stammt. */
    fun reason(v: PvValues?, updatedMs: Long?): LiveReason {
        val w = v?.gridPowerW ?: return LiveReason(
            "Warum fehlt der Netzwert?",
            "iSolarCloud hat beim letzten Abruf keinen Live-Netzwert geliefert, und für die Berechnung fehlte PV, Haus oder Akku.",
        )
        val title = "Woher kommen die ${Format.power(abs(w))}?"
        if (v.fromHome && v.gridCalculated) return LiveReason(title, "Live am Wechselrichter gemessen um ${Format.time(v.measuredAtMs ?: updatedMs)}. " +
            "Das Netz ist daraus berechnet, iSolarCloud hinkt einige Minuten hinterher:", v.gridBasis)
        if (v.fromHome) return LiveReason(title, "Direkt vom Wechselrichter im Heimnetz gemessen um ${Format.time(v.measuredAtMs ?: updatedMs)}. " +
            "iSolarCloud hinkt einige Minuten hinterher, Unterschiede sind hier deshalb normal.")
        if (!v.gridCalculated) return LiveReason(title, "Live-Wert von iSolarCloud, abgerufen um ${Format.time(updatedMs)}.")
        return LiveReason(title, "Berechnet aus den Live-Werten von ${Format.time(updatedMs)}, weil iSolarCloud keinen Netzwert liefert:", v.gridBasis)
    }
}
