package de.isolarwidget.link

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import de.isolarwidget.data.cache.PvValues

/**
 * Signal an die Wärmepumpen-App „WP Control“ (lwp-widget): genug Überschuss und Akku, Warmwasser einschalten.
 * Ob das Signal rausgeht, entscheidet vorher [de.isolarwidget.logic.HeatPumpGate].
 *
 * WP Control kennt je nach Version nur eine der beiden Aktionen, daher gehen immer beide raus:
 * - neu (ab 25.12.2026): [ACTION_START] ohne Extras, schaltet „Warmwasser erzwingen“ ein.
 * - älter: [ACTION_VALUES] mit den PV-Werten, dort prüft die Automatik selbst noch einmal.
 *
 * Gesendet wird gezielt an deren Paket (beide Varianten: GitHub-APK und Play Store). Ist die App
 * nicht installiert, passiert nichts.
 */
object HeatPumpLink {
    const val ACTION_START = "de.onur.aquarea.HOT_WATER_START"
    const val ACTION_VALUES = "de.onur.aquarea.PV_UPDATE"
    private val PACKAGES = listOf("de.onur.aquarea.widget", "com.lwp.meineapp")

    /** Ist eine der beiden WP-Control-Varianten installiert? */
    fun isInstalled(context: Context): Boolean = PACKAGES.any { pkg ->
        runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)
    }

    fun send(context: Context, values: PvValues, timeMs: Long = System.currentTimeMillis()) {
        val grid = values.gridPowerW ?: return
        for (pkg in PACKAGES) {
            val start = Intent(ACTION_START).setPackage(pkg).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            runCatching { context.sendBroadcast(start) }
            val intent = Intent(ACTION_VALUES).setPackage(pkg).apply {
                putExtra("gridPowerW", grid) // + Bezug, − Einspeisung
                values.batteryPowerW?.let { putExtra("batteryPowerW", it) } // + laden, − entladen
                values.batterySocPct?.let { putExtra("batterySocPct", it) }
                values.pvPowerW?.let { putExtra("pvPowerW", it) }
                putExtra("timeMs", timeMs)
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            }
            runCatching { context.sendBroadcast(intent) }
        }
    }
}
