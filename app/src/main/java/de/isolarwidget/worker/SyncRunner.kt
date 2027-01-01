package de.isolarwidget.worker

import android.content.Context
import de.isolarwidget.data.PvRepository
import de.isolarwidget.data.cache.PvValues
import de.isolarwidget.data.forecast.ForecastRepository
import de.isolarwidget.link.HeatPumpLink
import de.isolarwidget.live.LiveService
import de.isolarwidget.live.Notifier
import de.isolarwidget.live.PvTileService
import de.isolarwidget.logic.HeatPumpCheck
import de.isolarwidget.logic.HeatPumpGate
import de.isolarwidget.logic.NotifyRules
import de.isolarwidget.logic.Surplus
import de.isolarwidget.logic.SyncPause
import de.isolarwidget.settings.AppSettings
import de.isolarwidget.ui.widget.Widgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDateTime

/**
 * Ein kompletter Abruf: Werte holen → Widgets, Kachel und Daueranzeige neu zeichnen →
 * Hinweise prüfen → fehlende Tage für die Historie nachladen → nächsten Abruf planen.
 * Wird von WorkManager, vom Live-Modus und von Android Auto benutzt; nie zwei gleichzeitig.
 */
object SyncRunner {
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Abruf, der auch dann sauber zu Ende läuft, wenn die Ansicht dahinter (z. B. im Auto) geschlossen wird. */
    fun start(context: Context, live: Boolean = false): Job {
        val app = context.applicationContext
        return scope.launch {
            runCatching { run(app, live) }.onFailure { android.util.Log.w("SyncRunner", "Abruf abgebrochen", it) }
        }
    }

    /** Nie gleichzeitig mit einem Abruf: Das Modul im Heimnetz erlaubt oft nur eine Verbindung. */
    suspend fun <T> exclusive(block: suspend () -> T): T = mutex.withLock { block() }

    /** Erst bei genug Überschuss und Akku ab 20 % senden, vorher bekommt WP Control nichts. Merkt sich das Ergebnis fürs Statusfeld. */
    private suspend fun signalHeatPump(app: Context, settings: AppSettings, v: PvValues?) {
        val cfg = settings.current()
        if (!cfg.heatPumpLink) return
        val send = v != null && HeatPumpGate.maySend(v, cfg.heatPumpMinSurplusW) && HeatPumpLink.isInstalled(app)
        if (send) HeatPumpLink.send(app, v!!)
        settings.saveHeatPumpCheck(HeatPumpCheck(
            System.currentTimeMillis(), v?.let(HeatPumpGate::surplusW), v?.batterySocPct, cfg.heatPumpMinSurplusW, sent = send, failed = v == null,
        ))
    }

    /** [live] = Nutzer hat auf „Aktualisieren“ getippt: zu Hause direkt vom Wechselrichter lesen, sonst nur iSolarCloud. */
    suspend fun run(context: Context, live: Boolean = false) = mutex.withLock {
        val app = context.applicationContext
        val repo = PvRepository.get(app)
        val settings = AppSettings.get(app)
        var cloud: PvValues? = null
        val before = repo.cache.current()
        try {
            // Werte auch an WP Control (Wärmepumpe) geben: PV-Überschuss → Warmwasser
            // Immer mit den Cloud-Werten, auch wenn Live-Werte angezeigt werden
            cloud = repo.sync(live).getOrNull()
            signalHeatPump(app, settings, cloud)
        } finally {
            repo.cache.setSyncing(false)
            Widgets.updateAll(app)
            PvTileService.requestUpdate(app)
            val snap = repo.cache.current()
            val cfg = settings.current()
            Notifier.showLive(app, snap, cfg)
            if (cfg.liveMode && repo.isConfigured) LiveService.scheduleNext(app, LiveService.intervalMs(snap))
        }
        val v = cloud
        if (v != null) {
            val cfg = settings.current()
            SyncPause.between(
                before.lastUpdatedEpochMs, System.currentTimeMillis(), cfg.liveMode, generating = (before.values?.pvPowerW ?: 0.0) > 20.0,
            )?.let { settings.saveSyncPause(it) }
            val (state, actions) = NotifyRules.evaluate(
                soc = v.batterySocPct,
                surplusW = Surplus.surplusW(v),
                feedInW = v.gridPowerW?.let { if (it < 0) -it else 0.0 },
                cfg = cfg.notify, state = settings.notifyState(),
                now = LocalDateTime.now(), nowMs = System.currentTimeMillis(),
            )
            settings.saveNotifyState(state)
            Notifier.apply(app, actions)
            // Eigener Auftrag: Das Nachladen dauert, und ein Tipp auf „Aktualisieren“ ginge so lange ins Leere
            SyncScheduler.backfill(app)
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
