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

    @Test fun ampelColors() {
        // ohne Netzwert: Notlösung PV − Haus
        assertEquals(Ampel.GRUEN, Surplus.ampel(vals(2800.0, 900.0), 1500, now, now).ampel)
        assertEquals(Ampel.GELB, Surplus.ampel(vals(1300.0, 900.0), 1500, now, now).ampel)
        assertEquals(Ampel.ROT, Surplus.ampel(vals(300.0, 1500.0), 1500, now, now).ampel)
        // älter als 15 min → grau
        assertEquals(Ampel.GRAU, Surplus.ampel(vals(2800.0, 900.0), 1500, now - 16 * 60_000L, now).ampel)
        assertEquals(Ampel.GRAU, Surplus.ampel(vals(null, 900.0), 1500, now, now).ampel)
    }

    /** Fall vom Honor (10.12.): PV meldet mehr als das Haus braucht, tatsächlich wird aber aus dem Netz bezogen. */
    @Test fun gridImportIsAlwaysRed() {
        val a = Surplus.ampel(vals(2600.0, 800.0, grid = 1200.0, batt = 0.0), 1500, now, now)
        assertEquals(Ampel.ROT, a.ampel)
        assertEquals(-1200.0, a.surplusW!!, 0.1)
    }

    @Test fun batteryDischargeIsNoSurplus() {
        // Netz ausgeglichen, Haus läuft aus dem Akku → kein Überschuss
        assertEquals(Ampel.ROT, Surplus.ampel(vals(2600.0, 800.0, grid = 10.0, batt = -900.0), 1500, now, now).ampel)
    }

    @Test fun feedInAndChargingCountAsSurplus() {
        assertEquals(2000.0, Surplus.surplusW(vals(3000.0, 1000.0, grid = -1200.0, batt = 800.0))!!, 0.1)
        assertEquals(Ampel.GRUEN, Surplus.ampel(vals(3000.0, 1000.0, grid = -1200.0, batt = 800.0), 1500, now, now).ampel)
        // nur Akku lädt, Netz ≈ 0 → gelb
        assertEquals(Ampel.GELB, Surplus.ampel(vals(1500.0, 700.0, grid = 0.0, batt = 800.0), 1500, now, now).ampel)
    }

    /** Fall vom Honor (10.12., 12:56): Netz 0 W, Akku entlädt 1,2 kW → rot, aber „aus Akku“, nicht „Bezug“. */
    @Test fun batterySupplyIsNotGridImport() {
        val a = Surplus.ampel(vals(474.0, 1600.0, grid = 0.0, batt = -1200.0), 1500, now, now)
        assertEquals(Ampel.ROT, a.ampel)
        assertEquals(de.isolarwidget.logic.Deficit.AKKU, a.deficit)
        assertEquals("Akku versorgt 1,2 kW", de.isolarwidget.ui.Format.ampel(a))
        assertEquals("1,2 kW aus Akku", de.isolarwidget.ui.Format.ampel(a, short = true))
    }

    @Test fun gridImportText() {
        val a = Surplus.ampel(vals(474.0, 1600.0, grid = 1100.0, batt = 0.0), 1500, now, now)
        assertEquals(de.isolarwidget.logic.Deficit.NETZ, a.deficit)
        assertEquals("Bezug 1,1 kW", de.isolarwidget.ui.Format.ampel(a))
        // ohne Netzwert wird nie „Bezug“ behauptet
        val b = Surplus.ampel(vals(474.0, 1600.0), 1500, now, now)
        assertEquals("kein Überschuss", de.isolarwidget.ui.Format.ampel(b))
    }

    @Test fun recomputedBatteryIsIgnored() {
        // Akku nur zurückgerechnet (PV + Netz − Haus) → zählt nicht, sonst wäre der falsche PV-Wert wieder drin
        assertEquals(Ampel.ROT, Surplus.ampel(vals(2600.0, 800.0, grid = 0.0, batt = 1800.0, measured = false), 1500, now, now).ampel)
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
