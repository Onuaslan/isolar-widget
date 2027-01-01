package de.isolarwidget.logic

import de.isolarwidget.data.cache.PvValues

/**
 * Darf WP Control (Wärmepumpe) das Signal bekommen? Nur wenn genug PV-Überschuss da ist UND der Akku
 * mindestens [MIN_SOC_PCT] % hat. Fehlt einer der Werte, wird nichts gesendet.
 */
object HeatPumpGate {
    const val MIN_SOC_PCT = 20.0
    /** Wie der Startwert der Automatik in WP Control. */
    const val DEFAULT_MIN_SURPLUS_W = 1500

    /**
     * Was die PV über den Hausverbrauch hinaus liefert (W): Einspeisung plus Akku-Ladung, abzüglich Netzbezug
     * und Akku-Entladung. Die Ladung zählt mit, weil bei halbvollem Akku sonst kaum eingespeist wird.
     */
    fun surplusW(v: PvValues): Double? = v.gridPowerW?.let { (v.batteryPowerW ?: 0.0) - it }

    fun maySend(v: PvValues, minSurplusW: Int): Boolean {
        val soc = v.batterySocPct ?: return false
        val surplus = surplusW(v) ?: return false
        return soc >= MIN_SOC_PCT && enoughSurplus(surplus, minSurplusW)
    }

    fun enoughSurplus(surplusW: Double, minSurplusW: Int) = surplusW > 0 && surplusW >= minSurplusW
}
