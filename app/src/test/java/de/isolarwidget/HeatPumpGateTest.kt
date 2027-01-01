package de.isolarwidget

import de.isolarwidget.data.cache.PvValues
import de.isolarwidget.logic.HeatPumpGate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeatPumpGateTest {

    /** Netz: + Bezug / − Einspeisung, Akku: + laden / − entladen. */
    private fun may(grid: Double?, batt: Double? = 0.0, soc: Double? = 80.0, min: Int = 1500) =
        HeatPumpGate.maySend(PvValues(pvPowerW = null, batterySocPct = soc, gridPowerW = grid, dailyYieldKwh = null, batteryPowerW = batt), min)

    @Test fun needsSurplusAndBattery() {
        assertTrue(may(-2000.0))
        assertFalse(may(-1000.0))
        assertFalse(may(-2000.0, soc = 19.9))
        assertTrue(may(-2000.0, soc = 20.0))
    }

    @Test fun thresholdIsFreelySelectable() {
        assertTrue(may(-500.0, min = 500))
        assertFalse(may(-499.0, min = 500))
        assertTrue(may(-1730.0, min = 1730))
        // Selbst bei Schwelle 0 muss wirklich Überschuss da sein
        assertFalse(may(0.0, min = 0))
        assertFalse(may(300.0, min = 0))
    }

    @Test fun chargingCountsAsSurplusDischargingDoesNot() {
        assertTrue(may(0.0, batt = 1800.0, soc = 40.0))
        assertFalse(may(-1800.0, batt = -600.0))
        assertFalse(may(1000.0, batt = 1800.0))
    }

    @Test fun missingValuesMeanNoSignal() {
        assertFalse(may(null))
        assertFalse(may(-2000.0, soc = null))
        assertTrue(may(-2000.0, batt = null))
    }
}
