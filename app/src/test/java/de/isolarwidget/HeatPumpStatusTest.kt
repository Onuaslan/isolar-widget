package de.isolarwidget

import de.isolarwidget.logic.HeatPumpCheck
import de.isolarwidget.logic.HeatPumpStatus
import de.isolarwidget.logic.HeatPumpStatus.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class HeatPumpStatusTest {
    private val zone = ZoneId.of("Europe/Vienna")
    private fun ms(h: Int, m: Int, day: Int = 25) = LocalDateTime.of(2026, 12, day, h, m).atZone(zone).toInstant().toEpochMilli()
    private fun check(surplus: Double? = 2300.0, soc: Double? = 46.0, sent: Boolean = false, failed: Boolean = false, at: Long = ms(10, 35)) =
        HeatPumpCheck(at, surplus, soc, 1500, sent, failed)
    private fun status(c: HeatPumpCheck?, last: Long? = null, on: Boolean = true, installed: Boolean = true) =
        HeatPumpStatus.of(on, installed, c, last, ms(10, 40), zone)

    @Test fun sent() = assertEquals(
        HeatPumpStatus(Kind.SENT, "Signal gesendet um 10:35", listOf("Überschuss 2.300 W, Akku 46 %")), status(check(sent = true), ms(10, 35)))

    @Test fun tooLittleSurplus() = assertEquals(
        HeatPumpStatus(Kind.BLOCKED, "Nicht gesendet: zu wenig Überschuss", listOf("900 W von 1.500 W, Akku 46 %", "Stand 10:35, zuletzt gesendet 09:50")),
        status(check(surplus = 900.0), ms(9, 50)))

    @Test fun batteryLowAndNothingSentToday() = assertEquals(
        HeatPumpStatus(Kind.BLOCKED, "Nicht gesendet: Akku unter 20 %", listOf("Akku 19 %, Überschuss 2.300 W", "Stand 10:35, heute noch nichts gesendet")),
        status(check(soc = 19.9), ms(12, 0, day = 24)))

    @Test fun missingOrFailed() {
        assertEquals("Nicht gesendet: Netzwert fehlt", status(check(surplus = null)).title)
        assertEquals("Nicht gesendet: Akkustand fehlt", status(check(soc = null)).title)
        assertEquals("Nicht gesendet: Abruf fehlgeschlagen", status(check(null, null, failed = true)).title)
    }

    @Test fun drawingFromGridShowsZeroSurplus() =
        assertEquals("0 W von 1.500 W, Akku 46 %", status(check(surplus = -700.0)).lines.first())

    @Test fun offNotInstalledNotChecked() {
        assertEquals("Senden ist ausgeschaltet", status(check(sent = true), on = false).title)
        assertEquals("WP Control ist nicht installiert", status(check(), installed = false).title)
        assertEquals("Noch nicht geprüft", status(null).title)
    }

    @Test fun oldCheckShowsDate() =
        assertEquals("Signal gesendet um 24.12. 14:00", status(check(sent = true, at = ms(14, 0, day = 24))).title)

    @Test fun survivesSaving() {
        for (c in listOf(check(sent = true), check(null, null, failed = true))) assertEquals(c, HeatPumpCheck.decode(c.encode()))
        assertNull(HeatPumpCheck.decode("kaputt"))
    }
}
