package de.isolarwidget.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

object SyncScheduler {
    private const val PERIODIC = "pv_sync_periodic"
    private const val ONE_TIME = "pv_sync_now"
    private const val MANUAL = "pv_sync_manual"
    private const val BACKFILL = "pv_backfill"

    /**
     * iSolarCloud aktualisiert Echtzeitdaten etwa alle 5 Min. 15 Min. (Android-Minimum), damit die
     * Warmwasser-Automatik in WP Control zeitnah auf Überschuss reagiert.
     */
    private const val INTERVAL_MIN = 15L

    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(INTERVAL_MIN, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /**
     * Einmaliger Abruf über die Cloud (Wecker, Live-Modus). Bewusst OHNE Netzwerk-Constraint: ohne Verbindung soll der Sync
     * sofort kontrolliert fehlschlagen und das Widget "nicht aktuell" zeigen, statt still zu warten.
     */
    fun syncNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            ONE_TIME, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<SyncWorker>().build(),
        )
    }

    /**
     * Der Nutzer tippt auf „Aktualisieren“: zu Hause direkt vom Wechselrichter, sonst Cloud. Eigener Auftrag, damit der Tipp
     * nicht in einem gerade laufenden Hintergrund-Abruf untergeht.
     */
    fun refresh(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            MANUAL, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<SyncWorker>().setInputData(workDataOf(SyncWorker.KEY_LIVE to true)).build(),
        )
    }

    /** Fehlende Tage der Historie im Hintergrund nachladen, ohne Abrufe zu blockieren. */
    fun backfill(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            BACKFILL, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<BackfillWorker>().build(),
        )
    }

    fun cancelAll(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
        WorkManager.getInstance(context).cancelUniqueWork(ONE_TIME)
        WorkManager.getInstance(context).cancelUniqueWork(MANUAL)
        WorkManager.getInstance(context).cancelUniqueWork(BACKFILL)
    }
}
