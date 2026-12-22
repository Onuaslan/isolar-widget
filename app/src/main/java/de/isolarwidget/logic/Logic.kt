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

/** Wohin der Strom gerade fließt; bestimmt Text und Farbe der Ampel. */
enum class PowerFlow {
    /** Es wird ins Netz eingespeist (echter Überschuss). */
    EINSPEISUNG,
    /** Strom kommt aus dem Netz. */
    NETZBEZUG,
    /** Der Akku versorgt das Haus, kein Netzbezug. */
    AUS_BATTERIE,
    /** PV lädt den Akku, keine Einspeisung. */
    IN_BATTERIE,
    /** Netz und Akku (fast) bei 0. */
    AUSGEGLICHEN,
    /** Die Anlage liefert keinen Netzwert: keine Aussage. */
    KEIN_NETZWERT,
    /** Werte zu alt. */
    NICHT_AKTUELL,
}

data class AmpelState(
    val ampel: Ampel,
    /** Echter Überschuss in W = Einspeisung ins Netz; 0 ohne Einspeisung, null ohne Netzwert. */
    val surplusW: Double?,
    val flow: PowerFlow = PowerFlow.NICHT_AKTUELL,
    /** Leistung, die zum [flow] gehört (Einspeisung, Bezug, Akku-Entladung/-Ladung), positiv in W. */
    val powerW: Double? = null,
)

object Surplus {
    /** Werte älter als das gelten für die Ampel nicht mehr (grau). */
    const val MAX_AGE_MS = 15 * 60 * 1000L

    /** Kleine Leistungen (Regel-Schwankung des Wechselrichters) zählen noch nicht als Bezug/Einspeisung/Laden. */
    const val GRID_TOLERANCE_W = 50.0

    /**
     * Überschuss gibt es nur, wenn wirklich eingespeist wird: Einspeisung in W.
     * [gridW]: + Bezug / − Einspeisung. Ohne Netzwert keine Aussage (null), nie aus PV − Hauslast geraten.
     */
    fun surplusW(gridW: Double?): Double? = when {
        gridW == null -> null
        gridW < -GRID_TOLERANCE_W -> -gridW
        else -> 0.0
    }

    fun surplusW(v: PvValues?): Double? = surplusW(v?.gridPowerW)

    /**
     * Reihenfolge: Netzbezug > Einspeisung > Akku entlädt > Akku lädt > ausgeglichen.
     * Akku zählt nur, wenn er gemessen ist (nicht aus PV + Netz − Haus zurückgerechnet).
     */
    fun ampel(v: PvValues?, greenFromW: Int, updatedMs: Long?, nowMs: Long): AmpelState {
        if (v == null || updatedMs == null || nowMs - updatedMs > MAX_AGE_MS) return AmpelState(Ampel.GRAU, null, PowerFlow.NICHT_AKTUELL)
        val grid = v.gridPowerW ?: return AmpelState(Ampel.GRAU, null, PowerFlow.KEIN_NETZWERT)
        val batt = v.batteryPowerW?.takeIf { v.batteryMeasured }
        val s = surplusW(grid)
        return when {
            grid > GRID_TOLERANCE_W -> AmpelState(Ampel.ROT, s, PowerFlow.NETZBEZUG, grid)
            grid < -GRID_TOLERANCE_W -> AmpelState(if (-grid >= greenFromW) Ampel.GRUEN else Ampel.GELB, s, PowerFlow.EINSPEISUNG, -grid)
            batt != null && batt < -GRID_TOLERANCE_W -> AmpelState(Ampel.ROT, s, PowerFlow.AUS_BATTERIE, -batt)
            batt != null && batt > GRID_TOLERANCE_W -> AmpelState(Ampel.GRUEN, s, PowerFlow.IN_BATTERIE, batt)
            else -> AmpelState(Ampel.GELB, s, PowerFlow.AUSGEGLICHEN, 0.0)
        }
    }
}

/**
 * Mittlere Leistung aus gemessenen Tageszählern zwischen zwei Abrufen. Ersatz, wenn die Anlage keine
 * Momentanleistung fürs Netz liefert. Nur gültig bei 4–40 min Abstand am selben Tag und wenn sich ein Zähler bewegt hat
 * (sonst lässt sich „0 W“ nicht von „Zähler noch nicht aktualisiert“ unterscheiden).
 */
data class CounterRate(val gridW: Double?, val batteryW: Double?) {
    companion object {
        const val MIN_MS = 4 * 60_000L
        const val MAX_MS = 40 * 60_000L

        /** kWh-Zuwachs → W; null bei Lücke, Rücksprung (neuer Tag) oder falschem Abstand. */
        fun watts(prevKwh: Double?, curKwh: Double?, dtMs: Long): Double? {
            if (prevKwh == null || curKwh == null || dtMs !in MIN_MS..MAX_MS || curKwh < prevKwh) return null
            return (curKwh - prevKwh) * 1000.0 * 3_600_000.0 / dtMs
        }

        /** Differenz zweier Zähler (a − b) in W, wenn beide lesbar sind und sich mindestens einer bewegt hat. */
        private fun net(aPrev: Double?, aCur: Double?, bPrev: Double?, bCur: Double?, dtMs: Long): Double? {
            val a = watts(aPrev, aCur, dtMs) ?: return null
            val b = watts(bPrev, bCur, dtMs) ?: return null
            if (a == 0.0 && b == 0.0) return null
            return a - b
        }

        /** Mindestspanne der Minutendaten; ohne Zählerbewegung über [ZERO_SPAN_MS] gilt wirklich ≈ 0 W. */
        const val MIN_SPAN_MS = 9 * 60_000L
        const val ZERO_SPAN_MS = 15 * 60_000L

        /** Ein Zeitpunkt aus den 5-Minuten-Daten der Cloud: Zählerstände in kWh. */
        data class Frame(val ms: Long, val buy: Double?, val feed: Double?, val charge: Double?, val discharge: Double?)

        /** Ältester (höchstens 40 min alter) und neuester Zeitpunkt, an dem beide Zähler lesbar sind. */
        private fun span(frames: List<Frame>, a: (Frame) -> Double?, b: (Frame) -> Double?): Pair<Frame, Frame>? {
            val f = frames.filter { a(it) != null && b(it) != null }.sortedBy { it.ms }
            val last = f.lastOrNull() ?: return null
            val first = f.firstOrNull { last.ms - it.ms <= MAX_MS } ?: return null
            return first to last
        }

        /** Zeitraum, aus dem [fromFrames] den Netzwert rechnet. */
        fun gridSpan(frames: List<Frame>): Pair<Frame, Frame>? = span(frames, Frame::buy, Frame::feed)

        /**
         * Aus den Minutendaten der letzten ≈ 40 min (Zeitstempel der Cloud): mittlere Leistung zwischen dem ältesten und
         * dem neuesten Zählerstand. Klappt schon beim ersten Abruf. Bewegt sich ein Zählerpaar über ≥ 15 min nicht,
         * fließt dort wirklich (fast) nichts → 0 W.
         */
        fun fromFrames(frames: List<Frame>): CounterRate {
            fun pair(a: (Frame) -> Double?, b: (Frame) -> Double?): Double? {
                val (first, last) = span(frames, a, b) ?: return null
                val dt = last.ms - first.ms
                if (dt < MIN_SPAN_MS) return null
                val da = a(last)!! - a(first)!!; val db = b(last)!! - b(first)!!
                if (da < 0 || db < 0) return null
                if (da == 0.0 && db == 0.0) return if (dt >= ZERO_SPAN_MS) 0.0 else null
                return (da - db) * 1000.0 * 3_600_000.0 / dt
            }
            return CounterRate(pair(Frame::buy, Frame::feed), pair(Frame::charge, Frame::discharge))
        }

        /** Haben sich die Tageszähler seit [prev] bewegt? */
        fun moved(prev: PvValues?, cur: PvValues): Boolean = prev == null ||
            prev.gridBuyTodayKwh != cur.gridBuyTodayKwh || prev.feedInTodayKwh != cur.feedInTodayKwh ||
            prev.batteryChargeTodayKwh != cur.batteryChargeTodayKwh || prev.batteryDischargeTodayKwh != cur.batteryDischargeTodayKwh

        /** [prevMs] = Zeitpunkt, an dem die Zählerstände in [prev] zuletzt neu waren. */
        fun from(prev: PvValues?, prevMs: Long?, cur: PvValues, nowMs: Long): CounterRate {
            if (prev == null || prevMs == null) return CounterRate(null, null)
            val dt = nowMs - prevMs
            return CounterRate(
                gridW = net(prev.gridBuyTodayKwh, cur.gridBuyTodayKwh, prev.feedInTodayKwh, cur.feedInTodayKwh, dt),
                batteryW = net(prev.batteryChargeTodayKwh, cur.batteryChargeTodayKwh, prev.batteryDischargeTodayKwh, cur.batteryDischargeTodayKwh, dt),
            )
        }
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
