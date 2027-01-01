package de.isolarwidget.logic

import de.isolarwidget.data.cache.DayCurve
import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.data.cache.PvValues
import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.roundToInt

/** Was die Anlage gerade wirklich liefert, passend für die Wasch-Empfehlung. */
data class LivePower(
    val pvW: Double,
    /** Was über den Hausverbrauch hinaus da ist (Einspeisung + Akku-Ladung − Bezug − Entladung). */
    val surplusW: Double,
    val loadW: Double?,
    /** Mittlere PV-Leistung der letzten ≈ 30 min aus der Tageskurve, null = unbekannt. */
    val recentPvW: Double? = null,
)

/**
 * Wasch-Empfehlung nach dem Ist-Stand: Was die Anlage gerade liefert, geht vor Wetterbericht, wenn beide
 * auseinanderliegen. Ohne frische Werte bleibt es bei der Prognose.
 */
object WashNow {
    /** Ältere Messwerte sagen nichts über „jetzt“ aus (gleiche Grenze wie bei der Ampel). */
    const val MAX_AGE_MS = Surplus.MAX_AGE_MS

    /** Leistung (W), die für „Jetzt waschen“ übrig sein muss. Ab der Hälfte heißt es „Waschen geht“. */
    fun needW(strictness: Strictness): Double = SunForecast.needKw(strictness) * 1000

    /** Cloud-Werte aus dem Cache, null wenn sie fehlen oder zu alt sind. Live-Werte nach „Aktualisieren“ zählen hier nicht. */
    fun live(s: PvSnapshot, now: LocalDateTime, nowMs: Long): LivePower? {
        val v = s.cloudValues ?: return null
        val at = v.measuredAtMs ?: s.lastUpdatedEpochMs ?: return null
        if (nowMs - at > MAX_AGE_MS) return null
        val pv = v.pvPowerW ?: return null
        return LivePower(pv, surplusW(v) ?: return null, v.loadPowerW, recentPvW(s.curve, now))
    }

    /** Aus Netz und Akku; fehlt der Netzwert, bleibt PV − Haus (dieselbe Energiebilanz). */
    private fun surplusW(v: PvValues): Double? = HeatPumpGate.surplusW(v)
        ?: v.pvPowerW?.let { pv -> v.loadPowerW?.let { pv - it } }

    /** Mittel der letzten zwei Viertelstunden-Werte, höchstens 45 min alt. */
    fun recentPvW(curve: DayCurve, now: LocalDateTime): Double? {
        if (curve.date != now.toLocalDate().toString()) return null
        val slot = (now.hour * 60 + now.minute) / 15
        return (maxOf(0, slot - 3)..slot).mapNotNull { curve.pv.getOrNull(it) }.takeLast(2)
            .takeIf { it.isNotEmpty() }?.average()
    }

    /**
     * Prognose-Empfehlung [forecast] mit dem Ist-Stand abgleichen.
     * Ein kurzer Sonnenblick oder eine einzelne Wolke ändert nichts, dafür sorgt [LivePower.recentPvW].
     */
    fun adjust(
        forecast: Recommendation?, days: List<DayForecast>, now: LocalDateTime, live: LivePower?, strictness: Strictness,
    ): Recommendation? {
        if (live == null) return forecast
        val need = needW(strictness)
        val some = need / 2
        val block = days.firstOrNull { it.date == now.toLocalDate() }
            ?.let { SunForecast.bestBlock(it, now.hour) }?.takeIf { it.chancePct >= SunForecast.MIN_CHANCE }
        val goodNow = block != null && block.startHour <= now.hour
        val later = block?.takeIf { !goodNow }?.let { "oder ${it.startHour} Uhr · ${it.chancePct} %" }
        val steady = live.recentPvW == null || live.recentPvW >= live.pvW * STEADY_SHARE

        return when {
            // Prognose und Wirklichkeit sind sich einig: Text mit Chance und Dauer bleibt
            live.surplusW >= some && goodNow -> forecast
            live.surplusW >= need && steady ->
                recommendation(SunLevel.GUT, "Jetzt waschen", "${power(live.surplusW)} übrig",
                    later ?: "mehr Sonne als gemeldet".takeIf { forecast != null })
            live.surplusW >= some && steady ->
                recommendation(SunLevel.MITTEL, "Waschen geht", "${power(live.surplusW)} übrig", later ?: "Rest aus Akku oder Netz")
            live.pvW >= need && live.surplusW < some && steady && live.loadW != null ->
                recommendation(SunLevel.MITTEL, "Sonne ist da", "Haus braucht ${power(live.loadW)}",
                    if (live.surplusW > Surplus.GRID_TOLERANCE_W) "nur ${power(live.surplusW)} übrig" else "gerade nichts übrig")
            goodNow && live.pvW < need * WEAK_SHARE && (live.recentPvW == null || live.recentPvW < some) ->
                Recommendation(false, SunLevel.WENIG, "Noch warten", "PV liefert nur ${power(live.pvW)}",
                    block!!.chancePct, "${block.chancePct} % Chance auf Sonne")
            else -> forecast
        }
    }

    private fun recommendation(level: SunLevel, headline: String, sub: String, detail: String?) =
        Recommendation(false, level, headline, sub, detail = detail, live = true)

    /** „1,9 kW“ / „900 W“, wie im übrigen Widget. */
    private fun power(w: Double): String {
        val r = w.coerceAtLeast(0.0)
        return if (r.roundToInt() >= 1000) String.format(Locale.GERMANY, "%.1f kW", r / 1000) else "${r.roundToInt()} W"
    }

    /** So viel der jetzigen Leistung muss die letzte halbe Stunde im Mittel gebracht haben. */
    private const val STEADY_SHARE = 0.6

    /** Unter diesem Anteil des Bedarfs gilt die gemeldete Sonne als ausgeblieben. */
    private const val WEAK_SHARE = 0.4
}
