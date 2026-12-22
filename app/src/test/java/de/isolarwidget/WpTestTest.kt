package de.isolarwidget

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.isolarwidget.link.HeatPumpLink
import de.isolarwidget.logic.WpAnswer
import de.isolarwidget.logic.WpOutcome
import de.isolarwidget.logic.WpTest
import de.isolarwidget.logic.WpTestRun
import de.isolarwidget.logic.WpTestValues
import de.isolarwidget.settings.Settings
import de.isolarwidget.settings.ThemeMode
import de.isolarwidget.ui.WpControlCard
import de.isolarwidget.ui.WpTestScreen
import de.isolarwidget.ui.theme.Pv
import de.isolarwidget.ui.theme.PvTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowPackageManager
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Livetest für WP Control: Senden und Antwort (mit nachgestelltem Empfänger) und die Ansichten als Bild. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w400dp-h1500dp-xhdpi")
class WpTestTest {
    private val app = org.robolectric.RuntimeEnvironment.getApplication()
    private val pkg = "com.lwp.meineapp"
    private val surplus = WpTest.PRESETS.first().second
    private val received = mutableListOf<Intent>()

    /** WP Control nachstellen: installiert, kennt [actions], antwortet mit [reply] (null = alte Version ohne Antwort). */
    private fun wpControl(vararg actions: String, reply: Pair<String, String>?) {
        val pm: ShadowPackageManager = shadowOf(app.packageManager)
        pm.installPackage(PackageInfo().apply { packageName = pkg })
        val name = ComponentName(pkg, "$pkg.PvUpdateReceiver")
        pm.addReceiverIfNotPresent(name)
        actions.forEach { a ->
            pm.addIntentFilterForReceiver(name, IntentFilter(a))
            app.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    received += i
                    if (reply != null) setResult(1, null, Bundle().apply { putString("outcome", reply.first); putString("reason", reply.second) })
                }
            }, IntentFilter(a), Context.RECEIVER_EXPORTED)
        }
    }

    private fun send(values: WpTestValues, dryRun: Boolean): WpAnswer {
        val job = CoroutineScope(Dispatchers.Unconfined).async { HeatPumpLink.test(app, values.toPvValues(), dryRun) }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue("Antwort muss da sein", job.isCompleted)
        return job.getCompleted().single()
    }

    @Test fun dryRunUsesOwnActionAndReturnsAnswer() {
        wpControl(HeatPumpLink.ACTION, HeatPumpLink.ACTION_TEST, reply = "start" to "1500 W Überschuss, Speicher 43 °C")
        val a = send(surplus, dryRun = true)
        assertEquals(WpOutcome.START to "1500 W Überschuss, Speicher 43 °C", a.outcome to a.reason)
        val i = received.single()
        assertEquals(HeatPumpLink.ACTION_TEST, i.action)
        assertEquals(-1500.0, i.getDoubleExtra("gridPowerW", 0.0), 0.0)
        assertEquals(80.0, i.getDoubleExtra("batterySocPct", 0.0), 0.0)
        assertTrue(i.getBooleanExtra("test", false))
    }

    @Test fun realTestUsesTheNormalAction() {
        wpControl(HeatPumpLink.ACTION, HeatPumpLink.ACTION_TEST, reply = "nothing" to "Automatik in WP Control ist aus")
        assertEquals(WpOutcome.NOTHING, send(surplus, dryRun = false).outcome)
        assertEquals(HeatPumpLink.ACTION, received.single().action)
    }

    @Test fun oldWpControlNeverGetsDryRun() {
        wpControl(HeatPumpLink.ACTION, reply = null)
        assertEquals(WpOutcome.NOT_SUPPORTED, send(surplus, dryRun = true).outcome)
        assertTrue(received.isEmpty())
        assertEquals(WpOutcome.NO_REPLY, send(surplus, dryRun = false).outcome)
    }

    @Test fun notInstalled() = assertEquals(WpOutcome.NOT_INSTALLED, send(surplus, dryRun = true).outcome)

    @Test fun labels() {
        assertEquals("1.500 W Einspeisung", WpTest.gridLabel(-1500))
        assertEquals("500 W Bezug", WpTest.gridLabel(500))
        assertEquals("Würde Warmwasser einschalten", WpTest.headline(WpOutcome.START, true))
        assertEquals("Warmwasser eingeschaltet", WpTest.headline(WpOutcome.START, false))
    }

    // ---------- Vorschau (build/previews/app_wptest_*.png) ----------

    private val at = System.currentTimeMillis()
    private val runs = listOf(
        WpTestRun(at, surplus, true, listOf(WpAnswer(WpOutcome.START, "1500 W Überschuss, Speicher 43 °C", 1800))),
        WpTestRun(at - 180_000, WpTestValues(500, 0, 300, 80), true, listOf(WpAnswer(WpOutcome.NOTHING, "Überschuss zu klein: 0 W (Start ab 1500 W)", 1500))),
    )

    private fun render(name: String, mode: ThemeMode, content: @androidx.compose.runtime.Composable () -> Unit) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent { PvTheme(mode) { Box(Modifier.fillMaxSize().background(Pv.background)) { content() } } }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val v = activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        File("build/previews").apply { mkdirs() }.resolve(name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun previewStart() = render("app_wptest_start.png", ThemeMode.DUNKEL) { WpTestScreen(emptyList(), true, { _, _ -> }, {}) }
    @Test fun previewResult() = render("app_wptest_ergebnis.png", ThemeMode.DUNKEL) { WpTestScreen(runs, true, { _, _ -> }, {}) }
    @Test fun previewLight() = render("app_wptest_hell.png", ThemeMode.HELL) { WpTestScreen(runs, false, { _, _ -> }, {}) }
    @Test @Config(qualifiers = "w400dp-h400dp-xhdpi") fun previewEntry() =
        render("app_wptest_einstieg.png", ThemeMode.DUNKEL) { Box(Modifier.padding(18.dp)) { WpControlCard(Settings(), true, {}) } }
}
