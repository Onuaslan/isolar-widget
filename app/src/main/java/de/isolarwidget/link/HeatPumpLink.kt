package de.isolarwidget.link

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import de.isolarwidget.data.cache.PvValues
import de.isolarwidget.logic.WpAnswer
import de.isolarwidget.logic.WpOutcome
import de.isolarwidget.logic.WpTest
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Schickt die aktuellen PV-Werte an die Wärmepumpen-App „WP Control“ (lwp-widget). Dort entscheidet
 * die Automatik „PV-Überschuss → Warmwasser“, ob Warmwasser eingeschaltet wird.
 * Gesendet wird gezielt an deren Paket (beide Varianten: GitHub-APK und Play Store). Ist die App
 * nicht installiert, passiert nichts.
 */
object HeatPumpLink {
    const val ACTION = "de.onur.aquarea.PV_UPDATE"
    private val PACKAGES = listOf("de.onur.aquarea.widget", "com.lwp.meineapp")

    /** Ist eine der beiden WP-Control-Varianten installiert? */
    fun isInstalled(context: Context): Boolean = PACKAGES.any { pkg ->
        runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)
    }

    fun send(context: Context, values: PvValues, timeMs: Long = System.currentTimeMillis()) {
        val grid = values.gridPowerW ?: return
        for (pkg in PACKAGES) {
            runCatching { context.sendBroadcast(message(ACTION, pkg, grid, values, timeMs)) }
        }
    }

    /** Die Nachricht an WP Control; der Livetest benutzt dieselbe, damit er den echten Weg prüft. */
    private fun message(action: String, pkg: String, grid: Double, values: PvValues, timeMs: Long) = Intent(action).setPackage(pkg).apply {
        putExtra("gridPowerW", grid) // + Bezug, − Einspeisung
        values.batteryPowerW?.let { putExtra("batteryPowerW", it) } // + laden, − entladen
        values.batterySocPct?.let { putExtra("batterySocPct", it) }
        values.pvPowerW?.let { putExtra("pvPowerW", it) }
        putExtra("timeMs", timeMs)
        addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
    }

    // ---------- Livetest (Entwickler) ----------

    /** „Nur prüfen“: eigene Aktion, damit ältere WP-Control-Versionen nicht versehentlich schalten. */
    const val ACTION_TEST = "de.onur.aquarea.PV_TEST"
    private const val RESULT_ANSWERED = 1

    /** Android beendet einen Empfänger nach 60 s; etwas länger warten, dann gilt es als keine Antwort. */
    private const val TIMEOUT_MS = 65_000L

    /**
     * Schickt Testwerte an jede installierte WP-Control-Variante und wartet auf deren Antwort.
     * [dryRun] false = wie ein echter Abruf, die Wärmepumpe kann schalten. Cache und echte Werte bleiben unberührt.
     */
    suspend fun test(context: Context, values: PvValues, dryRun: Boolean): List<WpAnswer> {
        val installed = PACKAGES.filter { pkg -> runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess }
        if (installed.isEmpty()) return listOf(WpAnswer(WpOutcome.NOT_INSTALLED))
        return installed.map { pkg ->
            val variant = if (installed.size < 2) null else if (pkg == PACKAGES[0]) "GitHub-Version" else "Play-Store-Version"
            testOne(context, pkg, values, dryRun).copy(variant = variant)
        }
    }

    private suspend fun testOne(context: Context, pkg: String, values: PvValues, dryRun: Boolean): WpAnswer {
        val intent = message(if (dryRun) ACTION_TEST else ACTION, pkg, values.gridPowerW ?: 0.0, values, System.currentTimeMillis())
            .putExtra("test", true)
        if (context.packageManager.queryBroadcastReceivers(intent, 0).isEmpty()) return WpAnswer(WpOutcome.NOT_SUPPORTED)
        val start = SystemClock.elapsedRealtime()
        val answer = withTimeoutOrNull(TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(c: Context, i: Intent) {
                        val extras = getResultExtras(false)
                        val a = if (resultCode != RESULT_ANSWERED) WpAnswer(WpOutcome.NO_REPLY)
                        else WpAnswer(WpTest.outcomeOf(extras?.getString("outcome")), extras?.getString("reason"))
                        if (cont.isActive) cont.resume(a)
                    }
                }
                context.sendOrderedBroadcast(intent, null, receiver, Handler(Looper.getMainLooper()), 0, null, null)
            }
        } ?: WpAnswer(WpOutcome.NO_REPLY)
        return answer.copy(tookMs = SystemClock.elapsedRealtime() - start)
    }
}
