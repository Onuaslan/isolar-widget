package de.isolarwidget

import de.isolarwidget.logic.DayForecast
import de.isolarwidget.logic.DaySun
import de.isolarwidget.logic.ModelHours
import de.isolarwidget.logic.SunForecast
import de.isolarwidget.logic.SunLevel
import de.isolarwidget.logic.YieldForecast
import de.isolarwidget.logic.YieldRange
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class YieldForecastTest {
    private val d0 = LocalDate.of(2026, 12, 26)

    private fun hours(vararg m: Pair<Int, Double>): List<Double?> = List(24) { h -> m.firstOrNull { it.first == h }?.second ?: 0.0 }
    private val noon = hours(8 to 100.0, 9 to 200.0, 10 to 300.0, 11 to 400.0, 12 to 400.0, 13 to 300.0, 14 to 200.0, 15 to 100.0)

    /** Antwort mit einem Tag; Zeitstempel = Ende der Stunde. */
    private fun json(vararg series: Pair<String, String>): String {
        val times = (0..24).joinToString(",") { "\"${d0.atStartOfDay().plusHours(it.toLong())}\"" }
        return """{"hourly":{"time":[$times],${series.joinToString(",") { (k, v) -> "\"$k\":[$v]" }}}}"""
    }
    private fun values(v: (Int) -> String) = (0..24).joinToString(",") { v(it) }
    private fun parse(s: String) = YieldForecast.parse(Json.parseToJsonElement(s).jsonObject)

    @Test fun parsesSeveralModelsAndDropsIncompleteOnes() {
        val m = parse(json(
            "global_tilted_irradiance_icon_seamless" to values { if (it == 12) "500" else "0" },
            "global_tilted_irradiance_ecmwf_ifs" to values { if (it == 12) "1000" else "0" },
            "global_tilted_irradiance_geosphere_seamless" to values { "null" },
            "weather_code_icon_seamless" to values { "null" },
            "weather_code_ecmwf_ifs" to values { "45" },
        ))
        assertEquals(listOf("icon_seamless", "ecmwf_ifs", "geosphere_seamless"), m.map { it.model })
        val sun = YieldForecast.daySun(m).getValue(d0)
        assertEquals(0.75, sun.mean, 1e-9)
        assertEquals(0.5, sun.low, 1e-9)
        assertEquals(1.0, sun.high, 1e-9)
        // Zeitstempel 12:00 gilt für 11–12 Uhr
        assertEquals(750.0, YieldForecast.hourlyMean(m).getValue(d0)[11]!!, 1e-9)
        assertEquals(45, YieldForecast.codes(m, d0)[11])
    }

    @Test fun parsesSingleModelWithoutSuffix() {
        val m = parse(json("global_tilted_irradiance" to values { "100" }, "weather_code" to values { "3" }))
        assertEquals(1, m.size)
        assertEquals(3, YieldForecast.codes(m, d0)[12])
    }

    @Test fun otherModelsOnlyWidenTheRange() {
        fun m(name: String, w: Double) = ModelHours(name, mapOf(d0 to hours(12 to w)), emptyMap())
        val all = listOf(m("icon_seamless", 1000.0), m("geosphere_seamless", 200.0), m("ecmwf_ifs", 2000.0), m("meteofrance_seamless", 3000.0))
        val sun = YieldForecast.daySun(all).getValue(d0)
        assertEquals(1.5, sun.mean, 1e-9)
        assertEquals(0.2, sun.low, 1e-9)
        assertEquals(3.0, sun.high, 1e-9)
        assertEquals(1500.0, YieldForecast.hourlyMean(all).getValue(d0)[12]!!, 1e-9)
        // Kernmodelle fehlen: dann zählen die übrigen
        assertEquals(1.6, YieldForecast.daySun(listOf(all[1], all[3])).getValue(d0).mean, 1e-9)
    }

    @Test fun eastWestAveragesPerModel() {
        fun side(w: Double) = listOf(ModelHours("a", mapOf(d0 to List(24) { w }), emptyMap()))
        assertEquals(200.0, YieldForecast.averageSides(listOf(side(100.0), side(300.0))).single().irradiance.getValue(d0)[12]!!, 1e-9)
    }

    @Test fun learnsGloomyAndSunnyDaysSeparately() {
        val sun = (1L..10L).associate { d0.minusDays(it) to if (it <= 6) 0.6 else 2.4 }
        val y = sun.mapValues { (_, s) -> if (s < 1) 0.6 * 3.8 else 2.4 * 5.8 }
        val overall = SunForecast.learnFactor(sun, y)!!
        assertEquals(3.8, overall, 1e-6)
        assertEquals(3.8, YieldForecast.factorFor(0.5, sun, y, overall), 1e-6)
        assertEquals(5.8, YieldForecast.factorFor(2.4, sun, y, overall), 1e-6)
    }

    @Test fun singleOutlierDoesNotDecideAlone() {
        val sun = (1L..6L).associate { d0.minusDays(it) to 0.6 } + (d0.minusDays(7) to 2.4)
        val y = sun.mapValues { (_, s) -> if (s < 1) 0.6 * 4 else 2.4 * 12 }
        assertEquals(4.0, YieldForecast.factorFor(2.4, sun, y, 4.0), 1e-6)
    }

    @Test fun rangeHasMinimumSpread() {
        val same = YieldForecast.range(DaySun(2.0, 2.0, 2.0), 5.0)
        assertEquals(7.5, same.low, 1e-9)
        assertEquals(12.5, same.high, 1e-9)
        assertFalse(same.uncertain)
        val wide = YieldForecast.range(DaySun(1.5, 1.0, 2.4), 5.8)
        assertEquals(5.8, wide.low, 1e-9)
        assertTrue(wide.uncertain)
        assertEquals("6–14", YieldForecast.rangeText(wide))
    }

    private val nine = YieldRange(9.0, 6.0, 14.0)

    @Test fun beforeSunriseForecastIsUnchanged() {
        val t = YieldForecast.today(nine, noon, 0.0, d0.atTime(6, 0))
        assertEquals(9.0, t.range.kwh, 1e-9)
        assertFalse(t.done)
    }

    @Test fun realYieldMovesTheRest() {
        // Mittags ist die Hälfte der gemeldeten Sonne durch (4,5 kWh erwartet)
        val better = YieldForecast.today(nine, noon, 7.0, d0.atTime(12, 0)).range
        val asForecast = YieldForecast.today(nine, noon, 4.5, d0.atTime(12, 0)).range
        val worse = YieldForecast.today(nine, noon, 2.0, d0.atTime(12, 0)).range
        assertEquals(9.0, asForecast.kwh, 1e-6)
        assertTrue(better.kwh > 7.0 + 4.5)
        assertTrue(worse.kwh < 2.0 + 4.5)
        assertTrue(worse.low >= 2.0)
        assertTrue(better.low <= better.kwh && better.kwh <= better.high)
    }

    @Test fun eveningShowsRealYield() {
        val t = YieldForecast.today(YieldRange(5.8, 4.0, 8.0), noon, 14.0, d0.atTime(18, 43))
        assertTrue(t.done)
        assertEquals(14.0, t.range.kwh, 1e-9)
    }

    @Test fun logKeepsTheMorningForecast() {
        val first = YieldForecast.updateLog(emptyMap(), mapOf(d0 to nine, d0.plusDays(1) to nine, d0.plusDays(2) to nine), d0.atTime(6, 0))
        assertEquals(setOf(d0, d0.plusDays(1)), first.keys)
        val other = YieldRange(13.0, 12.0, 14.0)
        val later = YieldForecast.updateLog(first, mapOf(d0 to other, d0.plusDays(1) to other), d0.atTime(14, 0))
        assertEquals(nine, later[d0])
        assertEquals(other, later[d0.plusDays(1)])
    }

    @Test fun hitRateNeedsThreeDays() {
        val log = (1L..4L).associate { d0.minusDays(it) to nine }
        val y = mapOf<LocalDate, Double?>(d0.minusDays(1) to 14.0, d0.minusDays(2) to 3.0, d0.minusDays(3) to 9.0, d0.minusDays(4) to null)
        assertEquals(2 to 3, YieldForecast.hits(log, y, d0))
        assertNull(YieldForecast.hits(log, y - d0.minusDays(1), d0))
    }

    @Test fun verdictMatchesRange() {
        assertEquals("wie erwartet (6–14 kWh)", YieldForecast.verdict(nine, 14.0))
        assertEquals("mehr Sonne als gemeldet (erwartet 6–14)", YieldForecast.verdict(nine, 16.0))
        assertEquals("weniger Sonne als gemeldet (erwartet 6–14)", YieldForecast.verdict(nine, 2.0))
    }

    @Test fun dayIsOverOnlyAfterDark() {
        val day = DayForecast(d0, 2.0, null, SunLevel.GUT, hourlyW = noon)
        assertTrue(SunForecast.isOver(day, d0.atTime(18, 43)))
        assertFalse(SunForecast.isOver(day, d0.atTime(14, 0)))
        // Trüber Morgen ist nicht „fertig“
        assertFalse(SunForecast.isOver(day.copy(hourlyW = hours(11 to 20.0)), d0.atTime(8, 0)))
    }
}
