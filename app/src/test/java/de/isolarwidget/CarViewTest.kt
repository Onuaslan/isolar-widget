package de.isolarwidget

import de.isolarwidget.auto.CarView
import de.isolarwidget.auto.CarView.Kind
import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.data.cache.PvValues
import de.isolarwidget.data.cache.SyncStatus
import de.isolarwidget.ui.Format
import org.junit.Assert.assertEquals
import org.junit.Test

/** Texte und Takt der Android-Auto-Ansicht. */
class CarViewTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L
    private val live = PvValues(2800.0, 78.0, -1900.0, 5.43, 300.0, 606.0, 14.2, 8.1, 0.42, fromHome = true, measuredAtMs = now)
    private fun snap(v: PvValues?, status: SyncStatus = SyncStatus.OK, attempt: Long? = now, msg: String? = null) =
        PvSnapshot(v, now, attempt, status, msg, false)
    private fun text(v: PvValues, k: Kind) = CarView.tiles(snap(v), now).first { it.kind == k }.text

    @Test fun textsAsInPreview() = assertEquals(
        listOf("2,8 kW", "606 W", "78 % · lädt 300 W", "Einspeisung 1,9 kW", "5,43 kWh", "14,20 kWh", "↑ 0,42 · ↓ 8,10 kWh", "Live ${Format.time(now)}"),
        CarView.tiles(snap(live), now).map { it.text },
    )

    @Test fun directions() {
        assertEquals("Bezug 500 W", text(live.copy(gridPowerW = 500.0), Kind.NETZ))
        assertEquals("–", text(live.copy(gridPowerW = null), Kind.NETZ))
        assertEquals("78 % · entlädt 900 W", text(live.copy(batteryPowerW = -900.0), Kind.AKKU))
        assertEquals("78 %", text(live.copy(batteryPowerW = null), Kind.AKKU))
    }

    @Test fun standNamesTheSource() {
        val cloud = live.copy(fromHome = false, measuredAtMs = now - 7 * min)
        assertEquals("Cloud ${Format.time(now - 7 * min)}", CarView.stand(snap(cloud), now))
        assertEquals("Abruf ${Format.time(now)}", CarView.stand(snap(cloud.copy(measuredAtMs = null)), now))
        assertEquals("veraltet · ${Format.time(now)}", CarView.stand(snap(live, SyncStatus.STALE), now))
        assertEquals("veraltet · ${Format.time(now)}", CarView.stand(snap(live), now + 2 * 60 * min))
    }

    @Test fun emptyTextExplainsWhy() {
        assertEquals("Noch keine Daten. Bitte PV Control am Handy einrichten.", CarView.emptyText(null, false))
        assertEquals("Lade Werte…", CarView.emptyText(null, true))
        assertEquals("Keine Werte: Kein Internet", CarView.emptyText(snap(null, SyncStatus.ERROR, msg = "Kein Internet"), true))
    }

    @Test fun pace() {
        val cloud = live.copy(fromHome = false)
        assertEquals(1 * min, CarView.waitMs(snap(live), now))
        assertEquals(5 * min, CarView.waitMs(snap(cloud), now))
        assertEquals(2 * min, CarView.waitMs(snap(live, SyncStatus.STALE), now))
        assertEquals(0L, CarView.waitMs(snap(live), now + 3 * min))
        assertEquals(0L, CarView.waitMs(snap(null, SyncStatus.ERROR, attempt = null), now))
        // Beim Öffnen auch Cloud-Werte neu holen, sobald sie älter als 1 min sind
        assertEquals(0L, CarView.waitMs(snap(cloud), now + 2 * min, opening = true))
        assertEquals(1 * min, CarView.waitMs(snap(cloud), now, opening = true))
        assertEquals(0L, CarView.waitMs(snap(cloud), now - 60 * min))
    }
}
