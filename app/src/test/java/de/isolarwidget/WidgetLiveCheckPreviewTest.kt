package de.isolarwidget

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.data.cache.PvValues
import de.isolarwidget.data.cache.SyncStatus
import de.isolarwidget.logic.LiveFresh
import de.isolarwidget.logic.RawPoint
import de.isolarwidget.settings.ThemeMode
import de.isolarwidget.ui.DayTiles
import de.isolarwidget.ui.HeroCard
import de.isolarwidget.ui.LiveCheckEntry
import de.isolarwidget.ui.LiveCheckResult
import de.isolarwidget.ui.LiveCheckScreen
import de.isolarwidget.ui.theme.Pv
import de.isolarwidget.ui.theme.PvTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Rendert Einstieg und Ansicht der Live-Prüfung mit Beispieldaten (build/previews/app_live_*.png). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w400dp-h880dp-xhdpi")
class WidgetLiveCheckPreviewTest {
    private val out = File("build/previews").apply { mkdirs() }
    private val at = System.currentTimeMillis()
    private val snap = PvSnapshot(
        PvValues(675.0, 46.0, -4.0, 2.3, loadPowerW = 282.0, batteryPowerW = 389.0, consumptionTodayKwh = 7.4, gridCalculated = true,
            gridBasis = "Haus 282 W − PV 675 W + Akku lädt 389 W = 4 W Einsp."),
        at - 5 * 60_000L, null, SyncStatus.OK, null, false,
    )
    private val fresh = LiveFresh(at, 675.0, 282.0, 46.0, null, 389.0, listOf(
        RawPoint("83033", "PV-Leistung", "675 W"), RawPoint("83106", "Hausverbrauch", "282 W"), RawPoint("83549", "Netzleistung", null),
        RawPoint("83102", "Netzbezug heute", "5.129 Wh"), RawPoint("83072", "Einspeisung heute", "0 Wh"),
    ))

    private fun render(name: String, mode: ThemeMode, content: @Composable () -> Unit) {
        try {
            val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
            activity.setContent { PvTheme(mode) { Box(Modifier.fillMaxSize().background(Pv.background)) { content() } } }
            shadowOf(android.os.Looper.getMainLooper()).idle()
            val v = activity.window.decorView
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(bmp))
            File(out, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } catch (t: Throwable) {
            File(out, name.replace(".png", "_fehler.txt")).writeText(t.stackTraceToString())
            throw t
        }
    }

    private fun screen(name: String, mode: ThemeMode) =
        render(name, mode) { LiveCheckScreen(LiveCheckResult(snap, fresh, null, "Text"), false, {}, {}) }

    @Test fun dark() = screen("app_live_pruefung.png", ThemeMode.DUNKEL)
    @Test fun light() = screen("app_live_pruefung_hell.png", ThemeMode.HELL)
    @Test @Config(qualifiers = "w800dp-h880dp-xhdpi") fun foldable() = screen("app_live_pruefung_breit.png", ThemeMode.DUNKEL)
    @Test fun entry() = render("app_live_einstieg.png", ThemeMode.DUNKEL) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            HeroCard(snap) {}
            DayTiles(snap.values)
            LiveCheckEntry(true) {}
            LiveCheckEntry(false) {}
        }
    }

    // Heimnetz-Modus
    private fun p(n: String, v: String, u: String = "kW") = de.isolarwidget.logic.HomePoint(n, v, u)
    private val home = with(de.isolarwidget.logic.HomeReading) {
        of(at, listOf(p(PV, "2.800"), p(LOAD, "0.600"), p(FEED, "1.900"), p(BUY, "0.000"), p(CHARGE, "0.300"), p(DISCHARGE, "0.000"), p(SOC, "78.0", "%")))
    }
    private val sh10t = with(de.isolarwidget.logic.HomeReading) {
        of(at, listOf(p(PV, "4.283"), p(LOAD, "--"), p(FEED, "--"), p(BUY, "--"), p(CHARGE, "0.000"), p(DISCHARGE, "0.840"), p(SOC, "28.5", "%"),
            p(OUTPUT, "4.960"), p(BACKUP, "4911", "W")))
    }
    @Test fun homeTestCalculated() = render("app_heimnetz_test_berechnet.png", ThemeMode.DUNKEL) {
        de.isolarwidget.ui.HomeTestScreen(de.isolarwidget.ui.HomeTestResult(sh10t, "SH10T", null), false, false, {}, {}, {})
    }
    private val access = de.isolarwidget.data.home.HomeAccess("192.168.178.85", "user", "beispiel", "x", true)
    @Test fun homeCard() = render("app_heimnetz_karte.png", ThemeMode.DUNKEL) {
        Column(Modifier.padding(18.dp)) { de.isolarwidget.ui.HomeModeCard(access, {}, {}, {}) }
    }
    @Test fun homeTest() = render("app_heimnetz_test.png", ThemeMode.DUNKEL) {
        de.isolarwidget.ui.HomeTestScreen(de.isolarwidget.ui.HomeTestResult(home, "SH10RT", null), false, false, {}, {}, {})
    }
    @Test fun homeTestError() = render("app_heimnetz_fehler.png", ThemeMode.HELL) {
        de.isolarwidget.ui.HomeTestScreen(de.isolarwidget.ui.HomeTestResult(null, "", de.isolarwidget.data.home.HomeException.Unreachable().message), false, false, {}, {}, {})
    }

    // WP Control: Signal ab Überschuss
    private fun wpCheck(surplus: Double, sent: Boolean) = de.isolarwidget.logic.HeatPumpCheck(at, surplus, 46.0, 1500, sent)
    private fun wpCard(name: String, mode: ThemeMode, vararg checks: de.isolarwidget.logic.HeatPumpCheck?, allowed: Boolean = true, pause: String? = null) = render(name, mode) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            checks.forEach { c ->
                val on = c != null
                de.isolarwidget.ui.WpControlCard(de.isolarwidget.settings.Settings(heatPumpLink = on), de.isolarwidget.logic.HeatPumpStatus.of(on, true, c, null), allowed, pause, {}) {}
            }
        }
    }
    @Test fun wpControlCard() = wpCard("app_wp_control.png", ThemeMode.DUNKEL, wpCheck(2300.0, true), wpCheck(900.0, false))
    @Test fun wpControlCardBackground() = wpCard("app_wp_control_hintergrund.png", ThemeMode.DUNKEL, wpCheck(900.0, false),
        allowed = false, pause = "Keine Werte von 10:40 bis 12:05")
    @Test fun wpControlCardLight() = wpCard("app_wp_control_aus_hell.png", ThemeMode.HELL, wpCheck(900.0, false), null)

    // Kopf, „Gerade“ und Kacheln bei verschiedenen Schriftgrößen, wie auf dem Handy des Nutzers (360 dp breit)
    private fun top(name: String, fontScale: Float, live: Boolean = false) {
        org.robolectric.RuntimeEnvironment.setFontScale(fontScale)
        val v = PvValues(0.0, 41.0, 0.0, 14.0, loadPowerW = 650.0, batteryPowerW = -650.0, consumptionTodayKwh = 18.91, measuredAtMs = at)
            .let { if (live) sh10t.mergeInto(it) else it }
        val s = PvSnapshot(v, at, at, SyncStatus.OK, null, false)
        render(name, ThemeMode.DUNKEL) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                de.isolarwidget.ui.AppHeader(s, "Anlage Mustermann"); HeroCard(s) {}; DayTiles(v)
            }
        }
    }
    @Test @Config(qualifiers = "w360dp-h600dp-xhdpi") fun fontNormal() = top("app_schrift_normal.png", 1f)
    @Test @Config(qualifiers = "w360dp-h600dp-xhdpi") fun liveNormal() = top("app_live_werte.png", 1f, live = true)
    @Test @Config(qualifiers = "w360dp-h600dp-xhdpi") fun liveLarge() = top("app_live_werte_gross.png", 1.3f, live = true)
    @Test @Config(qualifiers = "w360dp-h600dp-xhdpi") fun fontLarge() = top("app_schrift_gross.png", 1.3f)
    @Test @Config(qualifiers = "w360dp-h700dp-xhdpi") fun fontHuge() = top("app_schrift_riesig.png", 2f)
}
