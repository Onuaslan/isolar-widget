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
}
