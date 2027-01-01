package de.isolarwidget

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.data.cache.PvValues
import de.isolarwidget.data.cache.SyncStatus
import de.isolarwidget.data.forecast.SunOutlook
import de.isolarwidget.logic.DayForecast
import de.isolarwidget.logic.SunLevel
import de.isolarwidget.logic.YieldRange
import de.isolarwidget.settings.ForecastConfig
import de.isolarwidget.settings.Settings
import de.isolarwidget.settings.ThemeMode
import de.isolarwidget.ui.SunForecastCard
import de.isolarwidget.ui.theme.Pv
import de.isolarwidget.ui.theme.PvTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Rendert die Karte „Sonnen-Prognose“ (build/previews/app_prognose_*.png). Die Karte liest die echte Uhrzeit, deshalb
 * liegt die gemeldete Sonne je Bild vor oder nach „jetzt“: So passt das Ergebnis zu jeder Build-Zeit.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w400dp-h880dp-xhdpi")
class WidgetForecastCardPreviewTest {
    private val out = File("build/previews").apply { mkdirs() }

    private fun render(name: String, fontScale: Float, yieldKwh: Double, over: Boolean) {
        RuntimeEnvironment.setFontScale(fontScale)
        val now = LocalDateTime.now()
        val today = LocalDate.now()
        val sunny = List<Double?>(24) { if (it in 9..14) 260.0 else 0.0 }
        val grey = List<Double?>(24) { if (it in 9..14) 90.0 else 0.0 }
        val hours = List<Double?>(24) { if (over) (if (it < now.hour) 200.0 else 0.0) else if (it > now.hour) 260.0 else 0.0 }
        fun day(i: Long, h: List<Double?>, r: YieldRange, l: SunLevel) =
            DayForecast(today.plusDays(i), 1.5, r.kwh, l, chancePct = 60, hourlyW = h, codes = List(24) { 3 }, thresholdW = 220.0, range = r)
        val outlook = SunOutlook(
            listOf(
                day(0, hours, YieldRange(9.0, 6.0, 14.0), SunLevel.MITTEL),
                day(1, grey, YieldRange(7.0, 4.0, 9.0), SunLevel.WENIG),
                day(2, sunny, YieldRange(12.0, 9.0, 15.0), SunLevel.GUT),
            ), 4.5, 0L, morning = YieldRange(9.0, 6.0, 14.0), hits = 10 to 14,
        )
        val at = System.currentTimeMillis()
        val snap = PvSnapshot(PvValues(0.0, 41.0, 0.0, yieldKwh, loadPowerW = 650.0, measuredAtMs = at), at, null, SyncStatus.OK, null, false)
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            PvTheme(ThemeMode.DUNKEL) {
                Box(Modifier.fillMaxSize().background(Pv.background).padding(18.dp)) {
                    SunForecastCard(outlook, Settings(forecast = ForecastConfig(lat = 48.0, lon = 16.0)), snap, onSetup = {})
                }
            }
        }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val v = activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        File(out, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun morning() = render("app_prognose_morgens.png", 1f, 0.2, over = false)
    @Test fun evening() = render("app_prognose_abends.png", 1f, 14.0, over = true)
    @Test fun eveningBigFont() = render("app_prognose_abends_gross.png", 1.45f, 14.0, over = true)
    @Test fun morningBigFont() = render("app_prognose_morgens_gross.png", 1.45f, 0.2, over = false)
}
