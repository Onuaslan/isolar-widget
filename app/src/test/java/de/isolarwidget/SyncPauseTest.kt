package de.isolarwidget

import de.isolarwidget.logic.SyncPause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class SyncPauseTest {
    private val zone = ZoneId.of("Europe/Vienna")
    private fun ms(day: Int, h: Int, m: Int) = LocalDateTime.of(2026, 12, day, h, m).atZone(zone).toInstant().toEpochMilli()
    private fun pause(from: Long?, to: Long, live: Boolean = true, pv: Boolean = true) = SyncPause.between(from, to, live, pv, zone)

    @Test fun `normaler Takt ist keine Pause`() {
        assertNull(pause(ms(30, 10, 40), ms(30, 10, 45)))
        assertNull(pause(ms(30, 10, 40), ms(30, 10, 59)))
        assertNull(pause(ms(30, 10, 40), ms(30, 11, 10), pv = false))
        assertNull(pause(ms(30, 10, 40), ms(30, 11, 10), live = false))
        assertNull(pause(null, ms(30, 11, 10)))
    }

    @Test fun `Luecke am Tag wird mit Uhrzeit gemeldet`() {
        val p = pause(ms(30, 10, 40), ms(30, 12, 5))!!
        assertEquals("Keine Werte von 10:40 bis 12:05", p.text(ms(30, 13, 0), zone))
        assertNull(p.text(ms(31, 9, 0), zone))
        assertEquals(p, SyncPause.decode(p.encode()))
    }

    @Test fun `Nacht zaehlt nicht, der Morgen danach schon`() {
        assertNull(pause(ms(29, 23, 0), ms(30, 6, 10), pv = false))
        val p = pause(ms(29, 23, 0), ms(30, 9, 0), pv = false)
        assertNotNull(p)
        assertEquals("Keine Werte von 29.12. 23:00 bis 09:00", p!!.text(ms(30, 9, 1), zone))
    }

    @Test fun `kaputter Eintrag wird ignoriert`() {
        assertNull(SyncPause.decode("x;y"))
        assertNull(SyncPause.decode("1"))
    }
}
