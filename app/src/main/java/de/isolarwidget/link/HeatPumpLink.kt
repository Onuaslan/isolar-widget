package de.isolarwidget.link

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import de.isolarwidget.data.cache.PvValues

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
            val intent = Intent(ACTION).setPackage(pkg).apply {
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
