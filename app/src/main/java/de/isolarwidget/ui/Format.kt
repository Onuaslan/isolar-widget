package de.isolarwidget.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

object Format {
    fun power(w: Double?): String = when {
        w == null -> "–"
        abs(w) >= 1000 -> String.format(Locale.GERMANY, "%.2f kW", w / 1000)
        // auf ganze Watt runden, damit nie „-0 W“ erscheint
        else -> String.format(Locale.GERMANY, "%d W", Math.round(w))
    }

    /** + Bezug / − Einspeisung, mit Richtung im Text. */
    fun grid(w: Double?): String = when {
        w == null -> "–"
        w > 0 -> "+${power(w)} Bezug"
        w < 0 -> "−${power(-w)} Einsp."
        else -> "0 W"
    }

    /** Zahl ohne Einheit, z. B. "5,43". */
    fun number(k: Double?): String = k?.let { String.format(Locale.GERMANY, "%.2f", it) } ?: "–"

    fun number1(k: Double?): String = k?.let { String.format(Locale.GERMANY, "%.1f", it) } ?: "–"

    /** Kurzform fürs Widget: "+1,2 kW" (Bezug) / "−800 W" (Einspeisung). */
    fun gridShort(w: Double?): String = when {
        w == null -> "–"
        w > 0 -> "+${power(w)}"
        w < 0 -> "−${power(-w)}"
        else -> "0 W"
    }

    /**
     * Text zur Ampel. Lang: „Überschuss 1,9 kW“, „Bezug 1,2 kW“, „Akku versorgt 1,2 kW“.
     * Kurz (neben der Pille im 4×3): „1,9 kW übrig“, „1,2 kW Bezug“, „1,2 kW aus Akku“.
     */
    fun ampel(a: de.isolarwidget.logic.AmpelState, short: Boolean = false): String {
        val p = when (a.ampel) {
            de.isolarwidget.logic.Ampel.GRUEN, de.isolarwidget.logic.Ampel.GELB -> powerShort(a.surplusW)
            else -> powerShort(a.deficitW)
        }
        return when (a.ampel) {
            de.isolarwidget.logic.Ampel.GRUEN -> if (short) "$p übrig" else "Überschuss $p"
            de.isolarwidget.logic.Ampel.GELB -> if (short) "$p knapp" else "Knapp $p"
            de.isolarwidget.logic.Ampel.GRAU -> "nicht aktuell"
            de.isolarwidget.logic.Ampel.ROT -> when (a.deficit) {
                de.isolarwidget.logic.Deficit.NETZ -> if (short) "$p Bezug" else "Bezug $p"
                de.isolarwidget.logic.Deficit.AKKU -> if (short) "$p aus Akku" else "Akku versorgt $p"
                de.isolarwidget.logic.Deficit.UNBEKANNT -> "kein Überschuss"
            }
        }
    }

    /** Kurz mit einer Nachkommastelle: "2,8 kW" bzw. "606 W" (Widget, Hinweise, Kachel). */
    fun powerShort(w: Double?): String = when {
        w == null -> "–"
        abs(w) >= 1000 -> String.format(Locale.GERMANY, "%.1f kW", w / 1000)
        // auf ganze Watt runden, damit nie „-0 W“ erscheint
        else -> String.format(Locale.GERMANY, "%d W", Math.round(w))
    }

    /** "1,54 €" bzw. "1.127 €" ab 1.000 €. */
    fun euro(e: Double?): String = when {
        e == null -> "–"
        abs(e) >= 1000 -> String.format(Locale.GERMANY, "%,.0f €", e)
        else -> String.format(Locale.GERMANY, "%.2f €", e)
    }

    /** kWh mit Tausenderpunkt ab 1.000: "6.842" bzw. "31,6". */
    fun energy(k: Double?): String = when {
        k == null -> "–"
        abs(k) >= 1000 -> String.format(Locale.GERMANY, "%,.0f", k)
        abs(k) >= 100 -> String.format(Locale.GERMANY, "%.0f", k)
        else -> String.format(Locale.GERMANY, "%.1f", k)
    }

    /** "+13 %" / "−4 %". */
    fun change(p: Double?): String = when {
        p == null -> ""
        p >= 0 -> String.format(Locale.GERMANY, "+%.0f %%", p)
        else -> String.format(Locale.GERMANY, "−%.0f %%", -p)
    }

    fun percent(p: Double?): String = p?.let { String.format(Locale.GERMANY, "%.0f %%", it) } ?: "–"

    fun kwh(k: Double?): String = k?.let { String.format(Locale.GERMANY, "%.1f kWh", it) } ?: "–"

    fun time(epochMs: Long?): String =
        epochMs?.let { SimpleDateFormat("HH:mm", Locale.GERMANY).format(Date(it)) } ?: "--:--"
}
