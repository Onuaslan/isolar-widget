package de.isolarwidget

import de.isolarwidget.data.cache.PvValues
import de.isolarwidget.link.HeatPumpLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Vertrag mit WP Control (lwp-widget): Aktionsnamen und Pakete müssen dort genau so im Manifest stehen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class HeatPumpLinkTest {

    @Test fun sendsStartSignalAndValuesToBothVariants() {
        val app = RuntimeEnvironment.getApplication()
        HeatPumpLink.send(app, PvValues(pvPowerW = 3000.0, batterySocPct = 50.0, gridPowerW = -2000.0, dailyYieldKwh = null, batteryPowerW = 0.0))

        val sent = shadowOf(app).broadcastIntents.filter { it.action?.startsWith("de.onur.aquarea.") == true }
        for (pkg in listOf("de.onur.aquarea.widget", "com.lwp.meineapp")) {
            assertEquals(
                listOf("de.onur.aquarea.HOT_WATER_START", "de.onur.aquarea.PV_UPDATE"),
                sent.filter { it.`package` == pkg }.map { it.action }.sortedBy { it },
            )
        }
        val old = sent.first { it.action == "de.onur.aquarea.PV_UPDATE" }
        assertEquals(-2000.0, old.getDoubleExtra("gridPowerW", 0.0), 0.0)
        assertTrue(old.hasExtra("batterySocPct"))
    }
}
