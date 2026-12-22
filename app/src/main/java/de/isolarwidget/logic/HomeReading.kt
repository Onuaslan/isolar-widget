package de.isolarwidget.logic

import de.isolarwidget.data.cache.PvValues
import kotlin.math.abs

/*
 * Heimnetz-Modus: Messwerte, die das Kommunikationsmodul (WiNet-S) am Wechselrichter selbst liefert. Reine Logik ohne Android.
 */

/** Ein Messwert so, wie das Modul ihn schickt, z. B. I18N_COMMON_TOTAL_DCPOWER / 2.800 / kW. */
data class HomePoint(val name: String, val value: String, val unit: String)

/** Eine Messung direkt vom Modul. Netz: + Bezug / − Einspeisung, Akku: + laden / − entladen. */
data class HomeReading(
    val atMs: Long,
    val pvW: Double?,
    val loadW: Double?,
    val gridW: Double?,
    val batteryW: Double?,
    val socPct: Double?,
    val raw: List<HomePoint> = emptyList(),
) {
    /** Was für Widget und Ampel fehlt; leer = das Modul liefert alles Nötige. */
    val missing: List<String> = listOfNotNull(
        "PV".takeIf { pvW == null }, "Haus".takeIf { loadW == null }, "Netz".takeIf { gridW == null },
        "Akku".takeIf { socPct != null && batteryW == null },
    )
    val complete: Boolean get() = missing.isEmpty()

    /** Bilanz-Kontrolle: Haus − PV + Akku müsste ungefähr das gemessene Netz ergeben; Abweichung in W. */
    val balanceErrorW: Double?
        get() = GridBalance.gridW(pvW, loadW, batteryW, socPct != null)?.let { calc -> gridW?.let { abs(it - calc) } }

    /** Leistungen und Ladestand vom Modul, Tageswerte (kWh) bleiben aus der Cloud. */
    fun mergeInto(cloud: PvValues?): PvValues = (cloud ?: PvValues(null, null, null, null)).copy(
        pvPowerW = pvW, loadPowerW = loadW, gridPowerW = gridW, batteryPowerW = batteryW,
        batterySocPct = socPct ?: cloud?.batterySocPct, batteryMeasured = batteryW != null,
        gridCalculated = false, gridBasis = null, fromHome = true, measuredAtMs = atMs,
    )

    companion object {
        const val PV = "I18N_COMMON_TOTAL_DCPOWER"
        const val LOAD = "I18N_COMMON_LOAD_TOTAL_ACTIVE_POWER"
        const val BUY = "I18N_CONFIG_KEY_4060"
        const val FEED = "I18N_COMMON_FEED_NETWORK_TOTAL_ACTIVE_POWER"
        const val CHARGE = "I18N_CONFIG_KEY_3907"
        const val DISCHARGE = "I18N_CONFIG_KEY_3921"
        const val SOC = "I18N_COMMON_BATTERY_SOC"

        private val LABELS = mapOf(
            PV to "PV-Leistung", LOAD to "Hausverbrauch", BUY to "Netzbezug", FEED to "Einspeisung",
            CHARGE to "Akku lädt", DISCHARGE to "Akku gibt ab", SOC to "Ladestand",
        )

        /** Lesbarer Name für bekannte Messwerte, sonst der Schlüssel des Moduls ohne Vorsatz. */
        fun label(name: String): String = LABELS[name] ?: name.removePrefix("I18N_COMMON_").removePrefix("I18N_CONFIG_")

        fun of(atMs: Long, points: List<HomePoint>): HomeReading {
            val by = points.associateBy { it.name }
            fun watt(key: String): Double? {
                val p = by[key] ?: return null
                val n = p.value.trim().toDoubleOrNull() ?: return null
                return when (p.unit.trim()) { "kW" -> n * 1000; "W" -> n; "MW" -> n * 1_000_000; else -> null }
            }
            /** Zwei Zähler je Richtung → ein Wert mit Vorzeichen; null nur, wenn beide fehlen. */
            fun signed(plus: String, minus: String): Double? {
                val a = watt(plus); val b = watt(minus)
                return if (a == null && b == null) null else (a ?: 0.0) - (b ?: 0.0)
            }
            return HomeReading(
                atMs, watt(PV), watt(LOAD), signed(BUY, FEED), signed(CHARGE, DISCHARGE),
                by[SOC]?.value?.trim()?.toDoubleOrNull()?.takeIf { it in 0.0..100.0 }, points,
            )
        }

        /** Nur Adressen im eigenen Heimnetz: So geht das Passwort nie ins Internet. */
        fun privateHost(input: String): String? {
            val h = input.trim().removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore(':')
            val p = h.split('.').map { s -> s.toIntOrNull()?.takeIf { it in 0..255 && s == it.toString() } ?: return null }
            if (p.size != 4) return null
            val ok = p[0] == 10 || (p[0] == 172 && p[1] in 16..31) || (p[0] == 192 && p[1] == 168)
            return h.takeIf { ok }
        }
    }
}

/** Findet heraus, von wann Cloud-Werte wirklich sind. iSolarCloud schreibt dazu keine Uhrzeit, nur 5-Minuten-Stände. */
object CloudTime {
    const val STEP_MS = 5 * 60_000L

    data class Frame(val ms: Long, val pvW: Double?, val loadW: Double?)

    /**
     * Gleiche Werte in der 5-Minuten-Reihe → deren Uhrzeit. Sind die Live-Werte neuer als die Reihe, kommt nur der nächste
     * 5-Minuten-Stand infrage, solange noch kein zweiter möglich ist. Sonst null (dann wird nichts behauptet).
     */
    fun measuredAt(pvW: Double?, loadW: Double?, frames: List<Frame>, nowMs: Long): Long? {
        if (pvW == null || loadW == null) return null
        val known = frames.filter { it.pvW != null && it.loadW != null && it.ms <= nowMs }.sortedByDescending { it.ms }
        known.firstOrNull { abs(it.pvW!! - pvW) < 1.0 && abs(it.loadW!! - loadW) < 1.0 }?.let { return it.ms }
        val next = (known.firstOrNull() ?: return null).ms + STEP_MS
        return next.takeIf { nowMs in next until next + STEP_MS }
    }
}
