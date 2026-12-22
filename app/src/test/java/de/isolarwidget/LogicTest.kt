package de.isolarwidget

import de.isolarwidget.data.RealtimeParser
import de.isolarwidget.logic.Ampel
import de.isolarwidget.logic.DayEnergy
import de.isolarwidget.logic.Freshness
import de.isolarwidget.logic.FreshnessCalc
import de.isolarwidget.logic.HistoryAgg
import de.isolarwidget.logic.NotifyAction
import de.isolarwidget.logic.NotifyConfig
import de.isolarwidget.logic.NotifyRules
import de.isolarwidget.logic.NotifyState
import de.isolarwidget.logic.Quotas
import de.isolarwidget.logic.SavingsCalc
import de.isolarwidget.logic.Surplus
import de.isolarwidget.logic.Tariff
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class LogicTest {

    private val now = 1_800_000_000_000L

    private fun vals(pv: Double?, load: Double?, grid: Double? = null, batt: Double? = null, measured: Boolean = true) =
        de.isolarwidget.data.cache.PvValues(pvPowerW = pv, batterySocPct = 50.0, gridPowerW = grid, dailyYieldKwh = 1.0,
            batteryPowerW = batt, loadPowerW = load, batteryMeasured = measured)

    private fun text(v: de.isolarwidget.data.cache.PvValues, upd: Long = now) =
        Surplus.ampel(v, 1500, upd, now).let { it.ampel to de.isolarwidget.ui.Format.ampel(it) }

    /** Rechenbeispiele aus der freigegebenen Vorschau (18.12.2026), Netz: + Bezug / − Einspeisung, Akku: + laden / − entladen. */
    @Test fun ampelExamples() {
        assertEquals(Ampel.GRUEN to "Einspeisung 1,8 kW", text(vals(3000.0, 1200.0, grid = -1800.0, batt = 0.0)))
        assertEquals(Ampel.GELB to "Einspeisung 300 W", text(vals(1500.0, 1200.0, grid = -300.0, batt = 0.0)))
        // Onurs Fall: PV 1,2 kW, Haus 3,1 kW, 2 kW aus dem Netz → nie „knapp“
        assertEquals(Ampel.ROT to "Netzbezug 2,0 kW", text(vals(1200.0, 3100.0, grid = 2000.0, batt = -100.0)))
        assertEquals(Ampel.ROT to "Aus Batterie 900 W", text(vals(600.0, 1500.0, grid = 0.0, batt = -900.0)))
        assertEquals(Ampel.GRUEN to "In Batterie 1,1 kW", text(vals(2000.0, 900.0, grid = 0.0, batt = 1100.0)))
        assertEquals(Ampel.GRUEN to "In Batterie 300 W", text(vals(1300.0, 1000.0, grid = 0.0, batt = 300.0)))
        // Netz hat Vorrang vor Akku
        assertEquals(Ampel.ROT to "Netzbezug 1,0 kW", text(vals(2000.0, 3500.0, grid = 1000.0, batt = -500.0)))
        // Einspeisung und Laden gleichzeitig: Einspeisung zählt
        assertEquals(Ampel.GRUEN to "Einspeisung 1,5 kW", text(vals(4000.0, 1000.0, grid = -1500.0, batt = 1500.0)))
        // unter 50 W ist Rauschen
        assertEquals(Ampel.GELB to "Ausgeglichen", text(vals(1000.0, 1000.0, grid = 30.0, batt = 0.0)))
        assertEquals(Ampel.GRAU to "nicht aktuell", text(vals(3000.0, 1200.0, grid = -1800.0), now - 16 * 60_000L))
    }

    @Test fun noGridValueMeansNoStatement() {
        // ohne Netzwert wird weder Überschuss noch Bezug aus PV − Haus geraten
        assertEquals(Ampel.GRAU to "Netzwert fehlt", text(vals(1200.0, 700.0)))
        assertNull(Surplus.surplusW(vals(2800.0, 900.0)))
        assertEquals("Keine Daten", de.isolarwidget.ui.Format.ampelHeadline(Surplus.ampel(vals(1200.0, 700.0), 1500, now, now)))
    }

    @Test fun surplusIsFeedInOnly() {
        assertEquals(1200.0, Surplus.surplusW(vals(3000.0, 1000.0, grid = -1200.0, batt = 800.0))!!, 0.1)
        assertEquals(0.0, Surplus.surplusW(vals(2000.0, 900.0, grid = 0.0, batt = 1100.0))!!, 0.1)
        assertEquals(0.0, Surplus.surplusW(vals(1200.0, 3100.0, grid = 2000.0))!!, 0.1)
    }

    @Test fun headlines() {
        fun h(v: de.isolarwidget.data.cache.PvValues) = de.isolarwidget.ui.Format.ampelHeadline(Surplus.ampel(v, 1500, now, now))
        assertEquals("Einspeisung", h(vals(3000.0, 1200.0, grid = -1800.0)))
        assertEquals("Netzbezug", h(vals(1200.0, 3100.0, grid = 2000.0)))
        assertEquals("Aus Batterie", h(vals(600.0, 1500.0, grid = 0.0, batt = -900.0)))
        assertEquals("In Batterie", h(vals(2000.0, 900.0, grid = 0.0, batt = 1100.0)))
    }

    @Test fun recomputedBatteryIsIgnored() {
        // Akku nur zurückgerechnet (PV + Netz − Haus) → zählt nicht
        assertEquals(Ampel.GELB to "Ausgeglichen", text(vals(2600.0, 800.0, grid = 0.0, batt = 1800.0, measured = false)))
    }

    /** Onurs Vergleichswerte vom 22.12.2026 (iSolarCloud-App); das 40-Minuten-Mittel zeigte „Ausgeglichen“ bzw. 58 W. */
    @Test fun gridFromBalance() {
        val b = de.isolarwidget.logic.GridBalance
        val g = b.gridW(807.0, 1374.0, 0.0, hasBattery = true)
        assertEquals(567.0, g!!, 0.01)
        assertEquals(Ampel.ROT to "Netzbezug 567 W", text(vals(807.0, 1374.0, grid = g, batt = 0.0)))
        assertEquals(0.0, b.gridW(751.0, 751.0, 0.0, true)!!, 0.01)
        assertEquals(Ampel.GELB to "Ausgeglichen", text(vals(751.0, 751.0, grid = 0.0, batt = 0.0)))
        // Akku versorgt das Haus / lädt aus PV: kein Bezug und keine Einspeisung vortäuschen
        assertEquals(0.0, b.gridW(0.0, 500.0, -500.0, true)!!, 0.01)
        assertEquals(0.0, b.gridW(2592.0, 1429.0, 1163.0, true)!!, 0.01)
        val feed = b.gridW(3000.0, 1200.0, 0.0, true)
        assertEquals(Ampel.GRUEN to "Einspeisung 1,8 kW", text(vals(3000.0, 1200.0, grid = feed, batt = 0.0)))
    }

    @Test fun gridBalanceNeedsAllValues() {
        val b = de.isolarwidget.logic.GridBalance
        assertNull(b.gridW(null, 500.0, 0.0, true))
        assertNull(b.gridW(500.0, null, 0.0, true))
        assertNull(b.gridW(500.0, 900.0, null, hasBattery = true))
        assertEquals(400.0, b.gridW(500.0, 900.0, null, hasBattery = false)!!, 0.01)
    }

    @Test fun counterRateFromMinuteFrames() {
        val cr = de.isolarwidget.logic.CounterRate
        fun f(min: Int, buy: Double, feed: Double) = de.isolarwidget.logic.CounterRate.Companion.Frame(now - min * 60_000L, buy, feed, 1.0, 1.0)
        // 30 min, 1,3 kWh Bezug → 2,6 kW, gleich beim ersten Abruf
        val r = cr.fromFrames(listOf(f(30, 5.0, 0.2), f(25, 5.2, 0.2), f(0, 6.3, 0.2)))
        assertEquals(2600.0, r.gridW!!, 0.5)
        // 20 min ohne Bewegung → wirklich 0 W; nur 5 min ohne Bewegung → keine Aussage
        assertEquals(0.0, cr.fromFrames(listOf(f(20, 5.0, 0.2), f(0, 5.0, 0.2))).gridW!!, 0.01)
        assertNull(cr.fromFrames(listOf(f(5, 5.0, 0.2), f(0, 5.0, 0.2))).gridW)
        // Mitternacht (Zähler springt zurück) → keine Aussage
        assertNull(cr.fromFrames(listOf(f(20, 9.0, 0.2), f(0, 0.1, 0.0))).gridW)
    }

    private fun fresh(pv: Double?, load: Double?, grid: Double? = null, batt: Double? = 0.0) =
        de.isolarwidget.logic.LiveFresh(now, pv, load, 50.0, grid, batt)

    private fun gridRow(v: de.isolarwidget.data.cache.PvValues, f: de.isolarwidget.logic.LiveFresh) =
        de.isolarwidget.logic.LiveCompare.rows(v, f).last()

    /** Onurs Fall (22.12.2026): Widget 58 W Bezug, iSolarCloud 751 W PV = 751 W Haus, 0 W Netz. */
    @Test fun liveCheckMarksWrongGridValue() {
        val v = vals(751.0, 751.0, grid = 58.0)
        val rows = de.isolarwidget.logic.LiveCompare.rows(v, fresh(751.0, 751.0))
        assertEquals(listOf("GLEICH", "GLEICH", "GLEICH", "UNKLAR", "ANDERS"), rows.map { it.status.name })
        assertEquals("58 W Bezug" to "0 W", rows.last().widget to rows.last().cloud)
        assertTrue(rows.last().note!!.contains("Haus 751 W − PV 751 W + Akku 0 W = 0 W"))
        assertEquals("ANDERS", gridRow(v, fresh(751.0, 751.0, grid = 0.0)).status.name)
        assertEquals("GLEICH", gridRow(vals(807.0, 1374.0, grid = 567.0), fresh(807.0, 1374.0)).status.name)
    }

    @Test fun liveCheckRespectsBattery() {
        // nachts versorgt der Akku das Haus: 0 W Netz ist richtig
        assertEquals("GLEICH", gridRow(vals(0.0, 500.0, grid = 0.0), fresh(0.0, 500.0, batt = -500.0)).status.name)
        // Akku unbekannt: keine Berechnung, keine Aussage
        val unknown = gridRow(vals(0.0, 500.0, grid = 0.0), fresh(0.0, 500.0, batt = null))
        assertEquals("UNKLAR" to "kein Live-Wert", unknown.status.name to unknown.cloud)
        assertEquals("UNKLAR", gridRow(vals(0.0, 500.0), fresh(0.0, 500.0)).status.name)
    }

    /** Onurs Fall (22.12.2026, 13:39): PV 675 W, Haus 282 W, Akku lädt 389 W. Kein Netzbezug, Akku lädt = grün. */
    @Test fun chargingBatteryIsNotGridDraw() {
        val grid = de.isolarwidget.logic.GridBalance.gridW(675.0, 282.0, 389.0, true)!!
        assertEquals(-4.0, grid, 0.01)
        val v = vals(675.0, 282.0, grid = grid, batt = 389.0)
        val a = Surplus.ampel(v, 1500, now, now)
        assertEquals(de.isolarwidget.logic.Ampel.GRUEN to de.isolarwidget.logic.PowerFlow.IN_BATTERIE, a.ampel to a.flow)
        // Ohne Live-Wert vom Akku lieber keine Zahl als eine falsche
        assertNull(de.isolarwidget.logic.GridBalance.gridW(675.0, 282.0, null, true))
        val row = de.isolarwidget.logic.LiveCompare.rows(v, fresh(675.0, 282.0, batt = 389.0)).single { it.label == "Akku-Leistung" }
        assertEquals("lädt 389 W" to "GLEICH", row.widget to row.status.name)
        assertEquals("gibt 800 W", de.isolarwidget.logic.LiveCompare.batteryText(-800.0))
    }

    @Test fun pollLogLineShowsAllInputs() {
        assertEquals("PV 675 W · Haus 282 W · Akku lädt 389 W → Netz 4 W Einsp. (berechnet)\n  roh",
            de.isolarwidget.data.PollLog.line(675.0, 282.0, 389.0, -4.0, false, "roh"))
        assertEquals("PV 675 W · Haus 282 W · Akku – → Netz fehlt\n  roh",
            de.isolarwidget.data.PollLog.line(675.0, 282.0, null, null, false, "roh"))
    }

    @Test fun liveCheckExplainsCalculation() {
        val lc = de.isolarwidget.logic.LiveCompare
        val basis = lc.balanceText(807.0, 1374.0, 0.0, 567.0)
        assertEquals("Haus 1,37 kW − PV 807 W + Akku 0 W = 567 W Bezug", basis)
        assertEquals("Haus 900 W − PV 100 W − Akku gibt 800 W = 0 W", lc.balanceText(100.0, 900.0, -800.0, 0.0))
        val r = lc.reason(vals(807.0, 1374.0, grid = 567.0).copy(gridCalculated = true, gridBasis = basis), now)
        assertEquals("Woher kommen die 567 W?", r.title)
        assertEquals(basis, r.detail)
        assertTrue(r.text.startsWith("Berechnet"))
    }

    @Test fun quotas() {
        assertEquals(82.0, Quotas.autarky(10.0, 1.8)!!, 0.01)
        assertEquals(91.0, Quotas.selfConsumption(10.0, 0.9)!!, 0.01)
        assertNull(Quotas.autarky(0.0, 0.0))
    }

    @Test fun savingsMatchesMockup() {
        val t = listOf(Tariff(LocalDate.of(2026, 1, 1), 30.0, 8.1))
        val s = SavingsCalc.forDay(LocalDate.of(2026, 12, 10), DayEnergy(5.43, 14.2, 0.42, 8.10), t)
        assertEquals(5.01, s.selfUseKwh, 0.001)
        assertEquals(1.503, s.selfUseEuro, 0.001)
        assertEquals(0.034, s.feedInEuro, 0.001)
        assertEquals(2.43, s.gridCostEuro, 0.001)
    }

    @Test fun tariffByDate() {
        val t = listOf(Tariff(LocalDate.of(2025, 1, 1), 28.0, 7.0), Tariff(LocalDate.of(2026, 3, 1), 30.0, 8.1))
        assertEquals(28.0, SavingsCalc.tariffFor(LocalDate.of(2026, 2, 28), t)!!.priceCt, 0.0)
        assertEquals(30.0, SavingsCalc.tariffFor(LocalDate.of(2026, 3, 1), t)!!.priceCt, 0.0)
        // vor dem ersten Tarif: ältester gilt
        assertEquals(28.0, SavingsCalc.tariffFor(LocalDate.of(2024, 6, 1), t)!!.priceCt, 0.0)
    }

    @Test fun freshness() {
        assertEquals(Freshness.AKTUELL, FreshnessCalc.of(now - 44 * 60_000L, now, 45, 180))
        assertEquals(Freshness.ALT, FreshnessCalc.of(now - 46 * 60_000L, now, 45, 180))
        assertEquals(Freshness.OFFLINE, FreshnessCalc.of(now - 181 * 60_000L, now, 45, 180))
    }

    @Test fun weekBarsWithLastYear() {
        val today = LocalDate.of(2026, 12, 10) // Donnerstag
        val monday = HistoryAgg.mondayOf(today)
        assertEquals(LocalDate.of(2026, 12, 7), monday)
        assertEquals(50, HistoryAgg.weekNumber(monday))
        val bars = HistoryAgg.week(monday, today) { 1.0 }
        assertEquals(3, bars.highlight)
        assertNull(bars.current[4]) // Freitag liegt in der Zukunft
        assertEquals(1.0, bars.previous[6]!!, 0.0)
    }

    @Test fun monthSums() {
        val today = LocalDate.of(2026, 3, 15)
        val bars = HistoryAgg.months(2026, today) { if (it.year == 2026) 1.0 else 2.0 }
        assertEquals(31.0, bars.current[0]!!, 0.0)
        assertEquals(15.0, bars.current[2]!!, 0.0)
        assertNull(bars.current[3])
        assertEquals(56.0, bars.previous[1]!!, 0.0)
    }

    private val cfg = NotifyConfig(surplusW = 2000, surplusMinutes = 10)
    private val noon = LocalDateTime.of(2026, 6, 10, 12, 0)

    @Test fun surplusNeedsTwoPollsThenClearsItself() {
        var st = NotifyState()
        val t0 = now
        var (s1, a1) = NotifyRules.evaluate(80.0, 2500.0, 0.0, cfg, st, noon, t0)
        assertTrue(a1.none { it is NotifyAction.PostSurplus })
        st = s1
        val (s2, a2) = NotifyRules.evaluate(80.0, 2600.0, 0.0, cfg, st, noon.plusMinutes(5), t0 + 5 * 60_000L)
        assertTrue(a2.none { it is NotifyAction.PostSurplus })
        val (s3, a3) = NotifyRules.evaluate(80.0, 2600.0, 0.0, cfg, s2, noon.plusMinutes(10), t0 + 10 * 60_000L)
        assertTrue(a3.any { it is NotifyAction.PostSurplus && !it.update })
        // Überschuss weg → Hinweis verschwindet von selbst
        val (s4, a4) = NotifyRules.evaluate(80.0, 600.0, 0.0, cfg, s3, noon.plusMinutes(15), t0 + 15 * 60_000L)
        assertTrue(a4.contains(NotifyAction.CancelSurplus))
        // am selben Tag nicht noch einmal
        val (s5, _) = NotifyRules.evaluate(80.0, 2600.0, 0.0, cfg, s4, noon.plusMinutes(20), t0 + 20 * 60_000L)
        val (_, a6) = NotifyRules.evaluate(80.0, 2600.0, 0.0, cfg, s5, noon.plusMinutes(35), t0 + 35 * 60_000L)
        assertTrue(a6.none { it is NotifyAction.PostSurplus })
    }

    @Test fun batteryFullOncePerDayAndQuietAtNight() {
        val (s1, a1) = NotifyRules.evaluate(100.0, null, 1100.0, cfg, NotifyState(), noon, now)
        assertTrue(a1.any { it is NotifyAction.PostFull })
        val (_, a2) = NotifyRules.evaluate(100.0, null, 1100.0, cfg, s1, noon.plusHours(1), now + 3_600_000L)
        assertTrue(a2.none { it is NotifyAction.PostFull })
        val (_, a3) = NotifyRules.evaluate(10.0, null, null, cfg, NotifyState(), LocalDateTime.of(2026, 6, 10, 23, 0), now)
        assertTrue(a3.none { it is NotifyAction.PostLow })
        val (_, a4) = NotifyRules.evaluate(10.0, null, null, cfg, NotifyState(), LocalDateTime.of(2026, 6, 10, 21, 0), now)
        assertTrue(a4.any { it is NotifyAction.PostLow })
    }

    @Test fun dayTotalsTakeLastValue() {
        val json = Json.parseToJsonElement("""
            {"1234":[
              {"time_stamp":"20251209230000","p83022":"5200","p83118":"13900","p83072":"400","p83102":"7900"},
              {"time_stamp":"20251209234500","p83022":"5430","p83118":"14200","p83072":"420","p83102":"8100"}
            ],"point_dict":[]}
        """).let { it as JsonObject }
        val d = RealtimeParser.parseDayTotals(json)
        assertEquals(5.43, d.yieldKwh!!, 0.0001)
        assertEquals(14.2, d.consumptionKwh!!, 0.0001)
        assertEquals(0.42, d.feedInKwh!!, 0.0001)
        assertEquals(8.1, d.gridBuyKwh!!, 0.0001)
    }
}
