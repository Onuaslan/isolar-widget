package de.isolarwidget.logic

import java.time.LocalDate
import java.time.LocalDateTime

/** Wie streng „lohnt sich“ bewertet wird (Einstellung „Ab wann lohnt sich“). */
enum class Strictness(val label: String) { LOCKER("locker"), NORMAL("normal"), STRENG("streng") }

/** Tagesstufe der Sonnen-Prognose. Reihenfolge = schlecht → gut. */
enum class SunLevel(val label: String) { WENIG("wenig"), MITTEL("mittel"), GUT("gut") }

/** Eine Tagesprognose: Einstrahlung aufs Dach (kWh/m²) und, sobald gelernt, erwarteter Ertrag (kWh). */
data class DayForecast(val date: LocalDate, val sunKwhM2: Double, val expectedKwh: Double?, val level: SunLevel)

/** Empfehlung für die große Zeile im Widget und in der App. */
data class Recommendation(
    val forTomorrow: Boolean,
    val level: SunLevel,
    val headline: String,
    val sub: String,
)

/**
 * Prognose → Tagesstufe. Bewusst nur pro Tag, ohne Uhrzeitfenster: Der Check an 29 Wintertagen zeigte,
 * dass die Vorhersage das beste 2-Stunden-Fenster nicht besser trifft als „mittags“, die Tagesmenge
 * aber grob verlässlich ist (gut/schlecht nie verwechselt). Bei Hochnebel ist sie eher zu optimistisch,
 * daher ist „gut“ absichtlich streng gesetzt.
 */
object SunForecast {
    /** Ab 15 Uhr zeigt die Empfehlung auf morgen. */
    const val TOMORROW_FROM_HOUR = 15

    /** Mindestanzahl Tage mit Ertrag und Prognose, bevor der Anlagenfaktor genutzt wird. */
    const val MIN_LEARN_DAYS = 3

    /**
     * Anlagenfaktor (kWh Ertrag je kWh/m² Einstrahlung), gelernt aus vergangenen Tagen: Median aus
     * Ertrag ÷ Einstrahlung. Trübe Tage (< 0,3 kWh/m²) zählen nicht, dort ist das Verhältnis zu unsicher.
     */
    fun learnFactor(sunByDay: Map<LocalDate, Double>, yieldByDay: Map<LocalDate, Double?>): Double? {
        val ratios = sunByDay.mapNotNull { (d, sun) ->
            val y = yieldByDay[d] ?: return@mapNotNull null
            if (sun < 0.3 || y <= 0.0) null else y / sun
        }
        return if (ratios.size < MIN_LEARN_DAYS) null else median(ratios)
    }

    /** Üblicher Tagesverbrauch (Median der letzten Tage), null wenn unbekannt. */
    fun typicalConsumption(consumption: List<Double?>): Double? =
        consumption.filterNotNull().filter { it > 0 }.takeIf { it.size >= MIN_LEARN_DAYS }?.let(::median)

    /**
     * Stufe eines Tages.
     * Mit gelerntem Faktor: erwarteter Ertrag minus der Teil des Verbrauchs, der tagsüber ohnehin anfällt (≈ 35 %).
     * Ohne Faktor (erste Tage): nur nach Einstrahlung, Grenzen aus den Messdaten (sonnige Wintertage ≥ 2,6 kWh/m²).
     */
    fun level(sunKwhM2: Double, factor: Double?, typicalConsumptionKwh: Double?, strictness: Strictness): SunLevel {
        if (factor != null) {
            val surplus = factor * sunKwhM2 - (typicalConsumptionKwh ?: 0.0) * DAYTIME_SHARE
            val (good, mid) = when (strictness) {
                Strictness.LOCKER -> 1.5 to 0.5
                Strictness.NORMAL -> 2.5 to 0.8
                Strictness.STRENG -> 3.5 to 1.2
            }
            return when { surplus >= good -> SunLevel.GUT; surplus >= mid -> SunLevel.MITTEL; else -> SunLevel.WENIG }
        }
        val (good, mid) = when (strictness) {
            Strictness.LOCKER -> 2.0 to 0.9
            Strictness.NORMAL -> 2.6 to 1.2
            Strictness.STRENG -> 3.0 to 1.5
        }
        return when { sunKwhM2 >= good -> SunLevel.GUT; sunKwhM2 >= mid -> SunLevel.MITTEL; else -> SunLevel.WENIG }
    }

    /** Text fürs Widget: bis 15 Uhr für heute (mit Hinweis, wenn morgen besser wird), danach für morgen. */
    fun recommend(days: List<DayForecast>, now: LocalDateTime): Recommendation? {
        val today = days.firstOrNull { it.date == now.toLocalDate() }
        val tomorrow = days.firstOrNull { it.date == now.toLocalDate().plusDays(1) }
        if (now.hour >= TOMORROW_FROM_HOUR || today == null) {
            val t = tomorrow ?: return null
            return when (t.level) {
                SunLevel.GUT -> Recommendation(true, t.level, "Morgen lohnt sich Waschen", "Sonniger Tag erwartet")
                SunLevel.MITTEL -> Recommendation(true, t.level, "Morgen geht Waschen mittags", "Etwas Sonne erwartet")
                SunLevel.WENIG -> Recommendation(true, t.level, "Morgen eher nicht waschen", "Kaum Sonne erwartet")
            }
        }
        return when (today.level) {
            SunLevel.GUT -> Recommendation(false, today.level, "Heute lohnt sich Waschen", "Sonniger Tag erwartet · am besten mittags")
            SunLevel.MITTEL -> Recommendation(false, today.level, "Waschen geht mittags", "Heute etwas Sonne erwartet")
            SunLevel.WENIG -> {
                val better = tomorrow != null && tomorrow.level > today.level
                Recommendation(false, today.level, "Waschen lieber verschieben", if (better) "Heute kaum Sonne · morgen besser" else "Heute kaum Sonne")
            }
        }
    }

    /** Ost/West-Dächer: Mittel aus beiden Seiten. */
    fun average(a: Map<LocalDate, Double>, b: Map<LocalDate, Double>): Map<LocalDate, Double> =
        a.keys.intersect(b.keys).associateWith { (a.getValue(it) + b.getValue(it)) / 2 }

    /** Stundenwerte (W/m², Mittel der vorangehenden Stunde) → Tagessummen in kWh/m². Tage mit Lücken fallen weg. */
    fun dailySums(times: List<String>, values: List<Double?>): Map<LocalDate, Double> {
        val sums = sortedMapOf<LocalDate, Double>()
        val bad = mutableSetOf<LocalDate>()
        times.zip(values).forEach { (t, v) ->
            val d = runCatching { LocalDate.parse(t.take(10)) }.getOrNull() ?: return@forEach
            if (v == null) bad += d else sums[d] = (sums[d] ?: 0.0) + v / 1000.0
        }
        bad.forEach { sums.remove(it) }
        return sums
    }

    /** Koordinate auf 2 Nachkommastellen (≈ 1 km), mehr wird nie gespeichert oder gesendet. */
    fun round2(v: Double): Double = Math.round(v * 100) / 100.0

    private const val DAYTIME_SHARE = 0.35

    private fun median(v: List<Double>): Double {
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }
}
