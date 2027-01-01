package de.isolarwidget

import de.isolarwidget.data.cache.DayCurve
import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.data.cache.PvValues
import de.isolarwidget.data.cache.SyncStatus
import de.isolarwidget.logic.DayForecast
import de.isolarwidget.logic.LivePower
import de.isolarwidget.logic.Recommendation
import de.isolarwidget.logic.Strictness
import de.isolarwidget.logic.SunForecast
import de.isolarwidget.logic.SunLevel
import de.isolarwidget.logic.WashNow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class WashNowTest {
    private val d0 = LocalDate.of(2026, 12, 25)
    private val now = d0.atTime(10, 43)

    private fun day(i: Long, vararg m: Pair<Int, Double>) = DayForecast(
        d0.plusDays(i), 1.0, null, SunLevel.WENIG,
        hourlyW = List(24) { h -> m.firstOrNull { it.first == h }?.second ?: 0.0 }, codes = List(24) { 3 }, thresholdW = 200.0,
    )
    private val grey = listOf(day(0, 10 to 60.0, 11 to 80.0, 12 to 90.0), day(1, 11 to 300.0, 12 to 300.0))
    private val sunnyNow = listOf(day(0, 10 to 300.0, 11 to 300.0, 12 to 300.0))
    private val sunnyLater = listOf(day(0, 10 to 60.0, 11 to 100.0, 12 to 350.0, 13 to 350.0))

    private fun rec(days: List<DayForecast>, live: LivePower?, s: Strictness = Strictness.NORMAL): Recommendation? =
        SunForecast.recommend(days, now, live, s)
    private fun live(pv: Double, load: Double, recent: Double? = pv) = LivePower(pv, pv - load, load, recent)

    @Test fun realProductionBeatsBadForecast() {
        val r = rec(grey, live(2500.0, 600.0))!!
        assertEquals("Jetzt waschen", r.headline)
        assertEquals("1,9 kW übrig", r.sub)
        assertEquals("mehr Sonne als gemeldet", r.detail)
        assertEquals(SunLevel.GUT, r.level)
        assertTrue(r.live)
        assertNull(r.chancePct)
    }

    @Test fun someSurplus() {
        val r = rec(grey, live(1500.0, 600.0))!!
        assertEquals("Waschen geht", r.headline)
        assertEquals("900 W übrig", r.sub)
        assertEquals("Rest aus Akku oder Netz", r.detail)
        assertEquals(SunLevel.MITTEL, r.level)
    }

    @Test fun houseUsesEverything() {
        val r = rec(grey, live(2500.0, 2600.0))!!
        assertEquals("Sonne ist da", r.headline)
        assertEquals("Haus braucht 2,6 kW", r.sub)
        assertEquals("gerade nichts übrig", r.detail)
        assertEquals("nur 600 W übrig", rec(grey, live(2500.0, 1900.0))!!.detail)
    }

    @Test fun enoughNowButLaterIsBetter() {
        val r = rec(sunnyLater, live(2500.0, 600.0))!!
        assertEquals("Jetzt waschen", r.headline)
        assertTrue(r.detail!!, r.detail!!.startsWith("oder 12 Uhr · "))
    }

    @Test fun promisedSunIsMissing() {
        val r = rec(sunnyNow, live(300.0, 600.0))!!
        assertEquals("Noch warten", r.headline)
        assertEquals("PV liefert nur 300 W", r.sub)
        assertTrue(r.detail!!.endsWith("% Chance auf Sonne"))
        assertEquals(SunLevel.WENIG, r.level)
        assertFalse(r.live)
    }

    @Test fun forecastStaysWhenBothAgreeOrNoLiveValues() {
        assertEquals("Heute nicht waschen", rec(grey, live(200.0, 600.0))!!.headline)
        assertEquals("Heute nicht waschen", rec(grey, null)!!.headline)
        assertEquals(SunForecast.recommend(sunnyNow, now), rec(sunnyNow, live(2500.0, 600.0)))
        assertEquals("Waschen 12 Uhr", rec(sunnyLater, live(200.0, 600.0))!!.headline)
    }

    @Test fun shortSunBreakOrCloudChangesNothing() {
        assertEquals("Heute nicht waschen", rec(grey, live(2500.0, 600.0, recent = 700.0))!!.headline)
        assertEquals("Jetzt waschen", rec(sunnyNow, live(300.0, 600.0, recent = 1800.0))!!.headline)
    }

    @Test fun strictnessMovesTheLimit() {
        val l = live(1800.0, 600.0)
        assertEquals("Jetzt waschen", rec(grey, l, Strictness.LOCKER)!!.headline)
        assertEquals("Waschen geht", rec(grey, l, Strictness.NORMAL)!!.headline)
        assertEquals("Waschen geht", rec(grey, l, Strictness.STRENG)!!.headline)
    }

    @Test fun worksWithoutForecast() {
        val r = rec(emptyList(), live(2500.0, 600.0))!!
        assertEquals("Jetzt waschen", r.headline)
        assertNull(r.detail)
        assertNull(rec(emptyList(), live(100.0, 600.0)))
    }

    private fun snap(v: PvValues, updated: Long) = PvSnapshot(v, updated, null, SyncStatus.OK, null, false)

    @Test fun surplusCountsBatteryChargingAndNeedsFreshValues() {
        val t = 1_000_000_000L
        val charging = PvValues(2500.0, 50.0, 0.0, null, batteryPowerW = 1900.0, loadPowerW = 600.0)
        assertEquals(1900.0, WashNow.live(snap(charging, t), now, t)!!.surplusW, 0.1)
        // Akku versorgt das Haus: nichts übrig
        val discharging = PvValues(300.0, 50.0, 0.0, null, batteryPowerW = -300.0, loadPowerW = 600.0)
        assertEquals(-300.0, WashNow.live(snap(discharging, t), now, t)!!.surplusW, 0.1)
        // Netzwert fehlt: PV − Haus
        assertEquals(1900.0, WashNow.live(snap(charging.copy(gridPowerW = null), t), now, t)!!.surplusW, 0.1)
        // Live-Werte nach „Aktualisieren“ zählen nicht, nur die Cloud-Werte dahinter
        val live = discharging.copy(fromHome = true, measuredAtMs = t)
        assertEquals(1900.0, WashNow.live(snap(live, t).copy(cloud = charging), now, t)!!.surplusW, 0.1)
        assertNull(WashNow.live(snap(live, t), now, t))
        assertNull(WashNow.live(snap(charging, t), now, t + 16 * 60_000L))
        assertNull(WashNow.live(snap(charging.copy(measuredAtMs = t - 16 * 60_000L), t), now, t))
    }

    @Test fun recentPvUsesLastHalfHourOfToday() {
        val pv = List<Float?>(96) { when (it) { 41 -> 1000f; 42 -> 2000f; else -> if (it < 41) 0f else null } }
        assertEquals(1500.0, WashNow.recentPvW(DayCurve(d0.toString(), pv, pv), now)!!, 0.1)
        assertNull(WashNow.recentPvW(DayCurve(d0.minusDays(1).toString(), pv, pv), now))
        assertNull(WashNow.recentPvW(DayCurve(d0.toString(), pv, pv), d0.atTime(13, 0)))
    }
}
