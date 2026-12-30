package de.isolarwidget.logic

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** Erwarteter Tagesertrag (kWh) mit Spanne. */
data class YieldRange(val kwh: Double, val low: Double, val high: Double) {
    /** Lag der echte Ertrag in der Spanne? Gerundet wie angezeigt, damit „14 von 6–14“ als Treffer zählt. */
    fun contains(actualKwh: Double): Boolean = actualKwh.roundToInt() in low.roundToInt()..high.roundToInt()

    /** Obergrenze fast doppelt so hoch wie die Untergrenze: die Wettermodelle sind sich nicht einig. */
    val uncertain: Boolean get() = high > low * UNCERTAIN_RATIO

    private companion object { const val UNCERTAIN_RATIO = 1.8 }
}

/** Tagesertrag im Tagesverlauf: Schätzung aus echtem Ertrag und Restprognose; [done] = heute kommt nichts mehr dazu. */
data class TodayYield(val range: YieldRange, val done: Boolean)

/** Stundenwerte (Index = Beginn der Stunde) eines Wettermodells. */
data class ModelHours(
    val model: String,
    val irradiance: Map<LocalDate, List<Double?>>,
    val codes: Map<LocalDate, List<Int?>>,
)

/** Einstrahlung eines Tages (kWh/m²): Mittel der [YieldForecast.CORE_MODELS], dazu das trübste und das sonnigste aller Modelle. */
data class DaySun(val mean: Double, val low: Double, val high: Double)

/**
 * Sonnen-Prognose → erwarteter Ertrag. Mehrere Wettermodelle ergeben Mittelwert und Spanne, der Anlagenfaktor
 * richtet sich nach ähnlich sonnigen Tagen, und tagsüber zieht der echte Ertrag die Erwartung nach.
 */
object YieldForecast {
    private const val IRRADIANCE = "global_tilted_irradiance"
    private const val CODE = "weather_code"

    /** So viel Unsicherheit bleibt mindestens (übliche Abweichung der Vortagsprognose, geprüft an 36 Tagen). */
    const val MIN_SPREAD = 0.25

    /**
     * Antwort von Open-Meteo zerlegen. Bei mehreren Modellen hängt deren Name an der Größe
     * („global_tilted_irradiance_icon_seamless“), bei einem Modell fehlt er.
     */
    fun parse(root: JsonObject): List<ModelHours> {
        val hourly = root["hourly"]?.jsonObject ?: error("keine Stundenwerte")
        val times = hourly.getValue("time").jsonArray.map { it.jsonPrimitive.content }
        fun numbers(key: String): List<Double?>? =
            (hourly[key] as? JsonArray)?.map { if (it is JsonNull) null else it.jsonPrimitive.doubleOrNull }
        return hourly.keys.filter { it == IRRADIANCE || it.startsWith("${IRRADIANCE}_") }.map { key ->
            val model = key.removePrefix(IRRADIANCE)
            ModelHours(
                model.removePrefix("_"),
                SunForecast.byStartHour(times, numbers(key)!!).filterValues(::complete),
                SunForecast.byStartHour(times, numbers(CODE + model)?.map { it?.toInt() } ?: List(times.size) { null }),
            )
        }
    }

    /** Alle Stunden mit möglichem Tageslicht vorhanden? (Nachts darf durch Tagesgrenze oder Zeitumstellung etwas fehlen.) */
    private fun complete(hours: List<Double?>): Boolean = (4..20).all { hours[it] != null }

    private fun mean(lists: List<List<Double?>>): List<Double?> =
        List(24) { h -> lists.mapNotNull { it[h] }.takeIf { it.isNotEmpty() }?.average() }

    /** Ost/West-Dach: je Modell das Mittel beider Seiten. */
    fun averageSides(sides: List<List<ModelHours>>): List<ModelHours> = sides.first().mapNotNull { m ->
        val all = sides.map { s -> s.firstOrNull { it.model == m.model } ?: return@mapNotNull null }
        val days = all.map { it.irradiance.keys }.reduce { a, b -> a intersect b }
        m.copy(irradiance = days.associateWith { d -> mean(all.map { it.irradiance.getValue(d) }) })
    }

    /**
     * Diese Modelle bestimmen den erwarteten Wert, die übrigen nur die Spanne. Geprüft an 48 Tagen (11.11.–28.12.2026,
     * Vortagsprognose gegen Satellit): mittlere Abweichung 0,30 kWh/m² statt 0,40 beim Mittel aller vier.
     */
    val CORE_MODELS = setOf("icon_seamless", "ecmwf_ifs")

    /** Vollständige Tage der Kernmodelle; liefert keines davon den Tag, zählen alle. */
    private fun coreHours(models: List<ModelHours>, day: LocalDate): List<List<Double?>> =
        models.filter { it.model in CORE_MODELS }.mapNotNull { it.irradiance[day] }
            .ifEmpty { models.mapNotNull { it.irradiance[day] } }

    /** Stundenwerte je Tag, gemittelt über die Kernmodelle. */
    fun hourlyMean(models: List<ModelHours>): Map<LocalDate, List<Double?>> =
        models.flatMap { it.irradiance.keys }.toSet().associateWith { d -> mean(coreHours(models, d)) }

    /** Wettercodes je Tag aus dem ersten Modell, das für die Tagesstunden welche liefert. */
    fun codes(models: List<ModelHours>, day: LocalDate): List<Int?> =
        models.mapNotNull { it.codes[day] }.firstOrNull { c -> (9..15).any { c[it] != null } } ?: List(24) { null }

    fun daySun(models: List<ModelHours>): Map<LocalDate, DaySun> =
        models.flatMap { it.irradiance.keys }.toSet().associateWith { d ->
            val sums = models.mapNotNull { it.irradiance[d] }.map(::sumKwh)
            DaySun(coreHours(models, d).map(::sumKwh).average(), sums.min(), sums.max())
        }

    fun sumKwh(hours: List<Double?>): Double = hours.sumOf { it ?: 0.0 } / 1000

    /**
     * Anlagenfaktor für einen Tag mit [sunKwhM2] Einstrahlung: gewichteter Median aus Ertrag ÷ Einstrahlung, ähnlich
     * sonnige Tage zählen am meisten. So lernt die App trübe und sonnige Tage getrennt, ohne harte Grenze dazwischen.
     * [overall] (Median aller Tage) zählt wie ein weiterer Tag, damit einzelne Ausreißer nicht allein entscheiden.
     */
    fun factorFor(sunKwhM2: Double, sunByDay: Map<LocalDate, Double>, yieldByDay: Map<LocalDate, Double?>, overall: Double): Double {
        val at = ln(sunKwhM2.coerceAtLeast(SunForecast.MIN_LEARN_SUN))
        val weighted = SunForecast.learnRatios(sunByDay, yieldByDay).map { (sun, ratio) ->
            ratio to exp(-((ln(sun) - at) / SIMILAR_WIDTH).pow(2) / 2)
        } + (overall to 1.0)
        val sorted = weighted.sortedBy { it.first }
        val half = sorted.sumOf { it.second } / 2
        var acc = 0.0
        return sorted.first { acc += it.second; acc >= half }.first
    }

    /** Einstrahlung × Anlagenfaktor, die Spanne ist nie enger als ± [MIN_SPREAD]. */
    fun range(sun: DaySun, factor: Double): YieldRange = YieldRange(
        sun.mean * factor,
        minOf(sun.low, sun.mean * (1 - MIN_SPREAD)) * factor,
        maxOf(sun.high, sun.mean * (1 + MIN_SPREAD)) * factor,
    )

    /**
     * Echten Ertrag einrechnen: bisher erzeugt + Rest des Tages. Lief die Anlage bisher besser oder schlechter als
     * vorhergesagt, wird der Rest in dieselbe Richtung angepasst, aber gedämpft (das Wetter kann wieder drehen).
     * [measuredAt] = Zeitpunkt des Zählerstands [yieldKwh].
     */
    fun today(forecast: YieldRange, hourlyW: List<Double?>, yieldKwh: Double, measuredAt: LocalDateTime): TodayYield {
        val total = sumKwh(hourlyW)
        val hour = measuredAt.hour + measuredAt.minute / 60.0
        val passed = hourlyW.withIndex().sumOf { (h, w) -> (w ?: 0.0) * (hour - h).coerceIn(0.0, 1.0) } / 1000
        val share = if (total > 0) passed / total else if (hour >= 12) 1.0 else 0.0
        if (share >= DONE_SHARE) return TodayYield(YieldRange(yieldKwh, yieldKwh, yieldKwh), done = true)
        // Früh am Tag sagt der Zähler noch wenig: ein fester Sockel hält das Verhältnis nahe 1
        val base = forecast.kwh * RATIO_BASE
        val ratio = if (base <= 0) 1.0 else ((yieldKwh + base) / (forecast.kwh * share + base)).coerceIn(0.4, 2.5).pow(DAMPING)
        val rest = (1 - share) * ratio
        return TodayYield(YieldRange(yieldKwh + forecast.kwh * rest, yieldKwh + forecast.low * rest, yieldKwh + forecast.high * rest), done = false)
    }

    /** Trefferquote: an wie vielen der letzten [days] Tage lag der Ertrag in der morgens gemeldeten Spanne (Treffer, Tage). */
    fun hits(log: Map<LocalDate, YieldRange>, yieldByDay: Map<LocalDate, Double?>, today: LocalDate, days: Long = 14): Pair<Int, Int>? {
        val checked = log.filterKeys { it < today && it >= today.minusDays(days) }
            .mapNotNull { (d, r) -> yieldByDay[d]?.let(r::contains) }
        return if (checked.size < MIN_HIT_DAYS) null else checked.count { it } to checked.size
    }

    /** Bis zu dieser Stunde zählt eine Prognose für den Tag selbst noch als „vorher gemeldet“. */
    const val LOG_UNTIL_HOUR = 8

    /** Prognosen für heute und morgen merken; ab [LOG_UNTIL_HOUR] Uhr bleibt die für heute unverändert stehen. */
    fun updateLog(log: Map<LocalDate, YieldRange>, forecast: Map<LocalDate, YieldRange>, now: LocalDateTime): Map<LocalDate, YieldRange> =
        log + forecast.filterKeys { d ->
            d <= now.toLocalDate().plusDays(1) && now < d.atTime(LOG_UNTIL_HOUR, 0)
        }

    /** „6–14“, bei gleicher Rundung nur „9“. */
    fun rangeText(r: YieldRange): String {
        val a = r.low.roundToInt(); val b = r.high.roundToInt()
        return if (a == b) "$a" else "$a–$b"
    }

    /** Abendlicher Vergleich mit der morgens gemeldeten Spanne. */
    fun verdict(morning: YieldRange, actualKwh: Double): String {
        val text = rangeText(morning)
        return when {
            morning.contains(actualKwh) -> "wie erwartet ($text kWh)"
            actualKwh > morning.kwh -> "mehr Sonne als gemeldet (erwartet $text)"
            else -> "weniger Sonne als gemeldet (erwartet $text)"
        }
    }

    /** Breite der Ähnlichkeit (ln): halb oder doppelt so viel Sonne zählt nur noch rund ein Siebtel. */
    private const val SIMILAR_WIDTH = 0.35
    private const val DONE_SHARE = 0.97
    private const val RATIO_BASE = 0.15
    private const val DAMPING = 0.6
    private const val MIN_HIT_DAYS = 3
}
