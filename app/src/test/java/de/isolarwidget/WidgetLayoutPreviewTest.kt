package de.isolarwidget

import android.appwidget.AppWidgetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.provideContent
import org.robolectric.RuntimeEnvironment
import androidx.glance.ExperimentalGlanceApi
import de.isolarwidget.data.cache.DayCurve
import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.data.cache.PvValues
import de.isolarwidget.data.cache.SyncStatus
import de.isolarwidget.settings.Settings
import de.isolarwidget.data.forecast.SunOutlook
import de.isolarwidget.logic.DayForecast
import de.isolarwidget.logic.SunLevel
import de.isolarwidget.settings.ThemeMode
import de.isolarwidget.ui.widget.CacheWidget
import de.isolarwidget.ui.widget.NowWidget
import de.isolarwidget.ui.widget.SmallWidget
import de.isolarwidget.ui.widget.WideWidget
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/** Rendert die kompletten Widgets mit Beispieldaten als PNG (build/previews/widget_*.png). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w400dp-h880dp-xhdpi")
@OptIn(ExperimentalGlanceApi::class)
class WidgetLayoutPreviewTest {

    private val out = File("build/previews").apply { mkdirs() }

    private val snap = PvSnapshot(
        values = PvValues(
            pvPowerW = 2800.0, batterySocPct = 78.0, gridPowerW = -1900.0, dailyYieldKwh = 5.43,
            loadPowerW = 606.0, consumptionTodayKwh = 14.2, gridBuyTodayKwh = 2.56, feedInTodayKwh = 0.49,
        ),
        lastUpdatedEpochMs = System.currentTimeMillis(), lastAttemptEpochMs = null,
        status = SyncStatus.OK, message = null, syncing = false,
        curve = DayCurve(
            LocalDate.now().toString(),
            List(96) { i -> if (i <= 52) (if (i in 30..66) Math.sin((i - 30) / 36.0 * Math.PI) * 3000 else 0.0).toFloat() else null },
            List(96) { i -> if (i <= 52) (400 + 300 * Math.sin(i / 6.0) + if (i in 40..43) 5000 else 0).toFloat() else null },
        ),
    )

    private class Fixed(val w: CacheWidget, val s: PvSnapshot, val cfg: Settings, val o: SunOutlook = SunOutlook.EMPTY) : GlanceAppWidget() {
        override val sizeMode = SizeMode.Single
        override suspend fun provideGlance(context: android.content.Context, id: GlanceId) {
            provideContent { w.Content(s, cfg, o) }
        }
    }

    /** Heute und morgen gleiche Stufe, damit die Vorschau unabhängig von der Uhrzeit des Builds passt. */
    private fun outlook(l: SunLevel) = SunOutlook(
        (0L..2L).map { DayForecast(LocalDate.now().plusDays(it), 2.0, 9.0, l) }, 4.5, System.currentTimeMillis(),
    )

    /** Fehler landen als Text neben den Bildern, damit man sie im Branch "previews" sieht. */
    private fun render(
        name: String, widget: CacheWidget, stage: DpSize, real: DpSize,
        s: PvSnapshot = snap, cfg: Settings = Settings(), o: SunOutlook = SunOutlook.EMPTY,
    ) {
        try {
            doRender(name, widget, stage, real, s, cfg, o)
        } catch (t: Throwable) {
            File(out, name.replace(".png", "_fehler.txt")).writeText(t.stackTraceToString())
            throw t
        }
    }

    private fun doRender(name: String, widget: CacheWidget, stage: DpSize, real: DpSize, s: PvSnapshot, cfg: Settings, o: SunOutlook) = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val opts = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, real.width.value.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, real.width.value.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, real.height.value.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, real.height.value.toInt())
        }
        val rv = Fixed(widget, s, cfg, o).compose(ctx, options = opts, size = stage)
        val d = ctx.resources.displayMetrics.density
        val wPx = (real.width.value * d).toInt(); val hPx = (real.height.value * d).toInt()
        val parent = FrameLayout(ctx)
        val v = rv.apply(ctx, parent)
        parent.addView(v)
        parent.measure(View.MeasureSpec.makeMeasureSpec(wPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(hPx, View.MeasureSpec.EXACTLY))
        parent.layout(0, 0, wPx, hPx)
        val bmp = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp); c.drawColor(0xFF6B3A2A.toInt()); parent.draw(c)
        File(out, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun wideFull() = render("widget_wide.png", WideWidget(), DpSize(250.dp, 162.dp), DpSize(345.dp, 187.dp))
    @Test fun wideMin() = render("widget_wide_min.png", WideWidget(), DpSize(250.dp, 162.dp), DpSize(300.dp, 162.dp))
    @Test fun wideOneRow() = render("widget_wide_4x1.png", WideWidget(), DpSize(250.dp, 40.dp), DpSize(345.dp, 72.dp))
    @Test fun wideCompact() = render("widget_wide_compact.png", WideWidget(), DpSize(250.dp, 100.dp), DpSize(600.dp, 175.dp))
    @Test fun small() = render("widget_small.png", SmallWidget(), DpSize(110.dp, 172.dp), DpSize(170.dp, 187.dp))

    // ---- neue Funktionen ----
    private fun aged(min: Int) = snap.copy(lastUpdatedEpochMs = System.currentTimeMillis() - min * 60_000L)

    @Test fun now() = render("widget_now.png", NowWidget(), DpSize(110.dp, 172.dp), DpSize(170.dp, 187.dp))
    @Test fun nowStale() = render("widget_now_grau.png", NowWidget(), DpSize(110.dp, 172.dp), DpSize(170.dp, 187.dp), aged(20))
    @Test fun smallAlt() = render("widget_small_alt.png", SmallWidget(), DpSize(110.dp, 172.dp), DpSize(170.dp, 187.dp), aged(60))
    @Test fun smallOffline() = render("widget_small_offline.png", SmallWidget(), DpSize(110.dp, 172.dp), DpSize(170.dp, 187.dp), aged(200))
    @Test fun wideLight() = render("widget_wide_hell.png", WideWidget(), DpSize(250.dp, 162.dp), DpSize(345.dp, 187.dp), cfg = Settings(theme = ThemeMode.HELL))
    @Test fun nowLight() = render("widget_now_hell.png", NowWidget(), DpSize(110.dp, 172.dp), DpSize(170.dp, 187.dp), cfg = Settings(theme = ThemeMode.HELL))

    // ---- 4×3 mit Sonnen-Prognose ----
    @Test fun tallGood() = render("widget_wide_4x3_gut.png", WideWidget(), DpSize(250.dp, 240.dp), DpSize(345.dp, 280.dp), o = outlook(SunLevel.GUT))
    @Test fun tallMid() = render("widget_wide_4x3_mittel.png", WideWidget(), DpSize(250.dp, 240.dp), DpSize(345.dp, 280.dp), o = outlook(SunLevel.MITTEL))
    @Test fun tallLow() = render("widget_wide_4x3_wenig.png", WideWidget(), DpSize(250.dp, 240.dp), DpSize(345.dp, 280.dp), o = outlook(SunLevel.WENIG))
    @Test fun tallNoForecast() = render("widget_wide_4x3_ohne_prognose.png", WideWidget(), DpSize(250.dp, 240.dp), DpSize(345.dp, 280.dp))
    @Test fun tallLight() = render("widget_wide_4x3_hell.png", WideWidget(), DpSize(250.dp, 240.dp), DpSize(345.dp, 280.dp), cfg = Settings(theme = ThemeMode.HELL), o = outlook(SunLevel.GUT))

    // ---- wie auf dem Honor: große Systemschrift, schmaleres Widget ----
    private fun honor(block: () -> Unit) {
        RuntimeEnvironment.setFontScale(1.15f)
        try { block() } finally { RuntimeEnvironment.setFontScale(1f) }
    }
    private val honorSnap get() = snap.copy(values = snap.values!!.copy(consumptionTodayKwh = 15.2, dailyYieldKwh = 3.0, pvPowerW = 2600.0, loadPowerW = 800.0))

    @Test fun honorSmall() = honor { render("widget_small_honor.png", SmallWidget(), DpSize(110.dp, 172.dp), DpSize(150.dp, 180.dp), honorSnap) }
    @Test fun honorTallGood() = honor { render("widget_wide_4x3_honor_gut.png", WideWidget(), DpSize(250.dp, 240.dp), DpSize(310.dp, 255.dp), honorSnap, o = outlook(SunLevel.GUT)) }
    private fun from(home: Boolean) = honorSnap.copy(values = honorSnap.values!!.copy(fromHome = home, measuredAtMs = System.currentTimeMillis() - 4 * 60_000L))
    @Test fun honorTallHome() = honor { render("widget_wide_4x3_honor_heimnetz.png", WideWidget(), DpSize(250.dp, 240.dp), DpSize(310.dp, 255.dp), from(true), o = outlook(SunLevel.GUT)) }
    @Test fun honorTallCloud() = honor { render("widget_wide_4x3_honor_cloud.png", WideWidget(), DpSize(250.dp, 240.dp), DpSize(310.dp, 255.dp), from(false), o = outlook(SunLevel.GUT)) }
    @Test fun honorSmallCloud() = honor { render("widget_small_honor_cloud.png", SmallWidget(), DpSize(110.dp, 172.dp), DpSize(150.dp, 180.dp), from(false)) }
    @Test fun honorTallLow() = honor { render("widget_wide_4x3_honor_wenig.png", WideWidget(), DpSize(250.dp, 240.dp), DpSize(310.dp, 255.dp), honorSnap, o = outlook(SunLevel.WENIG)) }
    @Test fun honorTallNone() = honor { render("widget_wide_4x3_honor_ohne.png", WideWidget(), DpSize(250.dp, 240.dp), DpSize(310.dp, 255.dp), honorSnap) }

    // ---- Wasch-Empfehlung nach echter Produktion (Wetterbericht: heute kaum Sonne, morgen schön) ----
    private fun hourlyOutlook(todayW: Double): SunOutlook {
        fun day(i: Long, w: Double) = DayForecast(LocalDate.now().plusDays(i), 1.0, null, SunLevel.WENIG,
            hourlyW = List(24) { w }, codes = List(24) { 3 }, thresholdW = 200.0)
        return SunOutlook(listOf(day(0, todayW), day(1, 300.0)), null, System.currentTimeMillis())
    }
    private fun washNow(name: String, pv: Double, load: Double, todayW: Double = 60.0) = honor {
        val s = snap.copy(
            values = snap.values!!.copy(consumptionTodayKwh = 15.2, dailyYieldKwh = 3.0, pvPowerW = pv, loadPowerW = load, gridPowerW = load - pv),
            curve = DayCurve.EMPTY,
        )
        render(name, WideWidget(), DpSize(250.dp, 240.dp), DpSize(310.dp, 255.dp), s, o = hourlyOutlook(todayW))
    }
    @Test fun washNowGood() = washNow("widget_wide_4x3_honor_wasch_jetzt.png", 2500.0, 600.0)
    @Test fun washNowSome() = washNow("widget_wide_4x3_honor_wasch_geht.png", 1500.0, 600.0)
    @Test fun washNowHouse() = washNow("widget_wide_4x3_honor_wasch_haus.png", 2500.0, 2600.0)
    @Test fun washNowWait() = washNow("widget_wide_4x3_honor_wasch_warten.png", 300.0, 600.0, todayW = 260.0)
    @Test fun washNowForecast() = washNow("widget_wide_4x3_honor_wasch_nicht.png", 200.0, 600.0)

    /** Nach „Aktualisieren“ im Heimnetz: Hinweis und Kurvenende zeigen live 4,1 kW, obwohl die Cloud noch 3,2 kW meldet. */
    @Test fun washNowLive() = honor {
        val t = System.currentTimeMillis()
        val cloud = snap.values!!.copy(pvPowerW = 3100.0, loadPowerW = 3200.0, gridPowerW = 0.0, batteryPowerW = -100.0)
        val live = cloud.copy(pvPowerW = 3300.0, loadPowerW = 4100.0, batteryPowerW = -800.0, fromHome = true, measuredAtMs = t)
        val n = java.time.LocalTime.now().let { (it.hour * 60 + it.minute) / 15 }
        fun line(w: Float) = List(96) { i -> if (i > n) null else if (i > n - 4) w else 400f }
        render("widget_wide_4x3_honor_wasch_live.png", WideWidget(), DpSize(250.dp, 240.dp), DpSize(310.dp, 255.dp),
            snap.copy(values = live, cloud = cloud, curve = DayCurve(LocalDate.now().toString(), line(3100f), line(3200f))), o = hourlyOutlook(60.0))
    }
}
