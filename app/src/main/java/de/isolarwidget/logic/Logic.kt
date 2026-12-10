package de.isolarwidget.logic

import de.isolarwidget.data.cache.PvValues

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.IsoFields
import kotlin.math.max

/*
 * Reine Rechenlogik ohne Android-Abhängigkeiten (per JVM-Unit-Test prüfbar).
 */

/** Ampel im Widget: wie sehr sich zusätzliche Verbraucher gerade lohnen. */
enum class Ampel { GRUEN, GELB, ROT, GRAU }

/** Woher das Haus gerade den fehlenden Strom nimmt (nur bei rot sinnvoll). */
enum class Deficit { NETZ, AKKU, UNBEKANNT }

data class AmpelState(
    val ampel: Ampel,
    /** Überschuss in W, negativ = Haus braucht mehr, als PV liefert. */
    val surplusW: Double?,
    val deficit: Deficit = Deficit.UNBEKANNT,
    /** Leistung aus Netz bzw. Akku in W (positiv), passend zu [deficit]. */
    val deficitW: Double? = null,
)

object Surplus {
    /** Werte älter als das gelten für die Ampel nicht mehr (grau). */
    const val MAX_AGE_MS = 15 * 60 * 1000L

    /** Kleiner Netzbezug (Regel-Schwankung des Wechselrichters) zählt noch nicht als Bezug. */
    const val GRID_TOLERANCE_W = 50.0

    /**
     * Echter Überschuss aus der Energiebilanz am Hausanschluss: Einspeisung + Akku-Ladung − Netzbezug − Akku-Entladung.
     * [gridW]: + Bezug / − Einspeisung, [batteryW]: + Laden / − Entladen.
     * Bezieht das Haus Strom aus dem Netz, gibt es keinen Überschuss, egal was PV und Hauslast melden
     * (die PV-Leistung der Anlage kann z. B. die Akku-Entladung mitzählen oder zu einem anderen Zeitpunkt stammen).
     * Nur wenn keine Netzleistung vorliegt: PV − Hauslast als Notlösung.
     */
    fun surplusW(pvW: Double?, loadW: Double?, gridW: Double?, batteryW: Double?): Double? {
        if (gridW != null) {
            if (gridW > GRID_TOLERANCE_W) return -gridW
            return -gridW + (batteryW ?: 0.0)
        }
        return if (pvW == null || loadW == null) null else pvW - loadW
    }

    /** Zurückgerechnete Akku-Leistung (PV + Netz − Haus) zählt nicht: sie hätte denselben Fehler wie PV − Haus. */
    fun surplusW(v: PvValues?): Double? =
        v?.let { surplusW(it.pvPowerW, it.loadPowerW, it.gridPowerW, it.batteryPowerW?.takeIf { _ -> it.batteryMeasured }) }

    fun ampel(v: PvValues?, greenFromW: Int, updatedMs: Long?, nowMs: Long): AmpelState {
        val a = ampelFor(surplusW(v), greenFromW, updatedMs, nowMs)
        if (a.ampel != Ampel.ROT || v == null) return a
        val grid = v.gridPowerW
        val batt = v.batteryPowerW?.takeIf { v.batteryMeasured }
        return when {
            // Netzbezug nur aus echter Netzleistung, nie aus Haus − PV
            grid != null && grid > GRID_TOLERANCE_W -> a.copy(deficit = Deficit.NETZ, deficitW = grid)
            batt != null && batt < -GRID_TOLERANCE_W -> a.copy(deficit = Deficit.AKKU, deficitW = -batt)
            else -> a
        }
    }

    fun ampelFor(s: Double?, greenFromW: Int, updatedMs: Long?, nowMs: Long): AmpelState {
        if (s == null || updatedMs == null || nowMs - updatedMs > MAX_AGE_MS) return AmpelState(Ampel.GRAU, s)
        val a = when {
            s >= greenFromW -> Ampel.GRUEN
            s > 0 -> Ampel.GELB
            else -> Ampel.ROT
        }
        return AmpelState(a, s)
    }
}

/** Autarkie und Eigenverbrauch (jeweils 0..100 %) aus Tageswerten in kWh. */
object Quotas {
    /** Anteil des Verbrauchs, der aus der eigenen Anlage (inkl. Akku) kam. */
    fun autarky(consumptionKwh: Double?, gridBuyKwh: Double?): Double? {
        if (consumptionKwh == null || gridBuyKwh == null || consumptionKwh <= 0.0) return null
        return ((consumptionKwh - gridBuyKwh) / consumptionKwh * 100).coerceIn(0.0, 100.0)
    }

    /** Anteil des PV-Stroms, der im Haus (oder im Akku) geblieben ist. */
    fun selfConsumption(yieldKwh: Double?, feedInKwh: Double?): Double? {
        if (yieldKwh == null || feedInKwh == null || yieldKwh <= 0.0) return null
        return ((yieldKwh - feedInKwh) / yieldKwh * 100).coerceIn(0.0, 100.0)
    }
}

/** Tarif ab einem Datum. Preise in Cent pro kWh. */
data class Tariff(val validFrom: LocalDate, val priceCt: Double, val feedInCt: Double)

data class Savings(
    val selfUseKwh: Double, val feedInKwh: Double, val gridBuyKwh: Double,
    val selfUseEuro: Double, val feedInEuro: Double, val gridCostEuro: Double,
) {
    val totalEuro get() = selfUseEuro + feedInEuro

    operator fun plus(o: Savings) = Savings(
        selfUseKwh + o.selfUseKwh, feedInKwh + o.feedInKwh, gridBuyKwh + o.gridBuyKwh,
        selfUseEuro + o.selfUseEuro, feedInEuro + o.feedInEuro, gridCostEuro + o.gridCostEuro,
    )

    companion object { val ZERO = Savings(0.0, 0.0, 0.0, 0.0, 0.0, 0.0) }
}

object SavingsCalc {
    /** Gültiger Tarif für einen Tag: der jüngste mit validFrom ≤ Tag, sonst der älteste. */
    fun tariffFor(day: LocalDate, tariffs: List<Tariff>): Tariff? =
        tariffs.filter { !it.validFrom.isAfter(day) }.maxByOrNull { it.validFrom } ?: tariffs.minByOrNull { it.validFrom }

    /** Eigenverbrauch × Strompreis + Einspeisung × Vergütung. */
    fun forDay(day: LocalDate, e: DayEnergy, tariffs: List<Tariff>): Savings {
        val t = tariffFor(day, tariffs) ?: return Savings.ZERO
        val yield = e.yieldKwh ?: 0.0
        val feed = e.feedInKwh ?: 0.0
        val buy = e.gridBuyKwh ?: 0.0
        val self = max(0.0, yield - feed)
        return Savings(self, feed, buy, self * t.priceCt / 100, feed * t.feedInCt / 100, buy * t.priceCt / 100)
    }

    fun forDays(days: Map<LocalDate, DayEnergy>, tariffs: List<Tariff>, filter: (LocalDate) -> Boolean): Savings =
        days.filterKeys(filter).entries.fold(Savings.ZERO) { acc, (d, e) -> acc + forDay(d, e, tariffs) }
}

/** Tageswerte in kWh (null = nicht bekannt). */
data class DayEnergy(
    val yieldKwh: Double?, val consumptionKwh: Double?, val feedInKwh: Double?, val gridBuyKwh: Double?,
) {
    val isEmpty get() = yieldKwh == null && consumptionKwh == null && feedInKwh == null && gridBuyKwh == null
}

/** Aggregation für Woche/Monat/Jahr mit Vorjahresvergleich. */
object HistoryAgg {
    data class Bars(val labels: List<String>, val current: List<Double?>, val previous: List<Double?>, val highlight: Int?)

    private val DAY_LABELS = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")
    private val MONTH_LABELS = listOf("J", "F", "M", "A", "M", "J", "J", "A", "S", "O", "N", "D")

    fun mondayOf(d: LocalDate): LocalDate = d.minusDays((d.dayOfWeek.value - 1).toLong())

    fun weekNumber(d: LocalDate): Int = d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)

    /** Gleicher Wochentag derselben Kalenderwoche im Vorjahr (52 Wochen zurück). */
    fun lastYearSameDay(d: LocalDate): LocalDate = d.minusWeeks(52)

    /** 7 Tage ab Montag; künftige Tage = null. */
    fun week(monday: LocalDate, today: LocalDate, value: (LocalDate) -> Double?): Bars {
        val days = (0..6).map { monday.plusDays(it.toLong()) }
        return Bars(
            DAY_LABELS,
            days.map { if (it.isAfter(today)) null else value(it) },
            days.map { value(lastYearSameDay(it)) },
            days.indexOf(today).takeIf { it >= 0 },
        )
    }

    /** 12 Monatssummen eines Jahres; künftige Monate = null. */
    fun months(year: Int, today: LocalDate, value: (LocalDate) -> Double?): Bars {
        fun sum(y: Int, m: Int, cut: LocalDate?): Double? {
            val first = LocalDate.of(y, m, 1)
            var d = first; var total = 0.0; var any = false
            while (d.monthValue == m && (cut == null || !d.isAfter(cut))) {
                value(d)?.let { total += it; any = true }
                d = d.plusDays(1)
            }
            return if (any) total else null
        }
        val cur = (1..12).map { m -> if (LocalDate.of(year, m, 1).isAfter(today)) null else sum(year, m, today) }
        val prev = (1..12).map { m -> sum(year - 1, m, null) }
        return Bars(MONTH_LABELS, cur, prev, if (today.year == year) today.monthValue - 1 else null)
    }

    /** Jahressummen (bis zu 6 Jahre, ältestes zuerst), Vorjahr jeweils als grauer Balken. */
    fun years(years: List<Int>, today: LocalDate, value: (LocalDate) -> Double?): Bars {
        fun sum(y: Int, cut: LocalDate?): Double? {
            var d = LocalDate.of(y, 1, 1); var total = 0.0; var any = false
            while (d.year == y && (cut == null || !d.isAfter(cut))) {
                value(d)?.let { total += it; any = true }
                d = d.plusDays(1)
            }
            return if (any) total else null
        }
        val ys = years.sorted().takeLast(6)
        return Bars(ys.map { it.toString() }, ys.map { sum(it, today) }, ys.map { sum(it - 1, null) },
            ys.indexOf(today.year).takeIf { it >= 0 })
    }

    fun sumNullable(values: List<Double?>): Double? = values.filterNotNull().takeIf { it.isNotEmpty() }?.sum()

    /** Prozentuale Änderung gegenüber dem Vorjahr, null wenn nicht berechenbar. */
    fun change(cur: Double?, prev: Double?): Double? =
        if (cur == null || prev == null || prev <= 0.0) null else (cur - prev) / prev * 100

    fun daysBetween(a: LocalDate, b: LocalDate) = ChronoUnit.DAYS.between(a, b)
}

/** Wie aktuell die Werte sind (Einfärbung der „Stand“-Zeile). */
enum class Freshness { AKTUELL, ALT, OFFLINE }

object FreshnessCalc {
    fun of(updatedMs: Long?, nowMs: Long, staleMin: Int, offlineMin: Int): Freshness {
        if (updatedMs == null) return Freshness.OFFLINE
        val age = nowMs - updatedMs
        return when {
            age >= offlineMin * 60_000L -> Freshness.OFFLINE
            age >= staleMin * 60_000L -> Freshness.ALT
            else -> Freshness.AKTUELL
        }
    }
}
