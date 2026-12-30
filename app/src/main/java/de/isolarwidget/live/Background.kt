package de.isolarwidget.live

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * Ausnahme von der Akku-Optimierung. Mit ihr darf der Live-Modus aus dem Hintergrund neu starten (Android 12+)
 * und auch im Ruhezustand ins Netz.
 */
object Background {
    fun allowed(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

    /**
     * Öffnet die Liste der Akku-Optimierung. Bewusst nicht die direkte Abfrage: Google Play erlaubt die dafür
     * nötige Berechtigung nur für wenige App-Arten.
     */
    fun openSettings(context: Context) {
        runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }.recoverCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
        }
    }
}
