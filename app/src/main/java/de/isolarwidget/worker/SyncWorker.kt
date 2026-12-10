package de.isolarwidget.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import de.isolarwidget.live.LiveService

/**
 * Regelmäßiger Abruf (Sicherheitsnetz, falls der Live-Modus aus ist oder vom System beendet wurde).
 * Fehler werden im Cache vermerkt; der Worker meldet trotzdem success, damit WorkManager
 * nicht zusätzlich in kurzen Abständen wiederholt (Rate-Limits/Akku).
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        SyncRunner.run(applicationContext)
        // Live-Modus wieder anwerfen, falls er beendet wurde (aus dem Hintergrund nicht immer erlaubt)
        if (!LiveService.running) LiveService.ensure(applicationContext)
        return Result.success()
    }
}
