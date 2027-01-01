package de.isolarwidget

import de.isolarwidget.data.RealtimeParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RealtimeParserTest {

    private fun parse(json: String, invert: Boolean = false) =
        RealtimeParser.parse(Json.parseToJsonElement(json).jsonObject, "123", invert)

    @Test
    fun parsesFlatEntriesWithBattery() {
        val v = parse("""{"device_point_list":[{"ps_id":123,"p83067":"2450.0","p83252":"0.87","p83549":"-1200","p83022":"10340"}]}""")
        assertEquals(2450.0, v.pvPowerW!!, 0.01)
        assertEquals(87.0, v.batterySocPct!!, 0.01)
        assertEquals(-1200.0, v.gridPowerW!!, 0.01)
        assertEquals(10.34, v.dailyYieldKwh!!, 0.001)
    }

    @Test
    fun missingBatteryIsNullAndFallbacksWork() {
        val v = parse("""{"device_point_list":[{"device_point":{"ps_id":"123","p83033":"800","p83022":"--","p83331":"5000"}}]}""")
        assertEquals(800.0, v.pvPowerW!!, 0.01)
        assertNull(v.batterySocPct)
        assertNull(v.gridPowerW)
        assertEquals(5.0, v.dailyYieldKwh!!, 0.001)
    }

    @Test
    fun invertsGridSign() {
        val v = parse("""{"device_point_list":[{"ps_id":"123","p83549":"300"}]}""", invert = true)
        assertEquals(-300.0, v.gridPowerW!!, 0.01)
    }

    @Test
    fun parsesDailyValuesFromUserPlant() {
        val v = parse("""{"device_point_list":[{"ps_id":"123","p83033":"2592.0","p83106":"1429.0","p83118":"15100.0",
            "p83102":"8100.0","p83072":"0.0","p83322":"4300.0","p83323":"400.0","p83252":"0.446","p83022":"10900.0"}]}""")
        assertEquals(2592.0, v.pvPowerW!!, 0.01)
        assertEquals(1429.0, v.loadPowerW!!, 0.01)
        assertEquals(15.1, v.consumptionTodayKwh!!, 0.001)
        assertEquals(8.1, v.gridBuyTodayKwh!!, 0.001)
        assertEquals(0.0, v.feedInTodayKwh!!, 0.001)
        assertEquals(4.3, v.batteryChargeTodayKwh!!, 0.001)
        assertEquals(0.4, v.batteryDischargeTodayKwh!!, 0.001)
        assertEquals(44.6, v.batterySocPct!!, 0.01)
    }

    @Test
    fun parsesCurveIntoQuarterHourSlots() {
        val pv = arrayOfNulls<Float>(96)
        val load = arrayOfNulls<Float>(96)
        val data = Json.parseToJsonElement("""{"123":[
            {"time_stamp":"20261124100000","p83033":"2000","p83106":"500"},
            {"time_stamp":"20261124100500","p83033":"3000"},
            {"time_stamp":"20261124123000","p83033":"--","p83106":"900"}
        ],"point_dict":[]}""").jsonObject
        RealtimeParser.parseCurveInto(data, pv, load)
        assertEquals(2500f, pv[40]!!, 0.1f)   // 10:00-10:14 gemittelt
        assertEquals(500f, load[40]!!, 0.1f)
        assertNull(pv[50])                    // 12:30 ohne PV-Wert
        assertEquals(900f, load[50]!!, 0.1f)
    }

    private fun battery(points: String): Double? = RealtimeParser.parseDevice(
        kotlinx.serialization.json.Json.parseToJsonElement("""{"device_point_list":[{"device_point":{$points}}]}""") as kotlinx.serialization.json.JsonObject,
    ).second

    @Test fun batteryPowerNeedsBothDirectionsOrARealValue() {
        assertEquals(389.0, battery(""""p13126":"389","p13150":"0"""")!!, 0.01)
        assertEquals(-800.0, battery(""""p13126":"0","p13150":"800"""")!!, 0.01)
        assertEquals(389.0, battery(""""p13126":"389","p13150":"--"""")!!, 0.01)
        // nur „Entladen = 0“ geliefert: der Akku könnte gerade laden
        org.junit.Assert.assertNull(battery(""""p13150":"0""""))
    }

    /** Nur Akku versorgt das Haus (780 W), 13150 fehlt: Akku aus der Wechselrichter-Leistung, Netz 0 W statt „Netzwert fehlt“. */
    @Test fun batteryOnlySupplyWithoutDischargePointGivesZeroGrid() {
        for (missing in listOf(""""p13126":"0.0","p13150":"--"""", """"p13126":"0.0"""", """"p13126":null,"p13150":null""")) {
            val batt = battery("""$missing,"p13003":"0.0","p13011":"780.0"""")
            assertEquals(missing, -780.0, batt!!, 0.01)
            val v = parse("""{"device_point_list":[{"ps_id":"123","p83033":"0.0","p83106":"780.0","p83252":"0.6"}]}""")
            assertNull(v.gridPowerW)
            val grid = de.isolarwidget.logic.GridBalance.gridW(v.pvPowerW, v.loadPowerW, batt, true)
            assertEquals(0.0, grid!!, 0.01)
            val state = de.isolarwidget.logic.Surplus.ampel(v.copy(gridPowerW = grid, batteryPowerW = batt), 1500, 1000L, 1000L)
            assertEquals("Aus Batterie 780 W", de.isolarwidget.ui.Format.ampel(state))
        }
    }

    @Test fun derivedBatteryPowerNeverContradictsAMeasuredZero() {
        // Umwandlungsverluste (Messung vom 22.12.2026: PV 721 W, Wechselrichter 651 W) sind kein Laden
        assertEquals(0.0, battery(""""p13126":"0.0","p13003":"721.0","p13011":"651.0"""")!!, 0.01)
        assertEquals(0.0, battery(""""p13150":"0.0","p13003":"0.0","p13011":"30.0"""")!!, 0.01)
        // Gemessene Akku-Werte haben Vorrang
        assertEquals(0.0, battery(""""p13126":"0.0","p13150":"0.0","p13003":"721.0","p13011":"651.0"""")!!, 0.01)
        assertEquals(-800.0, battery(""""p13150":"800","p13003":"0.0","p13011":"760"""")!!, 0.01)
        // Fehlt auch die Wechselrichter-Leistung, wird nicht geraten
        assertNull(battery(""""p13126":"0.0","p13003":"0.0""""))
    }

    /** Akku leer (5 %), Messung vom 24.12.2026: Der Wechselrichter zieht im Leerlauf 32 W, das Haus läuft am Netz. */
    @Test fun emptyBatteryAtNightIsGridPowerEvenWithoutDischargePoint() {
        for (points in listOf(""""p13126":"0.0","p13150":"0.0"""", """"p13126":"0.0"""")) {
            val batt = battery("""$points,"p13003":"0.0","p13011":"-32.0"""")
            assertEquals(points, 704.0, de.isolarwidget.logic.GridBalance.gridW(0.0, 704.0, batt, true)!!, 0.01)
        }
    }
}
