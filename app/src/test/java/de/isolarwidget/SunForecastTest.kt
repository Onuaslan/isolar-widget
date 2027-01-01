package de.isolarwidget

import de.isolarwidget.logic.DayForecast
import de.isolarwidget.logic.Strictness
import de.isolarwidget.logic.SunForecast
import de.isolarwidget.logic.SunLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class SunForecastTest {
    private val d0 = LocalDate.of(2026, 12, 10)

    @Test fun dailySumsSkipDaysWithGaps() {
        val times = listOf("2026-12-10T11:00", "2026-12-10T12:00", "2026-12-11T12:00", "2026-12-11T13:00")
        val sums = SunForecast.dailySums(times, listOf(400.0, 600.0, 300.0, null))
        assertEquals(1.0, sums[d0]!!, 1e-9)
        assertNull(sums[d0.plusDays(1)])
    }

    @Test fun learnFactorNeedsThreeClearEnoughDays() {
        val sun = mapOf(d0 to 3.0, d0.plusDays(1) to 2.0, d0.plusDays(2) to 0.2)
        val y = mapOf<LocalDate, Double?>(d0 to 30.0, d0.plusDays(1) to 18.0, d0.plusDays(2) to 1.0)
        assertNull(SunForecast.learnFactor(sun, y))   // trüber Tag zählt nicht → nur 2 Tage
        val more = sun + (d0.plusDays(3) to 4.0)
        assertEquals(10.0, SunForecast.learnFactor(more, y + (d0.plusDays(3) to 44.0))!!, 1e-9)
    }

    @Test fun levelWithoutFactorUsesIrradiance() {
        assertEquals(SunLevel.GUT, SunForecast.level(3.5, null, null, Strictness.NORMAL))
        assertEquals(SunLevel.MITTEL, SunForecast.level(1.5, null, null, Strictness.NORMAL))
        assertEquals(SunLevel.WENIG, SunForecast.level(0.6, null, null, Strictness.NORMAL))
        // streng: 2,8 kWh/m² reicht nicht mehr für „gut“
        assertEquals(SunLevel.GUT, SunForecast.level(2.8, null, null, Strictness.NORMAL))
        assertEquals(SunLevel.MITTEL, SunForecast.level(2.8, null, null, Strictness.STRENG))
    }

    @Test fun levelWithFactorSubtractsDaytimeUse() {
        // 10 kWh/(kWh/m²) × 1 = 10 kWh, Tagesverbrauch 12 → tagsüber ≈ 4,2 → Überschuss 5,8 → gut
        assertEquals(SunLevel.GUT, SunForecast.level(1.0, 10.0, 12.0, Strictness.NORMAL))
        // 0,4 × 10 = 4 − 4,2 < 0 → wenig
        assertEquals(SunLevel.WENIG, SunForecast.level(0.4, 10.0, 12.0, Strictness.NORMAL))
    }

    private fun day(i: Long, l: SunLevel) = DayForecast(d0.plusDays(i), 1.0, null, l)

    @Test fun recommendTodayBefore15AndTomorrowAfter() {
        val days = listOf(day(0, SunLevel.WENIG), day(1, SunLevel.GUT))
        val morning = SunForecast.recommend(days, d0.atTime(9, 0))!!
        assertEquals("Waschen lieber verschieben", morning.headline)
        assertTrue(morning.sub.contains("morgen besser"))
        val evening = SunForecast.recommend(days, d0.atTime(15, 0))!!
        assertTrue(evening.forTomorrow)
        assertEquals("Morgen lohnt sich Waschen", evening.headline)
        assertNull(SunForecast.recommend(emptyList(), LocalDateTime.of(2026, 12, 10, 9, 0)))
    }

    @Test fun roundsToTwoDecimals() {
        assertEquals(48.35, SunForecast.round2(48.3456), 1e-9)
        assertEquals(16.77, SunForecast.round2(16.7712), 1e-9)
    }

    @Test fun chanceCalibratedAroundThreshold() {
        val t = SunForecast.thresholdW(null, Strictness.NORMAL)
        assertEquals(200.0, t, 0.01)
        assertTrue(SunForecast.chance(100.0, t) <= 10)
        assertTrue(SunForecast.chance(224.0, t) in 45..55)
        assertTrue(SunForecast.chance(400.0, t) >= 90)
        // Mit Anlagenfaktor 7 (≈ 8-kWp-Anlage): 1,5 kW ⇒ ≈ 214 W/m²
        assertEquals(214.0, SunForecast.thresholdW(7.0, Strictness.NORMAL), 1.0)
    }

    @Test fun windowWinterAndSummer() {
        val zone = java.time.ZoneId.of("Europe/Vienna")
        assertEquals("11–13 Uhr", SunForecast.windowLabel(LocalDate.of(2026, 12, 17), zone))
        assertEquals("12–14 Uhr", SunForecast.windowLabel(LocalDate.of(2026, 7, 1), zone))
        val times = listOf("2026-12-17T11:00", "2026-12-17T12:00", "2026-12-17T13:00", "2026-12-17T14:00")
        val w = SunForecast.windowMeans(times, listOf(50.0, 200.0, 300.0, 900.0), zone)
        assertEquals(250.0, w.getValue(LocalDate.of(2026, 12, 17)), 0.01)
    }

    @Test fun recommendWithChance() {
        val zone = d0
        val days = listOf(
            DayForecast(d0, 1.0, null, SunLevel.WENIG, chancePct = 10, window = "11–13 Uhr"),
            DayForecast(d0.plusDays(1), 2.0, null, SunLevel.GUT, chancePct = 70, window = "11–13 Uhr"),
        )
        val morning = SunForecast.recommend(days, zone.atTime(9, 0))!!
        assertEquals("Waschen heute 11–13 Uhr", morning.headline)
        assertEquals("10 % · morgen 70 %", morning.sub)
        assertEquals(10, morning.chancePct)
        val evening = SunForecast.recommend(days, zone.atTime(16, 0))!!
        assertEquals("Waschen morgen 11–13 Uhr", evening.headline)
        assertEquals("70 % Chance auf Sonne", evening.sub)
        assertEquals(SunLevel.GUT, evening.level)
    }

    // ---------------- Dynamische Wasch-Empfehlung ----------------

    /** 24 Stundenwerte (Index = Beginn der Stunde), nur [m] gesetzt, Rest 0. */
    private fun hours(vararg m: Pair<Int, Double>): List<Double?> = List(24) { h -> m.firstOrNull { it.first == h }?.second ?: 0.0 }

    private fun dyn(i: Long, h: List<Double?>, code: Int = 3) =
        DayForecast(d0.plusDays(i), 1.0, null, SunLevel.MITTEL, hourlyW = h, codes = List(24) { code }, thresholdW = 200.0)

    private val sunnyNoon = hours(9 to 150.0, 10 to 300.0, 11 to 400.0, 12 to 420.0, 13 to 380.0, 14 to 300.0, 15 to 120.0)

    @Test fun byStartHourShiftsOpenMeteoTimestamps() {
        val m = SunForecast.byStartHour(listOf("2026-12-18T12:00", "2026-12-19T00:00"), listOf(300.0, 0.0))
        assertEquals(300.0, m.getValue(d0.plusDays(8))[11]!!, 0.01)
        assertEquals(0.0, m.getValue(d0.plusDays(8))[23]!!, 0.01)
    }

    @Test fun bestBlockPrefersEarlierWithinFivePoints() {
        val b = SunForecast.bestBlock(sunnyNoon, 200.0)!!
        // 10, 11, 12 Uhr alle ≈ 95 % → der frühere
        assertEquals(10, b.startHour)
        assertTrue(b.chancePct >= 90)
        assertTrue(b.goodFrom <= 10 && b.goodTo >= 14)
    }

    @Test fun futureStartShowsHour() {
        val r = SunForecast.recommend(listOf(dyn(0, sunnyNoon), dyn(1, sunnyNoon)), d0.atTime(8, 10))!!
        assertEquals("Waschen 10 Uhr", r.headline)
        assertTrue(r.sub.endsWith("% Chance auf Sonne"))
        assertTrue(r.detail!!.startsWith("gut von"))
    }

    @Test fun afternoonAfterMorningFog() {
        val fog = hours(9 to 20.0, 10 to 40.0, 11 to 80.0, 12 to 200.0, 13 to 320.0, 14 to 330.0, 15 to 90.0)
        val codes = List(24) { if (it < 12) 45 else 1 }
        val day = DayForecast(d0, 1.0, null, SunLevel.MITTEL, hourlyW = fog, codes = codes, thresholdW = 200.0)
        val r = SunForecast.recommend(listOf(day), d0.atTime(10, 20))!!
        assertEquals("Waschen 13 Uhr", r.headline)
        assertEquals("vormittags Nebel", r.detail)
    }

    @Test fun nowAndStillNow() {
        val now = SunForecast.recommend(listOf(dyn(0, sunnyNoon)), d0.atTime(11, 5))!!
        assertEquals("Jetzt waschen", now.headline)
        assertTrue(now.detail!!.startsWith("Sonne bis ca."))
        // 14 Uhr: beste Zeit vorbei, 14–16 reicht knapp noch (≈ 40 %)
        val later = SunForecast.recommend(listOf(dyn(0, sunnyNoon)), d0.atTime(14, 10))!!
        assertEquals("Jetzt noch waschen", later.headline)
    }

    @Test fun notTodayWithReasonAndTomorrow() {
        val grey = hours(10 to 60.0, 11 to 80.0, 12 to 90.0, 13 to 70.0)
        val r = SunForecast.recommend(listOf(dyn(0, grey), dyn(1, sunnyNoon)), d0.atTime(10, 20))!!
        assertEquals("Heute nicht waschen", r.headline)
        assertEquals("Bewölkt, kaum Sonne", r.sub)
        assertTrue(r.detail!!.startsWith("Morgen 10 Uhr · "))
        assertEquals(SunLevel.GUT, r.detailLevel)
        val bad = SunForecast.recommend(listOf(dyn(0, grey, code = 45), dyn(1, grey)), d0.atTime(11, 15))!!
        assertEquals("Nebel, kaum Sonne", bad.sub)
        assertTrue(bad.detail!!.startsWith("Morgen auch kaum ("))
    }

    @Test fun eveningPointsToTomorrow() {
        val r = SunForecast.recommend(listOf(dyn(0, sunnyNoon), dyn(1, sunnyNoon)), d0.atTime(18, 30))!!
        assertTrue(r.forTomorrow)
        assertEquals("Morgen 10 Uhr", r.headline)
        val grey = hours(11 to 60.0, 12 to 70.0)
        val n = SunForecast.recommend(listOf(dyn(0, sunnyNoon), dyn(1, grey, code = 61), dyn(2, sunnyNoon)), d0.atTime(21, 50))!!
        assertEquals("Morgen nicht waschen", n.headline)
        assertEquals("Regen erwartet", n.sub)
        assertTrue(n.detail!!.startsWith("übermorgen "))
    }
}
