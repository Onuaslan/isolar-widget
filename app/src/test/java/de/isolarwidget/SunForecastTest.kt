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
}
