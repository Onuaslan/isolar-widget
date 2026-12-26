package de.isolarwidget.logic

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.exp
import kotlin.math.roundToInt

/** Wie streng „lohnt sich“ bewertet wird (Einstellung „Ab wann lohnt sich“). */
enum class Strictness(val label: String) { LOCKER("locker"), NORMAL("normal"), STRENG("streng") }

/** Tagesstufe der Sonnen-Prognose. Reihenfolge = schlecht → gut. */
enum class SunLevel(val label: String) { WENIG("wenig"), MITTEL("mittel"), GUT("gut") }

/** Eine Tagesprognose: Einstrahlung aufs Dach (kWh/m²) und, sobald gelernt, erwarteter Ertrag (kWh). */
data class DayForecast(
    val date: LocalDate, val sunKwhM2: Double, val expectedKwh: Double?, val level: SunLevel,
    /** Chance (5–95 %), dass im Mittagsfenster genug Sonne für Waschen da ist; null = keine Fensterprognose. */
    val chancePct: Int? = null,
    /** Mittagsfenster als Text, z. B. „11–13 Uhr“. */
    val window: String = SunForecast.windowLabel(date),
    /** Einstrahlung (W/m²) je Stunde, Index = Beginn der Stunde (0–23); null = keine Stundenwerte. */
    val hourlyW: List<Double?>? = null,
    /** WMO-Wettercode je Stunde (gleicher Index), für den Grund („Nebel“, „Regen“ …). */
    val codes: List<Int?>? = null,
    /** Schwelle (W/m²) für die Wasch-Chance, passend zur Anlage und Einstellung. */
    val thresholdW: Double? = null,
    /** Erwarteter Ertrag mit Spanne aus mehreren Wettermodellen, null solange die Anlage nicht gelernt ist. */
    val range: YieldRange? = null,
)

/** Ein 2-Stunden-Block zum Waschen: Beginn (volle Stunde), Chance und der zusammenhängend gute Bereich. */
data class WashBlock(val startHour: Int, val chancePct: Int, val goodFrom: Int, val goodTo: Int)

/** Grund, warum wenig Sonne kommt (aus dem Wettercode). */
enum class SunReason { WOLKEN, NEBEL, REGEN, SCHNEE }

/** Empfehlung für die große Zeile im Widget und in der App. */
data class Recommendation(
    val forTomorrow: Boolean,
    val level: SunLevel,
    val headline: String,
    val sub: String,
    /** Wasch-Chance in Prozent (für den Ring), null = alte Tagesstufe ohne Fenster. */
    val chancePct: Int? = null,
    /** Dritte, kleine Zeile (z. B. „gut von 10–15 Uhr“, „Morgen 12 Uhr · 75 %“). */
    val detail: String? = null,
    /** Farbe der dritten Zeile nach Chance (Ausblick morgen), null = normale graue Schrift. */
    val detailLevel: SunLevel? = null,
    /** Keine Prognose da: Ring zeigt „–“. */
    val noData: Boolean = false,
    /** Beruht auf der echten Produktion statt auf der Prognose: Sonne statt Prozentring zeigen. */
    val live: Boolean = false,
) {
    companion object {
        val NO_FORECAST = Recommendation(false, SunLevel.WENIG, "Keine Prognose", "Wetterdaten fehlen", detail = "Standort in der App prüfen", noData = true)
    }
}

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
        val ratios = learnRatios(sunByDay, yieldByDay).map { it.second }
        return if (ratios.size < MIN_LEARN_DAYS) null else median(ratios)
    }

    /** Unter dieser Einstrahlung (kWh/m²) ist das Verhältnis zum Ertrag zu unsicher zum Lernen. */
    const val MIN_LEARN_SUN = 0.3

    /** Einstrahlung und Ertrag ÷ Einstrahlung je brauchbarem Tag. */
    fun learnRatios(sunByDay: Map<LocalDate, Double>, yieldByDay: Map<LocalDate, Double?>): List<Pair<Double, Double>> =
        sunByDay.mapNotNull { (d, sun) ->
            val y = yieldByDay[d] ?: return@mapNotNull null
            if (sun < MIN_LEARN_SUN || y <= 0.0) null else sun to y / sun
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

    // ---------------- Wasch-Chance im Mittagsfenster ----------------

    /**
     * Mittagsfenster: 2 Stunden um den Sonnenhöchststand. Winterzeit 11–13 Uhr, Sommerzeit 12–14 Uhr.
     * Feste Zeit, weil die Vorhersage das beste Fenster im Winter nicht besser traf als „mittags“.
     */
    fun windowStartHour(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Int =
        if (zone.rules.isDaylightSavings(date.atTime(12, 0).atZone(zone).toInstant())) 12 else 11

    fun windowLabel(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): String {
        val h = windowStartHour(date, zone)
        return "$h–${h + 2} Uhr"
    }

    /**
     * Mittlere Einstrahlung (W/m²) im Mittagsfenster je Tag. Open-Meteo-Stundenwerte gelten für die
     * vorangehende Stunde, 11–13 Uhr sind also die Werte mit Zeitstempel 12:00 und 13:00.
     */
    fun windowMeans(times: List<String>, values: List<Double?>, zone: ZoneId = ZoneId.systemDefault()): Map<LocalDate, Double> {
        val acc = mutableMapOf<LocalDate, MutableList<Double>>()
        val bad = mutableSetOf<LocalDate>()
        times.zip(values).forEach { (t, v) ->
            val d = runCatching { LocalDate.parse(t.take(10)) }.getOrNull() ?: return@forEach
            val h = t.substring(11, 13).toIntOrNull() ?: return@forEach
            val start = windowStartHour(d, zone)
            if (h != start + 1 && h != start + 2) return@forEach
            if (v == null) bad += d else acc.getOrPut(d) { mutableListOf() } += v
        }
        return acc.filter { it.key !in bad && it.value.size == 2 }.mapValues { it.value.average() }
    }

    /** Dasselbe aus fertigen Stundenwerten (Index = Beginn der Stunde), null bei Lücken. */
    fun windowMean(date: LocalDate, hourlyW: List<Double?>, zone: ZoneId = ZoneId.systemDefault()): Double? {
        val h = windowStartHour(date, zone)
        return ((hourlyW[h] ?: return null) + (hourlyW[h + 1] ?: return null)) / 2
    }

    /** Leistung (kW), die für einen Waschgang da sein soll. */
    fun needKw(strictness: Strictness): Double =
        when (strictness) { Strictness.LOCKER -> 1.0; Strictness.NORMAL -> 1.5; Strictness.STRENG -> 2.0 }

    /**
     * Einstrahlung (W/m²), ab der es im Fenster für Waschmaschine plus Haus reicht. Mit gelerntem
     * Anlagenfaktor aus der eigenen Leistung (locker 1,0 / normal 1,5 / streng 2,0 kW), sonst feste Werte.
     */
    fun thresholdW(factor: Double?, strictness: Strictness): Double {
        if (factor != null && factor > 0.5) return (needKw(strictness) / factor * 1000).coerceIn(120.0, 450.0)
        return when (strictness) { Strictness.LOCKER -> 150.0; Strictness.NORMAL -> 200.0; Strictness.STRENG -> 250.0 }
    }

    /**
     * Prognose fürs Fenster → Chance in %. Kurve geprüft an 36 Tagen (11.11.–16.12.2026, Vortagsprognose
     * gegen Satellit): bei 200 W/m² Schwelle Mitte 224 W/m², Steilheit 2,5 je 100 W/m²; „ab 50 %“ traf 33 von 36.
     */
    fun chance(forecastW: Double, thresholdW: Double): Int {
        val center = 1.12 * thresholdW
        val slope = 500.0 / thresholdW
        val p = 1.0 / (1.0 + exp(-slope * (forecastW - center) / 100.0))
        return ((p * 100 / 5).roundToInt() * 5).coerceIn(5, 95)
    }

    fun levelOf(chancePct: Int): SunLevel = when {
        chancePct >= 70 -> SunLevel.GUT
        chancePct >= 40 -> SunLevel.MITTEL
        else -> SunLevel.WENIG
    }


    // ---------------- Dynamische Wasch-Empfehlung (bester 2-h-Block ab jetzt) ----------------

    /** Chance unter dieser Grenze: keine Uhrzeit, sondern „nicht waschen“. */
    const val MIN_CHANCE = 40

    /** Blöcke innerhalb dieser Prozentpunkte gelten als gleich gut, dann gewinnt der frühere. */
    const val TIE_POINTS = 5

    /** Stunden mit Chance ≥ beste − so viel zählen zu „gut von … bis …“. */
    const val GOOD_POINTS = 10

    /** Darunter (W/m², Mittel der restlichen Stunden) kommt heute keine nutzbare Sonne mehr → auf morgen zeigen. */
    const val NO_SUN_W = 50.0

    /** Darunter (W/m²) ist es praktisch dunkel. */
    private const val DARK_W = 5.0

    /**
     * Open-Meteo-Stundenwerte (Zeitstempel = Ende der Stunde) → je Tag 24 Werte, Index = Beginn der Stunde.
     * Wert mit Zeitstempel 12:00 gilt also für 11–12 Uhr (Index 11).
     */
    fun <T> byStartHour(times: List<String>, values: List<T?>): Map<LocalDate, List<T?>> {
        val out = mutableMapOf<LocalDate, MutableList<T?>>()
        times.zip(values).forEach { (t, v) ->
            val dt = runCatching { LocalDateTime.parse(t) }.getOrNull() ?: return@forEach
            val start = dt.minusHours(1)
            out.getOrPut(start.toLocalDate()) { MutableList(24) { null } }[start.hour] = v
        }
        return out
    }

    /** Chance je möglichem 2-h-Block (Beginn ab [fromHour]); Blöcke mit Lücken fallen weg. */
    fun blockChances(hourlyW: List<Double?>, thresholdW: Double, fromHour: Int = 0): Map<Int, Int> =
        (fromHour.coerceAtLeast(0)..22).mapNotNull { h ->
            val a = hourlyW.getOrNull(h) ?: return@mapNotNull null
            val b = hourlyW.getOrNull(h + 1) ?: return@mapNotNull null
            h to chance((a + b) / 2, thresholdW)
        }.toMap()

    /** Bester Block ab [fromHour]: höchste Chance, bei Gleichstand (± [TIE_POINTS]) der frühere. */
    fun bestBlock(hourlyW: List<Double?>, thresholdW: Double, fromHour: Int = 0): WashBlock? {
        val c = blockChances(hourlyW, thresholdW, fromHour)
        if (c.isEmpty()) return null
        val max = c.values.max()
        val start = c.filterValues { it >= max - TIE_POINTS }.keys.min()
        val best = c.getValue(start)
        var from = start
        while (c[from - 1]?.let { it >= best - GOOD_POINTS } == true) from--
        var to = start
        while (c[to + 1]?.let { it >= best - GOOD_POINTS } == true) to++
        return WashBlock(start, best, from, to + 2)
    }

    fun bestBlock(d: DayForecast, fromHour: Int = 0): WashBlock? {
        val h = d.hourlyW ?: return null
        return bestBlock(h, d.thresholdW ?: return null, fromHour)
    }

    /** Häufigster Grund tagsüber (9–15 Uhr); bei Gleichstand der gewichtigere (Schnee > Regen > Nebel > Wolken). */
    fun reason(codes: List<Int?>?, fromHour: Int = 9, toHour: Int = 15): SunReason {
        val r = (fromHour..toHour).mapNotNull { codes?.getOrNull(it) }.map(::reasonOf)
        if (r.isEmpty()) return SunReason.WOLKEN
        val counts = r.groupingBy { it }.eachCount()
        val max = counts.values.max()
        return counts.filterValues { it == max }.keys.maxByOrNull { it.ordinal }!!
    }

    fun reasonOf(code: Int): SunReason = when (code) {
        45, 48 -> SunReason.NEBEL
        in 71..77, 85, 86 -> SunReason.SCHNEE
        in 51..67, in 80..82, in 95..99 -> SunReason.REGEN
        else -> SunReason.WOLKEN
    }

    private fun reasonText(r: SunReason) = when (r) {
        SunReason.WOLKEN -> "Bewölkt, kaum Sonne"
        SunReason.NEBEL -> "Nebel, kaum Sonne"
        SunReason.REGEN -> "Regen erwartet"
        SunReason.SCHNEE -> "Schnee erwartet"
    }

    /** Dritte Zeile bei einer Uhrzeit in der Zukunft: guter Bereich oder Grund, warum nur dieser Block. */
    private fun blockDetail(b: WashBlock, d: DayForecast): String? = when {
        b.goodTo - b.goodFrom > 2 -> "gut von ${b.goodFrom}–${b.goodTo} Uhr"
        b.startHour >= 12 -> if (reason(d.codes, 7, b.startHour - 1) == SunReason.NEBEL) "vormittags Nebel" else "vormittags Wolken"
        else -> "ab ${b.goodTo} Uhr Wolken"
    }

    private fun chanceSub(p: Int) = "$p % Chance auf Sonne"

    /** Kommt heute ab [hour] noch nutzbare Sonne? */
    private fun sunLeft(d: DayForecast, hour: Int): Boolean {
        val rest = d.hourlyW?.drop(hour)?.filterNotNull().orEmpty()
        return rest.isNotEmpty() && rest.max() >= NO_SUN_W
    }

    /** Ist die Sonne für heute durch? Trübe Tage gelten erst als vorbei, wenn auch die Helligkeit weg ist. */
    fun isOver(d: DayForecast, now: LocalDateTime): Boolean {
        val h = d.hourlyW ?: return false
        return now.hour >= 12 && h.drop(now.hour).filterNotNull().none { it >= DARK_W }
    }

    /**
     * Dynamische Empfehlung aus Stundenwerten. Heute: bester Block ab jetzt („Waschen 13 Uhr“, „Jetzt waschen“,
     * „Jetzt noch waschen“, „Heute nicht waschen“). Kommt heute keine Sonne mehr: dasselbe für morgen.
     */
    fun recommendDynamic(days: List<DayForecast>, now: LocalDateTime): Recommendation? {
        val date = now.toLocalDate()
        val today = days.firstOrNull { it.date == date && it.hourlyW != null }
        val tomorrow = days.firstOrNull { it.date == date.plusDays(1) && it.hourlyW != null }
        val dayAfter = days.firstOrNull { it.date == date.plusDays(2) && it.hourlyW != null }
        val tBlock = tomorrow?.let { bestBlock(it) }

        if (today != null && sunLeft(today, now.hour)) {
            val b = bestBlock(today, now.hour)
            if (b != null && b.chancePct >= MIN_CHANCE) {
                val lvl = levelOf(b.chancePct)
                if (b.startHour <= now.hour) {
                    // Läuft gerade: war der beste Block des Tages schon früher, heißt es „Jetzt noch waschen“
                    val dayBest = bestBlock(today)
                    val stillBest = dayBest == null || dayBest.startHour >= b.startHour || dayBest.chancePct <= b.chancePct + TIE_POINTS
                    return Recommendation(false, lvl, if (stillBest) "Jetzt waschen" else "Jetzt noch waschen",
                        chanceSub(b.chancePct), b.chancePct, "Sonne bis ca. ${b.goodTo} Uhr")
                }
                return Recommendation(false, lvl, "Waschen ${b.startHour} Uhr", chanceSub(b.chancePct), b.chancePct, blockDetail(b, today))
            }
            val pct = b?.chancePct ?: 5
            val (detail, dl) = when {
                tBlock == null -> null to null
                tBlock.chancePct >= MIN_CHANCE -> "Morgen ${tBlock.startHour} Uhr · ${tBlock.chancePct} %" to levelOf(tBlock.chancePct)
                else -> "Morgen auch kaum (${tBlock.chancePct} %)" to null
            }
            return Recommendation(false, SunLevel.WENIG, "Heute nicht waschen", reasonText(reason(today.codes, now.hour.coerceIn(9, 15), 15)), pct, detail, dl)
        }

        val t = tomorrow ?: return null
        val b = tBlock ?: return null
        if (b.chancePct >= MIN_CHANCE) {
            return Recommendation(true, levelOf(b.chancePct), "Morgen ${b.startHour} Uhr", chanceSub(b.chancePct), b.chancePct, blockDetail(b, t))
        }
        val after = dayAfter?.let { bestBlock(it) }
        return Recommendation(true, SunLevel.WENIG, "Morgen nicht waschen", reasonText(reason(t.codes)), b.chancePct,
            after?.let { "übermorgen ${it.chancePct} %" }, after?.chancePct?.takeIf { it >= MIN_CHANCE }?.let(::levelOf))
    }

    /** Empfehlung für Widget und App: Prognose, abgeglichen mit der echten Produktion ([live], null = nur Prognose). */
    fun recommend(days: List<DayForecast>, now: LocalDateTime, live: LivePower?, strictness: Strictness): Recommendation? =
        WashNow.adjust(recommend(days, now), days, now, live, strictness)

    /** Text nur aus der Prognose: bis 15 Uhr für heute (mit Hinweis, wenn morgen besser wird), danach für morgen. */
    fun recommend(days: List<DayForecast>, now: LocalDateTime): Recommendation? {
        if (days.any { it.hourlyW != null }) return recommendDynamic(days, now)
        val today = days.firstOrNull { it.date == now.toLocalDate() }
        val tomorrow = days.firstOrNull { it.date == now.toLocalDate().plusDays(1) }
        val showTomorrow = now.hour >= TOMORROW_FROM_HOUR || today == null
        val d = if (showTomorrow) tomorrow else today
        val pct = d?.chancePct
        if (d != null && pct != null) {
            val tPct = tomorrow?.chancePct
            val sub = if (!showTomorrow && pct < 40 && tPct != null && tPct >= pct + 20) "$pct % · morgen $tPct %"
            else "$pct % Chance auf Sonne"
            return Recommendation(showTomorrow, levelOf(pct), "Waschen ${if (showTomorrow) "morgen" else "heute"} ${d.window}", sub, pct)
        }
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
