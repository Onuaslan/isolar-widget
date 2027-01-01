package de.isolarwidget.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

object Format {
    /** „1.0.0 (69)“: Versionsname und Build-Nummer (= Versionscode in der Play Console). */
    val appVersion: String get() = "${de.isolarwidget.BuildConfig.VERSION_NAME} (${de.isolarwidget.BuildConfig.VERSION_CODE})"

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

    /**
     * Woher und von wann die gezeigten Werte sind: „Live 12:49“ (direkt vom Modul im Heimnetz), „Werte von 12:45“ (Messzeit
     * aus iSolarCloud) oder „Stand 12:49“ (nur die Abrufzeit bekannt).
     */
    fun stand(s: de.isolarwidget.data.cache.PvSnapshot): String {
        val v = s.values
        return when {
            v?.fromHome == true -> "Live ${time(v.measuredAtMs ?: s.lastUpdatedEpochMs)}"
            v?.measuredAtMs != null -> "Werte von ${time(v.measuredAtMs)}"
            else -> "Stand ${time(s.lastUpdatedEpochMs)}"
        }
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
     * Zeile zur Ampel: „Einspeisung 1,8 kW“, „Netzbezug 2,0 kW“, „Aus Batterie 900 W“, „In Batterie 1,1 kW“,
     * „Ausgeglichen“, „Netzwert fehlt“, „nicht aktuell“. [short] bleibt für Aufrufer erhalten, Texte sind schon kurz.
     */
    @Suppress("UNUSED_PARAMETER")
    fun ampel(a: de.isolarwidget.logic.AmpelState, short: Boolean = false): String {
        val p = powerShort(a.powerW)
        return when (a.flow) {
            de.isolarwidget.logic.PowerFlow.EINSPEISUNG -> "Einspeisung $p"
            de.isolarwidget.logic.PowerFlow.NETZBEZUG -> "Netzbezug $p"
            de.isolarwidget.logic.PowerFlow.AUS_BATTERIE -> "Aus Batterie $p"
            de.isolarwidget.logic.PowerFlow.IN_BATTERIE -> "In Batterie $p"
            de.isolarwidget.logic.PowerFlow.AUSGEGLICHEN -> "Ausgeglichen"
            de.isolarwidget.logic.PowerFlow.KEIN_NETZWERT -> "Netzwert fehlt"
            de.isolarwidget.logic.PowerFlow.NICHT_AKTUELL -> "nicht aktuell"
        }
    }

    /** Große Überschrift zur Ampel („Jetzt“-Widget, 4×3 ohne Prognose). */
    fun ampelHeadline(a: de.isolarwidget.logic.AmpelState): String = when (a.flow) {
        de.isolarwidget.logic.PowerFlow.EINSPEISUNG -> "Einspeisung"
        de.isolarwidget.logic.PowerFlow.NETZBEZUG -> "Netzbezug"
        de.isolarwidget.logic.PowerFlow.AUS_BATTERIE -> "Aus Batterie"
        de.isolarwidget.logic.PowerFlow.IN_BATTERIE -> "In Batterie"
        de.isolarwidget.logic.PowerFlow.AUSGEGLICHEN -> "Ausgeglichen"
        de.isolarwidget.logic.PowerFlow.KEIN_NETZWERT -> "Keine Daten"
        de.isolarwidget.logic.PowerFlow.NICHT_AKTUELL -> "Nicht aktuell"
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
