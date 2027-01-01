package de.isolarwidget

import android.app.Application
import de.isolarwidget.data.PvRepository
import de.isolarwidget.live.LiveService
import de.isolarwidget.live.Notifier
import de.isolarwidget.worker.SyncScheduler

class IsolarApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifier.ensureChannels(this)
        if (PvRepository.get(this).isConfigured) {
            SyncScheduler.schedulePeriodic(this)
            // Im Hintergrund nicht immer erlaubt; dann startet der Live-Modus beim nächsten Öffnen der App
            LiveService.ensure(this)
        }
    }
}
