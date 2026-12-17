package de.isolarwidget.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import de.isolarwidget.data.PvRepository
import de.isolarwidget.link.HeatPumpLink
import de.isolarwidget.ui.widget.Widgets

/**
 * Holt die Werte, schreibt den Cache und rendert danach das Widget neu.
 * Fehler werden im Cache vermerkt; der Worker meldet trotzdem success, damit WorkManager
 * nicht zusätzlich in kurzen Abständen wiederholt (Rate-Limits/Akku). Der nächste
 * periodische Lauf versucht es erneut.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val repo = PvRepository.get(applicationContext)
        try {
            // Werte auch an WP Control (Wärmepumpe) geben: PV-Überschuss → Warmwasser
            repo.sync().onSuccess { HeatPumpLink.send(applicationContext, it) }
        } finally {
            repo.cache.setSyncing(false)
            Widgets.updateAll(applicationContext)
        }
        return Result.success()
    }
}
