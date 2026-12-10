package de.isolarwidget.worker

import android.content.Context
import de.isolarwidget.data.PvRepository
import de.isolarwidget.data.forecast.ForecastRepository
import de.isolarwidget.live.LiveService
import de.isolarwidget.live.Notifier
import de.isolarwidget.live.PvTileService
import de.isolarwidget.logic.NotifyRules
import de.isolarwidget.logic.Surplus
import de.isolarwidget.settings.AppSettings
import de.isolarwidget.ui.widget.Widgets
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDateTime

/**
 * Ein kompletter Abruf: Werte holen → Widgets, Kachel und Daueranzeige neu zeichnen →
 * Hinweise prüfen → fehlende Tage für die Historie nachladen → nächsten Abruf planen.
 * Wird von WorkManager und vom Live-Modus benutzt; nie zwei gleichzeitig.
 */
object SyncRunner {
    private val mutex = Mutex()

    suspend fun run(context: Context) = mutex.withLock {
        val app = context.applicationContext
        val repo = PvRepository.get(app)
        val settings = AppSettings.get(app)
        var ok = false
        try {
            ok = repo.sync().isSuccess
        } finally {
            repo.cache.setSyncing(false)
            Widgets.updateAll(app)
            PvTileService.requestUpdate(app)
            val snap = repo.cache.current()
            val cfg = settings.current()
            Notifier.showLive(app, snap, cfg)
            if (cfg.liveMode && repo.isConfigured) LiveService.scheduleNext(app, LiveService.intervalMs(snap))
        }
        if (ok) {
            val snap = repo.cache.current()
            val cfg = settings.current()
            val v = snap.values
            val (state, actions) = NotifyRules.evaluate(
                soc = v?.batterySocPct,
                surplusW = Surplus.surplusW(v?.pvPowerW, v?.loadPowerW),
                feedInW = v?.gridPowerW?.let { if (it < 0) -it else 0.0 },
                cfg = cfg.notify, state = settings.notifyState(),
                now = LocalDateTime.now(), nowMs = System.currentTimeMillis(),
            )
            settings.saveNotifyState(state)
            Notifier.apply(app, actions)
            repo.backfillHistory()
        }
        // Sonnen-Prognose höchstens alle 3 h; Fehler (offline) ändern nichts am Rest
        val fc = settings.current().forecast
        if (fc.enabled && fc.hasLocation) {
            val f = ForecastRepository.get(app)
            val before = f.fetchedAtMs()
            f.refreshIfDue(fc)
            if (f.fetchedAtMs() != before) Widgets.updateAll(app)
        }
    }
}
