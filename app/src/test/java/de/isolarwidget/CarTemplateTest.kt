package de.isolarwidget

import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.MessageTemplate
import de.isolarwidget.auto.pvTemplate
import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.data.cache.PvValues
import de.isolarwidget.data.cache.SyncStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Android Auto beendet die App nach wenigen „neuen“ Ansichten. Neue Werte müssen deshalb als Auffrischung gelten. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CarTemplateTest {
    private fun template(s: PvSnapshot?) = pvTemplate(RuntimeEnvironment.getApplication(), s, true) {}
    private fun snap(v: PvValues?, at: Long, status: SyncStatus = SyncStatus.OK) = PvSnapshot(v, at, at, status, null, false)
    @Suppress("DEPRECATION")
    private fun GridTemplate.items() = singleList!!.items.map { it as GridItem }

    @Suppress("DEPRECATION")
    @Test fun newValuesKeepTitles() {
        val at = System.currentTimeMillis()
        val all = listOf(
            snap(PvValues(2800.0, 78.0, -1900.0, 5.43, 300.0, 606.0, fromHome = true, measuredAtMs = at), at),
            snap(PvValues(0.0, 5.0, 782.0, 5.5, -40.0, 782.0), at - 60_000),
            snap(PvValues(null, null, null, null), at, SyncStatus.STALE),
        ).map { template(it) as GridTemplate }
        assertEquals(1, all.map { it.title.toString() }.toSet().size)
        assertEquals(1, all.map { t -> t.items().map { it.title.toString() } }.toSet().size)
        assertEquals(8, all[0].items().size)
        assertNotEquals(all[0].items().map { it.text.toString() }, all[1].items().map { it.text.toString() })
    }

    @Test fun withoutValuesShowsMessage() = assertTrue(template(null) is MessageTemplate)
}
